# Workspace Survey Handoff Report (`teamwork_explorer_survey_1`)

**Core Summary:** A read-only survey of `/home/ayman/OneDrive/Year 3/Third Year Project/Code` establishes the exact Decision Matrix format (`.csv` + `.md` pairs, 1–5 scale, 7 criteria summing to 100%, `Weighted Total` out of 5.0 and `Final Score (%)`) and the target Smart Frisbee hardware architecture (**Adafruit QT Py ESP32 Pico / `ESP32-PICO-V3-02`** at 3.3 V, **`ICM-45686` + `MMC5983MA`** I2C sensor board, **`HPL402323-2C`** 1S 3.7 V LiPo with **`MCP73831`** charger, **`175 g ± 10 g`** total disc mass cap). **No UWB datasheets (neither Ai-Thinker BU03 nor Qorvo DW3220), no battery datasheet, no UWB schematics/code, and no indoor frisbee court dimensions exist in the workspace**—these must be sourced from primary external specifications.

---

## 1. Observation

### 1.1 `Decision Matrix/` Structure, Conventions, and Existing Matrices
Directory `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` contains **8 files** (4 paired `.csv` and `.md` files; no `.xlsx`, `.ods`, `.docx`, or `.py` files):
1. `component decision matrix.csv` & `component decision matrix.md`
2. `6dof imu decision matrix.csv` & `6dof imu decision matrix.md`
3. `9dof imu decision matrix.csv` & `9dof imu decision matrix.md`
4. `magnetometer decision matrix.csv` & `magnetometer decision matrix.md`

**Observed Formatting & Scoring Conventions:**
- **Scoring Scale:** `1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent` (`*.md`, Section 3, e.g., `6dof imu decision matrix.md:39`), scored in **0.5-point increments** (e.g., `4.5`, `3.5`, `2.5`).
- **Criteria Count & Weights:** Every matrix uses **7 weighted criteria** summing strictly to **100%**:
  - `component decision matrix.csv:1`: `High_Spin_Capability (25%)`, `Accuracy_and_Noise (20%)`, `Sampling_ODR_Bandwidth (15%)`, `Impact_Shock_Range (15%)`, `Power_Consumption (10%)`, `Connection_Type_SPI_I2C (10%)`, `Weight_Footprint (5%)`.
  - `6dof imu decision matrix.csv:1`: `Gyro FSR (25%)`, `Accel Shock Range (20%)`, `Accuracy & Noise (15%)`, `ODR & FIFO (15%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Footprint (5%)`.
  - `9dof imu decision matrix.csv:1`: `Mag Spin ODR (25%)`, `Gyro/Accel FSR (20%)`, `Fusion & Transparency (15%)`, `Accuracy & Calibration (15%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Integration (5%)`.
  - `magnetometer decision matrix.csv:1`: `ODR / Bandwidth (25%)`, `Accuracy & Noise (20%)`, `Dynamic Range (15%)`, `Offset & Degaussing (10%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Footprint (10%)`.
- **Formula (verified across all 21 candidate rows in all 4 CSVs):**
  - $\text{Weighted Total (out of 5.0)} = \sum_{i=1}^{7} (\text{Score}_i \times \text{Weight}_i)$ (reported to 3 decimal places in `.md`, exact value in `.csv`).
  - $\text{Final Score (\%)} = \frac{\text{Weighted Total}}{5.0} \times 100\%$ (reported to 1 decimal place with `%` in `.md` and 3 of 4 `.csv` files; `component decision matrix.csv` omits the `%` sign).
- **Markdown Section Template (consistent across all 4 `.md` files):**
  - Metadata header: `Project`, `Target Platform`, `Primary Challenge`, `Literature Grounding`, `Datasheet Directory`.
  - `## 1. Executive Summary & Top 2 Selection`
  - `## 2. Evaluation Criteria & Weighting Rationale` (table: Criterion, Weight %, Engineering & Literature Rationale)
  - `## 3. Weighted Decision Matrix Table`
  - `## 4. In-Depth Comparative Analysis` (Top 1 rationale, Top 2 rationale, Observations on Other Candidates)
  - `## 5. Component Specifications, Datasheets & Purchase Links`
