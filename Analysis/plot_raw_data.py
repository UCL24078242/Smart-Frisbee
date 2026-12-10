"""Interactive Tkinter + Matplotlib viewer for raw Smart Frisbee CSV telemetry.

Recursively scans ``Data Collection`` (or a user-supplied path) for raw-sensor
CSVs containing magnetometer (``mx_ut``, ``my_ut``, ``mz_ut``) and accelerometer
(``ax_g``, ``ay_g``, ``az_g``) columns, skipping older processed-only CSVs.
"""

from __future__ import annotations

import csv
import sys
from dataclasses import dataclass
from pathlib import Path
import tkinter as tk
from tkinter import ttk

import matplotlib

matplotlib.use("TkAgg")
from matplotlib.axes import Axes
from matplotlib.backends.backend_tkagg import FigureCanvasTkAgg, NavigationToolbar2Tk
from matplotlib.figure import Figure
from matplotlib.lines import Line2D
import numpy as np
import pandas as pd

DEFAULT_DATA_DIR = Path(__file__).resolve().parent.parent / "Data Collection"

REQUIRED_COLUMNS = (
    "timestamp_ms",
    "mx_ut",
    "my_ut",
    "mz_ut",
    "ax_g",
    "ay_g",
    "az_g",
)

MAG_SERIES = (
    ("mx_ut", "X (mx_ut)", "#d62728"),
    ("my_ut", "Y (my_ut)", "#2ca02c"),
    ("mz_ut", "Z (mz_ut)", "#1f77b4"),
)

ACCEL_SERIES = (
    ("ax_g", "X (ax_g)", "#d62728"),
    ("ay_g", "Y (ay_g)", "#2ca02c"),
    ("az_g", "Z (az_g)", "#1f77b4"),
)

ALL_FOLDERS_LABEL = "All folders"


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered raw-sensor CSV file."""

    path: Path
    rel_path: str
    folder: str


def has_required_columns(csv_path: Path) -> bool:
    """Return True if the CSV header contains all required raw sensor columns."""
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
            reader = csv.reader(handle)
            header = next(reader, None)
    except (OSError, UnicodeDecodeError):
        return False

    if not header:
        return False

    columns = {col.strip() for col in header}
    return set(REQUIRED_COLUMNS).issubset(columns)


def discover_raw_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Find all raw-sensor CSVs under ``root_dir`` and count skipped non-raw CSVs."""
    entries: list[CsvEntry] = []
    skipped = 0

    for csv_path in sorted(root_dir.rglob("*.csv")):
        if not csv_path.is_file():
            continue
        if not has_required_columns(csv_path):
            skipped += 1
            continue

        rel_path = csv_path.relative_to(root_dir).as_posix()
        rel_parent = csv_path.parent.relative_to(root_dir).as_posix()
        folder = "(root)" if rel_parent == "." else rel_parent
        entries.append(CsvEntry(path=csv_path, rel_path=rel_path, folder=folder))

    entries.sort(key=lambda item: item.rel_path.lower())
    return entries, skipped


def resolve_target(arg: str | None) -> tuple[Path, Path | None]:
    """Resolve optional CLI path into ``(root_dir, preselected_csv)``."""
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


def compute_time_and_stats(df: pd.DataFrame) -> tuple[np.ndarray, str]:
    """Compute relative time in seconds and a formatted summary stats string."""
    n_samples = len(df)
    if n_samples == 0:
        return np.array([], dtype=float), "Empty CSV (0 samples)"

    ts = pd.to_numeric(df["timestamp_ms"], errors="coerce").to_numpy(dtype=float)
    valid_ts = ts[np.isfinite(ts)]

    if valid_ts.size == 0:
        time_s = np.arange(n_samples, dtype=float)
        duration_s = float(time_s[-1] - time_s[0]) if n_samples > 1 else 0.0
        rate_str = "N/A (invalid timestamps)"
    else:
        t0 = valid_ts[0]
        time_s = (ts - t0) / 1000.0
        valid_time = time_s[np.isfinite(time_s)]
        duration_s = float(valid_time[-1] - valid_time[0]) if valid_time.size > 1 else 0.0

        diffs = np.diff(ts)
        pos_diffs = diffs[np.isfinite(diffs) & (diffs > 0)]
        if pos_diffs.size > 0:
            hz = 1000.0 / float(np.median(pos_diffs))
            rate_str = f"{hz:.1f} Hz"
        else:
            rate_str = "N/A"

        if np.any(np.isfinite(diffs) & (diffs <= 0)):
            rate_str += " (non-monotonic ts)"

    mag_vals = pd.to_numeric(
        df[["mx_ut", "my_ut", "mz_ut"]].stack(), errors="coerce"
    ).to_numpy(dtype=float)
    mag_vals = mag_vals[np.isfinite(mag_vals)]
    mag_range = (
        f"[{mag_vals.min():.1f}, {mag_vals.max():.1f}] µT"
        if mag_vals.size > 0
        else "N/A"
    )

    acc_vals = pd.to_numeric(
        df[["ax_g", "ay_g", "az_g"]].stack(), errors="coerce"
    ).to_numpy(dtype=float)
    acc_vals = acc_vals[np.isfinite(acc_vals)]
    acc_range = (
        f"[{acc_vals.min():.2f}, {acc_vals.max():.2f}] g"
        if acc_vals.size > 0
        else "N/A"
    )

    stats_text = (
        f"Samples: {n_samples:,}   |   "
        f"Duration: {duration_s:.2f} s   |   "
        f"Sample rate: {rate_str}   |   "
        f"Mag range: {mag_range}   |   "
        f"Accel range: {acc_range}"
    )
    return time_s, stats_text


