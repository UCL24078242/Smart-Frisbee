# Decision Matrix Design, Power Normalization & Project Integration Blueprint (`teamwork_explorer_m1_3`)

**Core Summary:** All 4 existing Decision Matrix pairs (`.csv` + `.md`) follow a uniform 7-criterion (`100%`), `1–5` (`0.5`-step) scoring schema that our two UWB Decision Matrices should replicate verbatim, with **Power Efficiency** elevated to **`20%`** and **Court Diagonal Range (`44.72 m` / `49.19 m`)** weighted at **`20%`**. To prevent false comparisons across incompatible datasheet test regimes (e.g., Ai-Thinker `BU03` frame-averaged `16.25–26.43 mA` vs. `DWM3000` continuous `40–55 mA` vs. `DW3220` `47 µF` single-frame `14–19 mA`) and missing meter ranges, Power Efficiency and Range must be scored using a **zero-extrapolation like-for-like normalization rubric**, while hardware selection must align with the **Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`)**'s 11 free 3.3 V edge GPIOs (`SPI: 14/12/13`, `UART: 32/7`), `600 mA` `AP2112` LDO, and flush central-hub packaging.

---

## 1. Observation

### 1.1 Existing `Decision Matrix/` Format & Conventions
Direct inspection of all 8 files in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` establishes the exact workspace standard:

| File Pair | Candidate Type | Exact 7 Criteria & Weights | CSV Summary Columns | `.md` Sections |
| :--- | :--- | :--- | :--- | :--- |
| `component decision matrix.{csv,md}` | System combos (IMU+Mag) | `High_Spin_Capability (25%)`, `Accuracy_and_Noise (20%)`, `Sampling_ODR_Bandwidth (15%)`, `Impact_Shock_Range (15%)`, `Power_Consumption (10%)`, `Connection_Type_SPI_I2C (10%)`, `Weight_Footprint (5%)` | `Total_Weighted_Score`, `Percentage_Score` (no `%`) | Metadata + §§1–5 |
| `6dof imu decision matrix.{csv,md}` | 6-DoF ICs | `Gyro FSR (25%)`, `Accel Shock Range (20%)`, `Accuracy & Noise (15%)`, `ODR & FIFO (15%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Footprint (5%)` | `Weighted Total (out of 5.0)`, `Final Score (%)` (with `%`) | Metadata + §§1–5 |
| `9dof imu decision matrix.{csv,md}` | 9-DoF IMUs/breakouts | `Mag Spin ODR (25%)`, `Gyro/Accel FSR (20%)`, `Fusion & Transparency (15%)`, `Accuracy & Calibration (15%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Integration (5%)` | `Weighted Total (out of 5.0)`, `Final Score (%)` (with `%`) | Metadata + §§1–5 |
| `magnetometer decision matrix.{csv,md}` | 3-axis Mags | `ODR / Bandwidth (25%)`, `Accuracy & Noise (20%)`, `Dynamic Range (15%)`, `Offset & Degaussing (10%)`, `Power Consumption (10%)`, `Interface Support (10%)`, `Weight & Footprint (10%)` | `Weighted Total (out of 5.0)`, `Final Score (%)` (with `%`) | Metadata + §§1–5 |

Verbatim conventions verified in `6dof imu decision matrix.{csv,md}`, `9dof imu decision matrix.{csv,md}`, and `magnetometer decision matrix.{csv,md}`:
- **Scoring scale & precision:** `1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent`, scored in **`0.5`-point increments** (`*.md:39`).
- **CSV weight header syntax:** Every criterion column header ends with `(<integer>%)`, e.g., `Power Efficiency (20%)`, enabling automated regex parsing `r"\((\d+)%\)"` (`survey_1/handoff.md:149`).
- **Arithmetic:**
  $$\text{Weighted Total (out of 5.0)} = \sum_{i=1}^{7} (\text{Score}_i \times w_i), \qquad \text{Final Score (\%)} = \frac{\text{Weighted Total}}{5.0} \times 100\%$$
  - In `.csv`: criterion scores to `1` decimal place (`5.0`, `4.5`), `Weighted Total (out of 5.0)` exact (`4.675`, `4.5`, `4.525`), `Final Score (%)` to `1` decimal place with `%` (`93.5%`).
  - In `.md` Section 3: criterion headers use `[XX%]` (e.g. `Power Draw [10%]`), `Weighted Total (out of 5.0)` formatted to **3 decimal places** (`4.675`, `4.500`), `Final Score (%)` formatted to **1 decimal place with `%`** (`93.5%`).