- **No UWB decision matrix exists in `Decision Matrix/`.**

---

### 1.2 `datasheets/` Inventory and Extracted Local Vendor Specifications
Directory `/home/ayman/OneDrive/Year 3/Third Year Project/Code/datasheets/` contains **17 PDF files** (14 at top level, 3 inside `Selected/`):
- **UWB Datasheets Present:** **None.** Neither Ai-Thinker BU03 nor Qorvo DW3220 (nor any other UWB IC/module) datasheet is present in `datasheets/` or anywhere else in the workspace (`grep_search` for `BU03` and `DW3` returned 0 results).
- **Battery / Charger Datasheets Present:** **None.**
- **MCU Datasheets Present (identical combined datasheet v1.5 for ESP32-PICO series, 65 pages):**
  - `datasheets/esp32-pico-v3-02_datasheet_en.pdf` and `datasheets/esp32-pico-d4_datasheet_en.pdf` (*ESP32-PICO Series Datasheet v1.5*, covering D4, V3, V3-02; marked NRND):
    - **Target variant (`ESP32-PICO-V3-02`, Table 1, p. 11):** Chip rev v3.0/v3.1, **8 MB Quad SPI in-package flash**, **2 MB Quad SPI in-package PSRAM**, package dimensions **`7.0 × 7.0 × 1.11 mm`**.
    - **CPU & Radios (Features, p. 4):** Xtensa dual-core 32-bit LX6 up to 240 MHz, 448 KB ROM, 520 KB SRAM, 16 KB RTC SRAM; Wi-Fi 802.11b/g/n (2412–2484 MHz, up to 150 Mbps); Bluetooth v4.2 BR/EDR + BLE.
    - **Operating Supply & Logic Voltage (Table 17, p. 37; Table 18, p. 38):** `VDDA, VDD3P3, VDD3P3_RTC, VDD_SDIO`: **3.0 – 3.6 V (Typ 3.3 V)**; `VDD3P3_CPU`: 1.8 – 3.6 V (Typ 3.3 V); Cumulative input current `IVDD`: min **0.5 A** (`500 mA`). Logic levels (at 3.3 V): $V_{IH} \ge 0.75 \times V_{DD1}$, $V_{IL} \le 0.25 \times V_{DD1}$, max source current 40 mA (`VDD3P3_CPU`/`RTC`), 20 mA (`VDD_SDIO`), max sink 28 mA.
    - **Interfaces (Features, p. 4; Table 4, pp. 18–20; Section 4.2, p. 30+):** Up to **31 GPIOs** on the `ESP32-PICO-V3-02` SiP (5 strapping, 4 used for in-package flash/PSRAM, 6 input-only `GPIO34–39`), **SPI** (`SPI0/1` internal flash/PSRAM, **`SPI2` (`HSPI`)** & **`SPI3` (`VSPI`)** master/slave), **3× UART** (`UART0/1/2` remappable via GPIO Matrix), **I2C**, SDIO/SPI slave (0–50 MHz), 10 capacitive-sensing GPIOs.
    - **Current Consumption @ 3.3 V, 25 °C (Tables 19–20, p. 39):**
      - Wi-Fi Active TX Peak: **370 mA** (802.11b 19.5 dBm), **270 mA** (802.11g 14 dBm), **250 mA** (802.11n HT20 13 dBm), **205 mA** (802.11n HT40 13 dBm).
      - Wi-Fi Active RX: **113 mA** (HT20), **120 mA** (HT40).
      - Modem-sleep (CPU on, RF off): **30–68 mA** (@ 240 MHz), **27–44 mA** (@ 160 MHz), **20–31 mA** (@ 80 MHz).
      - Light-sleep: **0.8 mA**; Deep-sleep: **150 µA** (ULP on) / **10 µA** (RTC timer+mem) / **5 µA** (RTC timer only); Power-off (`CHIP_PU` low): **1 µA**.
