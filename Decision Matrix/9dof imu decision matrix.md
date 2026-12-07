# 9-DOF IMU Decision Matrix: All-in-One & Co-Located 9-Axis Motion Tracker Selection

**Project:** ESP32-PICO High-Rate Orientation & Spin Tracking System  
**Target Platform:** Adafruit QT Py ESP32 (ESP32-PICO-V3-02)  
**Primary Challenge:** Evaluating monolithic, smart-fusion, and co-located 9-DoF motion tracking systems for high-speed projectile spin ($7000^\circ/\text{s} \approx 19.44\text{ Hz}$) where standard gyroscopes saturate, requiring magnetic-assisted spin recovery.  
**Literature Grounding:** *Lee et al. (2018, Sensors)*, *Vieira et al. (2021, Sensors)*.  
**Datasheet Directory:** [`datasheets/`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/)  

---

## 1. Executive Summary & Top 2 Selection

| Decision Rank | Component / Solution | Manufacturer | Architecture | Weighted Score | Performance Rating | Key Justification |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| **Top 1 (Winner)** | **Adafruit 4517 (LSM6DSOX + LIS3MDL)** | ST / Adafruit | Co-Located STEMMA QT Breakout | **4.550 / 5.000** | **91.0%** | **1000 Hz magnetometer Fast Mode** (51.4 samples/rev at $7000^\circ/\text{s}$), ultra-low power ($1.2\text{ mA}$ combo), plug-and-play STEMMA QT integration with QT Py ESP32, uncorrupted raw register access for custom FFT spin recovery. |
| **Top 2 (Runner-Up)** | **TDK InvenSense ICM-20948** | TDK InvenSense | Monolithic 9-DoF SiP | **3.650 / 5.000** | **73.0%** | **Single 3x3 mm monolithic package** with onboard Digital Motion Processor (DMP), dual SPI/I²C, and low power ($3.1\text{ mA}$). Runner-up despite internal compass capping at 100 Hz ODR. |

---

## 2. Evaluation Criteria & Weighting Rationale

The criteria and weights are tailored to evaluate 9-axis systems in high-rate dynamics where standard sensor fusion often breaks down:

| Evaluation Criterion | Weight (%) | Engineering Rationale & Literature Basis |
| :--- | :---: | :--- |
| **Magnetometer Bandwidth & ODR for High Spin ($7000^\circ/\text{s}$)** | **25%** | Because commodity 9-DoF gyros saturate at $\pm 2000^\circ/\text{s}$, the magnetometer serves as the essential high-spin rate estimator (*Lee et al. 2018*). If the integrated magnetometer is throttled to $80-100\text{ Hz}$ (common in monolithic 9-DoF chips), it provides only $4-5$ samples/rev at $19.44\text{ Hz}$, inducing severe aliasing. A $1000\text{ Hz}$ magnetometer provides $51.4$ samples/rev. |
| **Gyroscope & Accelerometer Dynamic Range** | **20%** | Baseline capability of the inertial sensors ($\pm 2000^\circ/\text{s}$ gyro, $\pm 16\text{ g}$ accel). |
| **Sensor Fusion Transparency vs Custom Algorithm Access** | **15%** | "Smart" IMUs (BNO085/BNO055) execute closed-source Kalman filters on internal coprocessors. When rotation exceeds $\pm 2000^\circ/\text{s}$, the internal filter rejects the anomalous gyro saturation and crashes or diverges. Direct raw register streaming enables the ESP32 to execute custom frequency-domain spin estimation (*Lee et al. 2018*). |
| **Measurement Accuracy & Cross-Axis Alignment** | **15%** | Factory cross-axis alignment, low gyro ARW, accelerometer noise density, and magnetic immunity to PCB trace noise. |
| **Power Consumption & Current Draw** | **10%** | Active 9-axis current ranges dramatically: modern low-power combos draw $\approx 1.2\text{ mA}$, while coprocessor-based smart IMUs draw $12-18\text{ mA}$, rapidly draining small LiPo cells. |
| **Connection Versatility (SPI & $\text{I}^2\text{C}$ Reliability)** | **10%** | Reliable bus communications. Certain smart IMUs (e.g. BNO055) suffer from notorious $\text{I}^2\text{C}$ clock-stretching bugs on ESP32 silicon and lack SPI. Dual SPI/$\text{I}^2\text{C}$ support is optimal. |
| **Weight, Footprint & STEMMA QT Integration** | **5%** | Single pre-routed PCB footprint ($<2.5\text{ g}$) and direct plug-and-play wiring to the Adafruit QT Py ESP32 Pico without custom PCB assembly. |
| **TOTAL** | **100%** | |

---

## 3. Weighted Decision Matrix Table

*Scoring scale: 1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent.*

