#!/usr/bin/env python3
"""
PC Serial Logger & Interactive Terminal for the LilyGO T-Display-S3 BLDC Test Rig.

Connects to the ESP32-S3 running `bldc_test_rig_controller.ino` (XING-C 3600KV),
`bldc_test_rig_controller_240kv_turnigy60a.ino`, or
`bldc_test_rig_controller_no_pid.ino` over USB-C Serial (115200 baud), timestamps
incoming RPM telemetry and IR pulse events against the PC clock, logs them to
CSV, and forwards interactive motor commands from the terminal (e.g., `500`,
`1500`, `s`, `c`) while recording those commands in the CSV timeline.
"""

from __future__ import annotations

import argparse
import csv
from datetime import datetime
from pathlib import Path
import re
import sys
import threading
import time
from typing import Any

try:
    import serial
    import serial.tools.list_ports
except ImportError:
    serial = None  # type: ignore[assignment]


CSV_FIELDNAMES: tuple[str, ...] = (
    "pc_timestamp_iso",
    "pc_epoch_ms",
    "elapsed_ms",
    "event_type",
    "measured_rpm",
    "target_rpm",
    "esc_pwm_us",
    "pid_integral_us",
    "pulse_count",
    "instant_rpm",
    "note",
)

# Supports both PID sketches (line 792 / 896):
#   Measured RPM: %6.1f | Target RPM: %6.1f | ESC PWM: %6.1f us | Int: %+5.1f us | Count: %lu
# and the no-PID sketch (line 708):
#   Measured RPM: %6.1f | Target RPM: %6.1f | ESC PWM: %4u us | Total Count: %lu
TELEMETRY_RE = re.compile(
    r"^Measured RPM:\s+([-+]?\d+(?:\.\d+)?)\s+\|\s+"
    r"Target RPM:\s+([-+]?\d+(?:\.\d+)?)\s+\|\s+"
    r"ESC PWM:\s+([-+]?\d+(?:\.\d+)?)\s+us\s+\|\s+"
    r"(?:Int:\s+([-+]?\d+(?:\.\d+)?)\s+us\s+\|\s+)?"
    r"(?:Total\s+)?Count:\s+(\d+)$"
)

# Per-pulse IR log in all BLDC test rig sketches:
#   [IR HIGH] Total Count: %lu | Instant RPM: %.1f
IR_PULSE_RE = re.compile(
    r"^\[IR HIGH\]\s+Total Count:\s+(\d+)\s+\|\s+Instant RPM:\s+([-+]?\d+(?:\.\d+)?)$"
)

ESP_PORT_KEYWORDS: tuple[str, ...] = (
    "espressif",
    "jtag",
    "cdc",
    "cp210",
    "ch340",
    "ch910",
    "usb",
    "uart",
    "esp32",
)
ESPRESSIF_VID = 0x303A


def require_pyserial() -> None:
    """Exit with an actionable message if pyserial is not installed."""
    if serial is None:
        print("[ERROR] 'pyserial' is not installed.")
        print("Install it using: pip install pyserial")
        sys.exit(1)


def parse_serial_line(line: str) -> dict[str, Any] | None:
    """Parse one stripped serial line from the BLDC test rig firmware.

    Returns a dictionary containing `event_type` and extracted numeric fields for
    recognized telemetry or IR pulse lines, or `None` for other lines.
    """
    text = line.strip()
    if not text:
        return None

    tel_match = TELEMETRY_RE.match(text)
    if tel_match:
        return {
            "event_type": "telemetry",
            "measured_rpm": float(tel_match.group(1)),
            "target_rpm": float(tel_match.group(2)),
            "esc_pwm_us": float(tel_match.group(3)),
            "pid_integral_us": float(tel_match.group(4)) if tel_match.group(4) is not None else "",
            "pulse_count": int(tel_match.group(5)),
        }

    ir_match = IR_PULSE_RE.match(text)
    if ir_match:
        return {
            "event_type": "ir_pulse",
            "pulse_count": int(ir_match.group(1)),
            "instant_rpm": float(ir_match.group(2)),
        }

    return None


def list_available_ports() -> list[Any]:
    """Return all serial ports discovered by pyserial."""
    require_pyserial()
    return list(serial.tools.list_ports.comports())


