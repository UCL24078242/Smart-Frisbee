"""Signal processing, attitude unwrapping, and velocity re-integration for throws."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Literal

import numpy as np
import pandas as pd
from scipy.integrate import cumulative_trapezoid
from scipy.signal import butter, filtfilt, savgol_filter

from .segmentation import ThrowSegment


@dataclass
class ProcessingConfig:
    """Configuration toggling between minimal transparent processing and full reconstruction."""

    mode: Literal["minimal", "full"] = "full"
    filter_type: Literal["none", "butterworth", "savgol"] = "butterworth"
    butter_cutoff_hz: float = 15.0
    butter_order: int = 4
    savgol_window: int = 9
    savgol_polyorder: int = 2
    minimal_smooth: bool = False
    imu_mounted_inverted: bool = True
    zero_attitude_to_prethrow: bool = False
    apply_zupt_drift_correction: bool = True


def _apply_filter(
    signal: np.ndarray,
    fs_hz: float,
    filter_type: str,
    cutoff_hz: float,
    order: int,
    savgol_window: int,
    savgol_polyorder: int,
) -> np.ndarray:
    """Apply zero-phase Butterworth or Savitzky-Golay filter with short-array guards."""
    n = len(signal)
    if filter_type == "none" or n < 5:
        return signal.copy()

    if filter_type == "savgol":
        win = int(savgol_window)
        if win % 2 == 0:
            win += 1
        win = min(win, n if n % 2 == 1 else n - 1)
        poly = min(int(savgol_polyorder), max(1, win - 1))
        if win < 3:
            return signal.copy()
        return savgol_filter(signal, window_length=win, polyorder=poly)

    if filter_type == "butterworth":
        nyq = 0.5 * fs_hz
        wn = cutoff_hz / nyq
        if not (0.0 < wn < 1.0):
            return signal.copy()
        b, a = butter(int(order), wn, btype="low", analog=False)
        padlen = 3 * max(len(a), len(b))
        if n <= padlen:
            return signal.copy()
        return filtfilt(b, a, signal)

    return signal.copy()


def _unwrap_deg(angles_deg: np.ndarray) -> np.ndarray:
    """Unwrap an angle series in degrees across +-180 deg discontinuities."""
    if len(angles_deg) == 0:
        return angles_deg.copy()
    return np.rad2deg(np.unwrap(np.deg2rad(angles_deg)))


def _body_to_world_accel(
    ax: np.ndarray,
    ay: np.ndarray,
    az: np.ndarray,
    roll_deg: np.ndarray,
    pitch_deg: np.ndarray,
    yaw_deg: np.ndarray,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Rotate body-frame linear acceleration to world frame using ZYX Euler angles.

    Matches the gravity projection convention in prototype_thomas_code.ino (lines 971-973):
    R = R_z(yaw) * R_y(pitch) * R_x(roll).
    """
    phi = np.deg2rad(roll_deg)
    theta = np.deg2rad(pitch_deg)
    psi = np.deg2rad(yaw_deg)

    cphi, sphi = np.cos(phi), np.sin(phi)
    cth, sth = np.cos(theta), np.sin(theta)
    cpsi, spsi = np.cos(psi), np.sin(psi)

    # R_z(psi) * R_y(theta) * R_x(phi) applied to [ax, ay, az]
    wx = (
        (cpsi * cth) * ax
        + (cpsi * sth * sphi - spsi * cphi) * ay
        + (cpsi * sth * cphi + spsi * sphi) * az
    )
    wy = (
        (spsi * cth) * ax
        + (spsi * sth * sphi + cpsi * cphi) * ay
        + (spsi * sth * cphi - cpsi * sphi) * az
    )
    wz = (-sth) * ax + (cth * sphi) * ay + (cth * cphi) * az
    return wx, wy, wz


