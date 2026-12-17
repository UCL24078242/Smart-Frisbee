"""Interactive Tkinter + Matplotlib viewer for Accelerometer Centripetal Spin Rate (RPM).

Uses Gyro + Accel Complementary Filter sensor fusion (3D body-frame gravity
estimation and subtraction) to isolate dynamic in-plane centripetal acceleration
``a_xy = sqrt(ax_proc^2 + ay_proc^2)`` and convert it to spin rate ``RPM``.
Displays three synchronized panels (Raw Acceleration, Processed Acceleration,
and RPM) with interactive time scrubbing and zooming.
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
from matplotlib.lines import Line2D
import numpy as np
import pandas as pd

DEFAULT_DATA_DIR = Path(__file__).resolve().parent.parent / "Data Collection"
ALL_FOLDERS_LABEL = "All folders"
G_MPS2 = 9.80665

ACCEL_MPS2_COLS: tuple[str, str, str] = ("ax_mps2", "ay_mps2", "az_mps2")
ACCEL_G_COLS: tuple[str, str, str] = ("ax_g", "ay_g", "az_g")
GYRO_COLS: tuple[str, str, str] = ("gx_dps", "gy_dps", "gz_dps")

ACCEL_UNIT_MPS2 = "m/s²"
ACCEL_UNIT_G = "g"
ACCEL_UNIT_OPTIONS: tuple[str, ...] = (ACCEL_UNIT_MPS2, ACCEL_UNIT_G)

R_CM_MIN = 0.01
R_CM_MAX = 100.0
GYRO_EST_MIN_DPS = 300.0
GYRO_EST_MAX_DPS = 3800.0
GYRO_EST_MIN_SAMPLES = 5

GRAVITY_GATE_MIN_G = 0.75
GRAVITY_GATE_MAX_G = 1.25
ALPHA_MIN = 0.0
ALPHA_MAX = 0.9999
DEFAULT_ALPHA = 0.98

ZOOM_MIN = 1.0
ZOOM_MAX = 50.0


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing raw accelerometer columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class AccelRpmParams:
    """Parameters governing complementary-filter sensor fusion and centripetal RPM conversion."""

    r_cm: float = 2.15
    accel_unit: str = ACCEL_UNIT_MPS2
    complementary_enabled: bool = True
    complementary_alpha: float = DEFAULT_ALPHA
    baseline_samples: int = 50
    baseline_enabled: bool = False


@dataclass
class AccelRpmPipelineResult:
    """Complete output of the sensor-fused accelerometer centripetal RPM pipeline."""

    t_s: np.ndarray
    ax_raw_mps2: np.ndarray
    ay_raw_mps2: np.ndarray
    az_raw_mps2: np.ndarray
    ax_raw_g: np.ndarray
    ay_raw_g: np.ndarray
    az_raw_g: np.ndarray
    g_body_x_mps2: np.ndarray
    g_body_y_mps2: np.ndarray
    g_body_z_mps2: np.ndarray
    ax_proc_mps2: np.ndarray
    ay_proc_mps2: np.ndarray
    az_proc_mps2: np.ndarray
    ax_proc_g: np.ndarray
    ay_proc_g: np.ndarray
    az_proc_g: np.ndarray
    a_xy_raw_mps2: np.ndarray
    a_xy_mps2: np.ndarray
    a_xy_g: np.ndarray
    has_gyro_3axis: bool
    complementary_applied: bool
    complementary_fallback: bool
    baseline_offset_x: float
    baseline_offset_y: float
    baseline_applied: bool
    baseline_n_used: int
    omega_rad_s: np.ndarray
    rpm: np.ndarray
    gz_dps: np.ndarray | None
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


def estimate_gravity_complementary(
    ax_mps2: np.ndarray,
    ay_mps2: np.ndarray,
    az_mps2: np.ndarray,
    gx_dps: np.ndarray,
    gy_dps: np.ndarray,
    gz_dps: np.ndarray,
    dt_s: np.ndarray,
    alpha: float = DEFAULT_ALPHA,
    gate_min_g: float = GRAVITY_GATE_MIN_G,
    gate_max_g: float = GRAVITY_GATE_MAX_G,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Estimate body-frame gravity ``(gx_b, gy_b, gz_b)`` in m/s² via 3D complementary filter.

    Tracks the unit gravity vector directly in body coordinates using Rodrigues rotation
    by ``-omega * dt`` (gyro prediction, handling high-rate ``gz`` coupling and inverted
    mounting without gimbal lock) fused with normalized accelerometer readings gated to
    ``[gate_min_g, gate_max_g]`` so high-G throws do not corrupt gravity orientation.
    """
    n = len(ax_mps2)
    if n == 0:
        empty = np.array([], dtype=float)
        return empty, empty.copy(), empty.copy()

    alpha_clamped = max(ALPHA_MIN, min(ALPHA_MAX, float(alpha)))
    one_minus_alpha = 1.0 - alpha_clamped

    gvx = np.zeros(n, dtype=float)
    gvy = np.zeros(n, dtype=float)
    gvz = np.zeros(n, dtype=float)

    # Seed from first finite accelerometer sample with non-trivial norm.
    vx, vy, vz = 0.0, 0.0, 1.0
    for idx in range(n):
        ax0, ay0, az0 = float(ax_mps2[idx]), float(ay_mps2[idx]), float(az_mps2[idx])
        if math.isfinite(ax0) and math.isfinite(ay0) and math.isfinite(az0):
            an0 = math.sqrt(ax0 * ax0 + ay0 * ay0 + az0 * az0)
            if an0 > 1e-6:
                vx, vy, vz = ax0 / an0, ay0 / an0, az0 / an0
                break

    gvx[0], gvy[0], gvz[0] = vx, vy, vz

    for i in range(1, n):
        dt = float(dt_s[i])
        gxi, gyi, gzi = float(gx_dps[i]), float(gy_dps[i]), float(gz_dps[i])

        # 1. Gyro prediction: rotate body-frame gravity by -omega * dt.
        if (
            math.isfinite(dt)
            and dt > 0.0
            and math.isfinite(gxi)
            and math.isfinite(gyi)
            and math.isfinite(gzi)
        ):
            rx = -math.radians(gxi) * dt
            ry = -math.radians(gyi) * dt
            rz = -math.radians(gzi) * dt
            ang = math.sqrt(rx * rx + ry * ry + rz * rz)
            if ang > 1e-12:
                ux, uy, uz = rx / ang, ry / ang, rz / ang
                c = math.cos(ang)
                s = math.sin(ang)
                one_m_c = 1.0 - c
                dot = ux * vx + uy * vy + uz * vz
                cx = uy * vz - uz * vy
                cy = uz * vx - ux * vz
                cz = ux * vy - uy * vx
                px = vx * c + cx * s + ux * dot * one_m_c
                py = vy * c + cy * s + uy * dot * one_m_c
                pz = vz * c + cz * s + uz * dot * one_m_c
            else:
                px, py, pz = vx, vy, vz
        else:
            px, py, pz = vx, vy, vz

        # 2. Gated accelerometer correction when |a| is near 1g.
        axi, ayi, azi = float(ax_mps2[i]), float(ay_mps2[i]), float(az_mps2[i])
        if math.isfinite(axi) and math.isfinite(ayi) and math.isfinite(azi):
            an = math.sqrt(axi * axi + ayi * ayi + azi * azi)
            amag_g = an / G_MPS2
            if gate_min_g <= amag_g <= gate_max_g and an > 1e-6:
                px = alpha_clamped * px + one_minus_alpha * (axi / an)
                py = alpha_clamped * py + one_minus_alpha * (ayi / an)
                pz = alpha_clamped * pz + one_minus_alpha * (azi / an)

        # 3. Renormalize to unit gravity direction.
        nm = math.sqrt(px * px + py * py + pz * pz)
        if nm > 1e-9:
            vx, vy, vz = px / nm, py / nm, pz / nm
        gvx[i], gvy[i], gvz[i] = vx, vy, vz

    return G_MPS2 * gvx, G_MPS2 * gvy, G_MPS2 * gvz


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
    """Run complementary-filter gravity removal and compute centripetal ``a_xy`` and RPM."""
    work = df.copy()
    numeric_cols = ["timestamp_ms", *ACCEL_MPS2_COLS, *ACCEL_G_COLS, *GYRO_COLS]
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
            ax_raw_mps2=empty,
            ay_raw_mps2=empty,
            az_raw_mps2=empty,
            ax_raw_g=empty,
            ay_raw_g=empty,
            az_raw_g=empty,
            g_body_x_mps2=empty,
            g_body_y_mps2=empty,
            g_body_z_mps2=empty,
            ax_proc_mps2=empty,
            ay_proc_mps2=empty,
            az_proc_mps2=empty,
            ax_proc_g=empty,
            ay_proc_g=empty,
            az_proc_g=empty,
            a_xy_raw_mps2=empty,
            a_xy_mps2=empty,
            a_xy_g=empty,
            has_gyro_3axis=False,
            complementary_applied=False,
            complementary_fallback=False,
            baseline_offset_x=0.0,
            baseline_offset_y=0.0,
            baseline_applied=False,
            baseline_n_used=0,
            omega_rad_s=empty,
            rpm=empty,
            gz_dps=None,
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

    has_gyro_3axis = all(
        col in work.columns and bool(np.any(np.isfinite(work[col].to_numpy(dtype=float))))
        for col in GYRO_COLS
    )

    if params.complementary_enabled and has_gyro_3axis:
        alpha = max(ALPHA_MIN, min(ALPHA_MAX, float(params.complementary_alpha)))
        gx_dps = work["gx_dps"].to_numpy(dtype=float)
        gy_dps = work["gy_dps"].to_numpy(dtype=float)
        gz_dps_arr = work["gz_dps"].to_numpy(dtype=float)
        g_body_x_mps2, g_body_y_mps2, g_body_z_mps2 = estimate_gravity_complementary(
            ax_raw_mps2,
            ay_raw_mps2,
            az_raw_mps2,
            gx_dps,
            gy_dps,
            gz_dps_arr,
            dt_s,
            alpha=alpha,
        )
        ax_proc_mps2 = ax_raw_mps2 - g_body_x_mps2
        ay_proc_mps2 = ay_raw_mps2 - g_body_y_mps2
        az_proc_mps2 = az_raw_mps2 - g_body_z_mps2
        complementary_applied = True
        complementary_fallback = False
    else:
        g_body_x_mps2 = np.zeros(n, dtype=float)
        g_body_y_mps2 = np.zeros(n, dtype=float)
        g_body_z_mps2 = np.zeros(n, dtype=float)
        ax_proc_mps2 = ax_raw_mps2.copy()
        ay_proc_mps2 = ay_raw_mps2.copy()
        az_proc_mps2 = az_raw_mps2.copy()
        complementary_applied = False
        complementary_fallback = bool(params.complementary_enabled and not has_gyro_3axis)

    baseline_offset_x = 0.0
    baseline_offset_y = 0.0
    baseline_applied = False
    baseline_n_used = 0
    if params.baseline_enabled:
        k = min(max(1, int(params.baseline_samples)), n)
        x_head = ax_proc_mps2[:k]
        y_head = ay_proc_mps2[:k]
        x_fin = x_head[np.isfinite(x_head)]
        y_fin = y_head[np.isfinite(y_head)]
        baseline_offset_x = float(np.median(x_fin)) if x_fin.size > 0 else 0.0
        baseline_offset_y = float(np.median(y_fin)) if y_fin.size > 0 else 0.0
        ax_proc_mps2 = ax_proc_mps2 - baseline_offset_x
        ay_proc_mps2 = ay_proc_mps2 - baseline_offset_y
        baseline_applied = True
        baseline_n_used = k

    ax_proc_g = ax_proc_mps2 / G_MPS2
    ay_proc_g = ay_proc_mps2 / G_MPS2
    az_proc_g = az_proc_mps2 / G_MPS2

    a_xy_raw_mps2 = np.hypot(ax_raw_mps2, ay_raw_mps2)
    a_xy_mps2 = np.hypot(ax_proc_mps2, ay_proc_mps2)
    a_xy_g = a_xy_mps2 / G_MPS2

    r_m = r_cm / 100.0
    omega_rad_s = np.sqrt(np.maximum(0.0, a_xy_mps2) / r_m)
    rpm = omega_rad_s * (60.0 / (2.0 * np.pi))

    gz_dps: np.ndarray | None = None
    gyro_rpm: np.ndarray | None = None
    if "gz_dps" in work.columns:
        gz_dps = work["gz_dps"].to_numpy(dtype=float)
        gyro_rpm = np.abs(gz_dps) / 6.0

    return AccelRpmPipelineResult(
        t_s=t_s,
        ax_raw_mps2=ax_raw_mps2,
        ay_raw_mps2=ay_raw_mps2,
        az_raw_mps2=az_raw_mps2,
        ax_raw_g=ax_raw_g,
        ay_raw_g=ay_raw_g,
        az_raw_g=az_raw_g,
        g_body_x_mps2=g_body_x_mps2,
        g_body_y_mps2=g_body_y_mps2,
        g_body_z_mps2=g_body_z_mps2,
        ax_proc_mps2=ax_proc_mps2,
        ay_proc_mps2=ay_proc_mps2,
        az_proc_mps2=az_proc_mps2,
        ax_proc_g=ax_proc_g,
        ay_proc_g=ay_proc_g,
        az_proc_g=az_proc_g,
        a_xy_raw_mps2=a_xy_raw_mps2,
        a_xy_mps2=a_xy_mps2,
        a_xy_g=a_xy_g,
        has_gyro_3axis=has_gyro_3axis,
        complementary_applied=complementary_applied,
        complementary_fallback=complementary_fallback,
        baseline_offset_x=baseline_offset_x,
        baseline_offset_y=baseline_offset_y,
        baseline_applied=baseline_applied,
        baseline_n_used=baseline_n_used,
        omega_rad_s=omega_rad_s,
        rpm=rpm,
        gz_dps=gz_dps,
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
    show_axy: bool = True,
    show_gyro: bool = True,
    cursor_t: float | None = None,
    xlim: tuple[float, float] | None = None,
) -> tuple[tuple[Axes, Axes, Axes], tuple[Line2D, Line2D, Line2D]] | None:
    """Render 3 stacked plots (Raw Accel, Processed Accel, RPM) with synced cursor lines."""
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

    axes = fig.subplots(3, 1, sharex=True)
    ax_raw: Axes = axes[0]
    ax_proc: Axes = axes[1]
    ax_rpm: Axes = axes[2]

    t_s = result.t_s
    use_g = params.accel_unit == ACCEL_UNIT_G
    unit_suffix = "g" if use_g else "m/s²"

    # ------------------------------------------------------------------
    # Panel 1: Raw Acceleration Data
    # ------------------------------------------------------------------
    raw_specs = [
        ("ax", show_ax, result.ax_raw_g if use_g else result.ax_raw_mps2, "#d62728"),
        ("ay", show_ay, result.ay_raw_g if use_g else result.ay_raw_mps2, "#2ca02c"),
        ("az", show_az, result.az_raw_g if use_g else result.az_raw_mps2, "#1f77b4"),
    ]
    plotted_raw = False
    for name, visible, arr, col in raw_specs:
        if not visible:
            continue
        plotted_raw = True
        ax_raw.plot(t_s, arr, color=col, lw=0.95, label=f"{name} ({unit_suffix})")

    if not plotted_raw:
        ax_raw.text(
            0.5,
            0.5,
            "All accelerometer axes hidden in Plot Options.",
            transform=ax_raw.transAxes,
            ha="center",
            va="center",
            fontsize=9.5,
            color="#6b7280",
        )

    ax_raw.axhline(0.0, color="#9ca3af", lw=0.6)
    ax_raw.set_title("1. Raw Acceleration Data", loc="left", fontsize=9.5, fontweight="bold")
    ax_raw.set_ylabel(f"Raw Accel ({unit_suffix})", fontsize=8.5)
    ax_raw.grid(True, alpha=0.28)
    if plotted_raw:
        ax_raw.legend(loc="upper right", fontsize=7.5, ncol=3, framealpha=0.88)

    # ------------------------------------------------------------------
    # Panel 2: Processed Acceleration Data (Complementary Gravity Removal)
    # ------------------------------------------------------------------
    proc_specs = [
        ("ax_proc", show_ax, result.ax_proc_g if use_g else result.ax_proc_mps2, "#d62728"),
        ("ay_proc", show_ay, result.ay_proc_g if use_g else result.ay_proc_mps2, "#2ca02c"),
        ("az_proc", show_az, result.az_proc_g if use_g else result.az_proc_mps2, "#1f77b4"),
    ]
    plotted_proc = False
    for name, visible, arr, col in proc_specs:
        if not visible:
            continue
        plotted_proc = True
        ax_proc.plot(t_s, arr, color=col, lw=0.9, alpha=0.82, label=f"{name} ({unit_suffix})")

    a_xy_disp = result.a_xy_g if use_g else result.a_xy_mps2
    if show_axy:
        plotted_proc = True
        ax_proc.plot(
            t_s,
            a_xy_disp,
            color="#ea580c",
            lw=1.35,
            label=f"a_xy (in-plane, {unit_suffix})",
        )

    if not plotted_proc:
        ax_proc.text(
            0.5,
            0.5,
            "All processed series hidden in Plot Options.",
            transform=ax_proc.transAxes,
            ha="center",
            va="center",
            fontsize=9.5,
            color="#6b7280",
        )

    if result.complementary_applied:
        badge_msg = f"Complementary α={params.complementary_alpha:g} (Gravity Removed)"
        if result.baseline_applied:
            badge_msg += f" + Baseline n={result.baseline_n_used}"
        badge_edge, badge_face = "#15803d", "#dcfce7"
    elif result.complementary_fallback:
        badge_msg = "Complementary fallback: no gyro (gx/gy/gz missing)"
        if result.baseline_applied:
            badge_msg += f" | Baseline n={result.baseline_n_used}"
        badge_edge, badge_face = "#b45309", "#fef3c7"
    else:
        badge_msg = (
            f"Static Baseline n={result.baseline_n_used}"
            if result.baseline_applied
            else "Sensor Fusion Off"
        )
        badge_edge, badge_face = "#1d4ed8", "#dbeafe"

    ax_proc.text(
        0.01,
        0.94,
        badge_msg,
        transform=ax_proc.transAxes,
        va="top",
        ha="left",
        fontsize=7.8,
        fontweight="bold",
        color=badge_edge,
        bbox=dict(boxstyle="round,pad=0.24", facecolor=badge_face, edgecolor=badge_edge, alpha=0.92),
    )

    peak_axy = _safe_nanmax(a_xy_disp)
    ax_proc.axhline(0.0, color="#9ca3af", lw=0.6)
    ax_proc.set_title(
        f"2. Processed Acceleration Data (Peak a_xy = {peak_axy:.2f} {unit_suffix})",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_proc.set_ylabel(f"Processed Accel ({unit_suffix})", fontsize=8.5)
    ax_proc.grid(True, alpha=0.28)
    if plotted_proc:
        ax_proc.legend(loc="upper right", fontsize=7.5, ncol=2, framealpha=0.88)

    # ------------------------------------------------------------------
    # Panel 3: Spin Rate (RPM)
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
        lw=1.45,
        label=f"Accel Spin (r={result.r_cm:.2f} cm)",
    )

    peak_rpm = _safe_nanmax(result.rpm)
    if show_gyro and result.gyro_rpm is not None:
        peak_gyro_rpm = _safe_nanmax(result.gyro_rpm)
        rpm_title = f"3. Spin Rate (RPM) (Peak: Accel {peak_rpm:.1f} | Gyro {peak_gyro_rpm:.1f} RPM)"
    else:
        rpm_title = f"3. Spin Rate (RPM from Accel) (Peak = {peak_rpm:.1f} RPM)"

    ax_rpm.set_title(rpm_title, loc="left", fontsize=9.5, fontweight="bold")
    ax_rpm.set_ylabel("Spin Rate (RPM)", fontsize=8.5)
    ax_rpm.set_xlabel("Time (s)  [Scroll to zoom | Click/drag to scrub]", fontsize=8.5)
    ax_rpm.set_ylim(bottom=-5.0)
    ax_rpm.grid(True, alpha=0.28)
    ax_rpm.legend(loc="upper right", fontsize=7.5, framealpha=0.88)

    # ------------------------------------------------------------------
    # Synchronized Scrub Cursor & X Limits
    # ------------------------------------------------------------------
    t_cur = float(t_s[0]) if cursor_t is None else float(cursor_t)
    cur_raw = ax_raw.axvline(t_cur, color="#111827", lw=1.0, ls="--", alpha=0.65, zorder=6)
    cur_proc = ax_proc.axvline(t_cur, color="#111827", lw=1.0, ls="--", alpha=0.65, zorder=6)
    cur_rpm = ax_rpm.axvline(t_cur, color="#111827", lw=1.0, ls="--", alpha=0.65, zorder=6)

    if xlim is not None and xlim[1] > xlim[0]:
        ax_rpm.set_xlim(float(xlim[0]), float(xlim[1]))
    elif len(t_s) > 1 and t_s[-1] > t_s[0]:
        ax_rpm.set_xlim(float(t_s[0]), float(t_s[-1]))

    fig.suptitle(title, fontsize=11, fontweight="bold")
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.965), h_pad=1.0)
    return (ax_raw, ax_proc, ax_rpm), (cur_raw, cur_proc, cur_rpm)


