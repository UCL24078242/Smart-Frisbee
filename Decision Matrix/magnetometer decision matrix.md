# Magnetometer Decision Matrix: 3-Axis Magnetic Sensor Selection

**Project:** ESP32-PICO High-Rate Orientation & Spin Tracking System  
**Target Platform:** Adafruit QT Py ESP32 (ESP32-PICO-V3-02)  
**Primary Challenge:** Capturing high-rate rotational dynamics up to **$7000^\circ/\text{s}$** ($\\approx 19.44\text{ Hz}$) where MEMS gyroscopes saturate, using Earth's magnetic field as an absolute frequency-domain rotational reference.  
**Literature Grounding:** *Lee et al. (2018, Sensors)*, *Lorenz (2005, Meas. Sci. Technol.)*.  
**Datasheet Directory:** [`datasheets/`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/)  

---

## 1. Executive Summary & Top 2 Selection

| Decision Rank | Component Part Number | Manufacturer | Technology | Weighted Score | Performance Rating | Key Justification |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| **Top 1 (Winner)** | **MEMSIC MMC5983MA** | MEMSIC | AMR | **4.750 / 5.000** | **95.0%** | **1000 Hz true ODR** (51.4 samples/rev at $7000^\circ/\text{s}$), 18-bit resolution, ultra-low 0.4 mG noise floor, onboard SET/RESET degaussing coils, dual SPI/I²C. |
| **Top 2 (Runner-Up)** | **STMicroelectronics LIS3MDL** | STMicroelectronics | AMR | **4.525 / 5.000** | **90.5%** | **1000 Hz Fast Mode ODR**, selectable $\\pm 16\text{ G}$ range, ultra-low power ($270\ \mu\text{A}$), native STEMMA QT breakout ecosystem, dual SPI/I²C. |

---

## 2. Evaluation Criteria & Weighting Rationale

The criteria and weights are derived from aerodynamic spin tracking literature (*Lee et al. 2018*) and firmware constraints of the ESP32-PICO:

| Evaluation Criterion | Weight (%) | Engineering Rationale & Literature Basis |
| :--- | :---: | :--- |
| **ODR & Bandwidth for High Spin ($7000^\circ/\text{s}$)** | **25%** | At $7000^\circ/\text{s}$, the projectile rotates at $f = \frac{7000^\circ/\text{s}}{360^\circ} \approx 19.44\text{ Hz}$. Reconstructing this sine wave for zero-crossing detection or moving-window FFT requires $\ge 20-50$ samples per revolution ($\ge 400 - 1000\text{ Hz}$). Low-rate sensors ($<150\text{ Hz}$) cause severe spectral leakage and phase distortion. |
| **Measurement Accuracy, Noise & Resolution** | **20%** | Earth's geomagnetic field is weak ($\\approx 0.25 - 0.65\text{ Gauss}$). High ADC resolution (16–18 bit) and ultra-low RMS noise floor ($<1\text{ mG}$) prevent zero-crossing jitter and ensure clean spectral peaks during noisy flight. |
| **Magnetic Dynamic Range & Field Tolerance** | **15%** | Sufficient dynamic range ($\\pm 8\text{ G}$ to $\\pm 50\text{ G}$) prevents sensor saturation when exposed to nearby LiPo battery current traces, motors, or ferromagnetic mounting hardware. |
| **Offset Stability & Degaussing Capability** | **10%** | Mechanical shock and high external fields induce bridge magnetization and zero-point offset drift. Built-in SET/RESET current straps (auto-degaussing) restore calibration in-flight without user intervention. |
| **Power Consumption & Current Draw** | **10%** | Miniaturized sports tracking projectiles operate on compact LiPo cells ($100-300\text{ mAh}$). Continuous 1 kHz magnetic sampling must not exceed $1-2\text{ mA}$. |
| **Connection Versatility (SPI & I²C Support)** | **10%** | Dual-protocol support allows I²C STEMMA QT ease of prototyping, while offering high-speed SPI (up to 10 MHz) to eliminate I²C bus latency when streaming multi-axis data at 1000 Hz. |
| **Weight & Package Footprint** | **10%** | Minimizing added payload mass ($<2.5\text{ g}$ breakout, $<0.02\text{ g}$ IC) is critical to prevent aerodynamic flight degradation (*Lee et al. 2018*). |
| **TOTAL** | **100%** | |