| Rank | Component Candidate | Architecture Type | Mag ODR [25%] | Gyro/Accel FSR [20%] | Fusion & Transparency [15%] | Accuracy & Calibration [15%] | Power Draw [10%] | Interface Type [10%] | Weight & Integration [5%] | Weighted Total (out of 5.0) | Final Score (%) |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | **Adafruit 4517 (LSM6DSOX + LIS3MDL)** | **Co-Located Breakout** | **5.0** | **3.5** | **4.5** | **4.5** | **5.0** | **5.0** | **5.0** | **4.550** | **91.0%** |
| **2** | **TDK InvenSense ICM-20948** | **Monolithic SiP (DMP)** | **2.5** | **3.5** | **4.0** | **4.0** | **4.0** | **5.0** | **4.5** | **3.650** | **73.0%** |
| **3** | **CEVA / Hillcrest BNO085** | **Smart Fusion SiP (SH-2)** | 3.0 | 3.5 | 3.0 | 4.0 | 2.5 | 4.5 | 4.0 | **3.400** | **68.0%** |
| **4** | **STMicroelectronics LSM9DS1** | **Monolithic SiP** | 2.0 | 3.5 | 4.0 | 3.5 | 3.5 | 5.0 | 4.5 | **3.400** | **68.0%** |
| **5** | **Bosch Sensortec BNO055** | **Smart Fusion SiP (BSX)** | 2.0 | 3.5 | 2.5 | 3.5 | 2.5 | 3.5 | 3.5 | **2.875** | **57.5%** |

---

## 4. In-Depth Comparative Analysis

### Why Solution 1 Ranked #1: Adafruit 4517 (LSM6DSOX + LIS3MDL)
1. **The Crucial 1000 Hz Magnetometer Advantage:**  
   Most monolithic 9-DoF IMUs couple a 6-DoF core with an internal compass throttled to 80 Hz or 100 Hz. The Adafruit 4517 incorporates the LIS3MDL, which runs up to **$1000\text{ Hz}$ in Fast Mode**. At $7000^\circ/\text{s}$ ($19.44\text{ Hz}$ spin), this delivers **51.4 samples per revolution**, allowing the ESP32 to reconstruct sinusoidal magnetic peaks and compute rotational frequency via FFT or zero-crossing without aliasing.
2. **Algorithmic Transparency for Custom Fusion:**  
   Unlike smart coprocessor IMUs that hide raw data behind rigid internal orientation filters, the 4517 provides direct raw register access. When the gyro saturates at $2000^\circ/\text{s}$, the ESP32 firmware can seamlessly switch to the magnetometer frequency tracker (*Lee et al. 2018*) without filter divergence.
3. **Lowest Current Draw in Category:**  
   The combined active current of the LSM6DSOX ($0.55\text{ mA}$) and LIS3MDL ($0.27-0.65\text{ mA}$) is only **$\approx 1.2\text{ mA}$**, extending battery life by over $10\times$ compared to the BNO085 ($15\text{ mA}$) or BNO055 ($12.3\text{ mA}$).
4. **Instant Plug-and-Play Integration:**  
   Pre-mounted on a single $25.4 \times 17.8\text{ mm}$ breakout weighing only $2.5\text{ g}$. Connects directly to the QT Py ESP32 Pico via a standard 4-pin JST-SH STEMMA QT cable (SDA=22, SCL=19).

### Why Solution 2 Ranked #2: TDK InvenSense ICM-20948
1. **True Monolithic 9-DoF Silicon:**  
   Integrates a 3-axis gyroscope, 3-axis accelerometer, and AK09916 3-axis magnetometer into a single ultra-compact $3.0 \times 3.0 \times 1.0\text{ mm}$ QFN package with pre-aligned orthogonal axes.
2. **Onboard Digital Motion Processor (DMP):**  
   Features TDK's embedded hardware DMP which can offload 6-axis and 9-axis quaternion calculations from the host MCU.
3. **Dual SPI and $\text{I}^2\text{C}$ Interfaces:**  
   Supports high-speed SPI (up to 7 MHz), enabling fast burst transfers of raw data.
4. **Why it fell behind #1:**  
   Its internal AK09916 magnetometer is hardware-limited to a maximum ODR of **$100\text{ Hz}$**. At $7000^\circ/\text{s}$ ($19.44\text{ Hz}$), $100\text{ Hz}$ provides only $5.1$ samples per revolution—barely above the Nyquist rate ($38.8\text{ Hz}$)—which risks substantial phase error and harmonic distortion during rapid angular accelerations.

