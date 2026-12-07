# Component Decision Matrix: High-Dynamic IMU & Magnetometer Selection

**Project:** ESP32-PICO 6-Axis / 9-Axis High-Rate Orientation & Speed Tracker  
**Target Platform:** Adafruit QT Py ESP32 (ESP32-PICO-V3-02)  
**Primary Challenge:** Capturing high angular rotation dynamics up to **$7000^\circ/\text{s}$** ($\approx 19.44\text{ Hz}$) with high-impact acceleration tolerance without sensor clipping or filter divergence.  
**Literature Grounding:** *Lee et al. (2018, Sensors)*, *Lorenz (2005, MST)*, *Vieira et al. (2021, Sensors)*.

---

## 1. Executive Summary & Top 2 Selection

From the evaluated components and system configurations, the **Top 2 Decisions** are:

1. **Rank 1 (Overall Winner - 95.5% Score):**  
   **TDK InvenSense ICM-20649 (Wide-Range 6-DoF IMU) + MEMSIC MMC5983MA (1000 Hz Triaxial Magnetometer)**  
   * **Why it Won:** The ICM-20649 is the only mainstream sports-grade MEMS IMU with a native **$\pm 4000^\circ/\text{s}$ gyroscope** and **$\pm 30\text{ g}$ accelerometer** (validated in *Vieira et al. 2021* for kicking impacts). Paired with the MMC5983MA's **$1000\text{ Hz}$ output data rate** (51 samples per revolution at $7000^\circ/\text{s}$) and 18-bit resolution with built-in SET/RESET degaussing coils, this modular combination eliminates both gyro clipping and magnetic saturation.

2. **Rank 2 (Runner-Up / Best Rapid Prototyping - 90.0% Score):**  
   **Adafruit 4517: STMicroelectronics LSM6DSOX (6-DoF) + LIS3MDL (1000 Hz Magnetometer)**  
   * **Why it Took 2nd Place:** Pre-integrated into a single ultra-compact STEMMA QT / Qwiic breakout board (2.5 g) that connects directly to the QT Py ESP32 Pico with a 4-pin JST-SH cable. The LIS3MDL reaches **$1000\text{ Hz}$ ODR** in Fast Mode, allowing the firmware's moving-window FFT algorithm to resolve spin rates up to $7000^\circ/\text{s}$ while consuming merely **$1.2\text{ mA}$**.

---

## 2. Evaluation Criteria & Weighting Rationale

The evaluation criteria and weights are strictly aligned with project constraints and experimental findings from the literature review:

| Evaluation Criterion | Weight (%) | Engineering & Literature Rationale |
| :--- | :---: | :--- |
| **High-Spin Dynamic Range ($7000^\circ/\text{s}$ Capability)** | **25%** | **Core project requirement.** Standard $\pm 2000^\circ/\text{s}$ gyros rail/saturate during fast spins, causing complementary and Kalman filter orientation to diverge. High gyro FSR ($\pm 4000^\circ/\text{s}$) or high-rate magnetometer sinusoidal tracking is required (*Lee et al. 2018*). |
| **Measurement Accuracy & Noise Density** | **20%** | Gyroscope angular random walk (ARW) and magnetometer RMS noise dictate velocity integration drift and attitude estimation stability (*Vieira et al. 2021*). |
| **Sampling Output Data Rate (ODR) & Bandwidth** | **15%** | At $7000^\circ/\text{s}$, the body completes $19.44$ revolutions/sec. According to Nyquist-Shannon, sampling must exceed $40\text{ Hz}$, and clean sinusoidal waveform reconstruction requires $\ge 200 - 1000\text{ Hz}$. |
| **Impact & Shock Dynamic Range ($\pm\text{g}$ rating)** | **15%** | High-velocity sports throws and kicks generate instantaneous accelerations exceeding $16\text{ g}$. Accelerometers rated for $\pm 24\text{ g}$ to $\pm 30\text{ g}$ prevent clipping during release/impact. |
| **Power Consumption & Current Draw** | **10%** | Miniaturized projectiles and sports trackers run on compact LiPo batteries ($100-300\text{ mAh}$). Low operating current ($<5\text{ mA}$) ensures practical trial durations. |
| **Connection Versatility (SPI, $\text{I}^2\text{C}$, I3C)** | **10%** | Dual-protocol support ensures compatibility with STEMMA QT ($\text{I}^2\text{C}$) while allowing SPI migration (up to 10–24 MHz) to avoid bus bottlenecks at 1 kHz ODR. |
| **Weight & Package Footprint** | **5%** | As proven in *Lee et al. (2018)*, reducing sensor payload mass from 37 g to 15 g cuts aerodynamic drag and spin-down by 30%. Compact breakouts ($<3\text{ g}$) are required. |
| **TOTAL** | **100%** | |

---

## 3. Weighted Decision Matrix Table

*Scoring scale: 1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent.*

