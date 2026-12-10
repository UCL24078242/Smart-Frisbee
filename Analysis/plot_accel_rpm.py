"""Interactive Tkinter + Matplotlib viewer for Accelerometer Centripetal Spin Rate (RPM).

Computes in-plane centripetal acceleration ``a_xy = sqrt(ax^2 + ay^2)`` (with optional
Equiripple FIR low-pass filtering, static baseline subtraction, and deadband gating)
and converts it to angular velocity ``omega = sqrt(a_xy / r)`` and spin rate ``RPM``.
"""

from __future__ import annotations

import csv
from dataclasses import dataclass
from pathlib import Path
import re
import sys
import tkinter as tk
from tkinter import filedialog, ttk

import matplotlib
from matplotlib.axes import Axes
from matplotlib.figure import Figure
import numpy as np
import pandas as pd
from scipy import signal as sp_signal

DEFAULT_DATA_DIR = Path(__file__).resolve().parent.parent / "Data Collection"
ALL_FOLDERS_LABEL = "All folders"
G_MPS2 = 9.80665

ACCEL_MPS2_COLS: tuple[str, str, str] = ("ax_mps2", "ay_mps2", "az_mps2")
ACCEL_G_COLS: tuple[str, str, str] = ("ax_g", "ay_g", "az_g")

ACCEL_UNIT_MPS2 = "m/s²"
ACCEL_UNIT_G = "g"
ACCEL_UNIT_OPTIONS: tuple[str, ...] = (ACCEL_UNIT_MPS2, ACCEL_UNIT_G)

VEL_UNIT_RAD = "rad/s"
VEL_UNIT_DEG = "deg/s"
VEL_UNIT_OPTIONS: tuple[str, ...] = (VEL_UNIT_RAD, VEL_UNIT_DEG)

R_CM_MIN = 0.01
R_CM_MAX = 100.0
GYRO_EST_MIN_DPS = 300.0
GYRO_EST_MAX_DPS = 3800.0
GYRO_EST_MIN_SAMPLES = 5


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing raw accelerometer columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class AccelRpmParams:
    """Parameters governing centripetal acceleration RPM conversion and preprocessing."""

    r_cm: float = 2.15
    accel_unit: str = ACCEL_UNIT_MPS2
    angular_vel_unit: str = VEL_UNIT_RAD
    baseline_samples: int = 50
    baseline_enabled: bool = True
    lowpass_enabled: bool = False
    lowpass_cutoff_hz: float = 30.0
    deadband_enabled: bool = False
    deadband_mps2: float = 1.0


@dataclass
class AccelRpmPipelineResult:
    """Complete output of the accelerometer centripetal RPM pipeline."""

    t_s: np.ndarray
    ax_mps2: np.ndarray
    ay_mps2: np.ndarray
    az_mps2: np.ndarray
    ax_raw_mps2: np.ndarray
    ay_raw_mps2: np.ndarray
    az_raw_mps2: np.ndarray
    ax_g: np.ndarray
    ay_g: np.ndarray
    az_g: np.ndarray
    ax_raw_g: np.ndarray
    ay_raw_g: np.ndarray
    az_raw_g: np.ndarray
    a_xy_raw_mps2: np.ndarray
    a_xy_mps2: np.ndarray
    baseline_offset_x: float
    baseline_offset_y: float
    baseline_applied: bool
    baseline_n_used: int
    lpf_applied: bool
    deadband_applied: bool
    omega_rad_s: np.ndarray
    omega_deg_s: np.ndarray
    rpm: np.ndarray
    gz_dps: np.ndarray | None
    gyro_omega_rad_s: np.ndarray | None
    gyro_omega_deg_s: np.ndarray | None
    gyro_rpm: np.ndarray | None
    fs_hz: float
    r_cm: float


def _natural_sort_key(text: str) -> list[int | str]:
    """Order embedded integers numerically so flight_2 precedes flight_10."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def _safe_nanmax(arr: np.ndarray) -> float:
    """Return finite maximum of ``arr``, or 0.0 if empty/all-NaN."""
    if arr.size == 0:
        return 0.0
    finite = arr[np.isfinite(arr)]
    return float(np.max(finite)) if finite.size > 0 else 0.0


def has_required_columns(csv_path: Path) -> bool:
    """Return True if the CSV header has timestamp_ms and either m/s^2 or g accel columns."""
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
            header = next(csv.reader(handle), None)
    except (OSError, UnicodeDecodeError):
        return False

    if not header:
        return False

    columns = {col.strip() for col in header}
    if "timestamp_ms" not in columns:
        return False
    return set(ACCEL_MPS2_COLS).issubset(columns) or set(ACCEL_G_COLS).issubset(columns)


def discover_accel_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Recursively find CSVs with raw accelerometer columns under ``root_dir``."""
    entries: list[CsvEntry] = []
    skipped = 0

    for csv_path in sorted(root_dir.rglob("*.csv"), key=lambda p: _natural_sort_key(str(p))):
        if not csv_path.is_file():
            continue
        if not has_required_columns(csv_path):
            skipped += 1
            continue

        rel_path = csv_path.relative_to(root_dir).as_posix()
        rel_parent = csv_path.parent.relative_to(root_dir).as_posix()
        folder = "(root)" if rel_parent == "." else rel_parent
        entries.append(CsvEntry(path=csv_path, rel_path=rel_path, folder=folder))

    entries.sort(key=lambda item: _natural_sort_key(item.rel_path))
    return entries, skipped


def resolve_target(arg: str | None) -> tuple[Path, Path | None]:
    """Resolve optional CLI file or directory path into ``(root_dir, preselect)``."""
    if arg is None:
        return DEFAULT_DATA_DIR, None

    target = Path(arg).expanduser().resolve()
    if target.is_file():
        try:
            default_resolved = DEFAULT_DATA_DIR.resolve()
            if target.is_relative_to(default_resolved):
                return default_resolved, target
        except OSError:
            pass
        return target.parent, target

    return target, None