- **Selected On-Board Sensor Datasheets (`datasheets/Selected/`):**
  1. `datasheets/Selected/TDK_DS_000577_ICM_45686.pdf` (*DS-000577 Rev 1.0, 200 pp.* — used in PCB & `esp32_pico_imu_telemetry.ino`):
     - Package: `2.5 × 3.0 × 0.81 mm` 14-pin LGA (p. 15).
     - Supply (`Table 3, p. 20`): `VDD` **1.71 – 3.6 V** (Typ 1.8 V), `VDDIO` **1.08 – 3.6 V** (Typ 1.8 V).
     - Supply Current (`Table 3, p. 20`): 6-Axis LN Mode **420 µA** @ 1600 Hz, **440 µA** @ 6400 Hz; 6-Axis LP Mode **325 µA** @ 200 Hz, **220 µA** @ 50 Hz; Full-Chip Sleep **2.2 µA**.
     - Interfaces (p. 1): 12.9 MHz I3C, 1 MHz I2C, 24 MHz SPI; ±4000 dps gyro, ±32 g accel.
  2. `datasheets/Selected/MMC5983MA_Datasheet.pdf` (*Rev. A, 20 pp.* — used in PCB & `esp32_pico_imu_telemetry.ino`):
     - Package: `3.0 × 3.0 × 1.0 mm` LGA (p. 1).
     - Supply (`Specifications, p. 2`): `VDD` **2.8 – 3.6 V** (Typ 3.0 V), `VDDIO` **2.8 – 3.6 V** (Typ 3.0 V).
     - Supply Current (`Specifications, p. 2`): At 7 measurements/s: **450 µA** (BW=00), **225 µA** (BW=01), **112.5 µA** (BW=10), **32 µA** (BW=11); Power-Down **1.0 µA**. Note 1 states: *"Supply current is proportional to how many measurements performed per second."* (Note: `Decision Matrix/magnetometer decision matrix.md:86` lists `1.2 mA @ 1kHz (0.4 mA @ 100Hz)`, whereas the datasheet table on p. 2 explicitly gives 7 meas/s figures only.)
     - Interfaces (p. 1–2): 400 kHz Fast-Mode I2C, 10 MHz SPI; 1000 Hz max ODR.
  3. `datasheets/Selected/ICM_20649_Datasheet.pdf` (*DS-000192 Rev 1.0, 89 pp.* — Decision Matrix winner, not on current KiCad PCB):
     - Package: `3.0 × 3.0 × 0.9 mm` 24-pin QFN (p. 1, 10).
     - Supply (`Table 3, p. 14`): `VDD`/`VDDIO` **1.71 – 3.6 V**; 6-Axis LN Mode **3.21 mA**; LP Mode (102.3 Hz) **1.27 mA**; Full-Chip Sleep **8 µA**.
- **Other IMU/Mag Datasheets in `datasheets/` (for reference):** `BMI088_Datasheet.pdf`, `BMM350_Datasheet.pdf`, `BNO055_Datasheet.pdf`, `BNO085_Datasheet.pdf`, `DS_lis2mdl.pdf`, `lis2mdl.pdf`, `ICM-45686_datasheet.pdf`, `ICM_20948_Datasheet.pdf`, `LIS3MDL_Datasheet.pdf`, `LSM6DSOX_Datasheet.pdf`, `MLX90393_Datasheet.pdf`.

---

