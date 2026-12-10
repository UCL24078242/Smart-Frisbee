"""Interactive Tkinter + Matplotlib step-by-step visualizer for Magnetometer RPM (FFT).

Supports both:
- **App (2-Axis CFFT + Gates)**: exact ``frisbee_analyzer/io.py`` moving-window Complex FFT
  pipeline (mean removal, 4.5 µT AC gate, Hann taper, valid-bin mask, 3x SNR gate,
  and parabolic sub-bin interpolation).
- **Paper (Lee et al. 2018)**: original (P-1)–(P-7) zero-padded moving-window FFT
  (rectangular window, recommended 2^14 = 16,384 FFT length, unconstrained argmax,
  and discrete (PE1)/(PE2) ``Freq(j) * 360`` calculation).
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
REQUIRED_COLUMNS: tuple[str, ...] = ("timestamp_ms", "mx_ut", "my_ut")
ALL_FOLDERS_LABEL = "All folders"

METHOD_APP = "App (2-Axis CFFT + Gates)"
METHOD_PAPER = "Paper (Lee et al. 2018)"
METHOD_OPTIONS: tuple[str, ...] = (METHOD_APP, METHOD_PAPER)

PAPER_AXIS_LABELS: dict[str, str] = {
    "mx_ut": "mx_ut",
    "my_ut": "my_ut",
    "complex": "Complex (mx+j·my)",
}
PAPER_AXIS_FROM_LABEL: dict[str, str] = {v: k for k, v in PAPER_AXIS_LABELS.items()}
PAPER_AXIS_OPTIONS: tuple[str, ...] = tuple(PAPER_AXIS_LABELS.values())

FFT_PRESETS: dict[str, int | None] = {
    "512 total (fast default)": 512,
    "2048 total": 2048,
    "16384 = 2^14 (paper rec.)": 16384,
    "Custom k": None,
}


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing raw magnetometer columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class MagRpmParams:
    """Parameters governing App CFFT and Paper (Lee et al. 2018) magnetometer RPM modes."""

    window_size: int = 128
    zero_pad_k: int = 384
    step_size: int = 16
    sampling_hz: float | None = None
    min_spin_hz: float = 0.5
    min_ac_field_ut: float = 4.5
    min_peak_snr: float = 3.0
    method: str = "app"
    paper_axis: str = "mx_ut"
    paper_remove_mean: bool = True
    lowpass_enabled: bool = False
    lowpass_cutoff_hz: float = 60.0
    deadband_enabled: bool = False
    deadband_ut: float = 1.0

    @property
    def fft_size(self) -> int:
        return max(16, int(self.window_size) + max(0, int(self.zero_pad_k)))


@dataclass
class WindowStepData:
    """Scalar intermediate diagnostics for one sliding window."""

    center_idx: int
    start: int
    end: int
    t_center: float
    t_start: float
    t_end: float
    max_ac_ut: float
    passed_ac_gate: bool
    k_peak: int
    peak_mag: float
    median_mag: float
    snr: float
    passed_snr_gate: bool
    alpha: float
    beta: float
    gamma: float
    delta: float
    k_interp: float
    signed_k_raw: float
    signed_k_interp: float
    freq_raw_hz: float
    freq_interp_hz: float
    raw_rpm_candidate: float
    final_dps: float
    final_rpm: float
    gate_status: str


@dataclass
class WindowVisualDetail:
    """On-demand arrays for visualizing one selected sliding window."""

    bx_ac: np.ndarray
    by_ac: np.ndarray
    bx_win: np.ndarray
    by_win: np.ndarray
    paper_sig: np.ndarray
    mags: np.ndarray


@dataclass
class MagRpmPipelineResult:
    """Complete output and per-window step trace of the magnetometer RPM pipeline."""

    t_s: np.ndarray
    mx: np.ndarray
    my: np.ndarray
    mz: np.ndarray | None
    mx_raw: np.ndarray
    my_raw: np.ndarray
    lpf_applied: bool
    gyro_rpm: np.ndarray | None
    fs_hz: float
    win_len: int
    fft_size: int
    method: str
    is_one_sided: bool
    freq_arr: np.ndarray
    valid_mask: np.ndarray
    centers: list[int]
    windows: list[WindowStepData]
    center_dps: np.ndarray
    center_rpm: np.ndarray
    interp_dps: np.ndarray
    interp_rpm: np.ndarray


def _natural_sort_key(text: str) -> list[int | str]:
    """Order embedded integers numerically so flight_2 precedes flight_10."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def has_required_columns(csv_path: Path) -> bool:
    """Return True if the CSV header contains timestamp_ms, mx_ut, and my_ut."""
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
            header = next(csv.reader(handle), None)
    except (OSError, UnicodeDecodeError):
        return False

    if not header:
        return False

    columns = {col.strip() for col in header}
    return set(REQUIRED_COLUMNS).issubset(columns)


