# LilyGO T-Display-S3: iFlight XING 3600KV BLDC Test Rig Controller

Dedicated firmware ([`bldc_test_rig_controller.ino`](./bldc_test_rig_controller.ino)) specifically configured for the **LilyGO T-Display-S3 (ESP32-S3)** to safely control an **iFlight XING 3600KV BLDC motor** via a standard PWM Electronic Speed Controller (ESC) for IMU and magnetometer characterization on a rotating test rig.

---

## 1. Hardware Pinout & Wiring (LilyGO T-Display-S3)

The LilyGO T-Display-S3 uses an 8-bit parallel bus for its onboard 1.9" LCD (consuming GPIOs 5–9 and 38–48). The pins below are mapped to safe, accessible header pins that avoid all display conflicts and work on both touch and non-touch boards.

> **CRITICAL WIRING & SAFETY RULES:**
> 1. **Common Ground:** Connect **ESC Signal Ground (Black/Brown)** to a **LilyGO `GND` pin**. Without a shared reference ground, the PWM signal will float and cause motor jitter.
> 2. **Power Isolation:** While the LilyGO board is powered via USB-C from your computer, **leave the ESC's middle 5V BEC wire (Red) disconnected** (connect only Signal + Ground).

| Signal | ESC / Sensor Wire | LilyGO T-Display-S3 Pin | Notes |
| :--- | :--- | :--- | :--- |
| **ESC PWM Signal** | White / Yellow / Orange | **Header `IO10`** | Hardware LEDC 50 Hz servo PWM (`1000–2000 µs`) |
| **ESC Signal Ground** | Black / Brown | **`GND`** | Must share ground with LilyGO board |
| **Potentiometer (Optional)** | Wiper (Center Pin) | **Header `IO1`** (ADC1) | Located directly beside `3V3` & `GND` on the 12-pin header |
| **Tachometer (Optional)** | IR / Hall Pulse Output | **Header `IO2`** | Hardware interrupt pin with internal pull-up |
| **Emergency STOP / Arm** | Onboard Button | **Onboard `IO14`** (Key Button) | Physical benchtop button on the board itself |
| **Speed Step / Sweep** | Onboard Button | **Onboard `IO0`** (Boot Button) | Physical benchtop button on the board itself |

---

## 2. Arduino IDE Board Settings

In the Arduino IDE (v2.x or v1.8.x), select:
* **Board:** `ESP32S3 Dev Module` (or `LilyGo T-Display-S3`)
* **USB CDC On Boot:** **`Enabled`** *(Essential for Serial Monitor output over USB-C)*
* **Flash Mode:** `QIO 80MHz`
* **Flash Size:** `16MB (128Mb)`
* **Partition Scheme:** `16M Flash (3MB APP/9.9MB FATFS)` or `Default 4MB with spiffs`
* **PSRAM:** `OPI PSRAM`

---

## 3. Onboard 1.9" Color Display Dashboard

The sketch includes a high-contrast real-time dashboard rendered on the onboard ST7789 LCD ($320 \times 170$):
* **State Badge:** Displays **`DISARMED (LOCKED)`** (Red), **`ARMED: MANUAL`** (Green), **`ARMED: AUTO SWEEP`** (Cyan), or **`ARMED: POTENTIOMETER`** (Orange).
* **Live Throttle:** Exact PWM microsecond readout (e.g. `1125 us`) and throttle percentage (`12.5%`).
* **Velocity Metrics:** Real-time angular velocity ($\text{deg/s}$) and rig RPM (from optical/Hall tachometer or open-loop KV model).
* **Power Bar Gauge:** Horizontal bar showing active throttle relative to the soft limit.

### Enabling the Display in `TFT_eSPI`:
If you want to use the display:
1. Install Bodmer's **`TFT_eSPI`** library via the Arduino Library Manager.
2. In your Arduino libraries folder (`Documents/Arduino/libraries/TFT_eSPI/User_Setup_Select.h`):
   - Comment out: `//#include <User_Setup.h>`
   - Uncomment: `#include <User_Setups/Setup206_LilyGo_T_Display_S3.h>`
3. Set `#define ENABLE_TFT_DISPLAY 1` at the top of [`bldc_test_rig_controller.ino`](./bldc_test_rig_controller.ino).

