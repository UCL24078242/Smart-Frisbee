"""Interactive Tkinter + Matplotlib visualizer for Raw 9-DoF Gyroscope & Orientation.

Inspects raw gyroscope angular rates (``gx_dps``, ``gy_dps``, ``gz_dps``),
integrated Roll/Pitch/Yaw orientation (Complementary Filter matching
``frisbee_analyzer/io.py`` or Pure Gyro Integration), spin rate in RPM, and
ICM-42686-P ±4000 °/s saturation diagnostics.
"""

from __future__ import annotations

import csv
from dataclasses import dataclass
import math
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
REQUIRED_COLUMNS: tuple[str, ...] = ("timestamp_ms", "gx_dps", "gy_dps", "gz_dps")
ACCEL_MPS2_COLUMNS: tuple[str, ...] = ("ax_mps2", "ay_mps2", "az_mps2")
ACCEL_G_COLUMNS: tuple[str, ...] = ("ax_g", "ay_g", "az_g")

G_MPS2 = 9.80665
GYRO_CEILING_DPS = 4000.0
GYRO_CEILING_RPM = GYRO_CEILING_DPS / 6.0
ALL_FOLDERS_LABEL = "All folders"

METHOD_COMPLEMENTARY = "Complementary Filter (Gyro + Accel)"
METHOD_PURE_GYRO = "Pure Gyro Integration"
METHOD_OPTIONS: tuple[str, ...] = (METHOD_COMPLEMENTARY, METHOD_PURE_GYRO)


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing raw gyroscope columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class GyroViewerParams:
    """Parameters governing gyro preprocessing, orientation, and saturation."""

    method: str = "complementary"
    alpha: float = 0.98
    bias_removal_enabled: bool = False
    bias_samples: int = 50
    lowpass_enabled: bool = False
    lowpass_cutoff_hz: float = 30.0
    sat_thresh_dps: float = 3980.0


@dataclass
class GyroPipelineResult:
    """Complete output of the gyroscope preprocessing and orientation pipeline."""

    t_s: np.ndarray
    dt_s: np.ndarray
    fs_hz: float
    gx_raw: np.ndarray
    gy_raw: np.ndarray
    gz_raw: np.ndarray
    gx: np.ndarray
    gy: np.ndarray
    gz: np.ndarray
    bias_applied: bool
    bias_dps: tuple[float, float, float]
    lpf_applied: bool
    has_accel: bool
    accel_source: str | None
    effective_method: str
    fallback_to_pure_gyro: bool
    roll_deg: np.ndarray
    pitch_deg: np.ndarray
    yaw_deg: np.ndarray
    sat_gx: np.ndarray
    sat_gy: np.ndarray
    sat_gz: np.ndarray
    sat_any: np.ndarray
    sat_count_total: int
    sat_counts_per_axis: tuple[int, int, int]


def _natural_sort_key(text: str) -> list[int | str]:
    """Order embedded integers numerically so flight_2 precedes flight_10."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def has_required_columns(csv_path: Path) -> bool:
    """Return True if the CSV header contains timestamp_ms, gx_dps, gy_dps, gz_dps."""
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
            header = next(csv.reader(handle), None)
    except (OSError, UnicodeDecodeError):
        return False

    if not header:
        return False

    columns = {col.strip() for col in header}
    return set(REQUIRED_COLUMNS).issubset(columns)


def discover_gyro_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Recursively find CSVs with gyroscope columns under ``root_dir``."""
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


def _sanitize_signal(arr: np.ndarray) -> np.ndarray:
    """Interpolate non-finite samples so filtering and integration stay finite."""
    if np.all(np.isfinite(arr)):
        return arr.astype(float, copy=True)
    valid = np.isfinite(arr)
    if not np.any(valid):
        return np.zeros_like(arr, dtype=float)
    return np.interp(
        np.arange(len(arr), dtype=float),
        np.flatnonzero(valid),
        arr[valid].astype(float),
    )


def _extract_accel_mps2(
    df: pd.DataFrame,
) -> tuple[np.ndarray | None, np.ndarray | None, np.ndarray | None, str | None]:
    """Return ``(ax, ay, az, source)`` in m/s^2 if accelerometer columns exist."""
    if all(col in df.columns for col in ACCEL_MPS2_COLUMNS):
        ax = pd.to_numeric(df["ax_mps2"], errors="coerce").to_numpy(dtype=float)
        ay = pd.to_numeric(df["ay_mps2"], errors="coerce").to_numpy(dtype=float)
        az = pd.to_numeric(df["az_mps2"], errors="coerce").to_numpy(dtype=float)
        if np.any(np.isfinite(ax) & np.isfinite(ay) & np.isfinite(az)):
            return ax, ay, az, "mps2"

    if all(col in df.columns for col in ACCEL_G_COLUMNS):
        ax = pd.to_numeric(df["ax_g"], errors="coerce").to_numpy(dtype=float) * G_MPS2
        ay = pd.to_numeric(df["ay_g"], errors="coerce").to_numpy(dtype=float) * G_MPS2
        az = pd.to_numeric(df["az_g"], errors="coerce").to_numpy(dtype=float) * G_MPS2
        if np.any(np.isfinite(ax) & np.isfinite(ay) & np.isfinite(az)):
            return ax, ay, az, "g"

    return None, None, None, None


