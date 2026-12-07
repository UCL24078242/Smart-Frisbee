# UWB Transceiver IC Decision Matrix: Bare Transceiver ICs & SoCs Selection

**Project:** Smart Frisbee High-Rate Spatial Flight & Spin Tracking System  
**Target Platform:** Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`, 3.3 V, `HSPI`), `HPL402323-2C` 1S LiPo (`MCP73831`, `600 mA` `AP2112` LDO), `3rd Year Project PCB` (`ICM-45686` + `MMC5983MA` on `Wire1` `GPIO 22/19`)  
**Primary Challenge:** Selecting bare UWB silicon capable of closing the **`44.72 m` primary (`49.19 m` EUF max)** indoor court diagonal at `3.3 V` SPI with minimal power draw, reworkable university PCB assembly (`>16–30 g` impact survival inside the `175 g ± 10 g` disc hub), and active long-term availability.  
**Literature Grounding:** *Pino-Ortega & Rico-González (2020)* (*Use of UWB in Sports*), *Lee et al. (2018, Sensors)*, *EUF Indoor Rules Appendix v10 (§1)* & *UKU Rules of Indoor Ultimate 2025–2028 (§2.4.1)*.  
**Primary Sources:** Full parsed vendor PDFs (`DW3000 DS v1.1`, `QM33120W DS Rev D`, `QM35825 DS Rev D`, `SR1020 DS Rev 1.1`, Microchip `ATA8352` public app notes + indexed `DS70005450A`), `Qorvo PCN 26-0105`, and DigiKey/Mouser/RFMW catalogs. *(Meter-level operating ranges for bare ICs are `Unavailable in primary datasheet` and are never extrapolated.)*

---

## 1. Executive Summary & Top 2 Selection (vs. Baseline `Qorvo DW3220`)

| Decision Rank | Component Part Number | Manufacturer | Architecture & Package | Weighted Score | Performance Rating | Key Justification |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| **Top 1 (Winner)** | **Qorvo DW3210** | Qorvo | Bare Transceiver IC (`QFN40 5.00 × 5.00 × 0.75 mm`, 1-port) | **4.425 / 5.000** | **88.5%** | **Active/Production drop-in upgrade over `DW3220` (`80.5%`).** Preserves the reworkable, shock-tolerant `5×5 mm` `QFN40` package and `3.3 V` `SPI`, **eliminates `PCN 26-0105` EOL/LTB risk**, and **gains `+1 dB` TX PSD & `+1.4 dB` RX sensitivity** (`-100.0 dBm` @ 850k) by removing the unneeded PDoA switch. |
| **Top 2 (Runner-Up)** | **Qorvo QM33110W** | Qorvo | Bare Transceiver IC (`WLCSP52 3.10 × 3.50 × 0.56 mm`, non-PDoA) | **4.250 / 5.000** | **85.0%** | **Highest pure-transceiver RF link budget (`97.6 dB`, `-102.6 dBm` RX @ 850k) and lowest Qorvo sleep (`210 nA`) in `Full Production` (`2,402` DigiKey stock, `$10.70`).** Ranks behind `DW3210` solely due to `0.40 mm`-pitch `WLCSP52` assembly & underfill requirements for `>16–30 g` disc impacts. |
| **Baseline (Rank 5)** | **Qorvo DW3220** | Qorvo | Bare Transceiver IC (`QFN40 5.00 × 5.00 × 0.75 mm`, 2-port PDoA) | **4.025 / 5.000** | **80.5%** | **Outperformed by 4 active Qorvo ICs (`DW3210`, `QM33110W`, `DW3110`, `QM33120W`).** Under **Qorvo PCN 26-0105 EOL / Last-Time-Buy (`28 Feb 2027`)**, Discontinued on RFMW, and incurs **`~1 dB` TX + `~1.4 dB` RX** PDoA switch loss for dual-antenna AoA hardware unneeded on a `7000°/s` spinning tag. |

**Baseline Verdict (Category 2):** **Better bare-IC options clearly exist beyond `Qorvo DW3220`.** Four active-production Qorvo transceivers—led by **`DW3210` (`4.425 / 88.5%`)** and **`QM33110W` (`4.250 / 85.0%`)**—outperform `DW3220` (`4.025 / 80.5%`), removing `PCN 26-0105` EOL exposure and (for 1-port tag variants) recovering `1.4 dB` of RX link margin.

---

## 2. Evaluation Criteria & Weighting Rationale

All 7 criteria sum to **100%**, tailored for bare-silicon carrier PCB integration with `Adafruit QT Py ESP32 Pico` and `44.72–49.19 m` indoor court coverage:

| Evaluation Criterion | Weight (%) | Engineering Rationale & Literature Basis |
| :--- | :---: | :--- |
| **Power Efficiency (TX / RX / Idle / Sleep)** | **20%** | `100–300 mAh` 1S `HPL402323-2C` LiPo + `600 mA AP2112` LDO shared with `ESP32-PICO-V3-02` (`45.5–370 mA`) and sensors. Normalized strictly within measurement cohorts (`47 µF` single-frame `14–19 mA` vs continuous `40–164 mA`, `IDLE`, `Sleep`, and external power-rail overhead). |
| **RF Link Budget & Court Range (`44.72–49.19 m`)** | **20%** | Bare ICs omit meter ranges (`Unavailable at silicon level`), so closing the `44.72 m` primary (`49.19 m` EUF max) court diagonal depends directly on verified TX PSD/power, RX sensitivity (`850 kbps` / `6.8 Mbps`), link budget (`dB`), and PDoA switch insertion loss (`-1 dB TX / -1.4 dB RX` on `DW3220`/`DW3120`). |
| **Standards Compliance & Positioning Features** | **15%** | Requires hardware ToF/timestamping, `~4–10 cm` sports tracking precision (*Pino-Ortega 2020*), IEEE 802.15.4z / FiRa Ch5+Ch9 interoperability (penalizing legacy `DW1000` without Ch9 and disqualifying `SR1020` lacking ToF in `Rev 1.1`), and optional PDoA/AoA. |
| **Host Electrical & Interface Compatibility (`3.3 V`)** | **15%** | `ESP32-PICO-V3-02` `HSPI` (`GPIO 14/12/13`) operates strictly at **`3.3 V`**. Native `3.3 V` I/O (`DW3xxx`, `QM33110W/120W`) scores `5.0`; `1.2/1.8 V`-only `VDD5` (`QM35825`) or external `1.25 V` core + active-high `SPI-CE` (`ATA8352`) are heavily penalized. |
| **Package Assembly & RF/BOM Complexity** | **15%** | Evaluates university PCB assembly & `>16–30 g` impact survival inside the central hub: **`5×5 mm` `QFN40`** (`DW3210`, `DW3220`) allows visual fillet inspection and reliable solder joints, whereas **`WLCSP52`** (`0.40 mm` ball pitch), **`TFBGA-33`**, and **`74-ball BGA`** (requiring 6-layer `0.1 mm` microvias, X-ray, and underfill) plus `ACT88329` PMICs or dual `0.5λ` RF traces increase failure risk. |
| **Lifecycle, Availability & NDA Access** | **10%** | Penalizes **`DW3220`/`DW3120` PCN 26-0105 EOL / LTB (`28 Feb 2027`)**, login-gated primary datasheets (`ATA8352 DS70005450A`), and FAE-gated SDK/PMIC (`QM35825` `ACT88329` `32w` LT); excludes strict NDA silicon (`NXP SR040/150/100T`, `Apple U1/U2`, `CBU5000V210`, `GT1500`). |
| **Die Footprint & Power-Rail Integration** | **5%** | Silicon footprint (`10.85–36 mm²`) and multi-rail integration overhead inside the compact hub (`175 g ± 10 g` cap). |
| **TOTAL** | **100%** | |

---

## 3. Weighted Decision Matrix Table

*Scoring scale: 1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent (0.5-point increments).*

| Rank | Component Candidate | Manufacturer | Power Efficiency [20%] | RF Link & Range [20%] | Standards & Positioning [15%] | Host Electrical & I/F [15%] | Package & RF BOM [15%] | Lifecycle & NDA [10%] | Die & Rail Integration [5%] | Weighted Total (out of 5.0) | Final Score (%) |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | **Qorvo DW3210** | **Qorvo** | **4.5** | **4.5** | **4.0** | **5.0** | **4.0** | **5.0** | **3.5** | **4.425** | **88.5%** |
| **2** | **Qorvo QM33110W** | **Qorvo** | **4.5** | **4.5** | **4.0** | **5.0** | **2.5** | **5.0** | **4.5** | **4.250** | **85.0%** |
| 3 | Qorvo DW3110 | Qorvo | 4.5 | 4.5 | 4.0 | 5.0 | 2.5 | 4.5 | 4.5 | **4.200** | **84.0%** |
| 4 | Qorvo QM33120W | Qorvo | 4.5 | 4.0 | 4.5 | 5.0 | 2.0 | 5.0 | 4.5 | **4.150** | **83.0%** |
| 5 | **Qorvo DW3220 *(Baseline)*** | **Qorvo** | **4.5** | **4.0** | **4.5** | **5.0** | **3.5** | **2.0** | **3.5** | **4.025** | **80.5%** |
| 6 | Qorvo DW3120 | Qorvo | 4.5 | 4.0 | 4.5 | 5.0 | 2.0 | 2.0 | 4.5 | **3.850** | **77.0%** |
| 7 | Spark Microsystems SR1020 | Spark Micro | 5.0 | 2.0 | 1.0 | 4.5 | 3.5 | 4.0 | 4.5 | **3.375** | **67.5%** |
| 8 | Microchip ATA8352 | Microchip | 4.0 | 4.0 | 2.0 | 3.5 | 2.5 | 3.0 | 3.0 | **3.250** | **65.0%** |
| 9 | Qorvo QM35825 *(SoC)* | Qorvo | 1.5 | 5.0 | 5.0 | 1.5 | 1.5 | 3.0 | 3.0 | **2.950** | **59.0%** |
| 10 | Qorvo DW1000 *(Legacy)* | Qorvo | 2.0 | 2.5 | 2.0 | 4.0 | 3.5 | 4.5 | 3.0 | **2.925** | **58.5%** |

### Power Efficiency Normalization Audit (`A + B + C + D` Sub-Score Breakdown)

Cohorts are strictly separated (`Cohort 2`: `47 µF` single-frame / frame-averaged `DW3xxx`, `QM33xxx`, `ATA8352`; `Cohort 1`: continuous active `SR1020`, `QM35825`, `DW1000`) using the same zero-extrapolation `A + B + C + D` rubric:
- **A (0.00–2.50):** Like-for-like active TX/RX within cohort (`Cohort 1 Continuous`: `≤45/≤55 mA = 2.50`, `46–65/56–88 = 2.00`, `66–95 = 1.50`, `96–135 = 1.00`, `>135 or ≥150 mA peak = 0.50`; `Cohort 2 Pulsed/Frame-Avg`: `≤18/≤20 mA = 2.50`, `≤20/21–35 = 2.00`, `16–27 TX & 44–54 RX = 1.50`). *(Dual-reporting ICs `DW3xxx`/`QM33xxx` are scored on Cohort 2 for pulsed parity with Cohort 1 continuous figures verified alongside.)*
- **B (0.00–1.00):** Idle/standby (`IDLE_PLL` Ch5 or `READY`: `≤10 mA = 1.00`, `11–20 mA = 0.75`, `>20 mA = 0.50`, `Unavailable = 0.25`).
- **C (0.00–0.75):** Deep sleep / off current (`<1 µA = 0.75`, `1–10 µA = 0.50`, `>10 µA or Unavailable = 0.25`).
- **D (0.00–0.75):** `3.3 V` rail & external power-BOM / peak margin (`<100 mA` w/ integrated buck & native `3.3 V` = `0.75`; native `3.3 V` or `<100 mA` bare IC needing ext. XTAL + opt. DC-DC / `1.25 V` core reg = `0.50`; peak `>150 mA` or legacy `1.8 V` / `ACT88329` PMIC + `1.2/1.8 V` shifters = `0.25`).
- Exact `.25`/`.75` midpoints round conservatively down to the nearest `0.5` step.

| Candidate | Cohort | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/BOM) | Raw Sum | Final Matrix Score |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **DW3210 / DW3220 / DW3110 / DW3120** | Cohort 2 (`47 µF` 1-frame) + Cohort 1 note | 2.50 (`14/16 mA` Ch5 1-frame; cont. `48/72 mA`) | 0.75 (`18/32 mA` `IDLE_PLL`; `8 mA` `IDLE_RC`) | 0.75 (`260 nA` Deep Sleep) | 0.50 (Bare IC: ext. `38.4 MHz` XTAL + opt. DC-DC) | `4.50` | **4.5** |
| **QM33110W / QM33120W** | Cohort 2 (`47 µF` 1-frame) + Cohort 1 note | 2.50 (`14/16 mA` Ch5 1-frame; cont. `40/68 mA`) | 0.75 (`16/29 mA` `IDLE_PLL`; `6 mA` `IDLE_RC`) | 0.75 (`210 nA` Deep Sleep) | 0.50 (Bare IC: ext. `38.4 MHz` XTAL + opt. DC-DC) | `4.50` | **4.5** |
| **Spark SR1020** | Cohort 1 (Continuous @ `20.48 Mbps`) | 2.50 (`2.4 mA` TX / `8.0 mA` RX @ `3.3 V`) | 1.00 (`250 µA` Idle) | 0.75 (`920 nA` Deep Sleep w/ RTC) | 0.75 (Internal `1.0 V` buck `79%` eff, `<10 mA`) | `5.00` | **5.0** |
| **Microchip ATA8352** | Cohort 2 (Avg, indexed `DS70005450A`) | 2.00 (`15 mA` TX avg / `30 mA` RX avg, `47 mA` peak) | 1.00 (`250 µA` READY) | 0.75 (`25 nA` OFF) | 0.50 (Requires ext. `1.25 V` core buck + `48 MHz` XTAL) | `4.25` | **4.0** |
| **Qorvo DW1000 *(Legacy)*** | Cohort 1 (Continuous) | 0.50 (`140 mA` TX / `160 mA` RX) | 0.75 (`19 mA` IDLE / `5 mA` INIT) | 0.75 (`50 nA` Deep Sleep) | 0.25 (`140–160 mA` peak + ext. `1.8 V` DC-DC opt.) | `2.25` | **2.0** |
| **Qorvo QM35825 *(SoC)*** | Cohort 1 (Continuous ONLY; 1-frame `Unavailable`) | 0.50 (`154.6 mA` TX PA on; `103.4–164 mA` RX) | 0.50 (`27.6 mA` `IDLE_PLL`; `19.6 mA` S0) | 0.50 (`2 µA` S4 / `39 µA` S3A) | 0.25 (`164 mA` peak + `ACT88329` PMIC + `1.8 V` shifters) | `1.75` | **1.5** |

---

## 4. In-Depth Comparative Analysis

### Why Solution 1 Ranked #1: Qorvo DW3210 (4.425 / 88.5%)
1. **Reworkable `QFN40` Package + Active Production Lifecycle:**  
   `DW3210` uses the exact **`5.00 × 5.00 × 0.75 mm` `QFN40`** (`0.40 mm` pitch) footprint as `DW3220` (`DW3000 DS v1.1` Fig. 38, p. 49) while remaining **Production / Active** (explicitly excluded from **Qorvo PCN 26-0105**), with immediate DigiKey (`$10.86` qty 1, `200+` stock) and Mouser (`$10.45–$10.86`, `several thousand` stock) availability. For a university custom carrier PCB exposed to `>16–30 g` disc impacts, `QFN40` is dramatically easier to reflow, visually inspect, and solder reliably than `0.40 mm`-pitch `WLCSP52` or `74-ball BGA`.
2. **Higher Link Margin Than `DW3220` for an Airborne Tag:**  
   On a frisbee spinning at **`7000°/s` (`19.44 Hz`)**, dual-antenna PDoA on the tag offers little practical benefit (because perimeter anchors determine 3D position via TWR/TDoA and can carry AoA if desired) while incurring insertion loss. Removing the PDoA RF switch gives `DW3210` **`+1 dB` higher max TX PSD** and **`+1.4 dB` better RX sensitivity** (`-100.0 dBm` CH5 `850 kbps`, `-94.3 dBm` CH5 `6.8 Mbps`, `86–98 dB` ref link budget) over `DW3220`, plus simpler single-antenna RF routing (`RF2` terminated `50 Ω`).
3. **Native `3.3 V` `QT Py ESP32 Pico` Compatibility:**  
   All rails (`VDD1 1.62–3.6 V`, `VDD2 2.4–3.6 V`, `VDD3 1.5–3.6 V`) operate natively at `3.3 V` with `36–38 MHz` 4-wire SPI (`20 MHz` CRC mode) and zero voltage level shifters.

### Why Solution 2 Ranked #2: Qorvo QM33110W (4.250 / 85.0%)
1. **Best Pure-Transceiver Sensitivity & Sleep Efficiency:**  
   `QM33110W` improves CH5 `850 kbps` sensitivity to **`-102.6 dBm`** (`97.6 dB` link budget, `+2.6 dB` over `DW3210` and `~+4 dB` over `DW3220`), trims continuous active current to `40/68 mA` (from `48/72 mA`), drops deep sleep to **`210 nA`**, upgrades to **IEEE 802.15.4-2020**, and is in **Full Production** (`2,402` DigiKey stock, `$10.70` @1).
2. **Why It Fell Behind `DW3210`:**  
   Its **`3.10 × 3.50 × 0.56 mm` `WLCSP52`** (`0.40 mm` ball pitch) package requires fine-pitch BGA/CSP stencil assembly, X-ray inspection, and structural underfill to resist `>16–30 g` frisbee landings without cracked solder balls.

### Baseline Comparison: Qorvo DW3220 (Rank 5 — 4.025 / 80.5%)
- **Does anything outperform `Qorvo DW3220`?** **Yes — four active Qorvo chips (`DW3210` `88.5%`, `QM33110W` `85.0%`, `DW3110` `84.0%`, `QM33120W` `83.0%`) outscore `DW3220` (`80.5%`).**
- **Specific `DW3220` Liabilities Verified:**
  1. **EOL / Last-Time-Buy (`PCN 26-0105`):** Qorvo issued PCN 26-0105 placing `DW3220` and `DW3120` into **EOL / Last-Time-Buy until `28 Feb 2027`** (`DW3220` is marked *Discontinued* on RFMW, `DW3220SR` *EOL* on Mouser). Selecting `DW3220` for a new design locks the hardware to obsolete silicon.
  2. **Unneeded PDoA RF Penalty:** The internal PDoA switch costs **`~1 dB` TX PSD** (on top of `-2 dB` QFN package delta = `~-34 dBm/MHz` max vs `-31 dBm/MHz` on `DW3110`/`QM33110W`) and **`~1.4 dB` RX sensitivity** (`~-98.6 dBm` vs `-100.0 dBm` on `DW3210` and `-102.6 dBm` on `QM33110W`).

### Observations on Other Candidates
- **Qorvo DW3110 (Rank 3 — 84.0%):** Active `WLCSP52` sibling (`-31 dBm/MHz`, `-100.0 dBm`), outscored by `QM33110W` (`-102.6 dBm` & better stock) and `DW3210` (`QFN40` assembly).
- **Qorvo QM33120W (Rank 4 — 83.0%):** The **active Full Production PDoA successor** to `DW3220` (`34,561` DigiKey stock, `$11.28`, `Rev D` Oct 2025, `210 nA` deep sleep, `PDoA ±12.5°`), best suited for **perimeter AoA anchor PCBs** rather than a spinning `WLCSP52` tag.
- **Qorvo DW3120 (Rank 6 — 77.0%):** Suffers both `WLCSP52` assembly risk and `PCN 26-0105` EOL (`28 Feb 2027`).
- **Spark Microsystems SR1020 (Rank 7 — 67.5%):** Ultra-low comms power (`2.4 mA TX / 8.0 mA RX`), **but disqualified for UWB localization**: full-text inspection of `SR1020 DS Rev 1.1` confirms **zero hardware ToF / ranging / timestamping / AoA features** and only `75 dB` link budget (`-75 dBm/20 MHz`).
- **Microchip ATA8352 (Rank 8 — 65.0%):** Active stock (`~4.4k`, `$8.80`) and `4 cm` resolution, **but** uses proprietary non-802.15.4z/FiRa FM-pulsed PHY, requires external `1.25 V` `VDD_CORE` buck + `4.5×4.5 mm` `TFBGA-33` + inverted active-high `SPI-CE`, and gates its main datasheet `DS70005450A` behind Microchip login (`HTTP 302/403`).
- **Qorvo QM35825 (Rank 9 — 59.0%):** Unmatched RF (`104 dB`, `-103.5 dBm`, `±5 cm`, 4-port `±2°` AoA), **but incompatible with `3.3 V` `ESP32-PICO`** (`VDD5 = 1.2/1.8 V ONLY`), draws `154.6 mA` TX / `103.4–164.0 mA` RX, and requires a 6-layer `0.1 mm` microvia `BGA74` PCB + `ACT88329` PMIC (`32w` LT) + FAE-gated SDK.
- **Qorvo DW1000 (Rank 10 — 58.5%):** Legacy `2013` chip drawing `140–160 mA` active (`3 MHz` pre-lock SPI) with **no Channel 9 (`8 GHz`)** and no 802.15.4z STS security.

### NDA-Restricted / Proprietary Excluded Silicon (Zero-Fabrication Compliance)

The following UWB ICs/SoCs were verified and **explicitly excluded from numerical matrix scoring** because primary RF/power datasheets are NDA-locked, proprietary, or unavailable via catalog distribution (preventing verified zero-extrapolation scoring):

| Excluded Silicon | Vendor & Type | Primary Verification Finding | Reason Excluded from Matrix Scoring |
| :--- | :--- | :--- | :--- |
| **NXP Trimension SR040** | NXP (Cortex-M33 + UWB Tag SoC) | Public brief only; full datasheet, RM, and SDK require **signed NDA / NXP DocStore**; **zero bare-IC stock** on DigiKey/Mouser. *(Evaluated instead via pre-certified `Ezurio Sera NX040` module in Matrix 1.)* | NDA-gated primary datasheet & zero catalog bare silicon |
| **NXP Trimension SR150** | NXP (Cortex-M33 + 2RX AoA SoC) | Public brief only; full datasheet & SDK **strictly NDA-gated** on NXP DocStore; **not sold** on DigiKey/Mouser. | NDA-gated datasheet & unavailable bare silicon |
| **NXP Trimension SR100T** | NXP (Mobile UWB + eSE/NFC SoC) | Strictly **OEM/mobile NDA-only** (`nxp.com`); zero public datasheets or catalog stock. | OEM NDA-only; zero public specs |
| **Apple U1 / U2** (`TMKA75`/`TMQE08`) | Apple (Proprietary UWB SoC) | Internal non-merchant Apple silicon; zero public datasheets or distributor listings. | Proprietary non-merchant silicon |
| **Chipsbank CBU5000V210** | Chipsbank (UWB + BLE SoC) | Enterprise-gated China channel; no open public full datasheet; zero DigiKey/Mouser/LCSC stock. | No public full datasheet & non-catalog |
| **GiantSemi GT1500** | GiantSemi (Cortex + 1T4R UWB SoC) | FiRa press briefs only; docs & samples restricted under **NDA (`sales@giantsemi.com`)**; zero catalog stock. | NDA-gated docs & non-catalog |
| **3db Access 3DB6830C** | 3db Access (Secure IR-UWB) | Acquired by Microchip; **obsoleted under 3db branding** and superseded by **Microchip `ATA8352`** (scored above). | Obsoleted / superseded by `ATA8352` |

---

## 5. Component Specifications, Datasheets & Purchase Links

| Component | Package & Rails | TX / RX / Idle / Sleep Current | TX Max PSD & RX Sensitivity | Interface & Standards | Primary Datasheet & Citation | Authorized Stock & Pricing |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Qorvo DW3210** | `QFN40` (`5.00×5.00×0.75 mm`)<br>`1.5–3.6 V` (`3.3 V` ok) | 1-frame: `14/16 mA` (Ch5); Cont: `48/72 mA`; `IDLE_PLL` `18/32 mA`; `260 nA` Deep Sleep | `-33 dBm/MHz` max; **`-100.0 dBm`** (850k) / `-94.3 dBm` (6.8M); `0 dB` switch loss | SPI `≤36–38 MHz` (`20 MHz` CRC)<br>802.15.4z BPRF Ch5+Ch9 | [`DW3000 Datasheet v1.1`](https://datasheet.lcsc.com/datasheet/pdf/e06f26519d4502e7d7a9bf99fdb1e852.pdf?productCode=C3294486) (Tables 1–19, pp. 6–25) | [DigiKey (`$10.86`, `200+`)](https://www.digikey.com)<br>[Mouser (`$10.45–$10.86`, `>2k`)](https://www.mouser.com) |
| **Qorvo QM33110W** | `WLCSP52` (`3.10×3.50×0.56 mm`)<br>`1.5–3.6 V` | 1-frame: `14/16 mA`; Cont: `40/68 mA`; `IDLE_PLL` `16 mA`; `210 nA` Deep Sleep | `-31 dBm/MHz` max; **`-102.6 dBm`** (850k) / `-94.2 dBm` (6.8M); `97.6 dB` LB | SPI `≤32 MHz`<br>802.15.4-2020 / 4z Ch5+Ch9 | [`QM33110W Data Sheet`](https://www.mouser.lt/datasheet/2/412/QM33110W_Data_Sheet-3106268.pdf) (Tables 5, 8–12, 21; Mouser `3106268`) | [DigiKey (`$10.70`, `2,402`)](https://www.digikey.com)<br>[Mouser](https://www.mouser.com) |
| **Qorvo DW3110** | `WLCSP52` (`3.10×3.50×0.56 mm`)<br>`1.5–3.6 V` | 1-frame: `14/16 mA`; Cont: `48/72 mA`; `IDLE_PLL` `18/32 mA`; `260 nA` Deep Sleep | `-31 dBm/MHz` max; `-100.0 dBm` (850k) / `-94.3 dBm` (6.8M); `86–98 dB` LB | SPI `≤36–38 MHz`<br>802.15.4z BPRF Ch5+Ch9 | [`DW3000 Datasheet v1.1`](https://datasheet.lcsc.com/datasheet/pdf/e06f26519d4502e7d7a9bf99fdb1e852.pdf?productCode=C3294486) | [Mouser (`~$10.31`, `~900`)](https://www.mouser.com)<br>[DigiKey (`33w LT`)](https://www.digikey.com) |
| **Qorvo QM33120W** | `WLCSP52` (`3.10×3.50×0.56 mm`)<br>`1.5–3.6 V` | 1-frame: `14/16 mA`; Cont: `40/68 mA`; `IDLE_PLL` `16/29 mA`; `210 nA` Deep Sleep | `-32 dBm/MHz` max; `-100 dBm` (850k) / `-93 dBm` (6.8M); `94 dB` LB | SPI `≤32 MHz`, PDoA `±12.5°`<br>802.15.4-2020 / FiRa | [`QM33120W DS Rev D`](https://m5stack-doc.oss-cn-shenzhen.aliyuncs.com/1262/QM33120W_datasheet.pdf) (Oct 2025, pp. 10–26) | [DigiKey (`$11.28`, `34,561`)](https://www.digikey.com)<br>[Mouser](https://www.mouser.com) |
| **Qorvo DW3220** *(Baseline)* | `QFN40` (`5.00×5.00×0.75 mm`)<br>`1.5–3.6 V` | 1-frame: `14/16 mA`; Cont: `48/72 mA`; `IDLE_PLL` `18/32 mA`; `260 nA` Deep Sleep | `~-34 dBm/MHz` max; `~-98.6 dBm` (850k) after `-1.4 dB` PDoA loss | SPI `≤36–38 MHz`, PDoA `±10°`<br>**PCN 26-0105 EOL (LTB `28 Feb 2027`)** | [`DW3000 Datasheet v1.1`](https://datasheet.lcsc.com/datasheet/pdf/e06f26519d4502e7d7a9bf99fdb1e852.pdf?productCode=C3294486) ([Qorvo `da008142`](https://www.qorvo.com/products/d/da008142)) & [PCN 26-0105](https://needcode.io/dw3000-to-qm33-migration/) | [RFMW Discontinued (`$11.42`)](https://www.rfmw.com/products/detail/dw3220-qorvo-part-of-skyworks/691368/)<br>[Mouser `DW3220SR` EOL](https://www.mouser.com/en/ProductDetail/Qorvo/DW3220SR) |
| **Qorvo DW3120** | `WLCSP52` (`3.10×3.50×0.56 mm`)<br>`1.5–3.6 V` | 1-frame: `14/16 mA`; Cont: `48/72 mA`; `IDLE_PLL` `18/32 mA`; `260 nA` Deep Sleep | `~-32 dBm/MHz` max; `~-98.6 dBm` (850k) after `-1.4 dB` PDoA loss | SPI `≤36–38 MHz`, PDoA `±10°`<br>**PCN 26-0105 EOL (LTB `28 Feb 2027`)** | [`DW3000 Datasheet v1.1`](https://datasheet.lcsc.com/datasheet/pdf/e06f26519d4502e7d7a9bf99fdb1e852.pdf?productCode=C3294486) & [PCN 26-0105](https://needcode.io/dw3000-to-qm33-migration/) | [Mouser (`~$11.01`, factory LT)](https://www.mouser.com) |
| **Spark SR1020** | `QFN28` (`4.00×4.00×0.85 mm`)<br>`1.8–3.3 V` | `2.4 mA` TX / `8.0 mA` RX (@20.48M); `250 µA` Idle; `920 nA` Deep Sleep | Up to `+3 dBm/20 MHz`; `-75 dBm/20 MHz`; `75 dB` LB | SPI `≤40 MHz` (`50` headline)<br>Prop. OOK (**NO hardware ToF**) | [`SR1020 DS Rev 1.1`](https://www.sparkmicro.com/wp-content/uploads/2022/03/datasheet_SR1020.pdf) (Mar 2022, pp. 1, 11–14) | [DigiKey (`$7.41` IC; `$999` EVK)](https://www.digikey.com) |
| **Microchip ATA8352** | `TFBGA-33` (`4.50×4.50 mm`)<br>`1.25 V` core + `2.0–3.5 V` IO | `15 mA` TX avg; `30 mA` RX avg (`47 mA` pk); `250 µA` READY; `25 nA` OFF *(indexed `DS70005450A`)* | `+11 dBm` typ (`+11.5` pk); `90.5 dB` LB; Sens. `Unavailable (DS gated)` | SPI `24 MHz` (active-high `SPI-CE`)<br>Prop. IR-UWB (non-802.15.4z) | [`ATA8352` Product & Public App Notes](https://www.microchip.com/en-us/product/ATA8352) (`DS00003770A`, `3909A`, `4016A`, `4113B`); `DS70005450A` gated | [DigiKey (`$8.80`, `~4,472`)](https://www.digikey.com)<br>[Mouser (`$9.43`, `~4,031`)](https://www.mouser.com) |
| **Qorvo QM35825** *(SoC)* | `BGA74` (`4.08×3.38×0.63 mm`)<br>`VDD5 1.2/1.8 V ONLY` | Cont: `154.6 mA` TX; `103.4 mA` 1RX / `164 mA` 2RX; `27.6 mA` `IDLE_PLL`; `2 µA` S4 | `+6/+9 dBm` TX; **`-98 to -103.5 dBm`** RX; **`104 dB`** LB | `1.2/1.8 V` SPI/I2C/UART<br>802.15.4-2024, FiRa 3.0, 4-port AoA | [`QM35825 DS Rev D`](https://datasheet.lcsc.com/datasheet/pdf/7fa27c1cc2276788d932bd69b3f392ee.pdf?productCode=C49038674) (Sep 2025, pp. 1, 10–31) | [DigiKey (`$17.42–$18.71`, `~234`)](https://www.digikey.com)<br>[Mouser (`~2,063`)](https://www.mouser.com) |
| **Qorvo DW1000** *(Legacy)* | `QFN48` (`6.00×6.00 mm`)<br>`2.8–3.6 V` | Cont: `140 mA` TX; `160 mA` RX; `19 mA` IDLE; `50 nA` Deep Sleep | `-35 to -62 dBm/MHz`; `-101 dBm` (850k); `290 m` @110k (10% PER) | SPI `≤20 MHz` (`3 MHz` pre-lock)<br>Legacy 802.15.4-2011 (**No Ch9**) | `DW1000 Data Sheet` (Tables 4, 6; Qorvo/Mouser) | [DigiKey (`$11.59`, `>25k`)](https://www.digikey.com) |
