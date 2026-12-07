# Iteration 2 Zero-Extrapolation & Power Sub-Score Audit (`teamwork_explorer_m2_1`)

**Core Summary:** A cell-by-cell audit of all **24 candidates** (14 modules/breakouts + 10 bare ICs/SoCs) across `Decision Matrix/uwb module decision matrix.{csv,md}` and `Decision Matrix/uwb transceiver ic decision matrix.{csv,md}` confirms that **only `Makerfabs ESP32 UWB DW3000` (`B=0.25, C=0.25 -> Raw=2.00 -> Final=2.0`, `2.425 / 48.5%`) and `M5Stack Unit UWB (U100)` (`C=0.25 -> Raw=1.25 -> Final=1.0`, `1.800 / 36.0%`) contain score-affecting zero-extrapolation/rubric violations**; all remaining 22 candidates have zero score-affecting errors, with only minor label/attribution cleanups (`BU04` cohort label `Cohort 1 / System`, `U100` `~160 mA` `NodeMCU-BU01/DW1000` attribution, `QM35825` `1-frame Unavailable`, `ATA8352` `(indexed DS70005450A)` CSV note), plus the missing `A/B/C/D` threshold legend for `uwb transceiver ic decision matrix.md` and the three `GATE_STATUS.md` minor items.

---

## 1. Observation

### 1.1 Candidate-by-Candidate Power Sub-Score & Zero-Extrapolation Audit (Category 1: All 14 Modules/Breakouts)

Cross-checked against `uwb module decision matrix.md:66-70` (stated `A/B/C/D` rubric), `uwb module decision matrix.csv:1-15`, `teamwork_spec_miner_m1_1_r2/handoff.md`, `teamwork_explorer_m1_3/handoff.md:99-130`, `/tmp/uwb_datasheets_r2/BU04_V1.0.2.pdf`, and `/tmp/uwb_datasheets_r2/BU01_V1.0.txt`:

