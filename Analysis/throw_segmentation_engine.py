"""Signal processing and throw segmentation engine for Smart-Frisbee telemetry.

Provides two-stage accelerometer gravity removal and filtering (via
``accel_fusion_dsp``), gyroscope z-axis preprocessing, O(N) monotonic-deque
sliding-window extrema computation, and a causal release/landing throw
segmentation state machine.
"""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass, replace
from pathlib import Path
import sys

import numpy as np
import pandas as pd

_ACCEL_DIR = Path(__file__).resolve().parent / "Accelerometer"
if str(_ACCEL_DIR) not in sys.path:
    sys.path.insert(0, str(_ACCEL_DIR))

from accel_fusion_dsp import (  # noqa: E402
    ACCEL_UNIT_G,
    ACCEL_UNIT_MPS2,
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
    apply_equiripple_lpf,
    compute_fusion_filter_pipeline,
    discover_accel_csvs,
    has_accel_columns,
    resolve_target,
)

ACCEL_AXIS_OPTIONS: tuple[str, ...] = ("ax", "ay", "az", "amag")
ACCEL_AXIS_LABELS: dict[str, str] = {
    "ax": "ax (m/s²)",
    "ay": "ay (m/s²)",
    "az": "az (m/s²)",
    "amag": "|a| mag (m/s²)",
}


def default_fusion_params() -> FusionFilterParams:
    """Return the default 9-DoF Kalman + Cascaded Median/Equiripple FIR config."""
    return FusionFilterParams(
        accel_unit=ACCEL_UNIT_MPS2,
        stage1_enabled=True,
        fusion_method="kalman",
        comp_alpha=0.98,
        kalman_q_gyro=0.01,
        kalman_r_accel=0.05,
        kalman_r_mag=0.1,
        gate_min_g=0.75,
        gate_max_g=1.25,
        stage2_enabled=True,
        filter_method="cascaded",
        median_window=9,
        cascade_median_window=11,
        fir_cutoff_hz=50.0,
        fir_numtaps=101,
        fir_zero_phase=True,
    )


DEFAULT_FUSION_PARAMS: FusionFilterParams = default_fusion_params()


@dataclass(frozen=True)
class GyroPreprocessParams:
    """Parameters governing z-axis gyroscope bias removal and low-pass filtering."""

    bias_removal_enabled: bool = False
    bias_samples: int = 50
    lowpass_enabled: bool = False
    lowpass_cutoff_hz: float = 30.0
    lowpass_numtaps: int = 51


@dataclass(frozen=True)
class ThrowSegmentationParams:
    """Parameters governing sliding-window extrema and throw segmentation."""

    accel_axis: str = "ax"
    window_s: float = 0.2
    release_diff_thresh: float = 18.0
    release_gyro_delay_s: float = 0.1
    release_rpm_thresh: float = 100.0
    min_release_rpm_hold_s: float = 0.2
    landing_diff_thresh: float = 35.0
    landing_gyro_delay_s: float = 0.5
    landing_rpm_thresh: float = 100.0
    max_throw_duration_s: float = 10.0
    exit_rpm_interrupt_thresh: float = 40.0
    post_release_cooldown_s: float = 0.2
    post_landing_cooldown_s: float = 0.5


@dataclass(frozen=True)
class SegmentedThrow:
    """Metadata and summary metrics for a single segmented throw."""

    throw_index: int
    release_idx: int
    release_s: float
    landing_idx: int
    landing_s: float
    duration_s: float
    release_win_diff: float
    release_check_rpm: float
    landing_win_diff: float | None
    landing_check_rpm: float | None
    peak_rpm: float
    peak_abs_accel: float
    is_closed: bool
    close_reason: str = "landing"