---

## 3. Weighted Decision Matrix Table

*Scoring scale: 1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent.*

| Rank | Component Candidate | Manufacturer | ODR / Bandwidth [25%] | Accuracy & Noise [20%] | Dynamic Range [15%] | Offset / Degauss [10%] | Power Draw [10%] | Interface Type [10%] | Weight & Size [10%] | Weighted Total (out of 5.0) | Final Score (%) |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | **MEMSIC MMC5983MA** | **MEMSIC** | **5.0** | **5.0** | **4.0** | **5.0** | **4.5** | **5.0** | **4.5** | **4.750** | **95.0%** |
| **2** | **STMicroelectronics LIS3MDL** | **STMicroelectronics** | **5.0** | **4.0** | **4.5** | **3.5** | **5.0** | **5.0** | **4.5** | **4.525** | **90.5%** |
| **3** | **Bosch Sensortec BMM350** | **Bosch Sensortec** | 4.0 | 4.5 | 4.5 | 4.0 | 4.5 | 3.5 | 5.0 | **4.275** | **85.5%** |
| **4** | **STMicroelectronics LIS2MDL** | **STMicroelectronics** | 3.0 | 4.0 | 5.0 | 3.5 | 5.0 | 5.0 | 5.0 | **4.150** | **83.0%** |
| **5** | **Melexis MLX90393** | **Melexis** | 3.0 | 3.5 | 5.0 | 3.0 | 3.0 | 5.0 | 4.0 | **3.700** | **74.0%** |

---

## 4. In-Depth Comparative Analysis

### Why Solution 1 Ranked #1: MEMSIC MMC5983MA
1. **Unrivaled Sampling Density for 7000 deg/s Tracking:**  
   The MMC5983MA achieves a continuous **$1000\text{ Hz}$ Output Data Rate (ODR)** across all 3 axes. At a rotational velocity of $7000^\circ/\text{s}$ ($19.44\text{ Hz}$ sine wave), the sensor collects **$51.4$ discrete data points per single revolution**. This density ensures high-fidelity zero-crossing reconstruction and clean spectral peaks via moving-window FFT.
2. **Superior 18-Bit Resolution & Ultra-Low Noise Floor:**  
   Features an 18-bit ADC with $0.25\text{ mG/LSB}$ sensitivity and an ultra-low RMS noise floor of **$0.4\text{ mG}$** ($0.04\ \mu\text{T}$). This is an order of magnitude cleaner than typical Hall sensors, eliminating false zero-crossings caused by sensor noise.
3. **Integrated Hardware Degaussing Coils (SET / RESET):**  
   High mechanical shocks and high transient currents from nearby power traces can magnetize Permalloy AMR films. The MMC5983MA integrates patented on-chip SET/RESET current straps that deliver a pulsed magnetic field to reset magnetization and clear bridge offset drift in real time.
4. **Dual Interface:**  
   Supports both standard $\text{I}^2\text{C}$ (up to 400 kHz) and high-speed **SPI (up to 10 MHz)**.

### Why Solution 2 Ranked #2: STMicroelectronics LIS3MDL
1. **1000 Hz Fast Mode Operation:**  
   The LIS3MDL is one of the few commodity magnetometers capable of reaching **$1000\text{ Hz}$ ODR** in Fast Mode, satisfying the Nyquist and waveform fidelity criteria for $19.44\text{ Hz}$ spin dynamics.
2. **Wide Dynamic Range Options:**  
   User-selectable full scales of **$\\pm 4, \\pm 8, \\pm 12, \\pm 16\text{ Gauss}$**, allowing flexible configuration if the projectile contains magnetic components.
3. **Ultra-Low Power Profile:**  
   Consumes only **$0.27\text{ mA}$** in high-performance mode and $0.04\text{ mA}$ in low-power mode, preserving battery runtime.
4. **Mature Ecosystem & STEMMA QT Availability:**  
   Widely available on standard Adafruit STEMMA QT breakouts (Adafruit PID 4488), enabling plug-and-play prototyping with the QT Py ESP32.
5. **Why it fell behind #1:**  
   Lacks on-chip SET/RESET degaussing coils and has a higher noise floor ($3.2\text{ mG}$ RMS) compared to the MMC5983MA ($0.4\text{ mG}$ RMS).