| Rank | Candidate | Cohort (`md:74-85`) | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/Peak) | Raw -> Final | Audit Status |
| :-: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| 1, 7, 9 | `DWM3000`, `UWB 2 Click`, `DWM3000EVB` | Cohort 1 (Continuous) | `2.50` (`40/50 mA` Ch5 `≤45/≤55`) | `0.75` (`12/20 mA` in `11–20`) | `0.75` (`260 nA < 1 µA`) | `0.75` (`<100 mA`, `3.3 V` buck) | `4.75 -> 4.5` | **PASS** *(passive breakouts inherit `DWM3000`)* |
| 2 | `ISP3080-UX` | Cohort 1 (Continuous) | `2.00` (`48/72 mA` Ch5 in `46–65/56–88`) | `1.00` (`8 mA ≤ 10`) | `0.75` (`100 nA` UWB + `0.6 µA` CPU off `< 1 µA`) | `0.75` (`<100 mA`, DC-DC) | `4.50 -> 4.5` | **PASS** |
| 3 | `DWM3001C` | Cohort 1 (Continuous) | `2.50` (`40/50 mA` Ch5) | `0.75` (`18 mA` Ch5; `32 mA` Ch9)* | `0.75` (`260 nA < 1 µA`) | `0.75` (`XC9282` buck) | `4.75 -> 4.5` | **PASS** *(`18 mA` Ch5 = `0.75`; even if `0.50` for Ch9 `32 mA`, `4.50 -> 4.5` invariant)* |
| 4 | `RYUW122` | Cohort 1 (Mode Active) | `1.50` (`86 TX / 81 TAG` in `66–95`) | `1.00` (`8 mA` ANCHOR `≤10`) | `0.50` (`2 µA` in `1–10 µA`) | `0.75` (`<100 mA`, `3.3 V`) | `3.75 -> 3.5` | **PASS** |
| 5 | `Type 2AB` | Cohort 1 (Continuous) | `2.50` (`41.9/51.6 mA` Ch5 `≤45/≤55`) | `1.00` (`8.4 mA` IDLE-RC `≤10`) | `0.50` (`4.0 µA` w/ nRF RTC in `1–10 µA`) | `0.75` (`<100 mA`, `2.5–3.6 V`) | `4.75 -> 4.5` | **PASS** |
| 6 | `Ai-Thinker BU03` *(Baseline)* | Cohort 2 (Frame-Avg) | `1.50` (`16.25–26.43 / 44.14–53.97 mA`) | `0.25` (`Unavailable`) | `0.75` (`142 nA < 1 µA`) | `0.50` (`176 mA` startup spike) | `3.00 -> 3.0` | **PASS** |
| 8 | `Sera NX040` | Cohort 1 (Radio Peak) | `1.00` (`115/131 mA` in `96–135`) | `1.00` (`4–5.1 mA ≤ 10`) | `0.50` (`0.5 µA` HPD + `0.6 µA` nRF / `2.7 µA` Doze) | `0.50` (`131 mA` peak / `>150 mA` Responder rail, single `3.3 V`) | `3.00 -> 3.0` | **PASS** |
| 10 | `MS01SF1` | Cohort 1 (Module Active) | `1.00` (`140 TX / 55 RX`, explicit rubric) | `0.25` (`Unavailable`) | `0.25` (`50 µA > 10 µA`) | `0.50` (`140 mA` peak in `100–180`) | `2.00 -> 2.0` | **PASS** |
| 11 | `BU04` | **Currently `Cohort 2 / System`** (`md:81`) | `2.00` (`45.39/51.19 mA` Ch5; `53.18/79.28` Ch9) | `0.25` (`Unavailable`) | `0.25` (`Unavailable`) | `0.25` (`≥500 mA` rail) | `2.75 -> 2.5` | **MINOR LABEL POLISH** *(Score invariant; `BU04_V1.0.2` Table 4 fits **Cohort 1 / System**, matching `explorer_m1_3:103`, not Cohort 2 `≤20/21–35`)* |
| 12 | `DWM1000` *(Legacy)* | Cohort 1 (Continuous) | `0.50` (`140 TX / 160 RX > 135`) | `0.25` (`Unavailable` in mod DS) | `0.75` (`200 nA < 1 µA`) | `0.25` (`140–160 mA` + legacy) | `1.75 -> 1.5` | **PASS** |
| 13 | **`Makerfabs ESP32 UWB DW3000`** | Uncharacterized Dev Kit | `1.00` (`DW3000 + ESP32-WROOM`) | **`0.50 (~45 mA ESP32)` -> FIX TO `0.25`** | **`0.50 (ESP32 + USB bridge)` -> FIX TO `0.25`** | `0.50` (`5V/3.3V` onboard LDO) | **`2.50 -> 2.00` (`2.5 -> 2.0`)** | **MAJOR FAIL -> FIX** (`md:142` & `csv:14` state `Active/Sleep Unavailable in Makerfabs spec`) |
| 14 | **`M5Stack Unit UWB (U100)`** | Legacy Dev Unit | `0.50` (`DW1000/NodeMCU-BU01 ~160 mA ref`) | `0.25` (`Unavailable`) | **`0.50 (<1 mA BU01)` -> FIX TO `0.25`** | `0.25` (`5 V` Grove + STM32) | **`1.50 -> 1.25` (`1.5 -> 1.0`)** | **MAJOR FAIL -> FIX** (`<1 mA` = up to `1000 µA`, unit sleep `Unavailable`; `>10 µA or Unavailable = 0.25`) |

### 1.2 Candidate-by-Candidate Power Sub-Score & Zero-Extrapolation Audit (Category 2: All 10 Bare ICs/SoCs)

Cross-checked against `uwb transceiver ic decision matrix.md:57-68`, `uwb transceiver ic decision matrix.csv:1-11`, `teamwork_spec_miner_m1_2_r2/handoff.md`, and `teamwork_explorer_m1_3/handoff.md:99-124`:

| Rank | Candidate | Cohort | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/BOM) | Raw -> Final | Audit Status |
| :-: | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| 1, 3, 5, 6 | `DW3210`, `DW3110`, `DW3220` *(Baseline)*, `DW3120` | Cohort 2 (`47 µF` 1-frame) + Cohort 1 note | `2.50` (`14/16 mA` Ch5 `≤18/≤20`) | `0.75` (`18 mA` Ch5 `IDLE_PLL`; `32 mA` Ch9; `8 mA` `IDLE_RC`) | `0.75` (`260 nA < 1 µA`) | `0.50` (Bare IC: ext. `38.4 MHz` XTAL + opt. DC-DC) | `4.50 -> 4.5` | **PASS** |
| 2, 4 | `QM33110W`, `QM33120W` | Cohort 2 (`47 µF` 1-frame) + Cohort 1 note | `2.50` (`14/16 mA` Ch5 `≤18/≤20`) | `0.75` (`16 mA` Ch5 `IDLE_PLL`; `29 mA` Ch9 on `120W`; `6 mA` `IDLE_RC`) | `0.75` (`210 nA < 1 µA`) | `0.50` (Bare IC: ext. `38.4 MHz` XTAL + opt. DC-DC) | `4.50 -> 4.5` | **PASS** |
| 7 | `Spark SR1020` | Cohort 1 (Continuous @ `20.48 Mbps`) | `2.50` (`2.4/8.0 mA ≤ 45/55`) | `1.00` (`250 µA ≤ 10 mA`) | `0.75` (`920 nA` w/ RTC `< 1 µA`) | `0.75` (Int. `1.0 V` buck `79%` eff., `<10 mA`) | `5.00 -> 5.0` | **PASS** |
| 8 | `Microchip ATA8352` | Cohort 2 (Avg, indexed `DS70005450A`) | `2.00` (`15/30 mA` avg in `≤20 / 21–35`) | `1.00` (`250 µA` READY `≤10 mA`) | `0.75` (`25 nA` OFF `< 1 µA`) | `0.50` (Ext. `1.25 V` core buck + `48 MHz` XTAL) | `4.25 -> 4.0` | **PASS** *(flagged `indexed DS70005450A`)* |
| 9 | `Qorvo QM35825` *(SoC)* | Cohort 1 (Continuous ONLY; 1-frame `Unavailable`) | `0.50` (`154.6 TX / 103.4–164 RX`) | `0.50` (`27.6 mA` `IDLE_PLL > 20 mA`) | `0.50` (`2 µA` S4 in `1–10 µA`) | `0.25` (`164 mA` pk + `ACT88329` PMIC + `1.8 V` shifters) | `1.75 -> 1.5` | **PASS** *(add explicit `1-frame Unavailable` note)* |
| 10 | `Qorvo DW1000` *(Legacy)* | Cohort 1 (Continuous) | `0.50` (`140 TX / 160 RX > 135`) | `0.75` (`19 mA` IDLE in `11–20`) | `0.75` (`50 nA < 1 µA`) | `0.25` (`140–160 mA` + ext. `1.8 V` opt.) | `2.25 -> 2.0` | **PASS** |

### 1.3 `Unavailable` Markings & CSV/MD Cell Inspection