@dataclass
class ThrowSegmentationResult:
    """Full output of the fusion, gyro preprocessing, and segmentation pipeline."""

    fusion: FusionFilterResult
    t_s: np.ndarray
    fs_hz: float
    has_gyro: bool
    gz_raw_dps: np.ndarray
    gz_proc_dps: np.ndarray
    gyro_rpm: np.ndarray
    gyro_signed_rpm: np.ndarray
    gyro_bias_applied: bool
    gyro_bias_dps: float
    gyro_lpf_applied: bool
    selected_axis: str
    accel_signal_mps2: np.ndarray
    win_diff_mps2: np.ndarray
    win_argmax: np.ndarray
    win_argmin: np.ndarray
    throws: list[SegmentedThrow]


def _sanitize_signal(arr: np.ndarray) -> np.ndarray:
    """Interpolate non-finite samples so filtering and extrema remain finite."""
    arr_f = np.asarray(arr, dtype=float)
    if arr_f.size == 0:
        return arr_f.copy()
    valid = np.isfinite(arr_f)
    if np.all(valid):
        return arr_f.copy()
    if not np.any(valid):
        return np.zeros_like(arr_f, dtype=float)
    return np.interp(
        np.arange(len(arr_f), dtype=float),
        np.flatnonzero(valid),
        arr_f[valid],
    )


def _nearest_idx_at_time(t_s: np.ndarray, target_t: float) -> int:
    """Return index in ``t_s`` closest to ``target_t`` via binary search."""
    n = len(t_s)
    if n == 0:
        return 0
    idx = int(np.searchsorted(t_s, target_t, side="left"))
    if idx <= 0:
        return 0
    if idx >= n:
        return n - 1
    if abs(float(t_s[idx]) - target_t) < abs(target_t - float(t_s[idx - 1])):
        return idx
    return idx - 1