| Rank | Candidate Solution | Architecture Type | High Spin ($7000^\circ/\text{s}$) [25%] | Accuracy & Noise [20%] | Sampling ODR [15%] | Impact Range [15%] | Power Draw [10%] | Interface Type [10%] | Weight / Size [5%] | Total Weighted Score (out of 5.0) | Final Score (%) |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | **TDK ICM-20649 + MEMSIC MMC5983MA** | **Modular 9-DoF (Wide-Range)** | **5.0** | **4.5** | **5.0** | **5.0** | **4.0** | **5.0** | **4.5** | **4.775** | **95.5%** |
| **2** | **Adafruit 4517 (ST LSM6DSOX + LIS3MDL)** | **Integrated 9-DoF (STEMMA QT)** | **4.5** | **4.5** | **5.0** | **3.5** | **4.5** | **5.0** | **5.0** | **4.500** | **90.0%** |
| **3** | **Bosch BMI088 + Bosch BMM350** | **Modular 9-DoF (Vibration-Robust)** | 4.0 | 5.0 | 4.0 | 4.5 | 4.0 | 4.5 | 4.0 | **4.325** | **86.5%** |
| **4** | **ST LSM6DSRX + ST LIS2MDL** | **Modular 9-DoF (MLC Core)** | 4.5 | 4.5 | 3.5 | 3.5 | 4.5 | 5.0 | 4.5 | **4.250** | **85.0%** |
| **5** | **TDK InvenSense ICM-20948** | **Monolithic 9-DoF (with DMP)** | 3.0 | 4.0 | 3.0 | 3.5 | 4.0 | 5.0 | 4.5 | **3.650** | **73.0%** |
| **6** | **CEVA / Hillcrest BNO085** | **Smart 9-DoF (Internal Fusion)** | 2.5 | 4.0 | 3.5 | 3.5 | 3.0 | 4.5 | 4.0 | **3.425** | **68.5%** |

---

## 4. In-Depth Comparative Analysis

### Why Solution 1 Ranked #1: TDK ICM-20649 + MEMSIC MMC5983MA
1. **Saturation Immunity at High Speeds:**  
   Standard gyros saturate at $2000^\circ/\text{s}$. The ICM-20649 provides a native **$\pm 4000^\circ/\text{s}$ range**, measuring angular velocity twice as fast as conventional sensors before relying on algorithmic handoff.
2. **Kicking & Impact Resilience:**  
   With an acceleration range of **$\pm 30\text{ g}$** (compared to $\pm 16\text{ g}$ on typical IMUs), it avoids acceleration rail clipping during high-force kicks and throwing releases (*Vieira et al. 2021*).
3. **True 1000 Hz Magnetic Sampling:**  
   The MMC5983MA samples the geomagnetic field at **$1000\text{ Hz}$** with an ultra-low noise floor ($0.4\text{ mG}$ RMS). At $7000^\circ/\text{s}$ ($19.44\text{ Hz}$ spin), it captures **51 discrete measurements per single revolution**, providing high spectral resolution for moving-window FFT and zero-crossing detection.
4. **Active Degaussing:**  
   Features built-in SET/RESET current straps that clear residual magnetic charge caused by strong external magnetic fields or DC motor EMI.

### Why Solution 2 Ranked #2: Adafruit 4517 (LSM6DSOX + LIS3MDL)
1. **Seamless STEMMA QT Plug-and-Play:**  
   Integrates the 6-DoF IMU and 3-axis Magnetometer onto a single pre-routed PCB. Connects to the QT Py ESP32 Pico with a single 4-pin cable (SDA=22, SCL=19), requiring zero soldering.
2. **Ultra-Low Power Budget:**  
   Combined current consumption is only **$\approx 1.2\text{ mA}$**, making it ideal for compact, lightweight battery packs.
3. **1000 Hz Magnetometer Fast-Mode:**  
   The onboard LIS3MDL supports $1000\text{ Hz}$ ODR in Fast Mode, making it fully capable of executing the *Lee et al. (2018)* frequency-domain rate estimation algorithm.

---

## 5. Downloaded Datasheet Index

All official datasheets and technical guides have been downloaded into the project's local [`datasheets/`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/) directory:

| Component | Part Category | Local Datasheet File Link | File Size |
| :--- | :--- | :--- | :---: |
| **MEMSIC MMC5983MA** | Magnetometer | [`MMC5983MA_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/MMC5983MA_Datasheet.pdf) | 684 KB |
| **TDK InvenSense ICM-20649** | 6-DOF IMU | [`ICM_20649_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/ICM_20649_Datasheet.pdf) | 1.36 MB |
| **STMicroelectronics LIS3MDL** | Magnetometer | [`LIS3MDL_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/LIS3MDL_Datasheet.pdf) | 2.39 MB |
| **STMicroelectronics LSM6DSOX** | 6-DOF IMU | [`LSM6DSOX_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/LSM6DSOX_Datasheet.pdf) | 3.41 MB |
| **Bosch Sensortec BMI088** | 6-DOF IMU | [`BMI088_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BMI088_Datasheet.pdf) | 1.37 MB |
| **Bosch Sensortec BMM350** | Magnetometer | [`BMM350_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BMM350_Datasheet.pdf) | 1.41 MB |
| **Melexis MLX90393** | Magnetometer | [`MLX90393_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/MLX90393_Datasheet.pdf) | 800 KB |
| **TDK InvenSense ICM-20948** | 9-DOF IMU | [`ICM_20948_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/ICM_20948_Datasheet.pdf) | 165 KB |
| **CEVA / Hillcrest BNO085** | 9-DOF IMU | [`BNO085_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BNO085_Datasheet.pdf) | 6.78 MB |
| **Bosch Sensortec BNO055** | 9-DOF IMU | [`BNO055_Datasheet.pdf`](file:///home/Ayman/OneDrive/Year%203/Third%20Year%20Project/Code/datasheets/BNO055_Datasheet.pdf) | 2.05 MB |