- **CSV Scan (`uwb module decision matrix.csv:1-15` & `uwb transceiver ic decision matrix.csv:1-11`):**
  - Every omitted module metric (`DWM3000` range, `DWM3001C` range/sens, `Type 2AB` range & `850k T.B.D.`, `BU03` range/TX dBm/RX sens/idle, `UWB 2 Click`/`DWM3000EVB` range, `Sera NX040` range, `MS01SF1` TX dBm/idle, `BU04` range/TX dBm/RX sens/idle/sleep, `DWM1000` range/RX sens/idle, `Makerfabs` range/TX/RX/sleep/active) is explicitly marked `Unavailable` or `T.B.D.`.
  - **One phrasing polish (`uwb module decision matrix.csv:15` & `md:143`):** `M5Stack Unit UWB (U100)` currently writes `Legacy DW1000 (~160 mA board)` without explicitly stating in `csv:15` that U100 unit-level active/idle currents are `Unavailable` (the `~160 mA` figure comes from `NodeMCU-BU01` / `DW1000` RX per `m1_1_r2/handoff.md:93`).
  - **One phrasing polish (`uwb transceiver ic decision matrix.csv:9`):** `ATA8352` power figures (`15 mA TX avg; 30 mA RX avg (47 mA peak); 250 uA READY; 25 nA OFF`) are flagged `(indexed DS70005450A)` in `md:7, 66, 130`, and adding `(indexed DS70005450A)` to `csv:9` ensures standalone CSV traceability.
  - **One phrasing polish (`uwb transceiver ic decision matrix.md:68`):** Explicitly note `1-frame Unavailable in DS` on `QM35825`.
  - **`DW3220`/`DW3120` `~` values (`csv:6-7`, `md:127-128`):** Verified exact datasheet-derived deltas (`DW3000 DS v1.1` Tables 7–9, 11 Footnote 1: `-2 dB` QFN, `~1 dB` TX switch, `~1.4 dB` RX switch), NOT unverified guesses.

---

## 2. Logic Chain — Line-by-Line Remediation Specification

Every edit below was verified mathematically via Python (`math.floor(raw * 2 + 1e-9) / 2`) and preserves all Top-2 winners, baseline verdicts (`BU03` Rank 6, `DW3220` Rank 5), criterion weights (`100%`), and MD↔CSV parity.

### Target File 1: `Decision Matrix/uwb module decision matrix.csv`

1. **Line 14 (`Makerfabs ESP32 UWB DW3000`):**
   - **Before:**
     ```csv
     13,Makerfabs ESP32 UWB DW3000,Makerfabs,DW3000 module + ESP32-WROOM/WROVER + Ceramic ant,"Range / TX dBm / RX sens Unavailable in Makerfabs spec","Includes redundant ESP32 + USB bridge + LDO; sleep/active Unavailable",3.5,2.5,1.5,2.0,1.0,3.5,3.5,2.525,50.5%
     ```
   - **After:**
     ```csv
     13,Makerfabs ESP32 UWB DW3000,Makerfabs,DW3000 module + ESP32-WROOM/WROVER + Ceramic ant,"Range / TX dBm / RX sens Unavailable in Makerfabs spec","Includes redundant ESP32 + USB bridge + LDO; active/idle/sleep Unavailable",3.5,2.0,1.5,2.0,1.0,3.5,3.5,2.425,48.5%
     ```
   - *Arithmetic check:* `3.5(0.20) + 2.0(0.20) + 1.5(0.15) + 2.0(0.15) + 1.0(0.10) + 3.5(0.10) + 3.5(0.10) = 0.70 + 0.40 + 0.225 + 0.30 + 0.10 + 0.35 + 0.35 = 2.425` (`48.5%`).

2. **Line 15 (`M5Stack Unit UWB (U100)`):**
   - **Before:**
     ```csv
     14,M5Stack Unit UWB (U100),M5Stack,Ai-Thinker BU01 (DW1000; No Ch9) + STM32F103C8T6 + PCB ant,"Range / TX dBm / RX sens Unavailable in M5Stack & BU01 DS","Legacy DW1000 (~160 mA board) + STM32 + 5V reg; BU01 sleep <1 mA",2.0,1.5,2.0,2.0,1.5,1.5,3.0,1.9,38.0%
     ```
   - **After:**
     ```csv
     14,M5Stack Unit UWB (U100),M5Stack,Ai-Thinker BU01 (DW1000; No Ch9) + STM32F103C8T6 + PCB ant,"Range / TX dBm / RX sens Unavailable in M5Stack & BU01 DS","Legacy DW1000 (NodeMCU-BU01 ~160 mA ref) + STM32 + 5V reg; U100 active/idle/sleep Unavailable (BU01 sleep <1 mA)",2.0,1.0,2.0,2.0,1.5,1.5,3.0,1.8,36.0%
     ```
   - *Arithmetic check:* `2.0(0.20) + 1.0(0.20) + 2.0(0.15) + 2.0(0.15) + 1.5(0.10) + 1.5(0.10) + 3.0(0.10) = 0.40 + 0.20 + 0.30 + 0.30 + 0.15 + 0.15 + 0.30 = 1.800` (`36.0%`).

