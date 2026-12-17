"""Interactive Tkinter + Matplotlib Magnetometer FFT Viewer.

Lets you browse folders and CSV files at runtime, toggle which magnetometer axes
(``mx_ut``, ``my_ut``, ``mz_ut``) are plotted, and inspect their FFT magnitude
spectra (with optional DC mean removal, Hann windowing, zero-padding, time
slicing, and overlay vs. separate-subplot layouts).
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

DEFAULT_DATA_DIR = Path(__file__).resolve().parent.parent / "Data Collection"
ALL_FOLDERS_LABEL = "All folders"
AXIS_ORDER: tuple[str, ...] = ("mx", "my", "mz")
AXIS_COLUMNS: dict[str, str] = {
    "mx": "mx_ut",
    "my": "my_ut",
    "mz": "mz_ut",
}
AXIS_COLORS: dict[str, str] = {
    "mx": "#dc2626",
    "my": "#16a34a",
    "mz": "#2563eb",
}
AXIS_LABELS: dict[str, str] = {
    "mx": "mx (mx_ut)",
    "my": "my (my_ut)",
    "mz": "mz (mz_ut)",
}

PAD_PRESETS: dict[str, str] = {
    "Next power of 2": "next_pow2",
    "None (exact N)": "none",
    "16384 (2^14)": "16384",
}
PAD_MODE_FROM_LABEL: dict[str, str] = dict(PAD_PRESETS)


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing magnetometer columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class MagFftParams:
    """Configuration for computing the magnetometer FFT."""

    remove_mean: bool = True
    use_hann: bool = True
    pad_mode: str = "next_pow2"
    sampling_hz: float | None = None
    t_start_s: float | None = None
    t_end_s: float | None = None


@dataclass
class AxisFftData:
    """FFT spectrum and peak metrics for one magnetometer axis."""

    axis_key: str
    col_name: str
    signal_raw: np.ndarray
    mags: np.ndarray
    peak_idx: int
    peak_freq_hz: float
    peak_mag: float
    peak_rpm: float


@dataclass
class MagFftResult:
    """Full time-series data and computed FFT spectra for a CSV file."""

    t_s: np.ndarray
    raw_axes: dict[str, np.ndarray | None]
    start_idx: int
    end_idx: int
    fs_hz: float
    n_samples: int
    fft_size: int
    df_hz: float
    freqs_hz: np.ndarray
    axes_fft: dict[str, AxisFftData]


def _natural_sort_key(text: str) -> list[int | str]:
    """Order embedded integers numerically so flight_2 precedes flight_10."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def has_mag_columns(csv_path: Path) -> bool:
    """Return True if the CSV header has timestamp_ms and at least one magnetometer axis."""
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
    return any(col in columns for col in AXIS_COLUMNS.values())