class AccelRpmViewerApp:
    """Interactive Tkinter + Matplotlib desktop explorer for Sensor-Fused Accel RPM."""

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

        self._axes: tuple[Axes, Axes, Axes] | None = None
        self._cursor_lines: tuple[Line2D, Line2D, Line2D] | None = None
        self._view_xlim: tuple[float, float] | None = None
        self._cursor_t: float = 0.0
        self._syncing_view: bool = False
        self._dragging_cursor: bool = False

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
        ttk.Button(root_btns, text="Open CSV…", command=self._open_csv_file).grid(row=0, column=1)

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

        # Right plot & scrub/zoom area
        right = ttk.Frame(self.root, padding=(4, 8, 10, 4))
        right.grid(row=0, column=1, sticky="nsew")
        right.columnconfigure(0, weight=1)
        right.rowconfigure(2, weight=1)

        self.fig = Figure(figsize=(11.5, 8.6), dpi=100)
        self.canvas = self._canvas_cls(self.fig, master=right)
        self.toolbar = self._toolbar_cls(self.canvas, right, pack_toolbar=False)
        self.toolbar.update()
        self.toolbar.grid(row=0, column=0, sticky="ew")

        self._build_view_bar(right, row=1)

        self.canvas.get_tk_widget().grid(row=2, column=0, sticky="nsew")
        self.canvas.mpl_connect("scroll_event", self._on_canvas_scroll)
        self.canvas.mpl_connect("button_press_event", self._on_canvas_press)
        self.canvas.mpl_connect("motion_notify_event", self._on_canvas_motion)
        self.canvas.mpl_connect("button_release_event", self._on_canvas_release)

        self.stats_var = tk.StringVar(value="Select a CSV file to inspect accelerometer centripetal RPM.")
        ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        ).grid(row=1, column=0, columnspan=2, sticky="ew")

    def _build_view_bar(self, parent: ttk.Frame, row: int) -> None:
        view_bar = ttk.Frame(parent, padding=(2, 4, 2, 4))
        view_bar.grid(row=row, column=0, sticky="ew")
        view_bar.columnconfigure(0, weight=1)

        # Row 0: Time scrubber + live readout
        scrub_row = ttk.Frame(view_bar)
        scrub_row.grid(row=0, column=0, sticky="ew", pady=(0, 3))
        scrub_row.columnconfigure(2, weight=1)

        ttk.Label(scrub_row, text="Scrub:", font=("Segoe UI", 9, "bold")).grid(
            row=0, column=0, padx=(0, 4)
        )
        self.scrub_left_btn = ttk.Button(
            scrub_row, text="◀", width=3, command=lambda: self._nudge_scrub(-1)
        )
        self.scrub_left_btn.grid(row=0, column=1, padx=(0, 4))

        self.scrub_var = tk.DoubleVar(value=0.0)
        self.scrub_scale = ttk.Scale(
            scrub_row,
            from_=0.0,
            to=0.0,
            orient="horizontal",
            variable=self.scrub_var,
            command=self._on_scrub_scale,
        )
        self.scrub_scale.grid(row=0, column=2, sticky="ew", padx=(0, 4))

        self.scrub_right_btn = ttk.Button(
            scrub_row, text="▶", width=3, command=lambda: self._nudge_scrub(1)
        )
        self.scrub_right_btn.grid(row=0, column=3, padx=(0, 8))

        self.cursor_readout_var = tk.StringVar(value="t = -- s")
        ttk.Label(
            scrub_row,
            textvariable=self.cursor_readout_var,
            font=("Consolas", 9),
            width=56,
            anchor="e",
        ).grid(row=0, column=4, sticky="e")

        # Row 1: Zoom slider + Auto-Y + Reset View
        zoom_row = ttk.Frame(view_bar)
        zoom_row.grid(row=1, column=0, sticky="ew")
        zoom_row.columnconfigure(2, weight=1)

        ttk.Label(zoom_row, text="Zoom:", font=("Segoe UI", 9, "bold")).grid(
            row=0, column=0, padx=(0, 4)
        )
        self.zoom_out_btn = ttk.Button(
            zoom_row, text="−", width=3, command=lambda: self._step_zoom(1.0 / 1.5)
        )
        self.zoom_out_btn.grid(row=0, column=1, padx=(0, 4))

        self.zoom_var = tk.DoubleVar(value=0.0)
        self.zoom_scale = ttk.Scale(
            zoom_row,
            from_=0.0,
            to=1.0,
            orient="horizontal",
            variable=self.zoom_var,
            command=self._on_zoom_scale,
        )
        self.zoom_scale.grid(row=0, column=2, sticky="ew", padx=(0, 4))

        self.zoom_in_btn = ttk.Button(
            zoom_row, text="+", width=3, command=lambda: self._step_zoom(1.5)
        )
        self.zoom_in_btn.grid(row=0, column=3, padx=(0, 8))

        self.zoom_info_var = tk.StringVar(value="1.0x")
        ttk.Label(zoom_row, textvariable=self.zoom_info_var, font=("Segoe UI", 9), width=18).grid(
            row=0, column=4, padx=(0, 8), sticky="w"
        )

        self.auto_y_var = tk.BooleanVar(value=False)
        ttk.Checkbutton(
            zoom_row,
            text="Auto-Y",
            variable=self.auto_y_var,
            command=self._on_auto_y_toggled,
        ).grid(row=0, column=5, padx=(0, 8))

        self.reset_view_btn = ttk.Button(zoom_row, text="Reset View", command=self._reset_view)
        self.reset_view_btn.grid(row=0, column=6, sticky="e")

    def _build_param_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Centripetal & Sensor Fusion", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.r_cm_var = tk.StringVar(value=str(self.params.r_cm))
        self.accel_unit_var = tk.StringVar(value=self.params.accel_unit)
        self.comp_enabled_var = tk.BooleanVar(value=self.params.complementary_enabled)
        self.alpha_var = tk.StringVar(value=str(self.params.complementary_alpha))
        self.baseline_samples_var = tk.StringVar(value=str(self.params.baseline_samples))
        self.baseline_enabled_var = tk.BooleanVar(value=self.params.baseline_enabled)

        self.r_cm_entry = ttk.Entry(box, textvariable=self.r_cm_var, width=14)
        self.accel_unit_combo = ttk.Combobox(
            box,
            textvariable=self.accel_unit_var,
            values=ACCEL_UNIT_OPTIONS,
            state="readonly",
            width=14,
        )
        self.alpha_entry = ttk.Entry(box, textvariable=self.alpha_var, width=14)
        self.baseline_samples_entry = ttk.Entry(box, textvariable=self.baseline_samples_var, width=14)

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
            ("Complementary alpha:", self.alpha_entry),
            ("Baseline samples:", self.baseline_samples_entry),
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

        self.comp_chk = ttk.Checkbutton(
            box,
            text="Enable Complementary Filter (Gyro + Accel)",
            variable=self.comp_enabled_var,
            command=self._apply_params,
        )
        self.comp_chk.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=(3, 0))
        r_idx += 1

        self.baseline_chk = ttk.Checkbutton(
            box,
            text="Enable Static Baseline Removal",
            variable=self.baseline_enabled_var,
            command=self._apply_params,
        )
        self.baseline_chk.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=(2, 0))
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

        self._sync_param_widget_states()

    def _build_display_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Plot Options", padding=(8, 4))
        box.grid(row=row, column=0, sticky="ew")

        self.show_ax_var = tk.BooleanVar(value=True)
        self.show_ay_var = tk.BooleanVar(value=True)
        self.show_az_var = tk.BooleanVar(value=True)
        self.show_axy_var = tk.BooleanVar(value=True)
        self.show_gyro_var = tk.BooleanVar(value=True)

        options = [
            ("Show ax", self.show_ax_var),
            ("Show ay", self.show_ay_var),
            ("Show az", self.show_az_var),
            ("Show in-plane a_xy", self.show_axy_var),
            ("Overlay Gyro RPM (|gz|/6)", self.show_gyro_var),
        ]
        for r_idx, (text, var) in enumerate(options):
            ttk.Checkbutton(
                box,
                text=text,
                variable=var,
                command=lambda: self._redraw(reset_toolbar=False),
            ).grid(row=r_idx, column=0, sticky="w")

    def _sync_param_widget_states(self) -> None:
        self.alpha_entry.configure(state="normal" if self.comp_enabled_var.get() else "disabled")
        self.baseline_samples_entry.configure(
            state="normal" if self.baseline_enabled_var.get() else "disabled"
        )

    def _bind_shortcuts(self) -> None:
        self.root.bind("<Left>", self._on_left_key)
        self.root.bind("<Right>", self._on_right_key)
        self.root.bind("<Control-Left>", lambda _e: self.prev_csv())
        self.root.bind("<Control-Right>", lambda _e: self.next_csv())
        self.root.bind("<Prior>", lambda _e: self.prev_csv())
        self.root.bind("<Next>", lambda _e: self.next_csv())
        self.root.bind("<plus>", lambda e: self._on_zoom_shortcut(e, 1.5))
        self.root.bind("<equal>", lambda e: self._on_zoom_shortcut(e, 1.5))
        self.root.bind("<minus>", lambda e: self._on_zoom_shortcut(e, 1.0 / 1.5))
        self.root.bind("<Key-0>", self._on_reset_view_shortcut)

    def _is_text_widget(self, widget: object) -> bool:
        return isinstance(widget, (tk.Entry, ttk.Entry, ttk.Combobox))

    def _on_left_key(self, event: tk.Event) -> str | None:
        if self._is_text_widget(event.widget):
            return None
        self.prev_csv()
        return "break"

    def _on_right_key(self, event: tk.Event) -> str | None:
        if self._is_text_widget(event.widget):
            return None
        self.next_csv()
        return "break"

    def _on_zoom_shortcut(self, event: tk.Event, factor: float) -> str | None:
        if self._is_text_widget(event.widget):
            return None
        self._step_zoom(factor)
        return "break"

    def _on_reset_view_shortcut(self, event: tk.Event) -> str | None:
        if self._is_text_widget(event.widget):
            return None
        self._reset_view()
        return "break"

    def _parse_params_from_ui(self, *, require_valid_r: bool = True) -> AccelRpmParams | None:
        try:
            alpha_raw = float(self.alpha_var.get())
            baseline_n = max(1, min(10000, int(float(self.baseline_samples_var.get()))))
        except ValueError:
            self.stats_var.set("Invalid numeric parameter; keeping previous settings.")
            return None

        if not np.isfinite(alpha_raw):
            self.stats_var.set("Invalid complementary alpha; keeping previous settings.")
            return None
        alpha = max(ALPHA_MIN, min(ALPHA_MAX, alpha_raw))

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

        return AccelRpmParams(
            r_cm=r_cm,
            accel_unit=accel_unit,
            complementary_enabled=bool(self.comp_enabled_var.get()),
            complementary_alpha=alpha,
            baseline_samples=baseline_n,
            baseline_enabled=bool(self.baseline_enabled_var.get()),
        )

    def _apply_params(self) -> None:
        self._sync_param_widget_states()
        parsed = self._parse_params_from_ui(require_valid_r=True)
        if parsed is None:
            return
        self.params = parsed
        self.r_cm_var.set(f"{parsed.r_cm:g}")
        self.alpha_var.set(f"{parsed.complementary_alpha:g}")
        self.baseline_samples_var.set(str(parsed.baseline_samples))
        self._recompute_current_csv()

    def _reset_params(self) -> None:
        self.params = AccelRpmParams()
        self.r_cm_var.set(str(self.params.r_cm))
        self.accel_unit_var.set(self.params.accel_unit)
        self.comp_enabled_var.set(self.params.complementary_enabled)
        self.alpha_var.set(str(self.params.complementary_alpha))
        self.baseline_samples_var.set(str(self.params.baseline_samples))
        self.baseline_enabled_var.set(self.params.baseline_enabled)
        self._sync_param_widget_states()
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
            complementary_enabled=parsed.complementary_enabled,
            complementary_alpha=parsed.complementary_alpha,
            baseline_samples=parsed.baseline_samples,
            baseline_enabled=parsed.baseline_enabled,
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
        self._view_xlim = None
        self._cursor_t = float(result.t_s[0]) if len(result.t_s) > 0 else 0.0
        self._redraw(reset_toolbar=True)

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
        self._redraw(status_prefix=status_prefix, reset_toolbar=False)

    # ------------------------------------------------------------------
    # Scrub & Zoom Synchronization Helpers
    # ------------------------------------------------------------------
    @staticmethod
    def _time_bounds(res: AccelRpmPipelineResult) -> tuple[float, float, float]:
        if len(res.t_s) == 0:
            return 0.0, 0.0, 0.0
        t_min = float(res.t_s[0])
        t_max = float(res.t_s[-1])
        return t_min, t_max, max(0.0, t_max - t_min)

    @staticmethod
    def _zoom_to_slider(zoom: float) -> float:
        zoom_c = max(ZOOM_MIN, min(ZOOM_MAX, float(zoom)))
        return math.log(zoom_c / ZOOM_MIN) / math.log(ZOOM_MAX / ZOOM_MIN)

    @staticmethod
    def _slider_to_zoom(u: float) -> float:
        u_c = max(0.0, min(1.0, float(u)))
        return ZOOM_MIN * ((ZOOM_MAX / ZOOM_MIN) ** u_c)

    def _clamp_xlim(self, x0: float, x1: float, t_min: float, t_max: float) -> tuple[float, float]:
        full_dur = t_max - t_min
        if full_dur <= 0.0:
            return t_min, t_max
        span = max(full_dur / ZOOM_MAX, min(full_dur, x1 - x0))
        lo = max(t_min, min(t_max - span, x0))
        return lo, lo + span

    def _sync_view_controls(self) -> None:
        res = self._current_result
        if res is None or len(res.t_s) < 2 or res.t_s[-1] <= res.t_s[0]:
            self._syncing_view = True
            try:
                self.scrub_scale.configure(from_=0.0, to=0.0)
                self.scrub_var.set(0.0)
                self.zoom_var.set(0.0)
                self.zoom_info_var.set("1.0x")
                self._update_cursor_readout()
            finally:
                self._syncing_view = False
            return

        t_min, t_max, full_dur = self._time_bounds(res)
        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        span = max(1e-9, x1 - x0)
        zoom = max(ZOOM_MIN, min(ZOOM_MAX, full_dur / span))

        self._syncing_view = True
        try:
            self.scrub_scale.configure(from_=t_min, to=t_max)
            self.scrub_var.set(max(t_min, min(t_max, self._cursor_t)))
            self.zoom_var.set(self._zoom_to_slider(zoom))
            self.zoom_info_var.set(f"{zoom:.1f}x ({span:.2f} s)")
        finally:
            self._syncing_view = False
        self._update_cursor_readout()

    def _update_cursor_readout(self) -> None:
        res = self._current_result
        if res is None or len(res.t_s) == 0:
            self.cursor_readout_var.set("t = -- s")
            return

        t_s = res.t_s
        idx = int(np.searchsorted(t_s, self._cursor_t, side="left"))
        if idx >= len(t_s):
            idx = len(t_s) - 1
        elif idx > 0 and abs(t_s[idx - 1] - self._cursor_t) <= abs(t_s[idx] - self._cursor_t):
            idx -= 1

        use_g = self.params.accel_unit == ACCEL_UNIT_G
        unit = "g" if use_g else "m/s²"
        axy_val = float(res.a_xy_g[idx] if use_g else res.a_xy_mps2[idx])
        accel_rpm_val = float(res.rpm[idx])
        gyro_str = (
            f" | Gyro = {float(res.gyro_rpm[idx]):.1f} RPM"
            if res.gyro_rpm is not None and np.isfinite(res.gyro_rpm[idx])
            else ""
        )
        self.cursor_readout_var.set(
            f"t = {float(t_s[idx]):.3f} s | a_xy = {axy_val:.2f} {unit} | "
            f"Accel = {accel_rpm_val:.1f} RPM{gyro_str}"
        )

    def _update_cursor_artists(self) -> None:
        if self._cursor_lines is None:
            return
        for line in self._cursor_lines:
            line.set_xdata([self._cursor_t, self._cursor_t])

    def _autoscale_y_for_xlim(self, x0: float, x1: float) -> None:
        if self._axes is None or self._current_result is None:
            return
        t_s = self._current_result.t_s
        if len(t_s) == 0:
            return

        mask = (t_s >= x0) & (t_s <= x1)
        if int(np.sum(mask)) < 2:
            return

        ax_raw, ax_proc, ax_rpm = self._axes
        for ax in (ax_raw, ax_proc, ax_rpm):
            y_mins: list[float] = []
            y_maxs: list[float] = []
            for line in ax.get_lines():
                if line in self._cursor_lines or not line.get_visible():
                    continue
                ydata = np.asarray(line.get_ydata(), dtype=float)
                if ydata.shape != t_s.shape:
                    continue
                seg = ydata[mask]
                fin = seg[np.isfinite(seg)]
                if fin.size > 0:
                    y_mins.append(float(np.min(fin)))
                    y_maxs.append(float(np.max(fin)))
            if not y_mins:
                continue
            lo = min(y_mins)
            hi = max(y_maxs)
            pad = 0.06 * (hi - lo) if hi > lo else 1.0
            y_lo = lo - pad
            y_hi = hi + pad
            if ax is ax_rpm:
                y_lo = max(-5.0, y_lo)
                if y_hi <= y_lo:
                    y_hi = y_lo + 10.0
            ax.set_ylim(y_lo, y_hi)

    def _apply_xlim(self, x0: float, x1: float) -> None:
        if self._axes is None or self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return
        nx0, nx1 = self._clamp_xlim(x0, x1, t_min, t_max)
        self._view_xlim = (nx0, nx1)

        self._syncing_view = True
        try:
            self._axes[2].set_xlim(nx0, nx1)
            if self.auto_y_var.get():
                self._autoscale_y_for_xlim(nx0, nx1)
        finally:
            self._syncing_view = False

        self._sync_view_controls()
        self.canvas.draw_idle()

    def _on_scrub_scale(self, val_str: str) -> None:
        if self._syncing_view or self._current_result is None or self._axes is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        self._cursor_t = max(t_min, min(t_max, float(val_str)))
        self._update_cursor_artists()

        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        span = x1 - x0
        if span < full_dur - 1e-6:
            nx0, nx1 = self._clamp_xlim(self._cursor_t - 0.5 * span, self._cursor_t + 0.5 * span, t_min, t_max)
            self._apply_xlim(nx0, nx1)
            return

        self._update_cursor_readout()
        self.canvas.draw_idle()

    def _nudge_scrub(self, direction: int) -> None:
        if self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return
        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        step = max(1.0 / max(1.0, self._current_result.fs_hz), 0.02 * (x1 - x0))
        target = max(t_min, min(t_max, self._cursor_t + direction * step))
        self._cursor_t = target
        self._update_cursor_artists()
        if (x1 - x0) < full_dur - 1e-6 and not (x0 <= target <= x1):
            span = x1 - x0
            self._apply_xlim(target - 0.5 * span, target + 0.5 * span)
        else:
            self._sync_view_controls()
            self.canvas.draw_idle()

    def _on_zoom_scale(self, val_str: str) -> None:
        if self._syncing_view or self._current_result is None or self._axes is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        zoom = self._slider_to_zoom(float(val_str))
        new_span = full_dur / zoom
        self._apply_xlim(self._cursor_t - 0.5 * new_span, self._cursor_t + 0.5 * new_span)

    def _step_zoom(self, factor: float) -> None:
        if self._current_result is None or self._axes is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        cur_span = max(1e-9, x1 - x0)
        cur_zoom = full_dur / cur_span
        new_zoom = max(ZOOM_MIN, min(ZOOM_MAX, cur_zoom * factor))
        new_span = full_dur / new_zoom
        anchor = self._cursor_t if (x0 <= self._cursor_t <= x1) else 0.5 * (x0 + x1)
        self._apply_xlim(anchor - 0.5 * new_span, anchor + 0.5 * new_span)

    def _on_canvas_scroll(self, event) -> None:
        if self._current_result is None or self._axes is None:
            return
        if event.inaxes not in self._axes or event.xdata is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        factor = 1.25 if event.button == "up" else (1.0 / 1.25)
        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        cur_span = max(1e-9, x1 - x0)
        new_zoom = max(ZOOM_MIN, min(ZOOM_MAX, (full_dur / cur_span) * factor))
        new_span = full_dur / new_zoom

        anchor = float(event.xdata)
        rel = max(0.0, min(1.0, (anchor - x0) / cur_span))
        nx0 = anchor - rel * new_span
        nx0, nx1 = self._clamp_xlim(nx0, nx0 + new_span, t_min, t_max)

        if self._cursor_t < nx0 or self._cursor_t > nx1:
            self._cursor_t = max(nx0, min(nx1, anchor))
            self._update_cursor_artists()

        self._apply_xlim(nx0, nx1)

    def _on_canvas_press(self, event) -> None:
        if self._current_result is None or self._axes is None:
            return
        if event.button != 1 or self.toolbar.mode != "":
            return
        if event.inaxes not in self._axes or event.xdata is None:
            return
        self._dragging_cursor = True
        self._set_cursor_from_canvas(float(event.xdata))

    def _on_canvas_motion(self, event) -> None:
        if not self._dragging_cursor or self._current_result is None or self._axes is None:
            return
        if event.inaxes not in self._axes or event.xdata is None:
            return
        self._set_cursor_from_canvas(float(event.xdata))

    def _on_canvas_release(self, _event) -> None:
        self._dragging_cursor = False

    def _set_cursor_from_canvas(self, xdata: float) -> None:
        if self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return
        self._cursor_t = max(t_min, min(t_max, xdata))
        self._update_cursor_artists()
        self._syncing_view = True
        try:
            self.scrub_var.set(self._cursor_t)
        finally:
            self._syncing_view = False
        self._update_cursor_readout()
        self.canvas.draw_idle()

    def _on_xlim_changed(self, ax: Axes) -> None:
        if self._syncing_view or self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return
        x0, x1 = ax.get_xlim()
        nx0, nx1 = self._clamp_xlim(x0, x1, t_min, t_max)
        self._view_xlim = (nx0, nx1)
        if self._cursor_t < nx0 or self._cursor_t > nx1:
            self._cursor_t = max(nx0, min(nx1, 0.5 * (nx0 + nx1)))
            self._update_cursor_artists()
        if self.auto_y_var.get():
            self._syncing_view = True
            try:
                self._autoscale_y_for_xlim(nx0, nx1)
            finally:
                self._syncing_view = False
        self._sync_view_controls()
        self.canvas.draw_idle()

    def _on_auto_y_toggled(self) -> None:
        if self._axes is None or self._current_result is None:
            return
        if self.auto_y_var.get():
            t_min, t_max, _ = self._time_bounds(self._current_result)
            x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
            self._syncing_view = True
            try:
                self._autoscale_y_for_xlim(x0, x1)
            finally:
                self._syncing_view = False
            self.canvas.draw_idle()
        else:
            self._redraw(reset_toolbar=False)

    def _reset_view(self) -> None:
        if self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        self._view_xlim = (t_min, t_max) if full_dur > 0.0 else None
        self._redraw(reset_toolbar=True)

    # ------------------------------------------------------------------
    # Rendering & Status
    # ------------------------------------------------------------------
    def _redraw(self, status_prefix: str = "", *, reset_toolbar: bool = False) -> None:
        if self._current_entry is None or self._current_result is None:
            return

        res = self._current_result
        entry = self._current_entry
        n_samples = len(res.t_s)
        t_min, t_max, dur = self._time_bounds(res)

        if n_samples > 0:
            self._cursor_t = max(t_min, min(t_max, self._cursor_t))
        else:
            self._cursor_t = 0.0

        if self._view_xlim is not None and dur > 0.0:
            self._view_xlim = self._clamp_xlim(self._view_xlim[0], self._view_xlim[1], t_min, t_max)
        elif dur > 0.0:
            self._view_xlim = (t_min, t_max)
        else:
            self._view_xlim = None

        use_g = self.params.accel_unit == ACCEL_UNIT_G
        unit_suffix = "g" if use_g else "m/s²"
        peak_axy = _safe_nanmax(res.a_xy_g if use_g else res.a_xy_mps2)
        peak_accel_rpm = _safe_nanmax(res.rpm)

        gyro_part = ""
        if res.gyro_rpm is not None:
            gyro_part = f"   |   Peak Gyro RPM: {_safe_nanmax(res.gyro_rpm):.1f}"

        tags: list[str] = []
        if res.complementary_applied:
            tags.append(f"Complementary α={self.params.complementary_alpha:g}")
        elif res.complementary_fallback:
            tags.append("Complementary fallback (no gyro)")
        else:
            tags.append("Fusion: Off")
        if res.baseline_applied:
            tags.append(f"Baseline: n={res.baseline_n_used}")
        tag_str = "   |   " + " | ".join(tags)

        self.stats_var.set(
            f"{status_prefix}{entry.rel_path}   |   Samples: {n_samples:,}   |   "
            f"Duration: {dur:.2f} s   |   fs: {res.fs_hz:.1f} Hz   |   "
            f"r: {res.r_cm:.3f} cm   |   Peak a_xy: {peak_axy:.2f} {unit_suffix}   |   "
            f"Peak Accel RPM: {peak_accel_rpm:.1f}{gyro_part}{tag_str}"
        )

        title = f"{entry.rel_path} — Accelerometer Centripetal Spin Rate (r={res.r_cm:.2f} cm)"
        self._syncing_view = True
        try:
            rendered = render_accel_figure(
                self.fig,
                res,
                self.params,
                title,
                show_ax=self.show_ax_var.get(),
                show_ay=self.show_ay_var.get(),
                show_az=self.show_az_var.get(),
                show_axy=self.show_axy_var.get(),
                show_gyro=self.show_gyro_var.get(),
                cursor_t=self._cursor_t,
                xlim=self._view_xlim,
            )
            if rendered is not None:
                self._axes, self._cursor_lines = rendered
                if self.auto_y_var.get() and self._view_xlim is not None:
                    self._autoscale_y_for_xlim(self._view_xlim[0], self._view_xlim[1])
                self._axes[2].callbacks.connect("xlim_changed", self._on_xlim_changed)
            else:
                self._axes = None
                self._cursor_lines = None
        finally:
            self._syncing_view = False

        if reset_toolbar:
            self.toolbar.update()
        self._sync_view_controls()
        self.canvas.draw_idle()

    def _show_empty(self, message: str) -> None:
        self._axes = None
        self._cursor_lines = None
        self._view_xlim = None
        self.fig.clear()
        ax = self.fig.add_subplot(1, 1, 1)
        ax.text(0.5, 0.5, message, transform=ax.transAxes, ha="center", va="center", fontsize=11)
        ax.set_xticks([])
        ax.set_yticks([])
        self._sync_view_controls()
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
