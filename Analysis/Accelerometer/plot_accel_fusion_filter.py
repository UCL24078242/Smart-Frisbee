"""Interactive Tkinter + Matplotlib viewer for Accelerometer Sensor Fusion & Filtering.

Explores two-stage processing of raw 3-axis accelerometer telemetry:
- Stage 1 (Sensor Fusion): Gravity removal in the rotating/tilted body frame using
  either a 3D Gyro+Accel Complementary Filter or a 9-DoF Quaternion Error-State
  Kalman Filter (MEKF with automatic 6-DoF fallback if magnetometer is absent).
- Stage 2 (Second-Stage Filter): Noise and impulse spike suppression using either a
  Normal Median Filter or a Cascaded Median -> Equiripple FIR Low-Pass Filter
  (zero-phase filtfilt or causal lfilter).
"""

from __future__ import annotations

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

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from accel_fusion_dsp import (  # noqa: E402
    ACCEL_UNIT_G,
    ACCEL_UNIT_MPS2,
    ACCEL_UNIT_OPTIONS,
    ALL_FOLDERS_LABEL,
    CsvEntry,
    DEFAULT_DATA_DIR,
    FILTER_CASCADED,
    FILTER_MEDIAN,
    FILTER_OPTIONS,
    FUSION_COMPLEMENTARY,
    FUSION_KALMAN,
    FUSION_OPTIONS,
    FusionFilterParams,
    FusionFilterResult,
    G_MPS2,
    compute_fusion_filter_pipeline,
    discover_accel_csvs,
    has_accel_columns,
    resolve_target,
)

ZOOM_MIN = 1.0
ZOOM_MAX = 50.0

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


def _stage1_badge_info(result: FusionFilterResult, params: FusionFilterParams) -> tuple[str, str, str]:
    """Return ``(badge_text, edge_color, face_color)`` for Stage 1 Sensor Fusion."""
    method = result.stage1_method_used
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


def _stage2_badge_info(result: FusionFilterResult, params: FusionFilterParams) -> tuple[str, str, str]:
    """Return ``(badge_text, edge_color, face_color)`` for Stage 2 Filter."""
    method = result.stage2_method_used
    if method == "median":
        return (
            f"Stage 2: Normal Median (w={result.effective_median_window})",
            "#15803d",
            "#dcfce7",
        )
    if method == "cascaded":
        phase_mode = "Zero-Phase" if params.fir_zero_phase else "Causal"
        return (
            f"Stage 2: Cascaded: Median({result.effective_median_window}) → "
            f"Equiripple FIR ({params.fir_cutoff_hz:g} Hz, {result.effective_fir_taps} taps, {phase_mode})",
            "#15803d",
            "#dcfce7",
        )
    if method == "cascaded_median_only":
        return (
            f"Stage 2: Cascaded: Median({result.effective_median_window}) "
            "(FIR skipped: cutoff ≥ Nyquist or short signal)",
            "#b45309",
            "#fef3c7",
        )
    return ("Stage 2: Bypassed (Stage 1 pass-through)", "#1d4ed8", "#dbeafe")


def _stage1_short_tag(result: FusionFilterResult, params: FusionFilterParams) -> str:
    """Return compact Stage 1 status tag for the bottom stats bar."""
    method = result.stage1_method_used
    if method == "complementary":
        return f"Complementary (α={params.comp_alpha:g})"
    if method == "kalman_9dof":
        return "9-DoF Kalman MEKF"
    if method == "kalman_6dof":
        return "6-DoF Kalman (no mag)"
    if method == "fallback_no_gyro":
        return "Fallback (no gyro)"
    return "Bypassed"


def _stage2_short_tag(result: FusionFilterResult, params: FusionFilterParams) -> str:
    """Return compact Stage 2 status tag for the bottom stats bar."""
    method = result.stage2_method_used
    if method == "median":
        return f"Median(w={result.effective_median_window})"
    if method == "cascaded":
        phase = "ZP" if params.fir_zero_phase else "Causal"
        return (
            f"Cascaded(w={result.effective_median_window} → "
            f"FIR {params.fir_cutoff_hz:g}Hz/{result.effective_fir_taps}t {phase})"
        )
    if method == "cascaded_median_only":
        return f"Cascaded(w={result.effective_median_window}, FIR skipped)"
    return "Bypassed"