def _wrap_180_array(angles_deg: np.ndarray) -> np.ndarray:
    """Wrap angle array into ``[-180, 180)``."""
    return ((angles_deg + 180.0) % 360.0) - 180.0


def wrap_and_break_180(t_s: np.ndarray, angles_deg: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Wrap angles into ``[-180, 180)`` and insert NaNs across >180 deg wrap jumps."""
    wrapped = _wrap_180_array(angles_deg)
    n = len(wrapped)
    if n < 2:
        return t_s, wrapped

    diffs = np.abs(np.diff(wrapped))
    jump_indices = np.flatnonzero(
        np.isfinite(diffs)
        & (diffs > 180.0)
        & np.isfinite(wrapped[:-1])
        & np.isfinite(wrapped[1:])
    )
    if len(jump_indices) == 0:
        return t_s, wrapped

    insert_pos = jump_indices + 1
    t_mid = 0.5 * (t_s[jump_indices] + t_s[jump_indices + 1])
    nan_vals = np.full(len(jump_indices), np.nan, dtype=float)
    return np.insert(t_s, insert_pos, t_mid), np.insert(wrapped, insert_pos, nan_vals)


def _integrate_complementary(
    gx: np.ndarray,
    gy: np.ndarray,
    gz: np.ndarray,
    ax: np.ndarray,
    ay: np.ndarray,
    az: np.ndarray,
    dt_s: np.ndarray,
    alpha: float,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Complementary filter in unwrapped space matching ``frisbee_analyzer/io.py``."""
    n = len(gx)
    roll = np.zeros(n, dtype=float)
    pitch = np.zeros(n, dtype=float)
    yaw = np.zeros(n, dtype=float)
    if n == 0:
        return roll, pitch, yaw

    if math.isfinite(ax[0]) and math.isfinite(ay[0]) and math.isfinite(az[0]):
        roll[0] = math.degrees(math.atan2(ay[0], az[0]))
        pitch[0] = math.degrees(math.atan2(-ax[0], math.hypot(ay[0], az[0])))

    for i in range(1, n):
        dt = float(dt_s[i])
        r_gyro = roll[i - 1] + float(gx[i]) * dt
        p_gyro = pitch[i - 1] + float(gy[i]) * dt
        axi, ayi, azi = float(ax[i]), float(ay[i]), float(az[i])
        if math.isfinite(axi) and math.isfinite(ayi) and math.isfinite(azi):
            amag_g = math.sqrt(axi * axi + ayi * ayi + azi * azi) / G_MPS2
            if 0.75 <= amag_g <= 1.25:
                r_acc = math.degrees(math.atan2(ayi, azi))
                p_acc = math.degrees(math.atan2(-axi, math.hypot(ayi, azi)))
                # Fuse via shortest signed delta so unwrapped angles stay continuous across +-180 deg.
                delta_r = ((r_acc - r_gyro + 180.0) % 360.0) - 180.0
                delta_p = ((p_acc - p_gyro + 180.0) % 360.0) - 180.0
                roll[i] = r_gyro + (1.0 - alpha) * delta_r
                pitch[i] = p_gyro + (1.0 - alpha) * delta_p
            else:
                roll[i] = r_gyro
                pitch[i] = p_gyro
        else:
            roll[i] = r_gyro
            pitch[i] = p_gyro
        yaw[i] = yaw[i - 1] + float(gz[i]) * dt

    return roll, pitch, yaw


def _integrate_pure_gyro(
    gx: np.ndarray,
    gy: np.ndarray,
    gz: np.ndarray,
    dt_s: np.ndarray,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Cumulative trapezoidal integration starting at 0.0 deg on all three axes."""
    n = len(gx)
    roll = np.zeros(n, dtype=float)
    pitch = np.zeros(n, dtype=float)
    yaw = np.zeros(n, dtype=float)
    if n > 1:
        roll[1:] = np.cumsum(0.5 * (gx[:-1] + gx[1:]) * dt_s[1:])
        pitch[1:] = np.cumsum(0.5 * (gy[:-1] + gy[1:]) * dt_s[1:])
        yaw[1:] = np.cumsum(0.5 * (gz[:-1] + gz[1:]) * dt_s[1:])
    return roll, pitch, yaw


def compute_gyro_pipeline(df: pd.DataFrame, params: GyroViewerParams) -> GyroPipelineResult:
    """Run bias removal, Equiripple LPF, orientation integration, and saturation checks."""
    work = df.copy()
    for col in REQUIRED_COLUMNS:
        work[col] = pd.to_numeric(work[col], errors="coerce")
    for col in (*ACCEL_MPS2_COLUMNS, *ACCEL_G_COLUMNS):
        if col in work.columns:
            work[col] = pd.to_numeric(work[col], errors="coerce")

    work = work.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = work["timestamp_ms"].to_numpy(dtype=float)
    n = len(millis)

    if n == 0:
        empty = np.array([], dtype=float)
        empty_bool = np.array([], dtype=bool)
        eff_method = "pure_gyro" if params.method == "pure_gyro" else "complementary"
        return GyroPipelineResult(
            t_s=empty,
            dt_s=empty,
            fs_hz=300.0,
            gx_raw=empty,
            gy_raw=empty,
            gz_raw=empty,
            gx=empty,
            gy=empty,
            gz=empty,
            bias_applied=False,
            bias_dps=(0.0, 0.0, 0.0),
            lpf_applied=False,
            has_accel=False,
            accel_source=None,
            effective_method=eff_method,
            fallback_to_pure_gyro=False,
            roll_deg=empty,
            pitch_deg=empty,
            yaw_deg=empty,
            sat_gx=empty_bool,
            sat_gy=empty_bool,
            sat_gz=empty_bool,
            sat_any=empty_bool,
            sat_count_total=0,
            sat_counts_per_axis=(0, 0, 0),
        )

    t_s, _dt_ms, dt_s = _compute_dt_columns(millis)
    pos_dt = dt_s[dt_s > 0]
    fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
    if not np.isfinite(fs_hz) or fs_hz <= 0.0:
        fs_hz = 300.0

    gx_raw = work["gx_dps"].to_numpy(dtype=float)
    gy_raw = work["gy_dps"].to_numpy(dtype=float)
    gz_raw = work["gz_dps"].to_numpy(dtype=float)

    gx = _sanitize_signal(gx_raw)
    gy = _sanitize_signal(gy_raw)
    gz = _sanitize_signal(gz_raw)

    bias_applied = False
    bias_dps = (0.0, 0.0, 0.0)
    if params.bias_removal_enabled:
        k = min(max(1, int(params.bias_samples)), n)
        bx = float(np.median(gx[:k]))
        by = float(np.median(gy[:k]))
        bz = float(np.median(gz[:k]))
        gx = gx - bx
        gy = gy - by
        gz = gz - bz
        bias_applied = True
        bias_dps = (bx, by, bz)

    lpf_applied = False
    if params.lowpass_enabled and params.lowpass_cutoff_hz > 0.0:
        gx_f, ok_x = apply_lowpass_equiripple(gx, fs_hz, float(params.lowpass_cutoff_hz))
        gy_f, ok_y = apply_lowpass_equiripple(gy, fs_hz, float(params.lowpass_cutoff_hz))
        gz_f, ok_z = apply_lowpass_equiripple(gz, fs_hz, float(params.lowpass_cutoff_hz))
        if ok_x and ok_y and ok_z:
            gx, gy, gz = gx_f, gy_f, gz_f
            lpf_applied = True

    sat_thresh = max(1.0, float(params.sat_thresh_dps))
    sat_gx = np.isfinite(gx_raw) & (np.abs(gx_raw) >= sat_thresh)
    sat_gy = np.isfinite(gy_raw) & (np.abs(gy_raw) >= sat_thresh)
    sat_gz = np.isfinite(gz_raw) & (np.abs(gz_raw) >= sat_thresh)
    sat_any = sat_gx | sat_gy | sat_gz

    ax, ay, az, accel_source = _extract_accel_mps2(work)
    has_accel = ax is not None and ay is not None and az is not None

    wants_complementary = params.method != "pure_gyro"
    if wants_complementary and has_accel:
        assert ax is not None and ay is not None and az is not None
        alpha = min(0.9999, max(0.5, float(params.alpha)))
        roll_deg, pitch_deg, yaw_deg = _integrate_complementary(
            gx, gy, gz, ax, ay, az, dt_s, alpha
        )
        effective_method = "complementary"
        fallback_to_pure_gyro = False
    else:
        roll_deg, pitch_deg, yaw_deg = _integrate_pure_gyro(gx, gy, gz, dt_s)
        effective_method = "pure_gyro"
        fallback_to_pure_gyro = wants_complementary and not has_accel

    return GyroPipelineResult(
        t_s=t_s,
        dt_s=dt_s,
        fs_hz=fs_hz,
        gx_raw=gx_raw,
        gy_raw=gy_raw,
        gz_raw=gz_raw,
        gx=gx,
        gy=gy,
        gz=gz,
        bias_applied=bias_applied,
        bias_dps=bias_dps,
        lpf_applied=lpf_applied,
        has_accel=has_accel,
        accel_source=accel_source,
        effective_method=effective_method,
        fallback_to_pure_gyro=fallback_to_pure_gyro,
        roll_deg=roll_deg,
        pitch_deg=pitch_deg,
        yaw_deg=yaw_deg,
        sat_gx=sat_gx,
        sat_gy=sat_gy,
        sat_gz=sat_gz,
        sat_any=sat_any,
        sat_count_total=int(np.sum(sat_any)),
        sat_counts_per_axis=(int(np.sum(sat_gx)), int(np.sum(sat_gy)), int(np.sum(sat_gz))),
    )


def render_gyro_figure(
    fig: Figure,
    result: GyroPipelineResult,
    params: GyroViewerParams,
    title: str,
    *,
    show_gx: bool = True,
    show_gy: bool = True,
    show_gz: bool = True,
    wrap_angles: bool = False,
    signed_rpm: bool = False,
    show_saturation: bool = True,
) -> tuple[Axes, Axes, Axes, Axes] | None:
    """Render the 2x2 gyro rates, Roll/Pitch, Yaw, and Spin Rate figure into ``fig``."""
    fig.clear()

    if len(result.t_s) == 0:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "No valid samples in the selected CSV.",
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
    ax_rates: Axes = axes[0, 0]
    ax_rp: Axes = axes[0, 1]
    ax_yaw: Axes = axes[1, 0]
    ax_rpm: Axes = axes[1, 1]

    # ------------------------------------------------------------------
    # Panel 1 (0, 0): Gyro Angular Rates (°/s)
    # ------------------------------------------------------------------
    axis_specs = [
        (show_gx, result.gx, result.gx_raw, result.sat_gx, "#d62728", "#fca5a5", "gx_dps (Roll rate)"),
        (show_gy, result.gy, result.gy_raw, result.sat_gy, "#2ca02c", "#86efac", "gy_dps (Pitch rate)"),
        (show_gz, result.gz, result.gz_raw, result.sat_gz, "#1f77b4", "#93c5fd", "gz_dps (Yaw rate)"),
    ]

    any_visible = False
    max_visible_abs = 0.0
    any_visible_clips = False
    sat_legend_added = False

    for visible, g_proc, g_raw, sat_mask, color, raw_color, label in axis_specs:
        if not visible:
            continue
        any_visible = True
        if result.lpf_applied:
            ax_rates.plot(result.t_s, g_raw, color=raw_color, lw=0.7, alpha=0.45, label=f"{label.split()[0]} (raw)")
            ax_rates.plot(result.t_s, g_proc, color=color, lw=1.05, label=f"{label} [LPF]")
        else:
            ax_rates.plot(result.t_s, g_proc, color=color, lw=1.0, label=label)

        finite_raw = g_raw[np.isfinite(g_raw)]
        finite_proc = g_proc[np.isfinite(g_proc)]
        if len(finite_raw) > 0:
            max_visible_abs = max(max_visible_abs, float(np.max(np.abs(finite_raw))))
        if len(finite_proc) > 0:
            max_visible_abs = max(max_visible_abs, float(np.max(np.abs(finite_proc))))

        if show_saturation and np.any(sat_mask):
            any_visible_clips = True
            sat_label = f"Saturated (|g| ≥ {params.sat_thresh_dps:.0f} °/s)" if not sat_legend_added else None
            sat_legend_added = True
            ax_rates.scatter(
                result.t_s[sat_mask],
                g_proc[sat_mask],
                color="#dc2626",
                marker="o",
                s=22,
                zorder=5,
                label=sat_label,
            )

    if any_visible:
        if show_saturation and (any_visible_clips or max_visible_abs >= 0.5 * params.sat_thresh_dps):
            ax_rates.axhline(
                GYRO_CEILING_DPS,
                color="#dc2626",
                lw=1.1,
                ls="--",
                alpha=0.8,
                label=f"±{GYRO_CEILING_DPS:.0f} °/s limit",
            )
            ax_rates.axhline(-GYRO_CEILING_DPS, color="#dc2626", lw=1.1, ls="--", alpha=0.8)
        ax_rates.legend(loc="upper right", fontsize=7.4, ncol=2, framealpha=0.85)
    else:
        ax_rates.text(
            0.5,
            0.5,
            "All gyro axes hidden (enable in Plot Options).",
            transform=ax_rates.transAxes,
            ha="center",
            va="center",
            fontsize=9.5,
            color="#555555",
        )

    rate_tags: list[str] = []
    if result.bias_applied:
        rate_tags.append(f"Bias -{params.bias_samples}n")
    if result.lpf_applied:
        rate_tags.append(f"LPF {params.lowpass_cutoff_hz:.1f} Hz")
    elif params.lowpass_enabled:
        rate_tags.append(f"LPF {params.lowpass_cutoff_hz:.1f} Hz skipped")
    rate_tag_str = f" [{' | '.join(rate_tags)}]" if rate_tags else ""

    ax_rates.set_title(
        f"1. Gyro Angular Rates (°/s){rate_tag_str}",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_rates.set_ylabel("Angular Rate (°/s)", fontsize=8.5)
    ax_rates.grid(True, alpha=0.28)

    # ------------------------------------------------------------------
    # Panel 2 (0, 1): Roll & Pitch Orientation (°)
    # ------------------------------------------------------------------
    if wrap_angles:
        t_roll, roll_plot = wrap_and_break_180(result.t_s, result.roll_deg)
        t_pitch, pitch_plot = wrap_and_break_180(result.t_s, result.pitch_deg)
        wrap_tag = "Wrapped ±180°"
    else:
        t_roll, roll_plot = result.t_s, result.roll_deg
        t_pitch, pitch_plot = result.t_s, result.pitch_deg
        wrap_tag = "Unwrapped"

    ax_rp.plot(t_roll, roll_plot, color="#d62728", lw=1.2, label="Roll (X)")
    ax_rp.plot(t_pitch, pitch_plot, color="#2ca02c", lw=1.2, label="Pitch (Y)")
    ax_rp.axhline(0.0, color="#94a3b8", lw=0.7, ls=":")
    if wrap_angles:
        ax_rp.set_ylim(-195.0, 195.0)

    if result.effective_method == "complementary":
        badge_msg = f"Complementary α={params.alpha:.4g} | {wrap_tag}"
        badge_edge, badge_face = "#15803d", "#dcfce7"
    elif result.fallback_to_pure_gyro:
        badge_msg = f"Pure Gyro (fallback: no accel) | {wrap_tag}"
        badge_edge, badge_face = "#b45309", "#fef3c7"
    else:
        badge_msg = f"Pure Gyro | {wrap_tag}"
        badge_edge, badge_face = "#1d4ed8", "#dbeafe"

    ax_rp.text(
        0.02,
        0.96,
        badge_msg,
        transform=ax_rp.transAxes,
        va="top",
        ha="left",
        fontsize=7.8,
        fontweight="bold",
        color=badge_edge,
        bbox=dict(boxstyle="round,pad=0.25", facecolor=badge_face, edgecolor=badge_edge, alpha=0.92),
    )
    ax_rp.set_title("2. Roll & Pitch Orientation (°)", loc="left", fontsize=9.5, fontweight="bold")
    ax_rp.set_ylabel("Angle (°)", fontsize=8.5)
    ax_rp.grid(True, alpha=0.28)
    ax_rp.legend(loc="upper right", fontsize=7.5, framealpha=0.85)

    # ------------------------------------------------------------------
    # Panel 3 (1, 0): Yaw Orientation (°)
    # ------------------------------------------------------------------
    net_yaw_deg = float(result.yaw_deg[-1] - result.yaw_deg[0])
    net_rev = net_yaw_deg / 360.0
    peak_yaw_deg = float(result.yaw_deg[int(np.argmax(np.abs(result.yaw_deg)))])

    if wrap_angles:
        t_yaw, yaw_plot = wrap_and_break_180(result.t_s, result.yaw_deg)
        ax_yaw.set_ylim(-195.0, 195.0)
    else:
        t_yaw, yaw_plot = result.t_s, result.yaw_deg

    ax_yaw.plot(t_yaw, yaw_plot, color="#1f77b4", lw=1.3, label="Yaw (Z)")
    ax_yaw.axhline(0.0, color="#94a3b8", lw=0.7, ls=":")
    ax_yaw.text(
        0.02,
        0.96,
        f"Delta Yaw = {net_rev:+.2f} rev ({net_yaw_deg:+.1f}°)\nPeak = {peak_yaw_deg:+.1f}° | {wrap_tag}",
        transform=ax_yaw.transAxes,
        va="top",
        ha="left",
        fontsize=7.8,
        fontweight="bold",
        color="#1e293b",
        bbox=dict(boxstyle="round,pad=0.25", facecolor="#f8fafc", edgecolor="#94a3b8", alpha=0.92),
    )
    ax_yaw.set_title(
        f"3. Yaw Orientation (°) — Delta Yaw = {net_rev:+.2f} rev",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_yaw.set_ylabel("Yaw Angle (°)", fontsize=8.5)
    ax_yaw.set_xlabel("Time (s)", fontsize=8.5)
    ax_yaw.grid(True, alpha=0.28)
    yaw_leg_loc = "upper right" if wrap_angles else ("lower left" if net_yaw_deg < 0.0 else "lower right")
    ax_yaw.legend(loc=yaw_leg_loc, fontsize=7.5, framealpha=0.85)

    # ------------------------------------------------------------------
    # Panel 4 (1, 1): Gyro Spin Rate (RPM)
    # ------------------------------------------------------------------
    rpm = (result.gz / 6.0) if signed_rpm else (np.abs(result.gz) / 6.0)
    rpm_label = "Gyro Spin (gz/6 RPM)" if signed_rpm else "Gyro Spin (|gz|/6 RPM)"
    ax_rpm.plot(result.t_s, rpm, color="#7c3aed", lw=1.3, label=rpm_label)

    peak_idx = int(np.argmax(np.abs(rpm)))
    peak_rpm_val = float(rpm[peak_idx])
    peak_str = f"{peak_rpm_val:+.1f} RPM" if signed_rpm else f"{peak_rpm_val:.1f} RPM"

    gz_max_abs = float(
        max(
            np.max(np.abs(result.gz_raw[np.isfinite(result.gz_raw)])) if np.any(np.isfinite(result.gz_raw)) else 0.0,
            np.max(np.abs(result.gz[np.isfinite(result.gz)])) if np.any(np.isfinite(result.gz)) else 0.0,
        )
    )
    gz_clips = bool(np.any(result.sat_gz))
    if show_saturation and (gz_clips or gz_max_abs >= 0.5 * params.sat_thresh_dps):
        ceil_prefix = "±" if signed_rpm else ""
        ax_rpm.axhline(
            GYRO_CEILING_RPM,
            color="#dc2626",
            lw=1.1,
            ls="--",
            alpha=0.8,
            label=f"{ceil_prefix}{GYRO_CEILING_RPM:.1f} RPM (±{GYRO_CEILING_DPS:.0f} °/s ceiling)",
        )
        if signed_rpm:
            ax_rpm.axhline(-GYRO_CEILING_RPM, color="#dc2626", lw=1.1, ls="--", alpha=0.8)

    if show_saturation and gz_clips:
        ax_rpm.scatter(
            result.t_s[result.sat_gz],
            rpm[result.sat_gz],
            color="#dc2626",
            marker="o",
            s=26,
            zorder=5,
            label=f"gz saturated ({int(np.sum(result.sat_gz))})",
        )

    if signed_rpm:
        ax_rpm.axhline(0.0, color="#94a3b8", lw=0.7, ls=":")
    else:
        ax_rpm.set_ylim(bottom=-5.0)

    ax_rpm.set_title(
        f"4. Gyro Spin Rate (RPM) — Peak = {peak_str}",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_rpm.set_ylabel("Spin Rate (RPM)", fontsize=8.5)
    ax_rpm.set_xlabel("Time (s)", fontsize=8.5)
    ax_rpm.grid(True, alpha=0.28)
    ax_rpm.legend(loc="upper right", fontsize=7.5, framealpha=0.85)

    fig.suptitle(title, fontsize=11, fontweight="bold")
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.965), h_pad=1.6, w_pad=1.4)
    return ax_rates, ax_rp, ax_yaw, ax_rpm


class GyroViewerApp:
    """Interactive Tkinter + Matplotlib desktop explorer for Raw Gyro & Orientation."""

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
        self._result_cache: dict[tuple[Path, GyroViewerParams], GyroPipelineResult] = {}
        self._current_result: GyroPipelineResult | None = None
        self._current_entry: CsvEntry | None = None

        self.params = GyroViewerParams()

        self.root.title("Smart Frisbee — Raw Gyroscope & Orientation Viewer")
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
        root_row.columnconfigure(1, weight=1)
        self.root_label_var = tk.StringVar(value=f"Root: {self.root_dir.name}")
        ttk.Label(root_row, textvariable=self.root_label_var, font=("Segoe UI", 9, "bold")).grid(
            row=0, column=0, columnspan=2, sticky="w", pady=(0, 3)
        )
        ttk.Button(root_row, text="Browse Folder…", command=self._browse_root_folder).grid(
            row=1, column=0, sticky="ew", padx=(0, 3)
        )
        ttk.Button(root_row, text="Open CSV…", command=self._open_single_csv).grid(
            row=1, column=1, sticky="ew", padx=(3, 0)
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

        self.stats_var = tk.StringVar(value="Select a CSV file to inspect gyroscope telemetry.")
        ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        ).grid(row=1, column=0, columnspan=2, sticky="ew")

    def _build_param_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Orientation, Filter & Saturation Parameters", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.method_var = tk.StringVar(value=METHOD_COMPLEMENTARY)
        self.alpha_var = tk.StringVar(value=str(self.params.alpha))
        self.bias_samples_var = tk.StringVar(value=str(self.params.bias_samples))
        self.bias_enabled_var = tk.BooleanVar(value=self.params.bias_removal_enabled)
        self.lpf_cutoff_var = tk.StringVar(value=str(self.params.lowpass_cutoff_hz))
        self.lpf_enabled_var = tk.BooleanVar(value=self.params.lowpass_enabled)
        self.sat_thresh_var = tk.StringVar(value=str(self.params.sat_thresh_dps))

        self.method_combo = ttk.Combobox(
            box,
            textvariable=self.method_var,
            values=METHOD_OPTIONS,
            state="readonly",
            width=26,
        )
        self.alpha_entry = ttk.Entry(box, textvariable=self.alpha_var, width=12)
        self.bias_samples_entry = ttk.Entry(box, textvariable=self.bias_samples_var, width=12)
        self.lpf_cutoff_entry = ttk.Entry(box, textvariable=self.lpf_cutoff_var, width=12)
        self.sat_thresh_entry = ttk.Entry(box, textvariable=self.sat_thresh_var, width=12)

        fields: list[tuple[str, tk.Widget]] = [
            ("Orientation method:", self.method_combo),
            ("Complementary alpha:", self.alpha_entry),
            ("Bias samples:", self.bias_samples_entry),
            ("LPF cutoff (Hz):", self.lpf_cutoff_entry),
            ("Saturation thresh (°/s):", self.sat_thresh_entry),
        ]

        for r_idx, (label, widget) in enumerate(fields):
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(row=r_idx, column=0, sticky="w", pady=1)
            widget.grid(row=r_idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())

        self.method_combo.bind("<<ComboboxSelected>>", self._on_method_changed)

        self.bias_enabled_chk = ttk.Checkbutton(
            box,
            text="Enable Zero-Rate Bias Removal",
            variable=self.bias_enabled_var,
            command=self._apply_params,
        )
        self.bias_enabled_chk.grid(row=len(fields), column=0, columnspan=2, sticky="w", pady=(3, 0))

        self.lpf_enabled_chk = ttk.Checkbutton(
            box,
            text="Enable Equiripple LPF",
            variable=self.lpf_enabled_var,
            command=self._apply_params,
        )
        self.lpf_enabled_chk.grid(row=len(fields) + 1, column=0, columnspan=2, sticky="w", pady=(2, 0))

        self._sync_method_widget_states()

        btn_row = ttk.Frame(box)
        btn_row.grid(row=len(fields) + 2, column=0, columnspan=2, sticky="ew", pady=(6, 0))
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

        self.show_gx_var = tk.BooleanVar(value=True)
        self.show_gy_var = tk.BooleanVar(value=True)
        self.show_gz_var = tk.BooleanVar(value=True)
        self.wrap_angles_var = tk.BooleanVar(value=False)
        self.signed_rpm_var = tk.BooleanVar(value=False)
        self.show_sat_var = tk.BooleanVar(value=True)

        options: list[tuple[str, tk.BooleanVar]] = [
            ("Show gx (Roll rate)", self.show_gx_var),
            ("Show gy (Pitch rate)", self.show_gy_var),
            ("Show gz (Yaw rate)", self.show_gz_var),
            ("Wrap angles to ±180°", self.wrap_angles_var),
            ("Signed RPM (+CCW / -CW)", self.signed_rpm_var),
            ("Show ±4000 °/s Saturation Markers", self.show_sat_var),
        ]
        for r_idx, (text, var) in enumerate(options):
            ttk.Checkbutton(
                box,
                text=text,
                variable=var,
                command=self._redraw_current,
            ).grid(row=r_idx, column=0, sticky="w")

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

    def _sync_method_widget_states(self) -> None:
        is_pure_gyro = self.method_var.get() == METHOD_PURE_GYRO
        self.alpha_entry.configure(state="disabled" if is_pure_gyro else "normal")

    def _on_method_changed(self, _event: tk.Event | None = None) -> None:
        self._sync_method_widget_states()
        self._apply_params()

    def _apply_params(self) -> None:
        try:
            alpha = min(0.9999, max(0.5, float(self.alpha_var.get())))
            bias_samples = max(1, int(float(self.bias_samples_var.get())))
            lpf_cutoff = max(0.1, float(self.lpf_cutoff_var.get()))
            sat_thresh = max(1.0, float(self.sat_thresh_var.get()))
        except ValueError:
            self.stats_var.set("Invalid numeric parameter; keeping previous settings.")
            return

        method = "pure_gyro" if self.method_var.get() == METHOD_PURE_GYRO else "complementary"
        self.params = GyroViewerParams(
            method=method,
            alpha=alpha,
            bias_removal_enabled=bool(self.bias_enabled_var.get()),
            bias_samples=bias_samples,
            lowpass_enabled=bool(self.lpf_enabled_var.get()),
            lowpass_cutoff_hz=lpf_cutoff,
            sat_thresh_dps=sat_thresh,
        )
        self.alpha_var.set(str(alpha))
        self.bias_samples_var.set(str(bias_samples))
        self.lpf_cutoff_var.set(str(lpf_cutoff))
        self.sat_thresh_var.set(str(sat_thresh))
        self._sync_method_widget_states()
        self._recompute_current_csv()

    def _reset_params(self) -> None:
        self.params = GyroViewerParams()
        self.method_var.set(METHOD_COMPLEMENTARY)
        self.alpha_var.set(str(self.params.alpha))
        self.bias_samples_var.set(str(self.params.bias_samples))
        self.bias_enabled_var.set(self.params.bias_removal_enabled)
        self.lpf_cutoff_var.set(str(self.params.lowpass_cutoff_hz))
        self.lpf_enabled_var.set(self.params.lowpass_enabled)
        self.sat_thresh_var.set(str(self.params.sat_thresh_dps))
        self._sync_method_widget_states()
        self._recompute_current_csv()

    def _browse_root_folder(self) -> None:
        chosen = filedialog.askdirectory(
            initialdir=str(self.root_dir),
            title="Select Folder Containing Smart Frisbee Raw CSVs",
        )
        if not chosen:
            return
        new_root = Path(chosen).resolve()
        entries, skipped = discover_gyro_csvs(new_root)
        if not entries:
            self.stats_var.set(f"No gyro CSVs found under {new_root} ({skipped} skipped).")
            return
        self.root_dir = new_root
        self.all_entries = entries
        self.skipped_count = skipped
        self.root_label_var.set(f"Root: {new_root.name}")
        self._refresh_discovery_label()
        self._populate_folder_options()
        self._apply_folder_filter()

    def _open_single_csv(self) -> None:
        chosen = filedialog.askopenfilename(
            initialdir=str(self.root_dir),
            title="Open Raw Gyroscope CSV",
            filetypes=[("CSV files", "*.csv"), ("All files", "*.*")],
        )
        if not chosen:
            return
        chosen_path = Path(chosen).resolve()
        if not has_required_columns(chosen_path):
            self.stats_var.set(
                f"Cannot open {chosen_path.name}: missing required columns ({', '.join(REQUIRED_COLUMNS)})."
            )
            return

        for entry in self.all_entries:
            if entry.path.resolve() == chosen_path:
                if self.folder_var.get() != ALL_FOLDERS_LABEL and entry.folder != self.folder_var.get():
                    self.folder_var.set(ALL_FOLDERS_LABEL)
                    self._apply_folder_filter(preselect=chosen_path)
                else:
                    for idx, filt_entry in enumerate(self.filtered_entries):
                        if filt_entry.path.resolve() == chosen_path:
                            self._select_csv_index(idx)
                            break
                return

        parent_dir = chosen_path.parent
        entries, skipped = discover_gyro_csvs(parent_dir)
        if not any(entry.path.resolve() == chosen_path for entry in entries):
            entries.append(CsvEntry(path=chosen_path, rel_path=chosen_path.name, folder="(root)"))
            entries.sort(key=lambda item: _natural_sort_key(item.rel_path))

        self.root_dir = parent_dir
        self.all_entries = entries
        self.skipped_count = skipped
        self.root_label_var.set(f"Root: {parent_dir.name}")
        self._refresh_discovery_label()
        self._populate_folder_options()
        self._apply_folder_filter(preselect=chosen_path)

    def _refresh_discovery_label(self) -> None:
        self.discovery_var.set(
            f"{len(self.all_entries)} gyro CSVs ({self.skipped_count} non-gyro skipped)"
        )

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
            self._show_empty("No gyro CSV files in the selected folder.")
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

    def _get_pipeline_result(self, entry: CsvEntry, df: pd.DataFrame) -> GyroPipelineResult:
        key = (entry.path, self.params)
        cached = self._result_cache.get(key)
        if cached is not None:
            return cached
        res = compute_gyro_pipeline(df, self.params)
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
        self._redraw_current()

    def _recompute_current_csv(self) -> None:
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
        self._redraw_current()

    def _redraw_current(self) -> None:
        if self._current_entry is None or self._current_result is None:
            return

        res = self._current_result
        entry = self._current_entry

        if res.effective_method == "complementary":
            method_tag = f"Complementary α={self.params.alpha:.4g}"
        elif res.fallback_to_pure_gyro:
            method_tag = "Pure Gyro (fallback: no accel)"
        else:
            method_tag = "Pure Gyro"

        if len(res.t_s) > 0:
            dur = float(res.t_s[-1] - res.t_s[0]) if len(res.t_s) > 1 else 0.0
            roll_disp = _wrap_180_array(res.roll_deg) if self.wrap_angles_var.get() else res.roll_deg
            pitch_disp = _wrap_180_array(res.pitch_deg) if self.wrap_angles_var.get() else res.pitch_deg
            roll_min, roll_max = float(np.min(roll_disp)), float(np.max(roll_disp))
            pitch_min, pitch_max = float(np.min(pitch_disp)), float(np.max(pitch_disp))
            net_rev = float(res.yaw_deg[-1] - res.yaw_deg[0]) / 360.0
            peak_rpm = float(np.max(np.abs(res.gz)) / 6.0)

            tags: list[str] = []
            if res.bias_applied:
                tags.append(f"Bias(-{self.params.bias_samples}n)")
            if self.params.lowpass_enabled:
                tags.append(
                    f"LPF({self.params.lowpass_cutoff_hz:.1f}Hz)"
                    if res.lpf_applied
                    else "LPF(skipped)"
                )
            tag_str = f"   |   {' '.join(tags)}" if tags else ""

            sat_x, sat_y, sat_z = res.sat_counts_per_axis
            sat_warn = (
                f"   |   ⚠ SATURATION: {res.sat_count_total} samples (gx:{sat_x}, gy:{sat_y}, gz:{sat_z})"
                if res.sat_count_total > 0
                else ""
            )

            self.stats_var.set(
                f"{entry.rel_path} [{method_tag}]   |   Samples: {len(res.t_s):,}   |   "
                f"Duration: {dur:.2f} s   |   fs: {res.fs_hz:.1f} Hz   |   "
                f"Roll: [{roll_min:.1f}°, {roll_max:.1f}°]   |   "
                f"Pitch: [{pitch_min:.1f}°, {pitch_max:.1f}°]   |   "
                f"Yaw: {net_rev:+.2f} rev   |   Peak Gyro RPM: {peak_rpm:.1f}"
                f"{tag_str}{sat_warn}"
            )
        else:
            self.stats_var.set(f"{entry.rel_path}: no valid samples.")

        title = f"{entry.rel_path} — {method_tag} & Gyro Spin"
        render_gyro_figure(
            self.fig,
            res,
            self.params,
            title,
            show_gx=self.show_gx_var.get(),
            show_gy=self.show_gy_var.get(),
            show_gz=self.show_gz_var.get(),
            wrap_angles=self.wrap_angles_var.get(),
            signed_rpm=self.signed_rpm_var.get(),
            show_saturation=self.show_sat_var.get(),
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
    """Launch the interactive Raw Gyroscope & Orientation Viewer."""
    matplotlib.use("TkAgg")
    args = sys.argv[1:] if argv is None else argv
    target_arg = args[0] if args else None
    root_dir, preselect = resolve_target(target_arg)

    if not root_dir.exists():
        print(f"Error: Data directory not found: {root_dir}", file=sys.stderr)
        return 1

    entries, skipped_count = discover_gyro_csvs(root_dir)
    if not entries:
        print(
            f"Error: No raw gyroscope CSV files found in {root_dir} "
            f"({skipped_count} non-gyro CSVs skipped).",
            file=sys.stderr,
        )
        return 1

    root = tk.Tk()
    GyroViewerApp(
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