def discover_mag_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Recursively find CSVs with magnetometer columns under ``root_dir``."""
    entries: list[CsvEntry] = []
    skipped = 0

    for csv_path in sorted(root_dir.rglob("*.csv"), key=lambda p: _natural_sort_key(str(p))):
        if not csv_path.is_file():
            continue
        if not has_mag_columns(csv_path):
            skipped += 1
            continue
        rel = csv_path.relative_to(root_dir)
        folder = str(rel.parent).replace("\\", "/")
        if folder == ".":
            folder = "(root)"
        entries.append(
            CsvEntry(
                path=csv_path,
                rel_path=str(rel).replace("\\", "/"),
                folder=folder,
            )
        )

    return entries, skipped


def _resolve_fft_size(n_samples: int, pad_mode: str) -> int:
    """Compute the FFT length from sample count and padding mode."""
    if n_samples <= 0:
        return 16
    if pad_mode == "none":
        return n_samples
    if pad_mode == "16384":
        return max(16384, n_samples)
    # Default: next power of 2 >= n_samples
    return 1 << (n_samples - 1).bit_length()


def compute_mag_fft(df: pd.DataFrame, params: MagFftParams) -> MagFftResult:
    """Compute one-sided amplitude FFT spectra for mx_ut, my_ut, and mz_ut."""
    work = df.copy()
    work["timestamp_ms"] = pd.to_numeric(work["timestamp_ms"], errors="coerce")
    for col in AXIS_COLUMNS.values():
        if col in work.columns:
            work[col] = pd.to_numeric(work[col], errors="coerce")

    work = work.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = work["timestamp_ms"].to_numpy(dtype=float)
    n_total = len(millis)

    raw_axes: dict[str, np.ndarray | None] = {
        key: work[col].to_numpy(dtype=float) if col in work.columns else None
        for key, col in AXIS_COLUMNS.items()
    }

    if n_total < 2:
        empty = np.array([], dtype=float)
        return MagFftResult(
            t_s=empty,
            raw_axes=raw_axes,
            start_idx=0,
            end_idx=0,
            fs_hz=300.0,
            n_samples=0,
            fft_size=16,
            df_hz=0.0,
            freqs_hz=empty,
            axes_fft={},
        )

    t_s = (millis - millis[0]) / 1000.0
    dt_s = np.diff(t_s)
    if params.sampling_hz is not None and params.sampling_hz > 0.0:
        fs_hz = float(params.sampling_hz)
    else:
        pos_dt = dt_s[dt_s > 0]
        fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
        if not np.isfinite(fs_hz) or fs_hz <= 0.0:
            fs_hz = 300.0

    start_idx = 0
    end_idx = n_total
    if params.t_start_s is not None:
        start_idx = int(np.searchsorted(t_s, float(params.t_start_s), side="left"))
    if params.t_end_s is not None:
        end_idx = int(np.searchsorted(t_s, float(params.t_end_s), side="right"))

    start_idx = max(0, min(start_idx, n_total - 1))
    end_idx = max(start_idx + 1, min(end_idx, n_total))
    n_samples = end_idx - start_idx

    if n_samples < 2:
        empty = np.array([], dtype=float)
        return MagFftResult(
            t_s=t_s,
            raw_axes=raw_axes,
            start_idx=start_idx,
            end_idx=end_idx,
            fs_hz=fs_hz,
            n_samples=n_samples,
            fft_size=16,
            df_hz=0.0,
            freqs_hz=empty,
            axes_fft={},
        )

    fft_size = _resolve_fft_size(n_samples, params.pad_mode)
    freqs_hz = np.fft.rfftfreq(fft_size, d=1.0 / fs_hz)
    df_hz = fs_hz / float(fft_size)

    window = np.hanning(n_samples) if params.use_hann else np.ones(n_samples, dtype=float)
    win_sum = float(np.sum(window))
    if win_sum <= 0.0:
        win_sum = float(n_samples)

    axes_fft: dict[str, AxisFftData] = {}
    for key in AXIS_ORDER:
        arr = raw_axes[key]
        if arr is None:
            continue
        seg = arr[start_idx:end_idx].copy()
        if not np.all(np.isfinite(seg)):
            valid = np.isfinite(seg)
            if not np.any(valid):
                continue
            seg = np.interp(np.arange(n_samples), np.flatnonzero(valid), seg[valid])

        sig = seg - float(np.mean(seg)) if params.remove_mean else seg
        sig_win = sig * window
        spec = np.fft.rfft(sig_win, n=fft_size)
        mags = np.abs(spec) / win_sum
        if len(mags) > 2:
            if fft_size % 2 == 0:
                mags[1:-1] *= 2.0
            else:
                mags[1:] *= 2.0

        # Skip bin 0 when picking the dominant oscillation peak if there are higher bins
        search_start = 1 if (params.remove_mean and len(mags) > 1) else 0
        rel_peak = int(np.argmax(mags[search_start:]))
        peak_idx = search_start + rel_peak
        peak_freq = float(freqs_hz[peak_idx])
        peak_mag = float(mags[peak_idx])

        axes_fft[key] = AxisFftData(
            axis_key=key,
            col_name=AXIS_COLUMNS[key],
            signal_raw=seg,
            mags=mags,
            peak_idx=peak_idx,
            peak_freq_hz=peak_freq,
            peak_mag=peak_mag,
            peak_rpm=peak_freq * 60.0,
        )

    return MagFftResult(
        t_s=t_s,
        raw_axes=raw_axes,
        start_idx=start_idx,
        end_idx=end_idx,
        fs_hz=fs_hz,
        n_samples=n_samples,
        fft_size=fft_size,
        df_hz=df_hz,
        freqs_hz=freqs_hz,
        axes_fft=axes_fft,
    )


def _add_rpm_top_axis(ax: Axes) -> None:
    """Add a synced top x-axis showing RPM = Hz * 60."""
    sec = ax.secondary_xaxis("top", functions=(lambda f: f * 60.0, lambda rpm: rpm / 60.0))
    sec.set_xlabel("Equivalent Spin (RPM = Hz × 60)", fontsize=8, labelpad=4)
    sec.tick_params(labelsize=8)


def render_fft_figure(
    fig: Figure,
    result: MagFftResult,
    title: str,
    *,
    show_mx: bool = True,
    show_my: bool = True,
    show_mz: bool = True,
    show_time_series: bool = True,
    overlay_axes: bool = True,
    log_y: bool = False,
    max_freq_hz: float | None = None,
) -> None:
    """Render time-series and FFT magnitude plots for the toggled magnetometer axes."""
    fig.clear()

    visibility = {"mx": show_mx, "my": show_my, "mz": show_mz}
    active_keys = [k for k in AXIS_ORDER if visibility[k] and k in result.axes_fft]

    if result.n_samples < 2 or not result.axes_fft:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "Insufficient valid magnetometer samples to compute FFT.",
            transform=ax.transAxes,
            ha="center",
            va="center",
            fontsize=11,
            color="#444444",
        )
        ax.set_xticks([])
        ax.set_yticks([])
        fig.suptitle(title, fontsize=11, fontweight="bold")
        return

    if not active_keys:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "No magnetometer axis selected.\nToggle mx, my, or mz in the sidebar to view its FFT.",
            transform=ax.transAxes,
            ha="center",
            va="center",
            fontsize=11,
            color="#444444",
        )
        ax.set_xticks([])
        ax.set_yticks([])
        fig.suptitle(title, fontsize=11, fontweight="bold")
        return

    nyquist = float(result.freqs_hz[-1]) if len(result.freqs_hz) > 0 else result.fs_hz * 0.5
    f_limit = nyquist
    if max_freq_hz is not None and max_freq_hz > 0.0:
        f_limit = min(nyquist, float(max_freq_hz))

    freq_mask = result.freqs_hz <= f_limit + 1e-12
    freqs_plot = result.freqs_hz[freq_mask]

    n_fft_rows = 1 if overlay_axes else len(active_keys)
    total_rows = n_fft_rows + (1 if show_time_series else 0)
    height_ratios = ([1.0] if show_time_series else []) + [1.35 if overlay_axes else 1.0] * n_fft_rows
    axes = fig.subplots(total_rows, 1, gridspec_kw={"height_ratios": height_ratios})
    if total_rows == 1:
        axes_list: list[Axes] = [axes]
    else:
        axes_list = list(np.ravel(axes))

    row_cursor = 0
    if show_time_series:
        ax_ts = axes_list[row_cursor]
        row_cursor += 1
        for key in active_keys:
            arr = result.raw_axes[key]
            if arr is None:
                continue
            ax_ts.plot(
                result.t_s,
                arr,
                color=AXIS_COLORS[key],
                lw=1.0,
                alpha=0.88,
                label=AXIS_LABELS[key],
            )
        if result.start_idx > 0 or result.end_idx < len(result.t_s):
            ax_ts.axvspan(
                result.t_s[result.start_idx],
                result.t_s[result.end_idx - 1],
                color="#fef08a",
                alpha=0.35,
                label="FFT slice",
            )
        ax_ts.set_title("Magnetometer Time-Domain Signal", loc="left", fontsize=10, fontweight="bold")
        ax_ts.set_ylabel("Field (µT)", fontsize=9)
        ax_ts.set_xlabel("Time (s)", fontsize=9)
        ax_ts.grid(True, alpha=0.3)
        ax_ts.legend(loc="upper right", fontsize=8, framealpha=0.88, ncol=min(4, len(active_keys) + 1))

    if overlay_axes:
        ax_fft = axes_list[row_cursor]
        for key in active_keys:
            data = result.axes_fft[key]
            mags_plot = data.mags[freq_mask]
            ax_fft.plot(
                freqs_plot,
                mags_plot,
                color=AXIS_COLORS[key],
                lw=1.25,
                alpha=0.9,
                label=f"{key} (peak {data.peak_freq_hz:.2f} Hz / {data.peak_rpm:.1f} RPM)",
            )
            if data.peak_freq_hz <= f_limit:
                ax_fft.scatter(
                    [data.peak_freq_hz],
                    [data.peak_mag],
                    color=AXIS_COLORS[key],
                    s=38,
                    zorder=5,
                )

        ax_fft.set_title(
            f"Magnetometer FFT Magnitude Spectrum  (N={result.n_samples:,}, N_fft={result.fft_size:,}, Δf={result.df_hz:.4f} Hz)",
            loc="left",
            fontsize=10,
            fontweight="bold",
            pad=28,
        )
        ax_fft.set_ylabel("Amplitude (µT)", fontsize=9)
        ax_fft.set_xlabel("Frequency (Hz)", fontsize=9)
        ax_fft.set_xlim(0.0, max(f_limit, 1e-6))
        if log_y:
            ax_fft.set_yscale("log")
        else:
            ax_fft.set_ylim(bottom=0.0)
        ax_fft.grid(True, alpha=0.3)
        ax_fft.legend(loc="upper right", fontsize=8, framealpha=0.9)
        _add_rpm_top_axis(ax_fft)
    else:
        for i, key in enumerate(active_keys):
            ax_fft = axes_list[row_cursor + i]
            data = result.axes_fft[key]
            mags_plot = data.mags[freq_mask]
            ax_fft.plot(
                freqs_plot,
                mags_plot,
                color=AXIS_COLORS[key],
                lw=1.25,
                label=f"{AXIS_LABELS[key]} FFT",
            )
            if data.peak_freq_hz <= f_limit:
                ax_fft.axvline(data.peak_freq_hz, color="#111827", lw=1.0, ls="--", alpha=0.7)
                ax_fft.scatter(
                    [data.peak_freq_hz],
                    [data.peak_mag],
                    color=AXIS_COLORS[key],
                    edgecolors="#111827",
                    s=42,
                    zorder=5,
                )
            ax_fft.set_title(
                f"{AXIS_LABELS[key]} FFT — Peak: {data.peak_freq_hz:.3f} Hz ({data.peak_rpm:.1f} RPM), Amp: {data.peak_mag:.2f} µT",
                loc="left",
                fontsize=9,
                fontweight="bold",
                pad=28 if i == 0 else 6,
            )
            ax_fft.set_ylabel("Amplitude (µT)", fontsize=8)
            if i == len(active_keys) - 1:
                ax_fft.set_xlabel("Frequency (Hz)", fontsize=9)
            ax_fft.set_xlim(0.0, max(f_limit, 1e-6))
            if log_y:
                ax_fft.set_yscale("log")
            else:
                ax_fft.set_ylim(bottom=0.0)
            ax_fft.grid(True, alpha=0.3)
            if i == 0:
                _add_rpm_top_axis(ax_fft)

    fig.suptitle(title, fontsize=11, fontweight="bold", y=0.985)
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.96))


class MagFftViewerApp:
    """Tkinter desktop GUI for browsing magnetometer CSVs and inspecting FFTs."""

    def __init__(
        self,
        root: tk.Tk,
        root_dir: Path,
        canvas_cls: type,
        toolbar_cls: type,
        preselect: Path | None = None,
    ) -> None:
        self.root = root
        self.root_dir = root_dir
        self._canvas_cls = canvas_cls
        self._toolbar_cls = toolbar_cls

        self.all_entries: list[CsvEntry] = []
        self.filtered_entries: list[CsvEntry] = []
        self.current_entry: CsvEntry | None = None
        self.current_df: pd.DataFrame | None = None
        self.result: MagFftResult | None = None
        self.params = MagFftParams()

        self.root.title("Smart Frisbee — Magnetometer FFT Viewer")
        self.root.geometry("1400x880")
        self.root.minsize(1020, 680)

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
        ttk.Button(root_row, text="Browse Folder…", command=self._browse_root_folder).grid(
            row=0, column=1, sticky="e"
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

        self._build_axis_toggles_panel(sidebar, row=6)
        self._build_fft_options_panel(sidebar, row=7)

        self.discovery_var = tk.StringVar()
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

        self.fig = Figure(figsize=(11.0, 8.0), dpi=100)
        self.canvas = self._canvas_cls(self.fig, master=right)
        self.toolbar = self._toolbar_cls(self.canvas, right, pack_toolbar=False)
        self.toolbar.update()
        self.toolbar.grid(row=0, column=0, sticky="ew")
        self.canvas.get_tk_widget().grid(row=1, column=0, sticky="nsew")

        # Bottom status bar
        status_bar = ttk.Frame(self.root, padding=(10, 4, 10, 6))
        status_bar.grid(row=1, column=0, columnspan=2, sticky="ew")
        status_bar.columnconfigure(0, weight=1)
        self.status_var = tk.StringVar(value="Ready.")
        ttk.Label(status_bar, textvariable=self.status_var, font=("Segoe UI", 9)).grid(
            row=0, column=0, sticky="w"
        )

    def _build_axis_toggles_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Plot Toggles (Magnetometer Axes)", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 8))
        box.columnconfigure(0, weight=1)
        box.columnconfigure(1, weight=1)
        box.columnconfigure(2, weight=1)

        self.show_mx_var = tk.BooleanVar(value=True)
        self.show_my_var = tk.BooleanVar(value=True)
        self.show_mz_var = tk.BooleanVar(value=True)

        ttk.Checkbutton(box, text="mx", variable=self.show_mx_var, command=self._render_current).grid(
            row=0, column=0, sticky="w"
        )
        ttk.Checkbutton(box, text="my", variable=self.show_my_var, command=self._render_current).grid(
            row=0, column=1, sticky="w"
        )
        ttk.Checkbutton(box, text="mz", variable=self.show_mz_var, command=self._render_current).grid(
            row=0, column=2, sticky="w"
        )

        self.overlay_axes_var = tk.BooleanVar(value=True)
        self.show_time_series_var = tk.BooleanVar(value=True)
        self.log_y_var = tk.BooleanVar(value=False)

        ttk.Checkbutton(
            box,
            text="Overlay selected axes on 1 FFT plot",
            variable=self.overlay_axes_var,
            command=self._render_current,
        ).grid(row=1, column=0, columnspan=3, sticky="w", pady=(4, 0))
        ttk.Checkbutton(
            box,
            text="Show raw time-series plot",
            variable=self.show_time_series_var,
            command=self._render_current,
        ).grid(row=2, column=0, columnspan=3, sticky="w")
        ttk.Checkbutton(
            box,
            text="Log Y-axis (FFT magnitude)",
            variable=self.log_y_var,
            command=self._render_current,
        ).grid(row=3, column=0, columnspan=3, sticky="w")

    def _build_fft_options_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="FFT Parameters", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew")
        box.columnconfigure(1, weight=1)

        self.remove_mean_var = tk.BooleanVar(value=True)
        self.use_hann_var = tk.BooleanVar(value=True)
        ttk.Checkbutton(
            box,
            text="Subtract DC mean",
            variable=self.remove_mean_var,
            command=self._recompute_from_ui,
        ).grid(row=0, column=0, columnspan=2, sticky="w")
        ttk.Checkbutton(
            box,
            text="Apply Hann window",
            variable=self.use_hann_var,
            command=self._recompute_from_ui,
        ).grid(row=1, column=0, columnspan=2, sticky="w", pady=(0, 4))

        ttk.Label(box, text="Zero padding:").grid(row=2, column=0, sticky="w", pady=2)
        self.pad_preset_var = tk.StringVar(value="Next power of 2")
        pad_combo = ttk.Combobox(
            box,
            textvariable=self.pad_preset_var,
            values=list(PAD_PRESETS.keys()),
            state="readonly",
            width=18,
        )
        pad_combo.grid(row=2, column=1, sticky="ew", pady=2)
        pad_combo.bind("<<ComboboxSelected>>", lambda _e: self._recompute_from_ui())

        ttk.Label(box, text="Sampling Hz (blank=auto):").grid(row=3, column=0, sticky="w", pady=2)
        self.fs_var = tk.StringVar(value="")
        fs_entry = ttk.Entry(box, textvariable=self.fs_var, width=10)
        fs_entry.grid(row=3, column=1, sticky="ew", pady=2)
        fs_entry.bind("<Return>", lambda _e: self._recompute_from_ui())

        ttk.Label(box, text="Max Freq Hz (blank=Nyquist):").grid(row=4, column=0, sticky="w", pady=2)
        self.max_freq_var = tk.StringVar(value="")
        maxf_entry = ttk.Entry(box, textvariable=self.max_freq_var, width=10)
        maxf_entry.grid(row=4, column=1, sticky="ew", pady=2)
        maxf_entry.bind("<Return>", lambda _e: self._render_current())

        ttk.Label(box, text="Time slice (s) Start / End:").grid(row=5, column=0, sticky="w", pady=2)
        slice_row = ttk.Frame(box)
        slice_row.grid(row=5, column=1, sticky="ew", pady=2)
        slice_row.columnconfigure(0, weight=1)
        slice_row.columnconfigure(1, weight=1)
        self.t_start_var = tk.StringVar(value="")
        self.t_end_var = tk.StringVar(value="")
        t0_entry = ttk.Entry(slice_row, textvariable=self.t_start_var, width=6)
        t1_entry = ttk.Entry(slice_row, textvariable=self.t_end_var, width=6)
        t0_entry.grid(row=0, column=0, sticky="ew", padx=(0, 3))
        t1_entry.grid(row=0, column=1, sticky="ew")
        t0_entry.bind("<Return>", lambda _e: self._recompute_from_ui())
        t1_entry.bind("<Return>", lambda _e: self._recompute_from_ui())

        btn_row = ttk.Frame(box)
        btn_row.grid(row=6, column=0, columnspan=2, sticky="ew", pady=(6, 0))
        btn_row.columnconfigure(0, weight=1)
        btn_row.columnconfigure(1, weight=1)
        ttk.Button(btn_row, text="Apply / Recompute", command=self._recompute_from_ui).grid(
            row=0, column=0, sticky="ew", padx=(0, 4)
        )
        ttk.Button(btn_row, text="Reset Slice", command=self._reset_slice).grid(
            row=0, column=1, sticky="ew"
        )

    def _bind_shortcuts(self) -> None:
        self.root.bind("<Prior>", lambda _e: self.prev_csv())
        self.root.bind("<Next>", lambda _e: self.next_csv())

    def _populate_folder_options(self) -> None:
        if self.root_dir.exists():
            self.all_entries, skipped = discover_mag_csvs(self.root_dir)
        else:
            self.all_entries, skipped = [], 0

        folders = sorted({e.folder for e in self.all_entries}, key=_natural_sort_key)
        self.folder_combo["values"] = [ALL_FOLDERS_LABEL, *folders]
        if self.folder_var.get() not in self.folder_combo["values"]:
            self.folder_var.set(ALL_FOLDERS_LABEL)

        self.root_label_var.set(f"Root: {self.root_dir.name or str(self.root_dir)}")
        self.discovery_var.set(
            f"Found {len(self.all_entries)} magnetometer CSV(s) ({skipped} non-mag skipped)"
        )

    def _apply_folder_filter(self, preselect: Path | None = None) -> None:
        folder = self.folder_var.get()
        if folder == ALL_FOLDERS_LABEL or not folder:
            self.filtered_entries = list(self.all_entries)
        else:
            self.filtered_entries = [e for e in self.all_entries if e.folder == folder]

        self.csv_listbox.delete(0, tk.END)
        for entry in self.filtered_entries:
            label = entry.rel_path if folder == ALL_FOLDERS_LABEL else entry.path.name
            self.csv_listbox.insert(tk.END, label)

        if not self.filtered_entries:
            self.current_entry = None
            self.current_df = None
            self.result = None
            self.csv_index_var.set("0 / 0")
            self.fig.clear()
            ax = self.fig.add_subplot(1, 1, 1)
            ax.text(
                0.5,
                0.5,
                f"No magnetometer CSVs found in:\n{self.root_dir}",
                transform=ax.transAxes,
                ha="center",
                va="center",
                fontsize=11,
                color="#555555",
            )
            ax.set_xticks([])
            ax.set_yticks([])
            self.canvas.draw()
            self.status_var.set("No CSV loaded.")
            return

        target_idx = 0
        if preselect is not None:
            resolved = preselect.resolve()
            for i, entry in enumerate(self.filtered_entries):
                if entry.path.resolve() == resolved:
                    target_idx = i
                    break

        self.csv_listbox.selection_clear(0, tk.END)
        self.csv_listbox.selection_set(target_idx)
        self.csv_listbox.see(target_idx)
        self._load_entry(self.filtered_entries[target_idx], target_idx)

    def _browse_root_folder(self) -> None:
        chosen = filedialog.askdirectory(
            parent=self.root,
            initialdir=str(self.root_dir if self.root_dir.exists() else Path.cwd()),
            title="Select Folder Containing Magnetometer CSVs",
        )
        if not chosen:
            return
        self.root_dir = Path(chosen)
        self.folder_var.set(ALL_FOLDERS_LABEL)
        self._populate_folder_options()
        self._apply_folder_filter()

    def _on_listbox_select(self, _event: tk.Event) -> None:
        sel = self.csv_listbox.curselection()
        if not sel:
            return
        idx = int(sel[0])
        if 0 <= idx < len(self.filtered_entries):
            self._load_entry(self.filtered_entries[idx], idx)

    def prev_csv(self) -> None:
        if not self.filtered_entries:
            return
        sel = self.csv_listbox.curselection()
        idx = (int(sel[0]) - 1) if sel else 0
        if idx < 0:
            idx = len(self.filtered_entries) - 1
        self.csv_listbox.selection_clear(0, tk.END)
        self.csv_listbox.selection_set(idx)
        self.csv_listbox.see(idx)
        self._load_entry(self.filtered_entries[idx], idx)

    def next_csv(self) -> None:
        if not self.filtered_entries:
            return
        sel = self.csv_listbox.curselection()
        idx = (int(sel[0]) + 1) if sel else 0
        if idx >= len(self.filtered_entries):
            idx = 0
        self.csv_listbox.selection_clear(0, tk.END)
        self.csv_listbox.selection_set(idx)
        self.csv_listbox.see(idx)
        self._load_entry(self.filtered_entries[idx], idx)

    def _parse_optional_float(self, raw: str, *, positive_only: bool = False) -> float | None:
        text = raw.strip()
        if not text:
            return None
        try:
            val = float(text)
        except ValueError:
            return None
        if not np.isfinite(val):
            return None
        if positive_only and val <= 0.0:
            return None
        return val

    def _read_params_from_ui(self) -> MagFftParams:
        return MagFftParams(
            remove_mean=bool(self.remove_mean_var.get()),
            use_hann=bool(self.use_hann_var.get()),
            pad_mode=PAD_MODE_FROM_LABEL.get(self.pad_preset_var.get(), "next_pow2"),
            sampling_hz=self._parse_optional_float(self.fs_var.get(), positive_only=True),
            t_start_s=self._parse_optional_float(self.t_start_var.get()),
            t_end_s=self._parse_optional_float(self.t_end_var.get()),
        )

    def _reset_slice(self) -> None:
        self.t_start_var.set("")
        self.t_end_var.set("")
        self._recompute_from_ui()

    def _load_entry(self, entry: CsvEntry, idx: int) -> None:
        self.current_entry = entry
        self.csv_index_var.set(f"{idx + 1} / {len(self.filtered_entries)}")
        try:
            self.current_df = pd.read_csv(entry.path)
        except Exception as exc:
            self.current_df = None
            self.result = None
            self.status_var.set(f"Error reading {entry.rel_path}: {exc}")
            return
        self._recompute_from_ui()

    def _recompute_from_ui(self) -> None:
        if self.current_df is None or self.current_entry is None:
            return
        self.params = self._read_params_from_ui()
        self.result = compute_mag_fft(self.current_df, self.params)
        self._render_current()

    def _render_current(self) -> None:
        if self.result is None or self.current_entry is None:
            return

        max_freq_hz = self._parse_optional_float(self.max_freq_var.get(), positive_only=True)
        title = (
            f"{self.current_entry.rel_path}   "
            f"(fs={self.result.fs_hz:.1f} Hz, N={self.result.n_samples:,}, N_fft={self.result.fft_size:,})"
        )
        render_fft_figure(
            self.fig,
            self.result,
            title=title,
            show_mx=bool(self.show_mx_var.get()),
            show_my=bool(self.show_my_var.get()),
            show_mz=bool(self.show_mz_var.get()),
            show_time_series=bool(self.show_time_series_var.get()),
            overlay_axes=bool(self.overlay_axes_var.get()),
            log_y=bool(self.log_y_var.get()),
            max_freq_hz=max_freq_hz,
        )
        self.canvas.draw()

        peaks_summary = []
        vis = {"mx": self.show_mx_var.get(), "my": self.show_my_var.get(), "mz": self.show_mz_var.get()}
        for key in AXIS_ORDER:
            if vis[key] and key in self.result.axes_fft:
                d = self.result.axes_fft[key]
                peaks_summary.append(f"{key}: {d.peak_freq_hz:.2f} Hz ({d.peak_rpm:.1f} RPM)")
        peak_str = " | ".join(peaks_summary) if peaks_summary else "No axis selected"
        self.status_var.set(
            f"{self.current_entry.rel_path}  •  Δf = {self.result.df_hz:.4f} Hz  •  {peak_str}"
        )


def main() -> int:
    matplotlib.use("TkAgg")
    from matplotlib.backends.backend_tkagg import FigureCanvasTkAgg, NavigationToolbar2Tk

    root_dir = DEFAULT_DATA_DIR
    preselect: Path | None = None
    if len(sys.argv) > 1:
        arg_path = Path(sys.argv[1]).expanduser()
        if arg_path.is_file():
            preselect = arg_path
            root_dir = arg_path.parent
        elif arg_path.is_dir():
            root_dir = arg_path

    root = tk.Tk()
    MagFftViewerApp(
        root,
        root_dir=root_dir,
        canvas_cls=FigureCanvasTkAgg,
        toolbar_cls=NavigationToolbar2Tk,
        preselect=preselect,
    )
    root.mainloop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
