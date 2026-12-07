"""I/O utilities for discovering and loading Smart Frisbee telemetry CSV files."""

from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path
from typing import BinaryIO

import numpy as np
import pandas as pd

REQUIRED_COLUMNS: tuple[str, ...] = (
    "millis",
    "roll",
    "pitch",
    "yaw",
    "a_lin_x",
    "a_lin_y",
    "a_lin_z",
    "vel_x",
    "vel_y",
    "vel_z",
    "speed",
    "mag_spin_dps",
    "mag_spin_rpm",
    "mag_spin_hz",
    "gyro_spin_dps",
)

RAW_9DOF_REQUIRED_COLUMNS: tuple[str, ...] = (
    "timestamp_ms",
    "ax_mps2",
    "ay_mps2",
    "az_mps2",
    "gx_dps",
    "gy_dps",
    "gz_dps",
)


def _wrap_180(angle_deg: float) -> float:
    return ((angle_deg + 180.0) % 360.0) - 180.0


def _compute_dt_columns(millis: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    t_s = (millis - millis[0]) / 1000.0
    dt_ms = np.empty_like(millis)
    if len(millis) > 1:
        diffs = np.diff(millis)
        valid_diffs = diffs[diffs > 0]
        nominal_dt = float(np.median(valid_diffs)) if len(valid_diffs) > 0 else 10.0
        dt_ms[0] = nominal_dt
        dt_ms[1:] = np.where(diffs > 0, diffs, nominal_dt)
    else:
        dt_ms[0] = 10.0
    return t_s, dt_ms, dt_ms / 1000.0


def _convert_raw_9dof_to_standard(df: pd.DataFrame) -> pd.DataFrame:
    """Convert raw 9-DoF IMU telemetry CSV into the standard 15-column schema."""
    df = df.copy()
    numeric_cols = list(RAW_9DOF_REQUIRED_COLUMNS) + [
        c for c in ("mx_ut", "my_ut", "mz_ut") if c in df.columns
    ]
    for col in numeric_cols:
        df[col] = pd.to_numeric(df[col], errors="coerce")

    df = df.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = df["timestamp_ms"].to_numpy(dtype=float)
    t_s, dt_ms, dt_s = _compute_dt_columns(millis)

    ax = df["ax_mps2"].to_numpy(dtype=float)
    ay = df["ay_mps2"].to_numpy(dtype=float)
    az = df["az_mps2"].to_numpy(dtype=float)
    gx = df["gx_dps"].to_numpy(dtype=float)
    gy = df["gy_dps"].to_numpy(dtype=float)
    gz = df["gz_dps"].to_numpy(dtype=float)

    n = len(df)
    gravity = 9.80665
    alpha = 0.98

    roll = np.zeros(n, dtype=float)
    pitch = np.zeros(n, dtype=float)
    yaw = np.zeros(n, dtype=float)

    if n > 0:
        roll[0] = float(np.rad2deg(np.arctan2(ay[0], az[0])))
        pitch[0] = float(np.rad2deg(np.arctan2(-ax[0], np.hypot(ay[0], az[0]))))

    for i in range(1, n):
        dt = dt_s[i]
        r_gyro = roll[i - 1] + gx[i] * dt
        p_gyro = pitch[i - 1] + gy[i] * dt
        amag_g = float(np.sqrt(ax[i] ** 2 + ay[i] ** 2 + az[i] ** 2)) / gravity
        if 0.75 <= amag_g <= 1.25:
            r_acc = float(np.rad2deg(np.arctan2(ay[i], az[i])))
            p_acc = float(np.rad2deg(np.arctan2(-ax[i], np.hypot(ay[i], az[i]))))
            roll[i] = _wrap_180(alpha * r_gyro + (1.0 - alpha) * r_acc)
            pitch[i] = _wrap_180(alpha * p_gyro + (1.0 - alpha) * p_acc)
        else:
            roll[i] = _wrap_180(r_gyro)
            pitch[i] = _wrap_180(p_gyro)
        yaw[i] = _wrap_180(yaw[i - 1] + gz[i] * dt)

    phi = np.deg2rad(roll)
    theta = np.deg2rad(pitch)
    g_body_x = -gravity * np.sin(theta)
    g_body_y = gravity * np.sin(phi) * np.cos(theta)
    g_body_z = gravity * np.cos(phi) * np.cos(theta)

    df["millis"] = millis
    df["roll"] = roll
    df["pitch"] = pitch
    df["yaw"] = yaw
    df["a_lin_x"] = ax - g_body_x
    df["a_lin_y"] = ay - g_body_y
    df["a_lin_z"] = az - g_body_z
    df["vel_x"] = 0.0
    df["vel_y"] = 0.0
    df["vel_z"] = 0.0
    df["speed"] = 0.0
    df["gyro_spin_dps"] = gz

    df["t_s"] = t_s
    df["dt_ms"] = dt_ms
    df["dt_s"] = dt_s

    if "mx_ut" in df.columns and "my_ut" in df.columns:
        df = apply_mag_spin_config(df, MagSpinConfig())
    else:
        mag_dps = gz.copy()
        df["mag_spin_dps"] = mag_dps
        df["mag_spin_rpm"] = np.abs(mag_dps) / 6.0
        df["mag_spin_hz"] = np.abs(mag_dps) / 360.0
    return df


@dataclass
class MagSpinConfig:
    """Parameters governing Lee et al. (2018) moving-window Complex FFT magnetometer RPM estimation."""

    window_size: int = 128
    zero_pad_k: int = 384
    step_size: int = 16
    sampling_hz: float | None = None
    min_spin_hz: float = 0.5
    min_ac_field_ut: float = 4.5
    min_peak_snr: float = 3.0

    @property
    def fft_size(self) -> int:
        return max(16, int(self.window_size) + max(0, int(self.zero_pad_k)))


def apply_mag_spin_config(
    df: pd.DataFrame,
    config: MagSpinConfig | None = None,
) -> pd.DataFrame:
    """Return a copy of df with magnetometer spin columns recomputed using config."""
    if config is None:
        config = MagSpinConfig()
    out = df.copy()
    out.attrs = dict(df.attrs)
    if "mx_ut" not in out.columns or "my_ut" not in out.columns:
        return out
    mx = out["mx_ut"].to_numpy(dtype=float)
    my = out["my_ut"].to_numpy(dtype=float)
    dt_s = out["dt_s"].to_numpy(dtype=float) if "dt_s" in out.columns else np.zeros(len(out), dtype=float)
    mag_dps = _estimate_mag_spin_cfft(
        mx,
        my,
        dt_s,
        window_size=max(4, int(config.window_size)),
        fft_size=config.fft_size,
        step_size=max(1, int(config.step_size)),
        sampling_hz=config.sampling_hz,
        min_spin_hz=float(config.min_spin_hz),
        min_ac_field_ut=float(config.min_ac_field_ut),
        min_peak_snr=float(config.min_peak_snr),
    )
    out["mag_spin_dps"] = mag_dps
    out["mag_spin_rpm"] = np.abs(mag_dps) / 6.0
    out["mag_spin_hz"] = np.abs(mag_dps) / 360.0
    return out


def _estimate_mag_spin_cfft(
    mx: np.ndarray,
    my: np.ndarray,
    dt_s: np.ndarray,
    *,
    window_size: int = 128,
    fft_size: int = 512,
    step_size: int = 16,
    sampling_hz: float | None = None,
    min_spin_hz: float = 0.5,
    min_ac_field_ut: float = 4.5,
    min_peak_snr: float = 3.0,
) -> np.ndarray:
    """Estimate signed spin rate (deg/s) from 2-axis magnetometer via moving-window Complex FFT."""
    n = len(mx)
    if n < 4:
        return np.zeros(n, dtype=float)

    if sampling_hz is not None and sampling_hz > 0.0:
        fs_hz = float(sampling_hz)
    else:
        pos_dt = dt_s[dt_s > 0]
        fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
        if not np.isfinite(fs_hz) or fs_hz <= 0.0:
            fs_hz = 300.0

    win_len = min(window_size, n)
    hann = np.hanning(win_len)

    k_idx = np.arange(fft_size)
    signed_k_arr = np.where(k_idx > fft_size // 2, k_idx - fft_size, k_idx)
    freq_arr = signed_k_arr * (fs_hz / fft_size)
    valid_mask = (k_idx != 0) & (np.abs(freq_arr) >= min_spin_hz)
    if not np.any(valid_mask):
        return np.zeros(n, dtype=float)

    centers = list(range(0, n, step_size))
    if centers[-1] != n - 1:
        centers.append(n - 1)

    center_dps = np.zeros(len(centers), dtype=float)
    half = win_len // 2

    for idx, c in enumerate(centers):
        start = max(0, c - half)
        end = start + win_len
        if end > n:
            end = n
            start = max(0, end - win_len)

        bx_ac = mx[start:end] - np.mean(mx[start:end])
        by_ac = my[start:end] - np.mean(my[start:end])

        if max(float(np.max(np.abs(bx_ac))), float(np.max(np.abs(by_ac)))) < min_ac_field_ut:
            center_dps[idx] = 0.0
            continue

        z = (bx_ac + 1j * by_ac) * hann
        mags = np.abs(np.fft.fft(z, n=fft_size))
        mags_valid = np.where(valid_mask, mags, -1.0)
        k_peak = int(np.argmax(mags_valid))
        peak_mag = float(mags_valid[k_peak])
        median_mag = float(np.median(mags[valid_mask]))
        if peak_mag <= 0.0 or (median_mag > 0.0 and peak_mag < min_peak_snr * median_mag):
            center_dps[idx] = 0.0
            continue

        k_prev = (k_peak - 1) % fft_size
        k_next = (k_peak + 1) % fft_size
        alpha = float(mags[k_prev])
        beta = float(mags[k_peak])
        gamma = float(mags[k_next])
        denom = alpha - 2.0 * beta + gamma
        delta = 0.5 * (alpha - gamma) / denom if abs(denom) > 1e-12 else 0.0
        delta = max(-0.5, min(0.5, delta))

        k_interp = k_peak + delta
        signed_k = k_interp - fft_size if k_interp > fft_size / 2.0 else k_interp
        freq_hz = signed_k * fs_hz / fft_size
        center_dps[idx] = freq_hz * 360.0

    return np.interp(np.arange(n, dtype=float), np.asarray(centers, dtype=float), center_dps)


def _natural_sort_key(text: str) -> list[int | str]:
    """Return a sort key that orders embedded integers numerically."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def discover_sessions(data_root: Path | str) -> dict[str, list[Path]]:
    """Recursively find subdirectories under data_root that contain CSV files.

    Returns a dictionary keyed by POSIX-style relative folder path (e.g.
    ``"3Dec/SmallRoom_Backhand"``) mapped to naturally sorted lists of CSV Paths.
    """
    root = Path(data_root)
    if not root.exists() or not root.is_dir():
        return {}

    sessions: dict[str, list[Path]] = {}
    csv_dirs: dict[Path, list[Path]] = {}
    for csv_path in root.rglob("*.csv"):
        if csv_path.is_file():
            csv_dirs.setdefault(csv_path.parent, []).append(csv_path)

    for folder in sorted(csv_dirs.keys(), key=lambda p: _natural_sort_key(str(p))):
        rel = folder.relative_to(root).as_posix()
        key = "." if rel == "." else rel
        files = sorted(csv_dirs[folder], key=lambda p: _natural_sort_key(p.name))
        sessions[key] = files

    return sessions


def load_flight_csv(
    source: Path | str | BinaryIO,
    name: str | None = None,
) -> pd.DataFrame:
    """Load a telemetry CSV file, validate schema, and compute base derived columns."""
    if isinstance(source, (str, Path)):
        path = Path(source)
        df = pd.read_csv(path)
        source_name = name or path.name
        file_path = str(path)
    else:
        if hasattr(source, "seek"):
            source.seek(0)
        df = pd.read_csv(source)
        source_name = name or getattr(source, "name", "uploaded.csv")
        file_path = source_name

    if df.empty:
        raise ValueError(f"CSV '{source_name}' contains no telemetry rows.")

    is_raw_9dof = all(col in df.columns for col in RAW_9DOF_REQUIRED_COLUMNS) and (
        "millis" not in df.columns
    )

    if is_raw_9dof:
        df = _convert_raw_9dof_to_standard(df)
        schema_type = "raw_9dof"
    else:
        missing = [col for col in REQUIRED_COLUMNS if col not in df.columns]
        if missing:
            raise ValueError(
                f"CSV '{source_name}' is missing required columns: {', '.join(missing)}"
            )

        df = df.copy()
        for col in REQUIRED_COLUMNS:
            df[col] = pd.to_numeric(df[col], errors="coerce")

        if df["millis"].isna().all():
            raise ValueError(f"CSV '{source_name}' has no valid numeric 'millis' values.")

        df = df.dropna(subset=["millis"]).reset_index(drop=True)
        millis = df["millis"].to_numpy(dtype=float)
        t_s, dt_ms, dt_s = _compute_dt_columns(millis)
        df["t_s"] = t_s
        df["dt_ms"] = dt_ms
        df["dt_s"] = dt_s
        schema_type = "fused_6dof"

    df["a_lin_mag"] = np.sqrt(
        df["a_lin_x"].to_numpy(dtype=float) ** 2
        + df["a_lin_y"].to_numpy(dtype=float) ** 2
        + df["a_lin_z"].to_numpy(dtype=float) ** 2
    )
    df["spin_dps"] = df["gyro_spin_dps"].to_numpy(dtype=float)
    df["spin_abs_dps"] = np.abs(df["spin_dps"].to_numpy(dtype=float))
    df["spin_rpm"] = df["spin_abs_dps"] / 6.0
    df["spin_hz"] = df["spin_abs_dps"] / 360.0

    df.attrs["source_name"] = source_name
    df.attrs["file_path"] = file_path
    df.attrs["schema_type"] = schema_type
    return df