def _compute_dt_columns(millis: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Match ``frisbee_analyzer.io._compute_dt_columns`` exactly."""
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


def apply_lowpass_equiripple(
    x: np.ndarray,
    fs_hz: float,
    cutoff_hz: float,
    numtaps: int = 51,
) -> tuple[np.ndarray, bool]:
    """Apply a zero-phase Equiripple FIR low-pass filter (Parks-McClellan + filtfilt)."""
    n = len(x)
    if n < 12 or fs_hz <= 0.0 or cutoff_hz <= 0.0:
        return x.copy(), False
    nyquist = 0.5 * fs_hz
    if cutoff_hz >= nyquist * 0.96:
        return x.copy(), False

    x_clean = x.astype(float, copy=True)
    if not np.all(np.isfinite(x_clean)):
        valid = np.isfinite(x_clean)
        if int(np.sum(valid)) < 12:
            return x.copy(), False
        x_clean = np.interp(np.arange(n, dtype=float), np.flatnonzero(valid), x_clean[valid])

    tw = max(0.05 * nyquist, min(0.15 * nyquist, 0.20 * cutoff_hz))
    f_pass = cutoff_hz - 0.5 * tw
    f_stop = cutoff_hz + 0.5 * tw
    if f_pass < 0.01 * nyquist:
        f_pass = max(0.25 * cutoff_hz, 0.005 * nyquist)
        f_stop = min(nyquist * 0.99, max(cutoff_hz + 0.5 * tw, f_pass + 0.02 * nyquist))
    if f_stop > nyquist * 0.985:
        f_stop = nyquist * 0.985
        f_pass = max(0.005 * nyquist, min(f_pass, f_stop - 0.02 * nyquist))
    if not (0.0 < f_pass < f_stop < nyquist):
        return x.copy(), False

    taps = min(int(numtaps), (n - 2) // 3)
    if taps % 2 == 0:
        taps -= 1
    if taps < 5:
        return x.copy(), False

    try:
        coeffs = sp_signal.remez(taps, [0.0, f_pass, f_stop, nyquist], [1.0, 0.0], fs=fs_hz)
    except ValueError:
        fallback_taps = min(taps, 31)
        if fallback_taps % 2 == 0:
            fallback_taps -= 1
        if fallback_taps < 5:
            return x.copy(), False
        fb_pass = max(0.005 * nyquist, cutoff_hz - 0.08 * nyquist)
        fb_stop = min(0.99 * nyquist, cutoff_hz + 0.08 * nyquist)
        if not (0.0 < fb_pass < fb_stop < nyquist):
            return x.copy(), False
        try:
            coeffs = sp_signal.remez(
                fallback_taps, [0.0, fb_pass, fb_stop, nyquist], [1.0, 0.0], fs=fs_hz
            )
        except ValueError:
            return x.copy(), False

    dc_gain = float(np.sum(coeffs))
    if abs(dc_gain) > 1e-12:
        coeffs = coeffs / dc_gain

    x_mean = float(np.mean(x_clean))
    y = sp_signal.filtfilt(coeffs, [1.0], x_clean - x_mean) + x_mean
    return y, True


def _extract_accel_triplets(
    df: pd.DataFrame,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """Return ``(ax_mps2, ay_mps2, az_mps2, ax_g, ay_g, az_g)`` computing any missing triplet."""
    has_mps2 = all(col in df.columns for col in ACCEL_MPS2_COLS)
    has_g = all(col in df.columns for col in ACCEL_G_COLS)

    if not has_mps2 and not has_g:
        raise ValueError(
            "CSV is missing required accelerometer columns (ax/ay/az in m/s² or g)."
        )

    if has_mps2:
        ax_mps2 = df["ax_mps2"].to_numpy(dtype=float)
        ay_mps2 = df["ay_mps2"].to_numpy(dtype=float)
        az_mps2 = df["az_mps2"].to_numpy(dtype=float)
    else:
        ax_mps2 = df["ax_g"].to_numpy(dtype=float) * G_MPS2
        ay_mps2 = df["ay_g"].to_numpy(dtype=float) * G_MPS2
        az_mps2 = df["az_g"].to_numpy(dtype=float) * G_MPS2

    if has_g:
        ax_g = df["ax_g"].to_numpy(dtype=float)
        ay_g = df["ay_g"].to_numpy(dtype=float)
        az_g = df["az_g"].to_numpy(dtype=float)
    else:
        ax_g = ax_mps2 / G_MPS2
        ay_g = ay_mps2 / G_MPS2
        az_g = az_mps2 / G_MPS2

    return ax_mps2, ay_mps2, az_mps2, ax_g, ay_g, az_g


def estimate_radius_from_gyro(
    a_xy_mps2: np.ndarray,
    gz_dps: np.ndarray | None,
    min_dps: float = GYRO_EST_MIN_DPS,
    max_dps: float = GYRO_EST_MAX_DPS,
    min_samples: int = GYRO_EST_MIN_SAMPLES,
) -> tuple[float | None, int, str]:
    """Estimate radial offset ``r`` (cm) from ``a_xy = omega^2 * r`` using unsaturated gyro."""
    if gz_dps is None or gz_dps.size == 0:
        return None, 0, "Auto-Estimate r: gz_dps column is missing in the current CSV."

    abs_gz = np.abs(gz_dps)
    mask = (
        np.isfinite(abs_gz)
        & np.isfinite(a_xy_mps2)
        & (abs_gz >= float(min_dps))
        & (abs_gz <= float(max_dps))
    )
    n_valid = int(np.sum(mask))
    if n_valid < min_samples:
        return (
            None,
            n_valid,
            f"Auto-Estimate r: only {n_valid} valid samples "
            f"(need ≥ {min_samples} with {min_dps:.0f} ≤ |gz| ≤ {max_dps:.0f} °/s).",
        )

    omega_rad_s = np.deg2rad(abs_gz[mask])
    r_estimates_cm = 100.0 * a_xy_mps2[mask] / (omega_rad_s**2)
    r_estimates_cm = r_estimates_cm[np.isfinite(r_estimates_cm)]
    if r_estimates_cm.size < min_samples:
        return None, int(r_estimates_cm.size), "Auto-Estimate r: insufficient finite estimates."

    r_est_cm = float(np.median(r_estimates_cm))
    if not np.isfinite(r_est_cm) or r_est_cm <= 0.0:
        return None, n_valid, f"Auto-Estimate r: invalid median estimate ({r_est_cm:.4f} cm)."

    r_clamped = max(R_CM_MIN, min(R_CM_MAX, r_est_cm))
    clamp_note = " (clamped)" if abs(r_clamped - r_est_cm) > 1e-9 else ""
    msg = (
        f"Auto-estimated r = {r_clamped:.3f} cm{clamp_note} "
        f"({n_valid} samples, {min_dps:.0f}≤|gz|≤{max_dps:.0f} °/s)"
    )
    return r_clamped, n_valid, msg


def compute_accel_rpm(df: pd.DataFrame, params: AccelRpmParams) -> AccelRpmPipelineResult:
    """Compute in-plane centripetal acceleration, angular velocity, and RPM from raw accel."""
    work = df.copy()
    numeric_cols = ["timestamp_ms", *ACCEL_MPS2_COLS, *ACCEL_G_COLS, "gz_dps"]
    for col in numeric_cols:
        if col in work.columns:
            work[col] = pd.to_numeric(work[col], errors="coerce")

    if "timestamp_ms" not in work.columns:
        raise ValueError("CSV is missing required column: timestamp_ms")

    work = work.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = work["timestamp_ms"].to_numpy(dtype=float)
    n = len(millis)
    r_cm = max(R_CM_MIN, min(R_CM_MAX, float(params.r_cm)))

    if n == 0:
        empty = np.array([], dtype=float)
        return AccelRpmPipelineResult(
            t_s=empty,
            ax_mps2=empty,
            ay_mps2=empty,
            az_mps2=empty,
            ax_raw_mps2=empty,
            ay_raw_mps2=empty,
            az_raw_mps2=empty,
            ax_g=empty,
            ay_g=empty,
            az_g=empty,
            ax_raw_g=empty,
            ay_raw_g=empty,
            az_raw_g=empty,
            a_xy_raw_mps2=empty,
            a_xy_mps2=empty,
            baseline_offset_x=0.0,
            baseline_offset_y=0.0,
            baseline_applied=False,
            baseline_n_used=0,
            lpf_applied=False,
            deadband_applied=bool(params.deadband_enabled),
            omega_rad_s=empty,
            omega_deg_s=empty,
            rpm=empty,
            gz_dps=None,
            gyro_omega_rad_s=None,
            gyro_omega_deg_s=None,
            gyro_rpm=None,
            fs_hz=300.0,
            r_cm=r_cm,
        )

    t_s, _dt_ms, dt_s = _compute_dt_columns(millis)
    pos_dt = dt_s[dt_s > 0]
    fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
    if not np.isfinite(fs_hz) or fs_hz <= 0.0:
        fs_hz = 300.0

    ax_raw_mps2, ay_raw_mps2, az_raw_mps2, ax_raw_g, ay_raw_g, az_raw_g = _extract_accel_triplets(work)
    ax_mps2 = ax_raw_mps2.copy()
    ay_mps2 = ay_raw_mps2.copy()
    az_mps2 = az_raw_mps2.copy()

    lpf_applied = False
    if params.lowpass_enabled and params.lowpass_cutoff_hz > 0.0:
        fc = float(params.lowpass_cutoff_hz)
        ax_f, ok_x = apply_lowpass_equiripple(ax_mps2, fs_hz, fc)
        ay_f, ok_y = apply_lowpass_equiripple(ay_mps2, fs_hz, fc)
        az_f, ok_z = apply_lowpass_equiripple(az_mps2, fs_hz, fc)
        if ok_x and ok_y and ok_z:
            ax_mps2 = ax_f
            ay_mps2 = ay_f
            az_mps2 = az_f
            lpf_applied = True

    if lpf_applied:
        ax_g = ax_mps2 / G_MPS2
        ay_g = ay_mps2 / G_MPS2
        az_g = az_mps2 / G_MPS2
    else:
        ax_g = ax_raw_g.copy()
        ay_g = ay_raw_g.copy()
        az_g = az_raw_g.copy()

    a_xy_raw_mps2 = np.hypot(ax_raw_mps2, ay_raw_mps2)

    ax_for_xy = ax_mps2
    ay_for_xy = ay_mps2
    baseline_offset_x = 0.0
    baseline_offset_y = 0.0
    baseline_applied = False
    baseline_n_used = 0
    if params.baseline_enabled:
        k = min(max(1, int(params.baseline_samples)), n)
        x_head = ax_for_xy[:k]
        y_head = ay_for_xy[:k]
        x_fin = x_head[np.isfinite(x_head)]
        y_fin = y_head[np.isfinite(y_head)]
        baseline_offset_x = float(np.median(x_fin)) if x_fin.size > 0 else 0.0
        baseline_offset_y = float(np.median(y_fin)) if y_fin.size > 0 else 0.0
        ax_for_xy = ax_for_xy - baseline_offset_x
        ay_for_xy = ay_for_xy - baseline_offset_y
        baseline_applied = True
        baseline_n_used = k

    a_xy_mps2 = np.hypot(ax_for_xy, ay_for_xy)

    r_m = r_cm / 100.0
    omega_rad_s = np.sqrt(np.maximum(0.0, a_xy_mps2) / r_m)

    deadband_applied = bool(params.deadband_enabled)
    if deadband_applied:
        db = max(0.0, float(params.deadband_mps2))
        omega_rad_s = np.where(a_xy_mps2 < db, 0.0, omega_rad_s)

    omega_deg_s = np.rad2deg(omega_rad_s)
    rpm = omega_rad_s * (60.0 / (2.0 * np.pi))

    gz_dps: np.ndarray | None = None
    gyro_omega_rad_s: np.ndarray | None = None
    gyro_omega_deg_s: np.ndarray | None = None
    gyro_rpm: np.ndarray | None = None
    if "gz_dps" in work.columns:
        gz_dps = work["gz_dps"].to_numpy(dtype=float)
        gyro_omega_deg_s = np.abs(gz_dps)
        gyro_omega_rad_s = np.deg2rad(gyro_omega_deg_s)
        gyro_rpm = gyro_omega_deg_s / 6.0

    return AccelRpmPipelineResult(
        t_s=t_s,
        ax_mps2=ax_mps2,
        ay_mps2=ay_mps2,
        az_mps2=az_mps2,
        ax_raw_mps2=ax_raw_mps2,
        ay_raw_mps2=ay_raw_mps2,
        az_raw_mps2=az_raw_mps2,
        ax_g=ax_g,
        ay_g=ay_g,
        az_g=az_g,
        ax_raw_g=ax_raw_g,
        ay_raw_g=ay_raw_g,
        az_raw_g=az_raw_g,
        a_xy_raw_mps2=a_xy_raw_mps2,
        a_xy_mps2=a_xy_mps2,
        baseline_offset_x=baseline_offset_x,
        baseline_offset_y=baseline_offset_y,
        baseline_applied=baseline_applied,
        baseline_n_used=baseline_n_used,
        lpf_applied=lpf_applied,
        deadband_applied=deadband_applied,
        omega_rad_s=omega_rad_s,
        omega_deg_s=omega_deg_s,
        rpm=rpm,
        gz_dps=gz_dps,
        gyro_omega_rad_s=gyro_omega_rad_s,
        gyro_omega_deg_s=gyro_omega_deg_s,
        gyro_rpm=gyro_rpm,
        fs_hz=fs_hz,
        r_cm=r_cm,
    )


def render_accel_figure(
    fig: Figure,
    result: AccelRpmPipelineResult,
    params: AccelRpmParams,
    title: str,
    *,
    show_ax: bool = True,
    show_ay: bool = True,
    show_az: bool = True,
    show_gyro: bool = True,
) -> tuple[Axes, Axes, Axes, Axes] | None:
    """Render the 2x2 Accelerometer Centripetal RPM figure into ``fig``."""
    fig.clear()

    if len(result.t_s) == 0:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "No valid samples in the selected CSV file.",
            transform=ax.transAxes,
            ha="center",
            va="center",
            fontsize=11,
            color="#444444",
        )
        ax.set_xticks([])
        ax.set_yticks([])
        fig.suptitle(title, fontsize=11, fontweight="bold")
        return None

    axes = fig.subplots(2, 2, sharex=True)
    ax_acc: Axes = axes[0, 0]
    ax_xy: Axes = axes[0, 1]
    ax_omega: Axes = axes[1, 0]
    ax_rpm: Axes = axes[1, 1]

    t_s = result.t_s

    # ------------------------------------------------------------------
    # Panel 1 (0, 0): 3-Axis Accelerometer
    # ------------------------------------------------------------------
    use_g = params.accel_unit == ACCEL_UNIT_G
    unit_suffix = "g" if use_g else "m/s²"
    axis_specs = [
        (
            "ax",
            show_ax,
            result.ax_g if use_g else result.ax_mps2,
            result.ax_raw_g if use_g else result.ax_raw_mps2,
            "#d62728",
            "#fca5a5",
        ),
        (
            "ay",
            show_ay,
            result.ay_g if use_g else result.ay_mps2,
            result.ay_raw_g if use_g else result.ay_raw_mps2,
            "#2ca02c",
            "#86efac",
        ),
        (
            "az",
            show_az,
            result.az_g if use_g else result.az_mps2,
            result.az_raw_g if use_g else result.az_raw_mps2,
            "#1f77b4",
            "#93c5fd",
        ),
    ]

    plotted_any_axis = False
    for name, visible, proc_arr, raw_arr, col, raw_col in axis_specs:
        if not visible:
            continue
        plotted_any_axis = True
        if result.lpf_applied:
            ax_acc.plot(t_s, raw_arr, color=raw_col, lw=0.7, alpha=0.45, label=f"{name} (raw)")
            ax_acc.plot(t_s, proc_arr, color=col, lw=1.05, label=f"{name} (LPF)")
        else:
            ax_acc.plot(t_s, proc_arr, color=col, lw=0.95, label=f"{name} ({unit_suffix})")

    if not plotted_any_axis:
        ax_acc.text(
            0.5,
            0.5,
            "All accelerometer axes hidden in Plot Options.",
            transform=ax_acc.transAxes,
            ha="center",
            va="center",
            fontsize=9.5,
            color="#6b7280",
        )

    if result.lpf_applied:
        lpf_tag = f" [LPF {params.lowpass_cutoff_hz:.1f} Hz]"
    elif params.lowpass_enabled:
        lpf_tag = f" [LPF {params.lowpass_cutoff_hz:.1f} Hz skipped]"
    else:
        lpf_tag = ""

    ax_acc.axhline(0.0, color="#9ca3af", lw=0.6)
    ax_acc.set_title(f"1. 3-Axis Accelerometer{lpf_tag}", loc="left", fontsize=9, fontweight="bold")
    ax_acc.set_ylabel(f"Acceleration ({unit_suffix})", fontsize=8.5)
    ax_acc.grid(True, alpha=0.28)
    if plotted_any_axis:
        ax_acc.legend(loc="upper right", fontsize=7.5, ncol=2, framealpha=0.88)

    # ------------------------------------------------------------------
    # Panel 2 (0, 1): In-Plane Centripetal Magnitude (a_xy)
    # ------------------------------------------------------------------
    if result.baseline_applied or result.lpf_applied:
        ax_xy.plot(
            t_s,
            result.a_xy_raw_mps2,
            color="#9ca3af",
            lw=0.8,
            alpha=0.55,
            label="a_xy (raw)",
        )
    ax_xy.plot(
        t_s,
        result.a_xy_mps2,
        color="#ea580c",
        lw=1.35,
        label="a_xy (processed)" if (result.baseline_applied or result.lpf_applied) else "a_xy",
    )

    if params.deadband_enabled:
        db = max(0.0, float(params.deadband_mps2))
        ax_xy.axhspan(0.0, db, color="#ef4444", alpha=0.10)
        ax_xy.axhline(
            db,
            color="#dc2626",
            lw=1.0,
            ls=":",
            label=f"Deadband ({db:.2f} m/s²)",
        )

    peak_axy = _safe_nanmax(result.a_xy_mps2)
    xy_tags: list[str] = []
    if result.baseline_applied:
        xy_tags.append(f"Base n={result.baseline_n_used}")
    if result.lpf_applied:
        xy_tags.append(f"LPF {params.lowpass_cutoff_hz:.0f}Hz")
    xy_tag_str = f" [{', '.join(xy_tags)}]" if xy_tags else ""
    ax_xy.set_title(
        f"2. In-Plane a_xy{xy_tag_str} (Peak = {peak_axy:.2f} m/s²)",
        loc="left",
        fontsize=9,
        fontweight="bold",
    )
    ax_xy.set_ylabel("a_xy (m/s²)", fontsize=8.5)
    ax_xy.set_ylim(bottom=0.0)
    ax_xy.grid(True, alpha=0.28)
    ax_xy.legend(loc="upper right", fontsize=7.5, framealpha=0.88)

    # ------------------------------------------------------------------
    # Panel 3 (1, 0): Angular Velocity (ω from Accelerometer)
    # ------------------------------------------------------------------
    use_deg = params.angular_vel_unit == VEL_UNIT_DEG
    vel_unit = VEL_UNIT_DEG if use_deg else VEL_UNIT_RAD
    accel_omega = result.omega_deg_s if use_deg else result.omega_rad_s
    gyro_omega = result.gyro_omega_deg_s if use_deg else result.gyro_omega_rad_s

    if show_gyro and gyro_omega is not None:
        ax_omega.plot(
            t_s,
            gyro_omega,
            color="#2563eb",
            lw=1.25,
            alpha=0.85,
            label=f"Gyro |gz| ({vel_unit})",
        )
    ax_omega.plot(
        t_s,
        accel_omega,
        color="#9333ea",
        lw=1.55,
        label=f"Accel ω (r={result.r_cm:.2f} cm)",
    )

    peak_omega = _safe_nanmax(accel_omega)
    omega_title = f"3. Angular Velocity (ω) (Peak = {peak_omega:.1f} {vel_unit})"
    if show_gyro and gyro_omega is not None:
        peak_gyro_omega = _safe_nanmax(gyro_omega)
        omega_title = (
            f"3. Angular Velocity (ω) (Peak: Accel {peak_omega:.1f}, Gyro {peak_gyro_omega:.1f} {vel_unit})"
        )
    ax_omega.set_title(omega_title, loc="left", fontsize=9, fontweight="bold")
    ax_omega.set_ylabel(f"Angular Velocity ({vel_unit})", fontsize=8.5)
    ax_omega.set_xlabel("Time (s)", fontsize=8.5)
    ax_omega.set_ylim(bottom=0.0)
    ax_omega.grid(True, alpha=0.28)
    ax_omega.legend(loc="upper right", fontsize=7.5, framealpha=0.88)

    # ------------------------------------------------------------------
    # Panel 4 (1, 1): Spin Rate (RPM from Accelerometer)
    # ------------------------------------------------------------------
    if show_gyro and result.gyro_rpm is not None:
        ax_rpm.plot(
            t_s,
            result.gyro_rpm,
            color="#2563eb",
            lw=1.25,
            alpha=0.85,
            label="Gyro Spin (|gz|/6 RPM)",
        )
    ax_rpm.plot(
        t_s,
        result.rpm,
        color="#9333ea",
        lw=1.55,
        label=f"Accel Spin (r={result.r_cm:.2f} cm)",
    )

    peak_rpm = _safe_nanmax(result.rpm)
    if show_gyro and result.gyro_rpm is not None:
        peak_gyro_rpm = _safe_nanmax(result.gyro_rpm)
        rpm_title = f"4. Spin Rate (RPM) (Peak: Accel {peak_rpm:.1f} | Gyro {peak_gyro_rpm:.1f} RPM)"
    else:
        rpm_title = f"4. Spin Rate (RPM from Accel) (Peak = {peak_rpm:.1f} RPM)"

    ax_rpm.set_title(rpm_title, loc="left", fontsize=9, fontweight="bold")
    ax_rpm.set_ylabel("Spin Rate (RPM)", fontsize=8.5)
    ax_rpm.set_xlabel("Time (s)", fontsize=8.5)
    ax_rpm.set_ylim(bottom=-5.0)
    ax_rpm.grid(True, alpha=0.28)
    ax_rpm.legend(loc="upper right", fontsize=7.5, framealpha=0.88)

    if len(t_s) > 1 and t_s[-1] > t_s[0]:
        ax_rpm.set_xlim(float(t_s[0]), float(t_s[-1]))

    fig.suptitle(title, fontsize=11, fontweight="bold")
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.96), h_pad=1.5, w_pad=1.4)
    return ax_acc, ax_xy, ax_omega, ax_rpm


class AccelRpmViewerApp:
    """Interactive Tkinter + Matplotlib desktop explorer for Accelerometer Centripetal RPM."""

    def __init__(
        self,
        root: tk.Tk,
        root_dir: Path,
        entries: list[CsvEntry],
        skipped_count: int,
        preselect: Path | None = None,
    ) -> None:
        from matplotlib.backends.backend_tkagg import FigureCanvasTkAgg, NavigationToolbar2Tk

        self._canvas_cls = FigureCanvasTkAgg
        self._toolbar_cls = NavigationToolbar2Tk

        self.root = root
        self.root_dir = root_dir
        self.all_entries = entries
        self.skipped_count = skipped_count
        self.filtered_entries: list[CsvEntry] = list(entries)
        self.current_csv_index: int = -1

        self._df_cache: dict[Path, pd.DataFrame] = {}
        self._result_cache: dict[tuple[Path, AccelRpmParams], AccelRpmPipelineResult] = {}
        self._current_result: AccelRpmPipelineResult | None = None
        self._current_entry: CsvEntry | None = None

        self.params = AccelRpmParams()

        self.root.title("Smart Frisbee — Accelerometer Centripetal Spin Rate (RPM) Viewer")
        self.root.geometry("1520x940")
        self.root.minsize(1120, 720)

        self._build_ui()
        self._bind_shortcuts()
        self._populate_folder_options()
        self._apply_folder_filter(preselect=preselect)

    def _build_ui(self) -> None:
        self.root.columnconfigure(0, weight=0)
        self.root.columnconfigure(1, weight=1)
        self.root.rowconfigure(0, weight=1)
        self.root.rowconfigure(1, weight=0)

        # Left sidebar
        sidebar = ttk.Frame(self.root, padding=(10, 10, 6, 8))
        sidebar.grid(row=0, column=0, sticky="nsew")
        sidebar.columnconfigure(0, weight=1)
        sidebar.rowconfigure(4, weight=1)

        root_row = ttk.Frame(sidebar)
        root_row.grid(row=0, column=0, sticky="ew", pady=(0, 6))
        root_row.columnconfigure(0, weight=1)
        self.root_label_var = tk.StringVar(value=f"Root: {self.root_dir.name}")
        ttk.Label(root_row, textvariable=self.root_label_var, font=("Segoe UI", 9, "bold")).grid(
            row=0, column=0, sticky="w"
        )
        root_btns = ttk.Frame(root_row)
        root_btns.grid(row=0, column=1, sticky="e")
        ttk.Button(root_btns, text="Browse Folder…", command=self._browse_root_folder).grid(
            row=0, column=0, padx=(0, 4)
        )
        ttk.Button(root_btns, text="Open CSV…", command=self._open_csv_file).grid(
            row=0, column=1
        )

        ttk.Label(sidebar, text="Folder filter:", font=("Segoe UI", 9, "bold")).grid(
            row=1, column=0, sticky="w", pady=(0, 2)
        )
        self.folder_var = tk.StringVar(value=ALL_FOLDERS_LABEL)
        self.folder_combo = ttk.Combobox(
            sidebar,
            textvariable=self.folder_var,
            state="readonly",
            width=34,
        )
        self.folder_combo.grid(row=2, column=0, sticky="ew", pady=(0, 6))
        self.folder_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_folder_filter())

        ttk.Label(sidebar, text="CSV files:", font=("Segoe UI", 9, "bold")).grid(
            row=3, column=0, sticky="w", pady=(0, 2)
        )

        list_frame = ttk.Frame(sidebar)
        list_frame.grid(row=4, column=0, sticky="nsew")
        list_frame.columnconfigure(0, weight=1)
        list_frame.rowconfigure(0, weight=1)

        self.csv_listbox = tk.Listbox(
            list_frame,
            width=38,
            exportselection=False,
            activestyle="dotbox",
            font=("Consolas", 9),
        )
        y_scroll = ttk.Scrollbar(list_frame, orient="vertical", command=self.csv_listbox.yview)
        x_scroll = ttk.Scrollbar(list_frame, orient="horizontal", command=self.csv_listbox.xview)
        self.csv_listbox.configure(yscrollcommand=y_scroll.set, xscrollcommand=x_scroll.set)
        self.csv_listbox.grid(row=0, column=0, sticky="nsew")
        y_scroll.grid(row=0, column=1, sticky="ns")
        x_scroll.grid(row=1, column=0, sticky="ew")
        self.csv_listbox.bind("<<ListboxSelect>>", self._on_listbox_select)

        nav_frame = ttk.Frame(sidebar)
        nav_frame.grid(row=5, column=0, sticky="ew", pady=(6, 8))
        nav_frame.columnconfigure(1, weight=1)
        self.prev_csv_btn = ttk.Button(nav_frame, text="◀ Prev CSV", command=self.prev_csv, width=11)
        self.prev_csv_btn.grid(row=0, column=0, sticky="w")
        self.csv_index_var = tk.StringVar(value="0 / 0")
        ttk.Label(nav_frame, textvariable=self.csv_index_var, anchor="center").grid(
            row=0, column=1, sticky="ew"
        )
        self.next_csv_btn = ttk.Button(nav_frame, text="Next CSV ▶", command=self.next_csv, width=11)
        self.next_csv_btn.grid(row=0, column=2, sticky="e")

        self._build_param_panel(sidebar, row=6)
        self._build_display_panel(sidebar, row=7)

        self.discovery_var = tk.StringVar()
        self._refresh_discovery_label()
        ttk.Label(
            sidebar,
            textvariable=self.discovery_var,
            foreground="#555555",
            font=("Segoe UI", 8),
        ).grid(row=8, column=0, sticky="w", pady=(6, 0))

        # Right plot area
        right = ttk.Frame(self.root, padding=(4, 8, 10, 4))
        right.grid(row=0, column=1, sticky="nsew")
        right.columnconfigure(0, weight=1)
        right.rowconfigure(1, weight=1)

        self.fig = Figure(figsize=(11.5, 8.2), dpi=100)
        self.canvas = self._canvas_cls(self.fig, master=right)
        self.toolbar = self._toolbar_cls(self.canvas, right, pack_toolbar=False)
        self.toolbar.update()
        self.toolbar.grid(row=0, column=0, sticky="ew")

        self.canvas.get_tk_widget().grid(row=1, column=0, sticky="nsew")

        self.stats_var = tk.StringVar(value="Select a CSV file to inspect accelerometer centripetal RPM.")
        ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        ).grid(row=1, column=0, columnspan=2, sticky="ew")

    def _build_param_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Centripetal & Filter Parameters", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.r_cm_var = tk.StringVar(value=str(self.params.r_cm))
        self.accel_unit_var = tk.StringVar(value=self.params.accel_unit)
        self.vel_unit_var = tk.StringVar(value=self.params.angular_vel_unit)
        self.baseline_samples_var = tk.StringVar(value=str(self.params.baseline_samples))
        self.baseline_enabled_var = tk.BooleanVar(value=self.params.baseline_enabled)
        self.lpf_cutoff_var = tk.StringVar(value=str(self.params.lowpass_cutoff_hz))
        self.lpf_enabled_var = tk.BooleanVar(value=self.params.lowpass_enabled)
        self.deadband_mps2_var = tk.StringVar(value=str(self.params.deadband_mps2))
        self.deadband_enabled_var = tk.BooleanVar(value=self.params.deadband_enabled)

        self.r_cm_entry = ttk.Entry(box, textvariable=self.r_cm_var, width=14)
        self.accel_unit_combo = ttk.Combobox(
            box,
            textvariable=self.accel_unit_var,
            values=ACCEL_UNIT_OPTIONS,
            state="readonly",
            width=14,
        )
        self.vel_unit_combo = ttk.Combobox(
            box,
            textvariable=self.vel_unit_var,
            values=VEL_UNIT_OPTIONS,
            state="readonly",
            width=14,
        )
        self.baseline_samples_entry = ttk.Entry(box, textvariable=self.baseline_samples_var, width=14)
        self.lpf_cutoff_entry = ttk.Entry(box, textvariable=self.lpf_cutoff_var, width=14)
        self.deadband_entry = ttk.Entry(box, textvariable=self.deadband_mps2_var, width=14)

        r_idx = 0
        ttk.Label(box, text="Radial offset r (cm):", font=("Segoe UI", 9)).grid(
            row=r_idx, column=0, sticky="w", pady=1
        )
        self.r_cm_entry.grid(row=r_idx, column=1, sticky="ew", pady=1, padx=(6, 0))
        self.r_cm_entry.bind("<Return>", lambda _e: self._apply_params())
        r_idx += 1

        self.auto_r_btn = ttk.Button(
            box,
            text="Auto-Estimate r from Gyro",
            command=self._auto_estimate_r,
        )
        self.auto_r_btn.grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=(3, 4))
        r_idx += 1

        fields: list[tuple[str, tk.Widget]] = [
            ("Accel units:", self.accel_unit_combo),
            ("Angular vel units:", self.vel_unit_combo),
            ("Baseline samples:", self.baseline_samples_entry),
            ("LPF cutoff (Hz):", self.lpf_cutoff_entry),
            ("Deadband (m/s²):", self.deadband_entry),
        ]

        for label, widget in fields:
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(
                row=r_idx, column=0, sticky="w", pady=1
            )
            widget.grid(row=r_idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())
            r_idx += 1

        self.accel_unit_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())
        self.vel_unit_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())

        self.baseline_chk = ttk.Checkbutton(
            box,
            text="Enable Static Baseline Removal",
            variable=self.baseline_enabled_var,
            command=self._apply_params,
        )
        self.baseline_chk.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=(3, 0))
        r_idx += 1

        self.lpf_enabled_chk = ttk.Checkbutton(
            box,
            text="Enable Equiripple LPF",
            variable=self.lpf_enabled_var,
            command=self._apply_params,
        )
        self.lpf_enabled_chk.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=(2, 0))
        r_idx += 1

        self.deadband_chk = ttk.Checkbutton(
            box,
            text="Enable Deadband (< m/s² → 0 RPM)",
            variable=self.deadband_enabled_var,
            command=self._apply_params,
        )
        self.deadband_chk.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=(2, 0))
        r_idx += 1

        btn_row = ttk.Frame(box)
        btn_row.grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=(6, 0))
        btn_row.columnconfigure(0, weight=1)
        btn_row.columnconfigure(1, weight=1)
        ttk.Button(btn_row, text="Apply Params", command=self._apply_params).grid(
            row=0, column=0, sticky="ew", padx=(0, 3)
        )
        ttk.Button(btn_row, text="Reset Defaults", command=self._reset_params).grid(
            row=0, column=1, sticky="ew", padx=(3, 0)
        )

    def _build_display_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Plot Options", padding=(8, 4))
        box.grid(row=row, column=0, sticky="ew")

        self.show_ax_var = tk.BooleanVar(value=True)
        self.show_ay_var = tk.BooleanVar(value=True)
        self.show_az_var = tk.BooleanVar(value=True)
        self.show_gyro_var = tk.BooleanVar(value=True)

        ttk.Checkbutton(
            box,
            text="Show ax",
            variable=self.show_ax_var,
            command=self._redraw,
        ).grid(row=0, column=0, sticky="w")
        ttk.Checkbutton(
            box,
            text="Show ay",
            variable=self.show_ay_var,
            command=self._redraw,
        ).grid(row=1, column=0, sticky="w")
        ttk.Checkbutton(
            box,
            text="Show az",
            variable=self.show_az_var,
            command=self._redraw,
        ).grid(row=2, column=0, sticky="w")
        ttk.Checkbutton(
            box,
            text="Overlay Gyro |ω_z| & RPM",
            variable=self.show_gyro_var,
            command=self._redraw,
        ).grid(row=3, column=0, sticky="w")

    def _bind_shortcuts(self) -> None:
        self.root.bind("<Left>", self._on_left_key)
        self.root.bind("<Right>", self._on_right_key)
        self.root.bind("<Control-Left>", lambda _e: self.prev_csv())
        self.root.bind("<Control-Right>", lambda _e: self.next_csv())
        self.root.bind("<Prior>", lambda _e: self.prev_csv())
        self.root.bind("<Next>", lambda _e: self.next_csv())

    def _on_left_key(self, event: tk.Event) -> str | None:
        if isinstance(event.widget, (tk.Entry, ttk.Entry, ttk.Combobox)):
            return None
        self.prev_csv()
        return "break"

    def _on_right_key(self, event: tk.Event) -> str | None:
        if isinstance(event.widget, (tk.Entry, ttk.Entry, ttk.Combobox)):
            return None
        self.next_csv()
        return "break"

    def _parse_params_from_ui(self, *, require_valid_r: bool = True) -> AccelRpmParams | None:
        try:
            baseline_n = max(1, min(10000, int(float(self.baseline_samples_var.get()))))
            lpf_cutoff = max(0.1, float(self.lpf_cutoff_var.get()))
            deadband_mps2 = max(0.0, float(self.deadband_mps2_var.get()))
        except ValueError:
            self.stats_var.set("Invalid numeric parameter; keeping previous settings.")
            return None

        r_cm = self.params.r_cm
        if require_valid_r:
            try:
                r_raw = float(self.r_cm_var.get())
            except ValueError:
                self.stats_var.set("Invalid radial offset r (cm); keeping previous settings.")
                return None
            if not np.isfinite(r_raw):
                self.stats_var.set("Invalid radial offset r (cm); keeping previous settings.")
                return None
            r_cm = max(R_CM_MIN, min(R_CM_MAX, r_raw))

        accel_unit = self.accel_unit_var.get()
        if accel_unit not in ACCEL_UNIT_OPTIONS:
            accel_unit = ACCEL_UNIT_MPS2
        vel_unit = self.vel_unit_var.get()
        if vel_unit not in VEL_UNIT_OPTIONS:
            vel_unit = VEL_UNIT_RAD

        return AccelRpmParams(
            r_cm=r_cm,
            accel_unit=accel_unit,
            angular_vel_unit=vel_unit,
            baseline_samples=baseline_n,
            baseline_enabled=bool(self.baseline_enabled_var.get()),
            lowpass_enabled=bool(self.lpf_enabled_var.get()),
            lowpass_cutoff_hz=lpf_cutoff,
            deadband_enabled=bool(self.deadband_enabled_var.get()),
            deadband_mps2=deadband_mps2,
        )

    def _apply_params(self) -> None:
        parsed = self._parse_params_from_ui(require_valid_r=True)
        if parsed is None:
            return
        self.params = parsed
        self.r_cm_var.set(f"{parsed.r_cm:g}")
        self.baseline_samples_var.set(str(parsed.baseline_samples))
        self.lpf_cutoff_var.set(f"{parsed.lowpass_cutoff_hz:g}")
        self.deadband_mps2_var.set(f"{parsed.deadband_mps2:g}")
        self._recompute_current_csv()

    def _reset_params(self) -> None:
        self.params = AccelRpmParams()
        self.r_cm_var.set(str(self.params.r_cm))
        self.accel_unit_var.set(self.params.accel_unit)
        self.vel_unit_var.set(self.params.angular_vel_unit)
        self.baseline_samples_var.set(str(self.params.baseline_samples))
        self.baseline_enabled_var.set(self.params.baseline_enabled)
        self.lpf_cutoff_var.set(str(self.params.lowpass_cutoff_hz))
        self.lpf_enabled_var.set(self.params.lowpass_enabled)
        self.deadband_enabled_var.set(self.params.deadband_enabled)
        self.deadband_mps2_var.set(str(self.params.deadband_mps2))
        self._recompute_current_csv()

    def _auto_estimate_r(self) -> None:
        if self._current_entry is None:
            self.stats_var.set("Auto-Estimate r: load a CSV file first.")
            return

        parsed = self._parse_params_from_ui(require_valid_r=False)
        if parsed is None:
            return
        self.params = parsed
        df = self._get_dataframe(self._current_entry.path)
        res = self._get_pipeline_result(self._current_entry, df)
        self._current_result = res

        r_est, _n_valid, msg = estimate_radius_from_gyro(res.a_xy_mps2, res.gz_dps)
        if r_est is None:
            self.stats_var.set(msg)
            return

        self.r_cm_var.set(f"{r_est:.3f}")
        self.params = AccelRpmParams(
            r_cm=round(r_est, 4),
            accel_unit=parsed.accel_unit,
            angular_vel_unit=parsed.angular_vel_unit,
            baseline_samples=parsed.baseline_samples,
            baseline_enabled=parsed.baseline_enabled,
            lowpass_enabled=parsed.lowpass_enabled,
            lowpass_cutoff_hz=parsed.lowpass_cutoff_hz,
            deadband_enabled=parsed.deadband_enabled,
            deadband_mps2=parsed.deadband_mps2,
        )
        self._recompute_current_csv(status_prefix=f"{msg}   |   ")

    def _browse_root_folder(self) -> None:
        chosen = filedialog.askdirectory(
            initialdir=str(self.root_dir),
            title="Select Folder Containing Smart Frisbee CSVs",
        )
        if not chosen:
            return
        new_root = Path(chosen).resolve()
        entries, skipped = discover_accel_csvs(new_root)
        if not entries:
            self.stats_var.set(f"No accelerometer CSVs found under {new_root} ({skipped} skipped).")
            return
        self.root_dir = new_root
        self.all_entries = entries
        self.skipped_count = skipped
        self.root_label_var.set(f"Root: {new_root.name}")
        self._refresh_discovery_label()
        self._populate_folder_options()
        self._apply_folder_filter()

    def _open_csv_file(self) -> None:
        chosen = filedialog.askopenfilename(
            initialdir=str(self.root_dir),
            title="Open Smart Frisbee CSV",
            filetypes=[("CSV files", "*.csv"), ("All files", "*.*")],
        )
        if not chosen:
            return
        csv_path = Path(chosen).resolve()
        if not has_required_columns(csv_path):
            self.stats_var.set(
                f"Selected CSV is missing required accelerometer columns (timestamp_ms + ax/ay/az): {csv_path.name}"
            )
            return

        for entry in self.all_entries:
            if entry.path.resolve() == csv_path:
                if self.folder_var.get() not in (ALL_FOLDERS_LABEL, entry.folder):
                    self.folder_var.set(ALL_FOLDERS_LABEL)
                self._apply_folder_filter(preselect=csv_path)
                return

        parent_dir = csv_path.parent
        entries, skipped = discover_accel_csvs(parent_dir)
        if not any(entry.path.resolve() == csv_path for entry in entries):
            entries.append(CsvEntry(path=csv_path, rel_path=csv_path.name, folder="(root)"))
            entries.sort(key=lambda item: _natural_sort_key(item.rel_path))

        self.root_dir = parent_dir
        self.all_entries = entries
        self.skipped_count = skipped
        self.root_label_var.set(f"Root: {parent_dir.name}")
        self._refresh_discovery_label()
        self._populate_folder_options()
        self._apply_folder_filter(preselect=csv_path)

    def _refresh_discovery_label(self) -> None:
        self.discovery_var.set(f"{len(self.all_entries)} accel CSVs ({self.skipped_count} skipped)")

    def _populate_folder_options(self) -> None:
        folders = sorted({entry.folder for entry in self.all_entries}, key=_natural_sort_key)
        self.folder_combo["values"] = [ALL_FOLDERS_LABEL, *folders]
        self.folder_var.set(ALL_FOLDERS_LABEL)

    def _apply_folder_filter(self, preselect: Path | None = None) -> None:
        selected_folder = self.folder_var.get()
        if selected_folder == ALL_FOLDERS_LABEL:
            self.filtered_entries = list(self.all_entries)
        else:
            self.filtered_entries = [
                entry for entry in self.all_entries if entry.folder == selected_folder
            ]

        self.csv_listbox.delete(0, tk.END)
        for entry in self.filtered_entries:
            display = entry.rel_path if selected_folder == ALL_FOLDERS_LABEL else entry.path.name
            self.csv_listbox.insert(tk.END, display)

        if not self.filtered_entries:
            self.current_csv_index = -1
            self._update_csv_nav_state()
            self._show_empty("No accelerometer CSV files in the selected folder.")
            return

        target_idx = 0
        if preselect is not None:
            resolved = preselect.resolve()
            for idx, entry in enumerate(self.filtered_entries):
                if entry.path.resolve() == resolved:
                    target_idx = idx
                    break

        self._select_csv_index(target_idx)

    def _select_csv_index(self, index: int) -> None:
        if not (0 <= index < len(self.filtered_entries)):
            return
        self.current_csv_index = index
        self.csv_listbox.selection_clear(0, tk.END)
        self.csv_listbox.selection_set(index)
        self.csv_listbox.activate(index)
        self.csv_listbox.see(index)
        self._update_csv_nav_state()
        self._load_csv(self.filtered_entries[index])

    def _update_csv_nav_state(self) -> None:
        total = len(self.filtered_entries)
        if total == 0 or self.current_csv_index < 0:
            self.csv_index_var.set("0 / 0")
            self.prev_csv_btn.configure(state="disabled")
            self.next_csv_btn.configure(state="disabled")
            return
        self.csv_index_var.set(f"{self.current_csv_index + 1} / {total}")
        self.prev_csv_btn.configure(state="normal" if self.current_csv_index > 0 else "disabled")
        self.next_csv_btn.configure(state="normal" if self.current_csv_index < total - 1 else "disabled")

    def _on_listbox_select(self, _event: tk.Event) -> None:
        sel = self.csv_listbox.curselection()
        if not sel:
            return
        idx = int(sel[0])
        if idx != self.current_csv_index:
            self.current_csv_index = idx
            self._update_csv_nav_state()
            self._load_csv(self.filtered_entries[idx])

    def prev_csv(self) -> None:
        if self.current_csv_index > 0:
            self._select_csv_index(self.current_csv_index - 1)

    def next_csv(self) -> None:
        if 0 <= self.current_csv_index < len(self.filtered_entries) - 1:
            self._select_csv_index(self.current_csv_index + 1)

    def _get_dataframe(self, path: Path) -> pd.DataFrame:
        cached = self._df_cache.get(path)
        if cached is not None:
            return cached
        df = pd.read_csv(path)
        self._df_cache[path] = df
        return df

    def _get_pipeline_result(self, entry: CsvEntry, df: pd.DataFrame) -> AccelRpmPipelineResult:
        key = (entry.path, self.params)
        cached = self._result_cache.get(key)
        if cached is not None:
            return cached
        res = compute_accel_rpm(df, self.params)
        self._result_cache[key] = res
        return res

    def _load_csv(self, entry: CsvEntry) -> None:
        self._current_entry = entry
        try:
            df = self._get_dataframe(entry.path)
            result = self._get_pipeline_result(entry, df)
        except Exception as exc:
            self._current_result = None
            self._show_empty(f"Failed to process {entry.rel_path}:\n{exc}")
            self.stats_var.set(f"Error: {exc}")
            return

        self._current_result = result
        self._redraw()

    def _recompute_current_csv(self, status_prefix: str = "") -> None:
        if self._current_entry is None:
            return
        try:
            df = self._get_dataframe(self._current_entry.path)
            result = self._get_pipeline_result(self._current_entry, df)
        except Exception as exc:
            self._current_result = None
            self._show_empty(f"Failed to process {self._current_entry.rel_path}:\n{exc}")
            self.stats_var.set(f"Error: {exc}")
            return

        self._current_result = result
        self._redraw(status_prefix=status_prefix)

    def _redraw(self, status_prefix: str = "") -> None:
        if self._current_entry is None or self._current_result is None:
            return

        res = self._current_result
        entry = self._current_entry
        n_samples = len(res.t_s)
        dur = float(res.t_s[-1] - res.t_s[0]) if n_samples > 1 else 0.0

        use_deg = self.params.angular_vel_unit == VEL_UNIT_DEG
        vel_unit = VEL_UNIT_DEG if use_deg else VEL_UNIT_RAD
        peak_axy = _safe_nanmax(res.a_xy_mps2)
        peak_omega = _safe_nanmax(res.omega_deg_s if use_deg else res.omega_rad_s)
        peak_accel_rpm = _safe_nanmax(res.rpm)

        gyro_part = ""
        if res.gyro_rpm is not None:
            gyro_part = f"   |   Peak Gyro RPM: {_safe_nanmax(res.gyro_rpm):.1f}"

        tags: list[str] = []
        if self.params.lowpass_enabled:
            tags.append(
                f"LPF: {self.params.lowpass_cutoff_hz:.1f} Hz"
                if res.lpf_applied
                else "LPF: skipped (≥Nyq)"
            )
        if res.baseline_applied:
            tags.append(f"Baseline: n={res.baseline_n_used}")
        if res.deadband_applied:
            tags.append(f"Deadband: <{self.params.deadband_mps2:.2f} m/s²")
        tag_str = ("   |   " + " | ".join(tags)) if tags else ""

        self.stats_var.set(
            f"{status_prefix}{entry.rel_path}   |   Samples: {n_samples:,}   |   "
            f"Duration: {dur:.2f} s   |   fs: {res.fs_hz:.1f} Hz   |   "
            f"r: {res.r_cm:.3f} cm   |   Peak a_xy: {peak_axy:.2f} m/s²   |   "
            f"Peak ω: {peak_omega:.1f} {vel_unit}   |   "
            f"Peak Accel RPM: {peak_accel_rpm:.1f}{gyro_part}{tag_str}"
        )

        title = f"{entry.rel_path} — Accelerometer Centripetal Spin Rate (r={res.r_cm:.2f} cm)"
        render_accel_figure(
            self.fig,
            res,
            self.params,
            title,
            show_ax=self.show_ax_var.get(),
            show_ay=self.show_ay_var.get(),
            show_az=self.show_az_var.get(),
            show_gyro=self.show_gyro_var.get(),
        )
        self.toolbar.update()
        self.canvas.draw_idle()

    def _show_empty(self, message: str) -> None:
        self.fig.clear()
        ax = self.fig.add_subplot(1, 1, 1)
        ax.text(0.5, 0.5, message, transform=ax.transAxes, ha="center", va="center", fontsize=11)
        ax.set_xticks([])
        ax.set_yticks([])
        self.canvas.draw_idle()


def main(argv: list[str] | None = None) -> int:
    """Launch the interactive Accelerometer Centripetal Spin Rate (RPM) Viewer."""
    matplotlib.use("TkAgg")
    args = sys.argv[1:] if argv is None else argv
    target_arg = args[0] if args else None
    root_dir, preselect = resolve_target(target_arg)

    if not root_dir.exists():
        print(f"Error: Data directory not found: {root_dir}", file=sys.stderr)
        return 1

    entries, skipped_count = discover_accel_csvs(root_dir)
    if not entries:
        print(
            f"Error: No accelerometer CSV files found in {root_dir} "
            f"({skipped_count} non-accel CSVs skipped).",
            file=sys.stderr,
        )
        return 1

    root = tk.Tk()
    AccelRpmViewerApp(
        root,
        root_dir=root_dir,
        entries=entries,
        skipped_count=skipped_count,
        preselect=preselect,
    )
    root.mainloop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