*(If running without the display or without `TFT_eSPI` installed, set `#define ENABLE_TFT_DISPLAY 0` or leave as is; the code auto-detects `TFT_eSPI` and compiles cleanly in headless mode).*

---

## 4. Onboard Physical Buttons

* **Button 2 (`IO14`, Bottom Button):**
  * **When motor is running or armed:** Immediate **EMERGENCY STOP** (drops output to `1000 µs` / 0%).
  * **When disarmed:** Instantly **Arms** the motor in manual mode.
* **Button 1 (`IO0`, Top / Boot Button):**
  * **When armed:** Steps target pulse width by **`+10 µs`** (`+1%` throttle), cycling back to idle once reaching the soft maximum ceiling.

---

## 5. Serial Monitor Commands (`115200` Baud, `Newline`)

| Command | Example | Description |
| :--- | :--- | :--- |
| **`s`** / **`0`** / **`SPACE`** | `s` | **EMERGENCY STOP** — Bypasses ramp and immediately cuts output to `1000 µs` |
| **`a`** | `a` | **Arm** ESC in Serial Manual Mode (`1000 µs`) |
| **`d`** | `d` | **Disarm** and lock ESC at `1000 µs` |
| **`<0..100>`** | `12.5` | Ramp smoothly to target **throttle percentage** (`12.5%` $\rightarrow$ `1125 µs`) |
| **`u<1000..2000>`** | `u1085` | Ramp smoothly to exact **PWM pulse width in microseconds** (`1085 µs`) |
| **`w<deg_per_s>`** | `w4000` | Ramp to estimated rig angular velocity in **`deg/s`** (e.g. `4000 deg/s` = `667 RPM`) |
| **`+`** / **`-`** | `+` | Step pulse width up/down by **`5 µs`** (`±0.5%` throttle) |
| **`.`** / **`,`** | `.` | Fine-tune pulse width up/down by **`1 µs`** (`±0.1%` throttle) |
| **`r`** | `r` | Run **5-step automated plateau sweep** (`1065` $\rightarrow$ `1220 µs`, holding 5 s per step) |
| **`p`** | `p` | Toggle **Potentiometer Mode** on `IO1` (requires turning knob to `<2%` first to unlock) |
| **`m<5..100>`** | `m50` | Change the **Soft Max Throttle Limit** (defaults to `35%` for initial rig safety) |
| **`k<10..2000>`** | `k150` | Set acceleration/deceleration **slew rate** in `µs/s` (default `150 µs/s`) |
| **`t`** | `t` | Toggle live serial telemetry output on/off |
| **`l`** | `l` | Toggle between human-readable Dashboard and **Arduino Serial Plotter** format |
| **`c`** | `c` | Interactive **ESC Endpoint Calibration** (`2000 µs` $\rightarrow$ `1000 µs`) |
| **`h`** / **`?`** | `h` | Print the interactive help menu |

---

## 6. PC Serial Logger (CSV Recording)

[`bldc_serial_logger.py`](./bldc_serial_logger.py) lets you record timestamped BLDC RPM telemetry to a CSV file while still sending interactive motor commands (`500`, `1500`, `v6.0`, `s`, `c`, `h`, etc.) from the same terminal (close the Arduino Serial Monitor first so the COM port is free).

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

- **Interactive control:** Type any firmware command (`500`, `1500`, `v6.0`, `c`, `s`, `h`, etc.) directly in the logger terminal and press **Enter**. Every command sent is recorded as a `command` row in the CSV timeline. Type `quit`/`exit` or press `Ctrl+C` to stop logging.
- **Pulse display:** By default (`--quiet-pulses`), per-revolution `[IR HIGH]` lines are still logged to CSV (unless `--telemetry-only` is passed) without flooding the terminal. Pass `--no-quiet-pulses` to print them live.

### Syncing with QT Py ESP32 Frisbee CSVs

Use [`Analysis/sync_bldc_frisbee.py`](../../Analysis/sync_bldc_frisbee.py) from the repo root to automatically align the BLDC log with a Frisbee flight CSV (via cross-correlation, spin-up detection, or manual offset) and export a merged CSV and optional comparison plot:

```bash
python Analysis/sync_bldc_frisbee.py bldc_rpm_log_20261215_120844.csv "Data Collection/8Dec/Rotating_Rig/smart_frisbee_raw_flight_01_20261208_141037.csv" --plot-out sync_check.png
```

