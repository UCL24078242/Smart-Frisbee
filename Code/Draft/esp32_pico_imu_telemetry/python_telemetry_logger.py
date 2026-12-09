#!/usr/bin/env python3
"""
ESP32 IMU Telemetry Logger & Real-Time Monitor
Author: Third Year Engineering Project Assistant
Baud Rate: 115200

This script connects to the Adafruit QT Py ESP32 over USB-CDC/Serial,
captures real-time orientation and speed telemetry, logs data to CSV,
and prints live telemetry statistics in the terminal.
"""

import sys
import time
import csv
import argparse
from datetime import datetime

try:
    import serial
    import serial.tools.list_ports
except ImportError:
    print("[ERROR] 'pyserial' is not installed.")
    print("Install it using: pip install pyserial")
    sys.exit(1)


def find_esp32_port():
    """Auto-detect connected ESP32 / USB-Serial devices."""
    ports = list(serial.tools.list_ports.comports())
    for p in ports:
        desc = (p.description or "").lower()
        mfg = (p.manufacturer or "").lower()
        if any(keyword in desc or keyword in mfg for keyword in ["cp210", "ch340", "ch910", "usb", "uart", "esp32"]):
            return p.device
    if ports:
        return ports[0].device
    return None


def main():
    parser = argparse.ArgumentParser(description="Log ESP32 IMU Telemetry to CSV.")
    parser.add_argument("-p", "--port", type=str, default=None, help="Serial port (e.g., /dev/ttyUSB0, COM3)")
    parser.add_argument("-b", "--baud", type=int, default=115200, help="Baud rate (default: 115200)")
    parser.add_argument("-o", "--output", type=str, default=None, help="Output CSV filename")
    args = parser.parse_args()

    port = args.port or find_esp32_port()
    if not port:
        print("[ERROR] No serial port detected. Please specify using --port (e.g., /dev/ttyUSB0 or COM3)")
        sys.exit(1)

    timestamp_str = datetime.now().strftime("%Y%m%d_%H%M%S")
    csv_filename = args.output or f"imu_telemetry_{timestamp_str}.csv"

    print("=" * 65)
    print("      ESP32 6-Axis IMU Orientation & Speed Logger")
    print("=" * 65)
    print(f"Connecting to : {port} at {args.baud} baud")
    print(f"Logging to    : {csv_filename}")
    print("Press Ctrl+C to stop logging and save data.\n")

    try:
        ser = serial.Serial(port, args.baud, timeout=1.0)
        time.sleep(2.0)  # Allow ESP32 time to reboot/settle
        ser.reset_input_buffer()

        # Switch ESP32 telemetry to CSV mode (Mode 1) by sending 'm'
        print("[INFO] Sending command to switch ESP32 to CSV Telemetry Mode...")
        ser.write(b'm')
        time.sleep(0.1)

    except serial.SerialException as e:
        print(f"[ERROR] Failed to open serial port {port}: {e}")
        sys.exit(1)

    fieldnames = [
        "millis", "roll", "pitch", "yaw",
        "a_lin_x", "a_lin_y", "a_lin_z",
        "vel_x", "vel_y", "vel_z", "speed",
        "mag_spin_dps", "mag_spin_rpm", "mag_spin_hz", "gyro_spin_dps"
    ]

    with open(csv_filename, mode="w", newline="") as csv_file:
        writer = csv.writer(csv_file)
        writer.writerow(fieldnames)

        sample_count = 0
        start_time = time.time()

        try:
            while True:
                line = ser.readline().decode("utf-8", errors="replace").strip()
                if not line:
                    continue

                # Filter out boot and debug messages
                if line.startswith("[") or line.startswith("=") or line.startswith("Gyro") or line.startswith("Initial") or line.startswith("MMC"):
                    print(f"  {line}")
                    continue

                # Check if this is a valid comma-separated telemetry line
                tokens = [t.strip() for t in line.split(",")]
                if len(tokens) in (11, 15):
                    try:
                        floats = [float(x) for x in tokens]
                        writer.writerow(floats)
                        sample_count += 1

                        if sample_count % 20 == 0:
                            elapsed = time.time() - start_time
                            rate = sample_count / elapsed if elapsed > 0 else 0
                            roll, pitch, yaw = floats[1], floats[2], floats[3]
                            speed = floats[10]
                            spin_str = f" | MagSpin: {floats[11]:6.1f}°/s ({floats[12]:5.1f} RPM)" if len(floats) >= 15 else ""
                            print(f"\r[LOGGING] Samples: {sample_count:5d} | Roll: {roll:6.1f}° | Pitch: {pitch:6.1f}° | Yaw: {yaw:6.1f}° | Speed: {speed:5.2f} m/s{spin_str} | Rate: {rate:4.1f} Hz", end="", flush=True)

                    except ValueError:
                        pass
                elif "Roll_deg:" in line:
                    # In case it's in Serial Plotter mode, send 'm' to cycle to CSV mode
                    ser.write(b'm')
                    time.sleep(0.05)

        except KeyboardInterrupt:
            print(f"\n\n[INFO] Stopped logging. Total samples saved: {sample_count} to {csv_filename}")
        finally:
            ser.close()


if __name__ == "__main__":
    main()