def _integrate_from_windup(
    t_s: np.ndarray,
    ax: np.ndarray,
    ay: np.ndarray,
    az: np.ndarray,
    windup_start_s: float,
    rest_start_s: float,
    apply_zupt_detrend: bool,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Integrate acceleration starting at windup_start_s with optional ZUPT detrend."""
    n = len(t_s)
    vx = np.zeros(n, dtype=float)
    vy = np.zeros(n, dtype=float)
    vz = np.zeros(n, dtype=float)

    w_idx = int(np.searchsorted(t_s, windup_start_s, side="left"))
    w_idx = max(0, min(w_idx, n - 1))
    r_idx = int(np.searchsorted(t_s, rest_start_s, side="left"))
    r_idx = max(w_idx + 1, min(r_idx, n - 1))

    if n - w_idx < 2:
        return vx, vy, vz

    t_seg = t_s[w_idx:]
    vx[w_idx:] = cumulative_trapezoid(ax[w_idx:], t_seg, initial=0.0)
    vy[w_idx:] = cumulative_trapezoid(ay[w_idx:], t_seg, initial=0.0)
    vz[w_idx:] = cumulative_trapezoid(az[w_idx:], t_seg, initial=0.0)

    if apply_zupt_detrend and r_idx > w_idx and r_idx < n:
        # Use median velocity over the first ~10 rest samples (or at rest_start) as drift endpoint
        rest_end = min(n, r_idx + 10)
        end_vx = float(np.median(vx[r_idx:rest_end]))
        end_vy = float(np.median(vy[r_idx:rest_end]))
        end_vz = float(np.median(vz[r_idx:rest_end]))

        denom = t_s[r_idx] - t_s[w_idx]
        if denom > 1e-6:
            frac = np.clip((t_s[w_idx : r_idx + 1] - t_s[w_idx]) / denom, 0.0, 1.0)
            vx[w_idx : r_idx + 1] -= frac * end_vx
            vy[w_idx : r_idx + 1] -= frac * end_vy
            vz[w_idx : r_idx + 1] -= frac * end_vz

        vx[r_idx + 1 :] = 0.0
        vy[r_idx + 1 :] = 0.0
        vz[r_idx + 1 :] = 0.0

    return vx, vy, vz


def process_throw(
    throw_df: pd.DataFrame,
    seg: ThrowSegment,
    config: ProcessingConfig | None = None,
) -> pd.DataFrame:
    """Process a sliced throw DataFrame in either 'minimal' or 'full' mode."""
    if config is None:
        config = ProcessingConfig()

    df = throw_df.copy()
    t_s = df["t_s"].to_numpy(dtype=float)
    dt_med = float(np.median(df["dt_s"].to_numpy(dtype=float)))
    fs_hz = (1.0 / dt_med) if dt_med > 0 else 100.0

    ax_raw = df["a_lin_x"].to_numpy(dtype=float)
    ay_raw = df["a_lin_y"].to_numpy(dtype=float)
    az_raw = df["a_lin_z"].to_numpy(dtype=float)
    spin_raw = df["gyro_spin_dps"].to_numpy(dtype=float)
    roll_raw = df["roll"].to_numpy(dtype=float)
    pitch_raw = df["pitch"].to_numpy(dtype=float)
    yaw_raw = df["yaw"].to_numpy(dtype=float)

    df["speed_raw_fw_ms"] = df["speed"].to_numpy(dtype=float)
    df["processing_mode"] = config.mode

    # Pre-throw samples for stationary bias estimation
    pre_mask = (df["phase"] == "Pre-Throw").to_numpy()
    if np.sum(pre_mask) >= 5:
        bias_idx = pre_mask
    else:
        bias_idx = np.zeros(len(df), dtype=bool)
        bias_idx[: min(10, len(df))] = True

    if config.mode == "minimal":
        if config.minimal_smooth:
            ax_p = _apply_filter(ax_raw, fs_hz, "savgol", 15.0, 4, 5, 2)
            ay_p = _apply_filter(ay_raw, fs_hz, "savgol", 15.0, 4, 5, 2)
            az_p = _apply_filter(az_raw, fs_hz, "savgol", 15.0, 4, 5, 2)
            spin_p = _apply_filter(spin_raw, fs_hz, "savgol", 15.0, 4, 5, 2)
        else:
            ax_p, ay_p, az_p, spin_p = ax_raw.copy(), ay_raw.copy(), az_raw.copy(), spin_raw.copy()

        roll_u = _unwrap_deg(roll_raw)
        pitch_u = _unwrap_deg(pitch_raw)
        yaw_u = _unwrap_deg(yaw_raw)

        # Local body-frame bias removal + segmented integration (no rotation assumptions)
        ax_b = ax_p - float(np.median(ax_p[bias_idx]))
        ay_b = ay_p - float(np.median(ay_p[bias_idx]))
        az_b = az_p - float(np.median(az_p[bias_idx]))

        vx, vy, vz = _integrate_from_windup(
            t_s,
            ax_b,
            ay_b,
            az_b,
            seg.windup_start_s,
            seg.rest_start_s,
            apply_zupt_detrend=False,
        )

        df["a_lin_x_proc"] = ax_p
        df["a_lin_y_proc"] = ay_p
        df["a_lin_z_proc"] = az_p
        df["a_lin_mag_proc"] = np.sqrt(ax_p**2 + ay_p**2 + az_p**2)
        df["spin_dps_proc"] = spin_p
        df["spin_rpm_proc"] = np.abs(spin_p) / 6.0
        df["roll_unwrapped"] = roll_u
        df["pitch_unwrapped"] = pitch_u
        df["yaw_unwrapped"] = yaw_u
        df["hyzer_deg"] = roll_u
        df["nose_pitch_deg"] = pitch_u
        df["vel_recomp_x"] = vx
        df["vel_recomp_y"] = vy
        df["vel_recomp_z"] = vz
        df["speed_recomp_ms"] = np.sqrt(vx**2 + vy**2 + vz**2)
        return df

    # Full mode
    ax_p = _apply_filter(
        ax_raw,
        fs_hz,
        config.filter_type,
        config.butter_cutoff_hz,
        config.butter_order,
        config.savgol_window,
        config.savgol_polyorder,
    )
    ay_p = _apply_filter(
        ay_raw,
        fs_hz,
        config.filter_type,
        config.butter_cutoff_hz,
        config.butter_order,
        config.savgol_window,
        config.savgol_polyorder,
    )
    az_p = _apply_filter(
        az_raw,
        fs_hz,
        config.filter_type,
        config.butter_cutoff_hz,
        config.butter_order,
        config.savgol_window,
        config.savgol_polyorder,
    )
    spin_p = _apply_filter(
        spin_raw,
        fs_hz,
        config.filter_type,
        config.butter_cutoff_hz,
        config.butter_order,
        config.savgol_window,
        config.savgol_polyorder,
    )

    roll_for_hyzer = ((roll_raw + 180.0 + 180.0) % 360.0 - 180.0) if config.imu_mounted_inverted else roll_raw
    roll_u = _unwrap_deg(roll_raw)
    hyzer_deg = _unwrap_deg(roll_for_hyzer)
    pitch_u = _unwrap_deg(pitch_raw)
    yaw_u = _unwrap_deg(yaw_raw)
    nose_pitch_deg = pitch_u.copy()

    if config.zero_attitude_to_prethrow:
        hyzer_deg = hyzer_deg - float(np.median(hyzer_deg[bias_idx]))
        nose_pitch_deg = nose_pitch_deg - float(np.median(nose_pitch_deg[bias_idx]))

    # Subtract pre-throw body accel bias, then rotate to world frame for integration
    ax_b = ax_p - float(np.median(ax_p[bias_idx]))
    ay_b = ay_p - float(np.median(ay_p[bias_idx]))
    az_b = az_p - float(np.median(az_p[bias_idx]))

    awx, awy, awz = _body_to_world_accel(ax_b, ay_b, az_b, roll_u, pitch_u, yaw_u)
    vx, vy, vz = _integrate_from_windup(
        t_s,
        awx,
        awy,
        awz,
        seg.windup_start_s,
        seg.rest_start_s,
        apply_zupt_detrend=config.apply_zupt_drift_correction,
    )

    df["a_lin_x_proc"] = ax_p
    df["a_lin_y_proc"] = ay_p
    df["a_lin_z_proc"] = az_p
    df["a_lin_mag_proc"] = np.sqrt(ax_p**2 + ay_p**2 + az_p**2)
    df["spin_dps_proc"] = spin_p
    df["spin_rpm_proc"] = np.abs(spin_p) / 6.0
    df["roll_unwrapped"] = roll_u
    df["pitch_unwrapped"] = pitch_u
    df["yaw_unwrapped"] = yaw_u
    df["hyzer_deg"] = hyzer_deg
    df["nose_pitch_deg"] = nose_pitch_deg
    df["vel_recomp_x"] = vx
    df["vel_recomp_y"] = vy
    df["vel_recomp_z"] = vz
    df["speed_recomp_ms"] = np.sqrt(vx**2 + vy**2 + vz**2)
    return df