### 1.3 Project Integration Context
1. **MCU & Hardware Interface Architecture (`esp32_pico_imu_telemetry/`, `prototype_thomas_code/`, `Decision Matrix/*.md`):**
   - **Development Board:** **Adafruit QT Py ESP32 Pico** (using **`ESP32-PICO-V3-02`**), 3.3 V logic/power (`esp32_pico_imu_telemetry/README.md:3,24-33`; `esp32_pico_imu_telemetry.ino:4,45-48`; `prototype_thomas_code.ino:4-7,39-48`).
   - **Pins Already Consumed / Assigned in Code:**
     - Onboard STEMMA QT I2C (`Wire1` / `Wire` in main telemetry): `SDA = GPIO 22`, `SCL = GPIO 19` @ 400 kHz (`esp32_pico_imu_telemetry.ino:46-48`; `prototype_thomas_code.ino:40-41`; `Decision Matrix/component decision matrix.md:70`). *(Note: `esp32_pico_imu_telemetry/README.md:16,29` mistakenly states `GPIO 23 (SCL)`, conflicting with all `.ino` firmware and Decision Matrix docs which use `GPIO 19`.)*
     - Castellated edge I2C fallback (`Wire` in `prototype_thomas_code.ino:44-45`): `SDA = GPIO 4`, `SCL = GPIO 33`.
     - Note that on the **Adafruit QT Py ESP32 Pico** breakout, only a subset of the SiP's 31 GPIOs are broken out to the STEMMA QT port and 11 castellated edge I/O pads (plus TX/RX, MOSI/MISO/SCK, A0–A3, SDA/SCL—exact QT Py board schematic is **not** in the workspace, though `GPIO 22/19` and `GPIO 4/33` are directly evidenced in code).
   - **Auxiliary Rig Folders (`bldc_test_rig_controller/`, `photodiode_tachometer_test/`):** Use a separate benchtop **LilyGO T-Display-S3 (ESP32-S3)** to spin the test rig (`bldc_test_rig_controller/README.md:3`) and measure RPM optically (`photodiode_tachometer_test/README.md:5`), not mounted inside the frisbee.

2. **Existing Custom PCB & Footprints (`PCB/`, `Footprints/`):**
   - `PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb` (KiCad 10.0, dated `2026-10-28`) is a **sensor-only daughterboard** (`15.05 mm × 15.85 mm`, from `Edge.Cuts` `gr_rect` `(109.275, 53.45)` to `(124.325, 69.3)`, 2-layer 1.5 mm FR4).
   - BOM (`PCB/.../Bill Of Materials/3rd Year Project PCB.csv:1-7`) & PCB footprints contain **8 SMD components total**: `U1` (`ICM-45686`), `U2` (`MMC5983MA`), `C1` (`10uF`), `C2` (`1uF`), `C5, C6` (`0.1u`), `R1, R2` (`2.7k` I2C pull-ups).
   - PCB nets (`GND`, `VCC`, `SCL Input`, `SDA Input`, `Interupt IMU Input`, `Interupt Input`, `Net-(U2-CAP)`) confirm **I2C-only wiring** (`U2-SPI_SDO` is unconnected) and **zero UWB, MCU, battery, or charging circuitry** on this existing PCB.
   - `Footprints/` contains KiCad symbols/footprints/STEP models only for `ICM-45686` and `MMC5983MA`.

3. **Power Budget & Battery Specs (`Risk Assessment/`, `ra2_text.txt`, `Decision Matrix/*.md`):**
   - **Battery Part:** **1S 3.7 V LiPo `HPL402323-2C`** with integrated factory Protection Circuit Module (PCM) (`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:192,198`; `ra2_text.txt:373,384`).
   - **Charging IC:** **Microchip `MCP73831`** CC/CV LiPo charger clamped at `4.20 V ± 0.75%`, charge current limited via $R_{PROG}$ to $\le 1\text{C}$ (`250–400 mA`) (`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:206`; `ra2_text.txt:394`).
   - **Capacity References:** `Decision Matrix/*.md` (e.g., `component decision matrix.md:34`) state compact LiPo packs in the **`100–300 mAh`** class. **No explicit mAh rating, discharge C-rate, voltage regulator part number/current limit, or target flight runtime is recorded in any workspace file or datasheet** (the `250–400 mA` $\le 1\text{C}$ charge limit is the closest quantitative indicator).
   - **Existing Load Current (observed from datasheets):**
     - `ESP32-PICO-V3-02` @ 3.3 V: 20–68 mA CPU active (modem-sleep), 113–120 mA Wi-Fi RX, up to 205–370 mA Wi-Fi TX peak (`esp32-pico-v3-02_datasheet_en.pdf`, Tables 19–20, p. 39).
     - `ICM-45686`: 0.325 mA (200 Hz LP) / 0.42 mA (1600 Hz LN) (`TDK_DS_000577_ICM_45686.pdf`, Table 3, p. 20).
     - `MMC5983MA`: 0.45 mA @ 7 meas/s BW=00 (`MMC5983MA_Datasheet.pdf`, p. 2; scaled at 1 kHz per Note 1, `1.2 mA` cited in `magnetometer decision matrix.md:86`).