STAGE_DISPLAY_NAMES: dict[str, str] = {
    "raw": "Raw",
    "stage1": "Stage 1",
    "stage2": "Stage 2",
}

TRACE_DISPLAY_NAMES: dict[str, str] = {
    "ax": "ax",
    "ay": "ay",
    "az": "az",
    "amag": "|a|",
    "free": "free",
}


@dataclass(frozen=True)
class MeasurePoint:
    """One user-selected measurement point stored in canonical m/s² units."""

    stage_key: str
    trace_key: str
    sample_idx: int
    t_s: float
    y_mps2: float
    snapped: bool


def _get_stage_traces_mps2(result: FusionFilterResult, stage_key: str) -> dict[str, np.ndarray]:
    """Return mapping of trace keys to m/s² arrays for ``stage_key``."""
    if stage_key == "raw":
        ax_arr, ay_arr, az_arr = result.raw_mps2
        mag_arr = result.raw_mag_mps2
    elif stage_key == "stage1":
        ax_arr, ay_arr, az_arr = result.stage1_mps2
        mag_arr = result.stage1_mag_mps2
    else:
        ax_arr, ay_arr, az_arr = result.stage2_mps2
        mag_arr = result.stage2_mag_mps2
    return {"ax": ax_arr, "ay": ay_arr, "az": az_arr, "amag": mag_arr}


def pick_measure_point(
    result: FusionFilterResult,
    stage_key: str,
    xdata: float,
    ydata_display: float,
    *,
    unit: str,
    snap: bool,
    show_ax: bool,
    show_ay: bool,
    show_az: bool,
    show_amag: bool,
) -> MeasurePoint | None:
    """Pick a measurement point on ``stage_key``, optionally snapping to the nearest visible trace."""
    t_s = result.t_s
    if len(t_s) == 0:
        return None

    scale = (1.0 / G_MPS2) if unit == ACCEL_UNIT_G else 1.0
    t_clamped = max(float(t_s[0]), min(float(t_s[-1]), float(xdata)))
    idx = int(np.argmin(np.abs(t_s - t_clamped)))

    if snap:
        traces = _get_stage_traces_mps2(result, stage_key)
        visible_flags = {
            "ax": show_ax,
            "ay": show_ay,
            "az": show_az,
            "amag": show_amag,
        }
        best_key: str | None = None
        best_dist = float("inf")
        best_y_mps2 = 0.0
        for key, is_vis in visible_flags.items():
            if not is_vis:
                continue
            y_mps2 = float(traces[key][idx])
            if not math.isfinite(y_mps2):
                continue
            dist = abs(y_mps2 * scale - float(ydata_display))
            if dist < best_dist:
                best_dist = dist
                best_key = key
                best_y_mps2 = y_mps2

        if best_key is not None:
            return MeasurePoint(
                stage_key=stage_key,
                trace_key=best_key,
                sample_idx=idx,
                t_s=float(t_s[idx]),
                y_mps2=best_y_mps2,
                snapped=True,
            )

    y_mps2_free = float(ydata_display) / scale if scale > 0.0 else float(ydata_display)
    return MeasurePoint(
        stage_key=stage_key,
        trace_key="free",
        sample_idx=idx,
        t_s=t_clamped,
        y_mps2=y_mps2_free,
        snapped=False,
    )


def refresh_measure_point(pt: MeasurePoint, result: FusionFilterResult) -> MeasurePoint:
    """Update snapped point timestamp and amplitude from a recomputed ``result``."""
    if not pt.snapped or len(result.t_s) == 0:
        return pt
    idx = max(0, min(pt.sample_idx, len(result.t_s) - 1))
    traces = _get_stage_traces_mps2(result, pt.stage_key)
    arr = traces.get(pt.trace_key)
    if arr is None or idx >= len(arr):
        return pt
    y_val = float(arr[idx])
    if not math.isfinite(y_val):
        return pt
    return MeasurePoint(
        stage_key=pt.stage_key,
        trace_key=pt.trace_key,
        sample_idx=idx,
        t_s=float(result.t_s[idx]),
        y_mps2=y_val,
        snapped=True,
    )