- **Markdown structure:**
  - Title `# ...` + 5-field metadata block (`**Project:**`, `**Target Platform:**`, `**Primary Challenge:**`, `**Literature Grounding:**`, `**Datasheet Directory:**` / primary sources)
  - `## 1. Executive Summary & Top 2 Selection` (comparison table + key justifications)
  - `## 2. Evaluation Criteria & Weighting Rationale` (table: `Evaluation Criterion | Weight (%) | Engineering & Literature Rationale`, ending with `**TOTAL** | **100%**`)
  - `## 3. Weighted Decision Matrix Table`
  - `## 4. In-Depth Comparative Analysis` (`### Why Solution 1 Ranked #1`, `### Why Solution 2 Ranked #2`, `### Observations on Other Candidates:`)
  - `## 5. Component Specifications, Datasheets & Purchase Links`

### 1.2 Project Hardware, Bus & Packaging Envelope (Directly Verified)
1. **Host Board (`Adafruit QT Py ESP32 Pico`, `ESP32-PICO-V3-02`):**
   - Dimensions & Mass (`adafruit.com/product/5395`, lines 430–431): **`22.0 × 17.9 × 5.9 mm`**, **`2.3 g`**.
   - Supply & Regulator (`learn.adafruit.com/adafruit-qt-py-esp32-pico/overview` & `/pinouts`): Onboard **`AP2112`** `3.3 V` LDO rated **`600 mA` peak**; underside `VBAT` `+`/`-` pads with diode protection for **`3 V–6 V`** external battery packs (matches `1S 3.7 V` LiPo `HPL402323-2C` charged via `MCP73831` at `4.20 V`, `≤1C / 250–400 mA`, `Risk_Assessment_Complete_Draft_COP_Aligned.md:192,198,206`).
   - Board Power Draw (Adafruit PPK2 @ `3.3 V`, `learn.adafruit.com/.../low-power-usage`): Normal active `45.5 mA`; Light sleep `2 mA`; Deep sleep `73.5 µA`. (`ESP32-PICO` Datasheet v1.5 Tables 19–20, p. 39: CPU modem-sleep `20–68 mA`, Wi-Fi RX `113–120 mA`, Wi-Fi TX peak `205–370 mA`).
   - Exact GPIO Allocation (`arduino-esp32/variants/adafruit_qtpy_esp32/pins_arduino.h` cross-checked with `ESP32-PICO` DS v1.5 Tables 4, 5, 7, 8, pp. 18–23):
     - **Already Consumed (`STEMMA QT` / `Wire1`)**: `GPIO 22` (`SDA1`), `GPIO 19` (`SCL1`) @ `400 kHz` (`esp32_pico_imu_telemetry.ino:46-48`; `prototype_thomas_code.ino:40-41`). *(Note: `esp32_pico_imu_telemetry/README.md:16,29` erroneously cites `GPIO 23`, which is `NC` on `ESP32-PICO-V3-02` per Datasheet Table 7, pin 36, p. 22).*
     - **Internal / Reserved on QT Py / SiP**: `GPIO 5` (`PIN_NEOPIXEL`, strapping pin), `GPIO 8` (`NEOPIXEL_POWER`), `GPIO 0` (`BOOT` button, strapping pin), `GPIO 1/3` (`U0TXD/U0RXD` USB bridge), `GPIO 6/9/10/11` (in-package flash/PSRAM, Table 5, p. 21).
     - **11 Free Castellated Edge GPIOs (`3.3 V` logic ONLY)**:
       - Hardware SPI (`HSPI`): `SCK = GPIO 14`, `MISO = GPIO 12` (**`MTDI` strapping pin — internal pull-down `0` selects `3.3 V VDD_SDIO`; pulling high at reset switches `VDD_SDIO` to `1.8 V`!**), `MOSI = GPIO 13`.
       - Analog / General GPIO: `A0 = GPIO 26` (`DAC2`), `A1 = GPIO 25` (`DAC1`), `A2 = GPIO 27` (`SS`), `A3 = GPIO 15` (`MTDO` strapping pin, internal pull-up `1`).
       - Hardware UART (`Serial1`): `TX = GPIO 32`, `RX = GPIO 7` (freed on `ESP32-PICO-V3-02`, Table 7, p. 22).
       - Secondary I2C (`Wire`): `SDA = GPIO 4`, `SCL = GPIO 33`.