4. **Mechanical, Weight & Form Factor Constraints (`Risk_Assessment_Draft_Smart_Frisbee.md`, `Risk Assessment/`, `Literature_Review/`, `3D Prints/`):**
   - **Total Disc Mass Limit:** **`175 g ± 10 g`** (standard WFDF / USA Ultimate disc specification) (`Risk_Assessment_Draft_Smart_Frisbee.md:119,121`; `Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:177`).
   - **Aerodynamic / Spin Sensitivity:** *Lee et al. (2018)* (`sensors-18-03564-v2.pdf`, cited in `component decision matrix.md:36`) notes payload mass reduction from 37 g to 15 g cuts aerodynamic drag and spin-down by 30%.
   - **Packaging & Impact Protection:** All electronics and the LiPo pouch cell are housed inside a **centrally balanced, rigid 3D-printed PLA/PETG hub/enclosure** lined with EVA foam/silicone cushioning (`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:121,177,199`), **completely recessed flush inside the central hub with smooth exterior contours and no protruding pins, sharp edges, or external brackets** (`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:177`).
   - **Dynamic Loads:** Spin rate up to **`7000°/s`** ($\approx 19.44\text{ Hz} \approx 1167\text{ RPM}$), throwing speeds **`10–25 m/s`**, and ground-impact/release accelerations exceeding **`16–30 g`** (`Risk_Assessment_Draft_Smart_Frisbee.md:18,119`; `component decision matrix.md:5,33`).
   - **`3D Prints/Rotating Rig/Rig Plate.stl`:** `9.50 × 9.50 × 1.00 mm` mounting/rig plate STL (936 triangles); no frisbee hub STL is present yet.

5. **Intended UWB System Architecture & Literature Context (`Risk_Assessment_Draft_Smart_Frisbee.md`, `ra2_text.txt`, `Literature_Review/Use_of_UBW_in_sports.pdf`):**
   - **Goal:** 3D spatial flight tracking / localization of the instrumented frisbee (`Risk_Assessment_Draft_Smart_Frisbee.md:2,17,18,44,58,113-121`; `ra1_text.txt:16`; `ra2_text.txt:374`).
   - **Topology Evidenced:** Onboard UWB transceiver **tag** powered by the 1S LiPo inside the frisbee (`ra2_text.txt:373-374`; `Risk_Assessment_Draft_Smart_Frisbee.md:18,58`) communicating with **perimeter UWB anchor nodes mounted on tripods or lighting stands** around the field/hall (`Risk_Assessment_Draft_Smart_Frisbee.md:119-121`). Firmware includes WBS 3.6 (`UWB Backend`) and WBS 2.2 (`UWB Subsystem Circuit Design`) (`Risk_Assessment_Draft_Smart_Frisbee.md:44,58`).
   - **Literature (`Literature_Review/Use_of_UBW_in_sports.pdf`, Pino-Ortega & Rico-González 2020):**
     - Reviews team-sport UWB LPS (Realtrack WIMU PRO, KINEXON ONE, Ubisense Series 7000): typically **6–16 perimeter anchors**, **TDOA / TOA / hybrid** algorithms (pp. 2, 5–8; notes TOA and TDOA are superior to AOA/RSS for UWB bandwidth $\ge 0.5\text{ GHz}$), sampling rates **18–55 Hz** (WIMU PRO `<55 Hz`, KINEXON `10–1000 Hz`, pp. 6–7), achieving ~4–10 cm MAE indoors/outdoors (pp. 3, 5).
     - **Not present in workspace:** No project specification for TWR vs. TDoA protocol choice, target UWB update rate, number of anchors, or indoor Ultimate Frisbee court dimensions (risk assessments mention 50 m outdoor throwing corridors and "Indoor Sports Hall" at `Risk_Assessment_Draft_Smart_Frisbee.md:115,121`, without court L×W numbers).

---