def compute_measurement_delta(p1: MeasurePoint, p2: MeasurePoint, unit: str) -> dict[str, float]:
    """Compute time and amplitude differences between ``p1`` and ``p2`` in ``unit``."""
    scale = (1.0 / G_MPS2) if unit == ACCEL_UNIT_G else 1.0
    dt_s = p2.t_s - p1.t_s
    abs_dt_s = abs(dt_s)
    freq_hz = (1.0 / abs_dt_s) if abs_dt_s > 1e-12 else float("nan")
    y1 = p1.y_mps2 * scale
    y2 = p2.y_mps2 * scale
    dy = y2 - y1
    return {
        "dt_s": dt_s,
        "abs_dt_s": abs_dt_s,
        "freq_hz": freq_hz,
        "y1": y1,
        "y2": y2,
        "dy": dy,
        "abs_dy": abs(dy),
    }


def format_measurement_readout(
    points: list[MeasurePoint],
    unit: str,
    measure_active: bool,
) -> str:
    """Format a concise 2-point measurement summary for the view bar."""
    unit_suffix = "g" if unit == ACCEL_UNIT_G else "m/s²"
    scale = (1.0 / G_MPS2) if unit == ACCEL_UNIT_G else 1.0

    if not points:
        if measure_active:
            return "Click any plot to place P1 (Shift+Click anytime) | Esc to clear"
        return "Measure OFF — toggle checkbox or Shift+Click any plot to pick P1 & P2"

    p1 = points[0]
    p1_loc = f"{STAGE_DISPLAY_NAMES.get(p1.stage_key, p1.stage_key)}·{TRACE_DISPLAY_NAMES.get(p1.trace_key, p1.trace_key)}"
    y1 = p1.y_mps2 * scale
    if len(points) == 1:
        return f"P1: t={p1.t_s:.4f} s, y={y1:+.3f} {unit_suffix} [{p1_loc}]  |  Click plot for P2..."

    p2 = points[1]
    p2_loc = f"{STAGE_DISPLAY_NAMES.get(p2.stage_key, p2.stage_key)}·{TRACE_DISPLAY_NAMES.get(p2.trace_key, p2.trace_key)}"
    d = compute_measurement_delta(p1, p2, unit)
    freq_str = f" ({d['freq_hz']:.2f} Hz)" if math.isfinite(d["freq_hz"]) else ""
    return (
        f"P1({p1.t_s:.3f}s, {d['y1']:+.2f})[{p1_loc}] → "
        f"P2({p2.t_s:.3f}s, {d['y2']:+.2f})[{p2_loc}]  |  "
        f"Δt = {d['dt_s']:+.4f} s (|Δt|={d['abs_dt_s']:.4f} s{freq_str})  |  "
        f"ΔA = {d['dy']:+.3f} {unit_suffix} (|ΔA|={d['abs_dy']:.3f})"
    )