def compute_sliding_window_extrema(
    t_s: np.ndarray,
    signal: np.ndarray,
    window_s: float,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Compute forward variable-time sliding-window peak-to-peak extrema in O(N) time.

    For each start index ``i``, the window covers ``[i, j]`` where ``j`` is the
    largest index with ``t_s[j] <= t_s[i] + window_s`` (clamped to ``[i, n - 1]``).
    Returns ``(win_diff, win_argmax, win_argmin)``.
    """
    t_arr = np.asarray(t_s, dtype=float)
    sig = _sanitize_signal(signal)
    n = len(t_arr)
    if n != len(sig):
        raise ValueError(f"t_s length ({n}) must match signal length ({len(sig)}).")

    if n == 0:
        return (
            np.array([], dtype=float),
            np.array([], dtype=np.intp),
            np.array([], dtype=np.intp),
        )

    win_s = max(0.0, float(window_s))
    j_arr = np.searchsorted(t_arr, t_arr + win_s, side="right") - 1

    win_diff = np.empty(n, dtype=float)
    win_argmax = np.empty(n, dtype=np.intp)
    win_argmin = np.empty(n, dtype=np.intp)

    # Strict '<' / '>' preserves earliest index on ties, matching np.argmax/np.argmin.
    max_dq: deque[int] = deque()
    min_dq: deque[int] = deque()
    right = 0

    for i in range(n):
        j = min(n - 1, max(i, int(j_arr[i])))
        while right <= j:
            val = float(sig[right])
            while max_dq and sig[max_dq[-1]] < val:
                max_dq.pop()
            max_dq.append(right)
            while min_dq and sig[min_dq[-1]] > val:
                min_dq.pop()
            min_dq.append(right)
            right += 1

        while max_dq and max_dq[0] < i:
            max_dq.popleft()
        while min_dq and min_dq[0] < i:
            min_dq.popleft()

        idx_max = max_dq[0]
        idx_min = min_dq[0]
        win_argmax[i] = idx_max
        win_argmin[i] = idx_min
        win_diff[i] = float(sig[idx_max] - sig[idx_min])

    return win_diff, win_argmax, win_argmin


def segment_throws(
    t_s: np.ndarray,
    accel_signal: np.ndarray,
    gyro_rpm: np.ndarray,
    params: ThrowSegmentationParams,
) -> tuple[list[SegmentedThrow], np.ndarray, np.ndarray, np.ndarray]:
    """Segment throws using sliding-window accel extrema and delayed gyro RPM checks.

    Returns ``(throws, win_diff, win_argmax, win_argmin)``.
    """
    t_arr = np.asarray(t_s, dtype=float)
    accel_sig = _sanitize_signal(accel_signal)
    rpm_sig = _sanitize_signal(gyro_rpm)
    n = len(t_arr)
    if len(accel_sig) != n or len(rpm_sig) != n:
        raise ValueError("t_s, accel_signal, and gyro_rpm must have the same length.")

    win_diff, win_argmax, win_argmin = compute_sliding_window_extrema(
        t_arr, accel_sig, params.window_s
    )
    if n < 2:
        return [], win_diff, win_argmax, win_argmin

    throws: list[SegmentedThrow] = []
    state = "IDLE"
    release_idx = 0
    release_s = 0.0
    release_rpm_check_idx = 0
    release_win_diff = 0.0
    release_check_rpm = 0.0
    t_end = float(t_arr[-1])

    i = 0
    while i < n:
        if state == "IDLE":
            if win_diff[i] > params.release_diff_thresh:
                max_idx = int(win_argmax[i])
                t_max = float(t_arr[max_idx])
                t_check = t_max + params.release_gyro_delay_s
                if t_check <= t_end:
                    k = _nearest_idx_at_time(t_arr, t_check)
                    if rpm_sig[k] > params.release_rpm_thresh:
                        if params.min_release_rpm_hold_s > 0.0:
                            start_above = k
                            while (
                                start_above > max_idx
                                and rpm_sig[start_above - 1] > params.release_rpm_thresh
                            ):
                                start_above -= 1
                            end_above = k
                            while (
                                end_above + 1 < n
                                and (float(t_arr[end_above]) - float(t_arr[start_above]))
                                < params.min_release_rpm_hold_s
                                and rpm_sig[end_above + 1] > params.release_rpm_thresh
                            ):
                                end_above += 1
                            if (
                                float(t_arr[end_above]) - float(t_arr[start_above])
                            ) < params.min_release_rpm_hold_s:
                                i += 1
                                continue

                        state = "RECORDING_THROW"
                        release_idx = max_idx
                        release_s = t_max
                        release_rpm_check_idx = k
                        release_win_diff = float(win_diff[i])
                        release_check_rpm = float(rpm_sig[k])
                        cooldown_idx = int(
                            np.searchsorted(
                                t_arr, release_s + params.post_release_cooldown_s, side="left"
                            )
                        )
                        i = max(i + 1, release_idx + 1, cooldown_idx)
                        continue
            i += 1
        else:
            if (
                params.max_throw_duration_s > 0.0
                and (float(t_arr[i]) - release_s) > params.max_throw_duration_s
            ):
                state = "IDLE"
                continue

            if win_diff[i] > params.landing_diff_thresh:
                min_idx = int(win_argmin[i])
                max_idx = int(win_argmax[i])
                t_min = float(t_arr[min_idx])
                t_check = min(t_min + params.landing_gyro_delay_s, t_end)
                k = _nearest_idx_at_time(t_arr, t_check)
                if rpm_sig[k] < params.landing_rpm_thresh:
                    landing_idx = (
                        max(release_idx + 1, max_idx)
                        if max_idx <= release_idx
                        else max_idx
                    )
                    landing_s = float(t_arr[landing_idx])
                    duration_s = landing_s - release_s
                    if (
                        params.max_throw_duration_s <= 0.0
                        or duration_s <= params.max_throw_duration_s
                    ):
                        seg_slice = slice(release_idx, landing_idx + 1)
                        throws.append(
                            SegmentedThrow(
                                throw_index=len(throws) + 1,
                                release_idx=release_idx,
                                release_s=release_s,
                                landing_idx=landing_idx,
                                landing_s=landing_s,
                                duration_s=duration_s,
                                release_win_diff=release_win_diff,
                                release_check_rpm=release_check_rpm,
                                landing_win_diff=float(win_diff[i]),
                                landing_check_rpm=float(rpm_sig[k]),
                                peak_rpm=float(np.max(rpm_sig[seg_slice])),
                                peak_abs_accel=float(np.max(np.abs(accel_sig[seg_slice]))),
                                is_closed=True,
                                close_reason="landing",
                            )
                        )
                    state = "IDLE"
                    cooldown_idx = int(
                        np.searchsorted(
                            t_arr, landing_s + params.post_landing_cooldown_s, side="left"
                        )
                    )
                    i = max(i + 1, landing_idx + 1, cooldown_idx)
                    continue

            if (
                params.exit_rpm_interrupt_thresh > 0.0
                and i > release_rpm_check_idx
                and rpm_sig[i] < params.exit_rpm_interrupt_thresh
            ):
                landing_idx = max(release_idx + 1, i)
                landing_s = float(t_arr[landing_idx])
                duration_s = landing_s - release_s
                if (
                    params.max_throw_duration_s <= 0.0
                    or duration_s <= params.max_throw_duration_s
                ):
                    seg_slice = slice(release_idx, landing_idx + 1)
                    throws.append(
                        SegmentedThrow(
                            throw_index=len(throws) + 1,
                            release_idx=release_idx,
                            release_s=release_s,
                            landing_idx=landing_idx,
                            landing_s=landing_s,
                            duration_s=duration_s,
                            release_win_diff=release_win_diff,
                            release_check_rpm=release_check_rpm,
                            landing_win_diff=float(win_diff[landing_idx]),
                            landing_check_rpm=float(rpm_sig[landing_idx]),
                            peak_rpm=float(np.max(rpm_sig[seg_slice])),
                            peak_abs_accel=float(np.max(np.abs(accel_sig[seg_slice]))),
                            is_closed=True,
                            close_reason="rpm_interrupt",
                        )
                    )
                state = "IDLE"
                cooldown_idx = int(
                    np.searchsorted(
                        t_arr, landing_s + params.post_landing_cooldown_s, side="left"
                    )
                )
                i = max(i + 1, landing_idx + 1, cooldown_idx)
                continue

            i += 1

    if state == "RECORDING_THROW":
        duration_s = t_end - release_s
        if (
            params.max_throw_duration_s <= 0.0
            or duration_s <= params.max_throw_duration_s
        ):
            landing_idx = n - 1
            landing_s = t_end
            seg_slice = slice(release_idx, landing_idx + 1)
            throws.append(
                SegmentedThrow(
                    throw_index=len(throws) + 1,
                    release_idx=release_idx,
                    release_s=release_s,
                    landing_idx=landing_idx,
                    landing_s=landing_s,
                    duration_s=duration_s,
                    release_win_diff=release_win_diff,
                    release_check_rpm=release_check_rpm,
                    landing_win_diff=None,
                    landing_check_rpm=None,
                    peak_rpm=float(np.max(rpm_sig[seg_slice])),
                    peak_abs_accel=float(np.max(np.abs(accel_sig[seg_slice]))),
                    is_closed=False,
                    close_reason="unclosed",
                )
            )

    return throws, win_diff, win_argmax, win_argmin


def _select_accel_axis(fusion: FusionFilterResult, accel_axis: str) -> tuple[str, np.ndarray]:
    """Select the Stage 2 canonical m/s² signal corresponding to ``accel_axis``."""
    axis = accel_axis.strip().lower()
    if axis == "ax":
        return axis, fusion.stage2_mps2[0]
    if axis == "ay":
        return axis, fusion.stage2_mps2[1]
    if axis == "az":
        return axis, fusion.stage2_mps2[2]
    if axis == "amag":
        return axis, fusion.stage2_mag_mps2
    raise ValueError(
        f"Unsupported accel_axis {accel_axis!r}; expected one of {ACCEL_AXIS_OPTIONS}."
    )


def run_throw_segmentation_pipeline(
    df: pd.DataFrame,
    fusion_params: FusionFilterParams | None = None,
    gyro_params: GyroPreprocessParams | None = None,
    seg_params: ThrowSegmentationParams | None = None,
) -> ThrowSegmentationResult:
    """Run fusion filtering, gyro preprocessing, and throw segmentation on ``df``."""
    eff_fusion_params = (
        default_fusion_params()
        if fusion_params is None
        else replace(fusion_params, accel_unit=ACCEL_UNIT_MPS2)
    )
    eff_gyro_params = GyroPreprocessParams() if gyro_params is None else gyro_params
    eff_seg_params = ThrowSegmentationParams() if seg_params is None else seg_params

    fusion = compute_fusion_filter_pipeline(df, eff_fusion_params)
    t_s = fusion.t_s
    fs_hz = fusion.fs_hz
    n = len(t_s)

    selected_axis, accel_signal_mps2 = _select_accel_axis(fusion, eff_seg_params.accel_axis)

    has_gyro = False
    gz_raw_dps = np.zeros(n, dtype=float)
    gz_proc_dps = np.zeros(n, dtype=float)
    gyro_rpm = np.zeros(n, dtype=float)
    gyro_signed_rpm = np.zeros(n, dtype=float)
    gyro_bias_applied = False
    gyro_bias_dps = 0.0
    gyro_lpf_applied = False

    if n > 0 and "gz_dps" in df.columns:
        valid_ts_mask = pd.to_numeric(df["timestamp_ms"], errors="coerce").notna()
        gz_candidate = pd.to_numeric(
            df.loc[valid_ts_mask, "gz_dps"], errors="coerce"
        ).to_numpy(dtype=float)
        if len(gz_candidate) == n and np.any(np.isfinite(gz_candidate)):
            has_gyro = True
            gz_raw_dps = gz_candidate
            gz_proc_dps = _sanitize_signal(gz_raw_dps)

            if eff_gyro_params.bias_removal_enabled:
                k = min(max(1, int(eff_gyro_params.bias_samples)), n)
                gyro_bias_dps = float(np.median(gz_proc_dps[:k]))
                gz_proc_dps = gz_proc_dps - gyro_bias_dps
                gyro_bias_applied = True

            if eff_gyro_params.lowpass_enabled and eff_gyro_params.lowpass_cutoff_hz > 0.0:
                gz_filtered, ok, _ = apply_equiripple_lpf(
                    gz_proc_dps,
                    fs_hz,
                    float(eff_gyro_params.lowpass_cutoff_hz),
                    numtaps=int(eff_gyro_params.lowpass_numtaps),
                    zero_phase=True,
                )
                if ok:
                    gz_proc_dps = gz_filtered
                    gyro_lpf_applied = True

            gyro_rpm = np.abs(gz_proc_dps) / 6.0
            gyro_signed_rpm = gz_proc_dps / 6.0

    if not has_gyro or n < 2:
        win_diff_mps2, win_argmax, win_argmin = compute_sliding_window_extrema(
            t_s, accel_signal_mps2, eff_seg_params.window_s
        )
        throws: list[SegmentedThrow] = []
    else:
        throws, win_diff_mps2, win_argmax, win_argmin = segment_throws(
            t_s, accel_signal_mps2, gyro_rpm, eff_seg_params
        )

    return ThrowSegmentationResult(
        fusion=fusion,
        t_s=t_s,
        fs_hz=fs_hz,
        has_gyro=has_gyro,
        gz_raw_dps=gz_raw_dps,
        gz_proc_dps=gz_proc_dps,
        gyro_rpm=gyro_rpm,
        gyro_signed_rpm=gyro_signed_rpm,
        gyro_bias_applied=gyro_bias_applied,
        gyro_bias_dps=gyro_bias_dps,
        gyro_lpf_applied=gyro_lpf_applied,
        selected_axis=selected_axis,
        accel_signal_mps2=accel_signal_mps2,
        win_diff_mps2=win_diff_mps2,
        win_argmax=win_argmax,
        win_argmin=win_argmin,
        throws=throws,
    )