def discover_mag_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Recursively find CSVs with magnetometer columns under ``root_dir``."""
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


def _compute_window_signals_and_fft(
    mx_seg: np.ndarray,
    my_seg: np.ndarray,
    hann: np.ndarray,
    fft_size: int,
    params: MagRpmParams,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """Compute window signals and FFT magnitudes for either App or Paper mode."""
    if params.method == "paper":
        bx_ac = mx_seg - np.mean(mx_seg) if params.paper_remove_mean else mx_seg.copy()
        by_ac = my_seg - np.mean(my_seg) if params.paper_remove_mean else my_seg.copy()
        bx_win = bx_ac
        by_win = by_ac
        if params.paper_axis == "mx_ut":
            paper_sig = bx_ac
            mags = np.abs(np.fft.rfft(paper_sig, n=fft_size))
        elif params.paper_axis == "my_ut":
            paper_sig = by_ac
            mags = np.abs(np.fft.rfft(paper_sig, n=fft_size))
        else:
            paper_sig = bx_ac + 1j * by_ac
            mags = np.abs(np.fft.fft(paper_sig, n=fft_size))
        return bx_ac, by_ac, bx_win, by_win, paper_sig, mags

    bx_ac = mx_seg - np.mean(mx_seg)
    by_ac = my_seg - np.mean(my_seg)
    bx_win = bx_ac * hann
    by_win = by_ac * hann
    z = bx_win + 1j * by_win
    mags = np.abs(np.fft.fft(z, n=fft_size))
    return bx_ac, by_ac, bx_win, by_win, z, mags


def compute_window_detail(
    result: MagRpmPipelineResult,
    win_idx: int,
    params: MagRpmParams,
) -> WindowVisualDetail:
    """Recompute the window waveform and FFT magnitude arrays on demand for plotting."""
    w = result.windows[win_idx]
    hann = np.hanning(result.win_len)
    bx_ac, by_ac, bx_win, by_win, paper_sig, mags = _compute_window_signals_and_fft(
        result.mx[w.start : w.end],
        result.my[w.start : w.end],
        hann,
        result.fft_size,
        params,
    )
    return WindowVisualDetail(
        bx_ac=bx_ac,
        by_ac=by_ac,
        bx_win=bx_win,
        by_win=by_win,
        paper_sig=paper_sig,
        mags=mags,
    )


def compute_mag_rpm_steps(df: pd.DataFrame, params: MagRpmParams) -> MagRpmPipelineResult:
    """Run the moving-window FFT RPM pipeline (App or Paper) and capture step diagnostics."""
    work = df.copy()
    for col in ("timestamp_ms", "mx_ut", "my_ut"):
        work[col] = pd.to_numeric(work[col], errors="coerce")
    if "mz_ut" in work.columns:
        work["mz_ut"] = pd.to_numeric(work["mz_ut"], errors="coerce")
    if "gz_dps" in work.columns:
        work["gz_dps"] = pd.to_numeric(work["gz_dps"], errors="coerce")

    work = work.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = work["timestamp_ms"].to_numpy(dtype=float)
    n = len(millis)
    is_paper = params.method == "paper"
    is_one_sided = is_paper and params.paper_axis in ("mx_ut", "my_ut")

    if n == 0:
        empty = np.array([], dtype=float)
        spec_len = (params.fft_size // 2 + 1) if is_one_sided else params.fft_size
        return MagRpmPipelineResult(
            t_s=empty,
            mx=empty,
            my=empty,
            mz=None,
            mx_raw=empty,
            my_raw=empty,
            lpf_applied=False,
            gyro_rpm=None,
            fs_hz=300.0,
            win_len=0,
            fft_size=params.fft_size,
            method=params.method,
            is_one_sided=is_one_sided,
            freq_arr=np.zeros(spec_len, dtype=float),
            valid_mask=np.zeros(spec_len, dtype=bool),
            centers=[],
            windows=[],
            center_dps=empty,
            center_rpm=empty,
            interp_dps=empty,
            interp_rpm=empty,
        )

    t_s, _dt_ms, dt_s = _compute_dt_columns(millis)
    mx = work["mx_ut"].to_numpy(dtype=float)
    my = work["my_ut"].to_numpy(dtype=float)
    mx_raw = mx.copy()
    my_raw = my.copy()
    mz = work["mz_ut"].to_numpy(dtype=float) if "mz_ut" in work.columns else None
    gyro_rpm = (
        np.abs(work["gz_dps"].to_numpy(dtype=float)) / 6.0
        if "gz_dps" in work.columns
        else None
    )

    if params.sampling_hz is not None and params.sampling_hz > 0.0:
        fs_hz = float(params.sampling_hz)
    else:
        pos_dt = dt_s[dt_s > 0]
        fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
        if not np.isfinite(fs_hz) or fs_hz <= 0.0:
            fs_hz = 300.0

    lpf_applied = False
    if params.lowpass_enabled and params.lowpass_cutoff_hz > 0.0:
        mx_filt, ok_x = apply_lowpass_equiripple(mx, fs_hz, float(params.lowpass_cutoff_hz))
        my_filt, ok_y = apply_lowpass_equiripple(my, fs_hz, float(params.lowpass_cutoff_hz))
        if ok_x and ok_y:
            mx = mx_filt
            my = my_filt
            lpf_applied = True

    fft_size = params.fft_size
    if is_one_sided:
        rfft_len = fft_size // 2 + 1
        freq_arr = np.arange(rfft_len, dtype=float) * (fs_hz / fft_size)
        valid_mask = np.ones(rfft_len, dtype=bool)
    else:
        k_idx = np.arange(fft_size)
        signed_k_arr = np.where(k_idx > fft_size // 2, k_idx - fft_size, k_idx)
        freq_arr = signed_k_arr * (fs_hz / fft_size)
        if is_paper:
            valid_mask = np.ones(fft_size, dtype=bool)
        else:
            valid_mask = (k_idx != 0) & (np.abs(freq_arr) >= float(params.min_spin_hz))

    if n < 4 or not np.any(valid_mask):
        zeros = np.zeros(n, dtype=float)
        return MagRpmPipelineResult(
            t_s=t_s,
            mx=mx,
            my=my,
            mz=mz,
            mx_raw=mx_raw,
            my_raw=my_raw,
            lpf_applied=lpf_applied,
            gyro_rpm=gyro_rpm,
            fs_hz=fs_hz,
            win_len=min(max(4, int(params.window_size)), n),
            fft_size=fft_size,
            method=params.method,
            is_one_sided=is_one_sided,
            freq_arr=freq_arr,
            valid_mask=valid_mask,
            centers=[],
            windows=[],
            center_dps=np.array([], dtype=float),
            center_rpm=np.array([], dtype=float),
            interp_dps=zeros,
            interp_rpm=zeros,
        )

    win_len = min(max(4, int(params.window_size)), n)
    step_size = max(1, int(params.step_size))
    hann = np.hanning(win_len)
    half = win_len // 2

    centers = list(range(0, n, step_size))
    if centers[-1] != n - 1:
        centers.append(n - 1)

    windows: list[WindowStepData] = []
    center_dps = np.zeros(len(centers), dtype=float)

    for idx, c in enumerate(centers):
        start = max(0, c - half)
        end = start + win_len
        if end > n:
            end = n
            start = max(0, end - win_len)

        mx_seg = mx[start:end]
        my_seg = my[start:end]
        if is_paper and params.paper_axis == "mx_ut":
            max_ac_ut = float(np.max(np.abs(mx_seg - np.mean(mx_seg))))
        elif is_paper and params.paper_axis == "my_ut":
            max_ac_ut = float(np.max(np.abs(my_seg - np.mean(my_seg))))
        else:
            max_ac_ut = max(
                float(np.max(np.abs(mx_seg - np.mean(mx_seg)))),
                float(np.max(np.abs(my_seg - np.mean(my_seg)))),
            )
        passed_deadband = (not params.deadband_enabled) or (max_ac_ut >= float(params.deadband_ut))
        _bx_ac, _by_ac, _bx_win, _by_win, _sig, mags = _compute_window_signals_and_fft(
            mx_seg, my_seg, hann, fft_size, params
        )

        if is_paper:
            passed_ac_gate = passed_deadband
            passed_snr_gate = True
            k_peak = int(np.argmax(mags))
            peak_mag = float(mags[k_peak])
            median_mag = float(np.median(mags))
            if median_mag > 0.0:
                snr = peak_mag / median_mag
            elif peak_mag > 0.0:
                snr = float("inf")
            else:
                snr = 0.0

            n_bins = len(mags)
            k_prev = max(0, k_peak - 1) if is_one_sided else (k_peak - 1) % fft_size
            k_next = min(n_bins - 1, k_peak + 1) if is_one_sided else (k_peak + 1) % fft_size
            alpha = float(mags[k_prev])
            beta = float(mags[k_peak])
            gamma = float(mags[k_next])
            delta = 0.0
            k_interp = float(k_peak)
            signed_k_raw = (
                float(k_peak)
                if is_one_sided
                else float(k_peak - fft_size if k_peak > fft_size / 2.0 else k_peak)
            )
            signed_k_interp = signed_k_raw
            freq_raw_hz = float(freq_arr[k_peak])
            freq_interp_hz = freq_raw_hz
            raw_rpm_candidate = abs(freq_raw_hz) * 60.0
            if not passed_deadband:
                gate_status = "FAIL_DEADBAND"
                final_dps = 0.0
            else:
                gate_status = "PASS"
                final_dps = freq_raw_hz * 360.0
        else:
            passed_ac_gate = max_ac_ut >= float(params.min_ac_field_ut)
            mags_valid = np.where(valid_mask, mags, -1.0)
            k_peak = int(np.argmax(mags_valid))
            peak_mag = float(mags_valid[k_peak])
            median_mag = float(np.median(mags[valid_mask]))
            if median_mag > 0.0:
                snr = peak_mag / median_mag
            elif peak_mag > 0.0:
                snr = float("inf")
            else:
                snr = 0.0

            passed_snr_gate = not (
                peak_mag <= 0.0
                or (median_mag > 0.0 and peak_mag < float(params.min_peak_snr) * median_mag)
            )

            k_prev = (k_peak - 1) % fft_size
            k_next = (k_peak + 1) % fft_size
            alpha = float(mags[k_prev])
            beta = float(mags[k_peak])
            gamma = float(mags[k_next])
            denom = alpha - 2.0 * beta + gamma
            delta = 0.5 * (alpha - gamma) / denom if abs(denom) > 1e-12 else 0.0
            delta = max(-0.5, min(0.5, delta))

            k_interp = k_peak + delta
            signed_k_raw = float(k_peak - fft_size if k_peak > fft_size / 2.0 else k_peak)
            signed_k_interp = k_interp - fft_size if k_interp > fft_size / 2.0 else k_interp
            freq_raw_hz = signed_k_raw * fs_hz / fft_size
            freq_interp_hz = signed_k_interp * fs_hz / fft_size
            raw_rpm_candidate = abs(freq_interp_hz) * 60.0

            if not passed_deadband:
                gate_status = "FAIL_DEADBAND"
                final_dps = 0.0
            elif not passed_ac_gate:
                gate_status = "FAIL_AC"
                final_dps = 0.0
            elif not passed_snr_gate:
                gate_status = "FAIL_SNR"
                final_dps = 0.0
            else:
                gate_status = "PASS"
                final_dps = freq_interp_hz * 360.0

        center_dps[idx] = final_dps
        windows.append(
            WindowStepData(
                center_idx=c,
                start=start,
                end=end,
                t_center=float(t_s[c]),
                t_start=float(t_s[start]),
                t_end=float(t_s[end - 1]),
                max_ac_ut=max_ac_ut,
                passed_ac_gate=passed_ac_gate,
                k_peak=k_peak,
                peak_mag=peak_mag,
                median_mag=median_mag,
                snr=snr,
                passed_snr_gate=passed_snr_gate,
                alpha=alpha,
                beta=beta,
                gamma=gamma,
                delta=delta,
                k_interp=k_interp,
                signed_k_raw=signed_k_raw,
                signed_k_interp=signed_k_interp,
                freq_raw_hz=freq_raw_hz,
                freq_interp_hz=freq_interp_hz,
                raw_rpm_candidate=raw_rpm_candidate,
                final_dps=final_dps,
                final_rpm=abs(final_dps) / 6.0,
                gate_status=gate_status,
            )
        )

    interp_dps = np.interp(np.arange(n, dtype=float), np.asarray(centers, dtype=float), center_dps)
    interp_rpm = np.abs(interp_dps) / 6.0

    return MagRpmPipelineResult(
        t_s=t_s,
        mx=mx,
        my=my,
        mz=mz,
        mx_raw=mx_raw,
        my_raw=my_raw,
        lpf_applied=lpf_applied,
        gyro_rpm=gyro_rpm,
        fs_hz=fs_hz,
        win_len=win_len,
        fft_size=fft_size,
        method=params.method,
        is_one_sided=is_one_sided,
        freq_arr=freq_arr,
        valid_mask=valid_mask,
        centers=centers,
        windows=windows,
        center_dps=center_dps,
        center_rpm=np.abs(center_dps) / 6.0,
        interp_dps=interp_dps,
        interp_rpm=interp_rpm,
    )


def _status_badge_style(gate_status: str) -> tuple[str, str]:
    """Return (edge_color, face_color) for status callout boxes."""
    if gate_status == "PASS":
        return "#15803d", "#dcfce7"
    if gate_status in ("FAIL_AC", "FAIL_DEADBAND"):
        return "#b91c1c", "#fee2e2"
    return "#b45309", "#fef3c7"


def _add_rpm_top_axis(ax: Axes, is_one_sided: bool = False) -> None:
    """Add a synced top x-axis showing RPM = f * 60 alongside frequency in Hz."""
    sec = ax.secondary_xaxis("top", functions=(lambda f: f * 60.0, lambda rpm: rpm / 60.0))
    label = "Equivalent Spin (RPM = Hz × 60)" if is_one_sided else "Equivalent Spin (signed RPM = Hz × 60)"
    sec.set_xlabel(label, fontsize=8, labelpad=4)
    sec.tick_params(labelsize=7.5)


def render_pipeline_figure(
    fig: Figure,
    result: MagRpmPipelineResult,
    win_idx: int,
    params: MagRpmParams,
    title: str,
    *,
    full_nyquist: bool = False,
    show_gyro: bool = True,
    show_mz: bool = True,
) -> tuple[Axes, Axes] | None:
    """Render all 6 step-by-step plots into ``fig`` and return ``(ax_raw, ax_timeline)``."""
    fig.clear()

    if not result.windows:
        ax = fig.add_subplot(1, 1, 1)
        ax.text(
            0.5,
            0.5,
            "Insufficient samples or no valid FFT bins for the current parameters.",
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

    win_idx = max(0, min(win_idx, len(result.windows) - 1))
    w = result.windows[win_idx]
    detail = compute_window_detail(result, win_idx, params)
    is_paper = result.method == "paper"

    axes = fig.subplots(3, 2)
    ax_raw: Axes = axes[0, 0]
    ax_win: Axes = axes[0, 1]
    ax_fft: Axes = axes[1, 0]
    ax_snr: Axes = axes[1, 1]
    ax_para: Axes = axes[2, 0]
    ax_out: Axes = axes[2, 1]

    # ------------------------------------------------------------------
    # Panel 1 (0, 0): Step 1 — Raw Magnetometer & Sliding Window
    # ------------------------------------------------------------------
    if is_paper and params.paper_axis == "mx_ut":
        if result.lpf_applied:
            ax_raw.plot(result.t_s, result.mx_raw, color="#fca5a5", lw=0.7, alpha=0.45, label="mx_ut (raw)")
            ax_raw.plot(result.t_s, result.mx, color="#d62728", lw=1.1, label="mx_ut (LPF selected)")
        else:
            ax_raw.plot(result.t_s, result.mx, color="#d62728", lw=1.1, label="mx_ut (selected)")
        ax_raw.plot(result.t_s, result.my, color="#2ca02c", lw=0.75, ls=":", alpha=0.45, label="my_ut (unused)")
    elif is_paper and params.paper_axis == "my_ut":
        ax_raw.plot(result.t_s, result.mx, color="#d62728", lw=0.75, ls=":", alpha=0.45, label="mx_ut (unused)")
        if result.lpf_applied:
            ax_raw.plot(result.t_s, result.my_raw, color="#86efac", lw=0.7, alpha=0.55, label="my_ut (raw)")
            ax_raw.plot(result.t_s, result.my, color="#2ca02c", lw=1.1, label="my_ut (LPF selected)")
        else:
            ax_raw.plot(result.t_s, result.my, color="#2ca02c", lw=1.1, label="my_ut (selected)")
    else:
        if result.lpf_applied:
            ax_raw.plot(result.t_s, result.mx_raw, color="#fca5a5", lw=0.7, alpha=0.45, label="mx_ut (raw)")
            ax_raw.plot(result.t_s, result.my_raw, color="#86efac", lw=0.7, alpha=0.45, label="my_ut (raw)")
            ax_raw.plot(result.t_s, result.mx, color="#d62728", lw=0.95, label="mx_ut (LPF Re(z))")
            ax_raw.plot(result.t_s, result.my, color="#2ca02c", lw=0.95, label="my_ut (LPF Im(z))")
        else:
            ax_raw.plot(result.t_s, result.mx, color="#d62728", lw=0.9, label="mx_ut (Re(z))")
            ax_raw.plot(result.t_s, result.my, color="#2ca02c", lw=0.9, label="my_ut (Im(z))")

    if show_mz and result.mz is not None:
        ax_raw.plot(
            result.t_s,
            result.mz,
            color="#1f77b4",
            lw=0.8,
            ls=":",
            alpha=0.35 if is_paper else 0.45,
            label="mz_ut (unused)",
        )
    ax_raw.axvspan(w.t_start, w.t_end, color="#f59e0b", alpha=0.20, label="Active window")
    ax_raw.axvline(w.t_center, color="#111827", lw=1.2, ls="--")
    win_dur_s = w.t_end - w.t_start
    p1_prefix = "(P-1/P-3)" if is_paper else "1."
    if result.lpf_applied:
        lpf_tag = f" [LPF {params.lowpass_cutoff_hz:.1f} Hz]"
    elif params.lowpass_enabled:
        lpf_tag = f" [LPF {params.lowpass_cutoff_hz:.1f} Hz skipped]"
    else:
        lpf_tag = ""
    ax_raw.set_title(
        f"{p1_prefix} Raw Magnetometer{lpf_tag} & Win [{w.start}:{w.end}] ({win_dur_s:.2f}s)",
        loc="left",
        fontsize=9,
        fontweight="bold",
    )
    ax_raw.set_ylabel("Field (µT)", fontsize=8.5)
    ax_raw.set_xlabel("Time (s)", fontsize=8.5)
    ax_raw.grid(True, alpha=0.28)
    ax_raw.legend(loc="upper right", fontsize=7.5, ncol=2, framealpha=0.85)

    # ------------------------------------------------------------------
    # Panel 2 (0, 1): Window Preprocessing (App Gates+Hann vs Paper Rect+Pad)
    # ------------------------------------------------------------------
    if is_paper:
        dt_ms = 1000.0 / result.fs_hz
        t_win_ms = np.arange(result.win_len, dtype=float) * dt_ms
        pad_preview = min(64, max(0, result.fft_size - result.win_len))
        t_pad_ms = (result.win_len + np.arange(pad_preview, dtype=float)) * dt_ms

        if params.paper_axis == "complex":
            ax_win.plot(t_win_ms, detail.bx_ac, color="#dc2626", lw=1.2, label="Re = mx (rect)")
            ax_win.plot(t_win_ms, detail.by_ac, color="#16a34a", lw=1.2, label="Im = my (rect)")
        else:
            axis_color = "#dc2626" if params.paper_axis == "mx_ut" else "#16a34a"
            ax_win.plot(
                t_win_ms,
                detail.paper_sig,
                color=axis_color,
                lw=1.3,
                label=f"{params.paper_axis} (rectangular)",
            )

        if pad_preview > 0:
            ax_win.plot(
                t_pad_ms,
                np.zeros(pad_preview, dtype=float),
                color="#2563eb",
                lw=1.3,
                ls="--",
                label=f"Zero pad (+{result.fft_size - result.win_len:,} → N={result.fft_size:,})",
            )
            ax_win.axvspan(
                t_win_ms[-1],
                t_pad_ms[-1],
                color="#dbeafe",
                alpha=0.45,
            )
        ax_win.axhline(0.0, color="#9ca3af", lw=0.6)
        if params.deadband_enabled:
            db_center = 0.0 if params.paper_remove_mean else float(np.mean(np.real(detail.paper_sig)))
            ax_win.axhspan(
                db_center - params.deadband_ut,
                db_center + params.deadband_ut,
                color="#ef4444",
                alpha=0.10,
            )
            ax_win.axhline(
                db_center + params.deadband_ut,
                color="#dc2626",
                lw=0.9,
                ls=":",
                label=f"±{params.deadband_ut:.1f} µT deadband",
            )
            ax_win.axhline(db_center - params.deadband_ut, color="#dc2626", lw=0.9, ls=":")

        mean_tag = "ON" if params.paper_remove_mean else "OFF"
        lpf_badge = f" | LPF {params.lowpass_cutoff_hz:.0f}Hz" if result.lpf_applied else ""
        if params.deadband_enabled:
            if w.gate_status == "FAIL_DEADBAND":
                badge_edge, badge_face = _status_badge_style("FAIL_DEADBAND")
                badge_text = (
                    f"Deadband (±{params.deadband_ut:.1f} µT): max|AC|={w.max_ac_ut:.2f} µT → IGNORED (0 RPM)"
                )
            else:
                badge_edge, badge_face = "#1d4ed8", "#eff6ff"
                badge_text = (
                    f"Paper (P-3): Rect | Mean-sub: {mean_tag}{lpf_badge} | "
                    f"Deadband ±{params.deadband_ut:.1f} µT: PASS ({w.max_ac_ut:.2f} µT)"
                )
        else:
            badge_edge, badge_face = "#1d4ed8", "#eff6ff"
            lpf_full = f" | Equiripple LPF: {params.lowpass_cutoff_hz:.1f} Hz" if result.lpf_applied else ""
            badge_text = f"Paper (P-3): Rectangular (no Hann, no AC gate) | Mean-sub: {mean_tag}{lpf_full}"

        ax_win.text(
            0.02,
            0.95,
            badge_text,
            transform=ax_win.transAxes,
            va="top",
            ha="left",
            fontsize=7.8,
            fontweight="bold",
            color=badge_edge,
            bbox=dict(boxstyle="round,pad=0.25", facecolor=badge_face, edgecolor=badge_edge, alpha=0.92),
        )
        ax_win.set_title(
            "(P-2/P-3) Rectangular Window & Zero-Padding Preview",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_win.set_ylabel("Field (µT)", fontsize=8.5)
        ax_win.set_xlabel("Sample Time in Padded Window (ms)", fontsize=8.5)
        ax_win.grid(True, alpha=0.28)
        ax_win.legend(loc="lower right", fontsize=7.3, framealpha=0.88)
    else:
        t_win_ms = (result.t_s[w.start : w.end] - w.t_center) * 1000.0
        ax_win.plot(t_win_ms, detail.bx_ac, color="#fca5a5", lw=1.0, ls="--", label="bx_ac (mean-sub)")
        ax_win.plot(t_win_ms, detail.by_ac, color="#86efac", lw=1.0, ls="--", label="by_ac (mean-sub)")
        ax_win.plot(t_win_ms, detail.bx_win, color="#dc2626", lw=1.25, label="Re(z) = bx_ac·Hann")
        ax_win.plot(t_win_ms, detail.by_win, color="#16a34a", lw=1.25, label="Im(z) = by_ac·Hann")
        ax_win.axhline(params.min_ac_field_ut, color="#ea580c", lw=1.0, ls=":", label=f"±{params.min_ac_field_ut:.1f} µT gate")
        ax_win.axhline(-params.min_ac_field_ut, color="#ea580c", lw=1.0, ls=":")
        if params.deadband_enabled:
            ax_win.axhspan(-params.deadband_ut, params.deadband_ut, color="#ef4444", alpha=0.09)
            ax_win.axhline(
                params.deadband_ut,
                color="#dc2626",
                lw=0.9,
                ls=":",
                label=f"±{params.deadband_ut:.1f} µT deadband",
            )
            ax_win.axhline(-params.deadband_ut, color="#dc2626", lw=0.9, ls=":")
        ax_win.axhline(0.0, color="#9ca3af", lw=0.6)

        if w.gate_status == "FAIL_DEADBAND":
            ac_edge, ac_face = _status_badge_style("FAIL_DEADBAND")
            badge_msg = f"Deadband (±{params.deadband_ut:.1f} µT): max|AC| = {w.max_ac_ut:.2f} µT → IGNORED (0 RPM)"
        else:
            ac_edge, ac_face = _status_badge_style("PASS" if w.passed_ac_gate else "FAIL_AC")
            ac_label = "PASS" if w.passed_ac_gate else "FAIL → 0 RPM"
            badge_msg = f"Gate 1 (AC): max|AC| = {w.max_ac_ut:.2f} µT  (min {params.min_ac_field_ut:.1f} µT) → {ac_label}"
        ax_win.text(
            0.02,
            0.95,
            badge_msg,
            transform=ax_win.transAxes,
            va="top",
            ha="left",
            fontsize=8,
            fontweight="bold",
            color=ac_edge,
            bbox=dict(boxstyle="round,pad=0.25", facecolor=ac_face, edgecolor=ac_edge, alpha=0.9),
        )
        ax_win.set_title(
            "2–3. Window Mean Removal, AC Threshold & Hann Taper",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_win.set_ylabel("AC Field (µT)", fontsize=8.5)
        ax_win.set_xlabel("Time Relative to Window Center (ms)", fontsize=8.5)
        ax_win.grid(True, alpha=0.28)
        ax_win.legend(loc="lower right", fontsize=7.2, ncol=2, framealpha=0.85)

    # ------------------------------------------------------------------
    # Panel 3 (1, 0): Zero-Padded FFT Magnitude Spectrum
    # ------------------------------------------------------------------
    sort_order = np.argsort(result.freq_arr)
    freq_sorted = result.freq_arr[sort_order]
    mag_sorted = detail.mags[sort_order]
    valid_sorted = result.valid_mask[sort_order]

    nyquist = 0.5 * result.fs_hz
    if full_nyquist:
        xlim_hz = nyquist
    else:
        xlim_hz = max(15.0, min(nyquist, abs(w.freq_interp_hz) * 1.8 + 5.0))

    fft_label = "|FFT(sig)|" if is_paper else "|FFT(z)|"
    ax_fft.plot(freq_sorted, mag_sorted, color="#374151", lw=1.0, label=fft_label)
    ax_fft.fill_between(freq_sorted, 0.0, mag_sorted, where=valid_sorted, color="#6366f1", alpha=0.14)
    if not is_paper:
        ax_fft.axvspan(
            -params.min_spin_hz,
            params.min_spin_hz,
            color="#9ca3af",
            alpha=0.28,
            label=f"Masked |f| < {params.min_spin_hz:.2f} Hz",
        )
    ax_fft.axvline(0.0, color="#6b7280", lw=0.8, ls=":")
    if result.lpf_applied and params.lowpass_cutoff_hz <= xlim_hz:
        ax_fft.axvline(
            params.lowpass_cutoff_hz,
            color="#0d9488",
            lw=1.1,
            ls="-.",
            label=f"LPF fc={params.lowpass_cutoff_hz:.1f} Hz",
        )
        if not result.is_one_sided:
            ax_fft.axvline(-params.lowpass_cutoff_hz, color="#0d9488", lw=1.1, ls="-.")
    peak_leg = (
        f"argmax j={w.k_peak} ({w.freq_raw_hz:.3f} Hz)"
        if is_paper
        else f"argmax k_peak ({w.freq_raw_hz:+.2f} Hz)"
    )
    ax_fft.scatter(
        [w.freq_raw_hz],
        [w.peak_mag],
        color="#7c3aed",
        marker="*",
        s=110,
        zorder=5,
        label=peak_leg,
    )
    xlim_lo = 0.0 if result.is_one_sided else -xlim_hz
    ax_fft.set_xlim(xlim_lo, xlim_hz)
    ax_fft.set_ylim(bottom=0.0, top=max(float(np.max(mag_sorted)), 1.0) * 1.24)
    df_hz = result.fs_hz / result.fft_size
    if is_paper:
        ax_fft.set_title(
            f"(P-4) Zero-Padded FFT Magnitude (N={result.fft_size:,}, Δf={df_hz:.4f} Hz)",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_fft.set_xlabel(
            "Frequency Vector (PE1) (Hz)" if result.is_one_sided else "Signed Frequency (Hz) — CCW (+) vs CW (−)",
            fontsize=8.5,
        )
        fft_leg_loc = "upper right" if (result.is_one_sided and w.freq_raw_hz < 0.45 * xlim_hz) else (
            "upper left" if w.freq_raw_hz >= 0.0 else "upper right"
        )
    else:
        ax_fft.set_title(
            f"4. Complex FFT Magnitude (N={result.fft_size}, Δf={df_hz:.3f} Hz)",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_fft.set_xlabel("Signed Frequency (Hz) — Sign = CCW (+) vs CW (−)", fontsize=8.5)
        fft_leg_loc = "upper left" if w.freq_raw_hz >= 0.0 else "upper right"
    ax_fft.set_ylabel(fft_label, fontsize=8.5)
    ax_fft.grid(True, alpha=0.28)
    ax_fft.legend(loc=fft_leg_loc, fontsize=7.5, framealpha=0.85)
    _add_rpm_top_axis(ax_fft, is_one_sided=result.is_one_sided)

    # ------------------------------------------------------------------
    # Panel 4 (1, 1): Post-FFT Peak Selection & SNR Diagnostic / Gate
    # ------------------------------------------------------------------
    snr_xlim = xlim_hz if full_nyquist else max(10.0, min(nyquist, abs(w.freq_raw_hz) * 1.8 + 4.0))
    snr_lo = 0.0 if result.is_one_sided else -snr_xlim
    zoom_mask = (freq_sorted >= snr_lo) & (freq_sorted <= snr_xlim) & valid_sorted
    zoom_freqs = freq_sorted[zoom_mask]
    zoom_mags = mag_sorted[zoom_mask]

    if len(zoom_freqs) > 0:
        if len(zoom_freqs) <= 220:
            ax_snr.vlines(zoom_freqs, 0.0, zoom_mags, colors="#93c5fd", lw=1.0, alpha=0.7)
            ax_snr.plot(zoom_freqs, zoom_mags, "o", color="#2563eb", ms=2.6, label="FFT bins")
        else:
            ax_snr.plot(zoom_freqs, zoom_mags, color="#2563eb", lw=1.0, label=f"FFT bins ({len(zoom_freqs)} pts)")
            ax_snr.fill_between(zoom_freqs, 0.0, zoom_mags, color="#93c5fd", alpha=0.25)

    ax_snr.axhline(w.median_mag, color="#6b7280", lw=1.2, ls="--", label=f"Median mag = {w.median_mag:.1f}")
    snr_thresh = float(params.min_peak_snr) * w.median_mag
    if not is_paper:
        ax_snr.axhline(
            snr_thresh,
            color="#dc2626",
            lw=1.3,
            ls="--",
            label=f"{params.min_peak_snr:.1f}× Median gate = {snr_thresh:.1f}",
        )
    ax_snr.scatter([w.freq_raw_hz], [w.peak_mag], color="#9333ea", s=70, zorder=6, label=f"Peak = {w.peak_mag:.1f}")

    if result.is_one_sided:
        snr_offset = (12, -18) if w.freq_raw_hz < 0.55 * snr_xlim else (-95, -18)
    else:
        snr_offset = (-90, -18) if w.freq_raw_hz >= 0.0 else (12, -18)
    ax_snr.annotate(
        f"SNR = {w.snr:.2f}×\n({w.freq_raw_hz:+.3f} Hz)" if is_paper else f"SNR = {w.snr:.2f}×\n({w.freq_raw_hz:+.2f} Hz)",
        xy=(w.freq_raw_hz, w.peak_mag),
        xytext=snr_offset,
        textcoords="offset points",
        fontsize=8,
        fontweight="bold",
        color="#581c87",
        bbox=dict(boxstyle="round,pad=0.2", facecolor="#f3e8ff", edgecolor="#9333ea", alpha=0.9),
    )

    if is_paper:
        snr_edge, snr_face = "#1d4ed8", "#eff6ff"
        snr_msg = f"Paper (P-5): Unconstrained argmax (no SNR gate) | diag SNR = {w.snr:.2f}×"
        ax_snr.set_ylim(bottom=0.0, top=max(w.peak_mag * 1.28, 1.0))
        ax_snr.set_title(
            "(P-5) Unconstrained Peak Selection argmax |FFT|",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_snr.set_xlabel("Frequency (Hz)" if result.is_one_sided else "Signed Frequency (Hz)", fontsize=8.5)
        snr_leg_loc = "upper right" if (not result.is_one_sided and w.freq_raw_hz < 0.0) or (
            result.is_one_sided and w.freq_raw_hz < 0.5 * snr_xlim
        ) else "upper left"
        if snr_leg_loc == "upper left":
            snr_leg_loc = "center right" if result.is_one_sided else "lower left"
    else:
        snr_status_key = "PASS" if (w.gate_status == "PASS") else (
            "FAIL_SNR" if w.passed_ac_gate and w.gate_status != "FAIL_DEADBAND" else w.gate_status
        )
        snr_edge, snr_face = _status_badge_style(snr_status_key)
        if w.gate_status == "FAIL_DEADBAND":
            snr_msg = f"Deadband blocked (< ±{params.deadband_ut:.1f} µT); diag SNR = {w.snr:.2f}×"
        elif not w.passed_ac_gate:
            snr_msg = f"Gate 1 failed (AC); diagnostic SNR = {w.snr:.2f}×"
        elif w.passed_snr_gate:
            snr_msg = f"Gate 2 (SNR ≥ {params.min_peak_snr:.1f}): PASS ({w.snr:.2f}×)"
        else:
            snr_msg = f"Gate 2 (SNR ≥ {params.min_peak_snr:.1f}): FAIL ({w.snr:.2f}×) → 0 RPM"
        ax_snr.set_ylim(bottom=0.0, top=max(w.peak_mag * 1.28, snr_thresh * 1.30, 1.0))
        ax_snr.set_title(
            "5–6. Post-FFT Valid-Bin argmax & Peak-to-Median SNR Gate",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
        ax_snr.set_xlabel("Valid Signed Frequency (Hz)", fontsize=8.5)
        snr_leg_loc = "upper right" if w.freq_raw_hz < 0.0 else "lower left"

    ax_snr.text(
        0.02,
        0.96,
        snr_msg,
        transform=ax_snr.transAxes,
        va="top",
        ha="left",
        fontsize=8,
        fontweight="bold",
        color=snr_edge,
        bbox=dict(boxstyle="round,pad=0.25", facecolor=snr_face, edgecolor=snr_edge, alpha=0.92),
    )
    ax_snr.set_xlim(snr_lo, snr_xlim)
    ax_snr.set_ylabel(fft_label, fontsize=8.5)
    ax_snr.grid(True, alpha=0.28)
    ax_snr.legend(loc=snr_leg_loc, fontsize=7.3, framealpha=0.88)
    _add_rpm_top_axis(ax_snr, is_one_sided=result.is_one_sided)

    # ------------------------------------------------------------------
    # Panel 5 (2, 0): Post-FFT Bin Zoom (App Parabolic vs Paper Discrete PE2)
    # ------------------------------------------------------------------
    if is_paper:
        half_span = 12 if result.fft_size >= 4096 else 5
        if result.is_one_sided:
            lo = max(0, w.k_peak - half_span)
            hi = min(len(detail.mags) - 1, w.k_peak + half_span)
            neigh_idx = np.arange(lo, hi + 1)
            neigh_freqs = result.freq_arr[neigh_idx]
        else:
            offsets = np.arange(-half_span, half_span + 1)
            neigh_idx = (w.k_peak + offsets) % result.fft_size
            neigh_freqs = (w.signed_k_raw + offsets) * df_hz
        neigh_mags = detail.mags[neigh_idx]

        ax_para.vlines(neigh_freqs, 0.0, neigh_mags, colors="#cbd5e1", lw=1.4)
        ax_para.plot(neigh_freqs, neigh_mags, "o", color="#475569", ms=4.5, label="Neighbor FFT bins")
        ax_para.axvline(w.freq_raw_hz, color="#9333ea", lw=1.8, label=f"Selected bin j={w.k_peak}")
        ax_para.scatter([w.freq_raw_hz], [w.peak_mag], color="#9333ea", marker="D", s=60, zorder=6)

        p5_line2 = (
            f"Candidate: {w.raw_rpm_candidate:.1f} RPM → 0.0 RPM (FAIL_DEADBAND: {w.max_ac_ut:.2f} < {params.deadband_ut:.1f} µT)"
            if w.gate_status == "FAIL_DEADBAND"
            else f"(PE2) r = Freq(j)×360 = {w.final_dps:+.1f} °/s  ({w.final_rpm:.1f} RPM)  [No parabolic fit]"
        )
        ax_para.text(
            0.02,
            0.95,
            f"j = {w.k_peak} | Freq(j) = {w.freq_raw_hz:+.4f} Hz | Δf = {df_hz:.4f} Hz ({df_hz * 60:.2f} RPM/bin)\n{p5_line2}",
            transform=ax_para.transAxes,
            va="top",
            ha="left",
            fontsize=7.6,
            fontweight="bold",
            color="#1e293b",
            bbox=dict(boxstyle="round,pad=0.25", facecolor="#f8fafc", edgecolor="#94a3b8", alpha=0.92),
        )
        ax_para.set_ylim(bottom=0.0, top=max(float(np.max(neigh_mags)), 1.0) * 1.34)
        ax_para.set_title(
            "(P-6) Discrete Peak Bin & (PE2) r = Freq(j) × 360",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )
    else:
        offsets = np.arange(-5, 6)
        neigh_idx = (w.k_peak + offsets) % result.fft_size
        neigh_freqs = (w.signed_k_raw + offsets) * df_hz
        neigh_mags = detail.mags[neigh_idx]

        ax_para.vlines(neigh_freqs, 0.0, neigh_mags, colors="#cbd5e1", lw=1.5)
        ax_para.plot(neigh_freqs, neigh_mags, "o", color="#475569", ms=5, label="Neighbor FFT bins")

        triple_freqs = (w.signed_k_raw + np.array([-1.0, 0.0, 1.0])) * df_hz
        triple_mags = np.array([w.alpha, w.beta, w.gamma])
        ax_para.plot(triple_freqs, triple_mags, "o", color="#ea580c", ms=7.5, zorder=5, label="α, β, γ stencil")

        u_grid = np.linspace(-1.15, 1.15, 120)
        a_quad = 0.5 * (w.alpha - 2.0 * w.beta + w.gamma)
        b_quad = 0.5 * (w.gamma - w.alpha)
        p_grid = w.beta + b_quad * u_grid + a_quad * (u_grid**2)
        f_para_grid = (w.signed_k_raw + u_grid) * df_hz
        p_peak = w.beta + b_quad * w.delta + a_quad * (w.delta**2)

        ax_para.plot(f_para_grid, p_grid, color="#9333ea", lw=2.0, label="Fitted parabola")
        ax_para.axvline(w.freq_raw_hz, color="#6b7280", lw=1.1, ls="--", label=f"Discrete bin = {w.freq_raw_hz:+.3f} Hz")
        ax_para.axvline(w.freq_interp_hz, color="#9333ea", lw=1.8, label=f"Interp peak = {w.freq_interp_hz:+.3f} Hz")
        ax_para.scatter([w.freq_interp_hz], [p_peak], color="#9333ea", marker="D", s=55, zorder=6)

        cand_note = (
            f"Final: {w.final_rpm:.1f} RPM"
            if w.gate_status == "PASS"
            else f"Candidate: {w.raw_rpm_candidate:.1f} RPM → 0.0 ({w.gate_status})"
        )
        ax_para.text(
            0.02,
            0.95,
            f"k_peak = {w.k_peak} | δ = {w.delta:+.3f} bin | Δf = {df_hz:.3f} Hz ({df_hz * 60:.1f} RPM/bin)\n{cand_note}",
            transform=ax_para.transAxes,
            va="top",
            ha="left",
            fontsize=7.9,
            fontweight="bold",
            color="#1e293b",
            bbox=dict(boxstyle="round,pad=0.25", facecolor="#f8fafc", edgecolor="#94a3b8", alpha=0.92),
        )
        ax_para.set_ylim(bottom=0.0, top=max(float(np.max(neigh_mags)), float(np.max(p_grid)), 1.0) * 1.34)
        ax_para.set_title(
            "7. Post-FFT Parabolic Sub-Bin Peak Interpolation",
            loc="left",
            fontsize=9.5,
            fontweight="bold",
        )

    ax_para.set_ylabel(fft_label, fontsize=8.5)
    ax_para.set_xlabel("Frequency Around Peak (Hz)", fontsize=8.5)
    ax_para.grid(True, alpha=0.28)
    ax_para.legend(loc="lower right", fontsize=7.2, framealpha=0.85)

    # ------------------------------------------------------------------
    # Panel 6 (2, 1): Window Centers & Final Interpolated RPM
    # ------------------------------------------------------------------
    if show_gyro and result.gyro_rpm is not None:
        ax_out.plot(
            result.t_s,
            result.gyro_rpm,
            color="#2563eb",
            lw=1.3,
            alpha=0.85,
            label="Gyro Spin (|gz|/6 RPM)",
        )
    ax_out.plot(
        result.t_s,
        result.interp_rpm,
        color="#9333ea",
        lw=2.0,
        ls="--",
        label="Mag Spin (interpolated RPM)",
    )

    t_centers = np.array([win.t_center for win in result.windows], dtype=float)
    r_centers = np.array([win.final_rpm for win in result.windows], dtype=float)
    statuses = np.array([win.gate_status for win in result.windows])

    pass_m = statuses == "PASS"
    db_m = statuses == "FAIL_DEADBAND"
    ac_m = statuses == "FAIL_AC"
    snr_m = statuses == "FAIL_SNR"

    if np.any(pass_m):
        ax_out.scatter(
            t_centers[pass_m],
            r_centers[pass_m],
            color="#16a34a",
            s=24,
            zorder=4,
            label="Window output (P-7)" if is_paper else "Window PASS",
        )
    if np.any(db_m):
        ax_out.scatter(t_centers[db_m], r_centers[db_m], color="#dc2626", marker="x", s=26, zorder=4, label="Ignored (deadband)")
    if np.any(ac_m):
        ax_out.scatter(t_centers[ac_m], r_centers[ac_m], color="#ea580c", marker="x", s=26, zorder=4, label="Fail AC gate")
    if np.any(snr_m):
        ax_out.scatter(t_centers[snr_m], r_centers[snr_m], color="#d97706", marker="x", s=26, zorder=4, label="Fail SNR gate")

    ax_out.axvline(w.t_center, color="#111827", lw=1.2, ls="--")
    ax_out.scatter([w.t_center], [w.final_rpm], facecolors="none", edgecolors="#111827", s=110, lw=2.0, zorder=6)

    p6_title = (
        f"(P-7) Moving-Window Outputs & Timeline (Peak Mag = {float(np.max(result.interp_rpm)):.1f} RPM)"
        if is_paper
        else f"8. Window Outputs & Linear Interpolation (Peak Mag = {float(np.max(result.interp_rpm)):.1f} RPM)"
    )
    ax_out.set_title(
        p6_title,
        loc="left",
        fontsize=9.5,
        fontweight="bold",
    )
    ax_out.set_ylabel("Spin Rate (RPM)", fontsize=8.5)
    ax_out.set_xlabel("Time (s)  [Click panels 1 or 6 to select window]", fontsize=8.5)
    ax_out.set_ylim(bottom=-5.0)
    ax_out.grid(True, alpha=0.28)
    ax_out.legend(loc="upper right", fontsize=7.2, ncol=2, framealpha=0.85)

    fig.suptitle(title, fontsize=11, fontweight="bold")
    fig.tight_layout(rect=(0.0, 0.0, 1.0, 0.965), h_pad=1.6, w_pad=1.4)
    return ax_raw, ax_out


class MagRpmStepViewerApp:
    """Interactive Tkinter + Matplotlib desktop explorer for Magnetometer RPM steps."""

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
        self.current_win_index: int = 0

        self._df_cache: dict[Path, pd.DataFrame] = {}
        self._result_cache: dict[tuple[Path, MagRpmParams], MagRpmPipelineResult] = {}
        self._current_result: MagRpmPipelineResult | None = None
        self._current_entry: CsvEntry | None = None
        self._clickable_axes: tuple[Axes, Axes] | None = None
        self._syncing_scale = False

        self.params = MagRpmParams()

        self.root.title("Smart Frisbee — Magnetometer FFT → RPM Step-by-Step Viewer")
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

        # Right plot & window scrubber area
        right = ttk.Frame(self.root, padding=(4, 8, 10, 4))
        right.grid(row=0, column=1, sticky="nsew")
        right.columnconfigure(0, weight=1)
        right.rowconfigure(2, weight=1)

        self.fig = Figure(figsize=(11.5, 8.2), dpi=100)
        self.canvas = self._canvas_cls(self.fig, master=right)
        self.toolbar = self._toolbar_cls(self.canvas, right, pack_toolbar=False)
        self.toolbar.update()
        self.toolbar.grid(row=0, column=0, sticky="ew")

        win_bar = ttk.Frame(right, padding=(2, 4, 2, 4))
        win_bar.grid(row=1, column=0, sticky="ew")
        win_bar.columnconfigure(2, weight=1)

        self.prev_win_btn = ttk.Button(win_bar, text="◀ Prev Win", command=self.prev_window, width=11)
        self.prev_win_btn.grid(row=0, column=0, padx=(0, 4))
        self.next_win_btn = ttk.Button(win_bar, text="Next Win ▶", command=self.next_window, width=11)
        self.next_win_btn.grid(row=0, column=1, padx=(0, 8))

        self.win_scale_var = tk.DoubleVar(value=0.0)
        self.win_scale = ttk.Scale(
            win_bar,
            from_=0,
            to=0,
            orient="horizontal",
            variable=self.win_scale_var,
            command=self._on_win_scale,
        )
        self.win_scale.grid(row=0, column=2, sticky="ew", padx=(0, 8))

        self.peak_btn = ttk.Button(win_bar, text="Jump to Peak Mag RPM", command=self.jump_to_peak_window)
        self.peak_btn.grid(row=0, column=3, padx=(0, 8))

        self.win_info_var = tk.StringVar(value="Window 0 / 0")
        ttk.Label(win_bar, textvariable=self.win_info_var, font=("Segoe UI", 9, "bold")).grid(
            row=0, column=4, sticky="e"
        )

        self.canvas.get_tk_widget().grid(row=2, column=0, sticky="nsew")
        self.canvas.mpl_connect("button_press_event", self._on_canvas_click)

        self.stats_var = tk.StringVar(value="Select a CSV file to inspect magnetometer RPM steps.")
        ttk.Label(
            self.root,
            textvariable=self.stats_var,
            relief="sunken",
            anchor="w",
            padding=(10, 5),
            font=("Segoe UI", 9),
        ).grid(row=1, column=0, columnspan=2, sticky="ew")

    def _build_param_panel(self, parent: ttk.Frame, row: int) -> None:
        box = ttk.LabelFrame(parent, text="Method, FFT & Gate Parameters", padding=(8, 6))
        box.grid(row=row, column=0, sticky="ew", pady=(0, 6))
        box.columnconfigure(1, weight=1)

        self.method_var = tk.StringVar(value=METHOD_APP)
        self.paper_axis_var = tk.StringVar(value=PAPER_AXIS_LABELS[self.params.paper_axis])
        self.paper_mean_var = tk.BooleanVar(value=self.params.paper_remove_mean)
        self.win_n_var = tk.StringVar(value=str(self.params.window_size))
        self.preset_var = tk.StringVar(value="512 total (fast default)")
        self.pad_k_var = tk.StringVar(value=str(self.params.zero_pad_k))
        self.step_var = tk.StringVar(value=str(self.params.step_size))
        self.fs_var = tk.StringVar(value="0")
        self.min_ac_var = tk.StringVar(value=str(self.params.min_ac_field_ut))
        self.min_snr_var = tk.StringVar(value=str(self.params.min_peak_snr))
        self.min_hz_var = tk.StringVar(value=str(self.params.min_spin_hz))
        self.lpf_enabled_var = tk.BooleanVar(value=self.params.lowpass_enabled)
        self.lpf_cutoff_var = tk.StringVar(value=str(self.params.lowpass_cutoff_hz))
        self.deadband_enabled_var = tk.BooleanVar(value=self.params.deadband_enabled)
        self.deadband_ut_var = tk.StringVar(value=str(self.params.deadband_ut))

        self.method_combo = ttk.Combobox(
            box,
            textvariable=self.method_var,
            values=METHOD_OPTIONS,
            state="readonly",
            width=22,
        )
        self.paper_axis_combo = ttk.Combobox(
            box,
            textvariable=self.paper_axis_var,
            values=PAPER_AXIS_OPTIONS,
            state="readonly",
            width=22,
        )
        self.preset_combo = ttk.Combobox(
            box,
            textvariable=self.preset_var,
            values=list(FFT_PRESETS.keys()),
            state="readonly",
            width=22,
        )
        self.pad_k_entry = ttk.Entry(box, textvariable=self.pad_k_var, width=12)
        self.min_ac_entry = ttk.Entry(box, textvariable=self.min_ac_var, width=12)
        self.min_snr_entry = ttk.Entry(box, textvariable=self.min_snr_var, width=12)
        self.min_hz_entry = ttk.Entry(box, textvariable=self.min_hz_var, width=12)
        self.lpf_cutoff_entry = ttk.Entry(box, textvariable=self.lpf_cutoff_var, width=12)
        self.deadband_entry = ttk.Entry(box, textvariable=self.deadband_ut_var, width=12)

        fields: list[tuple[str, tk.Widget]] = [
            ("Method:", self.method_combo),
            ("Paper axis:", self.paper_axis_combo),
            ("Window n (samples):", ttk.Entry(box, textvariable=self.win_n_var, width=12)),
            ("FFT preset:", self.preset_combo),
            ("Zero-pad k:", self.pad_k_entry),
            ("Step size:", ttk.Entry(box, textvariable=self.step_var, width=12)),
            ("Sampling Hz (0=Auto):", ttk.Entry(box, textvariable=self.fs_var, width=12)),
            ("Min AC field (µT):", self.min_ac_entry),
            ("Min peak SNR:", self.min_snr_entry),
            ("Min spin (Hz):", self.min_hz_entry),
            ("LPF cutoff (Hz):", self.lpf_cutoff_entry),
            ("Deadband (±µT):", self.deadband_entry),
        ]

        for r_idx, (label, widget) in enumerate(fields):
            ttk.Label(box, text=label, font=("Segoe UI", 9)).grid(row=r_idx, column=0, sticky="w", pady=1)
            widget.grid(row=r_idx, column=1, sticky="ew", pady=1, padx=(6, 0))
            if isinstance(widget, ttk.Entry):
                widget.bind("<Return>", lambda _e: self._apply_params())

        self.method_combo.bind("<<ComboboxSelected>>", self._on_method_changed)
        self.paper_axis_combo.bind("<<ComboboxSelected>>", lambda _e: self._apply_params())
        self.preset_combo.bind("<<ComboboxSelected>>", self._on_preset_changed)

        self.lpf_enabled_chk = ttk.Checkbutton(
            box,
            text="Enable Equiripple LPF (pre-window)",
            variable=self.lpf_enabled_var,
            command=self._apply_params,
        )
        self.lpf_enabled_chk.grid(row=len(fields), column=0, columnspan=2, sticky="w", pady=(3, 0))

        self.deadband_chk = ttk.Checkbutton(
            box,
            text="Enable Deadband (ignore < ±µT)",
            variable=self.deadband_enabled_var,
            command=self._apply_params,
        )
        self.deadband_chk.grid(row=len(fields) + 1, column=0, columnspan=2, sticky="w", pady=(2, 0))

        self.paper_mean_chk = ttk.Checkbutton(
            box,
            text="Paper: Subtract window mean (DC)",
            variable=self.paper_mean_var,
            command=self._apply_params,
        )
        self.paper_mean_chk.grid(row=len(fields) + 2, column=0, columnspan=2, sticky="w", pady=(2, 0))

        self._on_preset_changed()
        self._sync_method_widget_states()

        btn_row = ttk.Frame(box)
        btn_row.grid(row=len(fields) + 3, column=0, columnspan=2, sticky="ew", pady=(6, 0))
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

        self.full_nyq_var = tk.BooleanVar(value=False)
        self.show_gyro_var = tk.BooleanVar(value=True)
        self.show_mz_var = tk.BooleanVar(value=True)

        ttk.Checkbutton(
            box,
            text="Full ±Nyquist FFT view",
            variable=self.full_nyq_var,
            command=self._redraw_current_window,
        ).grid(row=0, column=0, sticky="w")
        ttk.Checkbutton(
            box,
            text="Overlay Gyro RPM (|gz|/6)",
            variable=self.show_gyro_var,
            command=self._redraw_current_window,
        ).grid(row=1, column=0, sticky="w")
        ttk.Checkbutton(
            box,
            text="Show Z-axis (mz_ut, unused)",
            variable=self.show_mz_var,
            command=self._redraw_current_window,
        ).grid(row=2, column=0, sticky="w")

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
        self.prev_window()
        return "break"

    def _on_right_key(self, event: tk.Event) -> str | None:
        if isinstance(event.widget, (tk.Entry, ttk.Entry, ttk.Combobox)):
            return None
        self.next_window()
        return "break"

    def _sync_method_widget_states(self) -> None:
        is_paper = self.method_var.get() == METHOD_PAPER
        self.paper_axis_combo.configure(state="readonly" if is_paper else "disabled")
        self.paper_mean_chk.configure(state="normal" if is_paper else "disabled")
        app_state = "disabled" if is_paper else "normal"
        self.min_ac_entry.configure(state=app_state)
        self.min_snr_entry.configure(state=app_state)
        self.min_hz_entry.configure(state=app_state)

    def _on_method_changed(self, _event: tk.Event | None = None) -> None:
        is_paper = self.method_var.get() == METHOD_PAPER
        if is_paper:
            self.preset_var.set("16384 = 2^14 (paper rec.)")
        else:
            self.preset_var.set("512 total (fast default)")
        self.lpf_enabled_var.set(is_paper)
        self.deadband_enabled_var.set(is_paper)
        self._on_preset_changed()
        self._sync_method_widget_states()
        self._apply_params()

    def _on_preset_changed(self, _event: tk.Event | None = None) -> None:
        total = FFT_PRESETS.get(self.preset_var.get())
        if total is None:
            self.pad_k_entry.configure(state="normal")
            return
        try:
            win_n = max(16, int(float(self.win_n_var.get())))
        except ValueError:
            win_n = self.params.window_size
        self.pad_k_var.set(str(max(0, total - win_n)))
        self.pad_k_entry.configure(state="disabled")

    def _apply_params(self) -> None:
        try:
            win_n = max(16, min(2048, int(float(self.win_n_var.get()))))
            total = FFT_PRESETS.get(self.preset_var.get())
            if total is not None:
                pad_k = max(0, total - win_n)
                self.pad_k_var.set(str(pad_k))
            else:
                pad_k = max(0, min(65536, int(float(self.pad_k_var.get()))))
            step_size = max(1, min(512, int(float(self.step_var.get()))))
            fs_val = float(self.fs_var.get())
            sampling_hz = fs_val if fs_val > 0.0 else None
            min_ac = max(0.0, float(self.min_ac_var.get()))
            min_snr = max(1.0, float(self.min_snr_var.get()))
            min_hz = max(0.0, float(self.min_hz_var.get()))
            lpf_cutoff = max(0.1, float(self.lpf_cutoff_var.get()))
            deadband_ut = max(0.0, float(self.deadband_ut_var.get()))
        except ValueError:
            self.stats_var.set("Invalid numeric parameter; keeping previous settings.")
            return

        method = "paper" if self.method_var.get() == METHOD_PAPER else "app"
        paper_axis = PAPER_AXIS_FROM_LABEL.get(self.paper_axis_var.get(), "mx_ut")
        paper_remove_mean = bool(self.paper_mean_var.get())
        lpf_enabled = bool(self.lpf_enabled_var.get())
        deadband_enabled = bool(self.deadband_enabled_var.get())

        self.params = MagRpmParams(
            window_size=win_n,
            zero_pad_k=pad_k,
            step_size=step_size,
            sampling_hz=sampling_hz,
            min_spin_hz=min_hz,
            min_ac_field_ut=min_ac,
            min_peak_snr=min_snr,
            method=method,
            paper_axis=paper_axis,
            paper_remove_mean=paper_remove_mean,
            lowpass_enabled=lpf_enabled,
            lowpass_cutoff_hz=lpf_cutoff,
            deadband_enabled=deadband_enabled,
            deadband_ut=deadband_ut,
        )
        self.win_n_var.set(str(win_n))
        self.pad_k_var.set(str(pad_k))
        self.step_var.set(str(step_size))
        self.lpf_cutoff_var.set(str(lpf_cutoff))
        self.deadband_ut_var.set(str(deadband_ut))
        self._sync_method_widget_states()
        self._recompute_current_csv(keep_time=True)

    def _reset_params(self) -> None:
        is_paper = self.method_var.get() == METHOD_PAPER
        if is_paper:
            self.params = MagRpmParams(
                window_size=128,
                zero_pad_k=16384 - 128,
                step_size=16,
                sampling_hz=None,
                method="paper",
                paper_axis="mx_ut",
                paper_remove_mean=True,
                lowpass_enabled=True,
                lowpass_cutoff_hz=60.0,
                deadband_enabled=True,
                deadband_ut=1.0,
            )
            self.preset_var.set("16384 = 2^14 (paper rec.)")
            self.paper_axis_var.set(PAPER_AXIS_LABELS["mx_ut"])
            self.paper_mean_var.set(True)
        else:
            self.params = MagRpmParams()
            self.preset_var.set("512 total (fast default)")
        self.win_n_var.set(str(self.params.window_size))
        self.pad_k_var.set(str(self.params.zero_pad_k))
        self.step_var.set(str(self.params.step_size))
        self.fs_var.set("0")
        self.min_ac_var.set(str(self.params.min_ac_field_ut))
        self.min_snr_var.set(str(self.params.min_peak_snr))
        self.min_hz_var.set(str(self.params.min_spin_hz))
        self.lpf_enabled_var.set(self.params.lowpass_enabled)
        self.lpf_cutoff_var.set(str(self.params.lowpass_cutoff_hz))
        self.deadband_enabled_var.set(self.params.deadband_enabled)
        self.deadband_ut_var.set(str(self.params.deadband_ut))
        self._on_preset_changed()
        self._sync_method_widget_states()
        self._recompute_current_csv(keep_time=True)

    def _browse_root_folder(self) -> None:
        chosen = filedialog.askdirectory(
            initialdir=str(self.root_dir),
            title="Select Folder Containing Smart Frisbee CSVs",
        )
        if not chosen:
            return
        new_root = Path(chosen).resolve()
        entries, skipped = discover_mag_csvs(new_root)
        if not entries:
            self.stats_var.set(f"No magnetometer CSVs found under {new_root} ({skipped} skipped).")
            return
        self.root_dir = new_root
        self.all_entries = entries
        self.skipped_count = skipped
        self.root_label_var.set(f"Root: {new_root.name}")
        self._refresh_discovery_label()
        self._populate_folder_options()
        self._apply_folder_filter()

    def _refresh_discovery_label(self) -> None:
        self.discovery_var.set(
            f"{len(self.all_entries)} mag CSVs ({self.skipped_count} non-mag skipped)"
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
            self._show_empty("No magnetometer CSV files in the selected folder.")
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

    def _get_pipeline_result(self, entry: CsvEntry, df: pd.DataFrame) -> MagRpmPipelineResult:
        key = (entry.path, self.params)
        cached = self._result_cache.get(key)
        if cached is not None:
            return cached
        res = compute_mag_rpm_steps(df, self.params)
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
        default_win = 0
        if result.windows:
            peak_idx = int(np.argmax([w.final_rpm for w in result.windows]))
            default_win = peak_idx if result.windows[peak_idx].final_rpm > 0.0 else 0
        self._sync_window_controls(default_win)
        self._redraw_current_window()

    def _recompute_current_csv(self, keep_time: bool = False) -> None:
        if self._current_entry is None:
            return
        prev_t = None
        if keep_time and self._current_result and self._current_result.windows:
            idx = max(0, min(self.current_win_index, len(self._current_result.windows) - 1))
            prev_t = self._current_result.windows[idx].t_center

        df = self._get_dataframe(self._current_entry.path)
        result = self._get_pipeline_result(self._current_entry, df)
        self._current_result = result

        target_win = 0
        if prev_t is not None and result.windows:
            t_arr = np.array([w.t_center for w in result.windows], dtype=float)
            target_win = int(np.argmin(np.abs(t_arr - prev_t)))
        self._sync_window_controls(target_win)
        self._redraw_current_window()

    def _sync_window_controls(self, win_idx: int) -> None:
        n_wins = len(self._current_result.windows) if self._current_result else 0
        self._syncing_scale = True
        if n_wins == 0:
            self.current_win_index = 0
            self.win_scale.configure(from_=0, to=0)
            self.win_scale_var.set(0.0)
            self.prev_win_btn.configure(state="disabled")
            self.next_win_btn.configure(state="disabled")
            self.peak_btn.configure(state="disabled")
            self.win_info_var.set("Window 0 / 0")
        else:
            win_idx = max(0, min(win_idx, n_wins - 1))
            self.current_win_index = win_idx
            self.win_scale.configure(from_=0, to=n_wins - 1)
            self.win_scale_var.set(float(win_idx))
            self.prev_win_btn.configure(state="normal" if win_idx > 0 else "disabled")
            self.next_win_btn.configure(state="normal" if win_idx < n_wins - 1 else "disabled")
            self.peak_btn.configure(state="normal")
        self._syncing_scale = False

    def _on_win_scale(self, val_str: str) -> None:
        if self._syncing_scale or not self._current_result or not self._current_result.windows:
            return
        idx = int(round(float(val_str)))
        idx = max(0, min(idx, len(self._current_result.windows) - 1))
        if idx != self.current_win_index:
            self._set_window_index(idx)

    def _set_window_index(self, idx: int) -> None:
        if not self._current_result or not self._current_result.windows:
            return
        idx = max(0, min(idx, len(self._current_result.windows) - 1))
        self._sync_window_controls(idx)
        self._redraw_current_window()

    def prev_window(self) -> None:
        if self._current_result and self.current_win_index > 0:
            self._set_window_index(self.current_win_index - 1)

    def next_window(self) -> None:
        if self._current_result and self.current_win_index < len(self._current_result.windows) - 1:
            self._set_window_index(self.current_win_index + 1)

    def jump_to_peak_window(self) -> None:
        if not self._current_result or not self._current_result.windows:
            return
        peak_idx = int(np.argmax([w.final_rpm for w in self._current_result.windows]))
        self._set_window_index(peak_idx)

    def _on_canvas_click(self, event: matplotlib.backend_bases.MouseEvent) -> None:
        if self.toolbar.mode or event.button != 1 or event.xdata is None:
            return
        if not self._clickable_axes or not self._current_result or not self._current_result.windows:
            return
        if event.inaxes not in self._clickable_axes:
            return
        t_centers = np.array([w.t_center for w in self._current_result.windows], dtype=float)
        nearest = int(np.argmin(np.abs(t_centers - float(event.xdata))))
        self._set_window_index(nearest)

    def _redraw_current_window(self) -> None:
        if self._current_entry is None or self._current_result is None:
            return

        res = self._current_result
        entry = self._current_entry
        method_tag = (
            f"Paper ({PAPER_AXIS_LABELS.get(self.params.paper_axis, self.params.paper_axis)})"
            if res.method == "paper"
            else "App CFFT"
        )
        if res.windows:
            w = res.windows[self.current_win_index]
            self.win_info_var.set(
                f"Win {self.current_win_index + 1}/{len(res.windows)}  |  "
                f"t={w.t_center:.2f}s  |  {w.gate_status}  |  {w.final_rpm:.1f} RPM"
            )
            dur = float(res.t_s[-1] - res.t_s[0]) if len(res.t_s) > 1 else 0.0
            df_hz = res.fs_hz / res.fft_size
            lpf_status = ""
            if self.params.lowpass_enabled:
                lpf_status = (
                    f"   |   Equiripple LPF: {self.params.lowpass_cutoff_hz:.1f} Hz"
                    if res.lpf_applied
                    else "   |   LPF: skipped (≥Nyq)"
                )
            db_status = (
                f"   |   Deadband: ±{self.params.deadband_ut:.1f} µT"
                if self.params.deadband_enabled
                else ""
            )
            self.stats_var.set(
                f"{entry.rel_path} [{method_tag}]   |   Samples: {len(res.t_s):,}   |   Duration: {dur:.2f} s   |   "
                f"fs: {res.fs_hz:.1f} Hz   |   FFT: n={res.win_len}, N={res.fft_size:,} "
                f"(Δf={df_hz:.4f} Hz = {df_hz * 60:.2f} RPM/bin)   |   "
                f"Peak Mag RPM: {float(np.max(res.interp_rpm)):.1f}   |   "
                f"Win: f_raw={w.freq_raw_hz:+.3f} Hz → f_out={w.freq_interp_hz:+.3f} Hz ({w.final_rpm:.1f} RPM)"
                f"{lpf_status}{db_status}"
            )
        else:
            self.win_info_var.set("Window 0 / 0")
            self.stats_var.set(f"{entry.rel_path}: insufficient samples for FFT windowing.")

        title = f"{entry.rel_path} — {method_tag} → RPM Step Breakdown"
        self._clickable_axes = render_pipeline_figure(
            self.fig,
            res,
            self.current_win_index,
            self.params,
            title,
            full_nyquist=self.full_nyq_var.get(),
            show_gyro=self.show_gyro_var.get(),
            show_mz=self.show_mz_var.get(),
        )
        self.toolbar.update()
        self.canvas.draw_idle()

    def _show_empty(self, message: str) -> None:
        self.fig.clear()
        ax = self.fig.add_subplot(1, 1, 1)
        ax.text(0.5, 0.5, message, transform=ax.transAxes, ha="center", va="center", fontsize=11)
        ax.set_xticks([])
        ax.set_yticks([])
        self._clickable_axes = None
        self.canvas.draw_idle()


def main(argv: list[str] | None = None) -> int:
    """Launch the interactive Magnetometer RPM Step-by-Step Viewer."""
    matplotlib.use("TkAgg")
    args = sys.argv[1:] if argv is None else argv
    target_arg = args[0] if args else None
    root_dir, preselect = resolve_target(target_arg)

    if not root_dir.exists():
        print(f"Error: Data directory not found: {root_dir}", file=sys.stderr)
        return 1

    entries, skipped_count = discover_mag_csvs(root_dir)
    if not entries:
        print(
            f"Error: No magnetometer CSV files found in {root_dir} "
            f"({skipped_count} non-magnetometer CSVs skipped).",
            file=sys.stderr,
        )
        return 1

    root = tk.Tk()
    MagRpmStepViewerApp(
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