---

### Target File 2: `Decision Matrix/uwb module decision matrix.md`

1. **Lines 60–61 (Section 3 Matrix Table — `Makerfabs` & `M5Stack U100`):**
   - **Before:**
     ```markdown
     | 13 | Makerfabs ESP32 UWB DW3000 | Makerfabs | 3.5 | 2.5 | 1.5 | 2.0 | 1.0 | 3.5 | 3.5 | **2.525** | **50.5%** |
     | 14 | M5Stack Unit UWB (`U100`) | M5Stack | 2.0 | 1.5 | 2.0 | 2.0 | 1.5 | 1.5 | 3.0 | **1.900** | **38.0%** |
     ```
   - **After:**
     ```markdown
     | 13 | Makerfabs ESP32 UWB DW3000 | Makerfabs | 3.5 | 2.0 | 1.5 | 2.0 | 1.0 | 3.5 | 3.5 | **2.425** | **48.5%** |
     | 14 | M5Stack Unit UWB (`U100`) | M5Stack | 2.0 | 1.0 | 2.0 | 2.0 | 1.5 | 1.5 | 3.0 | **1.800** | **36.0%** |
     ```

2. **Line 76 (`DWM3001C` Idle transparency polish — score invariant):**
   - **Before:** `| **DWM3001C** | Cohort 1 (Continuous) | 2.50 (`40/50 mA` Ch5) | 0.75 (`18/32 mA`) |`
   - **After:** `| **DWM3001C** | Cohort 1 (Continuous) | 2.50 (`40/50 mA` Ch5) | 0.75 (`18 mA` Ch5; `32 mA` Ch9) |`

3. **Line 81 (`BU04` Cohort label polish — score invariant):**
   - **Before:**
     ```markdown
     | **BU04** | Cohort 2 / System | 2.00 (`45.39/51.19 mA` Ch5) | **0.25** (`Unavailable`) | **0.25** (`Unavailable`) | 0.25 (`≥500 mA` external rail) | `2.75` | **2.5** |
     ```
   - **After:**
     ```markdown
     | **BU04** | Cohort 1 / System | 2.00 (`45.39/51.19 mA` Ch5; `53.18/79.28` Ch9) | **0.25** (`Unavailable`) | **0.25** (`Unavailable`) | 0.25 (`≥500 mA` external rail) | `2.75` | **2.5** |
     ```

4. **Line 82 (`Makerfabs ESP32 UWB DW3000` Power Audit — Major fix):**
   - **Before:**
     ```markdown
     | **Makerfabs ESP32 UWB DW3000** | Uncharacterized Dev Kit | 1.00 (DW3000 + ESP32-WROOM) | 0.50 (`~45 mA` ESP32) | 0.50 (ESP32 + USB bridge) | 0.50 (`5V/3.3V` linear LDO) | `2.50` | **2.5** |
     ```
   - **After:**
     ```markdown
     | **Makerfabs ESP32 UWB DW3000** | Uncharacterized Dev Kit | 1.00 (`DW3000 + ESP32-WROOM`; board active `Unavailable`) | **0.25** (`Unavailable` in Makerfabs spec) | **0.25** (`Unavailable` in Makerfabs spec) | 0.50 (`5V/3.3V` onboard LDO) | `2.00` | **2.0** |
     ```

