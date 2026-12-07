"""Per-throw kinematic metrics and session summary aggregation."""

from __future__ import annotations

from typing import Any

import numpy as np
import pandas as pd

from .processing import ProcessingConfig
from .segmentation import ThrowSegment


def compute_throw_metrics(
    proc_df: pd.DataFrame,
    seg: ThrowSegment,
    config: ProcessingConfig,
) -> dict[str, Any]:
    """Extract summary kinematics, attitude, and physics diagnostics for one throw."""
    t_s = proc_df["t_s"].to_numpy(dtype=float)
    t_start = float(t_s[0])
    t_end = float(t_s[-1])

    flight_dur = max(0.0, min(seg.impact_s, t_end) - max(seg.release_s, t_start))
    windup_dur = max(0.0, min(seg.release_s, t_end) - max(seg.windup_start_s, t_start))
    total_active = max(0.0, min(seg.rest_start_s, t_end) - max(seg.windup_start_s, t_start))

    spin_dps = proc_df["spin_dps_proc"].to_numpy(dtype=float)
    spin_abs = np.abs(spin_dps)
    spin_rpm = proc_df["spin_rpm_proc"].to_numpy(dtype=float)
    a_mag = proc_df["a_lin_mag_proc"].to_numpy(dtype=float)
    speed_recomp = proc_df["speed_recomp_ms"].to_numpy(dtype=float)
    speed_raw = proc_df["speed_raw_fw_ms"].to_numpy(dtype=float)
    hyzer = proc_df["hyzer_deg"].to_numpy(dtype=float)
    nose = proc_df["nose_pitch_deg"].to_numpy(dtype=float)

    pk_spin_idx = int(np.argmax(spin_abs))
    peak_spin_dps = float(spin_abs[pk_spin_idx])
    peak_spin_rpm = float(spin_rpm[pk_spin_idx])
    peak_spin_hz = peak_spin_dps / 360.0
    spin_direction = "CCW (+)" if spin_dps[pk_spin_idx] >= 0 else "CW (-)"

    flight_mask = (proc_df["phase"] == "Flight").to_numpy()
    if np.sum(flight_mask) > 0:
        mean_flight_spin_rpm = float(np.mean(spin_rpm[flight_mask]))
        mean_flight_accel_ms2 = float(np.mean(a_mag[flight_mask]))
        flight_roll_std_deg = float(np.std(hyzer[flight_mask]))
        flight_indices = np.where(flight_mask)[0]
        flight_pitch_drift_deg = float(nose[flight_indices[-1]] - nose[flight_indices[0]])
    else:
        mean_flight_spin_rpm = float("nan")
        mean_flight_accel_ms2 = float("nan")
        flight_roll_std_deg = float("nan")
        flight_pitch_drift_deg = float("nan")

    if np.sum(flight_mask) >= 5:
        t_fl = t_s[flight_mask] - t_s[flight_mask][0]
        if t_fl[-1] - t_fl[0] > 1e-4:
            slope, _ = np.polyfit(t_fl, spin_rpm[flight_mask], 1)
            spin_decay_rpm_per_s = float(slope)
        else:
            spin_decay_rpm_per_s = float("nan")
    else:
        spin_decay_rpm_per_s = float("nan")

    # Release window: Wind-up phase +/- 0.05 s
    rel_win_mask = (t_s >= (seg.windup_start_s - 0.05)) & (t_s <= (seg.release_s + 0.05))
    if np.sum(rel_win_mask) > 0:
        peak_release_accel_ms2 = float(np.max(a_mag[rel_win_mask]))
    else:
        peak_release_accel_ms2 = float(np.max(a_mag))

    impact_mask = (proc_df["phase"] == "Impact").to_numpy()
    if np.sum(impact_mask) > 0:
        peak_impact_accel_ms2 = float(np.max(a_mag[impact_mask]))
    else:
        near_imp = np.abs(t_s - seg.impact_s) <= 0.10
        peak_impact_accel_ms2 = float(np.max(a_mag[near_imp])) if np.sum(near_imp) > 0 else float("nan")

    # Sample closest to t_rel_s == 0 (Release)
    rel_idx = int(np.argmin(np.abs(proc_df["t_rel_s"].to_numpy(dtype=float))))
    est_release_speed_ms = float(speed_recomp[rel_idx])
    peak_recomp_speed_ms = float(np.max(speed_recomp))
    raw_fw_speed_at_release_ms = float(speed_raw[rel_idx])
    raw_fw_max_speed_ms = float(np.max(speed_raw))

    release_hyzer_deg = float(hyzer[rel_idx])
    release_nose_pitch_deg = float(nose[rel_idx])

    # Centripetal radial offset check: a_c = omega^2 * r => r = a_xy / omega^2
    est_imu_radial_offset_cm = float("nan")
    if np.sum(flight_mask) >= 3:
        a_xy = np.sqrt(
            proc_df["a_lin_x_proc"].to_numpy(dtype=float)[flight_mask] ** 2
            + proc_df["a_lin_y_proc"].to_numpy(dtype=float)[flight_mask] ** 2
        )
        omega_rad_s = np.deg2rad(spin_abs[flight_mask])
        med_omega = float(np.median(omega_rad_s))
        if med_omega > 5.0:
            est_imu_radial_offset_cm = float(100.0 * np.median(a_xy) / (med_omega ** 2))

    return {
        "throw_id": seg.throw_id,
        "source_file": seg.source_file,
        "throw_index": seg.throw_index,
        "processing_mode": config.mode,
        "phases_valid": seg.phases_valid,
        "flight_duration_s": round(flight_dur, 3),
        "windup_duration_s": round(windup_dur, 3),
        "total_active_s": round(total_active, 3),
        "peak_spin_dps": round(peak_spin_dps, 1),
        "peak_spin_rpm": round(peak_spin_rpm, 1),
        "peak_spin_hz": round(peak_spin_hz, 2),
        "mean_flight_spin_rpm": round(mean_flight_spin_rpm, 1) if np.isfinite(mean_flight_spin_rpm) else np.nan,
        "spin_direction": spin_direction,
        "spin_decay_rpm_per_s": round(spin_decay_rpm_per_s, 1) if np.isfinite(spin_decay_rpm_per_s) else np.nan,
        "peak_release_accel_ms2": round(peak_release_accel_ms2, 2),
        "mean_flight_accel_ms2": round(mean_flight_accel_ms2, 2) if np.isfinite(mean_flight_accel_ms2) else np.nan,
        "peak_impact_accel_ms2": round(peak_impact_accel_ms2, 2) if np.isfinite(peak_impact_accel_ms2) else np.nan,
        "est_release_speed_ms": round(est_release_speed_ms, 2),
        "peak_recomp_speed_ms": round(peak_recomp_speed_ms, 2),
        "raw_fw_speed_at_release_ms": round(raw_fw_speed_at_release_ms, 2),
        "raw_fw_max_speed_ms": round(raw_fw_max_speed_ms, 2),
        "release_hyzer_deg": round(release_hyzer_deg, 2),
        "release_nose_pitch_deg": round(release_nose_pitch_deg, 2),
        "flight_roll_std_deg": round(flight_roll_std_deg, 2) if np.isfinite(flight_roll_std_deg) else np.nan,
        "flight_pitch_drift_deg": round(flight_pitch_drift_deg, 2) if np.isfinite(flight_pitch_drift_deg) else np.nan,
        "est_imu_radial_offset_cm": round(est_imu_radial_offset_cm, 2) if np.isfinite(est_imu_radial_offset_cm) else np.nan,
    }


def build_session_summary(
    throws_data: list[tuple[ThrowSegment, pd.DataFrame]],
    config: ProcessingConfig,
) -> pd.DataFrame:
    """Build a summary DataFrame across all processed throws in a session."""
    records = [compute_throw_metrics(proc_df, seg, config) for seg, proc_df in throws_data]
    if not records:
        return pd.DataFrame()
    return pd.DataFrame(records)
