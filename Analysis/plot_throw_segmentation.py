"""Interactive Tkinter + Matplotlib Throw Segmentation Analyzer.

Applies two-stage accelerometer processing (Stage 1: Gravity Removal via Kalman
MEKF or 3D Complementary Filter; Stage 2: Cascaded Median -> Equiripple FIR LPF
or Normal Median Filter), gyroscope spin-rate preprocessing, and sliding-window
min/max throw segmentation to Smart-Frisbee telemetry CSVs.
"""

from __future__ import annotations

from dataclasses import dataclass, replace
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

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from throw_segmentation_engine import (  # noqa: E402
    ACCEL_AXIS_LABELS,
    ACCEL_AXIS_OPTIONS,
    ACCEL_UNIT_G,
    ACCEL_UNIT_MPS2,
    ALL_FOLDERS_LABEL,
    CsvEntry,
    DEFAULT_DATA_DIR,
    DEFAULT_FUSION_PARAMS,
    FILTER_CASCADED,
    FILTER_MEDIAN,
    FILTER_OPTIONS,
    FUSION_COMPLEMENTARY,
    FUSION_KALMAN,
    FUSION_OPTIONS,
    FusionFilterParams,
    G_MPS2,
    GyroPreprocessParams,
    SegmentedThrow,
    ThrowSegmentationParams,
    ThrowSegmentationResult,
    default_fusion_params,
    discover_accel_csvs,
    has_accel_columns,
    resolve_target,
    run_throw_segmentation_pipeline,
)

ZOOM_MIN = 1.0
ZOOM_MAX = 50.0
ACCEL_UNIT_OPTIONS: tuple[str, ...] = (ACCEL_UNIT_MPS2, ACCEL_UNIT_G)

FUSION_LABEL_TO_KEY: dict[str, str] = {
    FUSION_COMPLEMENTARY: "complementary",
    FUSION_KALMAN: "kalman",
}
FUSION_KEY_TO_LABEL: dict[str, str] = {v: k for k, v in FUSION_LABEL_TO_KEY.items()}

FILTER_LABEL_TO_KEY: dict[str, str] = {
    FILTER_MEDIAN: "median",
    FILTER_CASCADED: "cascaded",
}
FILTER_KEY_TO_LABEL: dict[str, str] = {v: k for k, v in FILTER_LABEL_TO_KEY.items()}

PANEL_DISPLAY_NAMES: dict[str, str] = {
    "accel": "Accel",
    "diag": "Δa",
    "gyro": "Gyro",
}

TRACE_DISPLAY_NAMES: dict[str, str] = {
    "ax": "ax",
    "ay": "ay",
    "az": "az",
    "amag": "|a|",
    "win_diff": "Δa",
    "rpm": "RPM",
    "free": "free",
}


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


def _stage1_badge_info(result: ThrowSegmentationResult, params: FusionFilterParams) -> tuple[str, str, str]:
    """Return ``(badge_text, edge_color, face_color)`` for Stage 1 Sensor Fusion."""
    method = result.fusion.stage1_method_used
    if method == "complementary":
        return (
            f"Stage 1: Complementary (α={params.comp_alpha:g}, "
            f"gate=[{params.gate_min_g:g}, {params.gate_max_g:g}]g)",
            "#15803d",
            "#dcfce7",
        )
    if method == "kalman_9dof":
        return (
            f"Stage 1: 9-DoF Kalman MEKF (Q={params.kalman_q_gyro:g}, "
            f"R_a={params.kalman_r_accel:g}, R_m={params.kalman_r_mag:g})",
            "#15803d",
            "#dcfce7",
        )
    if method == "kalman_6dof":
        return (
            f"Stage 1: 6-DoF Kalman fallback (no mag; Q={params.kalman_q_gyro:g}, "
            f"R_a={params.kalman_r_accel:g})",
            "#b45309",
            "#fef3c7",
        )
    if method == "fallback_no_gyro":
        return (
            "Stage 1: Fallback (no gyro — raw pass-through)",
            "#b45309",
            "#fef3c7",
        )
    return ("Stage 1: Bypassed (raw pass-through)", "#1d4ed8", "#dbeafe")


def _stage2_badge_info(result: ThrowSegmentationResult, params: FusionFilterParams) -> tuple[str, str, str]:
    """Return ``(badge_text, edge_color, face_color)`` for Stage 2 Filter."""
    f = result.fusion
    method = f.stage2_method_used
    if method == "median":
        return (
            f"Stage 2: Normal Median (w={f.effective_median_window})",
            "#15803d",
            "#dcfce7",
        )
    if method == "cascaded":
        phase_mode = "Zero-Phase" if params.fir_zero_phase else "Causal"
        return (
            f"Stage 2: Cascaded: Median({f.effective_median_window}) → "
            f"Equiripple FIR ({params.fir_cutoff_hz:g} Hz, {f.effective_fir_taps} taps, {phase_mode})",
            "#15803d",
            "#dcfce7",
        )
    if method == "cascaded_median_only":
        return (
            f"Stage 2: Cascaded: Median({f.effective_median_window}) "
            "(FIR skipped: cutoff ≥ Nyquist or short signal)",
            "#b45309",
            "#fef3c7",
        )
    return ("Stage 2: Bypassed (Stage 1 pass-through)", "#1d4ed8", "#dbeafe")


def _gyro_badge_info(
    result: ThrowSegmentationResult, gyro_params: GyroPreprocessParams
) -> tuple[str, str, str]:
    """Return ``(badge_text, edge_color, face_color)`` for Gyroscope Preprocessing."""
    if not result.has_gyro:
        return (
            "Gyro: Missing gz_dps column — throw segmentation disabled",
            "#b45309",
            "#fef3c7",
        )

    parts: list[str] = []
    if result.gyro_bias_applied:
        parts.append(f"Bias -{gyro_params.bias_samples}n ({result.gyro_bias_dps:+.1f} °/s)")
    else:
        parts.append("Bias: Raw")

    if result.gyro_lpf_applied:
        parts.append(f"Equiripple LPF {gyro_params.lowpass_cutoff_hz:g} Hz")
    elif gyro_params.lowpass_enabled:
        parts.append(f"LPF {gyro_params.lowpass_cutoff_hz:g} Hz skipped")
    else:
        parts.append("LPF: Off")

    parts.append(f"fs = {result.fs_hz:.1f} Hz")
    if result.gyro_bias_applied or result.gyro_lpf_applied:
        return (f"Gyro: {' | '.join(parts)}", "#15803d", "#dcfce7")
    return (f"Gyro: {' | '.join(parts)}", "#1d4ed8", "#dbeafe")


def _stage1_short_tag(result: ThrowSegmentationResult, params: FusionFilterParams) -> str:
    """Return compact Stage 1 status tag for the bottom stats bar."""
    method = result.fusion.stage1_method_used
    if method == "complementary":
        return f"Complementary (α={params.comp_alpha:g})"
    if method == "kalman_9dof":
        return "9-DoF Kalman MEKF"
    if method == "kalman_6dof":
        return "6-DoF Kalman (no mag)"
    if method == "fallback_no_gyro":
        return "Fallback (no gyro)"
    return "Bypassed"


def _stage2_short_tag(result: ThrowSegmentationResult, params: FusionFilterParams) -> str:
    """Return compact Stage 2 status tag for the bottom stats bar."""
    f = result.fusion
    method = f.stage2_method_used
    if method == "median":
        return f"Median(w={f.effective_median_window})"
    if method == "cascaded":
        phase = "ZP" if params.fir_zero_phase else "Causal"
        return (
            f"Cascaded(w={f.effective_median_window} → "
            f"FIR {params.fir_cutoff_hz:g}Hz/{f.effective_fir_taps}t {phase})"
        )
    if method == "cascaded_median_only":
        return f"Cascaded(w={f.effective_median_window}, FIR skipped)"
    return "Bypassed"


def _gyro_short_tag(result: ThrowSegmentationResult, gyro_params: GyroPreprocessParams) -> str:
    """Return compact Gyro preprocessing tag for the bottom stats bar."""
    if not result.has_gyro:
        return "No gyro"
    tags: list[str] = []
    if result.gyro_bias_applied:
        tags.append(f"Bias(-{gyro_params.bias_samples}n)")
    if gyro_params.lowpass_enabled:
        tags.append(
            f"LPF({gyro_params.lowpass_cutoff_hz:g}Hz)"
            if result.gyro_lpf_applied
            else "LPF(skipped)"
        )
    return " ".join(tags) if tags else "Raw"


@dataclass(frozen=True)
class MeasurePoint:
    """One user-selected measurement point stored in canonical panel units."""

    panel_key: str
    trace_key: str
    sample_idx: int
    t_s: float
    y_canon: float
    snapped: bool


def _get_panel_traces_canon(
    result: ThrowSegmentationResult,
    panel_key: str,
    *,
    signed_rpm: bool,
) -> dict[str, np.ndarray]:
    """Return canonical-unit trace arrays for ``panel_key``."""
    if panel_key == "accel":
        ax_arr, ay_arr, az_arr = result.fusion.stage2_mps2
        return {
            "ax": ax_arr,
            "ay": ay_arr,
            "az": az_arr,
            "amag": result.fusion.stage2_mag_mps2,
        }
    if panel_key == "diag":
        return {"win_diff": result.win_diff_mps2}
    rpm_arr = result.gyro_signed_rpm if signed_rpm else result.gyro_rpm
    return {"rpm": rpm_arr}


def _panel_scale_and_unit(panel_key: str, accel_unit: str) -> tuple[float, str]:
    """Return ``(canonical_to_display_scale, unit_suffix)`` for ``panel_key``."""
    if panel_key == "accel":
        if accel_unit == ACCEL_UNIT_G:
            return (1.0 / G_MPS2), "g"
        return 1.0, "m/s²"
    if panel_key == "diag":
        return 1.0, "m/s²"
    return 1.0, "RPM"


def pick_measure_point(
    result: ThrowSegmentationResult,
    panel_key: str,
    xdata: float,
    ydata_display: float,
    *,
    accel_unit: str,
    snap: bool,
    show_ax: bool,
    show_ay: bool,
    show_az: bool,
    show_amag: bool,
    signed_rpm: bool,
) -> MeasurePoint | None:
    """Pick a measurement point on ``panel_key``, optionally snapping to nearest trace."""
    t_s = result.t_s
    if len(t_s) == 0:
        return None

    scale, _ = _panel_scale_and_unit(panel_key, accel_unit)
    t_clamped = max(float(t_s[0]), min(float(t_s[-1]), float(xdata)))
    idx = int(np.argmin(np.abs(t_s - t_clamped)))

    if snap:
        traces = _get_panel_traces_canon(result, panel_key, signed_rpm=signed_rpm)
        if panel_key == "accel":
            visible_flags = {
                "ax": show_ax,
                "ay": show_ay,
                "az": show_az,
                "amag": show_amag,
            }
        elif panel_key == "diag":
            visible_flags = {"win_diff": True}
        else:
            visible_flags = {"rpm": True}

        best_key: str | None = None
        best_dist = float("inf")
        best_y_canon = 0.0
        for key, is_vis in visible_flags.items():
            if not is_vis or key not in traces:
                continue
            y_canon = float(traces[key][idx])
            if not math.isfinite(y_canon):
                continue
            dist = abs(y_canon * scale - float(ydata_display))
            if dist < best_dist:
                best_dist = dist
                best_key = key
                best_y_canon = y_canon

        if best_key is not None:
            return MeasurePoint(
                panel_key=panel_key,
                trace_key=best_key,
                sample_idx=idx,
                t_s=float(t_s[idx]),
                y_canon=best_y_canon,
                snapped=True,
            )

    y_canon_free = float(ydata_display) / scale if scale > 0.0 else float(ydata_display)
    return MeasurePoint(
        panel_key=panel_key,
        trace_key="free",
        sample_idx=idx,
        t_s=t_clamped,
        y_canon=y_canon_free,
        snapped=False,
    )


