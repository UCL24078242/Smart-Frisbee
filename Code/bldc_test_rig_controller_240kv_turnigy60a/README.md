# LilyGO T-Display-S3: BDUAV 2204 240KV & Turnigy PLUSH-60A BLDC Controller

Dedicated firmware ([`bldc_test_rig_controller_240kv_turnigy60a.ino`](./bldc_test_rig_controller_240kv_turnigy60a.ino)) configured for the **LilyGO T-Display-S3 (ESP32-S3)** to control a **BDUAV 2204 240KV BLDC motor** via a **Turnigy PLUSH-60A** (or **PLUSH-60A-OPTO**) Electronic Speed Controller (ESC) with closed-loop IR tachometer PID feedback.

---

## 1. Hardware Pinout & Wiring (LilyGO T-Display-S3)

The LilyGO T-Display-S3 uses an 8-bit parallel bus for its built-in ST7789 1.9" LCD (GPIOs 5–9, 15, and 38–48). The sketch drives this display directly using register writes—**no external `TFT_eSPI` library is required**.

| Signal | ESC / Sensor Wire | LilyGO T-Display-S3 Pin | Notes |
| :--- | :--- | :--- | :--- |
| **IR Line Tracker** | Digital Pulse Output | **Header `GPIO 1`** | Hardware interrupt (`CHANGE`) with `INPUT_PULLUP` |
| **ESC PWM Signal** | White / Yellow / Orange | **Header `GPIO 2`** | 50 Hz 14-bit LEDC PWM (`1000–2000 µs`) |
| **ESC Signal Ground** | Black / Brown | **`GND`** | **Mandatory common ground** with LilyGO board |
| **Emergency STOP / Re-Arm** | Onboard Button | **Onboard `GPIO 14`** | Stops motor immediately or re-arms at `1000 µs` for 3 s |

> **CRITICAL WIRING & POWER RULES (Turnigy PLUSH-60A Manual):**
> 1. **Common Ground:** Connect the ESC signal ground wire (Black/Brown) to a LilyGO `GND` pin to prevent floating PWM signals and erratic throttle behavior.
> 2. **BEC Isolation (`PLUSH-60A` vs `PLUSH-60A-OPTO`):**
>    - The standard **Turnigy PLUSH-60A** has a built-in `5V/3A` Switch BEC on the middle red receiver wire. While the LilyGO T-Display-S3 is powered over USB-C, **leave the middle red 5V wire disconnected** (connect only PWM Signal + Ground).
>    - The **Turnigy PLUSH-60A-OPTO** has no built-in BEC (`N/A`), so no 5V conflict exists, though Signal + Ground must still be connected.
> 3. **Battery / Supply Voltage (`2S–6S` LiPo):**
>    - Per the Turnigy PLUSH-60A specifications, the ESC supports **2–6 Li-ion/Li-poly cells (`7.4 V – 22.2 V`)**.
>    - Firmware defaults to `supplyVoltage = 12.0 V` (`3S LiPo` / 12 V bench PSU, giving a theoretical maximum of `240 KV × 12 V = 2880 RPM`). **Do not power the ESC at `6.0 V`**—the Turnigy ESC will emit the abnormal input-voltage alert tone or immediately trigger Low-Voltage Cut-Off (`3.15 V/cell` default).

---

## 2. Arduino IDE Board Settings

In the Arduino IDE, select:
* **Board:** `ESP32S3 Dev Module` (or `LilyGo T-Display-S3`)
* **USB CDC On Boot:** `Enabled` *(recommended; sketch also supports `Disabled` via `HWCDC`)*
* **Flash Mode:** `QIO 80MHz`
* **Flash Size:** `16MB (128Mb)`
* **PSRAM:** `OPI PSRAM`

---

## 3. Turnigy PLUSH-60A Startup, Alert Tones & Timing

### Normal Startup Sequence
On boot, the controller immediately outputs `1000 µs` (0% throttle) on `GPIO 2` for **5 seconds** (`ESC_ARM_DELAY_MS`) before spinning up to the initial `targetRpm` (`500 RPM`, unless `GPIO 14` is held LOW):
1. Special power-OK tone **`♪123`** is emitted.
2. **`N` short beeps** indicate the detected number of LiPo cells (e.g., 3 beeps for 3S / ~12 V).
3. A final **long `beep-----`** confirms self-test OK and the ESC is armed.

### Alert Tones & Troubleshooting (from Turnigy Manual)
| Beep Pattern | Meaning | Action |
| :--- | :--- | :--- |
| `"beep-beep-, beep-beep-"` (~1 s interval) | Input voltage abnormal (too high or too low) | Verify 2S–6S supply (`7.4 V – 22.2 V`); do not run at 6 V |
| `"beep-, beep-, beep-"` (~2 s interval) | Throttle signal abnormal / lost | Check `GPIO 2` signal wire and shared `GND` connection |
| Rapid `"beep-, beep-, beep-"` (~0.25 s interval) | Throttle not at bottom (`1000 µs`) on power-up | Ensure `1000 µs` is present before powering ESC, or run `k` calibration |
| `beep-beep-` followed by **`♪56712`** | ESC entered Program Mode (throttle channel reversed / high on boot) | Disconnect ESC power immediately; check PWM polarity and re-calibrate with `k` |
| Motor stutters on startup / loses sync | Low timing (`3.75°` default) with 14-pole outrunner | The BDUAV 2204 is a multi-pole outrunner; if startup stutters, program ESC **Timing** to **Medium (`15°`)** per Page 4 of the manual |

---

## 4. ESC Throttle Range Calibration (`k` Command)