class RawDataViewerApp:
    """Tkinter GUI application for browsing and plotting raw telemetry CSVs."""

    def __init__(
        self,
        root: tk.Tk,
        entries: list[CsvEntry],
        skipped_count: int,
        preselect: Path | None = None,
    ) -> None:
        self.root = root
        self.all_entries = entries
        self.skipped_count = skipped_count
        self.filtered_entries: list[CsvEntry] = list(entries)
        self.current_index: int = -1
        self._df_cache: dict[Path, pd.DataFrame] = {}
        self._lines: dict[str, Line2D] = {}
        self._axis_vars: dict[str, tk.BooleanVar] = {}

        self.root.title("Smart Frisbee — Raw Magnetometer & Accelerometer Viewer")
        self.root.geometry("1320x820")
        self.root.minsize(980, 620)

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
        sidebar = ttk.Frame(self.root, padding=(10, 10, 6, 10))
        sidebar.grid(row=0, column=0, sticky="nsew")
        sidebar.columnconfigure(0, weight=1)
        sidebar.rowconfigure(3, weight=1)

        ttk.Label(sidebar, text="Folder filter:", font=("Segoe UI", 9, "bold")).grid(
            row=0, column=0, sticky="w", pady=(0, 3)
        )
        self.folder_var = tk.StringVar(value=ALL_FOLDERS_LABEL)
        self.folder_combo = ttk.Combobox(
            sidebar,
            textvariable=self.folder_var,
            state="readonly",
            width=34,
        )
        self.folder_combo.grid(row=1, column=0, sticky="ew", pady=(0, 8))
        self.folder_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_folder_filter())

        ttk.Label(sidebar, text="CSV files:", font=("Segoe UI", 9, "bold")).grid(
            row=2, column=0, sticky="w", pady=(0, 3)
        )

        list_frame = ttk.Frame(sidebar)
        list_frame.grid(row=3, column=0, sticky="nsew")
        list_frame.columnconfigure(0, weight=1)
        list_frame.rowconfigure(0, weight=1)

        self.csv_listbox = tk.Listbox(
            list_frame,
            width=40,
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

        # Prev / Next controls
        nav_frame = ttk.Frame(sidebar)
        nav_frame.grid(row=4, column=0, sticky="ew", pady=(8, 8))
        nav_frame.columnconfigure(1, weight=1)

        self.prev_btn = ttk.Button(nav_frame, text="◀ Prev", command=self.prev_csv, width=9)
        self.prev_btn.grid(row=0, column=0, sticky="w")

        self.index_var = tk.StringVar(value="0 / 0")
        ttk.Label(nav_frame, textvariable=self.index_var, anchor="center").grid(
            row=0, column=1, sticky="ew"
        )

        self.next_btn = ttk.Button(nav_frame, text="Next ▶", command=self.next_csv, width=9)
        self.next_btn.grid(row=0, column=2, sticky="e")

        # Axis visibility toggles
        self._build_axis_toggles(sidebar, row=5, title="Magnetometer (µT)", series=MAG_SERIES)
        self._build_axis_toggles(sidebar, row=6, title="Accelerometer (g)", series=ACCEL_SERIES)

        # Discovery summary footer
        summary_msg = f"{len(self.all_entries)} raw CSVs ({self.skipped_count} non-raw skipped)"
        ttk.Label(
            sidebar,
            text=summary_msg,
            foreground="#555555",
            font=("Segoe UI", 8),
        ).grid(row=7, column=0, sticky="w", pady=(6, 0))

        # Right plot area
        plot_frame = ttk.Frame(self.root, padding=(4, 10, 10, 6))
        plot_frame.grid(row=0, column=1, sticky="nsew")
        plot_frame.columnconfigure(0, weight=1)
        plot_frame.rowconfigure(1, weight=1)

        self.fig = Figure(figsize=(9.5, 6.4), dpi=100)
        self.ax_mag, self.ax_accel = self.fig.subplots(2, 1, sharex=True)

        self.canvas = FigureCanvasTkAgg(self.fig, master=plot_frame)
        self.toolbar = NavigationToolbar2Tk(self.canvas, plot_frame, pack_toolbar=False)
        self.toolbar.update()

        self.toolbar.grid(row=0, column=0, sticky="ew")
        self.canvas.get_tk_widget().grid(row=1, column=0, sticky="nsew")

        # Bottom stats bar
        self.stats_var = tk.StringVar(value="Select a CSV file to view telemetry.")
        stats_bar = ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        )
        stats_bar.grid(row=1, column=0, columnspan=2, sticky="ew")

    def _build_axis_toggles(
        self,
        parent: ttk.Frame,
        row: int,
        title: str,
        series: tuple[tuple[str, str, str], ...],
    ) -> None:
        group = ttk.LabelFrame(parent, text=title, padding=(8, 4))
        group.grid(row=row, column=0, sticky="ew", pady=(0, 6))

        for col_idx, (col_name, label, _color) in enumerate(series):
            var = tk.BooleanVar(value=True)
            self._axis_vars[col_name] = var
            chk = ttk.Checkbutton(
                group,
                text=label,
                variable=var,
                command=self._on_toggle_axis,
            )
            chk.grid(row=0, column=col_idx, sticky="w", padx=(0, 8))

    def _bind_shortcuts(self) -> None:
        self.root.bind("<Left>", self._handle_left_key)
        self.root.bind("<Right>", self._handle_right_key)

    def _handle_left_key(self, _event: tk.Event) -> str:
        self.prev_csv()
        return "break"

    def _handle_right_key(self, _event: tk.Event) -> str:
        self.next_csv()
        return "break"

    def _populate_folder_options(self) -> None:
        folders = sorted({entry.folder for entry in self.all_entries}, key=str.lower)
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
            display = (
                entry.rel_path
                if selected_folder == ALL_FOLDERS_LABEL
                else entry.path.name
            )
            self.csv_listbox.insert(tk.END, display)

        if not self.filtered_entries:
            self.current_index = -1
            self._update_nav_state()
            self._show_empty_plot("No raw CSV files found in the selected folder.")
            return

        target_idx = 0
        if preselect is not None:
            resolved_preselect = preselect.resolve()
            for idx, entry in enumerate(self.filtered_entries):
                if entry.path.resolve() == resolved_preselect:
                    target_idx = idx
                    break

        self._select_index(target_idx)

    def _select_index(self, index: int) -> None:
        if not (0 <= index < len(self.filtered_entries)):
            return

        self.current_index = index
        self.csv_listbox.selection_clear(0, tk.END)
        self.csv_listbox.selection_set(index)
        self.csv_listbox.activate(index)
        self.csv_listbox.see(index)
        self._update_nav_state()
        self._load_and_plot(self.filtered_entries[index])

    def _update_nav_state(self) -> None:
        total = len(self.filtered_entries)
        if total == 0 or self.current_index < 0:
            self.index_var.set("0 / 0")
            self.prev_btn.configure(state="disabled")
            self.next_btn.configure(state="disabled")
            return

        self.index_var.set(f"{self.current_index + 1} / {total}")
        self.prev_btn.configure(state="normal" if self.current_index > 0 else "disabled")
        self.next_btn.configure(
            state="normal" if self.current_index < total - 1 else "disabled"
        )

    def _on_listbox_select(self, _event: tk.Event) -> None:
        selection = self.csv_listbox.curselection()
        if not selection:
            return
        idx = int(selection[0])
        if idx != self.current_index:
            self.current_index = idx
            self._update_nav_state()
            self._load_and_plot(self.filtered_entries[idx])

    def prev_csv(self) -> None:
        if self.current_index > 0:
            self._select_index(self.current_index - 1)

    def next_csv(self) -> None:
        if 0 <= self.current_index < len(self.filtered_entries) - 1:
            self._select_index(self.current_index + 1)

    def _get_dataframe(self, csv_path: Path) -> pd.DataFrame:
        cached = self._df_cache.get(csv_path)
        if cached is not None:
            return cached
        df = pd.read_csv(csv_path)
        self._df_cache[csv_path] = df
        return df

    def _load_and_plot(self, entry: CsvEntry) -> None:
        try:
            df = self._get_dataframe(entry.path)
        except Exception as exc:
            self._show_empty_plot(f"Failed to read {entry.rel_path}:\n{exc}")
            self.stats_var.set(f"Error reading {entry.rel_path}: {exc}")
            return

        if df.empty:
            self._show_empty_plot(f"{entry.rel_path} is empty (0 rows).")
            self.stats_var.set(f"{entry.rel_path}: 0 samples")
            return

        missing = [col for col in REQUIRED_COLUMNS if col not in df.columns]
        if missing:
            self._show_empty_plot(
                f"{entry.rel_path} is missing columns: {', '.join(missing)}"
            )
            self.stats_var.set(f"Missing required columns in {entry.rel_path}")
            return

        time_s, stats_text = compute_time_and_stats(df)
        self._plot_dataframe(entry, df, time_s)
        self.stats_var.set(stats_text)

    def _plot_dataframe(self, entry: CsvEntry, df: pd.DataFrame, time_s: np.ndarray) -> None:
        self.ax_mag.clear()
        self.ax_accel.clear()
        self._lines.clear()

        self._plot_sensor_panel(
            ax=self.ax_mag,
            df=df,
            time_s=time_s,
            series=MAG_SERIES,
            ylabel="Magnetic Field (µT)",
            title="Magnetometer",
        )
        self._plot_sensor_panel(
            ax=self.ax_accel,
            df=df,
            time_s=time_s,
            series=ACCEL_SERIES,
            ylabel="Acceleration (g)",
            title="Accelerometer",
        )
        self.ax_accel.set_xlabel("Time (s)")
        self.ax_mag.tick_params(labelbottom=False)

        self.fig.suptitle(entry.rel_path, fontsize=11, fontweight="bold")
        self.fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.96))
        self.toolbar.update()
        self.canvas.draw_idle()

    def _plot_sensor_panel(
        self,
        ax: Axes,
        df: pd.DataFrame,
        time_s: np.ndarray,
        series: tuple[tuple[str, str, str], ...],
        ylabel: str,
        title: str,
    ) -> None:
        for col_name, label, color in series:
            values = pd.to_numeric(df[col_name], errors="coerce").to_numpy(dtype=float)
            visible = self._axis_vars[col_name].get()
            (line,) = ax.plot(
                time_s,
                values,
                color=color,
                linewidth=0.95,
                label=label,
                visible=visible,
            )
            self._lines[col_name] = line

        ax.set_title(title, loc="left", fontsize=10, fontweight="bold")
        ax.set_ylabel(ylabel)
        ax.grid(True, alpha=0.3)
        ax.relim(visible_only=True)
        ax.autoscale_view(scalex=True, scaley=True)
        self._refresh_legend(ax, series)

    def _refresh_legend(
        self,
        ax: Axes,
        series: tuple[tuple[str, str, str], ...],
    ) -> None:
        legend = ax.legend(loc="upper right", ncol=3, framealpha=0.85)
        for text, leg_line, (col_name, _label, _color) in zip(
            legend.get_texts(), legend.get_lines(), series
        ):
            alpha = 1.0 if self._axis_vars[col_name].get() else 0.35
            text.set_alpha(alpha)
            leg_line.set_alpha(alpha)

    def _on_toggle_axis(self) -> None:
        if not self._lines:
            return

        for col_name, line in self._lines.items():
            line.set_visible(self._axis_vars[col_name].get())

        for ax, series in ((self.ax_mag, MAG_SERIES), (self.ax_accel, ACCEL_SERIES)):
            ax.relim(visible_only=True)
            ax.autoscale_view(scalex=False, scaley=True)
            self._refresh_legend(ax, series)

        self.canvas.draw_idle()

    def _show_empty_plot(self, message: str) -> None:
        self.ax_mag.clear()
        self.ax_accel.clear()
        self._lines.clear()

        self.ax_mag.text(
            0.5,
            0.5,
            message,
            transform=self.ax_mag.transAxes,
            ha="center",
            va="center",
            fontsize=11,
            color="#444444",
        )
        self.ax_mag.set_xticks([])
        self.ax_mag.set_yticks([])
        self.ax_accel.set_xticks([])
        self.ax_accel.set_yticks([])
        self.fig.suptitle("")
        self.canvas.draw_idle()


def main(argv: list[str] | None = None) -> int:
    """Launch the Smart Frisbee raw telemetry viewer."""
    args = sys.argv[1:] if argv is None else argv
    target_arg = args[0] if args else None
    root_dir, preselect = resolve_target(target_arg)

    if not root_dir.exists():
        print(f"Error: Data directory not found: {root_dir}", file=sys.stderr)
        return 1

    entries, skipped_count = discover_raw_csvs(root_dir)
    if not entries:
        print(
            f"Error: No raw-sensor CSV files found in {root_dir} "
            f"({skipped_count} non-raw CSVs skipped).",
            file=sys.stderr,
        )
        return 1

    root = tk.Tk()
    RawDataViewerApp(root, entries=entries, skipped_count=skipped_count, preselect=preselect)
    root.mainloop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