def print_available_ports() -> None:
    """Print detected serial ports with USB metadata."""
    ports = list_available_ports()
    if not ports:
        print("No serial ports detected.")
        return

    print("Detected serial ports:")
    for p in ports:
        vid_pid = (
            f"{p.vid:04X}:{p.pid:04X}"
            if p.vid is not None and p.pid is not None
            else "N/A"
        )
        desc = p.description or "N/A"
        mfg = p.manufacturer or "N/A"
        print(f"  {p.device:<10} | VID:PID={vid_pid} | Desc={desc} | Mfg={mfg}")


def find_esp32_port() -> str | None:
    """Auto-detect an ESP32-S3 / LilyGO USB-CDC or USB-Serial port."""
    ports = list_available_ports()
    for p in ports:
        if p.vid == ESPRESSIF_VID:
            return p.device
    for p in ports:
        desc = (p.description or "").lower()
        mfg = (p.manufacturer or "").lower()
        if any(kw in desc or kw in mfg for kw in ESP_PORT_KEYWORDS):
            return p.device
    if ports:
        return ports[0].device
    return None


def format_csv_row(
    start_perf: float,
    event_type: str,
    *,
    measured_rpm: float | str = "",
    target_rpm: float | str = "",
    esc_pwm_us: float | str = "",
    pid_integral_us: float | str = "",
    pulse_count: int | str = "",
    instant_rpm: float | str = "",
    note: str = "",
) -> list[Any]:
    """Build a timestamped CSV row aligned to the PC wall clock and perf_counter."""
    now_dt = datetime.now()
    pc_timestamp_iso = now_dt.isoformat(timespec="milliseconds")
    pc_epoch_ms = int(now_dt.timestamp() * 1000)
    elapsed_ms = round((time.perf_counter() - start_perf) * 1000.0, 3)
    return [
        pc_timestamp_iso,
        pc_epoch_ms,
        elapsed_ms,
        event_type,
        measured_rpm,
        target_rpm,
        esc_pwm_us,
        pid_integral_us,
        pulse_count,
        instant_rpm,
        note,
    ]


