#!/usr/bin/env python3
"""Synchronized capture and cross-correlation analysis for the Smart Frisbee rotating rig.

Workflow (Option 1):
1. `capture`: Connects to the LilyGO T-Display-S3 rotating rig over USB Serial,
   enables machine-readable CSV telemetry (`l1`), optionally runs an automated RPM
   step sweep (`--steps`) and optionally clears/pulls the QT Py ESP32-PICO flight
   buffer (`SmartFrisbee-ESP32`) over BLE (`--ble`), saving `rig_log_*.csv` (and
   `disc_log_*.csv` if `--ble` is used).
2. `sync`: Aligns a LilyGO rig log (`rig_log_*.csv`) with a QT Py 9-DoF disc CSV
   (either from `capture --ble` or exported from the Android app) by resampling both
   RPM timelines and maximizing the overlap-normalized Pearson cross-correlation.
   Produces a merged `synced_rpm_*.csv`, summary accuracy metrics (RMSE, MAE, bias,
   per-setpoint breakdown), and a diagnostic comparison plot (`synced_rpm_*.png`).
"""

from __future__ import annotations

import argparse
import asyncio
import csv
import datetime as dt
import math
import re
import struct
import sys
import threading
import time
from pathlib import Path
from typing import Any

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from scipy import signal

# =============================================================================
# BLE v5 Contract Constants (mirrors Frisbee_Sensor_V2.ino)
# =============================================================================
BLE_DEVICE_NAME = "SmartFrisbee-ESP32"
BLE_SERVICE_UUID = "7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
BLE_STATUS_CHAR_UUID = "7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
BLE_DATA_CHAR_UUID = "7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
BLE_CONTROL_CHAR_UUID = "7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f"

CTRL_OPCODE_START_TRANSFER = 0x01
CTRL_OPCODE_ACK_FLIGHT = 0x02
CTRL_OPCODE_CLEAR_BUFFER = 0x08
CTRL_OPCODE_FORCE_TRANSFER = 0x09

DISC_STATE_IDLE = 0
DISC_STATE_IN_FLIGHT = 1
DISC_STATE_STATIC_WAIT = 2
DISC_STATE_TRANSFER_READY = 3
DISC_STATE_TRANSFERRING = 4

DATA_HEADER_STRUCT = struct.Struct("<HI")  # flight_id (u16), first_idx (u32)
SAMPLE_STRUCT = struct.Struct("<IhhhhhhhhhH")  # 24 bytes
STATUS_STRUCT = struct.Struct("<BBHIHH")  # 12 bytes

# Physical sensor scaling (ICM-42686-P +/-16g & +/-4000 dps, MMC5983MA)
ACCEL_LSB_PER_G = 2048.0
GYRO_LSB_PER_DPS = 8.192
MAG_LSB_PER_UT = 40.96
GRAVITY_MPS2 = 9.80665

DISC_CSV_COLUMNS = [
    "timestamp_ms",
    "ax_raw",
    "ay_raw",
    "az_raw",
    "gx_raw",
    "gy_raw",
    "gz_raw",
    "mx_raw",
    "my_raw",
    "mz_raw",
    "ax_g",
    "ay_g",
    "az_g",
    "ax_mps2",
    "ay_mps2",
    "az_mps2",
    "gx_dps",
    "gy_dps",
    "gz_dps",
    "mx_ut",
    "my_ut",
    "mz_ut",
    "flags",
]

RIG_LOG_COLUMNS = [
    "pc_time_s",
    "record_type",
    "rig_time_s",
    "period_us",
    "total_count",
    "instant_rpm",
    "measured_rpm",
    "target_rpm",
    "esc_pwm_us",
    "pid_int_us",
]

HUMAN_IR_RE = re.compile(
    r"\[IR HIGH\]\s+Total Count:\s*(\d+)\s*\|\s*Instant RPM:\s*([+-]?\d+(?:\.\d+)?)"
    r"(?:\s*\|\s*t_us:\s*(\d+))?"
)
HUMAN_STAT_RE = re.compile(
    r"Measured RPM:\s*([+-]?\d+(?:\.\d+)?)\s*\|\s*Target RPM:\s*([+-]?\d+(?:\.\d+)?)\s*\|"
    r"\s*ESC PWM:\s*([+-]?\d+(?:\.\d+)?)\s*us\s*\|\s*Int:\s*([+-]?\d+(?:\.\d+)?)\s*us\s*\|"
    r"\s*Count:\s*(\d+)"
)


def _default_out_dir() -> Path:
    return Path(__file__).resolve().parent.parent / "Data Collection" / "Rig_Sync"


def _parse_steps(steps_spec: str) -> list[tuple[float, float]]:
    """Parse `--steps` string like '400:8,800:8,1200:8,0:5' into (rpm, duration_s)."""
    steps: list[tuple[float, float]] = []
    for token in steps_spec.split(","):
        token = token.strip()
        if not token:
            continue
        if ":" not in token:
            raise ValueError(f"Invalid step '{token}'. Expected '<rpm>:<seconds>' (e.g. '600:8').")
        rpm_str, dur_str = token.split(":", 1)
        rpm = float(rpm_str.strip())
        dur_s = float(dur_str.strip())
        if rpm < 0 or dur_s <= 0:
            raise ValueError(f"Invalid step '{token}': RPM must be >= 0 and duration > 0.")
        steps.append((rpm, dur_s))
    if not steps:
        raise ValueError("No valid steps provided in --steps.")
    return steps