### Observations on Other Candidates:
- **CEVA / Hillcrest BNO085 (Rank 3 - 68.0%):** Runs Hillcrest's SH-2 sensor fusion engine on an integrated ARM Cortex-M0+, outputting calibrated quaternions at 400 Hz. However, its internal fusion is calibrated for human-scale dynamics ($<2000^\circ/\text{s}$). When subjected to $7000^\circ/\text{s}$ spin, the gyro rails and the proprietary Kalman filter loses tracking. Additionally, it draws a heavy **$15-18\text{ mA}$**.
- **ST LSM9DS1 (Rank 4 - 68.0%):** Monolithic 9-DoF SiP with dual SPI/I²C. However, its magnetic sensor is strictly capped at **$80\text{ Hz}$ ODR** ($4.1$ samples/rev at $19.44\text{ Hz}$), making high-speed spin frequency tracking mathematically unviable without severe aliasing.
- **Bosch BNO055 (Rank 5 - 57.5%):** Popular plug-and-play fusion sensor, but has known hardware $\text{I}^2\text{C}$ clock stretching issues that cause lockups on ESP32 microcontrollers. It lacks SPI support, caps fusion output at $100\text{ Hz}$, draws $12.3\text{ mA}$, and its internal BSX fusion fails under extreme rotational spin.

---

## 5. Component Specifications, Datasheets & Purchase Links

| Component / Solution | Architecture & Sensors | Max Mag ODR | Gyro & Accel FSR | Active Current | Interface | Local Datasheet Link | Authorized Purchase Links |
| :--- | :--- | :---: | :---: | :---: | :--- | :--- | :--- |
| **Adafruit 4517 (LSM6DSOX + LIS3MDL)** | Co-Located Breakout<br>LSM6DSOX + LIS3MDL | **1000 Hz** | $\pm 2000^\circ/\text{s}$<br>$\pm 16\text{ g}$ | **$1.2\text{ mA}$** | **STEMMA QT ($\text{I}^2\text{C}$)**<br>SPI pins | [`LSM6DSOX_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/LSM6DSOX_Datasheet.pdf)<br>[`LIS3MDL_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/LIS3MDL_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/Adafruit/4517)<br>[Adafruit 4517](https://www.adafruit.com/product/4517)<br>[Digi-Key 4517](https://www.digikey.com/en/products/detail/adafruit-industries-llc/4517/12334882) |
| **TDK InvenSense ICM-20948** | Monolithic SiP<br>Gyro + Accel + AK09916 | 100 Hz | $\pm 2000^\circ/\text{s}$<br>$\pm 16\text{ g}$ | $3.1\text{ mA}$ | SPI (7 MHz)<br>$\text{I}^2\text{C}$ (400 kHz) | [`ICM_20948_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/ICM_20948_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/TDK-InvenSense/ICM-20948)<br>[RS Components](https://uk.rs-online.com/web/p/speciality-sensor-ics/1903957)<br>[Adafruit Breakout 5151](https://www.adafruit.com/product/5151) |
| **CEVA / Hillcrest BNO085** | Smart Fusion Module<br>Cortex-M0+ / SH-2 + BMM150 | 400 Hz (fusion) | $\pm 2000^\circ/\text{s}$<br>$\pm 16\text{ g}$ | $15.0\text{ mA}$ | SPI (3 MHz)<br>$\text{I}^2\text{C}$ (400 kHz)<br>UART | [`BNO085_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BNO085_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/CEVA/BNO085)<br>[Adafruit Breakout 4754](https://www.adafruit.com/product/4754)<br>[RS Components](https://uk.rs-online.com/web/p/speciality-sensor-ics/2038761) |
| **STMicroelectronics LSM9DS1** | Monolithic SiP<br>LSM6DS core + 3D Mag | 80 Hz | $\pm 2000^\circ/\text{s}$<br>$\pm 16\text{ g}$ | $4.6\text{ mA}$ | SPI (10 MHz)<br>$\text{I}^2\text{C}$ (400 kHz) | [ST Official](https://www.st.com/resource/en/datasheet/lsm9ds1.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/STMicroelectronics/LSM9DS1TR)<br>[RS Components](https://uk.rs-online.com/web/p/speciality-sensor-ics/1106552)<br>[SparkFun Breakout (SEN-13944)](https://www.sparkfun.com/products/13944) |
| **Bosch Sensortec BNO055** | Smart Fusion Module<br>Cortex-M0 / BSX + Mag | 100 Hz (fusion) | $\pm 2000^\circ/\text{s}$<br>$\pm 16\text{ g}$ | $12.3\text{ mA}$ | $\text{I}^2\text{C}$ (Clock stretch)<br>UART (No SPI) | [`BNO055_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BNO055_Datasheet.pdf) | [Mouser Part](https://www.mouser.com/ProductDetail/Bosch-Sensortec/BNO055)<br>[RS Components](https://uk.rs-online.com/web/p/speciality-sensor-ics/8829674)<br>[Adafruit Breakout 2472](https://www.adafruit.com/product/2472) |