def build_arg_parser() -> argparse.ArgumentParser:
    """Create the CLI argument parser."""
    parser = argparse.ArgumentParser(
        description=(
            "Log timestamped BLDC test rig telemetry to CSV while keeping an "
            "interactive terminal open for motor commands."
        )
    )
    parser.add_argument(
        "-p",
        "--port",
        type=str,
        default=None,
        help="Serial port (e.g., COM3 or /dev/ttyACM0). Auto-detected if omitted.",
    )
    parser.add_argument(
        "-b",
        "--baud",
        type=int,
        default=115200,
        help="Serial baud rate (default: 115200).",
    )
    parser.add_argument(
        "-o",
        "--output",
        type=str,
        default=None,
        help="Output CSV path (default: bldc_rpm_log_YYYYMMDD_HHMMSS.csv).",
    )
    parser.add_argument(
        "--list-ports",
        action="store_true",
        help="List all detected serial ports and exit.",
    )
    parser.add_argument(
        "--telemetry-only",
        action="store_true",
        help="Skip per-pulse [IR HIGH] rows and log only 4 Hz telemetry and command events.",
    )
    parser.add_argument(
        "--stop-on-exit",
        action="store_true",
        help="Send emergency stop ('s') to the ESC before closing the serial port.",
    )
    parser.add_argument(
        "--quiet-pulses",
        action=argparse.BooleanOptionalAction,
        default=True,
        help=(
            "Suppress terminal printing of [IR HIGH] pulse lines while still logging "
            "them to CSV (default: enabled). Use --no-quiet-pulses to print them."
        ),
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)

    require_pyserial()

    if args.list_ports:
        print_available_ports()
        return 0

    port = args.port or find_esp32_port()
    if not port:
        print("[ERROR] No serial port detected. Use --list-ports or specify --port COMx.")
        return 1

    timestamp_str = datetime.now().strftime("%Y%m%d_%H%M%S")
    output_path = Path(args.output) if args.output else Path(f"bldc_rpm_log_{timestamp_str}.csv")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    print("=" * 68)
    print("  LilyGO T-Display-S3 BLDC Test Rig Serial Logger")
    print("=" * 68)
    print(f"Port          : {port} @ {args.baud} baud")
    print(f"CSV Output    : {output_path.resolve()}")
    print(f"IR Pulses CSV : {'skipped (--telemetry-only)' if args.telemetry_only else 'logged'}")
    print("Commands      : Type firmware commands (e.g. 500, 1000, s, c, h)")
    print("                Type 'quit'/'exit' or press Ctrl+C to stop.")
    print("=" * 68)

    try:
        ser = serial.Serial(
            port,
            args.baud,
            timeout=0.2,
            dsrdtr=False,
            rtscts=False,
        )
    except serial.SerialException as exc:
        print(f"[ERROR] Failed to open serial port {port}: {exc}")
        return 1

    start_perf = time.perf_counter()
    stop_event = threading.Event()
    csv_lock = threading.Lock()
    ser_lock = threading.Lock()
    print_lock = threading.Lock()

    def write_csv_row(row: list[Any]) -> None:
        with csv_lock:
            writer.writerow(row)
            csv_file.flush()

    def safe_print(msg: str) -> None:
        with print_lock:
            print(msg, flush=True)

    with output_path.open(mode="w", newline="", encoding="utf-8") as csv_file:
        writer = csv.writer(csv_file)
        writer.writerow(CSV_FIELDNAMES)
        csv_file.flush()

        def serial_reader_worker() -> None:
            while not stop_event.is_set():
                try:
                    raw = ser.readline()
                except serial.SerialException as exc:
                    if not stop_event.is_set():
                        safe_print(f"\n[SERIAL ERROR] {exc}")
                        stop_event.set()
                    break

                if not raw:
                    continue

                line = raw.decode("utf-8", errors="replace").strip()
                if not line:
                    continue

                parsed = parse_serial_line(line)
                if parsed is not None:
                    if parsed["event_type"] == "telemetry":
                        row = format_csv_row(
                            start_perf,
                            "telemetry",
                            measured_rpm=parsed["measured_rpm"],
                            target_rpm=parsed["target_rpm"],
                            esc_pwm_us=parsed["esc_pwm_us"],
                            pid_integral_us=parsed["pid_integral_us"],
                            pulse_count=parsed["pulse_count"],
                        )
                        write_csv_row(row)
                        safe_print(f"[ESP] {line}")
                    elif parsed["event_type"] == "ir_pulse":
                        if not args.telemetry_only:
                            row = format_csv_row(
                                start_perf,
                                "ir_pulse",
                                pulse_count=parsed["pulse_count"],
                                instant_rpm=parsed["instant_rpm"],
                            )
                            write_csv_row(row)
                        if not args.quiet_pulses:
                            safe_print(f"[ESP] {line}")
                else:
                    safe_print(f"[ESP] {line}")

        reader_thread = threading.Thread(
            target=serial_reader_worker,
            name="bldc-serial-reader",
            daemon=True,
        )
        reader_thread.start()

        try:
            while not stop_event.is_set():
                try:
                    cmd = input()
                except EOFError:
                    break
                except KeyboardInterrupt:
                    break

                cmd_stripped = cmd.strip()
                if cmd_stripped.lower() in {"quit", "exit"}:
                    break

                payload = (cmd_stripped + "\n").encode("utf-8")
                with ser_lock:
                    if ser.is_open:
                        ser.write(payload)
                        ser.flush()

                note_text = cmd_stripped if cmd_stripped else "<ENTER>"
                write_csv_row(format_csv_row(start_perf, "command", note=note_text))
                safe_print(f"[TX] {note_text}")
        finally:
            if args.stop_on_exit:
                try:
                    with ser_lock:
                        if ser.is_open:
                            ser.write(b"s\n")
                            ser.flush()
                    write_csv_row(
                        format_csv_row(start_perf, "command", note="s (stop-on-exit)")
                    )
                    safe_print("[TX] s (stop-on-exit)")
                    time.sleep(0.1)
                except serial.SerialException:
                    pass

            stop_event.set()
            try:
                if ser.is_open:
                    ser.close()
            except serial.SerialException:
                pass
            reader_thread.join(timeout=1.0)

    print(f"\n[DONE] Saved BLDC log to: {output_path.resolve()}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