2. **Existing Custom Sensor PCB (`PCB/.../3rd Year Project PCB.kicad_pcb` & `3rd Year Project PCB.csv`):**
   - `15.05 × 15.85 mm` (`Edge.Cuts` `(109.275, 53.45)` to `(124.325, 69.3)`), 2-layer `1.5 mm` FR4, 8 SMD components (`U1 = ICM-45686`, `U2 = MMC5983MA`, `4` 0603 caps, `2` `2.7 kΩ` I2C pull-ups). **I2C-only** (`U2-SPI_SDO` unconnected) with **zero MCU, UWB, RF antenna, battery, or charger circuitry**.
3. **Mechanical & Court Range Envelope:**
   - Disc mass `175 g ± 10 g`; electronics **recessed flush inside central 3D-printed PLA/PETG hub** with smooth contours and **no protruding pins/antennas** (`Risk_Assessment_Complete_Draft_COP_Aligned.md:177`); spin up to `7000°/s` (`19.44 Hz`), landing shocks `> 16–30 g` (`component decision matrix.md:5,33`).
   - Required Court Diagonal (`survey_2/handoff.md:45-46`): **`44.72 m`** (`40 × 20 m` EUF v10 / UKU 2025–2028 standard) and **`49.19 m`** (`44 × 22 m` EUF max upper bound, `~50 m` design target).

---

## 2. Logic Chain — Decision Matrix Blueprint