5. **Line 85 (`M5Stack Unit UWB (U100)` Power Audit — Major fix):**
   - **Before:**
     ```markdown
     | **M5Stack Unit UWB (`U100`)** | Legacy Dev Unit | 0.50 (`BU01/DW1000` `~160 mA`) | **0.25** (`Unavailable`) | 0.50 (`<1 mA` BU01) | 0.25 (`5 V` Grove + STM32) | `1.50` | **1.5** |
     ```
   - **After:**
     ```markdown
     | **M5Stack Unit UWB (`U100`)** | Legacy Dev Unit | 0.50 (`DW1000/NodeMCU-BU01` `~160 mA` ref; `U100` active `Unavailable`) | **0.25** (`Unavailable`) | **0.25** (`<1 mA` `BU01` / `U100` sleep `Unavailable`) | 0.25 (`5 V` Grove + STM32 + legacy `DW1000`) | `1.25` | **1.0** |
     ```

6. **Line 93 (`DWM3000` SPI clock voltage note — Minor from `GATE_STATUS.md`):**
   - **Before:** `and 4-wire SPI up to 38 MHz,`
   - **After:** `and 4-wire SPI up to 38 MHz @ 1.8 V (36 MHz max / 20 MHz CRC per DW3000 Table 19 t10),`

7. **Line 101 (`ISP3080-UX` 2D area vs 3D volume — Minor from `GATE_STATUS.md`):**
   - **Before:** `In a **`12.0 × 12.0 × 1.5 mm`** LGA package (`~72%` smaller footprint than `BU03`/`DWM3000`),`
   - **After:** `In a **`12.0 × 12.0 × 1.5 mm`** LGA package (`~51%` smaller PCB footprint area; `~72%` smaller 3D volume than `BU03`/`DWM3000`),`

8. **Line 122 (Narrative percentages for Ranks 13–14):**
   - **Before:** `Qorvo DWM1000 (Rank 12 — 59.5%), Makerfabs ESP32 UWB DW3000 (Rank 13 — 50.5%), M5Stack Unit UWB (Rank 14 — 38.0%):`
   - **After:** `Qorvo DWM1000 (Rank 12 — 59.5%), Makerfabs ESP32 UWB DW3000 (Rank 13 — 48.5%), M5Stack Unit UWB (Rank 14 — 36.0%):`

9. **Lines 142–143 (Section 5 `Active / Idle / Sleep Current` attribution clarity):**
   - **Line 142 (`Makerfabs`):** change `Active/Sleep Unavailable in Makerfabs spec` -> `Active/Idle/Sleep Unavailable in Makerfabs spec`.
   - **Line 143 (`M5Stack Unit UWB (U100)`):** change `Active/Idle Unavailable (BU01 sleep <1 mA, board ~160 mA)` -> `U100 Active/Idle/Sleep Unavailable (BU01 sleep <1 mA; NodeMCU-BU01/DW1000 ~160 mA ref)`.

---

### Target File 3: `Decision Matrix/uwb transceiver ic decision matrix.csv`

1. **Line 9 (`ATA8352` standalone CSV traceability):**
   - **Before:** `"15 mA TX avg; 30 mA RX avg (47 mA peak); 250 uA READY; 25 nA OFF"`
   - **After:** `"15 mA TX avg; 30 mA RX avg (47 mA peak); 250 uA READY; 25 nA OFF (indexed DS70005450A)"`
   *(Zero score change; all 10 IC scores and totals remain exact.)*

---

### Target File 4: `Decision Matrix/uwb transceiver ic decision matrix.md`