## 2. Logic Chain
1. From `Decision Matrix/*.csv` and `*.md` (Observation 1.1), the project has an established, uniform decision-matrix standard (`.csv` + `.md`, 1–5 scale in 0.5 steps, 7 criteria summing to 100%, explicit power criterion weighted at 10%, `Weighted Total` / 5.0 and `%` score). Any new UWB module and UWB IC decision matrices should adopt this exact schema and mathematical convention.
2. From `esp32_pico_imu_telemetry.ino`, `prototype_thomas_code.ino`, and `esp32-pico-v3-02_datasheet_en.pdf` (Observations 1.2 & 1.3.1), the host MCU is an **Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`)** operating at **3.3 V** with hardware **SPI (`SPI2`/`SPI3`), UART, and I2C** available, where `GPIO 22/19` is already occupied by the `ICM-45686` + `MMC5983MA` I2C bus. Thus, any UWB candidate must support **3.3 V logic/supply** (or regulated 3.3 V -> UWB rail) and **SPI or UART** interfacing within the limited free GPIO pads on the QT Py breakout.
3. From `Risk_Assessment_Complete_Draft_COP_Aligned.md` and `esp32-pico-v3-02_datasheet_en.pdf` (Observations 1.2 & 1.3.3), the frisbee payload runs on a single small **1S 3.7 V LiPo (`HPL402323-2C`, ~100–300 mAh class)** while the ESP32-PICO already draws 20–68 mA active (up to 370 mA if Wi-Fi TX is active). Consequently, UWB TX/RX/idle/sleep current draw and supply voltage compatibility directly govern battery feasibility and brownout margin—justifying explicit, quantitative **Power Efficiency** weighting in the UWB decision matrices.
4. From `Risk_Assessment_Complete_Draft_COP_Aligned.md:177` and `3rd Year Project PCB.kicad_pcb` (Observations 1.3.2 & 1.3.4), the total disc weight is capped at **`175 g ± 10 g`**, electronics must sit **recessed flush inside a compact central 3D-printed hub** with **no protruding external antennas/pins** and withstand **`7000°/s` spin + landing shocks**, and the existing PCB is a tiny `15.05 × 15.85 mm` sensor board. This directly constrains physical footprint/antenna integration (e.g., onboard PCB/chip antenna vs. external U.FL/SMA whip, SMD IC vs. module PCB area) and favors compact, lightweight modules or QFN transceiver ICs.
5. From `datasheets/` and `Literature_Review/` (Observations 1.2 & 1.3.5), **no UWB datasheets, BU03/DW3220 references, or indoor frisbee court dimensions exist locally**. Therefore, downstream research must source primary vendor datasheets (for Ai-Thinker BU03, Qorvo DW3220, and alternative modules/ICs) and authoritative indoor Ultimate Frisbee court dimensions online to compute the required diagonal range $\sqrt{L^2 + W^2}$.

---

## 3. Caveats
- **Missing Primary Artifacts in Workspace:**
  - Zero UWB datasheets (neither BU03 nor DW3220) exist in `datasheets/`.
  - Zero `HPL402323-2C` LiPo battery datasheet or exact mAh/C-rate spec exists in `datasheets/` (only the part number, `MCP73831` charger `250–400 mA` $\le 1\text{C}$ note, and `100–300 mAh` generic range in Decision Matrix docs are present).
  - No voltage regulator (LDO/buck) schematic/part number for the 3.3 V rail inside the frisbee is present in `PCB/` (the KiCad project is only the `ICM-45686` + `MMC5983MA` sensor daughterboard; the QT Py ESP32 Pico's onboard LDO specs are not documented locally).
  - No indoor frisbee court dimensions, UWB update rate requirement, or TWR vs. TDoA architecture lock exists in the workspace.
- **Minor Workspace Internal Discrepancy Noted:**
  - `esp32_pico_imu_telemetry/README.md:16,29` lists STEMMA QT `SCL` as `GPIO 23`, whereas `esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino:47`, `prototype_thomas_code/prototype_thomas_code.ino:41`, and `Decision Matrix/component decision matrix.md:70` all use `GPIO 19` (`SDA=22, SCL=19`).
  - `Decision Matrix/magnetometer decision matrix.md:86` lists `1.2 mA @ 1 kHz` for `MMC5983MA`, whereas `datasheets/Selected/MMC5983MA_Datasheet.pdf:2` explicitly tabulates current only at 7 meas/s (`450 µA` at BW=00) with Note 1 stating current scales proportionally with measurement rate.
  - `Risk_Assessment_Complete_Draft_COP_Aligned.md` (updated draft) omits UWB outdoor tests at Hyde Park compared to the earlier `Risk_Assessment_Draft_Smart_Frisbee.md` (which explicitly includes WBS 2.2 UWB circuit design, WBS 3.6 UWB backend, and WBS 4.4 UWB field tests).

---

## 4. Conclusion
The workspace provides a complete integration baseline and decision-matrix template for UWB selection, but contains **no UWB datasheets, no UWB candidate data, and no indoor court dimensions**:
- **Decision Matrix Standard to Match:** Paired `.csv` + `.md` files with 7 weighted criteria summing to 100%, 1–5 scoring (0.5 increments), `Weighted Total (out of 5.0)`, and `Final Score (%)`.
- **Host Integration Envelope:** **Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`)**, **3.3 V logic/supply** (`3.0–3.6 V`), **SPI / UART** available (I2C `GPIO 22/19` already used by `ICM-45686` + `MMC5983MA`), powered by a **1S 3.7 V LiPo (`HPL402323-2C`)** charged via **`MCP73831` (250–400 mA $\le 1\text{C}$)**, recessed flush in a central 3D-printed hub within a **`175 g ± 10 g`** total disc weight limit and **`7000°/s`** spin / **`>16–30 g`** impact environment.
- **Immediate Next Step for Research Agents:** Obtain primary vendor datasheets for **Ai-Thinker BU03**, **Qorvo DW3220**, and alternative pre-built UWB modules and bare transceiver ICs, plus official **WFDF / USA Ultimate indoor frisbee court dimensions**, to populate verified specs and build the UWB Decision Matrices.

