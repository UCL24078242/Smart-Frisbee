# ESP32-PICO 6-Axis IMU Orientation & Speed Telemetry

Firmware and telemetry suite for the **Adafruit QT Py ESP32 (ESP32-PICO-V3-02)** interfaced with a 6-axis IMU via the onboard **STEMMA QT / Qwiic** connector.

Developed in accordance with the system specification: `esp32_pico_imu_orientation_and_speed_telemetry.md`.

---

## 1. System Features

* **Real-Time Attitude Fusion:** 6-Axis Complementary Filter ($\alpha = 0.98$) fusing accelerometer static gravity tilt and integrated gyroscope angular rates to compute real-time **Roll**, **Pitch**, and **Relative Yaw**.
* **3D Gravity Projection & Cancellation:** Resolves and isolates pure dynamic linear acceleration $\vec{a}_{\text{lin}}$ by projecting Earth's gravity vector ($\vec{g} = 9.80665 \text{ m/s}^2$) into the rotating sensor reference frame.
* **Trapezoidal Numerical Integration:** Computes 3D linear velocity ($v_x, v_y, v_z$) and total scalar **Speed** ($m/s$ and $km/h$) running at a deterministic 100 Hz physics loop ($\Delta t = 10\text{ ms}$).
* **Zero-Velocity Updates (ZUPT) & Drift Suppression:** Detects stationary states using combined acceleration and angular velocity thresholding to eliminate exponential integration drift when resting.
* **Dual Telemetry Modes:** Out-of-the-box compatibility with the **Arduino Serial Plotter** (`Ctrl + Shift + L`), raw CSV data export, and terminal dashboard.
* **Plug-and-Play STEMMA QT:** Hardware I2C on GPIO 22 (SDA) and GPIO 23 (SCL) running at 400 kHz fast mode.
* **Multi-Sensor Support:** Native preprocessor toggle for **MPU-6050**, **LSM6DSOX**, and **LSM6DS33 / LSM6DS3TR-C**.

---

## 2. Hardware Architecture & Pinout

```
+-------------------------------------------------------------------------+
|                  Adafruit QT Py ESP32 (ESP32-PICO-V3-02)                |
|                                                                         |
|   [ 3.3V Power Rail ] --------------> STEMMA QT Pin 1 (3.3V VCC)        |
|   [ Common Ground   ] --------------> STEMMA QT Pin 2 (GND)             |
|   [ Hardware SCL    ] (GPIO 23) ----> STEMMA QT Pin 3 (SCL)             |
|   [ Hardware SDA    ] (GPIO 22) ----> STEMMA QT Pin 4 (SDA)             |
|                                                                         |
|   [ USB-C / UART    ] --------------> Host PC (115200 Baud Telemetry)   |
+-------------------------------------------------------------------------+
```

Connect any STEMMA QT / Qwiic 6-axis IMU directly to the QT Py using a 4-pin JST-SH cable. No soldering or external pull-up resistors required.

---

## 3. Arduino IDE Setup Guide

### Step 1: Install ESP32 Board Package
1. Open **Arduino IDE** (v1.8.x or v2.x).
2. Go to **File -> Preferences**.
3. In **Additional boards manager URLs**, add:
   ```
   https://raw.githubusercontent.com/espressif/arduino-esp32/gh-pages/package_esp32_index.json
   ```
4. Go to **Tools -> Board -> Boards Manager...**, search for `esp32` by **Espressif Systems**, and click **Install**.
5. Select your board under **Tools -> Board -> ESP32 Arduino -> Adafruit QT Py ESP32** (or **ESP32 Dev Module**).

### Step 2: Install Required Libraries
Open **Sketch -> Include Library -> Manage Libraries...** (or `Ctrl + Shift + I`) and install:
1. **Adafruit Unified Sensor** (by Adafruit)
2. **Adafruit BusIO** (by Adafruit)
3. For **MPU-6050**: Install **Adafruit MPU6050**
4. For **LSM6DSOX / LSM6DS33**: Install **Adafruit LSM6DS**