def refresh_measure_point(
    pt: MeasurePoint,
    result: ThrowSegmentationResult,
    *,
    signed_rpm: bool,
) -> MeasurePoint:
    """Update snapped point timestamp and amplitude from a recomputed ``result``."""
    if not pt.snapped or len(result.t_s) == 0:
        return pt
    idx = max(0, min(pt.sample_idx, len(result.t_s) - 1))
    traces = _get_panel_traces_canon(result, pt.panel_key, signed_rpm=signed_rpm)
    arr = traces.get(pt.trace_key)
    if arr is None or idx >= len(arr):
        return pt
    y_val = float(arr[idx])
    if not math.isfinite(y_val):
        return pt
    return MeasurePoint(
        panel_key=pt.panel_key,
        trace_key=pt.trace_key,
        sample_idx=idx,
        t_s=float(result.t_s[idx]),
        y_canon=y_val,
        snapped=True,
    )


def format_measurement_readout(
    points: list[MeasurePoint],
    accel_unit: str,
    measure_active: bool,
) -> str:
    """Format a concise 2-point measurement summary for the view bar."""
    if not points:
        if measure_active:
            return "Click any plot to place P1 (Shift+Click anytime) | Esc to clear"
        return "Measure OFF — toggle checkbox or Shift+Click any plot to pick P1 & P2"

    p1 = points[0]
    s1, u1 = _panel_scale_and_unit(p1.panel_key, accel_unit)
    p1_loc = f"{PANEL_DISPLAY_NAMES.get(p1.panel_key, p1.panel_key)}·{TRACE_DISPLAY_NAMES.get(p1.trace_key, p1.trace_key)}"
    y1 = p1.y_canon * s1
    if len(points) == 1:
        return f"P1: t={p1.t_s:.4f} s, y={y1:+.3f} {u1} [{p1_loc}]  |  Click plot for P2..."

    p2 = points[1]
    s2, u2 = _panel_scale_and_unit(p2.panel_key, accel_unit)
    p2_loc = f"{PANEL_DISPLAY_NAMES.get(p2.panel_key, p2.panel_key)}·{TRACE_DISPLAY_NAMES.get(p2.trace_key, p2.trace_key)}"
    y2 = p2.y_canon * s2

    dt_s = p2.t_s - p1.t_s
    abs_dt_s = abs(dt_s)
    freq_hz = (1.0 / abs_dt_s) if abs_dt_s > 1e-12 else float("nan")
    freq_str = f" ({freq_hz:.2f} Hz)" if math.isfinite(freq_hz) else ""

    if u1 == u2:
        dy = y2 - y1
        dy_str = f"ΔY = {dy:+.3f} {u1} (|ΔY|={abs(dy):.3f})"
    else:
        dy_str = f"Y1={y1:+.2f} {u1}, Y2={y2:+.2f} {u2}"

    return (
        f"P1({p1.t_s:.3f}s, {y1:+.2f}{u1})[{p1_loc}] → "
        f"P2({p2.t_s:.3f}s, {y2:+.2f}{u2})[{p2_loc}]  |  "
        f"Δt = {dt_s:+.4f} s (|Δt|={abs_dt_s:.4f} s{freq_str})  |  {dy_str}"
    )


def _draw_throw_overlays(
    axes: list[Axes],
    ax_accel: Axes,
    result: ThrowSegmentationResult,
    scale: float,
    *,
    selected_throw_idx: int | None,
    xlim: tuple[float, float] | None,
) -> None:
    """Render throw shaded spans, vertical markers, accel dots, and staggered labels."""
    if not result.throws:
        return

    t_s = result.t_s
    n = len(t_s)
    accel_disp = result.accel_signal_mps2 * scale

    if xlim is not None and xlim[1] > xlim[0]:
        x_span = float(xlim[1] - xlim[0])
    elif n > 1 and t_s[-1] > t_s[0]:
        x_span = float(t_s[-1] - t_s[0])
    else:
        x_span = 1.0

    label_items: list[tuple[float, str, str, str, tuple[float, float]]] = []
    rel_marker_labeled = False
    land_marker_labeled = False

    for throw in result.throws:
        is_sel = selected_throw_idx == throw.throw_index
        span_alpha = 0.28 if is_sel else 0.16
        span_color = "#10b981" if throw.is_closed else "#f59e0b"
        close_reason = getattr(throw, "close_reason", "landing" if throw.is_closed else "unclosed")
        rel_lw = 1.55 if is_sel else 1.1
        land_lw = 1.55 if is_sel else 1.1
        if not throw.is_closed or close_reason == "unclosed":
            land_color = "#d97706"
            land_ls = "--"
        elif close_reason == "rpm_interrupt":
            land_color = "#d97706"
            land_ls = "-."
        else:
            land_color = "#dc2626"
            land_ls = "-"

        for ax in axes:
            ax.axvspan(throw.release_s, throw.landing_s, color=span_color, alpha=span_alpha, zorder=1)
            ax.axvline(throw.release_s, color="#16a34a", lw=rel_lw, ls="-", alpha=0.92, zorder=4)
            ax.axvline(throw.landing_s, color=land_color, lw=land_lw, ls=land_ls, alpha=0.92, zorder=4)

        if 0 <= throw.release_idx < n:
            ry = float(accel_disp[throw.release_idx])
            if math.isfinite(ry):
                ax_accel.scatter(
                    [throw.release_s],
                    [ry],
                    color="#16a34a",
                    marker="^",
                    s=54 if is_sel else 38,
                    edgecolors="#ffffff",
                    linewidths=0.9,
                    zorder=6,
                    label="Release onset" if not rel_marker_labeled else None,
                )
                rel_marker_labeled = True

        if 0 <= throw.landing_idx < n:
            ly = float(accel_disp[throw.landing_idx])
            if math.isfinite(ly):
                ax_accel.scatter(
                    [throw.landing_s],
                    [ly],
                    color=land_color,
                    marker="v" if throw.is_closed else "s",
                    s=54 if is_sel else 38,
                    edgecolors="#ffffff",
                    linewidths=0.9,
                    zorder=6,
                    label="Landing onset" if (throw.is_closed and not land_marker_labeled) else None,
                )
                if throw.is_closed:
                    land_marker_labeled = True

        rel_tag = f"T{throw.throw_index} Rel"
        if not throw.is_closed or close_reason == "unclosed":
            land_tag = f"T{throw.throw_index} Open"
            land_tag_color = "#b45309"
        elif close_reason == "rpm_interrupt":
            land_tag = f"T{throw.throw_index} RPM"
            land_tag_color = "#b45309"
        else:
            land_tag = f"T{throw.throw_index} Land"
            land_tag_color = "#b91c1c"
        label_items.append((throw.release_s, rel_tag, "#15803d", "right", (-3, 0)))
        label_items.append((throw.landing_s, land_tag, land_tag_color, "left", (3, 0)))

    # Stagger top annotations vertically across levels using estimated horizontal spans.
    y_levels = (0.76, 0.65, 0.54)
    est_label_w = 0.08 * max(x_span, 1e-6)
    pad_dx = 0.01 * max(x_span, 1e-6)
    level_last_right: list[float] = [-float("inf")] * len(y_levels)
    xaxis_trans = ax_accel.get_xaxis_transform()

    for x_pos, text, col, ha, offset in sorted(label_items, key=lambda item: item[0]):
        x_left_edge = (x_pos - est_label_w) if ha == "right" else x_pos
        x_right_edge = x_pos if ha == "right" else (x_pos + est_label_w)

        chosen_level = 0
        for lvl_idx, last_right in enumerate(level_last_right):
            if x_left_edge >= (last_right + pad_dx):
                chosen_level = lvl_idx
                break
        else:
            chosen_level = int(np.argmin(level_last_right))

        level_last_right[chosen_level] = x_right_edge
        y_frac = y_levels[chosen_level]
        ax_accel.annotate(
            text,
            xy=(x_pos, y_frac),
            xycoords=xaxis_trans,
            xytext=offset,
            textcoords="offset points",
            ha=ha,
            va="top",
            fontsize=7.6,
            fontweight="bold",
            color=col,
            bbox=dict(boxstyle="round,pad=0.16", facecolor="#ffffff", edgecolor=col, alpha=0.88),
            clip_on=True,
            zorder=7,
        )


