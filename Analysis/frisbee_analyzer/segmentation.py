"""Automatic throw burst segmentation and phase labeling for Smart Frisbee CSVs."""

from __future__ import annotations

import re
from dataclasses import dataclass

import numpy as np
import pandas as pd

PHASE_ORDER: tuple[str, ...] = (
    "Pre-Throw",
    "Wind-up",
    "Flight",
    "Impact",
    "Rest",
)


@dataclass
class SegmentationConfig:
    """Parameters governing automatic multi-throw detection and phase segmentation."""

    spin_burst_thresh_dps: float = 400.0
    min_peak_spin_dps: float = 600.0
    min_burst_duration_s: float = 0.15
    merge_gap_s: float = 0.25
    pad_pre_s: float = 0.50
    pad_post_s: float = 0.50
    windup_spin_thresh_dps: float = 100.0
    active_accel_dev_mps2: float = 12.0
    active_gyro_dps: float = 300.0
    min_throw_accel_dev_mps2: float = 4.0
    gap_bridge_s: float = 0.45


@dataclass
class ThrowSegment:
    """Detected individual throw boundaries and phase timestamps in parent recording."""

    throw_id: str
    source_file: str
    throw_index: int
    start_idx: int
    end_idx: int
    windup_start_s: float
    release_s: float
    impact_s: float
    rest_start_s: float
    phases_valid: bool

    @property
    def flight_duration_s(self) -> float:
        return max(0.0, self.impact_s - self.release_s)

    @property
    def windup_duration_s(self) -> float:
        return max(0.0, self.release_s - self.windup_start_s)


def _short_file_prefix(source_name: str) -> str:
    """Extract a concise identifier like 'flight_05' from a CSV filename."""
    match = re.search(r"(flight_\d+)", source_name, flags=re.IGNORECASE)
    if match:
        return match.group(1).lower()
    stem = source_name.rsplit(".", 1)[0]
    return re.sub(r"[^A-Za-z0-9_-]+", "_", stem)[:24]