Per Page 3 of the Turnigy manual (*Throttle Range Setting*), calibrate the ESC endpoints whenever using a new controller or ESC:
1. Open the Serial Monitor (`115200` baud, **Newline** line ending).
2. Type **`k`** and press **Enter** (motor stops and outputs `1000 µs`).
3. **Disconnect power/battery** from the Turnigy 60A ESC, then press **Enter** in Serial Monitor (sketch outputs `2000 µs` MAX throttle).
4. **Connect power to the ESC**, wait ~2 seconds for **`"Beep-Beep-"`** (confirming highest throttle point), and **immediately press Enter** (or press the `GPIO 14` button) within 5 seconds—before the ESC enters Program Mode.
5. The sketch drops to **`1000 µs`** MIN throttle and waits 4 seconds while the ESC emits the cell-count beeps followed by a long **`"Beep-"`** confirming the lowest point.

---

## 5. Serial Monitor Commands (`115200` Baud, `Newline`)

| Command | Example | Description |
| :--- | :--- | :--- |
| **`<number>`** | `1000` | Set target RPM directly (soft-starts and tracks via PID if enabled) |
| **`r<rpm>`** | `r1200` | Set target RPM |
| **`t<0..100>`** | `t25` | Switch to Open-Loop and set throttle percentage (`0–100%`) |
| **`u<1000..2000>`** | `u1200` | Switch to Open-Loop and set raw ESC PWM in microseconds |
| **`+`** / **`-`** | `+` | Step ESC PWM pulse width up/down by `20 µs` |
| **`c`** | `c` | Toggle **Closed-Loop IR PID** vs **Open-Loop 240KV** feedforward (bumpless transfer) |
| **`k`** | `k` | Run interactive **Turnigy PLUSH-60A Throttle Range Calibration** |
| **`p<kp>`** / **`i<ki>`** / **`d<kd>`** | `p0.12` | Tune PID gains live (defaults: `Kp=0.12`, `Ki=0.25`, `Kd=0.000`) |
| **`v<volts>`** | `v12.0` | Set supply voltage for KV feedforward & max-RPM clamping (`0.1–26.0 V`, default `12.0 V`) |
| **`s`** or **`0`** | `s` | **EMERGENCY STOP** — immediately cuts PWM to `1000 µs` |
| **`h`** or **`?`** | `h` | Print the interactive help menu |

---

## 6. PC Serial Logger (CSV Recording)

[`bldc_serial_logger.py`](./bldc_serial_logger.py) lets you record timestamped BLDC RPM telemetry to a CSV file while still sending interactive motor commands (`500`, `1000`, `s`, `c`, etc.) from the same terminal (close the Arduino Serial Monitor first so the COM port is free).

### Prerequisites

```bash
pip install pyserial
```

### Usage

```bash
# Auto-detect the LilyGO ESP32-S3 port and log to bldc_rpm_log_YYYYMMDD_HHMMSS.csv
python bldc_serial_logger.py

# List available serial ports
python bldc_serial_logger.py --list-ports

# Specify port, output file, only log 4 Hz telemetry, and stop motor on exit
python bldc_serial_logger.py --port COM3 --output rig_run_01.csv --telemetry-only --stop-on-exit
```

- **Interactive control:** Type any firmware command (`500`, `1000`, `c`, `s`, `h`, etc.) directly in the logger terminal and press **Enter**. Every command sent is recorded as a `command` row in the CSV timeline. Type `quit`/`exit` or press `Ctrl+C` to stop logging.
- **Pulse display:** By default (`--quiet-pulses`), per-revolution `[IR HIGH]` lines are still logged to CSV (unless `--telemetry-only` is passed) without flooding the terminal. Pass `--no-quiet-pulses` to print them live.

### CSV Output Columns

| Column | Description |
| :--- | :--- |
| `pc_timestamp_iso` | Local PC wall-clock timestamp (ISO-8601 with milliseconds) |
| `pc_epoch_ms` | PC Unix epoch timestamp in milliseconds |
| `elapsed_ms` | Milliseconds elapsed since the logger started (`perf_counter`) |
| `event_type` | `telemetry` (4 Hz summary), `ir_pulse` (per-revolution IR trigger), or `command` (sent TX command) |
| `measured_rpm`, `target_rpm`, `esc_pwm_us`, `pid_integral_us`, `pulse_count` | Parsed from the 4 Hz `Measured RPM` telemetry lines (`pulse_count` is also populated for `ir_pulse`) |
| `instant_rpm` | Parsed from `[IR HIGH]` lines (`ir_pulse` rows only) |
| `note` | Command text sent for `command` rows |

Because the Frisbee sensor CSVs exported by the Android app include a recording start timestamp in their filename (`smart_frisbee_raw_flight_XX_YYYYMMDD_HHMMSS.csv`) and relative `timestamp_ms` offsets, `pc_timestamp_iso` / `pc_epoch_ms` provides a wall-clock timeline to align the BLDC RPM steps and steady-state RPM against Frisbee test runs.

### Syncing with QT Py ESP32 Frisbee CSVs

Use [`Analysis/sync_bldc_frisbee.py`](../../Analysis/sync_bldc_frisbee.py) from the repo root to automatically align the BLDC log with a Frisbee flight CSV (via cross-correlation, spin-up detection, or manual offset) and export a merged CSV and optional comparison plot:

```bash
python Analysis/sync_bldc_frisbee.py bldc_rpm_log_20261215_120844.csv "Data Collection/8Dec/Rotating_Rig/smart_frisbee_raw_flight_01_20261208_141037.csv" --plot-out sync_check.png
```