### Step 3: Select Your IMU Sensor in the Code
At the top of [`esp32_pico_imu_telemetry.ino`](./esp32_pico_imu_telemetry.ino), set `ACTIVE_IMU_TYPE`:
```cpp
// Choose your sensor:
#define ACTIVE_IMU_TYPE SENSOR_TYPE_MPU6050   // Default: MPU-6050
// #define ACTIVE_IMU_TYPE SENSOR_TYPE_LSM6DSOX  // Uncomment for LSM6DSOX
// #define ACTIVE_IMU_TYPE SENSOR_TYPE_LSM6DS33  // Uncomment for LSM6DS33 / LSM6DS3TR-C
```

### Step 4: Upload Firmware
1. Connect the QT Py ESP32 to your PC via USB-C.
2. Select the matching COM port in **Tools -> Port**.
3. Click **Upload** (`Ctrl + U`).

---

## 4. Operation & Calibration

1. **Power-On Self Calibration:**
   When powered on, keep the device **flat and completely stationary** for 3 seconds. The firmware takes 300 samples to compute the gyroscope zero-rate biases and initial attitude alignment.
2. **Real-Time Visualization in Arduino IDE:**
   * Open **Tools -> Serial Plotter** (`Ctrl + Shift + L`) at **115200 baud**.
   * You will see real-time graphical waveforms for:
     * `Roll_deg`
     * `Pitch_deg`
     * `Yaw_deg`
     * `LinAx`, `LinAy`, `LinAz` (Dynamic linear acceleration)
     * `Speed_mps` (Linear speed in meters per second)

3. **Interactive Serial Commands:**
   Open the Serial Monitor and send any of these single-character commands:
   * **`c`** - Trigger manual sensor re-calibration (ensure device is stationary).
   * **`z`** - Zero out current velocity vector and relative yaw.
   * **`m`** - Cycle telemetry output format:
     * Mode 0: Arduino Serial Plotter
     * Mode 1: CSV Raw Data (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vx,vy,vz,speed`)
     * Mode 2: Human-readable terminal dashboard

---

## 5. Python Live Logger & Dataset Recorder

A companion logging script is included to save flights/trials to CSV files for project reports.

### Installation:
```bash
pip install pyserial
```

### Usage:
```bash
python3 python_telemetry_logger.py
```
Options:
* `-p` or `--port`: Specify serial port (e.g., `/dev/ttyUSB0` or `COM3`). Auto-detects if omitted.
* `-b` or `--baud`: Baud rate (default `115200`).
* `-o` or `--output`: Output CSV filename (default `imu_telemetry_YYYYMMDD_HHMMSS.csv`).

---

## 6. Mathematical Principles Summary

### 1. Tilt Orientation (Static Accelerometer Reference)
$$\phi_{\text{acc}} = \text{atan2}(a_y, a_z) \times \frac{180}{\pi}$$
$$\theta_{\text{acc}} = \text{atan2}\left(-a_x, \sqrt{a_y^2 + a_z^2}\right) \times \frac{180}{\pi}$$

### 2. Complementary Filter Fusion
$$\phi_t = \alpha \cdot (\phi_{t-1} + \omega_x \Delta t) + (1 - \alpha) \cdot \phi_{\text{acc}}$$
$$\theta_t = \alpha \cdot (\theta_{t-1} + \omega_y \Delta t) + (1 - \alpha) \cdot \theta_{\text{acc}}$$
$$\psi_t = \psi_{t-1} + \omega_z \Delta t \quad (\text{Relative Yaw})$$

### 3. Dynamic Gravity Vector Projection
$$\vec{g}_{\text{body}} = \begin{bmatrix} -g \cdot \sin(\theta) \\ g \cdot \sin(\phi)\cos(\theta) \\ g \cdot \cos(\phi)\cos(\theta) \end{bmatrix}$$
$$\vec{a}_{\text{lin}} = \vec{a}_{\text{measured}} - \vec{g}_{\text{body}}$$

### 4. Trapezoidal Velocity Integration
$$\vec{v}_t = \vec{v}_{t-1} + \frac{\vec{a}_{\text{lin}, t} + \vec{a}_{\text{lin}, t-1}}{2} \cdot \Delta t$$
$$\text{Speed} = \Vert\vec{v}_t\Vert = \sqrt{v_{x,t}^2 + v_{y,t}^2 + v_{z,t}^2}$$