def detect_throws(
    df: pd.DataFrame,
    config: SegmentationConfig | None = None,
) -> list[ThrowSegment]:
    """Detect and segment individual throws inside a raw telemetry recording."""
    if config is None:
        config = SegmentationConfig()

    if df.empty or len(df) < 5:
        return []

    t_s = df["t_s"].to_numpy(dtype=float)
    spin = df["spin_dps"].to_numpy(dtype=float)
    spin_abs = df["spin_abs_dps"].to_numpy(dtype=float)
    a_mag = df["a_lin_mag"].to_numpy(dtype=float)
    n = len(df)

    # Stage 1: Per-sample OR activity mask (linear accel OR spin)
    above = (a_mag > config.active_accel_dev_mps2) | (spin_abs > config.active_gyro_dps)
    edges = np.diff(above.astype(int), prepend=0, append=0)
    raw_starts = np.where(edges == 1)[0]
    raw_ends = np.where(edges == -1)[0] - 1  # inclusive index

    if len(raw_starts) == 0:
        return []

    # Bridge inactive gaps shorter than max(gap_bridge_s, merge_gap_s)
    bridge_gap_s = max(config.gap_bridge_s, config.merge_gap_s)
    merged: list[tuple[int, int]] = [(int(raw_starts[0]), int(raw_ends[0]))]
    for s, e in zip(raw_starts[1:], raw_ends[1:]):
        prev_s, prev_e = merged[-1]
        if (t_s[int(s)] - t_s[prev_e]) < bridge_gap_s:
            merged[-1] = (prev_s, int(e))
        else:
            merged.append((int(s), int(e)))

    # Stage 2: Per-episode AND throw confirmation (duration, peak accel, AND peak spin)
    cores: list[tuple[int, int]] = []
    for s, e in merged:
        dur = float(t_s[e] - t_s[s])
        pk_accel = float(np.max(a_mag[s : e + 1]))
        pk_spin = float(np.max(spin_abs[s : e + 1]))
        if (
            dur >= config.min_burst_duration_s
            and pk_accel >= config.min_throw_accel_dev_mps2
            and pk_spin >= config.min_peak_spin_dps
        ):
            cores.append((s, e))

    if not cores:
        return []

    source_file = str(df.attrs.get("source_name", "recording.csv"))
    prefix = _short_file_prefix(source_file)

    # First pass: compute phase landmark indices for each core
    landmarks: list[dict[str, int | bool]] = []
    for core_start, core_end in cores:
        # 4a. Wind-up start: walk backward up to 0.6 s from core_start
        max_lookback_t = t_s[core_start] - 0.60
        core_sign = 1.0 if spin[int(core_start + np.argmax(spin_abs[core_start : core_end + 1]))] >= 0 else -1.0
        windup_idx = core_start
        for idx in range(core_start - 1, -1, -1):
            if t_s[idx] < max_lookback_t:
                break
            # Stop if spin drops below windup threshold
            if spin_abs[idx] < config.windup_spin_thresh_dps:
                windup_idx = idx
                break
            # Stop on clear sign reversal relative to throw spin
            if spin[idx] * core_sign < -30.0:
                windup_idx = min(core_start, idx + 1)
                break
            # Stop at local minimum if spin starts climbing back up earlier
            if idx > 0 and spin_abs[idx] <= spin_abs[idx - 1] and spin_abs[idx] < spin_abs[idx + 1]:
                windup_idx = idx
                break
            windup_idx = idx

        # 4b. Release: first index in [core_start, core_end] reaching >= 92% of core peak
        core_peak_spin = float(np.max(spin_abs[core_start : core_end + 1]))
        rel_candidates = np.where(spin_abs[core_start : core_end + 1] >= 0.92 * core_peak_spin)[0]
        if len(rel_candidates) > 0:
            release_idx = core_start + int(rel_candidates[0])
        else:
            dspin = np.gradient(spin_abs[core_start : core_end + 1], t_s[core_start : core_end + 1])
            release_idx = core_start + int(np.argmax(dspin))
        release_idx = max(windup_idx, min(release_idx, core_end))

        # 4c. Impact: snap to the peak |a_lin| sample in the landing/impact window
        search_start = max(release_idx + 1, core_start + int(0.60 * (core_end - core_start)))
        search_end = min(n - 1, int(np.searchsorted(t_s, t_s[core_end] + 0.15, side="right")) - 1)

        impact_idx: int | None = None
        if search_start <= search_end:
            impact_idx = search_start + int(np.argmax(a_mag[search_start : search_end + 1]))

        if impact_idx is None:
            impact_idx = core_end

        phases_valid = True
        if impact_idx <= release_idx:
            impact_idx = min(n - 1, max(release_idx + 1, core_end))
            phases_valid = impact_idx > release_idx

        # 4d. Rest start: walk forward up to 0.5 s from impact until spin < windup_spin_thresh_dps
        max_lookfwd_t = t_s[impact_idx] + 0.50
        rest_idx = min(n - 1, core_end)
        for idx in range(impact_idx, n):
            if t_s[idx] > max_lookfwd_t:
                rest_idx = idx
                break
            if spin_abs[idx] < config.windup_spin_thresh_dps:
                rest_idx = idx
                break
            rest_idx = idx

        rest_idx = max(impact_idx, rest_idx)

        landmarks.append(
            {
                "windup_idx": windup_idx,
                "release_idx": release_idx,
                "impact_idx": impact_idx,
                "rest_idx": rest_idx,
                "phases_valid": phases_valid,
            }
        )

    # Second pass: compute non-overlapping padded slices
    segments: list[ThrowSegment] = []
    num_throws = len(landmarks)
    for i, lm in enumerate(landmarks):
        w_idx = int(lm["windup_idx"])
        r_idx = int(lm["release_idx"])
        imp_idx = int(lm["impact_idx"])
        rst_idx = int(lm["rest_idx"])

        desired_start = int(np.searchsorted(t_s, t_s[w_idx] - config.pad_pre_s, side="left"))
        desired_end = int(np.searchsorted(t_s, t_s[rst_idx] + config.pad_post_s, side="right")) - 1

        if i > 0:
            prev_rst = int(landmarks[i - 1]["rest_idx"])
            midpoint_left = (prev_rst + w_idx) // 2
            desired_start = max(desired_start, midpoint_left)
        if i < num_throws - 1:
            next_w = int(landmarks[i + 1]["windup_idx"])
            midpoint_right = (rst_idx + next_w) // 2
            desired_end = min(desired_end, midpoint_right)

        start_idx = max(0, min(desired_start, w_idx))
        end_idx = min(n - 1, max(desired_end, rst_idx))
        if end_idx <= start_idx:
            start_idx = max(0, w_idx)
            end_idx = min(n - 1, rst_idx)

        segments.append(
            ThrowSegment(
                throw_id=f"{prefix}_T{i + 1:02d}",
                source_file=source_file,
                throw_index=i + 1,
                start_idx=start_idx,
                end_idx=end_idx,
                windup_start_s=float(t_s[w_idx]),
                release_s=float(t_s[r_idx]),
                impact_s=float(t_s[imp_idx]),
                rest_start_s=float(t_s[rst_idx]),
                phases_valid=bool(lm["phases_valid"]),
            )
        )

    return segments


def slice_throw(
    df: pd.DataFrame,
    seg: ThrowSegment,
    trim_rel_range: tuple[float, float] | None = None,
) -> pd.DataFrame:
    """Slice a throw window from df, add relative timing and categorical phase labels."""
    sliced = df.iloc[seg.start_idx : seg.end_idx + 1].copy().reset_index(drop=True)
    sliced["t_rel_s"] = sliced["t_s"] - seg.release_s

    if trim_rel_range is not None:
        t_min, t_max = trim_rel_range
        trimmed = sliced[(sliced["t_rel_s"] >= t_min) & (sliced["t_rel_s"] <= t_max)]
        if len(trimmed) >= 3:
            sliced = trimmed.reset_index(drop=True)

    sliced["t_throw_s"] = sliced["t_s"] - float(sliced["t_s"].iloc[0])

    t_vals = sliced["t_s"].to_numpy(dtype=float)
    conditions = [
        t_vals < seg.windup_start_s,
        (t_vals >= seg.windup_start_s) & (t_vals < seg.release_s),
        (t_vals >= seg.release_s) & (t_vals < seg.impact_s),
        (t_vals >= seg.impact_s) & (t_vals < seg.rest_start_s),
        t_vals >= seg.rest_start_s,
    ]
    labels = list(PHASE_ORDER)
    phase_arr = np.select(conditions, labels, default="Rest")
    sliced["phase"] = pd.Categorical(phase_arr, categories=labels, ordered=True)
    return sliced