### Observations on Other Candidates:
- **Bosch BMM350 (Rank 3 - 85.5%):** Modern TMR technology offers exceptional low noise ($0.4\ \mu\text{T}$) and field shock recovery at 400 Hz ODR (20.6 samples/rev). However, it lacks an SPI interface (only $\text{I}^2\text{C}$/I3C), which limits bus throughput when sharing the line with high-rate IMUs.
- **ST LIS2MDL (Rank 4 - 83.0%):** Exceptional $\\pm 50\text{ G}$ dynamic range and ultra-low power, but its maximum ODR is capped at $150\text{ Hz}$. At $19.44\text{ Hz}$ spin, $150\text{ Hz}$ yields only 7.7 samples per cycle, which degrades FFT peak accuracy.
- **Melexis MLX90393 (Rank 5 - 74.0%):** High dynamic range ($\\pm 50\text{ mT}$) and dual SPI/I²C, but Hall-effect technology suffers from higher thermal drift, higher active power ($>2.5\text{ mA}$), and 3-axis ODR drops below $200\text{ Hz}$ with digital filtering.

---

## 5. Component Specifications, Datasheets & Purchase Links

| Component | Architecture & Full-Scale Range | Max ODR | RMS Noise | Active Current | Interface | Local Datasheet Link | Authorized Purchase Links |
| :--- | :--- | :---: | :---: | :---: | :--- | :--- | :--- |
| **MEMSIC MMC5983MA** | AMR Triaxial<br>$\\pm 8\text{ Gauss}$ (18-bit) | **1000 Hz** | **0.4 mG** | $1.2\text{ mA}$ @ 1kHz<br>($0.4\text{ mA}$ @ 100Hz) | $\text{I}^2\text{C}$ (400kHz)<br>SPI (10MHz) | [`MMC5983MA_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/MMC5983MA_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/MEMSIC/MMC5983MA)<br>[SparkFun Breakout (SEN-19034)](https://www.sparkfun.com/products/19034) |
| **STMicroelectronics LIS3MDL** | AMR Triaxial<br>$\\pm 4, 8, 12, 16\text{ G}$ (16-bit) | **1000 Hz** | 3.2 mG | $0.27\text{ mA}$ | $\text{I}^2\text{C}$ (400kHz)<br>SPI (10MHz) | [`LIS3MDL_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/LIS3MDL_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/STMicroelectronics/LIS3MDLTR)<br>[RS Components](https://uk.rs-online.com/web/p/hall-effect-sensor-ics/1106553)<br>[Adafruit Breakout 4488](https://www.adafruit.com/product/4488) |
| **Bosch Sensortec BMM350** | TMR Triaxial<br>$\\pm 2000\ \mu\text{T}$ (16-bit) | 400 Hz | $0.4\ \mu\text{T}$ | $0.8\text{ mA}$ @ 400Hz | $\text{I}^2\text{C}$ / I3C | [`BMM350_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BMM350_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/Bosch-Sensortec/BMM350)<br>[RS Components](https://uk.rs-online.com/web/p/geomagnetic-sensors/2662057) |
| **STMicroelectronics LIS2MDL** | AMR Triaxial<br>$\\pm 50\text{ Gauss}$ (16-bit) | 150 Hz | 3.0 mG | $0.20\text{ mA}$ | $\text{I}^2\text{C}$ (1MHz)<br>SPI (10MHz) | [ST Official](https://www.st.com/resource/en/datasheet/lis2mdl.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/STMicroelectronics/LIS2MDLTR)<br>[RS Components](https://uk.rs-online.com/web/p/geomagnetic-sensors/1709407) |
| **Melexis MLX90393** | Triaxis Hall<br>$\\pm 5$ to $\\pm 50\text{ mT}$ | 500 Hz (burst) | 5.0 mG | $2.5\text{ mA}$ | $\text{I}^2\text{C}$ (400kHz)<br>SPI (10MHz) | [`MLX90393_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/MLX90393_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/Melexis/MLX90393SLW-ABA-011-RE)<br>[RS Components](https://uk.rs-online.com/web/p/hall-effect-sensor-ics/1811501)<br>[Adafruit Breakout 4022](https://www.adafruit.com/product/4022) |