def render_throw_segmentation_figure(
    fig: Figure,
    result: ThrowSegmentationResult,
    fusion_params: FusionFilterParams,
    gyro_params: GyroPreprocessParams,
    seg_params: ThrowSegmentationParams,
    title: str,
    *,
    show_ax: bool = True,
    show_ay: bool = True,
    show_az: bool = True,
    show_amag: bool = False,
    show_diag_plot: bool = False,
    show_overlay: bool = True,
    signed_rpm: bool = False,
    selected_throw_idx: int | None = None,
    xlim: tuple[float, float] | None = None,
) -> list[Axes]:
    """Render 2 or 3 vertically stacked, shared-x throw segmentation panels into ``fig``."""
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
        return []

    n_plots = 3 if show_diag_plot else 2
    height_ratios = [1.2, 0.9, 1.0] if show_diag_plot else [1.15, 1.0]
    axes_raw = fig.subplots(
        n_plots,
        1,
        sharex=True,
        gridspec_kw={"height_ratios": height_ratios},
    )
    axes: list[Axes] = list(axes_raw)

    ax_accel: Axes = axes[0]
    ax_diag: Axes | None = axes[1] if show_diag_plot else None
    ax_gyro: Axes = axes[-1]

    t_s = result.t_s
    use_g = fusion_params.accel_unit == ACCEL_UNIT_G
    scale = (1.0 / G_MPS2) if use_g else 1.0
    unit_suffix = "g" if use_g else "m/s²"

    # ------------------------------------------------------------------
    # Panel 1 (Top): Processed Acceleration (Stage 2)
    # ------------------------------------------------------------------
    ax_arr, ay_arr, az_arr = result.fusion.stage2_mps2
    mag_arr = result.fusion.stage2_mag_mps2
    peak_mag = _safe_nanmax(mag_arr) * scale

    axis_colors = {
        "ax": "#d62728",
        "ay": "#2ca02c",
        "az": "#1f77b4",
        "amag": "#ea580c",
    }
    series_specs = [
        ("ax", "ax", show_ax, ax_arr * scale, axis_colors["ax"]),
        ("ay", "ay", show_ay, ay_arr * scale, axis_colors["ay"]),
        ("az", "az", show_az, az_arr * scale, axis_colors["az"]),
        ("amag", "|a|", show_amag, mag_arr * scale, axis_colors["amag"]),
    ]

    plotted_count = 0
    active_axis = seg_params.accel_axis
    for key, label, visible, arr, col in series_specs:
        if not visible:
            continue
        plotted_count += 1
        is_active = key == active_axis
        lw = 1.35 if is_active else 0.85
        alpha = 1.0 if is_active else 0.55
        lbl = f"{label} ({unit_suffix}) [seg]" if is_active else f"{label} ({unit_suffix})"
        ax_accel.plot(t_s, arr, color=col, lw=lw, alpha=alpha, label=lbl, zorder=3 if is_active else 2)

    if plotted_count == 0:
        ax_accel.text(
            0.5,
            0.5,
            "All accel axes hidden in Visible Plots & Overlays.",
            transform=ax_accel.transAxes,
            ha="center",
            va="center",
            fontsize=9.5,
            color="#6b7280",
        )

    ax_accel.axhline(0.0, color="#9ca3af", lw=0.6)
    ax_accel.grid(True, alpha=0.28)
    ax_accel.margins(x=0.0, y=0.18)

    s1_msg, s1_edge, _s1_face = _stage1_badge_info(result, fusion_params)
    s2_msg, s2_edge, _s2_face = _stage2_badge_info(result, fusion_params)
    if "#b45309" in (s1_edge, s2_edge):
        badge_edge, badge_face = "#b45309", "#fef3c7"
    elif s1_edge == "#1d4ed8" and s2_edge == "#1d4ed8":
        badge_edge, badge_face = "#1d4ed8", "#dbeafe"
    else:
        badge_edge, badge_face = "#15803d", "#dcfce7"

    unit_note = " | Seg thresholds in m/s²" if use_g else ""
    ax_accel.set_title(
        f"1. Processed Acceleration — Stage 2 ({unit_suffix}) | Active Axis: {active_axis} "
        f"(Peak |a| = {peak_mag:.2f} {unit_suffix}){unit_note}",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_accel.set_ylabel(f"Processed Accel ({unit_suffix})", fontsize=8.5)
    ax_accel.text(
        0.01,
        0.96,
        f"{s1_msg}\n{s2_msg}",
        transform=ax_accel.transAxes,
        va="top",
        ha="left",
        fontsize=7.3,
        fontweight="bold",
        color=badge_edge,
        bbox=dict(boxstyle="round,pad=0.24", facecolor=badge_face, edgecolor=badge_edge, alpha=0.90),
        zorder=8,
    )

    # ------------------------------------------------------------------
    # Optional Middle Panel: Sliding Window max - min (m/s^2)
    # ------------------------------------------------------------------
    if ax_diag is not None:
        peak_diff = _safe_nanmax(result.win_diff_mps2)
        ax_diag.plot(
            t_s,
            result.win_diff_mps2,
            color="#0284c7",
            lw=1.15,
            label=f"{seg_params.window_s:g}s Δa ({active_axis})",
            zorder=3,
        )
        ax_diag.axhline(
            seg_params.release_diff_thresh,
            color="#16a34a",
            lw=1.15,
            ls="--",
            alpha=0.88,
            label=f"Release Δa thresh ({seg_params.release_diff_thresh:g} m/s²)",
            zorder=2,
        )
        ax_diag.axhline(
            seg_params.landing_diff_thresh,
            color="#dc2626",
            lw=1.15,
            ls="--",
            alpha=0.88,
            label=f"Landing Δa thresh ({seg_params.landing_diff_thresh:g} m/s²)",
            zorder=2,
        )
        ax_diag.grid(True, alpha=0.28)
        ax_diag.margins(x=0.0, y=0.16)
        diag_top = max(peak_diff, seg_params.landing_diff_thresh, seg_params.release_diff_thresh, 1.0) * 1.18
        ax_diag.set_ylim(-1.0, diag_top)
        ax_diag.set_title(
            f"2. {seg_params.window_s:g} s Sliding Window Max − Min on {active_axis} (m/s²) — "
            f"Peak Δa = {peak_diff:.1f} m/s²",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_diag.set_ylabel("Window Δa (m/s²)", fontsize=8.5)
        ax_diag.legend(loc="upper right", fontsize=7.4, ncol=3, framealpha=0.88)

    # ------------------------------------------------------------------
    # Bottom Panel: Gyroscope Spin Rate (RPM)
    # ------------------------------------------------------------------
    gyro_panel_num = 3 if show_diag_plot else 2
    rpm_arr = result.gyro_signed_rpm if signed_rpm else result.gyro_rpm
    rpm_label = "Gyro Spin (gz/6 RPM)" if signed_rpm else "Gyro Spin (|gz|/6 RPM)"
    ax_gyro.plot(t_s, rpm_arr, color="#7c3aed", lw=1.25, label=rpm_label, zorder=3)

    rel_rpm = seg_params.release_rpm_thresh
    land_rpm = seg_params.landing_rpm_thresh
    if abs(rel_rpm - land_rpm) < 1e-9:
        prefix = "±" if signed_rpm else ""
        ax_gyro.axhline(
            rel_rpm,
            color="#059669",
            lw=1.1,
            ls="--",
            alpha=0.85,
            label=f"Rel/Land RPM thresh ({prefix}{rel_rpm:g} RPM)",
            zorder=2,
        )
        if signed_rpm:
            ax_gyro.axhline(-rel_rpm, color="#059669", lw=1.1, ls="--", alpha=0.85, zorder=2)
    else:
        ax_gyro.axhline(
            rel_rpm,
            color="#16a34a",
            lw=1.1,
            ls="--",
            alpha=0.85,
            label=f"Release RPM > {rel_rpm:g}",
            zorder=2,
        )
        ax_gyro.axhline(
            land_rpm,
            color="#dc2626",
            lw=1.1,
            ls="--",
            alpha=0.85,
            label=f"Landing RPM < {land_rpm:g}",
            zorder=2,
        )
        if signed_rpm:
            ax_gyro.axhline(-rel_rpm, color="#16a34a", lw=1.1, ls="--", alpha=0.85, zorder=2)
            ax_gyro.axhline(-land_rpm, color="#dc2626", lw=1.1, ls="--", alpha=0.85, zorder=2)

    exit_rpm_int = getattr(seg_params, "exit_rpm_interrupt_thresh", 0.0)
    if exit_rpm_int > 0.0:
        prefix = "±" if signed_rpm else ""
        ax_gyro.axhline(
            exit_rpm_int,
            color="#d97706",
            lw=1.05,
            ls=":",
            alpha=0.85,
            label=f"Exit RPM int (< {prefix}{exit_rpm_int:g} RPM)",
            zorder=2,
        )
        if signed_rpm:
            ax_gyro.axhline(-exit_rpm_int, color="#d97706", lw=1.05, ls=":", alpha=0.85, zorder=2)

    if signed_rpm:
        ax_gyro.axhline(0.0, color="#94a3b8", lw=0.7, ls=":")
        ax_gyro.margins(x=0.0, y=0.16)
    else:
        ax_gyro.margins(x=0.0, y=0.16)
        peak_rpm_plot = max(_safe_nanmax(rpm_arr), rel_rpm, land_rpm, 10.0)
        ax_gyro.set_ylim(-5.0, peak_rpm_plot * 1.18)

    if len(rpm_arr) > 0 and np.any(np.isfinite(rpm_arr)):
        peak_idx = int(np.nanargmax(np.abs(rpm_arr)))
        peak_rpm_val = float(rpm_arr[peak_idx])
        peak_str = f"{peak_rpm_val:+.1f} RPM" if signed_rpm else f"{peak_rpm_val:.1f} RPM"
    else:
        peak_str = "0.0 RPM"

    g_msg, g_edge, g_face = _gyro_badge_info(result, gyro_params)
    ax_gyro.text(
        0.01,
        0.95,
        g_msg,
        transform=ax_gyro.transAxes,
        va="top",
        ha="left",
        fontsize=7.5,
        fontweight="bold",
        color=g_edge,
        bbox=dict(boxstyle="round,pad=0.24", facecolor=g_face, edgecolor=g_edge, alpha=0.90),
        zorder=8,
    )
    ax_gyro.set_title(
        f"{gyro_panel_num}. Gyroscope Spin Rate (RPM) — Peak = {peak_str} | "
        f"Detected Throws: {len(result.throws)}",
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_gyro.set_ylabel("Spin Rate (RPM)", fontsize=8.5)
    ax_gyro.grid(True, alpha=0.28)
    ax_gyro.legend(loc="upper right", fontsize=7.4, ncol=2, framealpha=0.88)

    # ------------------------------------------------------------------
    # Throw Segmentation Overlay (across ALL subplots)
    # ------------------------------------------------------------------
    if show_overlay:
        _draw_throw_overlays(
            axes,
            ax_accel,
            result,
            scale,
            selected_throw_idx=selected_throw_idx,
            xlim=xlim,
        )

    if plotted_count > 0 or (show_overlay and result.throws):
        handles, labels = ax_accel.get_legend_handles_labels()
        if handles:
            ax_accel.legend(
                loc="upper right",
                fontsize=7.4,
                ncol=min(4, max(1, len(handles))),
                framealpha=0.88,
            )

    axes[-1].set_xlabel("Time (s)  [Scroll to zoom | Scrub slider or toolbar to pan]", fontsize=8.5)

    if xlim is not None and xlim[1] > xlim[0]:
        axes[-1].set_xlim(float(xlim[0]), float(xlim[1]))
    elif len(t_s) > 1 and t_s[-1] > t_s[0]:
        axes[-1].set_xlim(float(t_s[0]), float(t_s[-1]))

    fig.suptitle(title, fontsize=11, fontweight="bold")
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.96), h_pad=0.95)
    return axes


class ThrowSegmentationApp:
    """Interactive Tkinter + Matplotlib desktop analyzer for Throw Segmentation."""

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
        self._result_cache: dict[
            tuple[Path, FusionFilterParams, GyroPreprocessParams, ThrowSegmentationParams],
            ThrowSegmentationResult,
        ] = {}
        self._current_result: ThrowSegmentationResult | None = None
        self._current_entry: CsvEntry | None = None

        self._axes: list[Axes] = []
        self._axis_panel_map: dict[Axes, str] = {}
        self._cursor_lines: list[Line2D] = []
        self._measure_points: list[MeasurePoint] = []
        self._measure_artists: list = []
        self._measure_lines: set = set()
        self._view_xlim: tuple[float, float] | None = None
        self._cursor_t: float = 0.0
        self._selected_throw_idx: int | None = None
        self._syncing_view: bool = False
        self._syncing_throws: bool = False
        self._dragging_cursor: bool = False

        self.fusion_params = default_fusion_params()
        self.gyro_params = GyroPreprocessParams()
        self.seg_params = ThrowSegmentationParams()
        self._saved_normal_median_window: int = self.fusion_params.median_window
        self._saved_cascade_median_window: int = self.fusion_params.cascade_median_window
        self._active_filter_method_key: str = self.fusion_params.filter_method

        self.root.title("Smart Frisbee — Throw Segmentation Analyzer")
        self.root.geometry("1560x960")
        self.root.minsize(1120, 720)

        self._build_ui()
        self._bind_shortcuts()
        self._populate_folder_options()
        self._apply_folder_filter(preselect=preselect)

    # ------------------------------------------------------------------
    # UI Construction
    # ------------------------------------------------------------------
    def _build_ui(self) -> None:
        self.root.columnconfigure(0, weight=0)
        self.root.columnconfigure(1, weight=1)
        self.root.rowconfigure(0, weight=1)
        self.root.rowconfigure(1, weight=0)

        # Scrollable left sidebar container (width=360)
        sidebar_outer = ttk.Frame(self.root)
        sidebar_outer.grid(row=0, column=0, sticky="nsew")
        sidebar_outer.columnconfigure(0, weight=1)
        sidebar_outer.rowconfigure(0, weight=1)

        self._sidebar_canvas = tk.Canvas(sidebar_outer, highlightthickness=0, width=360)
        sidebar_vscroll = ttk.Scrollbar(
            sidebar_outer, orient="vertical", command=self._sidebar_canvas.yview
        )
        self._sidebar_canvas.configure(yscrollcommand=sidebar_vscroll.set)
        self._sidebar_canvas.grid(row=0, column=0, sticky="nsew")
        sidebar_vscroll.grid(row=0, column=1, sticky="ns")

        sidebar = ttk.Frame(self._sidebar_canvas, padding=(10, 8, 6, 8))
        self._sidebar_window_id = self._sidebar_canvas.create_window(
            (0, 0), window=sidebar, anchor="nw"
        )
        sidebar.columnconfigure(0, weight=1)

        sidebar.bind(
            "<Configure>",
            lambda _e: self._sidebar_canvas.configure(
                scrollregion=self._sidebar_canvas.bbox("all")
            ),
        )
        self._sidebar_canvas.bind(
            "<Configure>",
            lambda e: self._sidebar_canvas.itemconfigure(self._sidebar_window_id, width=e.width),
        )
        self._bind_sidebar_mousewheel(sidebar_outer)

        # 1. Root label + Browse Folder / Open CSV
        root_row = ttk.Frame(sidebar)
        root_row.grid(row=0, column=0, sticky="ew", pady=(0, 5))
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

        # 2. Folder filter + CSV listbox + Prev / i/N / Next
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
        self.folder_combo.grid(row=2, column=0, sticky="ew", pady=(0, 5))
        self.folder_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_folder_filter())

        ttk.Label(sidebar, text="CSV files:", font=("Segoe UI", 9, "bold")).grid(
            row=3, column=0, sticky="w", pady=(0, 2)
        )
        list_frame = ttk.Frame(sidebar)
        list_frame.grid(row=4, column=0, sticky="ew")
        list_frame.columnconfigure(0, weight=1)

        self.csv_listbox = tk.Listbox(
            list_frame,
            height=7,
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
        nav_frame.grid(row=5, column=0, sticky="ew", pady=(5, 6))
        nav_frame.columnconfigure(1, weight=1)
        self.prev_csv_btn = ttk.Button(nav_frame, text="◀ Prev CSV", command=self.prev_csv, width=11)
        self.prev_csv_btn.grid(row=0, column=0, sticky="w")
        self.csv_index_var = tk.StringVar(value="0 / 0")
        ttk.Label(nav_frame, textvariable=self.csv_index_var, anchor="center").grid(
            row=0, column=1, sticky="ew"
        )
        self.next_csv_btn = ttk.Button(nav_frame, text="Next CSV ▶", command=self.next_csv, width=11)
        self.next_csv_btn.grid(row=0, column=2, sticky="e")

        # 3. Detected Throws clickable Treeview
        self._build_throws_panel(sidebar, row=6)

        # 4. Throw Segmentation parameters
        self._build_seg_panel(sidebar, row=7)

        # 5. Stage 1 Sensor Fusion
        self._build_stage1_panel(sidebar, row=8)

        # 6. Stage 2 Filter
        self._build_stage2_panel(sidebar, row=9)

        # 7. Gyroscope Preprocessing
        self._build_gyro_panel(sidebar, row=10)

        # 8. Apply / Reset Defaults
        btn_row = ttk.Frame(sidebar)
        btn_row.grid(row=11, column=0, sticky="ew", pady=(0, 6))
        btn_row.columnconfigure(0, weight=1)
        btn_row.columnconfigure(1, weight=1)
        ttk.Button(btn_row, text="Apply Params", command=self._apply_params).grid(
            row=0, column=0, sticky="ew", padx=(0, 3)
        )
        ttk.Button(btn_row, text="Reset Defaults", command=self._reset_params).grid(
            row=0, column=1, sticky="ew", padx=(3, 0)
        )

        # 9. Visible Plots & Overlays
        self._build_display_panel(sidebar, row=12)

        # 10. Discovery summary footer
        self.discovery_var = tk.StringVar()
        self._refresh_discovery_label()
        ttk.Label(
            sidebar,
            textvariable=self.discovery_var,
            foreground="#555555",
            font=("Segoe UI", 8),
        ).grid(row=13, column=0, sticky="w", pady=(5, 0))

        self._sync_param_widget_states()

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

        # Bottom sunken stats bar
        self.stats_var = tk.StringVar(
            value="Select a CSV file to run throw segmentation analysis."
        )
        ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        ).grid(row=1, column=0, columnspan=2, sticky="ew")

    def _bind_sidebar_mousewheel(self, sidebar_outer: ttk.Frame) -> None:
        def _on_wheel(event: tk.Event) -> None:
            if event.widget in (self.csv_listbox, self.throws_tree):
                return
            delta = int(-1 * (event.delta / 120)) if event.delta else 0
            if delta != 0:
                try:
                    self._sidebar_canvas.yview_scroll(delta, "units")
                except tk.TclError:
                    pass

        sidebar_outer.bind("<Enter>", lambda _e: self._sidebar_canvas.bind_all("<MouseWheel>", _on_wheel))
        sidebar_outer.bind("<Leave>", lambda _e: self._sidebar_canvas.unbind_all("<MouseWheel>"))

    def _build_throws_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Detected Throws", padding=(6, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(0, weight=1)

        cols = ("idx", "rel", "land", "dur", "rpm", "state")
        self.throws_tree = ttk.Treeview(
            box,
            columns=cols,
            show="headings",
            height=5,
            selectmode="browse",
        )
        headings = (
            ("idx", "#", 28, "center"),
            ("rel", "Rel (s)", 56, "e"),
            ("land", "Land (s)", 58, "e"),
            ("dur", "Dur (s)", 52, "e"),
            ("rpm", "Pk RPM", 58, "e"),
            ("state", "State", 60, "center"),
        )
        for col_id, text, width, anchor in headings:
            self.throws_tree.heading(col_id, text=text)
            self.throws_tree.column(col_id, width=width, minwidth=width, stretch=False, anchor=anchor)

        tree_scroll = ttk.Scrollbar(box, orient="vertical", command=self.throws_tree.yview)
        self.throws_tree.configure(yscrollcommand=tree_scroll.set)
        self.throws_tree.grid(row=0, column=0, sticky="ew")
        tree_scroll.grid(row=0, column=1, sticky="ns")
        self.throws_tree.bind("<<TreeviewSelect>>", self._on_throw_tree_select)

    def _build_seg_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Throw Segmentation", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.seg_axis_var = tk.StringVar(value=self.seg_params.accel_axis)
        self.seg_window_var = tk.StringVar(value=str(self.seg_params.window_s))
        self.seg_rel_diff_var = tk.StringVar(value=str(self.seg_params.release_diff_thresh))
        self.seg_rel_delay_var = tk.StringVar(value=str(self.seg_params.release_gyro_delay_s))
        self.seg_rel_rpm_var = tk.StringVar(value=str(self.seg_params.release_rpm_thresh))
        self.seg_rel_rpm_hold_var = tk.StringVar(value=str(self.seg_params.min_release_rpm_hold_s))
        self.seg_land_diff_var = tk.StringVar(value=str(self.seg_params.landing_diff_thresh))
        self.seg_land_delay_var = tk.StringVar(value=str(self.seg_params.landing_gyro_delay_s))
        self.seg_land_rpm_var = tk.StringVar(value=str(self.seg_params.landing_rpm_thresh))
        self.seg_max_dur_var = tk.StringVar(value=str(self.seg_params.max_throw_duration_s))
        self.seg_exit_rpm_int_var = tk.StringVar(value=str(self.seg_params.exit_rpm_interrupt_thresh))
        self.seg_rel_cool_var = tk.StringVar(value=str(self.seg_params.post_release_cooldown_s))
        self.seg_land_cool_var = tk.StringVar(value=str(self.seg_params.post_landing_cooldown_s))

        self.seg_axis_combo = ttk.Combobox(
            box,
            textvariable=self.seg_axis_var,
            values=ACCEL_AXIS_OPTIONS,
            state="readonly",
            width=12,
        )
        self.seg_axis_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())

        fields: list[tuple[str, tk.Widget]] = [
            ("Axis:", self.seg_axis_combo),
            ("Window (s):", ttk.Entry(box, textvariable=self.seg_window_var, width=12)),
            ("Rel Δa (m/s²):", ttk.Entry(box, textvariable=self.seg_rel_diff_var, width=12)),
            ("Rel Gyro Delay (s):", ttk.Entry(box, textvariable=self.seg_rel_delay_var, width=12)),
            ("Rel RPM (>):", ttk.Entry(box, textvariable=self.seg_rel_rpm_var, width=12)),
            ("Rel RPM Hold (s):", ttk.Entry(box, textvariable=self.seg_rel_rpm_hold_var, width=12)),
            ("Land Δa (m/s²):", ttk.Entry(box, textvariable=self.seg_land_diff_var, width=12)),
            ("Land Gyro Delay (s):", ttk.Entry(box, textvariable=self.seg_land_delay_var, width=12)),
            ("Land RPM (<):", ttk.Entry(box, textvariable=self.seg_land_rpm_var, width=12)),
            ("Max Throw Dur (s):", ttk.Entry(box, textvariable=self.seg_max_dur_var, width=12)),
            ("Exit RPM Int (<):", ttk.Entry(box, textvariable=self.seg_exit_rpm_int_var, width=12)),
            ("Post-Rel Cooldown (s):", ttk.Entry(box, textvariable=self.seg_rel_cool_var, width=12)),
            ("Post-Land Cooldown (s):", ttk.Entry(box, textvariable=self.seg_land_cool_var, width=12)),
        ]
        for idx, (label, widget) in enumerate(fields):
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(
                row=idx, column=0, sticky="w", pady=1
            )
            widget.grid(row=idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())

    def _build_stage1_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Stage 1: Sensor Fusion (Gravity Removal)", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.stage1_enabled_var = tk.BooleanVar(value=self.fusion_params.stage1_enabled)
        self.fusion_method_var = tk.StringVar(
            value=FUSION_KEY_TO_LABEL.get(self.fusion_params.fusion_method, FUSION_KALMAN)
        )
        self.comp_alpha_var = tk.StringVar(value=str(self.fusion_params.comp_alpha))
        self.kalman_q_var = tk.StringVar(value=str(self.fusion_params.kalman_q_gyro))
        self.kalman_ra_var = tk.StringVar(value=str(self.fusion_params.kalman_r_accel))
        self.kalman_rm_var = tk.StringVar(value=str(self.fusion_params.kalman_r_mag))
        self.gate_min_var = tk.StringVar(value=str(self.fusion_params.gate_min_g))
        self.gate_max_var = tk.StringVar(value=str(self.fusion_params.gate_max_g))

        self.stage1_chk = ttk.Checkbutton(
            box,
            text="Enable Stage 1 (Sensor Fusion)",
            variable=self.stage1_enabled_var,
            command=self._apply_params,
        )
        self.stage1_chk.grid(row=0, column=0, columnspan=2, sticky="w", pady=(0, 3))

        self.fusion_combo = ttk.Combobox(
            box,
            textvariable=self.fusion_method_var,
            values=FUSION_OPTIONS,
            state="readonly",
            width=24,
        )
        self.comp_alpha_entry = ttk.Entry(box, textvariable=self.comp_alpha_var, width=12)
        self.kalman_q_entry = ttk.Entry(box, textvariable=self.kalman_q_var, width=12)
        self.kalman_ra_entry = ttk.Entry(box, textvariable=self.kalman_ra_var, width=12)
        self.kalman_rm_entry = ttk.Entry(box, textvariable=self.kalman_rm_var, width=12)
        self.gate_min_entry = ttk.Entry(box, textvariable=self.gate_min_var, width=12)
        self.gate_max_entry = ttk.Entry(box, textvariable=self.gate_max_var, width=12)

        fields: list[tuple[str, tk.Widget]] = [
            ("Method:", self.fusion_combo),
            ("Comp. alpha (α):", self.comp_alpha_entry),
            ("Kalman Q_gyro:", self.kalman_q_entry),
            ("Kalman R_accel:", self.kalman_ra_entry),
            ("Kalman R_mag:", self.kalman_rm_entry),
            ("1g Gate min (g):", self.gate_min_entry),
            ("1g Gate max (g):", self.gate_max_entry),
        ]
        for idx, (label, widget) in enumerate(fields, start=1):
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(
                row=idx, column=0, sticky="w", pady=1
            )
            widget.grid(row=idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())

        self.fusion_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())

    def _build_stage2_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Stage 2: Second-Stage Filter", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.stage2_enabled_var = tk.BooleanVar(value=self.fusion_params.stage2_enabled)
        self.filter_method_var = tk.StringVar(
            value=FILTER_KEY_TO_LABEL.get(self.fusion_params.filter_method, FILTER_CASCADED)
        )
        initial_med = (
            self.fusion_params.median_window
            if self.fusion_params.filter_method == "median"
            else self.fusion_params.cascade_median_window
        )
        self.median_window_var = tk.StringVar(value=str(initial_med))
        self.fir_cutoff_var = tk.StringVar(value=str(self.fusion_params.fir_cutoff_hz))
        self.fir_numtaps_var = tk.StringVar(value=str(self.fusion_params.fir_numtaps))
        self.fir_zero_phase_var = tk.BooleanVar(value=self.fusion_params.fir_zero_phase)

        self.stage2_chk = ttk.Checkbutton(
            box,
            text="Enable Stage 2 (Filter)",
            variable=self.stage2_enabled_var,
            command=self._apply_params,
        )
        self.stage2_chk.grid(row=0, column=0, columnspan=2, sticky="w", pady=(0, 3))

        self.filter_combo = ttk.Combobox(
            box,
            textvariable=self.filter_method_var,
            values=FILTER_OPTIONS,
            state="readonly",
            width=24,
        )
        self.median_window_entry = ttk.Entry(box, textvariable=self.median_window_var, width=12)
        self.fir_cutoff_entry = ttk.Entry(box, textvariable=self.fir_cutoff_var, width=12)
        self.fir_numtaps_entry = ttk.Entry(box, textvariable=self.fir_numtaps_var, width=12)

        fields: list[tuple[str, tk.Widget]] = [
            ("Method:", self.filter_combo),
            ("Median window (odd):", self.median_window_entry),
            ("FIR cutoff (Hz):", self.fir_cutoff_entry),
            ("FIR taps (odd):", self.fir_numtaps_entry),
        ]
        for idx, (label, widget) in enumerate(fields, start=1):
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(
                row=idx, column=0, sticky="w", pady=1
            )
            widget.grid(row=idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())

        self.filter_combo.bind("<<ComboboxSelected>>", self._on_filter_method_changed)

        self.fir_zero_phase_chk = ttk.Checkbutton(
            box,
            text="Zero-phase (filtfilt)",
            variable=self.fir_zero_phase_var,
            command=self._apply_params,
        )
        self.fir_zero_phase_chk.grid(row=len(fields) + 1, column=0, columnspan=2, sticky="w", pady=(3, 0))

    def _build_gyro_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Gyroscope Preprocessing", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.gyro_bias_enabled_var = tk.BooleanVar(value=self.gyro_params.bias_removal_enabled)
        self.gyro_bias_samples_var = tk.StringVar(value=str(self.gyro_params.bias_samples))
        self.gyro_lpf_enabled_var = tk.BooleanVar(value=self.gyro_params.lowpass_enabled)
        self.gyro_lpf_cutoff_var = tk.StringVar(value=str(self.gyro_params.lowpass_cutoff_hz))

        self.gyro_bias_chk = ttk.Checkbutton(
            box,
            text="Remove Bias",
            variable=self.gyro_bias_enabled_var,
            command=self._apply_params,
        )
        self.gyro_bias_chk.grid(row=0, column=0, columnspan=2, sticky="w", pady=(0, 2))

        ttk.Label(box, text="Bias samples:", font=("Segoe UI", 9)).grid(row=1, column=0, sticky="w", pady=1)
        self.gyro_bias_entry = ttk.Entry(box, textvariable=self.gyro_bias_samples_var, width=12)
        self.gyro_bias_entry.grid(row=1, column=1, sticky="ew", pady=1, padx=(6, 0))
        self.gyro_bias_entry.bind("<Return>", lambda _e: self._apply_params())

        self.gyro_lpf_chk = ttk.Checkbutton(
            box,
            text="Equiripple LPF",
            variable=self.gyro_lpf_enabled_var,
            command=self._apply_params,
        )
        self.gyro_lpf_chk.grid(row=2, column=0, columnspan=2, sticky="w", pady=(4, 2))

        ttk.Label(box, text="Cutoff (Hz):", font=("Segoe UI", 9)).grid(row=3, column=0, sticky="w", pady=1)
        self.gyro_lpf_entry = ttk.Entry(box, textvariable=self.gyro_lpf_cutoff_var, width=12)
        self.gyro_lpf_entry.grid(row=3, column=1, sticky="ew", pady=1, padx=(6, 0))
        self.gyro_lpf_entry.bind("<Return>", lambda _e: self._apply_params())

    def _build_display_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Visible Plots & Overlays", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew")
        box.columnconfigure(1, weight=1)

        self.show_ax_var = tk.BooleanVar(value=True)
        self.show_ay_var = tk.BooleanVar(value=True)
        self.show_az_var = tk.BooleanVar(value=True)
        self.show_amag_var = tk.BooleanVar(value=False)
        self.show_diag_var = tk.BooleanVar(value=False)
        self.show_overlay_var = tk.BooleanVar(value=True)
        self.signed_rpm_var = tk.BooleanVar(value=False)
        self.accel_unit_var = tk.StringVar(value=self.fusion_params.accel_unit)

        axes_row = ttk.Frame(box)
        axes_row.grid(row=0, column=0, columnspan=2, sticky="ew", pady=(0, 3))
        for c_idx, (text, var) in enumerate(
            (
                ("ax", self.show_ax_var),
                ("ay", self.show_ay_var),
                ("az", self.show_az_var),
                ("|a| mag", self.show_amag_var),
            )
        ):
            ttk.Checkbutton(
                axes_row,
                text=text,
                variable=var,
                command=lambda: self._redraw(reset_toolbar=False),
            ).grid(row=0, column=c_idx, sticky="w", padx=(0, 6))

        r_idx = 1
        for label, var in (
            ("Show 0.2s Δa Diagnostic Plot", self.show_diag_var),
            ("Show Throw Overlay", self.show_overlay_var),
            ("Signed RPM (gz/6)", self.signed_rpm_var),
        ):
            ttk.Checkbutton(
                box,
                text=label,
                variable=var,
                command=lambda: self._redraw(reset_toolbar=False),
            ).grid(row=r_idx, column=0, columnspan=2, sticky="w")
            r_idx += 1

        ttk.Label(box, text="Accel Units:", font=("Segoe UI", 9)).grid(
            row=r_idx, column=0, sticky="w", pady=(3, 1)
        )
        self.accel_unit_combo = ttk.Combobox(
            box,
            textvariable=self.accel_unit_var,
            values=ACCEL_UNIT_OPTIONS,
            state="readonly",
            width=12,
        )
        self.accel_unit_combo.grid(row=r_idx, column=1, sticky="ew", pady=(3, 1), padx=(6, 0))
        self.accel_unit_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())

    def _build_view_bar(self, parent: ttk.Frame, row: int) -> None:
        view_bar = ttk.Frame(parent, padding=(2, 4, 2, 4))
        view_bar.grid(row=row, column=0, sticky="ew")
        view_bar.columnconfigure(0, weight=1)

        # Row 0: Time scrubber + live window readout
        scrub_row = ttk.Frame(view_bar)
        scrub_row.grid(row=0, column=0, sticky="ew", pady=(0, 3))
        scrub_row.columnconfigure(2, weight=1)

        ttk.Label(scrub_row, text="Time Position:", font=("Segoe UI", 9, "bold")).grid(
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

        self.window_readout_var = tk.StringVar(value="t = [--, --] s")
        ttk.Label(
            scrub_row,
            textvariable=self.window_readout_var,
            font=("Consolas", 9),
            width=42,
            anchor="e",
        ).grid(row=0, column=4, sticky="e")

        # Row 1: Zoom slider (1x to 50x) + Auto-Y + Reset View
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

        # Row 2: 2-Point Measurement bar (Δt and ΔAmplitude)
        measure_row = ttk.Frame(view_bar)
        measure_row.grid(row=2, column=0, sticky="ew", pady=(3, 0))
        measure_row.columnconfigure(3, weight=1)

        self.measure_mode_var = tk.BooleanVar(value=False)
        ttk.Checkbutton(
            measure_row,
            text="Measure 2-Point (Δt / ΔA)",
            variable=self.measure_mode_var,
            command=self._on_measure_mode_toggled,
        ).grid(row=0, column=0, padx=(0, 8))

        self.snap_measure_var = tk.BooleanVar(value=True)
        ttk.Checkbutton(
            measure_row,
            text="Snap to Trace",
            variable=self.snap_measure_var,
        ).grid(row=0, column=1, padx=(0, 8))

        self.clear_measure_btn = ttk.Button(
            measure_row, text="Clear Points", command=self._clear_measure_points
        )
        self.clear_measure_btn.grid(row=0, column=2, padx=(0, 10))

        self.measure_readout_var = tk.StringVar(
            value=format_measurement_readout([], self.fusion_params.accel_unit, False)
        )
        ttk.Label(
            measure_row,
            textvariable=self.measure_readout_var,
            font=("Consolas", 9),
            anchor="w",
        ).grid(row=0, column=3, sticky="ew")

    # ------------------------------------------------------------------
    # Dynamic Parameter Widget States & Keyboard Shortcuts
    # ------------------------------------------------------------------
    def _sync_param_widget_states(self) -> None:
        s1_on = bool(self.stage1_enabled_var.get())
        fusion_key = FUSION_LABEL_TO_KEY.get(self.fusion_method_var.get(), "kalman")
        is_comp = fusion_key == "complementary"

        self.fusion_combo.configure(state="readonly" if s1_on else "disabled")
        self.comp_alpha_entry.configure(state="normal" if (s1_on and is_comp) else "disabled")
        kalman_state = "normal" if (s1_on and not is_comp) else "disabled"
        self.kalman_q_entry.configure(state=kalman_state)
        self.kalman_ra_entry.configure(state=kalman_state)
        self.kalman_rm_entry.configure(state=kalman_state)
        gate_state = "normal" if s1_on else "disabled"
        self.gate_min_entry.configure(state=gate_state)
        self.gate_max_entry.configure(state=gate_state)

        s2_on = bool(self.stage2_enabled_var.get())
        filter_key = FILTER_LABEL_TO_KEY.get(self.filter_method_var.get(), "cascaded")
        is_cascaded = filter_key == "cascaded"

        self.filter_combo.configure(state="readonly" if s2_on else "disabled")
        self.median_window_entry.configure(state="normal" if s2_on else "disabled")
        fir_state = "normal" if (s2_on and is_cascaded) else "disabled"
        self.fir_cutoff_entry.configure(state=fir_state)
        self.fir_numtaps_entry.configure(state=fir_state)
        self.fir_zero_phase_chk.configure(state=fir_state)

    def _on_filter_method_changed(self, _event: tk.Event | None = None) -> None:
        try:
            prev_val = int(float(self.median_window_var.get()))
            if prev_val >= 3:
                if prev_val % 2 == 0:
                    prev_val += 1
                if self._active_filter_method_key == "median":
                    self._saved_normal_median_window = prev_val
                else:
                    self._saved_cascade_median_window = prev_val
        except ValueError:
            pass

        new_key = FILTER_LABEL_TO_KEY.get(self.filter_method_var.get(), "cascaded")
        self._active_filter_method_key = new_key
        target_val = (
            self._saved_normal_median_window
            if new_key == "median"
            else self._saved_cascade_median_window
        )
        self.median_window_var.set(str(target_val))
        self._apply_params()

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
        self.root.bind("<Escape>", self._on_escape_key)

    @staticmethod
    def _is_text_widget(widget: object) -> bool:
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

    def _on_escape_key(self, event: tk.Event) -> str | None:
        if self._is_text_widget(event.widget):
            return None
        if self._measure_points:
            self._clear_measure_points()
            return "break"
        return None

    # ------------------------------------------------------------------
    # Parameter Parsing & Application
    # ------------------------------------------------------------------
    @staticmethod
    def _parse_odd_int(raw: str, minimum: int, maximum: int) -> int:
        val = int(round(float(raw)))
        val = max(minimum, min(maximum, val))
        if val % 2 == 0:
            val = val + 1 if val < maximum else val - 1
        return val

    def _parse_params_from_ui(
        self,
    ) -> tuple[FusionFilterParams, GyroPreprocessParams, ThrowSegmentationParams] | None:
        try:
            comp_alpha_raw = float(self.comp_alpha_var.get())
            q_gyro_raw = float(self.kalman_q_var.get())
            r_accel_raw = float(self.kalman_ra_var.get())
            r_mag_raw = float(self.kalman_rm_var.get())
            gate_min_raw = float(self.gate_min_var.get())
            gate_max_raw = float(self.gate_max_var.get())
            med_win = self._parse_odd_int(self.median_window_var.get(), 3, 501)
            fir_cutoff_raw = float(self.fir_cutoff_var.get())
            fir_taps = self._parse_odd_int(self.fir_numtaps_var.get(), 5, 501)

            bias_samples_raw = int(round(float(self.gyro_bias_samples_var.get())))
            gyro_lpf_cutoff_raw = float(self.gyro_lpf_cutoff_var.get())

            seg_window_raw = float(self.seg_window_var.get())
            seg_rel_diff_raw = float(self.seg_rel_diff_var.get())
            seg_rel_delay_raw = float(self.seg_rel_delay_var.get())
            seg_rel_rpm_raw = float(self.seg_rel_rpm_var.get())
            seg_rel_rpm_hold_raw = float(self.seg_rel_rpm_hold_var.get())
            seg_land_diff_raw = float(self.seg_land_diff_var.get())
            seg_land_delay_raw = float(self.seg_land_delay_var.get())
            seg_land_rpm_raw = float(self.seg_land_rpm_var.get())
            seg_max_dur_raw = float(self.seg_max_dur_var.get())
            seg_exit_rpm_int_raw = float(self.seg_exit_rpm_int_var.get())
            seg_rel_cool_raw = float(self.seg_rel_cool_var.get())
            seg_land_cool_raw = float(self.seg_land_cool_var.get())
        except ValueError:
            self.stats_var.set("Invalid numeric parameter; keeping previous settings.")
            return None

        vals = (
            comp_alpha_raw,
            q_gyro_raw,
            r_accel_raw,
            r_mag_raw,
            gate_min_raw,
            gate_max_raw,
            fir_cutoff_raw,
            gyro_lpf_cutoff_raw,
            seg_window_raw,
            seg_rel_diff_raw,
            seg_rel_delay_raw,
            seg_rel_rpm_raw,
            seg_rel_rpm_hold_raw,
            seg_land_diff_raw,
            seg_land_delay_raw,
            seg_land_rpm_raw,
            seg_max_dur_raw,
            seg_exit_rpm_int_raw,
            seg_rel_cool_raw,
            seg_land_cool_raw,
        )
        if not all(np.isfinite(v) for v in vals):
            self.stats_var.set("Non-finite numeric parameter; keeping previous settings.")
            return None

        comp_alpha = max(0.0, min(0.9999, comp_alpha_raw))
        q_gyro = max(1e-6, min(100.0, q_gyro_raw))
        r_accel = max(1e-6, min(100.0, r_accel_raw))
        r_mag = max(1e-6, min(100.0, r_mag_raw))
        gate_min = max(0.0, min(10.0, gate_min_raw))
        gate_max = max(0.0, min(10.0, gate_max_raw))
        if gate_min >= gate_max:
            self.stats_var.set("1g Gate min must be strictly less than Gate max.")
            return None

        if fir_cutoff_raw <= 0.0 or gyro_lpf_cutoff_raw <= 0.0:
            self.stats_var.set("LPF cutoff (Hz) must be > 0.")
            return None

        if seg_window_raw <= 0.0:
            self.stats_var.set("Segmentation window (s) must be > 0.")
            return None

        accel_unit = self.accel_unit_var.get()
        if accel_unit not in ACCEL_UNIT_OPTIONS:
            accel_unit = ACCEL_UNIT_MPS2

        fusion_method = FUSION_LABEL_TO_KEY.get(self.fusion_method_var.get(), "kalman")
        filter_method = FILTER_LABEL_TO_KEY.get(self.filter_method_var.get(), "cascaded")
        self._active_filter_method_key = filter_method

        if filter_method == "median":
            self._saved_normal_median_window = med_win
        else:
            self._saved_cascade_median_window = med_win

        fusion_p = FusionFilterParams(
            accel_unit=accel_unit,
            stage1_enabled=bool(self.stage1_enabled_var.get()),
            fusion_method=fusion_method,
            comp_alpha=comp_alpha,
            kalman_q_gyro=q_gyro,
            kalman_r_accel=r_accel,
            kalman_r_mag=r_mag,
            gate_min_g=gate_min,
            gate_max_g=gate_max,
            stage2_enabled=bool(self.stage2_enabled_var.get()),
            filter_method=filter_method,
            median_window=self._saved_normal_median_window,
            cascade_median_window=self._saved_cascade_median_window,
            fir_cutoff_hz=fir_cutoff_raw,
            fir_numtaps=fir_taps,
            fir_zero_phase=bool(self.fir_zero_phase_var.get()),
        )

        gyro_p = GyroPreprocessParams(
            bias_removal_enabled=bool(self.gyro_bias_enabled_var.get()),
            bias_samples=max(1, bias_samples_raw),
            lowpass_enabled=bool(self.gyro_lpf_enabled_var.get()),
            lowpass_cutoff_hz=gyro_lpf_cutoff_raw,
            lowpass_numtaps=self.gyro_params.lowpass_numtaps,
        )

        seg_axis = self.seg_axis_var.get()
        if seg_axis not in ACCEL_AXIS_OPTIONS:
            seg_axis = "ax"

        seg_p = ThrowSegmentationParams(
            accel_axis=seg_axis,
            window_s=max(1e-3, seg_window_raw),
            release_diff_thresh=max(0.0, seg_rel_diff_raw),
            release_gyro_delay_s=max(0.0, seg_rel_delay_raw),
            release_rpm_thresh=max(0.0, seg_rel_rpm_raw),
            landing_diff_thresh=max(0.0, seg_land_diff_raw),
            landing_gyro_delay_s=max(0.0, seg_land_delay_raw),
            landing_rpm_thresh=max(0.0, seg_land_rpm_raw),
            post_release_cooldown_s=max(0.0, seg_rel_cool_raw),
            post_landing_cooldown_s=max(0.0, seg_land_cool_raw),
            min_release_rpm_hold_s=max(0.0, seg_rel_rpm_hold_raw),
            max_throw_duration_s=max(0.0, seg_max_dur_raw),
            exit_rpm_interrupt_thresh=max(0.0, seg_exit_rpm_int_raw),
        )
        return fusion_p, gyro_p, seg_p

    def _sync_vars_from_params(self) -> None:
        fp = self.fusion_params
        gp = self.gyro_params
        sp = self.seg_params

        self.accel_unit_var.set(fp.accel_unit)
        self.stage1_enabled_var.set(fp.stage1_enabled)
        self.fusion_method_var.set(FUSION_KEY_TO_LABEL.get(fp.fusion_method, FUSION_KALMAN))
        self.comp_alpha_var.set(f"{fp.comp_alpha:g}")
        self.kalman_q_var.set(f"{fp.kalman_q_gyro:g}")
        self.kalman_ra_var.set(f"{fp.kalman_r_accel:g}")
        self.kalman_rm_var.set(f"{fp.kalman_r_mag:g}")
        self.gate_min_var.set(f"{fp.gate_min_g:g}")
        self.gate_max_var.set(f"{fp.gate_max_g:g}")

        self.stage2_enabled_var.set(fp.stage2_enabled)
        self.filter_method_var.set(FILTER_KEY_TO_LABEL.get(fp.filter_method, FILTER_CASCADED))
        active_med = fp.median_window if fp.filter_method == "median" else fp.cascade_median_window
        self.median_window_var.set(str(active_med))
        self.fir_cutoff_var.set(f"{fp.fir_cutoff_hz:g}")
        self.fir_numtaps_var.set(str(fp.fir_numtaps))
        self.fir_zero_phase_var.set(fp.fir_zero_phase)

        self.gyro_bias_enabled_var.set(gp.bias_removal_enabled)
        self.gyro_bias_samples_var.set(str(gp.bias_samples))
        self.gyro_lpf_enabled_var.set(gp.lowpass_enabled)
        self.gyro_lpf_cutoff_var.set(f"{gp.lowpass_cutoff_hz:g}")

        self.seg_axis_var.set(sp.accel_axis)
        self.seg_window_var.set(f"{sp.window_s:g}")
        self.seg_rel_diff_var.set(f"{sp.release_diff_thresh:g}")
        self.seg_rel_delay_var.set(f"{sp.release_gyro_delay_s:g}")
        self.seg_rel_rpm_var.set(f"{sp.release_rpm_thresh:g}")
        self.seg_rel_rpm_hold_var.set(f"{sp.min_release_rpm_hold_s:g}")
        self.seg_land_diff_var.set(f"{sp.landing_diff_thresh:g}")
        self.seg_land_delay_var.set(f"{sp.landing_gyro_delay_s:g}")
        self.seg_land_rpm_var.set(f"{sp.landing_rpm_thresh:g}")
        self.seg_max_dur_var.set(f"{sp.max_throw_duration_s:g}")
        self.seg_exit_rpm_int_var.set(f"{sp.exit_rpm_interrupt_thresh:g}")
        self.seg_rel_cool_var.set(f"{sp.post_release_cooldown_s:g}")
        self.seg_land_cool_var.set(f"{sp.post_landing_cooldown_s:g}")

    def _apply_params(self) -> None:
        self._sync_param_widget_states()
        parsed = self._parse_params_from_ui()
        if parsed is None:
            return
        self.fusion_params, self.gyro_params, self.seg_params = parsed
        self._sync_vars_from_params()
        self._recompute_current_csv()

    def _reset_params(self) -> None:
        self.fusion_params = default_fusion_params()
        self.gyro_params = GyroPreprocessParams()
        self.seg_params = ThrowSegmentationParams()
        self._saved_normal_median_window = self.fusion_params.median_window
        self._saved_cascade_median_window = self.fusion_params.cascade_median_window
        self._active_filter_method_key = self.fusion_params.filter_method
        self._sync_vars_from_params()
        self._sync_param_widget_states()
        self._recompute_current_csv()

    # ------------------------------------------------------------------
    # CSV Discovery, Loading & Folder Filtering
    # ------------------------------------------------------------------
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
        if not has_accel_columns(csv_path):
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

    def _get_pipeline_result(self, entry: CsvEntry, df: pd.DataFrame) -> ThrowSegmentationResult:
        # Pipeline always evaluates segmentation in canonical m/s²; normalize accel_unit in cache key
        cache_fusion = replace(self.fusion_params, accel_unit=ACCEL_UNIT_MPS2)
        key = (entry.path, cache_fusion, self.gyro_params, self.seg_params)
        cached = self._result_cache.get(key)
        if cached is not None:
            return cached
        res = run_throw_segmentation_pipeline(df, self.fusion_params, self.gyro_params, self.seg_params)
        self._result_cache[key] = res
        return res

    def _load_csv(self, entry: CsvEntry) -> None:
        self._current_entry = entry
        try:
            df = self._get_dataframe(entry.path)
            result = self._get_pipeline_result(entry, df)
        except Exception as exc:
            self._current_result = None
            self._selected_throw_idx = None
            self._populate_throws_tree([])
            self._show_empty(f"Failed to process {entry.rel_path}:\n{exc}")
            self.stats_var.set(f"Error: {exc}")
            return

        self._current_result = result
        self._selected_throw_idx = None
        self._measure_points = []
        self._view_xlim = None
        self._cursor_t = float(result.t_s[0]) if len(result.t_s) > 0 else 0.0
        self._populate_throws_tree(result.throws)
        self._redraw(reset_toolbar=True)

    def _recompute_current_csv(self) -> None:
        if self._current_entry is None:
            return
        try:
            df = self._get_dataframe(self._current_entry.path)
            result = self._get_pipeline_result(self._current_entry, df)
        except Exception as exc:
            self._current_result = None
            self._selected_throw_idx = None
            self._populate_throws_tree([])
            self._show_empty(f"Failed to process {self._current_entry.rel_path}:\n{exc}")
            self.stats_var.set(f"Error: {exc}")
            return

        self._current_result = result
        if self._selected_throw_idx is not None:
            valid_ids = {t.throw_index for t in result.throws}
            if self._selected_throw_idx not in valid_ids:
                self._selected_throw_idx = None
        self._populate_throws_tree(result.throws)
        self._redraw(reset_toolbar=False)

    # ------------------------------------------------------------------
    # Detected Throws Treeview & Selection Zoom
    # ------------------------------------------------------------------
    def _populate_throws_tree(self, throws: list[SegmentedThrow]) -> None:
        self._syncing_throws = True
        try:
            for item_id in self.throws_tree.get_children():
                self.throws_tree.delete(item_id)

            for throw in throws:
                close_reason = getattr(
                    throw, "close_reason", "landing" if throw.is_closed else "unclosed"
                )
                if not throw.is_closed or close_reason == "unclosed":
                    state_str = "Open"
                elif close_reason == "rpm_interrupt":
                    state_str = "RPM Int"
                else:
                    state_str = "OK"
                self.throws_tree.insert(
                    "",
                    tk.END,
                    iid=str(throw.throw_index),
                    values=(
                        f"T{throw.throw_index}",
                        f"{throw.release_s:.2f}",
                        f"{throw.landing_s:.2f}",
                        f"{throw.duration_s:.2f}",
                        f"{throw.peak_rpm:.0f}",
                        state_str,
                    ),
                )

            if self._selected_throw_idx is not None and self.throws_tree.exists(str(self._selected_throw_idx)):
                self.throws_tree.selection_set(str(self._selected_throw_idx))
                self.throws_tree.see(str(self._selected_throw_idx))
        finally:
            self._syncing_throws = False

    def _on_throw_tree_select(self, _event: tk.Event) -> None:
        if self._syncing_throws:
            return
        sel = self.throws_tree.selection()
        if not sel:
            return
        try:
            throw_idx = int(sel[0])
        except ValueError:
            return
        self.select_throw(throw_idx)

    def select_throw(self, throw_index: int) -> None:
        """Select a detected throw, zoom to ``[release-0.5, landing+0.5]``, and highlight it."""
        if self._current_result is None:
            return
        target = next((t for t in self._current_result.throws if t.throw_index == throw_index), None)
        if target is None:
            return

        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        self._selected_throw_idx = target.throw_index
        self._cursor_t = max(t_min, min(t_max, target.release_s))
        if full_dur > 0.0:
            x0 = max(t_min, target.release_s - 0.5)
            x1 = min(t_max, target.landing_s + 0.5)
            if x1 <= x0:
                x0, x1 = t_min, t_max
            self._view_xlim = (x0, x1)

        self._syncing_throws = True
        try:
            iid = str(target.throw_index)
            if self.throws_tree.exists(iid):
                self.throws_tree.selection_set(iid)
                self.throws_tree.see(iid)
        finally:
            self._syncing_throws = False

        self._redraw(reset_toolbar=False)

    # ------------------------------------------------------------------
    # Scrub & Zoom Synchronization Helpers
    # ------------------------------------------------------------------
    @staticmethod
    def _time_bounds(res: ThrowSegmentationResult) -> tuple[float, float, float]:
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

    @staticmethod
    def _clamp_xlim(x0: float, x1: float, t_min: float, t_max: float) -> tuple[float, float]:
        full_dur = t_max - t_min
        if full_dur <= 0.0:
            return t_min, t_max
        min_span = min(full_dur, max(0.05, full_dur / (ZOOM_MAX * 4.0)))
        span = max(min_span, min(full_dur, x1 - x0))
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
                self.window_readout_var.set("t = [--, --] s")
            finally:
                self._syncing_view = False
            return

        t_min, t_max, full_dur = self._time_bounds(res)
        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        span = max(1e-9, x1 - x0)
        zoom = max(ZOOM_MIN, full_dur / span)

        self._syncing_view = True
        try:
            self.scrub_scale.configure(from_=t_min, to=t_max)
            self.scrub_var.set(max(t_min, min(t_max, self._cursor_t)))
            self.zoom_var.set(self._zoom_to_slider(min(ZOOM_MAX, zoom)))
            self.zoom_info_var.set(f"{zoom:.1f}x ({span:.2f} s)")
            self.window_readout_var.set(f"t = [{x0:.2f}, {x1:.2f}] s | cur = {self._cursor_t:.3f} s")
        finally:
            self._syncing_view = False

    def _update_cursor_artists(self) -> None:
        for line in self._cursor_lines:
            line.set_xdata([self._cursor_t, self._cursor_t])

    def _autoscale_y_for_xlim(self, x0: float, x1: float) -> None:
        if not self._axes or self._current_result is None:
            return
        t_s = self._current_result.t_s
        if len(t_s) == 0:
            return

        mask = (t_s >= x0) & (t_s <= x1)
        if int(np.sum(mask)) < 2:
            return

        cursor_set = set(self._cursor_lines) | self._measure_lines
        for ax in self._axes:
            y_mins: list[float] = []
            y_maxs: list[float] = []
            for line in ax.get_lines():
                if line in cursor_set or not line.get_visible():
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
            pad_top = 0.16 * (hi - lo) if hi > lo else 1.0
            pad_bot = 0.08 * (hi - lo) if hi > lo else 1.0
            ax.set_ylim(lo - pad_bot, hi + pad_top)

    def _apply_xlim(self, x0: float, x1: float) -> None:
        if not self._axes or self._current_result is None:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return
        nx0, nx1 = self._clamp_xlim(x0, x1, t_min, t_max)
        self._view_xlim = (nx0, nx1)

        self._syncing_view = True
        try:
            self._axes[-1].set_xlim(nx0, nx1)
            if self.auto_y_var.get():
                self._autoscale_y_for_xlim(nx0, nx1)
        finally:
            self._syncing_view = False

        self._sync_view_controls()
        self.canvas.draw_idle()

    def _on_scrub_scale(self, val_str: str) -> None:
        if self._syncing_view or self._current_result is None or not self._axes:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        self._cursor_t = max(t_min, min(t_max, float(val_str)))
        self._update_cursor_artists()

        x0, x1 = self._view_xlim if self._view_xlim is not None else (t_min, t_max)
        span = x1 - x0
        if span < full_dur - 1e-6:
            nx0, nx1 = self._clamp_xlim(
                self._cursor_t - 0.5 * span, self._cursor_t + 0.5 * span, t_min, t_max
            )
            self._apply_xlim(nx0, nx1)
            return

        self._sync_view_controls()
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
        if self._syncing_view or self._current_result is None or not self._axes:
            return
        t_min, t_max, full_dur = self._time_bounds(self._current_result)
        if full_dur <= 0.0:
            return

        zoom = self._slider_to_zoom(float(val_str))
        new_span = full_dur / zoom
        self._apply_xlim(self._cursor_t - 0.5 * new_span, self._cursor_t + 0.5 * new_span)

    def _step_zoom(self, factor: float) -> None:
        if self._current_result is None or not self._axes:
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
        if self._current_result is None or not self._axes:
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
        if self._current_result is None or not self._axes:
            return
        if event.button != 1 or self.toolbar.mode != "":
            return
        if event.inaxes not in self._axes or event.xdata is None:
            return

        key_str = (event.key or "").lower()
        wants_measure = bool(self.measure_mode_var.get()) or ("shift" in key_str)
        if wants_measure and event.ydata is not None:
            panel_key = self._axis_panel_map.get(event.inaxes)
            if panel_key is not None:
                pt = pick_measure_point(
                    self._current_result,
                    panel_key,
                    float(event.xdata),
                    float(event.ydata),
                    accel_unit=self.fusion_params.accel_unit,
                    snap=bool(self.snap_measure_var.get()),
                    show_ax=bool(self.show_ax_var.get()),
                    show_ay=bool(self.show_ay_var.get()),
                    show_az=bool(self.show_az_var.get()),
                    show_amag=bool(self.show_amag_var.get()),
                    signed_rpm=bool(self.signed_rpm_var.get()),
                )
                if pt is not None:
                    if len(self._measure_points) >= 2:
                        self._measure_points = [pt]
                    else:
                        self._measure_points.append(pt)
                    self._update_measure_artists()
                    self._update_measure_readout()
                    self.canvas.draw_idle()
                    return

        self._dragging_cursor = True
        self._set_cursor_from_canvas(float(event.xdata))

    def _on_measure_mode_toggled(self) -> None:
        self._update_measure_readout()

    def _clear_measure_points(self) -> None:
        self._measure_points = []
        self._update_measure_artists()
        self._update_measure_readout()
        self.canvas.draw_idle()

    def _update_measure_readout(self) -> None:
        self.measure_readout_var.set(
            format_measurement_readout(
                self._measure_points,
                self.fusion_params.accel_unit,
                bool(self.measure_mode_var.get()),
            )
        )

    def _clear_measure_artists(self) -> None:
        for artist in self._measure_artists:
            try:
                artist.remove()
            except Exception:
                pass
        self._measure_artists = []
        self._measure_lines = set()

    def _update_measure_artists(self) -> None:
        self._clear_measure_artists()
        if not self._axes or not self._measure_points:
            return

        panel_to_ax: dict[str, Axes] = {panel: ax for ax, panel in self._axis_panel_map.items()}
        styles = [
            ("P1", "#9333ea", "o", (8, 8)),
            ("P2", "#0d9488", "D", (8, -14)),
        ]

        for idx, pt in enumerate(self._measure_points[:2]):
            tag, color, marker, text_offset = styles[idx]
            scale, _ = _panel_scale_and_unit(pt.panel_key, self.fusion_params.accel_unit)
            y_disp = pt.y_canon * scale
            for ax in self._axes:
                vline = ax.axvline(pt.t_s, color=color, lw=1.1, ls=":", alpha=0.85, zorder=7)
                self._measure_artists.append(vline)
                self._measure_lines.add(vline)

            target_ax = panel_to_ax.get(pt.panel_key)
            if target_ax is not None:
                (dot,) = target_ax.plot(
                    [pt.t_s],
                    [y_disp],
                    marker=marker,
                    markersize=7.5,
                    color=color,
                    markeredgecolor="#ffffff",
                    markeredgewidth=1.0,
                    linestyle="None",
                    zorder=8,
                )
                self._measure_artists.append(dot)
                self._measure_lines.add(dot)
                ann = target_ax.annotate(
                    tag,
                    xy=(pt.t_s, y_disp),
                    xytext=text_offset,
                    textcoords="offset points",
                    fontsize=8,
                    fontweight="bold",
                    color=color,
                    bbox=dict(
                        boxstyle="round,pad=0.18",
                        facecolor="#ffffff",
                        edgecolor=color,
                        alpha=0.92,
                    ),
                    zorder=9,
                )
                self._measure_artists.append(ann)

        if len(self._measure_points) == 2:
            p1, p2 = self._measure_points
            t_lo, t_hi = (p1.t_s, p2.t_s) if p1.t_s <= p2.t_s else (p2.t_s, p1.t_s)
            if t_hi > t_lo:
                for ax in self._axes:
                    span = ax.axvspan(t_lo, t_hi, color="#9333ea", alpha=0.08, zorder=2)
                    self._measure_artists.append(span)

            if p1.panel_key == p2.panel_key and p1.panel_key in panel_to_ax:
                s_same, _ = _panel_scale_and_unit(p1.panel_key, self.fusion_params.accel_unit)
                target_ax = panel_to_ax[p1.panel_key]
                (conn,) = target_ax.plot(
                    [p1.t_s, p2.t_s],
                    [p1.y_canon * s_same, p2.y_canon * s_same],
                    color="#6b21a8",
                    lw=1.1,
                    ls="--",
                    alpha=0.8,
                    zorder=7,
                )
                self._measure_artists.append(conn)
                self._measure_lines.add(conn)

    def _on_canvas_motion(self, event) -> None:
        if not self._dragging_cursor or self._current_result is None or not self._axes:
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
        self._sync_view_controls()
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
        if not self._axes or self._current_result is None:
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
    # Rendering & Bottom Stats
    # ------------------------------------------------------------------
    def _redraw(self, *, reset_toolbar: bool = False) -> None:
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

        s1_tag = _stage1_short_tag(res, self.fusion_params)
        s2_tag = _stage2_short_tag(res, self.fusion_params)
        gyro_tag = _gyro_short_tag(res, self.gyro_params)

        closed_count = sum(1 for t in res.throws if t.is_closed)
        open_count = len(res.throws) - closed_count
        if not res.has_gyro:
            throw_summary = "Throws: N/A (no gyro)"
        elif open_count > 0:
            throw_summary = f"Throws: {len(res.throws)} ({closed_count} closed, {open_count} open)"
        else:
            throw_summary = f"Throws: {len(res.throws)} ({closed_count} closed)"

        self.stats_var.set(
            f"{entry.rel_path}   |   Samples: {n_samples:,} ({dur:.2f} s)   |   "
            f"fs: {res.fs_hz:.1f} Hz   |   S1: {s1_tag}   |   S2: {s2_tag}   |   "
            f"Gyro: {gyro_tag}   |   Axis: {self.seg_params.accel_axis}   |   {throw_summary}"
        )

        title = f"{entry.rel_path} — Throw Segmentation Analyzer"
        self._syncing_view = True
        try:
            show_diag = bool(self.show_diag_var.get())
            axes = render_throw_segmentation_figure(
                self.fig,
                res,
                self.fusion_params,
                self.gyro_params,
                self.seg_params,
                title,
                show_ax=bool(self.show_ax_var.get()),
                show_ay=bool(self.show_ay_var.get()),
                show_az=bool(self.show_az_var.get()),
                show_amag=bool(self.show_amag_var.get()),
                show_diag_plot=show_diag,
                show_overlay=bool(self.show_overlay_var.get()),
                signed_rpm=bool(self.signed_rpm_var.get()),
                selected_throw_idx=self._selected_throw_idx,
                xlim=self._view_xlim,
            )
            self._axes = axes
            panel_keys = ["accel", "diag", "gyro"] if show_diag else ["accel", "gyro"]
            self._axis_panel_map = dict(zip(self._axes, panel_keys))

            if self._measure_points:
                signed_flag = bool(self.signed_rpm_var.get())
                self._measure_points = [
                    refresh_measure_point(pt, res, signed_rpm=signed_flag)
                    for pt in self._measure_points
                ]
            self._measure_artists = []
            self._measure_lines = set()

            self._cursor_lines = []
            if self._axes:
                for ax in self._axes:
                    line = ax.axvline(
                        self._cursor_t, color="#111827", lw=0.95, ls="--", alpha=0.55, zorder=6
                    )
                    self._cursor_lines.append(line)
                self._update_measure_artists()
                if self.auto_y_var.get() and self._view_xlim is not None:
                    self._autoscale_y_for_xlim(self._view_xlim[0], self._view_xlim[1])
                self._axes[-1].callbacks.connect("xlim_changed", self._on_xlim_changed)
        finally:
            self._syncing_view = False

        if reset_toolbar:
            self.toolbar.update()
        self._sync_view_controls()
        self._update_measure_readout()
        self.canvas.draw_idle()

    def _show_empty(self, message: str) -> None:
        self._axes = []
        self._axis_panel_map = {}
        self._cursor_lines = []
        self._measure_artists = []
        self._measure_lines = set()
        self._view_xlim = None
        self._update_measure_readout()
        self.fig.clear()
        ax = self.fig.add_subplot(1, 1, 1)
        ax.text(0.5, 0.5, message, transform=ax.transAxes, ha="center", va="center", fontsize=11)
        ax.set_xticks([])
        ax.set_yticks([])
        self._sync_view_controls()
        self.canvas.draw_idle()


def main(argv: list[str] | None = None) -> int:
    """Launch the interactive Smart-Frisbee Throw Segmentation Analyzer."""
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
    ThrowSegmentationApp(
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
