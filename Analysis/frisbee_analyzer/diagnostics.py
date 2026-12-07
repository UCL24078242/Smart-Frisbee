"""Firmware and telemetry data-quality diagnostics tailored to prototype_thomas_code.ino."""

from __future__ import annotations

from typing import Any

import numpy as np
import pandas as pd

from .metrics import compute_throw_metrics
from .processing import ProcessingConfig
from .segmentation import ThrowSegment


def analyze_recording_diagnostics(
    df: pd.DataFrame,
    throws: list[ThrowSegment],
    proc_throws: list[pd.DataFrame],
    config: ProcessingConfig | None = None,
) -> dict[str, Any]:
    """Audit a single raw CSV recording for firmware, sensor, and timing artifacts."""
    if config is None:
        config = ProcessingConfig()

    source_file = str(df.attrs.get("source_name", "recording.csv"))
    rows = len(df)
    t_s = df["t_s"].to_numpy(dtype=float)
    duration_s = float(t_s[-1] - t_s[0]) if rows > 1 else 0.0

    # Raw timestamp deltas
    millis = df["millis"].to_numpy(dtype=float)
    raw_dt_ms = np.diff(millis) if rows > 1 else np.array([10.0])
    median_dt_ms = float(np.median(raw_dt_ms))
    max_dt_ms = float(np.max(raw_dt_ms))
    gap_mask = raw_dt_ms > 20.0
    packet_gap_count = int(np.sum(gap_mask))
    packet_gap_times_s = [round(float(t_s[i + 1]), 2) for i in np.where(gap_mask)[0]]

    # 6-DoF mag == gyro check
    mag_diff = np.abs(
        df["mag_spin_dps"].to_numpy(dtype=float)
        - df["gyro_spin_dps"].to_numpy(dtype=float)
    )
    mag_mirrors_gyro = bool(np.max(mag_diff) < 1e-6)

    # Firmware velocity drift
    spd = df["speed"].to_numpy(dtype=float)
    fw_max_speed_ms = float(np.max(spd))
    fw_end_speed_ms = float(spd[-1])
    severe_velocity_drift = bool(fw_end_speed_ms > 1.0 or fw_max_speed_ms > 40.0)

    # Roll wrapping & inverted mounting detection
    roll = df["roll"].to_numpy(dtype=float)
    roll_diffs = np.abs(np.diff(roll)) if rows > 1 else np.array([0.0])
    roll_wrap_jumps = int(np.sum(roll_diffs > 180.0))

    low_spin_mask = df["spin_abs_dps"].to_numpy(dtype=float) < 50.0
    if np.sum(low_spin_mask) >= 5:
        median_rest_abs_roll = float(np.median(np.abs(roll[low_spin_mask])))
    else:
        median_rest_abs_roll = float(np.median(np.abs(roll)))
    inverted_mount_detected = bool(median_rest_abs_roll > 135.0)

    # Centripetal radial offset across throws in this recording
    offsets = []
    for seg, proc_df in zip(throws, proc_throws):
        m = compute_throw_metrics(proc_df, seg, config)
        val = m.get("est_imu_radial_offset_cm", np.nan)
        if val is not None and np.isfinite(val):
            offsets.append(float(val))
    median_est_radial_offset_cm = float(np.median(offsets)) if offsets else float("nan")

    # Build human-readable warnings
    warnings: list[str] = []
    if len(throws) > 1:
        warnings.append(
            f"Multi-throw recording: {len(throws)} separate throws detected in one CSV "
            "(disc was re-thrown before the 4 s static gate / ACK_FLIGHT cleared the buffer)."
        )
    if severe_velocity_drift:
        warnings.append(
            f"Severe firmware velocity drift (max {fw_max_speed_ms:.1f} m/s, end {fw_end_speed_ms:.2f} m/s): "
            "prototype_thomas_code.ino integrates body-frame a_lin without world-frame rotation, and "
            "off-center centripetal acceleration + pre-ZUPT cutoff accumulate large velocity bias."
        )
    if packet_gap_count > 0:
        gap_str = ", ".join(f"{gt}s" for gt in packet_gap_times_s[:5])
        warnings.append(
            f"{packet_gap_count} timestamp gap(s) > 20 ms (max dt = {max_dt_ms:.0f} ms at t = {gap_str}): "
            "loop overrun or BLE transfer/I2C timing hiccup."
        )
    if mag_mirrors_gyro:
        warnings.append(
            "mag_spin_dps == gyro_spin_dps identically: expected on the 6-DoF ICM-42686-P prototype "
            "(STATUS_FLAG_MAG_OK = 0; no magnetometer connected)."
        )
    if inverted_mount_detected:
        warnings.append(
            f"Inverted IMU mount detected (median resting |roll| = {median_rest_abs_roll:.1f}°): "
            "causes +-180° Euler wrap jumps"
            + (f" ({roll_wrap_jumps} jump(s) detected)." if roll_wrap_jumps > 0 else ".")
        )
    elif roll_wrap_jumps > 0:
        warnings.append(f"{roll_wrap_jumps} Euler roll wrap discontinuity jump(s) (>180°) detected.")

    return {
        "source_file": source_file,
        "rows": rows,
        "duration_s": round(duration_s, 2),
        "detected_throws": len(throws),
        "median_dt_ms": round(median_dt_ms, 2),
        "max_dt_ms": round(max_dt_ms, 1),
        "packet_gap_count": packet_gap_count,
        "packet_gap_times_s": packet_gap_times_s,
        "mag_mirrors_gyro": mag_mirrors_gyro,
        "fw_max_speed_ms": round(fw_max_speed_ms, 2),
        "fw_end_speed_ms": round(fw_end_speed_ms, 2),
        "severe_velocity_drift": severe_velocity_drift,
        "roll_wrap_jumps": roll_wrap_jumps,
        "inverted_mount_detected": inverted_mount_detected,
        "median_est_radial_offset_cm": (
            round(median_est_radial_offset_cm, 2)
            if np.isfinite(median_est_radial_offset_cm)
            else np.nan
        ),
        "warnings": warnings,
    }