---

## 5. Verification Method
All observations can be independently verified with these read-only commands from `/home/ayman/OneDrive/Year 3/Third Year Project/Code`:
1. **Verify Decision Matrix file list, weights, and exact arithmetic:**
   ```bash
   ls -la "Decision Matrix/"
   python3 -c '
   import csv, glob, re
   for p in sorted(glob.glob("Decision Matrix/*.csv")):
       rows = list(csv.reader(open(p)))
       w = [(i, int(re.search(r"\((\d+)%\)", h).group(1))/100) for i, h in enumerate(rows[0]) if re.search(r"\((\d+)%\)", h)]
       assert abs(sum(wt for _, wt in w) - 1.0) < 1e-9
       for r in rows[1:]:
           if r:
               tot = sum(float(r[i])*wt for i, wt in w)
               assert abs(tot - float(r[-2])) < 1e-6
   print("All 4 Decision Matrix CSVs verified.")'
   ```
2. **Verify absence of UWB datasheets / BU03 / DW3220 in workspace:**
   ```bash
   ls -la datasheets/ datasheets/Selected/
   grep -rniE "bu03|dw3220|dw3000|dw1000|decawave|qorvo|ai-thinker" . --exclude-dir=.agents
   ```
3. **Verify KiCad PCB dimensions & BOM:**
   Inspect `PCB/3rd Year Project PCB/3rd Year Project PCB/Bill Of Materials/3rd Year Project PCB.csv` and `Edge.Cuts` `gr_rect` in `PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb`.
4. **Verify PDF specs:**
   Run `pdftotext` on `datasheets/esp32-pico-v3-02_datasheet_en.pdf` (pp. 4, 11, 18–20, 37–39), `datasheets/Selected/TDK_DS_000577_ICM_45686.pdf` (pp. 15, 20), `datasheets/Selected/MMC5983MA_Datasheet.pdf` (pp. 1–2), and `Literature_Review/Use_of_UBW_in_sports.pdf` (pp. 1–9).
5. **Invalidation Conditions:** This survey is invalidated if new UWB datasheets, schematics, battery specs, or updated Decision Matrices are added to the workspace outside `.agents/`.