### 2.1 Deliverable Files & Structure (`Decision Matrix/`)
Create 3 aligned files in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/`:
1. `uwb module decision matrix.csv` & `uwb module decision matrix.md` — **Matrix 1: Pre-Built UWB Modules & Breakout Boards** (including Baseline `Ai-Thinker BU03` + shortlisted alternatives & breakout assessment).
2. `uwb transceiver ic decision matrix.csv` & `uwb transceiver ic decision matrix.md` — **Matrix 2: Bare UWB Transceiver ICs & SoCs** (including Baseline `Qorvo DW3220` + shortlisted transceiver-only ICs & MCU+UWB SoCs, plus documented NDA/proprietary exclusions).
3. `uwb hardware selection summary.md` — **Cross-Category Synthesis** (`PROJECT.md:36`): indoor court diagonal derivation, explicit conclusion on whether alternatives outperform `Ai-Thinker BU03` and `Qorvo DW3220` (`ORIGINAL_REQUEST.md` R1), and QT Py + carrier PCB integration roadmap.

**Exact CSV Headers:**
- **Matrix 1 (`uwb module decision matrix.csv`):**
  `Rank,Part Number,Manufacturer,Core Silicon & Antenna,Rated Range / Link,Power (TX / RX / Sleep),RF Range & Link Margin (20%),Power Efficiency (20%),Host Integration & Electrical Compatibility (15%),Antenna Integration & Flush Hub Packaging (15%),Size Mass & Robustness (10%),Positioning Accuracy & Features (10%),Availability Documentation & Cost (10%),Weighted Total (out of 5.0),Final Score (%)`
- **Matrix 2 (`uwb transceiver ic decision matrix.csv`):**
  `Rank,Part Number,Manufacturer,Architecture & Package,AoA / PDoA,Power (TX / RX / Sleep),Power Efficiency (20%),RF Link Budget & Court Range (20%),Standards & Positioning Features (15%),Host Electrical & Interface Compatibility (15%),Package Assembly & RF BOM Complexity (15%),Lifecycle Availability & NDA Access (10%),Die Footprint & Rail Integration (5%),Weighted Total (out of 5.0),Final Score (%)`

### 2.2 Designed 7 Weighted Criteria & Rationale

#### Matrix 1: Pre-Built UWB Modules & Breakout Boards (Sum = `100%`)
| # | Criterion | Weight | Project-Grounded Engineering Rationale |
| :-: | :--- | :---: | :--- |
| 1 | **RF Range & Link Margin (`44.72–49.19 m` Court)** | **20%** | Must span `44.72 m` primary (`49.19 m` EUF max) indoor court diagonal inside a sports hall while spinning at `7000°/s`. Evaluates Tier 1 verified RF link-budget metrics (TX PSD, RX sensitivity, 802.15.4z BPRF Ch5/Ch9, antenna gain/S11) and Tier 2 explicit vendor-rated meter range. |
| 2 | **Power Efficiency (TX / RX / Idle / Sleep)** | **20%** | Explicit `ORIGINAL_REQUEST.md` R3 requirement. On a `100–300 mAh` 1S `HPL402323-2C` LiPo already powering `ESP32-PICO-V3-02` (`45.5 mA` normal) + sensors (`~1.6 mA`), UWB active TX/RX (`16–132 mA`), idle, sleep (`100 nA–50 µA`), and `176 mA` startup surge directly govern runtime and brownout margin on the `600 mA` `AP2112` LDO. |
| 3 | **Host Integration & Electrical Compatibility** | **15%** | Evaluates `3.3 V` single-rail compatibility with `QT Py ESP32 Pico`, SPI (`GPIO 14/12/13` + CS/IRQ/RST) or UART (`GPIO 32/7`) fit within 11 free pads, update-rate latency (`<20 ms` SPI vs `50 ms` AT-command UART bottleneck), and public SDK/driver availability. |
| 4 | **Antenna Integration & Flush Hub Packaging** | **15%** | Central hub safety rules (`Risk_Assessment_Complete_Draft_COP_Aligned.md:177`) forbid protruding antennas/pins. Integrated ceramic/AiP/planar antennas (`DWM3000`, `BU03`, `ISP3080`, `DWM3001C`, `RYUW122`) enable flush mounting; external-only RF pins (`Type 2AB`) add custom `6.5–8 GHz` PCB antenna risk. |
| 5 | **Size, Mass & Mechanical Robustness** | **10%** | `175 g ± 10 g` disc cap & *Lee et al. (2018)* drag sensitivity favor low mass (`0.31–2 g`) and compact SMD footprint (`10.5×8.3` to `27×19 mm`) that survive `7000°/s` + `>16–30 g` shocks inside the hub (penalizing `43–57 mm` Click/dev boards & `8.2 g` Grove blocks). |
| 6 | **Positioning Accuracy & Features** | **10%** | Sports UWB LPS (*Pino-Ortega & Rico-González 2020*) requires `<10 cm` accuracy, IEEE 802.15.4z / FiRa Ch5+Ch9 global compliance, `≥50 Hz` update capability, and optional PDoA/AoA or integrated accel. |
| 7 | **Availability, Documentation & BOM Cost** | **10%** | Requires open primary datasheets (no NDA/EVB-code gates), active catalog stock (DigiKey/Mouser/LCSC), and reasonable unit cost (`~$5–28`). |

#### Matrix 2: Bare UWB Transceiver ICs & SoCs (Sum = `100%`)
| # | Criterion | Weight | Project-Grounded Engineering Rationale |
| :-: | :--- | :---: | :--- |
| 1 | **Power Efficiency (TX / RX / Idle / Sleep)** | **20%** | Same `HPL402323-2C` + `ESP32-PICO` power constraint; normalized like-for-like across `47 µF` single-frame (`14–19 mA`), continuous TX/RX (`48–164 mA`), idle (`0.25–32 mA`), and deep sleep (`25 nA–2 µA`). |
| 2 | **RF Link Budget & Court Range Capability (`44.72–49.19 m`)** | **20%** | Bare ICs omit meter-range specs (`Unavailable` at silicon level); evaluated strictly on verified TX PSD/power, RX sensitivity (`850 kbps` & `6.8 Mbps`), PDoA switch insertion loss (`-1 dB TX / -1.4 dB RX` on `DW3220` vs `DW3210`), and integrated PA/LNA link budget (`104 dB` on `QM35825`). |
| 3 | **Standards Compliance & Positioning Features** | **15%** | IEEE 802.15.4z / FiRa Ch5+Ch9 interoperability vs legacy `DW1000` (no Ch9) vs proprietary IR-UWB/OOK (`ATA8352`, `SR1020`), hardware ToF precision, and dual-port PDoA (`DW3220`, `DW3120`, `QM33120W`, `QM35825`) vs lower-loss 1-port tag silicon (`DW3210`, `DW3110`, `QM33110W`). |
| 4 | **Host Electrical & Interface Compatibility (`ESP32-PICO 3.3 V`)** | **15%** | Native `3.3 V` supply & GPIO compatibility with `ESP32-PICO-V3-02` (`SPI` up to `38 MHz`) vs `1.2/1.8 V`-only IO requiring bidirectional level shifters (`QM35825`) or external `1.25 V` core regulators (`ATA8352`). |
| 5 | **Package Assembly & RF/BOM Complexity** | **15%** | University PCB assembly feasibility: `5 × 5 mm` `QFN-40` (`DW3220`, `DW3210`) is far more reworkable and shock-tolerant than `3.1 × 3.5 mm` `WLCSP52` (`DW3110/3120`, `QM33110W/33120W`) or `74-ball BGA` (`QM35825`) / `TFBGA-33` (`ATA8352`) needing X-ray & underfill for `>16–30 g` landings; also scores external XTAL, balun, RF switch, and PMIC BOM count. |
| 6 | **Lifecycle, Availability & NDA Access** | **10%** | Penalizes **`DW3220` PCN 26-0105 EoL / LTB (`28 Feb 2027`)** and NDA/engagement barriers (`QM35825` PMIC/FW gating; `NXP SR040/150/100T`, `MK8000`, `Chipsbank`, `GiantSemi`, `Apple U1/U2` documented as NDA-excluded) vs active, stocked silicon (`QM33110W/120W`, `DW3210`, `ATA8352`). |
| 7 | **Die Footprint & Power-Rail Integration** | **5%** | Silicon area (`3.1×3.5` to `6×6 mm`) and integrated SoC/DC-DC features fitting the compact central hub within the `175 g ± 10 g` disc cap. |

---

### 2.3 Power Efficiency Normalization Methodology (Zero Extrapolation)

To eliminate the cross-regime distortion uncovered by Survey 3, **never compare continuous active currents directly against single-frame/packet-averaged currents, and never invent missing values.** Score `Power Efficiency` (`0.0–5.0`, rounded to nearest `0.5`) as the sum of 4 transparent sub-scores:

1. **Sub-Score A — Like-for-Like Active TX/RX Current (`0.00 – 2.50 pts`, 50%):**
   Compare each candidate **strictly within its published measurement cohort**:
   - **Cohort 1 (Continuous Active TX / RX — e.g., `DWM3000`, `DWM3001C`, `Type 2AB`, `ISP3080`, `BU04`, `RYUW122`, `NX040`, `MS01SF1`, `QM35825`, `DW3000 Cont.`, `DW1000`):**
     - `2.50`: Ch5 TX `≤ 45 mA` AND RX `≤ 55 mA` (`DWM3000` `40/50 mA`, `DWM3001C` `~40/40 mA`, `Type 2AB` `41.9/51.6 mA`)
     - `2.00`: Ch5 TX `46–65 mA` AND RX `56–88 mA` (`DW3000` Cont. `48/72 mA`, `ISP3080` `48/72 mA`, `BU04` `45.39/51.19 mA`)
     - `1.50`: Active TX or RX `66–95 mA` (`RYUW122` `86 mA TX / 81 mA TAG`)
     - `1.00`: Active TX or RX `96–135 mA` (`Sera NX040` `97/132 mA`, `MS01SF1` `140/55 mA`)
     - `0.50`: Active TX & RX `> 135 mA` or continuous `≥ 150 mA` (`QM35825` `154.6/103.4–164 mA`, `DW1000/DWM1000/BU01` `140–160 mA`)
   - **Cohort 2 (Single-Frame `47 µF` or Frame-Averaged TX / RX — e.g., `DW3xxx`, `QM33xxx`, `ATA8352`, `BU03`):**
     - `2.50`: Frame-avg/single-frame TX `≤ 18 mA` AND RX `≤ 20 mA` (`DW3110/3120/3210/3220` `14/16 mA` Ch5, `17/19 mA` Ch9; `QM33110W/33120W` `14/16 mA`)
     - `2.00`: Frame-avg TX `≤ 20 mA` AND RX `21–35 mA` (`ATA8352` `15 mA TX avg / 30 mA RX avg`, `~47 mA` peak)
     - `1.50`: Frame-avg TX `16–27 mA` BUT RX `44–54 mA` (`BU03`: Ch5 `16.25–18.77 mA` TX / `44.14–44.17 mA` RX; Ch9 `24.89–26.43 mA` TX / `53.74–53.97 mA` RX — RX is ~2.7× single-frame IC `16 mA`!)
     - *(Note: When a bare IC like `DW3220` publishes BOTH single-frame AND continuous currents, report both verbatim and evaluate Cohort 2 for IC-vs-IC pulsed comparison while verifying Cohort 1 `48/72 mA` is identical across `DW3110/3120/3210/3220`.)*
2. **Sub-Score B — Idle / Standby Current (`0.00 – 1.00 pt`, 20%):**
   - `1.00`: `≤ 10 mA` (`ATA8352` `250 µA`, `SR1020` `250 µA`, `RYUW122` `8 mA` anchor, `ISP3080` `8 mA`, `Type 2AB` `8.4 mA`, `DW3xxx IDLE_RC` `8 mA`, `Sera NX040` `6 mA`)
   - `0.75`: `11–20 mA` (`DWM3000` `12/20 mA` IDLE, `DWM3001C` `~18/32 mA`, `QM33xxx IDLE_PLL` `~16 mA`, `DW3xxx IDLE_PLL` `18/32 mA`)
   - `0.50`: `> 20 mA` (`QM35825` `18.6 mA` UWB-off / `27.6 mA` `IDLE_PLL`)
   - `0.25`: **`Unavailable in primary datasheet`** (`BU03`, `BU04`, `MS01SF1`, `DW1000` — strict non-extrapolation cap; never credited as low idle without proof!)
3. **Sub-Score C — Sleep / Deep-Sleep Current (`0.00 – 0.75 pt`, 15%):**
   - `0.75`: `< 1 µA` (`ATA8352` `25 nA`, `ISP3080` `100 nA` UWB, `BU03` `142 nA`, `QM33xxx` `210 nA`, `DW3xxx` `260 nA`, `DWM3000` `260 nA`, `DWM3001C` `~850 nA`)
   - `0.50`: `1–10 µA` (`Type 2AB` `0.56–4.0 µA` w/ MCU, `RYUW122` `2 µA`, `QM35825` `2 µA`, `Sera NX040` `<10 µA`)
   - `0.25`: `> 10 µA` (`MS01SF1` `50 µA`) or `Unavailable in primary datasheet` (`BU04`)
4. **Sub-Score D — System Rail & Peak/Inrush Margin on `HPL402323-2C` + `AP2112` (`0.00 – 0.75 pt`, 15%):**
   - `0.75`: Single `3.3 V` supply, integrated DC-DC efficiency, `< 100 mA` peak/inrush (`DWM3000`, `DWM3001C`, `Type 2AB`, `ISP3080`, `RYUW122`)
   - `0.50`: `3.3 V` supply with `100–180 mA` startup/peak (`BU03` `176 mA` startup requiring `≥200 mA` rail; `Sera NX040` `132 mA`; `MS01SF1` `140 mA`) OR bare IC requiring external `38.4 MHz` XTAL + optional DC-DCs (`DW3xxx`, `QM33xxx`, `ATA8352` needing `1.25 V` core)
   - `0.25`: Peak `> 150 mA` plus external PMIC & `1.2/1.8 V` level shifting (`QM35825` `164 mA` 2RX + `ACT88329`) or legacy `140–160 mA` (`DW1000/DWM1000/BU01`).

*Result check on Baseline `BU03` vs `DWM3000`:*
- `BU03`: `1.50` (A: 16–26 mA TX / 44–54 mA RX avg) + `0.25` (B: idle `Unavailable`) + `0.75` (C: `142 nA`) + `0.50` (D: `176 mA` inrush) = **`3.00 → 3.0`**.
- `DWM3000`: `2.50` (A: 40/50 mA cont.) + `0.75` (B: `12/20 mA` IDLE verified) + `0.75` (C: `260 nA`) + `0.75` (D: clean `3.3 V` buck, `<100 mA` peak) = **`4.75 → 4.5` or `5.0`** (suggest **`4.5`** since `IDLE` is `12/20 mA` and Ch9 RX is `55 mA`).
This cleanly prevents `BU03`'s frame-averaged TX number from artificially beating `DWM3000`'s fully specified continuous datasheet!

---

### 2.4 Court Diagonal Range Evaluation Rubric (`44.72 m` Primary / `49.19 m` EUF Max)

Because `DWM3000`, `BU03`, `Type 2AB`, `Sera NX040`, and all bare ICs mark `Operating Range: Unavailable in primary datasheet`, **never estimate meter distances**. Score Range (`1.0–5.0` in `0.5` steps) via two verifiable tiers:

| Score | Criteria (Tier 1 Primary RF Metrics + Tier 2 Explicit Vendor Meter Range if Published) | Example Candidates |
| :---: | :--- | :--- |
| **5.0** | **Explicit range `≥ 80–100 m`** (clears `49.19 m` EUF max with `>1.6×` margin) **AND** strong RF (`RX ≤ -98 dBm`); **OR** bare IC with verified **`≥ 100 dB` link budget** + PA/LNA (`RX ≤ -98 dBm`, up to `+6 dBm` TX) | `DWM3001C` (`~500 m` LoS), `RYUW122` (`100 m`, `-100 dBm`), `QM35825` (`-98 to -103.5 dBm`, `104 dB`) |
| **4.5** | Verified top-tier 802.15.4z Ch5+Ch9 RF (`RX ≤ -98 dBm` @ `850 kbps`, full `-41.3 dBm/MHz` EIRP, **0 dB PDoA switch loss**); **OR** explicit **`≥ 50 m`** @ high-rate `6.8 Mbps` + integrated `2 dBi` AiP | `DW3210`, `DW3110`, `QM33110W`, `DWM3000` (if `DW3110` sensitivity cited explicitly via cross-ref; `4.0` if scored on module DS alone), `ISP3080` (`50 m` @ 6.8M, `2 dBi`) |
| **4.0** | Good verified 802.15.4z Ch5+Ch9 RF with minor PDoA switch penalty (`~1 dB TX / ~1.4 dB RX` on `DW3220`/`DW3120`/`QM33120W`), OR `-89 to -94 dBm` @ `6.8 Mbps` (`Type 2AB`, `Sera NX040`, `MS01SF1` `30–80 m`), OR `ATA8352` (`90.5 dB` link budget) | `DW3220`, `DW3120`, `QM33120W`, `Type 2AB`, `Sera NX040`, `MS01SF1`, `ATA8352` |
| **3.0–3.5** | **Strict Transparency Cap:** Both **operating range AND TX power/RX sensitivity are `Unavailable in primary datasheet`** (even if underlying `DW3000` silicon is capable); further penalized if antenna S11 degrades at Ch9 (`BU03`: `-6.35 dB` / SWR `2.86` @ `8.25 GHz`) | `Ai-Thinker BU03` (`3.0–3.5`), `Ai-Thinker BU04` (`3.0–3.5`) |
| **1.0–2.5** | Low link budget (`SR1020` `-75 dBm / 20 MHz`, `75 dB` link budget) or legacy `DW1000` lacking Ch9 (`8 GHz`) | `DW1000`, `BU01`, `DWM1000`, `SR1020` |

---

### 2.5 Project Integration Check (`ESP32-PICO-V3-02` QT Py & `3rd Year Project PCB`)

| Integration Dimension | Verified Project Constraint | Hardware Selection Rule / Implication |
| :--- | :--- | :--- |
| **I2C Bus (`Wire1`)** | `GPIO 22 (SDA1)` & `GPIO 19 (SCL1)` occupied at `400 kHz` by `3rd Year Project PCB` (`ICM-45686` + `MMC5983MA`) | UWB subsystem **must NOT depend on `GPIO 22/19`**; use `HSPI` (`GPIO 14/12/13`) or `Serial1` (`GPIO 32/7`). |
| **Free Edge GPIOs (11 pads)** | `SPI`: `14 (SCK), 12 (MISO/MTDI), 13 (MOSI)`, `A2 (27=CS)`, `A0 (26=IRQ)`, `A1 (25=RST)`, `TX (32=WAKE/UART_TX)`, `RX (7=UART_RX)`, `A3 (15=MTDO)`, `4 (SDA)`, `33 (SCL)` | **SPI UWB (`6–7` pins)** fits with `4–5` GPIOs free. **Boot-strapping rule:** `GPIO 12 (MISO)` is `MTDI` (internal PD `0`); keep UWB `MISO` Hi-Z / unpulled at reset so `VDD_SDIO` stays `3.3 V` (or remap `HSPI MISO` via ESP32 GPIO Matrix). |
| **3.3 V Rail & Level Shifting** | QT Py `AP2112` LDO = `600 mA` peak; `ESP32-PICO` I/O strictly `3.3 V` (`3.0–3.6 V`) | `3.3 V` modules/ICs connect directly. **`QM35825` fails direct compatibility** (`VDD5 = 1.2/1.8 V ONLY`, requiring external level shifters + `ACT88329` PMIC). **`BU03`** (`176 mA` startup) must stagger startup away from `ESP32` Wi-Fi TX peaks (`205–370 mA`). |
| **Carrier PCB & Assembly** | `3rd Year Project PCB` (`15.05 × 15.85 mm`) has zero MCU/UWB/charger; hub needs flush contour (`no external whips/pins`) & `>16–30 g` shock resistance | A compact carrier PCB must mount QT Py (`22×17.9 mm`) + `HPL402323-2C` + `MCP73831` + UWB. **Castellated/LGA modules** (`DWM3000`, `BU03`, `ISP3080`, `RYUW122`) avoid `6.5–8 GHz` RF layout and BGA/WLCSP assembly risk. Among bare ICs, **`QFN-40` (`DW3220`/`DW3210`)** is far more assembly-feasible than **`WLCSP52`** or **`74-ball BGA`** (which require X-ray + underfill for `>16–30 g` impacts). |
| **Update Rate vs Latency** | Sports UWB LPS benchmarks run `18–55+ Hz` (*Pino-Ortega 2020*) | SPI (`DWM3000`, `BU03`, `DW3210/3220`, `QM33110W`) supports `>100 Hz` TWR/TDoA; **`RYUW122` AT-command UART** has `50 ms` Anchor-to-Tag response (`≤ 20 Hz` max!). |

---

## 3. Caveats
- **DWM3000 Cross-Reference Note:** `DWM3000 Data Sheet Rev B` omits explicit RX sensitivity dBm values (referring readers to the `DW3000` IC datasheet). In Matrix 1, mark `DWM3000` RX sensitivity as `Unavailable in module datasheet (uses DW3110 silicon: -94.3 to -100.0 dBm per DW3000 DS)` if cross-referenced, or score conservatively with explicit citation so there is zero silent extrapolation.
- **QT Py `GPIO 7` Verification:** `pins_arduino.h` defines `RX = GPIO 7`, and `ESP32-PICO Series Datasheet v1.5` Table 7 (p. 22) confirms `GPIO 7` is freed on `ESP32-PICO-V3-02` (unlike PICO-D4). Still, physical board continuity on the team's unit should be verified before spinning a carrier PCB.
- **No Battery mAh Datasheet Locally:** `HPL402323-2C` capacity is inferred only as `100–300 mAh` class (`component decision matrix.md:34`) with `≤1C / 250–400 mA` charge limit (`Risk_Assessment_Complete_Draft_COP_Aligned.md:206`); therefore, Power Efficiency scoring uses published milliamp currents rather than invented runtime hours.

---

## 4. Conclusion
Downstream matrix creation (Worker) and verification (Reviewers/Challengers/Auditor) must implement:
1. **Exact Format Parity:** Paired `uwb module decision matrix.{csv,md}` and `uwb transceiver ic decision matrix.{csv,md}` plus `uwb hardware selection summary.md` in `Decision Matrix/`, using `1–5` (`0.5`-step) scoring, `(<int>%)` CSV headers summing to `100%`, 3-decimal `Weighted Total (out of 5.0)`, 1-decimal `Final Score (%)`, and Sections `1–5`.
2. **Balanced, Project-Specific Weights:** `20%` **Power Efficiency** + `20%` **Court Diagonal Range (`44.72–49.19 m`)** in both matrices, with the remaining `60%` capturing host `3.3 V` SPI/UART fit, flush hub antenna packaging, mass/footprint (`175 g` disc), assembly/BOM complexity (`QFN` vs `WLCSP/BGA`), and lifecycle/NDA status (`DW3220` PCN 26-0105 EoL).
3. **Zero-Extrapolation Rubrics:** Compare pulsed vs. continuous power **strictly within cohorts** (preventing `BU03`'s frame-averaged TX from unfairly outscoring `DWM3000`), cap missing specs (`BU03` idle/RX sensitivity/range), and score Range via verified RF link-budget metrics + explicit vendor range where published.
4. **Hard Integration Gates:** Enforce `ESP32-PICO-V3-02` `3.3 V` I/O (`QM35825` `1.2/1.8 V` penalty), `GPIO 12 (MTDI)` boot-strapping safety on `HSPI MISO`, `AP2112` `600 mA` budget (`BU03` `176 mA` surge staggering), and flush hub packaging (`no external whips/dev boards`).

---

## 5. Verification Method
1. **Verify existing Decision Matrix format & math:**
   ```bash
   python3 -c '
   import csv, glob, re
   for p in sorted(glob.glob("Decision Matrix/*.csv")):
       rows = list(csv.reader(open(p)))
       w = [(i, int(re.search(r"\((\d+)%\)", h).group(1))/100) for i, h in enumerate(rows[0]) if re.search(r"\((\d+)%\)", h)]
       assert abs(sum(wt for _, wt in w) - 1.0) < 1e-9, p
       for r in rows[1:]:
           if r:
               tot = sum(float(r[i])*wt for i, wt in w)
               assert abs(tot - float(r[-2])) < 1e-6, (p, r[1], tot, r[-2])
   print("Verified all CSV weights and weighted totals.")'
   ```
2. **Verify ESP32-PICO-V3-02 pin table & strapping pins:**
   `pdftotext -f 17 -l 24 "datasheets/esp32-pico-v3-02_datasheet_en.pdf" -`
3. **Verify QT Py pin mapping & I2C usage:** Inspect `esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino:46-48`, `prototype_thomas_code/prototype_thomas_code.ino:40-45`, `PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb:2300-2309`, and `https://raw.githubusercontent.com/espressif/arduino-esp32/master/variants/adafruit_qtpy_esp32/pins_arduino.h`.
4. **Invalidation Conditions:** Any change to host MCU (`QT Py ESP32 Pico`), replacement of `HPL402323-2C` / `AP2112` power architecture, or new primary datasheet disclosures for `BU03` (idle/sensitivity/range) would require updating the rubric thresholds and re-scoring.