class RigSerialLogger:
    """Background serial reader/logger for the LilyGO T-Display-S3 rig controller."""

    def __init__(self, ser: Any, out_csv: Path, echo: bool = True) -> None:
        self.ser = ser
        self.out_csv = out_csv
        self.echo = echo
        self._stop_event = threading.Event()
        self._lock = threading.Lock()
        self._thread: threading.Thread | None = None
        self._t0 = time.perf_counter()
        self._last_pulse_us: int | None = None
        self._wrap_offset_us = 0
        self.ir_rows = 0
        self.stat_rows = 0
        self.latest_rpm = 0.0
        self._file = out_csv.open("w", newline="", encoding="utf-8")
        self._writer = csv.writer(self._file)
        self._writer.writerow(RIG_LOG_COLUMNS)
        self._file.flush()

    def start(self) -> None:
        self._thread = threading.Thread(target=self._read_loop, daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None:
            self._thread.join(timeout=2.0)
        with self._lock:
            self._file.flush()
            self._file.close()

    def _unwrap_micros(self, pulse_us: int) -> float:
        if self._last_pulse_us is not None and pulse_us + 2_147_483_648 < self._last_pulse_us:
            self._wrap_offset_us += 4_294_967_296
        self._last_pulse_us = pulse_us
        return (pulse_us + self._wrap_offset_us) / 1_000_000.0

    def _write_row(self, row: list[Any]) -> None:
        with self._lock:
            self._writer.writerow(row)
            if (self.ir_rows + self.stat_rows) % 20 == 0:
                self._file.flush()

    def _handle_line(self, line: str) -> None:
        pc_time_s = time.perf_counter() - self._t0
        text = line.strip()
        if not text:
            return

        if text.startswith("IR,"):
            parts = text.split(",")
            if len(parts) >= 7:
                try:
                    pulse_us = int(parts[1])
                    period_us = int(parts[2])
                    total_count = int(parts[3])
                    instant_rpm = float(parts[4])
                    target_rpm = float(parts[5])
                    esc_pwm_us = float(parts[6])
                except ValueError:
                    return
                rig_time_s = self._unwrap_micros(pulse_us)
                self.latest_rpm = instant_rpm
                self.ir_rows += 1
                self._write_row(
                    [
                        f"{pc_time_s:.6f}",
                        "IR",
                        f"{rig_time_s:.6f}",
                        period_us,
                        total_count,
                        f"{instant_rpm:.3f}",
                        "",
                        f"{target_rpm:.2f}",
                        f"{esc_pwm_us:.2f}",
                        "",
                    ]
                )
                return

        if text.startswith("STAT,"):
            parts = text.split(",")
            if len(parts) >= 7:
                try:
                    now_ms = int(parts[1])
                    measured_rpm = float(parts[2])
                    target_rpm = float(parts[3])
                    esc_pwm_us = float(parts[4])
                    pid_int_us = float(parts[5])
                    total_count = int(parts[6])
                except ValueError:
                    return
                rig_time_s = now_ms / 1000.0
                self.latest_rpm = measured_rpm
                self.stat_rows += 1
                self._write_row(
                    [
                        f"{pc_time_s:.6f}",
                        "STAT",
                        f"{rig_time_s:.6f}",
                        "",
                        total_count,
                        "",
                        f"{measured_rpm:.3f}",
                        f"{target_rpm:.2f}",
                        f"{esc_pwm_us:.2f}",
                        f"{pid_int_us:.2f}",
                    ]
                )
                if self.echo:
                    print(
                        f"[RIG t={rig_time_s:6.1f}s] meas={measured_rpm:6.1f} RPM | "
                        f"target={target_rpm:6.1f} | pwm={esc_pwm_us:6.1f} us | count={total_count}"
                    )
                return

        # Fallback parsers if CSV mode isn't active yet
        m_ir = HUMAN_IR_RE.search(text)
        if m_ir:
            total_count = int(m_ir.group(1))
            instant_rpm = float(m_ir.group(2))
            pulse_us_str = m_ir.group(3)
            rig_time_s = self._unwrap_micros(int(pulse_us_str)) if pulse_us_str else pc_time_s
            period_us = int(round(60_000_000.0 / instant_rpm)) if instant_rpm > 0 else 0
            self.ir_rows += 1
            self._write_row(
                [
                    f"{pc_time_s:.6f}",
                    "IR",
                    f"{rig_time_s:.6f}",
                    period_us,
                    total_count,
                    f"{instant_rpm:.3f}",
                    "",
                    "",
                    "",
                    "",
                ]
            )
            return

        m_stat = HUMAN_STAT_RE.search(text)
        if m_stat:
            measured_rpm = float(m_stat.group(1))
            target_rpm = float(m_stat.group(2))
            esc_pwm_us = float(m_stat.group(3))
            pid_int_us = float(m_stat.group(4))
            total_count = int(m_stat.group(5))
            self.stat_rows += 1
            self._write_row(
                [
                    f"{pc_time_s:.6f}",
                    "STAT",
                    f"{pc_time_s:.6f}",
                    "",
                    total_count,
                    "",
                    f"{measured_rpm:.3f}",
                    f"{target_rpm:.2f}",
                    f"{esc_pwm_us:.2f}",
                    f"{pid_int_us:.2f}",
                ]
            )
            if self.echo:
                print(f"[RIG] {text}")
            return

        if self.echo and not text.startswith("#CSV_HEADER"):
            print(f"[RIG] {text}")

    def _read_loop(self) -> None:
        while not self._stop_event.is_set():
            try:
                raw = self.ser.readline()
            except Exception as exc:
                if not self._stop_event.is_set():
                    print(f"[WARN] Serial read error: {exc}", file=sys.stderr)
                break
            if raw:
                line = raw.decode("utf-8", errors="replace")
                self._handle_line(line)


# =============================================================================
# BLE Helper Functions for SmartFrisbee-ESP32
# =============================================================================
def _decode_status(payload: bytes) -> dict[str, int]:
    if len(payload) < STATUS_STRUCT.size:
        raise ValueError(f"Expected {STATUS_STRUCT.size}-byte STATUS payload, got {len(payload)}")
    state, flags, flight_id, sample_count, rate_hz, static_ms = STATUS_STRUCT.unpack(
        payload[: STATUS_STRUCT.size]
    )
    return {
        "state": state,
        "flags": flags,
        "flight_id": flight_id,
        "sample_count": sample_count,
        "rate_hz": rate_hz,
        "static_ms": static_ms,
    }


async def _find_frisbee_device(timeout_s: float) -> Any:
    from bleak import BleakScanner

    print(f"[BLE] Scanning for '{BLE_DEVICE_NAME}' (timeout {timeout_s:.1f}s)...")
    device = await BleakScanner.find_device_by_name(BLE_DEVICE_NAME, timeout=timeout_s)
    if device is None:
        device = await BleakScanner.find_device_by_filter(
            lambda d, adv: BLE_SERVICE_UUID.lower() in [u.lower() for u in (adv.service_uuids or [])],
            timeout=timeout_s,
        )
    if device is None:
        raise TimeoutError(
            f"Could not find BLE device '{BLE_DEVICE_NAME}' within {timeout_s:.1f}s. "
            "Ensure the QT Py is powered and not already connected to the phone app."
        )
    return device


async def _ble_clear_buffer(timeout_s: float) -> None:
    from bleak import BleakClient

    device = await _find_frisbee_device(timeout_s)
    async with BleakClient(device, timeout=timeout_s) as client:
        status = _decode_status(bytes(await client.read_gatt_char(BLE_STATUS_CHAR_UUID)))
        print(
            f"[BLE] Connected. Current state={status['state']}, "
            f"flight=#{status['flight_id']}, buffered={status['sample_count']} samples."
        )
        await client.write_gatt_char(
            BLE_CONTROL_CHAR_UUID,
            struct.pack("<B", CTRL_OPCODE_CLEAR_BUFFER),
            response=True,
        )
        await asyncio.sleep(0.25)
        print("[BLE] Sent CLEAR_BUFFER (0x08). Disc ready for rig run.")


async def _ble_pull_and_ack_flight(out_csv: Path, timeout_s: float) -> Path:
    from bleak import BleakClient

    device = await _find_frisbee_device(timeout_s)
    async with BleakClient(device, timeout=timeout_s) as client:
        status = _decode_status(bytes(await client.read_gatt_char(BLE_STATUS_CHAR_UUID)))
        flight_id = status["flight_id"]
        expected_samples = status["sample_count"]
        print(
            f"[BLE] Connected. state={status['state']}, flight=#{flight_id}, "
            f"samples={expected_samples}, rate={status['rate_hz']} Hz"
        )
        if expected_samples == 0:
            raise RuntimeError(
                "QT Py flight buffer is empty (0 samples). "
                "Did the disc spin fast enough to cross the motion trigger threshold?"
            )

        samples_by_idx: dict[int, tuple[int, ...]] = {}
        active_flight_id = flight_id
        transfer_done = asyncio.Event()
        last_rx_time = time.monotonic()

        def on_status(_sender: Any, data: bytearray) -> None:
            nonlocal expected_samples, active_flight_id
            st = _decode_status(bytes(data))
            if st["sample_count"] > 0:
                expected_samples = st["sample_count"]
                active_flight_id = st["flight_id"]
            if st["state"] == DISC_STATE_TRANSFER_READY and len(samples_by_idx) >= expected_samples:
                transfer_done.set()

        def on_data(_sender: Any, data: bytearray) -> None:
            nonlocal last_rx_time
            buf = bytes(data)
            if len(buf) < DATA_HEADER_STRUCT.size + SAMPLE_STRUCT.size:
                return
            pkt_flight_id, first_idx = DATA_HEADER_STRUCT.unpack_from(buf, 0)
            if pkt_flight_id == 0xFFFF:
                return
            n_samples = (len(buf) - DATA_HEADER_STRUCT.size) // SAMPLE_STRUCT.size
            for k in range(n_samples):
                offset = DATA_HEADER_STRUCT.size + k * SAMPLE_STRUCT.size
                samples_by_idx[first_idx + k] = SAMPLE_STRUCT.unpack_from(buf, offset)
            last_rx_time = time.monotonic()
            if len(samples_by_idx) >= expected_samples:
                transfer_done.set()

        await client.start_notify(BLE_STATUS_CHAR_UUID, on_status)
        await client.start_notify(BLE_DATA_CHAR_UUID, on_data)

        # Freeze logging if still IN_FLIGHT/STATIC_WAIT and transfer from sample 0
        await client.write_gatt_char(
            BLE_CONTROL_CHAR_UUID,
            struct.pack("<BI", CTRL_OPCODE_FORCE_TRANSFER, 0),
            response=True,
        )
        print(f"[BLE] Requested FORCE_TRANSFER for {expected_samples} samples...")

        deadline = time.monotonic() + max(30.0, expected_samples / 120.0)
        while not transfer_done.is_set():
            await asyncio.sleep(0.25)
            now = time.monotonic()
            if len(samples_by_idx) >= expected_samples:
                break
            if now > deadline or (len(samples_by_idx) > 0 and now - last_rx_time > 5.0):
                break

        await client.stop_notify(BLE_DATA_CHAR_UUID)
        await client.stop_notify(BLE_STATUS_CHAR_UUID)

        if not samples_by_idx:
            raise RuntimeError("No telemetry packets received over BLE.")

        ordered_indices = sorted(samples_by_idx.keys())
        with out_csv.open("w", newline="", encoding="utf-8") as f:
            writer = csv.writer(f)
            writer.writerow(DISC_CSV_COLUMNS)
            for idx in ordered_indices:
                ts_ms, ax_r, ay_r, az_r, gx_r, gy_r, gz_r, mx_r, my_r, mz_r, flags = samples_by_idx[idx]
                ax_g = ax_r / ACCEL_LSB_PER_G
                ay_g = ay_r / ACCEL_LSB_PER_G
                az_g = az_r / ACCEL_LSB_PER_G
                writer.writerow(
                    [
                        ts_ms,
                        ax_r,
                        ay_r,
                        az_r,
                        gx_r,
                        gy_r,
                        gz_r,
                        mx_r,
                        my_r,
                        mz_r,
                        f"{ax_g:.4f}",
                        f"{ay_g:.4f}",
                        f"{az_g:.4f}",
                        f"{ax_g * GRAVITY_MPS2:.4f}",
                        f"{ay_g * GRAVITY_MPS2:.4f}",
                        f"{az_g * GRAVITY_MPS2:.4f}",
                        f"{gx_r / GYRO_LSB_PER_DPS:.3f}",
                        f"{gy_r / GYRO_LSB_PER_DPS:.3f}",
                        f"{gz_r / GYRO_LSB_PER_DPS:.3f}",
                        f"{mx_r / MAG_LSB_PER_UT:.3f}",
                        f"{my_r / MAG_LSB_PER_UT:.3f}",
                        f"{mz_r / MAG_LSB_PER_UT:.3f}",
                        flags,
                    ]
                )

        print(f"[BLE] Saved {len(ordered_indices)} / {expected_samples} disc samples to {out_csv}")
        if len(ordered_indices) == expected_samples:
            await client.write_gatt_char(
                BLE_CONTROL_CHAR_UUID,
                struct.pack("<BH", CTRL_OPCODE_ACK_FLIGHT, active_flight_id),
                response=True,
            )
            print(f"[BLE] Sent ACK_FLIGHT for flight #{active_flight_id}.")
        else:
            print(
                f"[WARN] Received {len(ordered_indices)}/{expected_samples} samples; "
                "skipping ACK_FLIGHT so buffer stays on disc."
            )
    return out_csv


# =============================================================================
# Cross-Correlation Synchronization & Evaluation
# =============================================================================
def _load_rig_log(rig_csv: Path) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """Load rig_log CSV and return (t_inst, rpm_inst, t_stat, rpm_meas, t_target, rpm_target)."""
    df = pd.read_csv(rig_csv)
    if "record_type" not in df.columns or "rig_time_s" not in df.columns:
        raise ValueError(f"'{rig_csv}' does not look like a rig_log CSV generated by rig_sync_logger.py.")

    df["rig_time_s"] = pd.to_numeric(df["rig_time_s"], errors="coerce")
    df = df.dropna(subset=["rig_time_s"]).sort_values("rig_time_s").reset_index(drop=True)

    ir_df = df[df["record_type"] == "IR"].copy()
    stat_df = df[df["record_type"] == "STAT"].copy()

    if ir_df.empty:
        raise ValueError(f"No IR pulse records found in '{rig_csv}'.")

    ir_period = pd.to_numeric(ir_df.get("period_us"), errors="coerce").to_numpy(dtype=float)
    ir_rpm_col = pd.to_numeric(ir_df.get("instant_rpm"), errors="coerce").to_numpy(dtype=float)
    has_period = np.isfinite(ir_period) & (ir_period > 0)
    ir_rpm = np.where(has_period, 60_000_000.0 / ir_period, ir_rpm_col)
    ir_t_raw = ir_df["rig_time_s"].to_numpy(dtype=float)
    # Period-derived RPM is the average over [t - period, t], so assign it to the interval midpoint
    ir_t = np.where(has_period, ir_t_raw - 0.5 * (ir_period / 1_000_000.0), ir_t_raw)

    valid_ir = np.isfinite(ir_t) & np.isfinite(ir_rpm)
    ir_t = ir_t[valid_ir]
    ir_rpm = ir_rpm[valid_ir]

    t_stat = stat_df["rig_time_s"].to_numpy(dtype=float)
    rpm_meas = pd.to_numeric(stat_df.get("measured_rpm"), errors="coerce").to_numpy(dtype=float)
    rpm_target = pd.to_numeric(df.get("target_rpm"), errors="coerce").to_numpy(dtype=float)
    t_all = df["rig_time_s"].to_numpy(dtype=float)

    # Combine IR pulse RPMs with 0-RPM STAT anchors (away from IR pulses) for accurate zero segments
    t_comb_list = [ir_t]
    rpm_comb_list = [ir_rpm]
    if len(t_stat) > 0:
        zero_mask = np.isfinite(rpm_meas) & (rpm_meas <= 0.0)
        for ts in t_stat[zero_mask]:
            if len(ir_t) == 0 or np.min(np.abs(ir_t - ts)) > 0.4:
                t_comb_list.append(np.array([ts], dtype=float))
                rpm_comb_list.append(np.array([0.0], dtype=float))

    t_inst = np.concatenate(t_comb_list)
    rpm_inst = np.concatenate(rpm_comb_list)
    order = np.argsort(t_inst, kind="mergesort")
    t_inst = t_inst[order]
    rpm_inst = rpm_inst[order]
    # Deduplicate identical timestamps by keeping the last value (preserving ascending order)
    _, unique_idx = np.unique(t_inst[::-1], return_index=True)
    keep = np.sort(len(t_inst) - 1 - unique_idx)
    t_inst = t_inst[keep]
    rpm_inst = rpm_inst[keep]

    valid_stat = np.isfinite(t_stat) & np.isfinite(rpm_meas)
    t_stat = t_stat[valid_stat]
    rpm_meas = rpm_meas[valid_stat]

    valid_tgt = np.isfinite(t_all) & np.isfinite(rpm_target)
    t_target = t_all[valid_tgt]
    rpm_target = rpm_target[valid_tgt]

    return t_inst, rpm_inst, t_stat, rpm_meas, t_target, rpm_target


def _load_disc_csv(disc_csv: Path) -> pd.DataFrame:
    df = pd.read_csv(disc_csv)
    if "timestamp_ms" not in df.columns:
        raise ValueError(f"'{disc_csv}' is missing required column 'timestamp_ms'.")
    df["timestamp_ms"] = pd.to_numeric(df["timestamp_ms"], errors="coerce")
    df = df.dropna(subset=["timestamp_ms"]).sort_values("timestamp_ms").drop_duplicates(subset=["timestamp_ms"])
    df = df.reset_index(drop=True)

    if "gz_dps" in df.columns:
        gz_dps = pd.to_numeric(df["gz_dps"], errors="coerce")
    elif "gz_raw" in df.columns:
        gz_dps = pd.to_numeric(df["gz_raw"], errors="coerce") / GYRO_LSB_PER_DPS
    else:
        raise ValueError(f"'{disc_csv}' must contain either 'gz_dps' or 'gz_raw'.")

    df["gz_dps"] = gz_dps
    df = df.dropna(subset=["gz_dps"]).reset_index(drop=True)
    df["disc_time_s"] = (df["timestamp_ms"] - df["timestamp_ms"].iloc[0]) / 1000.0
    df["disc_gyro_rpm_signed"] = df["gz_dps"] / 6.0
    df["disc_gyro_rpm"] = np.abs(df["disc_gyro_rpm_signed"])
    return df


def _find_best_lag_pearson(
    t_rig: np.ndarray,
    rpm_rig: np.ndarray,
    t_disc: np.ndarray,
    rpm_disc: np.ndarray,
    grid_hz: float,
    max_lag_s: float | None,
) -> tuple[float, float]:
    """Return (offset_s, pearson_r) such that t_rig ~= t_disc + offset_s."""
    dt_s = 1.0 / grid_hz
    t_rig_min = float(t_rig[0])
    t_rig_max = float(t_rig[-1])
    t_disc_max = float(t_disc[-1])

    t_rig_grid = np.arange(t_rig_min, t_rig_max + 0.5 * dt_s, dt_s)
    t_disc_grid = np.arange(0.0, t_disc_max + 0.5 * dt_s, dt_s)

    r_grid = np.interp(t_rig_grid, t_rig, rpm_rig)
    d_grid = np.interp(t_disc_grid, t_disc, rpm_disc)

    n_r = len(r_grid)
    n_d = len(d_grid)
    ones_r = np.ones(n_r, dtype=float)
    ones_d = np.ones(n_d, dtype=float)

    # Exact overlap sums via FFT correlation: c[m] aligns r[i] with d[i - s], s = m - (n_d - 1)
    n_ov = signal.correlate(ones_r, ones_d, mode="full", method="fft")
    sum_r = signal.correlate(r_grid, ones_d, mode="full", method="fft")
    sum_d = signal.correlate(ones_r, d_grid, mode="full", method="fft")
    sum_r2 = signal.correlate(r_grid**2, ones_d, mode="full", method="fft")
    sum_d2 = signal.correlate(ones_r, d_grid**2, mode="full", method="fft")
    sum_rd = signal.correlate(r_grid, d_grid, mode="full", method="fft")

    shifts = np.arange(len(n_ov)) - (n_d - 1)
    offsets = t_rig_min + shifts * dt_s

    min_overlap = min(n_r, n_d, max(int(2.0 * grid_hz), int(0.25 * min(n_r, n_d))))
    valid = n_ov >= max(10, min_overlap)
    if max_lag_s is not None:
        valid &= np.abs(offsets) <= max_lag_s

    if not np.any(valid):
        raise RuntimeError("Insufficient signal overlap to compute cross-correlation.")

    n_safe = np.where(valid, n_ov, 1.0)
    num = sum_rd - (sum_r * sum_d) / n_safe
    var_r = np.maximum(0.0, sum_r2 - (sum_r**2) / n_safe)
    var_d = np.maximum(0.0, sum_d2 - (sum_d**2) / n_safe)
    denom = np.sqrt(var_r * var_d)

    corr = np.full_like(num, -np.inf, dtype=float)
    good = valid & (denom > 1e-9)
    corr[good] = num[good] / denom[good]

    if not np.any(good):
        raise RuntimeError(
            "Cross-correlation variance is zero (constant RPM with no ramp/steps). "
            "Include at least one spin-up, step change, or spin-down to synchronize clocks."
        )

    best_idx = int(np.argmax(corr))
    best_r = float(corr[best_idx])
    best_offset_s = float(offsets[best_idx])

    # Parabolic sub-sample refinement when neighbors are valid
    if 0 < best_idx < len(corr) - 1 and np.isfinite(corr[best_idx - 1]) and np.isfinite(corr[best_idx + 1]):
        y0, y1, y2 = corr[best_idx - 1], corr[best_idx], corr[best_idx + 1]
        denom_p = y0 - 2.0 * y1 + y2
        if denom_p < -1e-12:
            delta = np.clip(0.5 * (y0 - y2) / denom_p, -0.5, 0.5)
            best_offset_s += float(delta * dt_s)

    return best_offset_s, best_r


def run_sync(
    rig_csv: Path,
    disc_csv: Path,
    out_dir: Path | None = None,
    grid_hz: float = 100.0,
    max_lag_s: float | None = None,
    min_rpm_eval: float = 50.0,
    no_plot: bool = False,
) -> tuple[Path, Path | None]:
    """Align rig and disc RPM timelines, write merged CSV + summary stats + optional plot."""
    t_inst, rpm_inst, t_stat, rpm_meas, t_target, rpm_target = _load_rig_log(rig_csv)
    disc_df = _load_disc_csv(disc_csv)

    disc_t = disc_df["disc_time_s"].to_numpy(dtype=float)
    disc_rpm = disc_df["disc_gyro_rpm"].to_numpy(dtype=float)

    offset_s, pearson_r = _find_best_lag_pearson(
        t_inst, rpm_inst, disc_t, disc_rpm, grid_hz=grid_hz, max_lag_s=max_lag_s
    )

    t_aligned = disc_t + offset_s
    in_bounds = (t_aligned >= t_inst[0]) & (t_aligned <= t_inst[-1])

    rig_rpm_inst_interp = np.where(in_bounds, np.interp(t_aligned, t_inst, rpm_inst), np.nan)
    if len(t_stat) > 0:
        stat_bounds = (t_aligned >= t_stat[0]) & (t_aligned <= t_stat[-1])
        rig_rpm_meas_interp = np.where(stat_bounds, np.interp(t_aligned, t_stat, rpm_meas), np.nan)
    else:
        rig_rpm_meas_interp = np.full_like(t_aligned, np.nan)

    if len(t_target) > 0:
        tgt_idx = np.clip(np.searchsorted(t_target, t_aligned, side="right") - 1, 0, len(t_target) - 1)
        rig_target_interp = np.where(in_bounds, rpm_target[tgt_idx], np.nan)
    else:
        rig_target_interp = np.full_like(t_aligned, np.nan)

    rpm_error = disc_rpm - rig_rpm_inst_interp

    merged_df = disc_df.copy()
    merged_df["rig_time_aligned_s"] = t_aligned
    merged_df["rig_rpm_instant"] = rig_rpm_inst_interp
    merged_df["rig_rpm_measured"] = rig_rpm_meas_interp
    merged_df["rig_target_rpm"] = rig_target_interp
    merged_df["rpm_error"] = rpm_error

    save_dir = out_dir if out_dir is not None else rig_csv.parent
    save_dir.mkdir(parents=True, exist_ok=True)
    stem = rig_csv.stem.replace("rig_log_", "")
    merged_csv = save_dir / f"synced_rpm_{stem}.csv"
    merged_df.to_csv(merged_csv, index=False)

    # Evaluation metrics on spinning overlap
    eval_mask = np.isfinite(rig_rpm_inst_interp) & (rig_rpm_inst_interp >= min_rpm_eval)
    print("\n================ SYNC & RPM VALIDATION SUMMARY ================")
    print(f"  Rig log      : {rig_csv}")
    print(f"  Disc log     : {disc_csv}")
    print(f"  Clock offset : {offset_s:+.4f} s (t_rig = t_disc + offset)")
    print(f"  Correlation  : r = {pearson_r:.5f}")
    if pearson_r < 0.7:
        print("  [WARN] Low correlation (r < 0.70). Ensure the run has RPM steps or spin-up/down.")

    if np.any(eval_mask):
        err = rpm_error[eval_mask]
        ref = rig_rpm_inst_interp[eval_mask]
        rmse = float(np.sqrt(np.mean(err**2)))
        mae = float(np.mean(np.abs(err)))
        bias = float(np.mean(err))
        max_abs = float(np.max(np.abs(err)))
        pct_err = float(np.mean(np.abs(err) / ref) * 100.0)
        print(f"  Eval samples : {int(np.sum(eval_mask))} (rig RPM >= {min_rpm_eval:.1f})")
        print(f"  Bias (mean)  : {bias:+.3f} RPM (disc - rig)")
        print(f"  MAE          : {mae:.3f} RPM ({pct_err:.3f}%)")
        print(f"  RMSE         : {rmse:.3f} RPM")
        print(f"  Max |Error|  : {max_abs:.3f} RPM")

        # Per-setpoint breakdown if target_rpm steps are present
        if np.any(np.isfinite(rig_target_interp)):
            valid_tgt_vals = np.unique(np.round(rig_target_interp[eval_mask], 1))
            valid_tgt_vals = valid_tgt_vals[valid_tgt_vals >= min_rpm_eval]
            if 1 < len(valid_tgt_vals) <= 20:
                print("  Per-setpoint breakdown:")
                for tgt in valid_tgt_vals:
                    step_mask = (
                        eval_mask
                        & (np.abs(rig_target_interp - tgt) < 1.0)
                        & (np.abs(rig_rpm_inst_interp - tgt) <= max(30.0, 0.1 * tgt))
                    )
                    if np.sum(step_mask) >= 10:
                        s_err = rpm_error[step_mask]
                        print(
                            f"    Target {tgt:6.1f} RPM -> rig={np.mean(rig_rpm_inst_interp[step_mask]):6.1f}, "
                            f"disc={np.mean(disc_rpm[step_mask]):6.1f}, "
                            f"bias={np.mean(s_err):+6.2f}, RMSE={np.sqrt(np.mean(s_err**2)):5.2f} (n={np.sum(step_mask)})"
                        )
    else:
        print(f"  [WARN] No overlapping samples with rig RPM >= {min_rpm_eval:.1f} RPM.")
        rmse = mae = bias = math.nan
    print(f"  Merged CSV   : {merged_csv}")

    plot_path: Path | None = None
    if not no_plot:
        plot_path = save_dir / f"synced_rpm_{stem}.png"
        fig, (ax1, ax2) = plt.subplots(2, 1, figsize=(12, 7.5), sharex=True, gridspec_kw={"height_ratios": [2.2, 1.0]})

        ax1.plot(t_inst, rpm_inst, color="#1f77b4", linewidth=1.2, label="Rig IR Instant RPM (Ground Truth)")
        if np.any(np.isfinite(rig_target_interp)):
            ax1.plot(t_aligned, rig_target_interp, color="#2ca02c", linestyle="--", linewidth=1.0, alpha=0.8, label="Rig Target RPM")
        ax1.plot(t_aligned, disc_rpm, color="#ff7f0e", linewidth=1.1, alpha=0.85, label="Disc Gyro |gz|/6 RPM")
        ax1.set_ylabel("Spin Rate (RPM)")
        ax1.set_title(f"Smart Frisbee vs. Rotating Rig RPM Validation (offset={offset_s:+.3f}s, r={pearson_r:.4f})")
        ax1.grid(True, alpha=0.3)
        ax1.legend(loc="upper right")

        ax2.axhline(0.0, color="black", linewidth=0.8, linestyle="--")
        ax2.plot(t_aligned[eval_mask], rpm_error[eval_mask], color="#d62728", linewidth=0.9, label="Disc - Rig IR Error")
        ax2.set_xlabel("Rig Time (s)")
        ax2.set_ylabel("Error (RPM)")
        ax2.grid(True, alpha=0.3)
        if not math.isnan(rmse):
            ax2.text(
                0.015,
                0.92,
                f"Bias: {bias:+.2f} RPM | MAE: {mae:.2f} RPM | RMSE: {rmse:.2f} RPM",
                transform=ax2.transAxes,
                va="top",
                fontsize=9,
                bbox={"boxstyle": "round", "facecolor": "white", "alpha": 0.85, "edgecolor": "#cccccc"},
            )
        fig.tight_layout()
        fig.savefig(plot_path, dpi=150)
        plt.close(fig)
        print(f"  Plot saved   : {plot_path}")

    print("===============================================================\n")
    return merged_csv, plot_path


# =============================================================================
# CLI Subcommands
# =============================================================================
def cmd_list_ports(_args: argparse.Namespace) -> int:
    try:
        from serial.tools import list_ports
    except ImportError:
        print("pyserial is not installed. Run: pip install pyserial", file=sys.stderr)
        return 1

    ports = list(list_ports.comports())
    if not ports:
        print("No serial ports detected.")
        return 0
    for p in ports:
        print(f"{p.device}\t{p.description}\t{p.hwid}")
    return 0


def cmd_capture(args: argparse.Namespace) -> int:
    try:
        import serial
    except ImportError:
        print("pyserial is not installed. Run: pip install pyserial", file=sys.stderr)
        return 1

    if args.ble:
        try:
            import bleak  # noqa: F401
        except ImportError:
            print("bleak is required for --ble. Run: pip install bleak", file=sys.stderr)
            return 1

    steps: list[tuple[float, float]] | None = None
    if args.steps:
        steps = _parse_steps(args.steps)

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    rig_csv = out_dir / f"rig_log_{stamp}.csv"
    disc_csv = out_dir / f"disc_log_{stamp}.csv"

    if args.ble:
        asyncio.run(_ble_clear_buffer(args.ble_timeout))

    print(f"[SERIAL] Opening {args.port} at {args.baud} baud -> logging to {rig_csv}")
    ser = serial.Serial(args.port, args.baud, timeout=0.2)
    time.sleep(0.3)
    ser.reset_input_buffer()

    logger = RigSerialLogger(ser, rig_csv, echo=not args.quiet)
    logger.start()

    try:
        # Enable CSV telemetry mode on LilyGO
        ser.write(b"l1\n")
        ser.flush()
        time.sleep(0.2)

        if steps is not None:
            print(f"[SWEEP] Starting automated {len(steps)}-step sweep...")
            for idx, (rpm, dur_s) in enumerate(steps, start=1):
                cmd_str = "s\n" if rpm <= 0 else f"r{rpm:.1f}\n"
                print(f"[SWEEP {idx}/{len(steps)}] Target = {rpm:.1f} RPM for {dur_s:.1f} s")
                ser.write(cmd_str.encode("ascii"))
                ser.flush()
                end_t = time.monotonic() + dur_s
                while time.monotonic() < end_t:
                    time.sleep(min(0.2, max(0.01, end_t - time.monotonic())))
            print("[SWEEP] Complete.")
        else:
            print("[INTERACTIVE] Type LilyGO commands (e.g. '400', '800', 's') or 'quit' to finish:")
            while True:
                try:
                    user_line = input()
                except EOFError:
                    break
                if user_line.strip().lower() in {"q", "quit", "exit"}:
                    break
                ser.write((user_line.strip() + "\n").encode("ascii"))
                ser.flush()
    except KeyboardInterrupt:
        print("\n[INFO] Interrupted by user; stopping motor...")
    finally:
        try:
            ser.write(b"s\n")
            ser.flush()
            time.sleep(0.2)
            ser.write(b"l0\n")
            ser.flush()
            time.sleep(0.1)
        except Exception:
            pass
        logger.stop()
        ser.close()
        print(f"[SERIAL] Saved {logger.ir_rows} IR rows and {logger.stat_rows} STAT rows to {rig_csv}")

    if args.ble:
        print("[BLE] Waiting 1.5s for rotor coast-down before pulling disc buffer...")
        time.sleep(1.5)
        asyncio.run(_ble_pull_and_ack_flight(disc_csv, args.ble_timeout))
        run_sync(
            rig_csv=rig_csv,
            disc_csv=disc_csv,
            out_dir=out_dir,
            grid_hz=args.grid_hz,
            max_lag_s=args.max_lag_s,
            min_rpm_eval=args.min_rpm_eval,
            no_plot=args.no_plot,
        )

    return 0


def cmd_sync(args: argparse.Namespace) -> int:
    run_sync(
        rig_csv=Path(args.rig),
        disc_csv=Path(args.disc),
        out_dir=Path(args.out_dir) if args.out_dir else None,
        grid_hz=args.grid_hz,
        max_lag_s=args.max_lag_s,
        min_rpm_eval=args.min_rpm_eval,
        no_plot=args.no_plot,
    )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Log LilyGO rotating rig IR RPM, optionally capture QT Py BLE data, and sync timelines."
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    p_ports = subparsers.add_parser("list-ports", help="List available USB serial COM ports.")
    p_ports.set_defaults(func=cmd_list_ports)

    p_cap = subparsers.add_parser("capture", help="Capture LilyGO rig serial telemetry (and optionally QT Py BLE).")
    p_cap.add_argument("--port", required=True, help="LilyGO serial port (e.g. COM5 or /dev/ttyACM0).")
    p_cap.add_argument("--baud", type=int, default=115200, help="Serial baud rate (default: 115200).")
    p_cap.add_argument(
        "--out-dir",
        default=str(_default_out_dir()),
        help="Directory for rig/disc/synced outputs (default: Data Collection/Rig_Sync).",
    )
    p_cap.add_argument(
        "--steps",
        default=None,
        help="Automated RPM sweep as 'rpm:sec,...' (e.g. '400:8,800:8,1200:8,0:5'). Omit for interactive mode.",
    )
    p_cap.add_argument(
        "--ble",
        action="store_true",
        help="Also clear, pull, and ACK SmartFrisbee-ESP32 over BLE, then automatically run sync.",
    )
    p_cap.add_argument("--ble-timeout", type=float, default=15.0, help="BLE scan/connect timeout in seconds.")
    p_cap.add_argument("--grid-hz", type=float, default=100.0, help="Cross-correlation resample grid Hz (with --ble).")
    p_cap.add_argument("--max-lag-s", type=float, default=None, help="Optional max |offset| search bound in seconds.")
    p_cap.add_argument("--min-rpm-eval", type=float, default=50.0, help="Min rig RPM included in error metrics.")
    p_cap.add_argument("--no-plot", action="store_true", help="Skip saving PNG plot when auto-syncing.")
    p_cap.add_argument("--quiet", action="store_true", help="Suppress live 4 Hz console prints during capture.")
    p_cap.set_defaults(func=cmd_capture)

    p_sync = subparsers.add_parser("sync", help="Align an existing rig_log CSV with a disc 9-DoF CSV.")
    p_sync.add_argument("--rig", required=True, help="Path to rig_log_*.csv.")
    p_sync.add_argument("--disc", required=True, help="Path to QT Py disc CSV (Android export or capture --ble).")
    p_sync.add_argument("--out-dir", default=None, help="Output directory (defaults to rig_log folder).")
    p_sync.add_argument("--grid-hz", type=float, default=100.0, help="Cross-correlation resample rate in Hz.")
    p_sync.add_argument("--max-lag-s", type=float, default=None, help="Optional max |offset| search bound in seconds.")
    p_sync.add_argument("--min-rpm-eval", type=float, default=50.0, help="Min rig RPM included in error metrics.")
    p_sync.add_argument("--no-plot", action="store_true", help="Skip generating the PNG validation plot.")
    p_sync.set_defaults(func=cmd_sync)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