1. **Lines 59–60 (Insert Exact `A/B/C/D` Power Sub-Score Threshold Legend above table):**
   - **Before (lines 59–61):**
     ```markdown
     Cohorts are strictly separated (`Cohort 2`: `47 µF` single-frame / frame-averaged `DW3xxx`, `QM33xxx`, `ATA8352`; `Cohort 1`: continuous active `QM35825`, `SR1020`, `DW1000`):

     | Candidate | Cohort | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/BOM) | Raw Sum | Final Matrix Score |
     ```
   - **After:**
     ```markdown
     Cohorts are strictly separated (`Cohort 2`: `47 µF` single-frame / frame-averaged `DW3xxx`, `QM33xxx`, `ATA8352`; `Cohort 1`: continuous active `SR1020`, `QM35825`, `DW1000`) using the same zero-extrapolation `A + B + C + D` rubric:
     - **A (0.00–2.50):** Like-for-like active TX/RX within cohort (`Cohort 1 Continuous`: `≤45/≤55 mA = 2.50`, `46–65/56–88 = 2.00`, `66–95 = 1.50`, `96–135 = 1.00`, `>135 or ≥150 mA peak = 0.50`; `Cohort 2 Pulsed/Frame-Avg`: `≤18/≤20 mA = 2.50`, `≤20/21–35 = 2.00`, `16–27 TX & 44–54 RX = 1.50`). *(Dual-reporting ICs `DW3xxx`/`QM33xxx` are scored on Cohort 2 for pulsed parity with Cohort 1 continuous figures verified alongside.)*
     - **B (0.00–1.00):** Idle/standby (`IDLE_PLL` Ch5 or `READY`: `≤10 mA = 1.00`, `11–20 mA = 0.75`, `>20 mA = 0.50`, `Unavailable = 0.25`).
     - **C (0.00–0.75):** Deep sleep / off current (`<1 µA = 0.75`, `1–10 µA = 0.50`, `>10 µA or Unavailable = 0.25`).
     - **D (0.00–0.75):** `3.3 V` rail & external power-BOM / peak margin (`<100 mA` w/ integrated buck & native `3.3 V` = `0.75`; native `3.3 V` or `<100 mA` bare IC needing ext. XTAL + opt. DC-DC / `1.25 V` core reg = `0.50`; peak `>150 mA` or legacy `1.8 V` / `ACT88329` PMIC + `1.2/1.8 V` shifters = `0.25`).
     - Exact `.25`/`.75` midpoints round conservatively down to the nearest `0.5` step.

     | Candidate | Cohort | Sub-Score A (TX/RX) | Sub-Score B (Idle) | Sub-Score C (Sleep) | Sub-Score D (Rail/BOM) | Raw Sum | Final Matrix Score |
     ```

2. **Line 68 (`QM35825` explicit `1-frame Unavailable` marker — score invariant):**
   - **Before:** `| **Qorvo QM35825 *(SoC)*** | Cohort 1 (Continuous ONLY) |`
   - **After:** `| **Qorvo QM35825 *(SoC)*** | Cohort 1 (Continuous ONLY; 1-frame `Unavailable`) |`

3. **Line 76 (`DW3000 DS v1.1` `QFN40` figure citation typo — Minor from `GATE_STATUS.md`):**
   - **Before:** `(`DW3000 DS v1.1` Fig. 37, p. 48)`
   - **After:** `(`DW3000 DS v1.1` Fig. 38, p. 49)` *(Fig. 37 p. 48 is WLCSP; Fig. 38 p. 49 is QFN40).*

---

### Target File 5: `Decision Matrix/uwb hardware selection summary.md`

1. **Line 46 (`ISP3080-UX` area vs volume — Minor from `GATE_STATUS.md`):**
   - **Before:** `Cuts UWB area by `67%` (`12×12×1.5 mm`),`
   - **After:** `Cuts UWB PCB footprint area by `~51%` (`~72%` smaller 3D volume, `12×12×1.5 mm`),`

2. **Lines 59–60 & 62 (`SPI` `38 MHz @ 1.8 V` & `SPI_CSn` pull-up — Minor from `GATE_STATUS.md`):**
   - **Line 59 (`SCK`):** `Supports up to `38 MHz` (`20 MHz` if SPI CRC enabled)` -> `Supports up to `38 MHz` @ `1.8 V` (`36 MHz` max / `20 MHz` if SPI CRC enabled per `DW3000` Table 19 `t10`)`
   - **Line 62 (`A2` / `GPIO 27` `SPI_CSn`):** `Dedicated chip-select; leaves `GPIO 15` (`MTDO`) untouched` -> `Dedicated chip-select; add a `10–100 kΩ` pull-up on `SPI_CSn` so `DWM3000` keeps `MISO` (`GPIO 12 MTDI`) Hi-Z while `ESP32` is in reset (leaves `GPIO 15 MTDO` untouched)`

