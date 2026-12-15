#!/usr/bin/env python3
"""
Synchronize and merge a BLDC test-rig serial log CSV with a QT Py ESP32 Frisbee CSV.

Automatically estimates the clock offset `offset_ms = t_bldc_epoch_ms - t_frisbee_ms`
using overlap-normalized FFT cross-correlation (default), spin-up threshold detection,
or a manual offset, then resamples/maps BLDC telemetry onto the Frisbee 300 Hz
timeline and optionally renders a 2-panel comparison plot.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
import sys
from typing import Any

import numpy as np
import pandas as pd
from scipy import signal as sp_signal

GYRO_MAX_DPS = 4000.0
GYRO_CLIP_RPM = GYRO_MAX_DPS / 6.0  # 666.67 RPM for ICM-42686-P +/-4000 dps
GYRO_SAT_DETECT_RPM = 650.0
GYRO_SAT_MAX_RPM = 685.0
GRID_DT_MS = 10.0  # 100 Hz uniform grid for alignment


@dataclass(frozen=True)
class BldcData:
    """Parsed and time-normalized BLDC serial logger tables."""

    raw_df: pd.DataFrame
    telemetry_df: pd.DataFrame
    ir_pulse_df: pd.DataFrame
    command_df: pd.DataFrame
    ref_df: pd.DataFrame
    start_epoch_ms: float
    end_epoch_ms: float


@dataclass(frozen=True)
class AlignmentResult:
    """Result of BLDC-to-Frisbee time-offset estimation."""

    offset_ms: float
    method: str
    signal_mode: str
    overlap_ms: float
    pearson_r: float | None
    xcorr_rmse_rpm: float | None
    gyro_clipped: bool


def load_bldc_csv(path: Path) -> BldcData:
    """Load a `bldc_serial_logger.py` CSV and construct monotonic sub-ms timestamps."""
    df = pd.read_csv(path)
    required = {"pc_epoch_ms", "elapsed_ms", "event_type"}
    missing = required - set(df.columns)
    if missing:
        raise ValueError(f"BLDC CSV missing required columns: {sorted(missing)}")
    if df.empty:
        raise ValueError(f"BLDC CSV is empty: {path}")

    df = df.copy()
    df["pc_epoch_ms"] = pd.to_numeric(df["pc_epoch_ms"], errors="coerce")
    df["elapsed_ms"] = pd.to_numeric(df["elapsed_ms"], errors="coerce")
    df = df.dropna(subset=["pc_epoch_ms", "elapsed_ms", "event_type"]).reset_index(drop=True)
    if df.empty:
        raise ValueError(f"BLDC CSV has no valid timestamped rows: {path}")

    # Reconstruct sub-ms monotonic epoch timestamps from elapsed_ms (perf_counter)
    epoch_origin_ms = float(np.median(df["pc_epoch_ms"] - df["elapsed_ms"]))
    df["bldc_epoch_ms"] = epoch_origin_ms + df["elapsed_ms"]
    df = df.sort_values("bldc_epoch_ms", kind="mergesort").reset_index(drop=True)

    for col in ("measured_rpm", "target_rpm", "esc_pwm_us", "pid_integral_us", "pulse_count", "instant_rpm"):
        if col in df.columns:
            df[col] = pd.to_numeric(df[col], errors="coerce")
        else:
            df[col] = np.nan

    tel_df = (
        df[df["event_type"] == "telemetry"]
        .dropna(subset=["measured_rpm"])
        .drop_duplicates(subset=["bldc_epoch_ms"], keep="last")
        .reset_index(drop=True)
    )
    if tel_df.empty:
        raise ValueError(f"BLDC CSV contains no valid 'telemetry' rows: {path}")

    ir_df = (
        df[df["event_type"] == "ir_pulse"]
        .dropna(subset=["instant_rpm"])
        .drop_duplicates(subset=["bldc_epoch_ms"], keep="last")
        .reset_index(drop=True)
    )
    cmd_df = df[df["event_type"] == "command"].copy().reset_index(drop=True)

    ref_df = _build_bldc_reference_series(tel_df, ir_df)
    start_epoch_ms = float(min(tel_df["bldc_epoch_ms"].iloc[0], ref_df["bldc_epoch_ms"].iloc[0]))
    end_epoch_ms = float(max(tel_df["bldc_epoch_ms"].iloc[-1], ref_df["bldc_epoch_ms"].iloc[-1]))

    return BldcData(
        raw_df=df,
        telemetry_df=tel_df,
        ir_pulse_df=ir_df,
        command_df=cmd_df,
        ref_df=ref_df,
        start_epoch_ms=start_epoch_ms,
        end_epoch_ms=end_epoch_ms,
    )


def _build_bldc_reference_series(tel_df: pd.DataFrame, ir_df: pd.DataFrame) -> pd.DataFrame:
    """Build high-resolution BLDC RPM reference for alignment.

    Prefers `ir_pulse` (`instant_rpm`) when available, augmented with `telemetry`
    rows where `measured_rpm == 0` or where no IR pulse occurred within 0.35 s.
    """
    if ir_df.empty:
        return tel_df[["bldc_epoch_ms", "measured_rpm"]].rename(columns={"measured_rpm": "rpm"}).copy()

    ir_t = ir_df["bldc_epoch_ms"].to_numpy(dtype=float)
    tel_t = tel_df["bldc_epoch_ms"].to_numpy(dtype=float)
    tel_rpm = tel_df["measured_rpm"].to_numpy(dtype=float)

    # Distance from each telemetry timestamp to the nearest IR pulse
    idx = np.searchsorted(ir_t, tel_t)
    dist = np.full(len(tel_t), np.inf, dtype=float)
    valid_right = idx < len(ir_t)
    dist[valid_right] = np.minimum(dist[valid_right], np.abs(ir_t[idx[valid_right]] - tel_t[valid_right]))
    valid_left = idx > 0
    dist[valid_left] = np.minimum(dist[valid_left], np.abs(tel_t[valid_left] - ir_t[idx[valid_left] - 1]))

    anchor_mask = (tel_rpm == 0.0) | (dist > 350.0)
    ir_part = pd.DataFrame({"bldc_epoch_ms": ir_t, "rpm": ir_df["instant_rpm"].to_numpy(dtype=float)})
    tel_part = pd.DataFrame({"bldc_epoch_ms": tel_t[anchor_mask], "rpm": tel_rpm[anchor_mask]})

    combined = (
        pd.concat([ir_part, tel_part], ignore_index=True)
        .sort_values("bldc_epoch_ms", kind="mergesort")
        .drop_duplicates(subset=["bldc_epoch_ms"], keep="last")
        .reset_index(drop=True)
    )
    return combined


def load_frisbee_csv(path: Path) -> pd.DataFrame:
    """Load a QT Py ESP32 Frisbee telemetry CSV."""
    df = pd.read_csv(path)
    if "timestamp_ms" not in df.columns:
        raise ValueError(f"Frisbee CSV missing required 'timestamp_ms' column: {path}")
    if df.empty:
        raise ValueError(f"Frisbee CSV is empty: {path}")

    df = df.copy()
    df["timestamp_ms"] = pd.to_numeric(df["timestamp_ms"], errors="coerce")
    df = df.dropna(subset=["timestamp_ms"]).sort_values("timestamp_ms", kind="mergesort").reset_index(drop=True)
    if df.empty:
        raise ValueError(f"Frisbee CSV has no valid timestamp_ms rows: {path}")
    return df


def extract_frisbee_alignment_signal(df: pd.DataFrame, signal_mode: str) -> tuple[np.ndarray, np.ndarray]:
    """Extract `(t_ms, signal)` from the Frisbee CSV for `gyro` or `accel` alignment."""
    t_ms = df["timestamp_ms"].to_numpy(dtype=float)

    if signal_mode == "gyro":
        if "gz_dps" not in df.columns:
            raise ValueError("Frisbee CSV missing 'gz_dps' column required for --signal gyro.")
        gz = pd.to_numeric(df["gz_dps"], errors="coerce").interpolate(limit_direction="both").to_numpy(dtype=float)
        return t_ms, np.abs(gz) / 6.0

    if signal_mode == "accel":
        if "ax_mps2" in df.columns and "ay_mps2" in df.columns:
            ax = pd.to_numeric(df["ax_mps2"], errors="coerce").interpolate(limit_direction="both").to_numpy(dtype=float)
            ay = pd.to_numeric(df["ay_mps2"], errors="coerce").interpolate(limit_direction="both").to_numpy(dtype=float)
        elif "ax_g" in df.columns and "ay_g" in df.columns:
            ax = pd.to_numeric(df["ax_g"], errors="coerce").interpolate(limit_direction="both").to_numpy(dtype=float) * 9.80665
            ay = pd.to_numeric(df["ay_g"], errors="coerce").interpolate(limit_direction="both").to_numpy(dtype=float) * 9.80665
        else:
            raise ValueError("Frisbee CSV missing 'ax_mps2'/'ay_mps2' (or 'ax_g'/'ay_g') required for --signal accel.")
        a_xy = np.hypot(ax, ay)
        baseline = float(np.percentile(a_xy, 5))
        return t_ms, np.sqrt(np.maximum(a_xy - baseline, 0.0))

    raise ValueError(f"Unsupported signal mode: {signal_mode}")


def _resample_uniform(t_ms: np.ndarray, values: np.ndarray, dt_ms: float = GRID_DT_MS) -> tuple[np.ndarray, np.ndarray]:
    """Resample `(t_ms, values)` onto a uniform grid with spacing `dt_ms`."""
    t_start = float(t_ms[0])
    t_end = float(t_ms[-1])
    if t_end <= t_start:
        raise ValueError("Time series must span a positive duration.")
    n_pts = max(2, int(np.floor((t_end - t_start) / dt_ms)) + 1)
    grid_t = t_start + np.arange(n_pts, dtype=float) * dt_ms
    grid_v = np.interp(grid_t, t_ms, values)
    return grid_t, grid_v


def _compute_overlap_metrics(
    bldc_t: np.ndarray,
    bldc_v: np.ndarray,
    fris_t: np.ndarray,
    fris_v: np.ndarray,
    offset_ms: float,
) -> tuple[float, float | None, float | None]:
    """Compute overlap duration, Pearson r, and RMSE for a given `offset_ms`."""
    shifted_t = fris_t + offset_ms
    ov_start = max(float(bldc_t[0]), float(shifted_t[0]))
    ov_end = min(float(bldc_t[-1]), float(shifted_t[-1]))
    overlap_ms = max(0.0, ov_end - ov_start)
    if overlap_ms < GRID_DT_MS * 5:
        return overlap_ms, None, None

    grid_t = np.arange(ov_start, ov_end + 1e-9, GRID_DT_MS, dtype=float)
    b_g = np.interp(grid_t, bldc_t, bldc_v)
    f_g = np.interp(grid_t, shifted_t, fris_v)

    b_std = float(np.std(b_g))
    f_std = float(np.std(f_g))
    r_val: float | None = None
    if b_std > 1e-6 and f_std > 1e-6:
        r_val = float(np.corrcoef(b_g, f_g)[0, 1])
    rmse_val = float(np.sqrt(np.mean((b_g - f_g) ** 2)))
    return overlap_ms, r_val, rmse_val


def _is_gyro_saturated(bldc_rpm: np.ndarray, fris_rpm: np.ndarray, signal_mode: str) -> bool:
    """Detect +/-4000 dps (666.7 RPM) gyro saturation without misfiring on higher-range sensors."""
    if signal_mode != "gyro":
        return False
    max_fris = float(np.nanmax(fris_rpm))
    max_bldc = float(np.nanmax(bldc_rpm))
    return (max_bldc > GYRO_CLIP_RPM) and (GYRO_SAT_DETECT_RPM <= max_fris <= GYRO_SAT_MAX_RPM)


def _align_xcorr(
    bldc_t: np.ndarray,
    bldc_rpm: np.ndarray,
    fris_t: np.ndarray,
    fris_sig: np.ndarray,
    signal_mode: str,
) -> AlignmentResult:
    """Find `offset_ms` using FFT-based overlap-normalized Pearson correlation."""
    b_grid_t, b_grid_v = _resample_uniform(bldc_t, bldc_rpm, GRID_DT_MS)
    f_grid_t, f_grid_v = _resample_uniform(fris_t, fris_sig, GRID_DT_MS)

    gyro_clipped = _is_gyro_saturated(b_grid_v, f_grid_v, signal_mode)
    b_template = np.minimum(b_grid_v, GYRO_CLIP_RPM) if gyro_clipped else b_grid_v

    n_b = len(b_template)
    n_f = len(f_grid_v)
    ones_b = np.ones(n_b, dtype=float)
    ones_f = np.ones(n_f, dtype=float)

    f_rev = f_grid_v[::-1]
    f2_rev = (f_grid_v ** 2)[::-1]
    ones_f_rev = ones_f[::-1]

    n_ov = np.round(sp_signal.fftconvolve(ones_b, ones_f_rev, mode="full")).astype(float)
    sum_b = sp_signal.fftconvolve(b_template, ones_f_rev, mode="full")
    sum_b2 = sp_signal.fftconvolve(b_template ** 2, ones_f_rev, mode="full")
    sum_f = sp_signal.fftconvolve(ones_b, f_rev, mode="full")
    sum_f2 = sp_signal.fftconvolve(ones_b, f2_rev, mode="full")
    sum_bf = sp_signal.fftconvolve(b_template, f_rev, mode="full")

    dur_b = b_grid_t[-1] - b_grid_t[0]
    dur_f = f_grid_t[-1] - f_grid_t[0]
    min_overlap_ms = min(2000.0, 0.5 * min(dur_b, dur_f))
    min_ov_samples = max(10, int(round(min_overlap_ms / GRID_DT_MS)))

    with np.errstate(divide="ignore", invalid="ignore"):
        safe_n = np.where(n_ov >= min_ov_samples, n_ov, np.nan)
        var_b = sum_b2 - (sum_b ** 2) / safe_n
        var_f = sum_f2 - (sum_f ** 2) / safe_n
        cov_bf = sum_bf - (sum_b * sum_f) / safe_n
        denom = np.sqrt(np.maximum(var_b, 0.0) * np.maximum(var_f, 0.0))
        valid = (
            (n_ov >= min_ov_samples)
            & np.isfinite(denom)
            & (var_b > (1e-3 * safe_n))
            & (var_f > (1e-6 * safe_n))
            & (denom > 0.0)
        )
        r_all = np.where(valid, cov_bf / denom, -np.inf)
        sse_all = np.maximum(sum_b2 - 2.0 * sum_bf + sum_f2, 0.0)
        rmse_all = np.where(valid, np.sqrt(sse_all / safe_n), np.inf)

    if not np.any(valid):
        raise ValueError(
            "Cross-correlation could not find a valid overlap with non-trivial variation. "
            "Try --method spinup or --offset-ms."
        )

    peak_r = float(np.max(r_all[valid]))
    if signal_mode == "gyro":
        near_peak = valid & (r_all >= peak_r - 0.02)
        candidate_idxs = np.flatnonzero(near_peak)
        best_idx = int(candidate_idxs[int(np.argmin(rmse_all[candidate_idxs]))])
    else:
        best_idx = int(np.argmax(r_all))

    lag_steps = best_idx - (n_f - 1)
    offset_ms = (float(b_grid_t[0]) + lag_steps * GRID_DT_MS) - float(f_grid_t[0])
    overlap_ms = float(n_ov[best_idx] * GRID_DT_MS)
    best_r = float(r_all[best_idx])
    best_rmse = float(rmse_all[best_idx]) if signal_mode == "gyro" else None

    return AlignmentResult(
        offset_ms=offset_ms,
        method="xcorr",
        signal_mode=signal_mode,
        overlap_ms=overlap_ms,
        pearson_r=best_r,
        xcorr_rmse_rpm=best_rmse,
        gyro_clipped=gyro_clipped,
    )


def _find_first_sustained_crossing(
    t_ms: np.ndarray,
    values: np.ndarray,
    threshold: float,
    min_sustain_ms: float = 100.0,
) -> float:
    """Return timestamp of the first crossing above `threshold` sustained for `min_sustain_ms`."""
    grid_t, grid_v = _resample_uniform(t_ms, values, GRID_DT_MS)
    above = grid_v >= threshold
    min_samples = max(1, int(round(min_sustain_ms / GRID_DT_MS)))

    run = 0
    for idx, flag in enumerate(above):
        if flag:
            run += 1
            if run >= min_samples:
                start_idx = idx - min_samples + 1
                return float(grid_t[start_idx])
        else:
            run = 0

    raise ValueError(f"Signal never stayed >= {threshold} for at least {min_sustain_ms:.0f} ms.")


def _align_spinup(
    bldc_t: np.ndarray,
    bldc_rpm: np.ndarray,
    fris_t: np.ndarray,
    fris_sig: np.ndarray,
    signal_mode: str,
    spinup_rpm: float,
) -> AlignmentResult:
    """Find `offset_ms` by aligning the first sustained spin-up crossing."""
    t_bldc_spinup = _find_first_sustained_crossing(bldc_t, bldc_rpm, spinup_rpm)
    if signal_mode == "gyro":
        fris_thresh = spinup_rpm
    else:
        # Map spinup_rpm threshold proportionally if using accel amplitude
        ratio = max(0.05, min(0.5, spinup_rpm / max(float(np.max(bldc_rpm)), spinup_rpm)))
        fris_thresh = ratio * float(np.max(fris_sig))
    t_fris_spinup = _find_first_sustained_crossing(fris_t, fris_sig, fris_thresh)

    offset_ms = t_bldc_spinup - t_fris_spinup
    gyro_clipped = _is_gyro_saturated(bldc_rpm, fris_sig, signal_mode)
    b_eval = np.minimum(bldc_rpm, GYRO_CLIP_RPM) if gyro_clipped else bldc_rpm
    overlap_ms, r_val, rmse_val = _compute_overlap_metrics(bldc_t, b_eval, fris_t, fris_sig, offset_ms)

    return AlignmentResult(
        offset_ms=offset_ms,
        method="spinup",
        signal_mode=signal_mode,
        overlap_ms=overlap_ms,
        pearson_r=r_val,
        xcorr_rmse_rpm=rmse_val if signal_mode == "gyro" else None,
        gyro_clipped=gyro_clipped,
    )


def estimate_offset(
    bldc: BldcData,
    frisbee_df: pd.DataFrame,
    *,
    method: str,
    signal_mode: str,
    manual_offset_ms: float | None,
    spinup_rpm: float,
) -> AlignmentResult:
    """Estimate or apply the `offset_ms` aligning Frisbee `timestamp_ms` to BLDC `pc_epoch_ms`."""
    fris_t, fris_sig = extract_frisbee_alignment_signal(frisbee_df, signal_mode)
    bldc_t = bldc.ref_df["bldc_epoch_ms"].to_numpy(dtype=float)
    bldc_rpm = bldc.ref_df["rpm"].to_numpy(dtype=float)

    if method == "manual":
        if manual_offset_ms is None:
            raise ValueError("--offset-ms is required when --method manual is selected.")
        gyro_clipped = _is_gyro_saturated(bldc_rpm, fris_sig, signal_mode)
        b_eval = np.minimum(bldc_rpm, GYRO_CLIP_RPM) if gyro_clipped else bldc_rpm
        overlap_ms, r_val, rmse_val = _compute_overlap_metrics(bldc_t, b_eval, fris_t, fris_sig, manual_offset_ms)
        return AlignmentResult(
            offset_ms=float(manual_offset_ms),
            method="manual",
            signal_mode=signal_mode,
            overlap_ms=overlap_ms,
            pearson_r=r_val,
            xcorr_rmse_rpm=rmse_val if signal_mode == "gyro" else None,
            gyro_clipped=gyro_clipped,
        )

    if method == "spinup":
        return _align_spinup(bldc_t, bldc_rpm, fris_t, fris_sig, signal_mode, spinup_rpm)

    if method == "xcorr":
        return _align_xcorr(bldc_t, bldc_rpm, fris_t, fris_sig, signal_mode)

    raise ValueError(f"Unsupported alignment method: {method}")


def compute_valid_interval_mask(target_t: np.ndarray, source_t: np.ndarray, tolerance_ms: float) -> np.ndarray:
    """Return True where `target_t` lies within `[start - tol, end + tol]` and outside gaps `> tol`."""
    if len(source_t) == 0:
        return np.zeros(len(target_t), dtype=bool)

    in_bounds = (target_t >= source_t[0] - tolerance_ms) & (target_t <= source_t[-1] + tolerance_ms)
    if len(source_t) == 1:
        return in_bounds

    gaps = np.diff(source_t)
    large_gap_indices = np.flatnonzero(gaps > tolerance_ms)
    if len(large_gap_indices) == 0:
        return in_bounds

    valid = in_bounds.copy()
    for g_idx in large_gap_indices:
        gap_mask = (target_t > source_t[g_idx]) & (target_t < source_t[g_idx + 1])
        valid &= ~gap_mask
    return valid


def _epoch_ms_to_iso(epoch_ms: np.ndarray) -> list[str]:
    """Convert Unix epoch milliseconds to local ISO-8601 strings with ms precision."""
    return [datetime.fromtimestamp(ms / 1000.0).isoformat(timespec="milliseconds") for ms in epoch_ms]


def merge_datasets(
    bldc: BldcData,
    frisbee_df: pd.DataFrame,
    alignment: AlignmentResult,
    tolerance_ms: float,
) -> pd.DataFrame:
    """Merge BLDC telemetry onto the Frisbee 300 Hz timeline."""
    merged = frisbee_df.copy()
    fris_t = merged["timestamp_ms"].to_numpy(dtype=float)
    aligned_epoch_ms = fris_t + alignment.offset_ms

    merged["aligned_pc_epoch_ms"] = np.round(aligned_epoch_ms, 3)
    merged["aligned_pc_timestamp_iso"] = _epoch_ms_to_iso(aligned_epoch_ms)
    merged["sync_elapsed_s"] = np.round((aligned_epoch_ms - aligned_epoch_ms[0]) / 1000.0, 6)

    if "gz_dps" in merged.columns:
        gz = pd.to_numeric(merged["gz_dps"], errors="coerce").to_numpy(dtype=float)
        merged["frisbee_gyro_rpm"] = np.abs(gz) / 6.0
        merged["frisbee_gyro_rpm_signed"] = gz / 6.0
    else:
        merged["frisbee_gyro_rpm"] = np.nan
        merged["frisbee_gyro_rpm_signed"] = np.nan

    tel_df = bldc.telemetry_df
    tel_t = tel_df["bldc_epoch_ms"].to_numpy(dtype=float)
    valid_mask = compute_valid_interval_mask(aligned_epoch_ms, tel_t, tolerance_ms)

    # Linearly interpolated continuous telemetry fields
    for src_col, dst_col in (
        ("measured_rpm", "bldc_measured_rpm"),
        ("esc_pwm_us", "bldc_esc_pwm_us"),
        ("pid_integral_us", "bldc_pid_integral_us"),
    ):
        src_vals = tel_df[src_col].to_numpy(dtype=float)
        finite_src = np.isfinite(src_vals)
        if np.any(finite_src):
            interp_vals = np.interp(aligned_epoch_ms, tel_t[finite_src], src_vals[finite_src])
            merged[dst_col] = np.where(valid_mask, interp_vals, np.nan)
        else:
            merged[dst_col] = np.nan

    # Backward step-hold target_rpm from telemetry
    target_src = tel_df[["bldc_epoch_ms", "target_rpm"]].dropna(subset=["target_rpm"]).sort_values("bldc_epoch_ms")
    if not target_src.empty:
        left_df = pd.DataFrame({"aligned_t": aligned_epoch_ms})
        asof_target = pd.merge_asof(
            left_df,
            target_src,
            left_on="aligned_t",
            right_on="bldc_epoch_ms",
            direction="backward",
        )
        merged["bldc_target_rpm"] = np.where(valid_mask, asof_target["target_rpm"].to_numpy(dtype=float), np.nan)
    else:
        merged["bldc_target_rpm"] = np.nan

    # Backward step-hold pulse_count from telemetry + ir_pulse
    pulse_src = (
        pd.concat(
            [
                tel_df[["bldc_epoch_ms", "pulse_count"]],
                bldc.ir_pulse_df[["bldc_epoch_ms", "pulse_count"]],
            ],
            ignore_index=True,
        )
        .dropna(subset=["pulse_count"])
        .sort_values("bldc_epoch_ms", kind="mergesort")
        .drop_duplicates(subset=["bldc_epoch_ms"], keep="last")
    )
    if not pulse_src.empty:
        left_df = pd.DataFrame({"aligned_t": aligned_epoch_ms})
        asof_pulse = pd.merge_asof(
            left_df,
            pulse_src,
            left_on="aligned_t",
            right_on="bldc_epoch_ms",
            direction="backward",
        )
        merged["bldc_pulse_count"] = np.where(valid_mask, asof_pulse["pulse_count"].to_numpy(dtype=float), np.nan)
    else:
        merged["bldc_pulse_count"] = np.nan

    # Nearest ir_pulse instant_rpm within +/-300 ms (or 0.0 when stopped)
    if not bldc.ir_pulse_df.empty:
        ir_src = bldc.ir_pulse_df[["bldc_epoch_ms", "instant_rpm"]].sort_values("bldc_epoch_ms")
        left_df = pd.DataFrame({"aligned_t": aligned_epoch_ms})
        asof_ir = pd.merge_asof(
            left_df,
            ir_src,
            left_on="aligned_t",
            right_on="bldc_epoch_ms",
            direction="nearest",
            tolerance=300.0,
        )
        inst_vals = asof_ir["instant_rpm"].to_numpy(dtype=float)
        stopped_mask = valid_mask & np.isnan(inst_vals) & (merged["bldc_measured_rpm"].to_numpy(dtype=float) == 0.0)
        inst_vals = np.where(stopped_mask, 0.0, inst_vals)
        merged["bldc_instant_rpm"] = np.where(valid_mask, inst_vals, np.nan)
    else:
        merged["bldc_instant_rpm"] = np.nan

    merged["rpm_error_gyro_minus_bldc"] = merged["frisbee_gyro_rpm"] - merged["bldc_measured_rpm"]
    return merged


def compute_unsaturated_gyro_rmse(merged_df: pd.DataFrame) -> tuple[float | None, int]:
    """Compute RPM RMSE between Frisbee gyro and BLDC measured RPM on unsaturated overlap points."""
    bldc_rpm = merged_df["bldc_measured_rpm"].to_numpy(dtype=float)
    fris_rpm = merged_df["frisbee_gyro_rpm"].to_numpy(dtype=float)
    valid = np.isfinite(bldc_rpm) & np.isfinite(fris_rpm)
    if not np.any(valid):
        return None, 0

    if GYRO_SAT_DETECT_RPM <= np.nanmax(fris_rpm[valid]) <= GYRO_SAT_MAX_RPM:
        unsat = valid & ~((fris_rpm >= GYRO_SAT_DETECT_RPM) & (bldc_rpm > GYRO_CLIP_RPM))
    else:
        unsat = valid

    n_pts = int(np.sum(unsat))
    if n_pts == 0:
        return None, 0
    rmse = float(np.sqrt(np.mean((fris_rpm[unsat] - bldc_rpm[unsat]) ** 2)))
    return rmse, n_pts


def create_comparison_plot(
    bldc: BldcData,
    merged_df: pd.DataFrame,
    alignment: AlignmentResult,
    *,
    show_plot: bool,
    plot_out: Path | None,
) -> None:
    """Render and optionally save/display a 2-panel BLDC vs. Frisbee comparison plot."""
    import matplotlib

    if not show_plot:
        matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    t0_ms = float(merged_df["aligned_pc_epoch_ms"].iloc[0])
    t_fris_s = merged_df["sync_elapsed_s"].to_numpy(dtype=float)
    fris_end_s = float(t_fris_s[-1])

    tel_t_s = (bldc.telemetry_df["bldc_epoch_ms"].to_numpy(dtype=float) - t0_ms) / 1000.0
    tel_in_win = (tel_t_s >= -0.5) & (tel_t_s <= fris_end_s + 0.5)

    fig, (ax1, ax2) = plt.subplots(2, 1, figsize=(12, 7), sharex=True, gridspec_kw={"height_ratios": [2.2, 1.0]})

    # Top panel: RPM signals
    if not bldc.ir_pulse_df.empty:
        ir_t_s = (bldc.ir_pulse_df["bldc_epoch_ms"].to_numpy(dtype=float) - t0_ms) / 1000.0
        ir_in_win = (ir_t_s >= -0.5) & (ir_t_s <= fris_end_s + 0.5)
        if np.any(ir_in_win):
            ax1.scatter(
                ir_t_s[ir_in_win],
                bldc.ir_pulse_df["instant_rpm"].to_numpy(dtype=float)[ir_in_win],
                s=8,
                alpha=0.25,
                color="#7f8c8d",
                label="BLDC IR Instant RPM",
            )

    if np.any(tel_in_win):
        ax1.plot(
            tel_t_s[tel_in_win],
            bldc.telemetry_df["measured_rpm"].to_numpy(dtype=float)[tel_in_win],
            color="#1f77b4",
            linewidth=2.0,
            label="BLDC Measured RPM",
        )
        ax1.step(
            tel_t_s[tel_in_win],
            bldc.telemetry_df["target_rpm"].to_numpy(dtype=float)[tel_in_win],
            where="post",
            color="#ff7f0e",
            linestyle="--",
            linewidth=1.4,
            label="BLDC Target RPM",
        )

    ax1.plot(
        t_fris_s,
        merged_df["frisbee_gyro_rpm"].to_numpy(dtype=float),
        color="#2ca02c",
        linewidth=1.3,
        alpha=0.85,
        label="Frisbee |gz| / 6 (RPM)",
    )

    max_rpm = max(
        float(np.nanmax(merged_df["frisbee_gyro_rpm"])),
        float(np.nanmax(merged_df["bldc_measured_rpm"])) if np.any(np.isfinite(merged_df["bldc_measured_rpm"])) else 0.0,
    )
    if max_rpm > 600.0:
        ax1.axhline(
            GYRO_CLIP_RPM,
            color="#d62728",
            linestyle=":",
            linewidth=1.2,
            label=f"Gyro Clipping Limit ({GYRO_CLIP_RPM:.1f} RPM)",
        )

    # Mark BLDC command events inside plot window
    if not bldc.command_df.empty:
        cmd_t_s = (bldc.command_df["bldc_epoch_ms"].to_numpy(dtype=float) - t0_ms) / 1000.0
        cmd_notes = bldc.command_df["note"].fillna("").astype(str).tolist()
        ymax = max(100.0, max_rpm * 1.05)
        for ct, note in zip(cmd_t_s, cmd_notes):
            if 0.0 <= ct <= fris_end_s:
                ax1.axvline(ct, color="#9467bd", linestyle="-.", alpha=0.45, linewidth=1.0)
                if note:
                    ax1.text(ct, ymax * 0.96, f" {note}", color="#6a3d9a", fontsize=8, va="top")

    r_str = f"{alignment.pearson_r:.4f}" if alignment.pearson_r is not None else "N/A"
    ax1.set_title(
        f"BLDC vs. Frisbee Sync ({alignment.method}/{alignment.signal_mode}) | "
        f"offset = {alignment.offset_ms:+.1f} ms | r = {r_str}"
    )
    ax1.set_ylabel("Spin Rate (RPM)")
    ax1.grid(True, alpha=0.3)
    ax1.legend(loc="upper right", fontsize=8)

    # Bottom panel: RPM error (gyro mode) or in-plane centripetal accel (accel mode)
    if alignment.signal_mode == "accel" and ("ax_mps2" in merged_df.columns and "ay_mps2" in merged_df.columns):
        a_xy = np.hypot(
            pd.to_numeric(merged_df["ax_mps2"], errors="coerce").to_numpy(dtype=float),
            pd.to_numeric(merged_df["ay_mps2"], errors="coerce").to_numpy(dtype=float),
        )
        ax2.plot(t_fris_s, a_xy, color="#8c564b", linewidth=1.2, label="In-Plane Accel sqrt(ax^2 + ay^2)")
        ax2.set_ylabel("a_xy (m/s^2)")
    else:
        err = merged_df["rpm_error_gyro_minus_bldc"].to_numpy(dtype=float)
        ax2.plot(t_fris_s, err, color="#d62728", linewidth=1.1, label="Frisbee Gyro - BLDC Measured (RPM)")
        ax2.axhline(0.0, color="black", linewidth=0.8, alpha=0.5)
        ax2.set_ylabel("RPM Error")

    ax2.set_xlabel("Synchronized Time (s)")
    ax2.grid(True, alpha=0.3)
    ax2.legend(loc="upper right", fontsize=8)

    fig.tight_layout()
    if plot_out is not None:
        plot_out.parent.mkdir(parents=True, exist_ok=True)
        fig.savefig(plot_out, dpi=150)
    if show_plot:
        plt.show()
    plt.close(fig)


def build_arg_parser() -> argparse.ArgumentParser:
    """Create the CLI argument parser."""
    parser = argparse.ArgumentParser(
        description=(
            "Automatically align a BLDC serial logger CSV with a QT Py ESP32 Frisbee CSV "
            "and export a single combined CSV."
        )
    )
    parser.add_argument("bldc_csv", type=Path, help="Path to BLDC CSV (bldc_rpm_log_*.csv).")
    parser.add_argument("frisbee_csv", type=Path, help="Path to Frisbee CSV (smart_frisbee_raw_flight_*.csv).")
    parser.add_argument(
        "-o",
        "--output",
        type=Path,
        default=None,
        help="Output merged CSV path (default: <frisbee_dir>/<frisbee_stem>_synced_bldc.csv).",
    )
    parser.add_argument(
        "--method",
        choices=("xcorr", "spinup", "manual"),
        default="xcorr",
        help="Offset estimation method (default: xcorr).",
    )
    parser.add_argument(
        "--signal",
        choices=("gyro", "accel"),
        default="gyro",
        help="Frisbee signal used for alignment (default: gyro).",
    )
    parser.add_argument(
        "--offset-ms",
        type=float,
        default=None,
        help="Explicit offset (t_bldc_epoch_ms - t_frisbee_ms). Automatically uses manual mode.",
    )
    parser.add_argument(
        "--spinup-rpm",
        type=float,
        default=50.0,
        help="RPM threshold for --method spinup (default: 50.0).",
    )
    parser.add_argument(
        "--tolerance-ms",
        type=float,
        default=1000.0,
        help="Max gap/edge tolerance in ms when mapping BLDC telemetry (default: 1000.0).",
    )
    parser.add_argument(
        "--plot",
        action="store_true",
        help="Show an interactive 2-panel comparison plot.",
    )
    parser.add_argument(
        "--plot-out",
        type=Path,
        default=None,
        help="Save the 2-panel comparison plot to a PNG file.",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)

    method = "manual" if args.offset_ms is not None and args.method != "manual" else args.method

    bldc = load_bldc_csv(args.bldc_csv)
    frisbee_df = load_frisbee_csv(args.frisbee_csv)

    alignment = estimate_offset(
        bldc,
        frisbee_df,
        method=method,
        signal_mode=args.signal,
        manual_offset_ms=args.offset_ms,
        spinup_rpm=args.spinup_rpm,
    )

    merged_df = merge_datasets(bldc, frisbee_df, alignment, tolerance_ms=args.tolerance_ms)

    output_path = args.output or (args.frisbee_csv.parent / f"{args.frisbee_csv.stem}_synced_bldc.csv")
    output_path.parent.mkdir(parents=True, exist_ok=True)
    merged_df.to_csv(output_path, index=False)

    unsat_rmse, unsat_count = compute_unsaturated_gyro_rmse(merged_df)

    print("=" * 68)
    print("  BLDC <-> Frisbee Synchronization Summary")
    print("=" * 68)
    print(f"BLDC CSV        : {args.bldc_csv}")
    print(f"Frisbee CSV     : {args.frisbee_csv}")
    print(f"Method / Signal : {alignment.method} / {alignment.signal_mode}")
    print(f"Detected Offset : {alignment.offset_ms:+.3f} ms (aligned_epoch_ms = timestamp_ms + offset)")
    print(f"Overlap         : {alignment.overlap_ms / 1000.0:.2f} s")
    print(f"Pearson r       : {alignment.pearson_r:.4f}" if alignment.pearson_r is not None else "Pearson r       : N/A")
    if alignment.gyro_clipped:
        print(f"Gyro Saturation : Clipping detected (>={GYRO_SAT_DETECT_RPM:.0f} RPM); BLDC template clipped at {GYRO_CLIP_RPM:.1f} RPM for xcorr")
    if unsat_rmse is not None:
        print(f"Unsat RPM RMSE  : {unsat_rmse:.2f} RPM ({unsat_count} samples)")
    print(f"Merged CSV      : {output_path.resolve()} ({len(merged_df)} rows)")

    if args.plot or args.plot_out is not None:
        create_comparison_plot(
            bldc,
            merged_df,
            alignment,
            show_plot=args.plot,
            plot_out=args.plot_out,
        )
        if args.plot_out is not None:
            print(f"Comparison Plot : {args.plot_out.resolve()}")
    print("=" * 68)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