def render_fusion_filter_figure(
    fig: Figure,
    result: FusionFilterResult,
    params: FusionFilterParams,
    title: str,
    *,
    show_raw_plot: bool = True,
    show_stage1_plot: bool = True,
    show_stage2_plot: bool = True,
    show_ax: bool = True,
    show_ay: bool = True,
    show_az: bool = True,
    show_amag: bool = False,
    xlim: tuple[float, float] | None = None,
) -> list[Axes]:
    """Render 1 to 3 vertically stacked acceleration plots for Raw, Stage 1 Fusion, and Stage 2 Filter."""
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

    panel_specs: list[tuple[str, tuple[np.ndarray, np.ndarray, np.ndarray], np.ndarray]] = []
    if show_raw_plot:
        panel_specs.append(("raw", result.raw_mps2, result.raw_mag_mps2))
    if show_stage1_plot:
        panel_specs.append(("stage1", result.stage1_mps2, result.stage1_mag_mps2))
    if show_stage2_plot:
        panel_specs.append(("stage2", result.stage2_mps2, result.stage2_mag_mps2))

    if not panel_specs:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "All stage plots are hidden. Enable at least one plot in the sidebar.",
            transform=ax.transAxes,
            ha="center",
            va="center",
            fontsize=10.5,
            color="#4b5563",
        )
        ax.set_xticks([])
        ax.set_yticks([])
        fig.suptitle(title, fontsize=11, fontweight="bold")
        fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.96))
        return []

    n_plots = len(panel_specs)
    axes_raw = fig.subplots(n_plots, 1, sharex=True)
    axes: list[Axes] = [axes_raw] if n_plots == 1 else list(axes_raw)

    t_s = result.t_s
    use_g = params.accel_unit == ACCEL_UNIT_G
    scale = (1.0 / G_MPS2) if use_g else 1.0
    unit_suffix = "g" if use_g else "m/s²"

    axis_colors = {
        "ax": "#d62728",
        "ay": "#2ca02c",
        "az": "#1f77b4",
        "|a|": "#ea580c",
    }

    for idx, (stage_key, triplet_mps2, mag_mps2) in enumerate(panel_specs):
        ax = axes[idx]
        ax_arr, ay_arr, az_arr = triplet_mps2
        mag_disp = mag_mps2 * scale
        peak_mag = _safe_nanmax(mag_disp)

        series_specs = [
            ("ax", show_ax, ax_arr * scale, axis_colors["ax"], 0.95),
            ("ay", show_ay, ay_arr * scale, axis_colors["ay"], 0.95),
            ("az", show_az, az_arr * scale, axis_colors["az"], 0.95),
            ("|a|", show_amag, mag_disp, axis_colors["|a|"], 1.25),
        ]

        plotted_count = 0
        for label, visible, arr, col, lw in series_specs:
            if not visible:
                continue
            plotted_count += 1
            ax.plot(t_s, arr, color=col, lw=lw, label=f"{label} ({unit_suffix})")

        if plotted_count == 0:
            ax.text(
                0.5,
                0.5,
                "All axes hidden in Visible Plots & Axes.",
                transform=ax.transAxes,
                ha="center",
                va="center",
                fontsize=9.5,
                color="#6b7280",
            )

        ax.axhline(0.0, color="#9ca3af", lw=0.6)
        ax.grid(True, alpha=0.28)
        ax.margins(x=0.0, y=0.14)

        if stage_key == "raw":
            ax.set_title(
                f"Raw Acceleration (Peak |a| = {peak_mag:.2f} {unit_suffix})",
                loc="left",
                fontsize=9.5,
                fontweight="bold",
            )
            ax.set_ylabel(f"Raw Accel ({unit_suffix})", fontsize=8.5)
            badge_msg = f"Raw Input (fs = {result.fs_hz:.1f} Hz)"
            badge_edge, badge_face = "#334155", "#f1f5f9"
        elif stage_key == "stage1":
            ax.set_title(
                f"Stage 1: Sensor Fusion — Gravity Removed (Peak |a| = {peak_mag:.2f} {unit_suffix})",
                loc="left",
                fontsize=9.5,
                fontweight="bold",
            )
            ax.set_ylabel(f"Stage 1 ({unit_suffix})", fontsize=8.5)
            badge_msg, badge_edge, badge_face = _stage1_badge_info(result, params)
        else:
            ax.set_title(
                f"Stage 2: Filtered Acceleration (Peak |a| = {peak_mag:.2f} {unit_suffix})",
                loc="left",
                fontsize=9.5,
                fontweight="bold",
            )
            ax.set_ylabel(f"Stage 2 ({unit_suffix})", fontsize=8.5)
            badge_msg, badge_edge, badge_face = _stage2_badge_info(result, params)

        ax.text(
            0.01,
            0.95,
            badge_msg,
            transform=ax.transAxes,
            va="top",
            ha="left",
            fontsize=7.6,
            fontweight="bold",
            color=badge_edge,
            bbox=dict(boxstyle="round,pad=0.24", facecolor=badge_face, edgecolor=badge_edge, alpha=0.92),
        )

        if plotted_count > 0:
            ax.legend(
                loc="upper right",
                fontsize=7.5,
                ncol=min(4, plotted_count),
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


class AccelFusionFilterApp:
    """Interactive Tkinter + Matplotlib explorer for two-stage accel sensor fusion & filtering."""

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
        self._result_cache: dict[tuple[Path, FusionFilterParams], FusionFilterResult] = {}
        self._current_result: FusionFilterResult | None = None
        self._current_entry: CsvEntry | None = None

        self._axes: list[Axes] = []
        self._axis_stage_map: dict[Axes, str] = {}
        self._cursor_lines: list[Line2D] = []
        self._measure_points: list[MeasurePoint] = []
        self._measure_artists: list = []
        self._measure_lines: set = set()
        self._view_xlim: tuple[float, float] | None = None
        self._cursor_t: float = 0.0
        self._syncing_view: bool = False
        self._dragging_cursor: bool = False

        self.params = FusionFilterParams()
        self._saved_normal_median_window: int = self.params.median_window
        self._saved_cascade_median_window: int = self.params.cascade_median_window
        self._active_filter_method_key: str = self.params.filter_method

        self.root.title("Smart Frisbee — Accelerometer Sensor Fusion & Two-Stage Filter Explorer")
        self.root.geometry("1520x940")
        self.root.minsize(1100, 700)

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

        # Scrollable left sidebar container
        sidebar_outer = ttk.Frame(self.root)
        sidebar_outer.grid(row=0, column=0, sticky="nsew")
        sidebar_outer.columnconfigure(0, weight=1)
        sidebar_outer.rowconfigure(0, weight=1)

        self._sidebar_canvas = tk.Canvas(sidebar_outer, highlightthickness=0, width=348)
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

        # Row 0: Root + Browse Folder / Open CSV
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

        # Row 1-2: Folder filter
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

        # Row 3-4: CSV Listbox
        ttk.Label(sidebar, text="CSV files:", font=("Segoe UI", 9, "bold")).grid(
            row=3, column=0, sticky="w", pady=(0, 2)
        )
        list_frame = ttk.Frame(sidebar)
        list_frame.grid(row=4, column=0, sticky="ew")
        list_frame.columnconfigure(0, weight=1)

        self.csv_listbox = tk.Listbox(
            list_frame,
            height=8,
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

        # Row 5: Prev / index / Next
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

        # Row 6: Stage 1 Sensor Fusion
        self._build_stage1_panel(sidebar, row=6)

        # Row 7: Stage 2 Filter
        self._build_stage2_panel(sidebar, row=7)

        # Row 8: Apply / Reset
        btn_row = ttk.Frame(sidebar)
        btn_row.grid(row=8, column=0, sticky="ew", pady=(0, 6))
        btn_row.columnconfigure(0, weight=1)
        btn_row.columnconfigure(1, weight=1)
        ttk.Button(btn_row, text="Apply Params", command=self._apply_params).grid(
            row=0, column=0, sticky="ew", padx=(0, 3)
        )
        ttk.Button(btn_row, text="Reset Defaults", command=self._reset_params).grid(
            row=0, column=1, sticky="ew", padx=(3, 0)
        )

        # Row 9: Visible Plots & Axes
        self._build_display_panel(sidebar, row=9)

        # Row 10: Discovery summary footer
        self.discovery_var = tk.StringVar()
        self._refresh_discovery_label()
        ttk.Label(
            sidebar,
            textvariable=self.discovery_var,
            foreground="#555555",
            font=("Segoe UI", 8),
        ).grid(row=10, column=0, sticky="w", pady=(5, 0))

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
            value="Select a CSV file to inspect accelerometer sensor fusion and filtering."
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
            if event.widget is self.csv_listbox:
                return
            delta = int(-1 * (event.delta / 120)) if event.delta else 0
            if delta != 0:
                self._sidebar_canvas.yview_scroll(delta, "units")

        def _bind_tree(widget: tk.Widget) -> None:
            widget.bind("<MouseWheel>", _on_wheel, add="+")

        self._sidebar_scroll_binder = _bind_tree
        sidebar_outer.bind("<Enter>", lambda _e: self._sidebar_canvas.bind_all("<MouseWheel>", _on_wheel))
        sidebar_outer.bind("<Leave>", lambda _e: self._sidebar_canvas.unbind_all("<MouseWheel>"))

    def _build_stage1_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Stage 1: Sensor Fusion (Gravity Removal)", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.stage1_enabled_var = tk.BooleanVar(value=self.params.stage1_enabled)
        self.fusion_method_var = tk.StringVar(
            value=FUSION_KEY_TO_LABEL.get(self.params.fusion_method, FUSION_COMPLEMENTARY)
        )
        self.comp_alpha_var = tk.StringVar(value=str(self.params.comp_alpha))
        self.kalman_q_var = tk.StringVar(value=str(self.params.kalman_q_gyro))
        self.kalman_ra_var = tk.StringVar(value=str(self.params.kalman_r_accel))
        self.kalman_rm_var = tk.StringVar(value=str(self.params.kalman_r_mag))
        self.gate_min_var = tk.StringVar(value=str(self.params.gate_min_g))
        self.gate_max_var = tk.StringVar(value=str(self.params.gate_max_g))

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

        self.stage2_enabled_var = tk.BooleanVar(value=self.params.stage2_enabled)
        self.filter_method_var = tk.StringVar(
            value=FILTER_KEY_TO_LABEL.get(self.params.filter_method, FILTER_CASCADED)
        )
        initial_med = (
            self.params.median_window
            if self.params.filter_method == "median"
            else self.params.cascade_median_window
        )
        self.median_window_var = tk.StringVar(value=str(initial_med))
        self.fir_cutoff_var = tk.StringVar(value=str(self.params.fir_cutoff_hz))
        self.fir_numtaps_var = tk.StringVar(value=str(self.params.fir_numtaps))
        self.fir_zero_phase_var = tk.BooleanVar(value=self.params.fir_zero_phase)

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

    def _build_display_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Visible Plots & Axes", padding=(8, 5))
        box.grid(row=row, column=0, sticky="ew")
        box.columnconfigure(1, weight=1)

        self.show_raw_var = tk.BooleanVar(value=True)
        self.show_stage1_var = tk.BooleanVar(value=True)
        self.show_stage2_var = tk.BooleanVar(value=True)
        self.show_ax_var = tk.BooleanVar(value=True)
        self.show_ay_var = tk.BooleanVar(value=True)
        self.show_az_var = tk.BooleanVar(value=True)
        self.show_amag_var = tk.BooleanVar(value=False)
        self.accel_unit_var = tk.StringVar(value=self.params.accel_unit)

        r_idx = 0
        for label, var in (
            ("Show Raw Plot", self.show_raw_var),
            ("Show Sensor Fusion Plot", self.show_stage1_var),
            ("Show 2nd-Stage Filter Plot", self.show_stage2_var),
        ):
            ttk.Checkbutton(
                box,
                text=label,
                variable=var,
                command=lambda: self._redraw(reset_toolbar=False),
            ).grid(row=r_idx, column=0, columnspan=2, sticky="w")
            r_idx += 1

        axes_row = ttk.Frame(box)
        axes_row.grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=(3, 3))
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
        r_idx += 1

        ttk.Label(box, text="Units:", font=("Segoe UI", 9)).grid(row=r_idx, column=0, sticky="w", pady=1)
        self.accel_unit_combo = ttk.Combobox(
            box,
            textvariable=self.accel_unit_var,
            values=ACCEL_UNIT_OPTIONS,
            state="readonly",
            width=12,
        )
        self.accel_unit_combo.grid(row=r_idx, column=1, sticky="ew", pady=1, padx=(6, 0))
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
            value=format_measurement_readout([], self.params.accel_unit, False)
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
        fusion_key = FUSION_LABEL_TO_KEY.get(self.fusion_method_var.get(), "complementary")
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
        # Preserve independent median windows for Normal Median (9) and Cascaded (3).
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

    def _parse_params_from_ui(self) -> FusionFilterParams | None:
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

        if fir_cutoff_raw <= 0.0:
            self.stats_var.set("FIR cutoff (Hz) must be > 0.")
            return None

        accel_unit = self.accel_unit_var.get()
        if accel_unit not in ACCEL_UNIT_OPTIONS:
            accel_unit = ACCEL_UNIT_MPS2

        fusion_method = FUSION_LABEL_TO_KEY.get(self.fusion_method_var.get(), "complementary")
        filter_method = FILTER_LABEL_TO_KEY.get(self.filter_method_var.get(), "cascaded")
        self._active_filter_method_key = filter_method

        if filter_method == "median":
            self._saved_normal_median_window = med_win
        else:
            self._saved_cascade_median_window = med_win

        return FusionFilterParams(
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

    def _apply_params(self) -> None:
        self._sync_param_widget_states()
        parsed = self._parse_params_from_ui()
        if parsed is None:
            return
        self.params = parsed
        self.comp_alpha_var.set(f"{parsed.comp_alpha:g}")
        self.kalman_q_var.set(f"{parsed.kalman_q_gyro:g}")
        self.kalman_ra_var.set(f"{parsed.kalman_r_accel:g}")
        self.kalman_rm_var.set(f"{parsed.kalman_r_mag:g}")
        self.gate_min_var.set(f"{parsed.gate_min_g:g}")
        self.gate_max_var.set(f"{parsed.gate_max_g:g}")
        active_med = (
            parsed.median_window
            if parsed.filter_method == "median"
            else parsed.cascade_median_window
        )
        self.median_window_var.set(str(active_med))
        self.fir_cutoff_var.set(f"{parsed.fir_cutoff_hz:g}")
        self.fir_numtaps_var.set(str(parsed.fir_numtaps))
        self._recompute_current_csv()

    def _reset_params(self) -> None:
        self.params = FusionFilterParams()
        self._saved_normal_median_window = self.params.median_window
        self._saved_cascade_median_window = self.params.cascade_median_window
        self._active_filter_method_key = self.params.filter_method

        self.accel_unit_var.set(self.params.accel_unit)
        self.stage1_enabled_var.set(self.params.stage1_enabled)
        self.fusion_method_var.set(
            FUSION_KEY_TO_LABEL.get(self.params.fusion_method, FUSION_COMPLEMENTARY)
        )
        self.comp_alpha_var.set(str(self.params.comp_alpha))
        self.kalman_q_var.set(str(self.params.kalman_q_gyro))
        self.kalman_ra_var.set(str(self.params.kalman_r_accel))
        self.kalman_rm_var.set(str(self.params.kalman_r_mag))
        self.gate_min_var.set(str(self.params.gate_min_g))
        self.gate_max_var.set(str(self.params.gate_max_g))

        self.stage2_enabled_var.set(self.params.stage2_enabled)
        self.filter_method_var.set(
            FILTER_KEY_TO_LABEL.get(self.params.filter_method, FILTER_CASCADED)
        )
        active_med = (
            self.params.median_window
            if self.params.filter_method == "median"
            else self.params.cascade_median_window
        )
        self.median_window_var.set(str(active_med))
        self.fir_cutoff_var.set(str(self.params.fir_cutoff_hz))
        self.fir_numtaps_var.set(str(self.params.fir_numtaps))
        self.fir_zero_phase_var.set(self.params.fir_zero_phase)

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

    def _get_pipeline_result(self, entry: CsvEntry, df: pd.DataFrame) -> FusionFilterResult:
        key = (entry.path, self.params)
        cached = self._result_cache.get(key)
        if cached is not None:
            return cached
        res = compute_fusion_filter_pipeline(df, self.params)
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
        self._measure_points = []
        self._view_xlim = None
        self._cursor_t = float(result.t_s[0]) if len(result.t_s) > 0 else 0.0
        self._redraw(reset_toolbar=True)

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
        self._redraw(reset_toolbar=False)

    # ------------------------------------------------------------------
    # Scrub & Zoom Synchronization Helpers
    # ------------------------------------------------------------------
    @staticmethod
    def _time_bounds(res: FusionFilterResult) -> tuple[float, float, float]:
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
                self.window_readout_var.set("t = [--, --] s")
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
            pad_top = 0.14 * (hi - lo) if hi > lo else 1.0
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
            stage_key = self._axis_stage_map.get(event.inaxes)
            if stage_key is not None:
                pt = pick_measure_point(
                    self._current_result,
                    stage_key,
                    float(event.xdata),
                    float(event.ydata),
                    unit=self.params.accel_unit,
                    snap=bool(self.snap_measure_var.get()),
                    show_ax=bool(self.show_ax_var.get()),
                    show_ay=bool(self.show_ay_var.get()),
                    show_az=bool(self.show_az_var.get()),
                    show_amag=bool(self.show_amag_var.get()),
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
                self.params.accel_unit,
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

        scale = (1.0 / G_MPS2) if self.params.accel_unit == ACCEL_UNIT_G else 1.0
        stage_to_ax: dict[str, Axes] = {stage: ax for ax, stage in self._axis_stage_map.items()}
        styles = [
            ("P1", "#9333ea", "o", (8, 8)),
            ("P2", "#0d9488", "D", (8, -14)),
        ]

        for idx, pt in enumerate(self._measure_points[:2]):
            tag, color, marker, text_offset = styles[idx]
            y_disp = pt.y_mps2 * scale
            for ax in self._axes:
                vline = ax.axvline(pt.t_s, color=color, lw=1.1, ls=":", alpha=0.85, zorder=7)
                self._measure_artists.append(vline)
                self._measure_lines.add(vline)

            target_ax = stage_to_ax.get(pt.stage_key)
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

            if p1.stage_key == p2.stage_key and p1.stage_key in stage_to_ax:
                target_ax = stage_to_ax[p1.stage_key]
                (conn,) = target_ax.plot(
                    [p1.t_s, p2.t_s],
                    [p1.y_mps2 * scale, p2.y_mps2 * scale],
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

        use_g = self.params.accel_unit == ACCEL_UNIT_G
        scale = (1.0 / G_MPS2) if use_g else 1.0
        unit_suffix = "g" if use_g else "m/s²"

        peak_raw = _safe_nanmax(res.raw_mag_mps2) * scale
        peak_s1 = _safe_nanmax(res.stage1_mag_mps2) * scale
        peak_s2 = _safe_nanmax(res.stage2_mag_mps2) * scale
        s1_tag = _stage1_short_tag(res, self.params)
        s2_tag = _stage2_short_tag(res, self.params)

        self.stats_var.set(
            f"{entry.rel_path}   |   Samples: {n_samples:,}   |   Duration: {dur:.2f} s   |   "
            f"fs: {res.fs_hz:.1f} Hz   |   Stage 1: {s1_tag}   |   Stage 2: {s2_tag}   |   "
            f"Peak |a| ({unit_suffix}): Raw {peak_raw:.2f} / S1 {peak_s1:.2f} / S2 {peak_s2:.2f}"
        )

        title = f"{entry.rel_path} — Accelerometer Sensor Fusion & Two-Stage Filtering"
        self._syncing_view = True
        try:
            axes = render_fusion_filter_figure(
                self.fig,
                res,
                self.params,
                title,
                show_raw_plot=self.show_raw_var.get(),
                show_stage1_plot=self.show_stage1_var.get(),
                show_stage2_plot=self.show_stage2_var.get(),
                show_ax=self.show_ax_var.get(),
                show_ay=self.show_ay_var.get(),
                show_az=self.show_az_var.get(),
                show_amag=self.show_amag_var.get(),
                xlim=self._view_xlim,
            )
            self._axes = axes
            visible_stage_keys: list[str] = []
            if self.show_raw_var.get():
                visible_stage_keys.append("raw")
            if self.show_stage1_var.get():
                visible_stage_keys.append("stage1")
            if self.show_stage2_var.get():
                visible_stage_keys.append("stage2")
            self._axis_stage_map = dict(zip(self._axes, visible_stage_keys))

            if self._measure_points:
                self._measure_points = [refresh_measure_point(pt, res) for pt in self._measure_points]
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
        self._axis_stage_map = {}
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
    """Launch the interactive Accelerometer Sensor Fusion & Two-Stage Filter Explorer."""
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
    AccelFusionFilterApp(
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