---

## 3. Caveats

- All primary datasheet checks rely on the already-verified workspace/cached PDF extracts (`/tmp/uwb_datasheets_r2/`, `/tmp/uwb_m1_2_r2/`, `m1_1_r2/handoff.md`, `m1_2_r2/handoff.md`) and live Python verification of arithmetic and geometry (`ISP3080`, `Makerfabs`, `U100`, all 12 module audit rows, and all 6 IC audit rows).
- No files in `Decision Matrix/` were modified by this read-only exploration; all edits above are specified for Worker execution in Iteration 2.

---

## 4. Conclusion

1. **Confirmed Major Fixes:** Updating `Makerfabs ESP32 UWB DW3000` (`B=0.25`, `C=0.25`, `Raw=2.00 -> Final=2.0`, total `2.425 / 48.5%`) and `M5Stack Unit UWB (U100)` (`C=0.25`, `Raw=1.25 -> Final=1.0`, total `1.800 / 36.0%`) completely resolves the Iteration 1 `REQUEST_CHANGES` zero-extrapolation and rubric contradiction.
2. **All Other 22 Candidates Clean:** Independent cell-by-cell auditing across the remaining 12 module rows and all 10 bare-IC rows confirms **zero** additional score-changing rubric or extrapolation inconsistencies (with one minor `BU04` cohort label polish `Cohort 2 / System -> Cohort 1 / System` and `U100`/`ATA8352`/`QM35825` attribution notes).
3. **IC Threshold Legend & Minor Fixes Ready:** The exact 5-bullet `A/B/C/D` Cohort 1/2 threshold legend for `uwb transceiver ic decision matrix.md` and the three `GATE_STATUS.md` minor fixes (`ISP3080` `~51%` area / `~72%` volume, `DW3000` Fig. 38 p. 49, and `SPI_CSn` pull-up + `38 MHz @ 1.8 V`) are specified line-by-line above.

---

## 5. Verification Method

After Worker applies the edits above, verify from `/home/ayman/OneDrive/Year 3/Third Year Project/Code`:
1. **Re-run Reviewer 2's audit script (`verify_audit.py`):**
   ```bash
   python3 ".agents/teamwork/teamwork_reviewer_m1_2/verify_audit.py"
   ```
2. **Verify updated `Makerfabs` (`2.425 / 48.5%`), `U100` (`1.800 / 36.0%`), and all 18 `A+B+C+D` audit rows:**
   ```bash
   python3 -c '
   import csv, math
   rows = {r[1]: r for r in csv.reader(open("Decision Matrix/uwb module decision matrix.csv"))}
   assert rows["Makerfabs ESP32 UWB DW3000"][7] == "2.0" and rows["Makerfabs ESP32 UWB DW3000"][-2:] == ["2.425", "48.5%"]
   assert rows["M5Stack Unit UWB (U100)"][7] == "1.0" and rows["M5Stack Unit UWB (U100)"][-2:] == ["1.8", "36.0%"]
   print("PASS: Makerfabs and U100 remediated values verified.")
   '
   ```
3. **Verify `67%`, `~72% smaller footprint`, and `Fig. 37, p. 48` are absent across `Decision Matrix/`:**
   ```bash
   grep -rnE "67%|72% smaller footprint|Fig\. 37, p\. 48|~45 mA.*ESP32" "Decision Matrix/"
   ```
   *(Expected: zero matches / exit code 1.)*
4. **Invalidation Conditions:** Any change to criterion weights, sub-score cutoffs, or newly disclosed vendor specs for `BU03`, `Makerfabs`, `U100`, or `ATA8352` requires re-running the audit script and re-checking MD↔CSV parity.
