# UWB Module Decision Matrix: Pre-Built Modules & Breakout Boards Selection

**Project:** Smart Frisbee High-Rate Spatial Flight & Spin Tracking System  
**Target Platform:** Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`, 3.3 V, `HSPI`/`UART`), `HPL402323-2C` 1S LiPo (`MCP73831`, `600 mA` `AP2112` LDO), `3rd Year Project PCB` (`ICM-45686` + `MMC5983MA` on `Wire1` `GPIO 22/19`)  
**Primary Challenge:** Achieving full indoor Ultimate Frisbee court coverage (**$44.72\text{ m}$** primary diagonal / **$49.19\text{ m}$** EUF maximum diagonal) from a flush-mounted central hub inside a **$175\text{ g} \pm 10\text{ g}$** disc spinning up to **$7000^\circ/\text{s}$** ($19.44\text{ Hz}$) with **`>16–30 g`** landing impacts and strict battery/bus limits.  
**Literature Grounding:** *Pino-Ortega & Rico-González (2020)* (*Use of UWB in Sports*: `18–55+ Hz` LPS sampling, `6–16` perimeter anchors, `4–10 cm` MAE), *Lee et al. (2018, Sensors)* (payload mass vs drag/spin-down), *EUF Indoor Rules Appendix v10 (§1)* & *UKU Rules of Indoor Ultimate 2025–2028 (§2.4.1)*.  
**Primary Sources:** Verified vendor datasheets, official test reports, and authorized distributor catalogs (all omitted metrics explicitly marked `Unavailable in primary datasheet`).

---

## 1. Executive Summary & Top 2 Selection (vs. Baseline `Ai-Thinker BU03`)

| Decision Rank | Component Part Number | Manufacturer | Core Silicon & Antenna | Weighted Score | Performance Rating | Key Justification |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| **Top 1 (Winner)** | **Qorvo DWM3000** | Qorvo | `DW3110` + Integrated ceramic monopole | **4.600 / 5.000** | **92.0%** | **Drop-in physical & electrical peer (`22.7 × 13.0 × 2.69 mm`, `3.3 V` SPI) that decisively outperforms `BU03` (`73.0%`).** Full `IDLE` (`12/20 mA`), `INIT` (`6 mA`), `260 nA` deep sleep, `<2 ppm` factory-trimmed XTAL, explicit `-41.3 dBm/MHz` EIRP + `DW3110` primary RF link (`-100.0 dBm` @ 850k, `0 dB` PDoA loss), and `>12,500` DigiKey/Mouser stock. |
| **Top 2 (Runner-Up)** | **Insight SiP ISP3080 (`ISP3080-UX`)** | Insight SiP | `QM33110` + `nRF52833` + `LIS2DE12` + `2 dBi` dual-band AiP | **4.450 / 5.000** | **89.0%** | **Smallest self-contained AiP solution (`12.0 × 12.0 × 1.5 mm`) with verified court-clearing range.** Explicitly specifies **`50 m`** open-field range at `6.8 Mbps` (`P128`), `-93 dBm` sensitivity, `2 dBi` integrated AiP, `8 mA` UWB idle, and `100 nA` UWB deep sleep (`nRF52833` adds secondary MCU integration overhead vs `DWM3000`). |
| **Baseline (Rank 6)** | **Ai-Thinker BU03** | Ai-Thinker | `DW3000/QFN40` + Ceramic `UWB101040` | **3.650 / 5.000** | **73.0%** | **Outperformed by 5 pre-built modules (`DWM3000`, `ISP3080`, `DWM3001C`, `RYUW122`, `Type 2AB`).** Shares `23 × 13 mm` SPI-only form factor, but primary datasheet `BU03_V1.1.1` omits TX dBm, RX sensitivity, IDLE current, and meter range, exhibits Ch9 S11 degradation (`SWR 2.86` @ `8.25 GHz`), and spikes to **`176 mA`** at startup. |

**Baseline Verdict (Category 1):** **Better options exist beyond `Ai-Thinker BU03`.** Specifically, **Qorvo `DWM3000` (`4.600 / 92.0%`)** and **Insight SiP `ISP3080` (`4.450 / 89.0%`)** outperform `BU03` (`3.650 / 73.0%`) on documented RF link characterization, power-state transparency, startup surge margin on the `600 mA AP2112` LDO, and catalog availability.

---

## 2. Evaluation Criteria & Weighting Rationale

All 7 criteria sum to **100%** and incorporate the indoor court diagonal derivation and `ESP32-PICO-V3-02` integration envelope:

- **Indoor Court Diagonal Target:** Per **EUF Indoor Rules Appendix v10 (§1)** and **UKU Rules of Indoor Ultimate 2025–2028 (§2.4.1)**, the standard indoor court is $40.0\text{ m} \times 20.0\text{ m}$, giving a primary required UWB operating diagonal of $D = \sqrt{40^2 + 20^2} = \mathbf{44.721\text{ m}}$ ($44.72\text{ m}$). Under EUF's maximum allowable arena ($44.0\text{ m} \times 22.0\text{ m}$), the conservative indoor upper bound is $D = \sqrt{44^2 + 22^2} = \mathbf{49.193\text{ m}}$ ($\approx 50\text{ m}$). (Reference variants: EUF min $36 \times 18\text{ m} \rightarrow 40.249\text{ m}$; UKU min $30 \times 15\text{ m} \rightarrow 33.541\text{ m}$; USAU Ultimate 4's $53 \times 25\text{ yd} \rightarrow 53.584\text{ m}$).

| Evaluation Criterion | Weight (%) | Engineering Rationale & Literature Basis |
| :--- | :---: | :--- |
| **RF Range & Link Margin (`44.72–49.19 m` Court)** | **20%** | Must reliably close the `44.72 m` primary (`49.19 m` EUF max) indoor court diagonal across a sports hall while spinning at `7000°/s`. Evaluates Tier 1 verified RF link-budget metrics (TX PSD/dBm, RX sensitivity, IEEE 802.15.4z Ch5+Ch9, antenna gain/S11) and Tier 2 explicit vendor meter range; modules omitting RF & range specs are capped (`≤ 3.0–3.5`). |
| **Power Efficiency (TX / RX / Idle / Sleep)** | **20%** | Explicit requirement (`ORIGINAL_REQUEST.md` R3). The `100–300 mAh` 1S LiPo (`HPL402323-2C`, `MCP73831` `250–400 mA` $\le 1\text{C}$ charge) feeds `ESP32-PICO-V3-02` (`45.5 mA` normal / `370 mA` Wi-Fi TX peak) + `ICM-45686` + `MMC5983MA` via a `600 mA` `AP2112` LDO. Scored strictly within measurement cohorts using transparent sub-scores `A + B + C + D`. |
| **Host Integration & Electrical Compatibility** | **15%** | `STEMMA QT` `Wire1` (`GPIO 22/19`) is occupied by `3rd Year Project PCB`. Candidates must run cleanly at **`3.3 V`** over free `HSPI` (`GPIO 14/12/13` + `CS/IRQ/RST`) or `UART` (`GPIO 32/7`), respect the **`GPIO 12 (MTDI)`** boot-strapping rule (must stay low at reset), support `≥ 50 Hz` sports LPS updates (*Pino-Ortega 2020*), and minimize redundant-MCU complexity. |
| **Antenna Integration & Flush Hub Packaging** | **15%** | Project safety constraints forbid protruding external whips, connectors, or sharp pins outside the central 3D-printed hub. Integrated ceramic/AiP/planar antennas (`DWM3000`, `ISP3080`, `BU03`) score highest; external-only RF pins (`Type 2AB`), `53.5 mm` keep-outs (`Sera NX040`), or bulky shields/Grove blocks are penalized. |
| **Size, Mass & Mechanical Robustness** | **10%** | Total disc weight is capped at **`175 g ± 10 g`**, and *Lee et al. (2018)* show payload mass increases aerodynamic drag and spin-down. Compact, low-profile SMD/LGA packages (`10.5×8.3` to `27×19 mm`) resist centrifugal stress (`7000°/s`) and `>16–30 g` shocks inside the EVA-lined hub far better than `43–69 mm` breakout/dev boards. |
| **Positioning Accuracy & Features** | **10%** | Sports tracking requires `~4–10 cm` ranging accuracy (*Pino-Ortega 2020*), IEEE 802.15.4z BPRF + STS security, global Ch5 (`6.5 GHz`) + Ch9 (`8.0 GHz`) dual-band compliance (penalizing legacy `DW1000`), and optional PDoA/BLE/accel integration. |
| **Availability, Documentation & Cost** | **10%** | Rewards open primary datasheets without NDA/EVB-code gates, active DigiKey/Mouser/LCSC distributor stock, clean C/Zephyr/Arduino driver support, and reasonable unit cost (`$10–$32` vs `$85` Click breakouts). |
| **TOTAL** | **100%** | |

---

## 3. Weighted Decision Matrix Table

*Scoring scale: 1 = Poor, 2 = Fair, 3 = Moderate, 4 = Very Good, 5 = Excellent (0.5-point increments).*

| Rank | Component Candidate | Manufacturer | RF Range & Link Margin [20%] | Power Efficiency [20%] | Host Integration & Electrical [15%] | Antenna & Flush Hub [15%] | Size, Mass & Robustness [10%] | Positioning & Features [10%] | Availability, Docs & Cost [10%] | Weighted Total (out of 5.0) | Final Score (%) |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | **Qorvo DWM3000** | **Qorvo** | **4.5** | **4.5** | **5.0** | **5.0** | **4.0** | **4.0** | **5.0** | **4.600** | **92.0%** |
| **2** | **Insight SiP ISP3080 (`ISP3080-UX`)** | **Insight SiP** | **4.5** | **4.5** | **4.0** | **5.0** | **5.0** | **4.5** | **3.5** | **4.450** | **89.0%** |
| 3 | Qorvo DWM3001C | Qorvo | 4.0 | 4.5 | 4.0 | 4.5 | 3.5 | 4.5 | 3.0 | **4.075** | **81.5%** |
| 4 | Reyax RYUW122 | Reyax | 5.0 | 3.5 | 2.5 | 4.5 | 4.5 | 3.5 | 4.0 | **3.950** | **79.0%** |
| 5 | Murata Type 2AB (`LBUA5QJ2AB-828`) | Murata | 4.0 | 4.5 | 3.5 | 2.0 | 5.0 | 4.5 | 3.0 | **3.775** | **75.5%** |
| 6 | **Ai-Thinker BU03 *(Baseline)*** | **Ai-Thinker** | **3.0** | **3.0** | **4.5** | **4.5** | **4.0** | **3.5** | **3.5** | **3.650** | **73.0%** |
| 7 | MikroE UWB 2 Click (`MIKROE-5410`) | MikroElektronika | 4.5 | 4.5 | 3.5 | 2.5 | 2.0 | 4.0 | 3.0 | **3.600** | **72.0%** |
| 8 | Ezurio Sera NX040 (`453-00175/174`) | Ezurio | 4.0 | 3.0 | 4.0 | 3.0 | 3.5 | 4.0 | 3.5 | **3.550** | **71.0%** |
| 9 | Qorvo DWM3000EVB | Qorvo | 4.5 | 4.5 | 3.0 | 1.5 | 1.0 | 4.0 | 4.5 | **3.425** | **68.5%** |
| 10 | MinewSemi MS01SF1 | MinewSemi | 4.0 | 2.0 | 3.5 | 4.5 | 3.5 | 3.0 | 3.5 | **3.400** | **68.0%** |
| 11 | Ai-Thinker BU04 | Ai-Thinker | 3.0 | 2.5 | 3.0 | 3.5 | 2.0 | 4.5 | 3.5 | **3.075** | **61.5%** |
| 12 | Qorvo DWM1000 *(Legacy)* | Qorvo | 2.0 | 1.5 | 4.0 | 4.5 | 4.0 | 2.0 | 4.0 | **2.975** | **59.5%** |
| 13 | Makerfabs ESP32 UWB DW3000 | Makerfabs | 3.5 | 2.0 | 1.5 | 2.0 | 1.0 | 3.5 | 3.5 | **2.425** | **48.5%** |
| 14 | M5Stack Unit UWB (`U100`) | M5Stack | 2.0 | 1.0 | 2.0 | 2.0 | 1.5 | 1.5 | 3.0 | **1.800** | **36.0%** |

### Power Efficiency Normalization Audit (`A + B + C + D` Sub-Score Breakdown)

To prevent cross-regime distortion between **Cohort 1 (Continuous Active)** and **Cohort 2 (Frame-Averaged)** datasheets and enforce zero extrapolation on omitted specs (`B = 0.25` cap when IDLE is `Unavailable`), every Power Efficiency score is decomposed below:
- **A (0.00–2.50):** Like-for-like active TX/RX within cohort (`Cohort 1`: `≤45/≤55 mA = 2.50`, `46–65/56–88 = 2.00`, `66–95 = 1.50`, `96–135 / MS01SF1 = 1.00`, `>135 & >135 = 0.50`; `Cohort 2`: `≤18/≤20 = 2.50`, `≤20/21–35 = 2.00`, `16–27 TX & 44–54 RX = 1.50`).
- **B (0.00–1.00):** Idle/standby (`≤10 mA = 1.00`, `11–20 mA = 0.75`, `>20 mA = 0.50`, `Unavailable = 0.25`).
- **C (0.00–0.75):** Deep sleep (`<1 µA = 0.75`, `1–10 µA = 0.50`, `>10 µA or Unavailable = 0.25`).
- **D (0.00–0.75):** `3.3 V` rail & `AP2112` `600 mA` peak/inrush margin (`<100 mA clean buck = 0.75`, `100–180 mA surge/peak = 0.50`, `≥500 mA rail or >150 mA + legacy/multi-reg = 0.25`).
- Exact `.25`/`.75` midpoints round conservatively down to the nearest `0.5` step.

| Candidate | Measurement Cohort | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/Peak) | Raw Sum | Final Matrix Score |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **DWM3000** *(+ UWB 2 Click, DWM3000EVB)* | Cohort 1 (Continuous) | 2.50 (`40/50 mA` Ch5) | 0.75 (`12/20 mA`) | 0.75 (`260 nA`) | 0.75 (`<100 mA`, `3.3 V` buck) | `4.75` | **4.5** |
| **ISP3080** | Cohort 1 (Continuous) | 2.00 (`48/72 mA` Ch5) | 1.00 (`8 mA`) | 0.75 (`100 nA` UWB) | 0.75 (`<100 mA`, DC-DC) | `4.50` | **4.5** |
| **DWM3001C** | Cohort 1 (Continuous) | 2.50 (`40/50 mA` Ch5) | 0.75 (`18 mA` Ch5; `32 mA` Ch9) | 0.75 (`260 nA`) | 0.75 (`XC9282` buck) | `4.75` | **4.5** |
| **Type 2AB** | Cohort 1 (Continuous) | 2.50 (`41.9/51.6 mA` Ch5) | 1.00 (`8.4 mA`) | 0.50 (`4.0 µA` w/ nRF RTC) | 0.75 (`<100 mA`, `2.5–3.6 V`) | `4.75` | **4.5** |
| **RYUW122** | Cohort 1 (Mode Active) | 1.50 (`86 TX / 81 TAG`) | 1.00 (`8 mA` ANCHOR) | 0.50 (`2 µA`) | 0.75 (`<100 mA`, `3.3 V`) | `3.75` | **3.5** |
| **Ai-Thinker BU03 *(Baseline)*** | **Cohort 2 (Frame-Avg)** | 1.50 (`16.25–26.43 / 44.14–53.97 mA`) | **0.25** (`Unavailable`) | 0.75 (`142 nA`) | 0.50 (`176 mA` startup spike) | `3.00` | **3.0** |
| **Sera NX040** | Cohort 1 (Radio Peak) | 1.00 (`115 TX / 131 RX` DS v2.1) | 1.00 (`4–5.1 mA`) | 0.50 (`0.5 µA` HPD / `2.7 µA` Doze) | 0.50 (`>150 mA` Responder rail) | `3.00` | **3.0** |
| **BU04** | Cohort 1 / System | 2.00 (`45.39/51.19 mA` Ch5; `53.18/79.28` Ch9) | **0.25** (`Unavailable`) | **0.25** (`Unavailable`) | 0.25 (`≥500 mA` external rail) | `2.75` | **2.5** |
| **Makerfabs ESP32 UWB DW3000** | Uncharacterized Dev Kit | 1.00 (`DW3000 + ESP32-WROOM`; board active `Unavailable`) | **0.25** (`Unavailable` in Makerfabs spec) | **0.25** (`Unavailable` in Makerfabs spec) | 0.50 (`5V/3.3V` onboard LDO) | `2.00` | **2.0** |
| **MS01SF1** | Cohort 1 (Module Active) | 1.00 (`140 mA TX / 55 mA RX`) | **0.25** (`Unavailable`) | 0.25 (`50 µA`) | 0.50 (`140 mA` peak) | `2.00` | **2.0** |
| **DWM1000 *(Legacy)*** | Cohort 1 (Continuous) | 0.50 (`140 TX / 160 RX`) | **0.25** (`Unavailable` in mod DS) | 0.75 (`200 nA`) | 0.25 (`140–160 mA` peak) | `1.75` | **1.5** |
| **M5Stack Unit UWB (`U100`)** | Legacy Dev Unit | 0.50 (`DW1000/NodeMCU-BU01` `~160 mA` ref; `U100` active `Unavailable`) | **0.25** (`Unavailable`) | **0.25** (`<1 mA` `BU01` / `U100` sleep `Unavailable`) | 0.25 (`5 V` Grove + STM32 + legacy `DW1000`) | `1.25` | **1.0** |

---

## 4. In-Depth Comparative Analysis

### Why Solution 1 Ranked #1: Qorvo DWM3000 (4.600 / 92.0%)
1. **Direct Drop-In Replacement Superiority Over `Ai-Thinker BU03`:**  
   At **`22.7 × 13.0 × 2.69 mm`** (CAD Fig. 13, p. 21) with 24 castellated SMD pins, `2.5–3.6 V` supply, integrated ceramic monopole antenna, and 4-wire SPI up to `38 MHz` (`@ 1.8 V VDD1, 25°C` per `DWM3000 Rev B` Table 1; `DW3000 DS v1.1` Table 19 `t10` specifies `36 MHz` max / `20 MHz` CRC), `DWM3000` matches `BU03`'s compact footprint and bus topology while eliminating every documentation and hardware blind spot. `DWM3000` exposes **full `IDLE` (`12/20 mA`) and `INIT` (`6 mA`)** states alongside `40/45 mA` continuous TX, `50/55 mA` continuous RX, and `260 nA` deep sleep (`DWM3000 Rev B` Table 5, p. 13), includes a factory-trimmed `<2 ppm` `38.4 MHz` crystal, and requires no undocumented `176 mA` startup margin penalty.
2. **Seamless `QT Py ESP32 Pico` Integration:**  
   Maps cleanly onto `ESP32-PICO-V3-02` `HSPI` (`SCK = GPIO 14`, `MISO = GPIO 12 [MTDI]`, `MOSI = GPIO 13`, `CS = GPIO 27`, `IRQ = GPIO 26`, `RST = GPIO 25`, `WAKE = GPIO 32`) without touching the `STEMMA QT` `Wire1` bus (`GPIO 22/19`) consumed by `ICM-45686` + `MMC5983MA`. Note: Because `GPIO 12` is the `MTDI` strapping pin, `MISO` must remain Hi-Z at reset (or be remapped via the ESP32 GPIO Matrix) so `VDD_SDIO` remains `3.3 V`.
3. **RF Link Margin & Supply Chain Confidence:**  
   Publishes `-41.3 dBm/MHz` regional EIRP target and explicitly cross-references `DW3110` silicon (`-100.0 dBm` @ `850 kbps`, `-94.3 dBm` @ `6.8 Mbps`, `0 dB` PDoA switch loss) with `>9,000` DigiKey (`$23.62` @1) and `>3,500` Mouser units in stock.

### Why Solution 2 Ranked #2: Insight SiP ISP3080 (`ISP3080-UX`) (4.450 / 89.0%)
1. **Verified Court-Clearing Range & Ultra-Compact AiP:**  
   In a **`12.0 × 12.0 × 1.5 mm`** LGA package (`~51%` smaller PCB footprint area [`51.2%` vs `DWM3000`, `51.8%` vs `BU03`]; `~72%` smaller 3D volume), `ISP3080` integrates `QM33110` + `nRF52833` + `LIS2DE12` + a **`2 dBi` dual-band UWB/BLE Antenna-in-Package** and explicitly guarantees **`50 m` open-field range at `6.8 Mbps` (`P128`)** with `-93 dBm` sensitivity — directly clearing both the `44.72 m` primary and `49.19 m` EUF max court diagonals at high frame rate.
2. **Ultra-Low Idle & Sleep (`8 mA` / `100 nA`):**  
   `ISP3080` achieves the lowest UWB sleep (`100 nA`) and low `8 mA` UWB idle (`48/72 mA` Ch5 continuous) in Cohort 1, plus integrated DC-DC converters and 3 crystals.
3. **Why It Ranked #2 Behind `DWM3000`:**  
   The integrated `nRF52833` MCU duplicates processing already performed by the project's `Adafruit QT Py ESP32 Pico` (requiring custom nRF firmware or SPI/UART bridge code), the bottom-pad LGA requires reflow assembly on the carrier PCB, and DigiKey stocks the `-RS` variant (`~$22.43` @500u) with `-JT` non-stock.

### Baseline Comparison: Ai-Thinker BU03 (Rank 6 — 3.650 / 73.0%)
- **Does anything outperform `Ai-Thinker BU03`?** **Yes — five modules outscore `BU03` (`DWM3000` `92.0%`, `ISP3080` `89.0%`, `DWM3001C` `81.5%`, `RYUW122` `79.0%`, `Type 2AB` `75.5%`).**
- **Specific `BU03` Deficiencies Verified in `BU03_V1.1.1` & Power Report:**
  1. *Omitted RF & Power Specs:* `TX output power (dBm)`, `RX sensitivity (dBm)`, `IDLE/standby current`, `operating range (m)`, and `mass (g)` are all `Unavailable in primary datasheet`.
  2. *Cohort 2 Distortion:* `BU03`'s `16.25–26.43 mA` TX figures are Keysight `N6705C` frame-averaged values, while its frame-averaged RX (`44.14–53.97 mA`) is ~2.7× higher than `DW3000` single-frame RX (`16–19 mA`) and virtually identical to `DWM3000` continuous RX (`50–55 mA`).
  3. *Hardware Traps:* Instantaneous **`176 mA` start-up surge** (`≥200 mA` supply required — must be staggered away from `ESP32` `205–370 mA` Wi-Fi TX peaks on the `600 mA AP2112` LDO), `IRQ` floats in sleep (needs `100 kΩ` pull-down), **no hardware PDoA** (`RF2` terminated with `49.9 Ω` on Fig. 6 schematic despite §1 marketing text), **Ch9 S11 degradation** (`-9.36 dB` / SWR `2.03` at `8.00 GHz`, `-6.35 dB` / SWR `2.86` at `8.25 GHz`), and bare `BU03` has **no UART AT commands** (SPI register driver required; AT firmware exists only on `BU03-Kit`'s `STM32F103C8T6`).

### Observations on Other Candidates
- **Qorvo DWM3001C (Rank 3 — 81.5%):** Combines `DWM3000`-grade RF (`40/50 mA` Ch5, `260 nA` deep sleep) with `nRF52833` + `LIS2DH12` + planar antenna, making `DWM3001CDK` (`$29.50`) an outstanding **bench/anchor kit**, but the bare module (`$59.37` @1, `27.1 × 19.13 × 3.2 mm`) is costlier, larger, and omits RX sensitivity/range in its module datasheet.
- **Reyax RYUW122 (Rank 4 — 79.0%):** Compact (`16.7 × 13.0 × 2.2 mm`, **`1.0 g`**) with explicit **`100 m`** range and **`-100 dBm`** sensitivity, **but** its factory UART AT protocol suffers a **`50 ms` Anchor-to-Tag response time** (`≤ 20 Hz` max rate, below the `55 Hz` sports LPS envelope) and draws `81–86 mA`.
- **Murata Type 2AB (Rank 5 — 75.5%):** Smallest/lightest (`10.50 × 8.30 × 1.44 mm`, **`0.31 g`**) with `QM33120W` PDoA and `41.9/51.6 mA` CH5 continuous current, **but** has **no onboard antenna** (forcing custom `6.5–8 GHz` dual-antenna carrier PCB layout), lists `850 kbps` sensitivity as `T.B.D.`, and gates its SDK behind `myMurata` EVB registration.
- **MikroE UWB 2 Click (Rank 7 — 72.0%) & Qorvo DWM3000EVB (Rank 9 — 68.5%):** Both carry `DWM3000` (`4.5` Range, `4.5` Power), making **`DWM3000EVB` (`$29.50`, `1,000+` DigiKey stock) the top choice for perimeter tripod anchors and bench bring-up**, while both are too large (`42.9×25.4 mm` / `68.6×53.3 mm`) for the flush airborne frisbee hub.
- **Ezurio Sera NX040 (Rank 8 — 71.0%):** Open-access NXP `SR040` + `nRF52833` (`-92/-96 dBm`), **but** DS v2.1 reveals **`115 mA` TX / `131 mA` RX** peaks (`>150 mA` Responder supply rule), a huge **`53.5 × 10.5 mm`** PCB keep-out (`20–40 mm` metal clearance), and `36-wk` DigiKey non-stock lead times on `453-00174C`.
- **MinewSemi MS01SF1 (Rank 10 — 68.0%):** Publishes `30–80 m` (`-94 dBm`), **but** draws `140 mA` TX and `50 µA` deep sleep (`192×` `DWM3000`), omits TX dBm & IDLE current, and terminates `DW3120` `RF2` to GND (`no PDoA`).
- **Ai-Thinker BU04 (Rank 11 — 61.5%):** Real dual-antenna PDoA, **but** oversized (`35.5 × 33.5 mm`), demands **`≥ 500 mA`** supply (nearly saturating `AP2112`), and omits TX dBm, RX sensitivity, IDLE, sleep, and range.
- **Qorvo DWM1000 (Rank 12 — 59.5%), Makerfabs ESP32 UWB DW3000 (Rank 13 — 48.5%), M5Stack Unit UWB (Rank 14 — 36.0%):** `DWM1000` and `M5Stack U100` (`BU01`) use legacy `DW1000` (`140–160 mA`, **no Channel 9 / no 802.15.4z**, `U100` `8.2 g` capped at 1 tag); `Makerfabs` (`~30–32 g`, `69.5×30 mm`) adds a redundant `ESP32-WROOM` violating the `175 g` disc mass/hub envelope.

---

## 5. Component Specifications, Datasheets & Purchase Links

| Component | Silicon / Antenna | Supply & Interface | Active / Idle / Sleep Current | TX PSD & RX Sensitivity | Dimensions & Weight | Primary Datasheet & Citation | Authorized Purchase Links |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Qorvo DWM3000** | `DW3110` + Ceramic monopole | `2.5–3.6 V`<br>SPI (`≤38 MHz @ 1.8 V VDD1, 25°C`; `DW3000` T19 `36 MHz` max / `20 MHz` CRC) | Cont: `40/45 mA` TX, `50/55 mA` RX; IDLE `12/20 mA`; INIT `6 mA`; Deep Sleep `260 nA` | `-41.3 dBm/MHz` EIRP; Sens. `Unavailable in module DS` (`DW3110`: `-100/-94.3 dBm`) | `22.7±0.2 × 13±0.2 × 2.69±0.2 mm`<br>Weight: `Unavailable` | [`DWM3000 Data Sheet Rev B`](https://download.mikroe.com/documents/datasheets/DWM3000_datasheet.pdf) (May 2021; [Hestore mirror](https://www.hestore.hu/prod_getfile.php?id=24573)), T1 p.6, T4–8 pp.13–14, Fig.13 p.21 | [DigiKey (`$23.62`)](https://www.digikey.com/en/products/detail/qorvo/DWM3000/13999596)<br>[Mouser](https://www.mouser.com/ProductDetail/Qorvo/DWM3000) |
| **Insight SiP ISP3080 (`ISP3080-UX`)** | `QM33110` + `nRF52833` + `LIS2DE12` + `2 dBi` AiP | `2.4–3.6 V`<br>SPI, UART, I2C | Cont: `48/59 mA` TX, `72/88 mA` RX; Idle `8 mA`; UWB Deep Sleep `100 nA` | `-41.3 dBm/MHz` EIRP; `-93 dBm` (`6.8 Mbps` P128); Range **`50 m`** | `12.0 × 12.0 × 1.5 mm`<br>Weight: `Unavailable` | [`isp_uwb_DS3080` R7 (`2025-07-15`)](https://www.insightsip.com/fichiers_insightsip/pdf/ble/ISP3080/isp_uwb_DS3080.pdf), [Insight SiP](https://www.insightsip.com/uwb-and-aoa-bluetooth-modules/isp3080-ux/) | [DigiKey (`ISP3080-UX-RS`)](https://www.digikey.com)<br>[Insight SiP Shop](https://www.insightsip.com) |
| **Qorvo DWM3001C** | `DW3110` + `nRF52833` + `LIS2DH12` + Planar ant | `2.5–3.6 V`<br>SPI, UART, I2C | Cont: `40/45 mA` TX, `50/55 mA` RX; IDLE `18/32 mA`; Deep Sleep `260 nA` | `-41.3 dBm/MHz`; Sens. & Range `Unavailable in module DS` | `27.1 × 19.13 × 3.2 mm`<br>Weight: `Unavailable` | [`DWM3001C` Product Page (`Data Sheet Rev B`, May 2022 T5–8)](https://www.qorvo.com/products/p/DWM3001C); [LeapsLabs Docs](https://docs.leapslabs.com/hardware/dwm3001c/) | [DigiKey (`$59.37`)](https://www.digikey.com)<br>[Mouser](https://www.mouser.com) |
| **Reyax RYUW122** | `DW3000`-series + STM32 + PCB/chip ant | `2.4–3.6 V`<br>UART AT (`50 ms` resp.) | `86 mA` TX; `81 mA` TAG; `8 mA` ANCHOR; `2 µA` Sleep | `-32 dBm` RF range; `-100 dBm` RX; Range **`100 m`** | `16.7 × 13.0 × 2.2 mm`<br>**`1.0 g`** | [`RYUW122_EN.pdf` (`02-Jun-2023`, pp. 2–5, 9)](https://reyax.com/upload/products_download/download_file/RYUW122_EN.pdf) | [DigiKey Marketplace (`$17.50`)](https://www.digikey.com) |
| **Murata Type 2AB (`LBUA5QJ2AB-828`)** | `QM33120W` + `nRF52840` + `LIS2DW` + Ext. pins | `2.5–3.6 V`<br>SPI, UART, I2C | Cont (`3.0 V`): `41.9/50.8 mA` TX, `51.6/61.2 mA` RX; `8.4 mA` IDLE; `0.56–4 µA` Sleep | `-41 dBm/MHz`; `-89/-88.5 dBm` (`6.8M`); `850k T.B.D.`; Range `Unavailable` | `10.50 × 8.30 × 1.44 mm`<br>**`0.31 g`** | [`Preliminary Spec SP-2AB-828_H` (`2024-04-08`, §§1, 5, 9)](https://www.murata.com/-/media/webrenewal/products/connectivitymodule/ultra-wide-band/qorvo/type2ab/uwb-ble-module-preliminary-datasheet-sp-2ab-828f.ashx?la=en&cvid=20240301010000000000) | [DigiKey (`$32.27`)](https://www.digikey.com)<br>[Mouser (`$28.16`)](https://www.mouser.com) |
| **Ai-Thinker BU03** *(Baseline)* | `DW3000/QFN40` + `UWB101040` ceramic | `2.5–3.6 V` (`≥200 mA`)<br>SPI only | Avg: `16.25–26.43 mA` TX, `44.14–53.97 mA` RX; Idle `Unavailable`; `142 nA` Sleep; `176 mA` surge | TX dBm, RX sens, Range: **`Unavailable in primary DS`** | `23.0 × 13.0 × 2.5 mm`<br>Weight: `Unavailable` | [`BU03_V1.1.1 Specification-20250103.pdf`](https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU03_V1.1.1%20Specification-20250103.pdf) & [Power Report](https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/PowerConsumption/BU03%20Power%20Consumption%20Test%20Report-20260703A.pdf) | [LCSC (`~$12.03`)](https://www.lcsc.com)<br>[Ai-Thinker Docs](https://docs.ai-thinker.com/en/uwb_1/index.html)<br>[Alibaba Store](https://aithinkerhk.m.en.alibaba.com/productgrouplist-971251926/UWB_Module.html) |
| **MikroE UWB 2 Click** | `DWM3000` (`DW3110`) on `mikroBUS` | `3.3 V`<br>SPI (`mikroBUS`) | Inherits `DWM3000` (`40/50 mA` cont., `12/20 mA` IDLE, `260 nA` Sleep) | Inherits `DWM3000` (range `Unavailable in brief`) | `42.9 × 25.4 mm`<br>Weight: `Unavailable` | MikroE `UWB 2 Click` brief (`MIKROE-5410`) | [DigiKey (`$85.00`)](https://www.digikey.com)<br>[Mouser (`$85.00`)](https://www.mouser.com) |
| **Ezurio Sera NX040** | NXP `SR040` + `nRF52833` + PCB / MHF4L | `1.8–3.6 V` (`>150 mA`)<br>UART, SPI, I2C | Peak: `115 mA` TX, `131 mA` RX; `4–5.1 mA` SR040; `0.5 µA` HPD / `2.7 µA` Doze | `-41.3 dBm/MHz`; `-92 dBm` (SP0) / `-96 dBm` (SP3); Range `Unavailable` | `20.3 × 22.3 × 2.15 mm` (`175`)<br>Weight: `Unavailable` | `EZ-DS-Sera-NX040_v2_1.pdf` (`2025-12-01`), T2–T31 | [Mouser](https://www.mouser.com)<br>[DigiKey (`453-00174C`)](https://www.digikey.com) |
| **Qorvo DWM3000EVB** | `DWM3000` (`DW3110`) Arduino shield | `2.5–3.6 V`<br>SPI slave | Inherits `DWM3000` (`40/50 mA` cont., `260 nA` Sleep) | Inherits `DWM3000` (range `Unavailable in brief`) | `~68.6 × 53.3 mm`<br>Weight: `Unavailable` | Qorvo `DWM3000EVB` product brief | [DigiKey (`$29.50`, `~1k+` stock)](https://www.digikey.com) |
| **MinewSemi MS01SF1** | `DW3120` (no PDoA) + `nRF52833` + PCB ant | `2.8–3.6 V`<br>UART, SPI, I2C | `140 mA` TX, `55 mA` RX; Idle `Unavailable`; `50 µA` Deep Sleep | TX dBm `Unavailable`; `-94 dBm` RX; Range **`30–80 m`** | `26.12 × 19.13 × 3.2 mm`<br>Weight: `Unavailable` | [`MS01SF1-DW3120_Datasheet_K_EN.pdf`](https://en.minewsemi.com/file/MS01SF1-DW3120_Datasheet_K_EN.pdf) V1.0.0 (`2024-06-06`) | [MinewSemi Store (`$13–$14`)](https://www.minewsemi.com) |
| **Ai-Thinker BU04** | `DW3000` + `STM32F103` + Dual ant/IPEX | `2.5–3.6 V` (`≥500 mA`)<br>SPI, UART, I2C | `43.19–53.18 mA` TX, `50.83–79.28 mA` RX; Idle & Sleep `Unavailable` | TX dBm, RX sens, Range: **`Unavailable in primary DS`** | `35.5 × 33.5 × 3.4 mm`<br>Weight: `Unavailable` | [`BU04_V1.0.2 Specification-20260515B.pdf`](https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU04_V1.0.2%20Specification-20260515B.pdf) | [LCSC (`BU04-Kit $18.94`)](https://www.lcsc.com) |
| **Qorvo DWM1000** *(Legacy)* | `DW1000` (no Ch9) + Ceramic ant | `2.8–3.6 V`<br>SPI (`≤20 MHz`) | `140 mA` TX, `160 mA` RX; Idle `Unavailable in mod DS`; `200 nA` Deep Sleep | `-39 to -35 dBm/MHz`; Sens. & Range `Unavailable in module DS` | `23.0 × 13.0 × 2.9 mm`<br>Weight: `Unavailable` | [`DWM1000` Product Page (`Data Sheet`)](https://www.qorvo.com/products/p/DWM1000) (Qorvo/Mouser) | [DigiKey (`$28.34`, `>14k` stock)](https://www.digikey.com) |
| **Makerfabs ESP32 UWB DW3000** | `DW3000` + `ESP32-WROOM/WROVER` | `5 V` USB / `3.3 V`<br>Internal SPI | Active/Idle/Sleep `Unavailable in Makerfabs spec` | TX/RX/Range `Unavailable in Makerfabs spec` | `69.5 × 30 mm`<br>**`~30–32 g`** | [Makerfabs Product](https://www.makerfabs.com/esp32-uwb-dw3000.html) & [Wiki](https://wiki.makerfabs.com/ESP32_DW3000_UWB.html) | [Makerfabs (`$43.80–$45.80`)](https://www.makerfabs.com/esp32-uwb-dw3000.html) |
| **M5Stack Unit UWB (`U100`)** | `BU01` (`DW1000`) + `STM32F103C8T6` | `5 V` Grove<br>UART AT (`115.2k`) | `U100` Active/Idle/Sleep `Unavailable` (`BU01` sleep `<1 mA`; `NodeMCU-BU01`/`DW1000` `~160 mA` ref) | TX/RX/Range `Unavailable in M5Stack & BU01 DS` | `48.0 × 24.0 × 8.0 mm`<br>**`8.2 g`** | [M5Stack Docs (`U100`)](https://docs.m5stack.com/en/unit/uwb) & [`BU01_V1.0`](https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU01_V1.0%20Specification-20191113.pdf) | [M5Stack Store (`$55.00`)](https://shop.m5stack.com) |
