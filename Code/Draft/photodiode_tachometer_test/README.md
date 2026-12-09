# Optical Tachometer & Photodiode Test Tool (IR LED + Photodiode)

Dedicated test firmware ([`photodiode_tachometer_test.ino`](./photodiode_tachometer_test.ino)) to validate and calibrate your optical revolution counter circuit (Infrared LED emitter + Photodiode / Phototransistor detector) on the rotating sensor test rig.

Compatible with the **LilyGO T-Display-S3 (ESP32-S3)** and standard **Arduino boards (Uno / Nano / Mega)**.

---

## 1. Circuit Schematic & Wiring Guide

There are two common ways to build and test this circuit:

### Circuit 1: Raw Discrete IR LED & Photodiode (Analog ADC Input)
Operating the photodiode in **reverse-biased photoconductive mode** provides the fastest response time (nanoseconds), which is ideal for high-speed rig rotation.

```
       +3.3V Rail (LilyGO 3V3)
          |                |
         [R1]             [Photodiode] (Cathode: longer lead/flat side usually)
      (180 Ohm)            |
          |                +------> Analog ADC Pin (LilyGO Header IO1 / Arduino A0)
       (Anode)             |
      [IR LED]            [R2]
      (Cathode)        (10k - 100k) (Load Resistor)
          |                |
         GND              GND
```

* **R1 (IR LED Current Limiter):**
  * For $3.3\text{V}$: Use **$150\,\Omega$ to $220\,\Omega$** ($I_f \approx 12 - 15\,\text{mA}$).
  * For $5.0\text{V}$: Use **$180\,\Omega$ to $270\,\Omega$** ($I_f \approx 15 - 20\,\text{mA}$).
* **R2 (Photodiode Load Resistor):**
  * Start with **$10\,\text{k}\Omega$ to $47\,\text{k}\Omega$**.
  * If the voltage swing is too small ($< 0.5\text{V}$ difference between beam open vs blocked), increase to **$100\,\text{k}\Omega$**.
  * If the signal saturates at $3.3\text{V}$ even under ambient light, decrease to **$4.7\,\text{k}\Omega - 10\,\text{k}\Omega$**.

---

### Circuit 2: Pre-assembled Optical Gate / Reflectance Module (Digital Output)
If you are using a commercial optical interrupter module (e.g. TCRT5000, ITR9608, or slotted optical gate with built-in LM393 comparator):

| Module Pin | LilyGO T-Display-S3 Pin | Arduino Uno / Nano | Notes |
| :--- | :--- | :--- | :--- |
| **VCC** | **`3V3`** (or `5V`) | **`5V`** | Sensor power |
| **GND** | **`GND`** | **`GND`** | Common ground |
| **DO (Digital Out)** | **Header `IO2`** | **Pin `D2`** | Hardware external interrupt |
| **AO (Analog Out)** | **Header `IO1`** *(Optional)* | **Pin `A0`** *(Optional)* | For inspecting raw analog signal level |

---

## 2. Pin Summary Table

| Signal | LilyGO T-Display-S3 | Arduino Uno / Nano | Description |
| :--- | :--- | :--- | :--- |
| **Photodiode ADC Input** | **Header `IO1`** (ADC1) | **Pin `A0`** | Raw analog voltage from photodiode divider |
| **Digital Interrupt Input** | **Header `IO2`** | **Pin `D2`** (INT0) | For comparator digital output |
| **Zero Counter (Onboard)** | **`IO14`** (Key Button) | *Via Serial ('c')* | Hardware button to reset revolution count |
| **Auto-Calibrate (Onboard)**| **`IO0`** (Boot Button) | *Via Serial ('a')* | Hardware button to auto-tune thresholds |

---

## 3. Quick-Start Testing Procedure

1. Upload [`photodiode_tachometer_test.ino`](./photodiode_tachometer_test.ino) to your board.
2. In the Arduino IDE, set baud rate to **`115200`** with line ending set to **`Newline`**.
3. **Step 1: Check Signal Contrast in Serial Plotter (`Ctrl + Shift + L`):**
   * Send **`p`** in the Serial Monitor to switch to Serial Plotter mode, then open the **Arduino Serial Plotter** (`Tools` $\rightarrow$ `Serial Plotter` or `Ctrl + Shift + L`).
   * Rotate the rig slowly by hand so your reflective strip or interrupter blade passes the sensor.
   * You will see the live voltage curve in real time, along with the **High Threshold** (yellow) and **Low Threshold** (red) lines.
4. **Step 2: Auto-Tune Thresholds (`a`):**
   * Send **`a`** (or press **Button 0 / Boot** on the LilyGO board).
   * For 3 seconds, spin the rig slowly by hand through multiple full rotations.
   * The firmware measures the exact minimum and maximum optical voltage and automatically calculates the optimal Schmitt trigger thresholds (at 65% and 35% of the dynamic range).
5. **Step 3: Verify Revolution Count & RPM:**
   * Send **`p`** to switch back to the text dashboard.
   * Spin the rig: verify that every physical rotation increments the `Revs` counter by exactly 1 and displays the rotational speed in **RPM** and **`deg/s`**.

---

## 4. Serial Commands (`115200` Baud)

| Command | Example | Description |
| :--- | :--- | :--- |
| **`a`** | `a` | **Auto-Calibrate:** Measures ambient vs blocked light for 3 seconds and tunes Schmitt thresholds |
| **`i`** | `i` | **Invert Polarity:** Toggle Active-HIGH vs Active-LOW (trigger when voltage rises vs drops) |
| **`d`** | `d` | **Toggle Detection Messages:** Enable/disable instant `DETECTED` Serial prints |
| **`c`** / **`z`** | `c` | **Zero:** Resets total revolution counter to 0 |
| **`p`** | `p` | **Plotter Toggle:** Toggles between live oscilloscope stream for Serial Plotter and text dashboard |
| **`m`** | `m` | **Mode Toggle:** Toggles between Analog Schmitt Trigger (`IO1`) and Digital Hardware Interrupt (`IO2`) |
| **`t<1..32>`** | `t1` | Set number of reflective markers / teeth per revolution (default = `1`) |
| **`h<volts>`** | `h2.2` | Manually set the High Schmitt trigger threshold in Volts |
| **`l<volts>`** | `l1.4` | Manually set the Low Schmitt trigger threshold in Volts |
| **`?`** | `?` | Print the help menu |

---

## 5. Troubleshooting & Optical Tuning Tips

* **Signal doesn't change when the blade passes:**
  * Verify that the IR LED is actually emitting (point a smartphone camera at the IR LED; most phone cameras can see the faint purple/pink glow of infrared light).
  * Check the polarity of the photodiode. In reverse-biased photoconductive mode, the **Cathode** must connect to **`+3.3V`** and the **Anode** to the resistor going to **`GND`**.
* **Contrast is too low ($< 0.3\text{V}$ difference):**
  * If using **transmissive (beam-breaker)**: Ensure the slot is narrow and ambient room light isn't flooding the photodiode (use a small heat-shrink sleeve or 3D-printed shroud around the photodiode as an optical collimator/hood).
  * If using **reflective**: Use matte black tape for the non-reflective surface and retroreflective foil or white glossy tape for the marker. Bring the sensor pair closer (typically $2\text{mm} - 6\text{mm}$ gap).
* **Double counts / chatter on edges:**
  * The software Schmitt trigger provides built-in hysteresis to eliminate chatter. If chatter persists, increase the gap between high and low thresholds using `h<volts>` and `l<volts>` or run auto-calibration (`a`).
