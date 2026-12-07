# Independent Technical & Datasheet Traceability Review (`teamwork_reviewer_m1_1`)

## Review Summary

**Verdict**: **APPROVE**

All five Milestone M1 deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` (`uwb module decision matrix.{csv,md}`, `uwb transceiver ic decision matrix.{csv,md}`, and `uwb hardware selection summary.md`) satisfy `ORIGINAL_REQUEST.md` R1–R3, maintain strict datasheet traceability and zero extrapolation, properly enforce Power Efficiency cohort separation, accurately derive and apply indoor frisbee court diagonals (`44.72 m` / `49.19 m`), match existing `Decision Matrix/` formatting, and pass 100% independent Python arithmetic and CSV↔MD parity checks without modifying any pre-existing workspace files. Three **Minor** non-blocking issues (a figure-number citation typo, an area-vs-volume percentage phrasing mismatch on `ISP3080`, and minor sub-score leniency on Ranks 13–14 dev boards) are documented below and do not affect any rankings, Top-2 selections, or baseline verdicts.

---

## 1. Observation

### 1.1 Files Reviewed & Ground-Truth Cross-Checks
- Reviewed deliverables:
  1. `Decision Matrix/uwb module decision matrix.csv` (16 lines: header + 14 scored candidates)
  2. `Decision Matrix/uwb module decision matrix.md` (144 lines)
  3. `Decision Matrix/uwb transceiver ic decision matrix.csv` (12 lines: header + 10 scored candidates)
  4. `Decision Matrix/uwb transceiver ic decision matrix.md` (133 lines)
  5. `Decision Matrix/uwb hardware selection summary.md` (76 lines)
- Cross-checked against:
  - `.agents/teamwork/ORIGINAL_REQUEST.md` (lines 1–46)
  - `.agents/teamwork/teamwork_spec_miner_survey_2/handoff.md` (lines 1–189)
  - `.agents/teamwork/teamwork_spec_miner_m1_1_r2/handoff.md` (lines 1–164)
  - `.agents/teamwork/teamwork_spec_miner_m1_2_r2/handoff.md` (lines 1–184)
  - `.agents/teamwork/teamwork_explorer_m1_3/handoff.md` (lines 1–194)
  - `Decision Matrix/6dof imu decision matrix.{csv,md}` & `Decision Matrix/magnetometer decision matrix.{csv,md}`
  - Local project sources & cached primary PDF text extracts in `/tmp/uwb_datasheets_r2/` and `/tmp/uwb_m1_2_r2/`, `esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`, `datasheets/esp32-pico-v3-02_datasheet_en.pdf`, `datasheets/Selected/TDK_DS_000577_ICM_45686.pdf`, `datasheets/Selected/MMC5983MA_Datasheet.pdf`, and `Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md`.

### 1.2 Independent Arithmetic, Parity, and Workspace Integrity Command Outputs
1. **Python CSV Weights, Totals, Percentages, Sorting, and MD↔CSV Parity Check** (executed via `python3`):
   ```text
   === 1. COURT DIAGONAL CHECK ===
     EUF/UKU 40x20m: hypot=44.721360 m
     EUF Max 44x22m: hypot=49.193496 m
     EUF Min 36x18m: hypot=40.249224 m
     UKU Min 30x15m: hypot=33.541020 m
     USAU 4s 53x25yd: hypot=53.584152 m

   === 2. CSV ARITHMETIC & SORTING VERIFICATION ===
     Decision Matrix/uwb module decision matrix.csv: 7 criteria, weight sum = 100%
       -> ALL 14 rows PASS weights, totals, percentages, and descending rank order.
     Decision Matrix/uwb transceiver ic decision matrix.csv: 7 criteria, weight sum = 100%
       -> ALL 10 rows PASS weights, totals, percentages, and descending rank order.

   === 3. MD <-> CSV PARITY CHECK ===
     Decision Matrix/uwb module decision matrix.md <-> Decision Matrix/uwb module decision matrix.csv: EXACT PARITY across 14 rows!
     Decision Matrix/uwb transceiver ic decision matrix.md <-> Decision Matrix/uwb transceiver ic decision matrix.csv: EXACT PARITY across 10 rows!
   ```
2. **Power Efficiency `A + B + C + D` Sub-Score Verification** (executed via `python3`):
   - `uwb module decision matrix.md` (12 audit rows covering all 14 candidates): every row's `A + B + C + D` sum matches `Raw Sum`, and `math.floor(calc_sum * 2 + 1e-9) / 2.0` matches `Final Matrix Score` and Section 3 verbatim (`DWM3000`/`UWB 2 Click`/`DWM3000EVB` `4.75 -> 4.5`, `ISP3080` `4.50 -> 4.5`, `DWM3001C` `4.75 -> 4.5`, `Type 2AB` `4.75 -> 4.5`, `RYUW122` `3.75 -> 3.5`, `BU03` `3.00 -> 3.0`, `Sera NX040` `3.00 -> 3.0`, `BU04` `2.75 -> 2.5`, `Makerfabs` `2.50 -> 2.5`, `MS01SF1` `2.00 -> 2.0`, `DWM1000` `1.75 -> 1.5`, `M5Stack U100` `1.50 -> 1.5`).
   - `uwb transceiver ic decision matrix.md` (6 audit rows covering all 10 candidates): every row's `A + B + C + D` sum and floor-to-`0.5` rounding match `Final Matrix Score` and Section 3 verbatim (`DW3210/3220/3110/3120` `4.50 -> 4.5`, `QM33110W/33120W` `4.50 -> 4.5`, `SR1020` `5.00 -> 5.0`, `ATA8352` `4.25 -> 4.0`, `DW1000` `2.25 -> 2.0`, `QM35825` `1.75 -> 1.5`).
3. **Summary Delta & Geometry Check**:
   - `uwb hardware selection summary.md` score deltas (`+0.950 / +19.0%`, `+0.800 / +16.0%`, `+0.400 / +8.0%`, `+0.225 / +4.5%`) verified exact.
   - `ISP3080` (`12.0 × 12.0 × 1.5 mm`) vs `DWM3000` (`22.7 × 13.0 × 2.69 mm`) and `BU03` (`23.0 × 13.0 × 2.5 mm`): 2D PCB area reduction = **`51.20%`** (vs `DWM3000`) / **`51.84%`** (vs `BU03`); 3D volume reduction = **`72.79%`** (vs `DWM3000`) / **`71.10%`** (vs `BU03`).
4. **Workspace Integrity Check** (`os.stat` across all non-`.agents/` files):
   - Only the 5 new UWB files in `Decision Matrix/` have `2026-11-21 14:27–14:30` mtimes; all pre-existing workspace files (`Decision Matrix/6dof imu*`, `9dof imu*`, `magnetometer*`, `component*`, `datasheets/`, `esp32_pico_imu_telemetry/`, `PCB/`, `Risk Assessment/`, `Literature_Review/`, `prototype_thomas_code/`) retain unmodified pre-task timestamps (`2026-10-14` to `2026-11-21 10:34:44`).

### 1.3 Primary Datasheet Traceability Spot-Checks (against `/tmp/uwb_datasheets_r2/` & `/tmp/uwb_m1_2_r2/`)
- `BU03_V1.1.1.txt` & `BU03_Power_Report.txt`: verified CH5/CH9 TX (`18.77, 16.25, 26.43, 24.89 mA`), RX (`44.17, 44.14, 53.97, 53.74 mA`), startup surge (`176 mA`), deep sleep (`142 nA`), size (`23.0 × 13.0 × 2.5 mm`), S11 degradation at Ch9, `RF2` terminated `49.9 Ω`, and omission of TX dBm, RX sensitivity, idle current, mass, and range.
- `DWM3000_hestore.txt`: verified Table 1 (`p. 6`), Tables 4–8 (`pp. 13–14`: `40/45 mA` TX, `50/55 mA` RX, `12/20 mA` IDLE, `6 mA` INIT, `260 nA` deep sleep, `850 nA` sleep), `< 2 ppm` crystal trim (`line 554`), `100 kΩ` pull-down on `IRQ` (`line 669, 1220`), `22.7 mm` CAD Fig. 13 (`p. 21`), `-41.3 dBm/MHz` (`line 560`).
- `Type2AB.txt`, `Sera_NX040_DS.txt`, `RYUW122.txt`, `MS01SF1.txt`, `BU04_V1.0.2.txt`, `BU01_V1.0.txt`: verified every cited numerical spec verbatim.
- `DW3000_C3294486.txt`: verified Tables 5, 8, 9, 11, 12 (`-100.0 / -94.3 / -99.3 / -93.2 dBm`, `~1.4 dB` PDoA RX penalty, `~2 dB` QFN + `~1 dB` PDoA TX penalty, `86–98 dB` link budget). Observed that `Figure 37 (p. 48)` is **`Package Dimensions WLCSP`**, while `Figure 38 (p. 49)` is **`Package Dimensions QFN`**.
- `QM33120W_datasheet.txt`, `QM35825_RevD.txt`, `SR1020_Rev1_1.txt`: verified all cited TX/RX/idle/sleep currents, `VDD5 = 1.2/1.8 V`, `-103.5 dBm` / `104 dB`, `0.12 / 0.39 mA/Mbps`, `-75 dBm / 20 MHz`, `75 dB` link budget, and `0` ToF/ranging support in `SR1020 Rev 1.1`.
- Local hardware/project files: verified `Wire1` `GPIO 22/19` (`esp32_pico_imu_telemetry.ino:46-48`), `ICM-45686` `0.42 mA @ 1600 Hz` (`TDK_DS_000577_ICM_45686.pdf`), `MMC5983MA` `0.45 mA` (`MMC5983MA_Datasheet.pdf`), `ESP32-PICO-V3-02` `205–370 mA` Wi-Fi TX / `20–68 mA` Modem-sleep (`esp32-pico-v3-02_datasheet_en.pdf` Tables 19–20, p. 39), and `Risk_Assessment_Complete_Draft_COP_Aligned.md` (`175 g ± 10 g`, flush hub, `HPL402323-2C`, `MCP73831`).

---

## 2. Findings & Adversarial Challenge Report

**Overall Risk Assessment**: **LOW**

### Verified Claims
- `Decision Matrix/uwb module decision matrix.{csv,md}` weights (`20+20+15+15+10+10+10 = 100%`), all 14 weighted totals, percentages, sorting, and MD↔CSV parity → verified via Python script → **PASS**.
- `Decision Matrix/uwb transceiver ic decision matrix.{csv,md}` weights (`20+20+15+15+15+10+5 = 100%`), all 10 weighted totals, percentages, sorting, and MD↔CSV parity → verified via Python script → **PASS**.
- Power Efficiency `A + B + C + D` sub-score math & floor-to-`0.5` rounding across all 18 audit rows (covering all 24 candidates) → verified via Python script → **PASS**.
- Cohort 1 vs Cohort 2 separation (`BU03` frame-avg `16.25–26.43 / 44.14–53.97 mA` vs `DWM3000` continuous `40–45 / 50–55 mA`; `DW3xxx`/`QM33xxx` `47 µF` single-frame `14–19 mA` vs continuous `40–88 mA`) → verified against `BU03_V1.1.1.txt`, `BU03_Power_Report.txt`, `DWM3000_hestore.txt`, `DW3000_C3294486.txt` → **PASS**.
- Zero-extrapolation compliance on missing specs (`BU03` idle/TX dBm/sensitivity/range/mass, `DWM3000`/`DWM3001C` meter range & module sensitivity, `DW3220`/`DW3210` meter range, `ATA8352` login-gated `DS70005450A`, and 7 excluded NDA/proprietary ICs) → verified across all 5 files → **PASS**.
- Indoor court diagonals (`44.721 m`, `49.193 m`, `40.249 m`, `33.541 m`, `53.584 m`) → verified via `math.hypot` & `survey_2` → **PASS**.
- Pre-existing workspace files untouched → verified via `os.stat` mtime scan → **PASS**.

### Findings (All Minor / Non-Blocking)

#### [Minor] Finding 1: Wrong Figure/Page Number Cited for `QFN40` Package in `uwb transceiver ic decision matrix.md`
- **What**: Line 76 states `DW3210` uses the exact `5.00 × 5.00 × 0.75 mm` `QFN40` footprint as `DW3220`, citing `DW3000 DS v1.1 Fig. 37, p. 48`.
- **Where**: `Decision Matrix/uwb transceiver ic decision matrix.md:76`
- **Why**: In `DW3000_C3294486.txt` (p. 48–49), `Figure 37 (p. 48)` is **`Package Dimensions WLCSP`**, whereas `Figure 38 (p. 49)` is **`Package Dimensions QFN`**. (The `5.00 × 5.00 × 0.75 mm` dimensions themselves are accurate.)
- **Suggestion**: Update the parenthetical citation on line 76 to `Fig. 38, p. 49`.

#### [Minor] Finding 2: `ISP3080` Size-Reduction Percentage Inconsistency ("Footprint" vs "Volume" vs `67%`)
- **What**: `uwb module decision matrix.md:101` describes `12.0 × 12.0 × 1.5 mm` as `~72% smaller footprint than BU03/DWM3000`, while `uwb hardware selection summary.md:46` states `Cuts UWB area by 67% (12×12×1.5 mm)`.
- **Where**: `Decision Matrix/uwb module decision matrix.md:101` and `Decision Matrix/uwb hardware selection summary.md:46`
- **Why**: `12 × 12 = 144 mm²` vs `22.7 × 13.0 = 295.1 mm²` (`DWM3000`) or `23.0 × 13.0 = 299.0 mm²` (`BU03`) is a **`51.2%`–`51.8%` 2D PCB footprint area reduction** (`~71.1%`–`72.8%` is the **3D volume** reduction). Neither `~72% footprint` nor `67% area` matches the 2D area math.
- **Suggestion**: State `~51% smaller PCB area (~72% smaller volume)` consistently in both documents.

#### [Minor] Finding 3: Minor Power Sub-Score Rubric Leniency on Bottom-Ranked Dev Boards (`Makerfabs` Rank 13 & `M5Stack U100` Rank 14)
- **What**: In `uwb module decision matrix.md:82,85`, `Makerfabs ESP32 UWB DW3000` is awarded `B = 0.50 (~45 mA ESP32)` and `C = 0.50 (ESP32 + USB bridge)` despite `Active/Sleep Unavailable in Makerfabs spec` (line 142), and `M5Stack Unit UWB (U100)` is awarded `C = 0.50 (<1 mA BU01)` despite the `C` rubric requiring `1–10 µA = 0.50` and `>10 µA or Unavailable = 0.25`.
- **Where**: `Decision Matrix/uwb module decision matrix.md:82,85`
- **Why**: Strict adherence to the documented `0.25 (Unavailable / >10 µA)` rules would yield `2.0` (`2.425 / 48.5%`) for `Makerfabs` and `1.0` (`1.800 / 36.0%`) for `M5Stack U100`.
- **Challenge / Blast Radius Assessment**: Stress-testing shows zero impact on rankings (Ranks 13 and 14 remain unchanged), zero impact on Top-2 picks, and zero impact on the `BU03` baseline comparison.

### Adversarial Challenges & Stress-Test Summary
- **Challenge 1 (`DWM3000` vs `BU03` Cohort Inversion)**: *Tested assumption:* Could `BU03`'s `16.25–26.43 mA` TX beat `DWM3000`'s `40/45 mA` TX under a naive single-table comparison? *Result:* Properly prevented via Cohort 1 vs Cohort 2 separation (`DWM3000` `4.5` vs `BU03` `3.0`), plus `BU03` RX (`44.14–53.97 mA`) exposes that its average RX nearly equals `DWM3000` continuous RX (`50–55 mA`).
- **Challenge 2 (`DWM3000` Sensitivity Cross-Reference Risk)**: *Tested assumption:* Does `DWM3000` (`4.5` Range) silently extrapolate `DW3110` sensitivity as a `DWM3000` module spec? *Result:* **PASS** — `uwb module decision matrix.csv:2` and `md:130` explicitly mark `Sens. Unavailable in module DS` and label `DW3110` as a silicon reference, matching `m1_3/handoff.md:140,160`.
- **Challenge 3 (`GPIO 12 MTDI` & `AP2112` LDO Brownout)**: *Tested assumption:* Could `HSPI` (`GPIO 14/12/13`) + `DWM3000` + `ESP32-PICO` Wi-Fi bursts cause boot failure or `AP2112` overload? *Result:* Properly mitigated in `uwb hardware selection summary.md:60,70` (`MISO` Hi-Z/remap rule on `GPIO 12` and staggering Wi-Fi TX `370 mA` bursts away from UWB ranging).
- **Challenge 4 (Live Distributor Stock/Price Drift)**: *Unchallenged Area:* Live web pages (`digikey.com`, `mouser.com`, `rfmw.com`) were not re-queried during review; verified against `survey_2`, `m1_1_r2`, and `m1_2_r2` handoff records.

---

## 3. Logic Chain
1. Independent Python verification confirms 100% weight summation (`100%`), exact weighted-total and percentage arithmetic, descending rank order, and exact MD↔CSV parity across both UWB decision matrices, as well as exact `A + B + C + D` sub-score sums and floor rounding.
2. Direct comparison against `/tmp/uwb_datasheets_r2/`, `/tmp/uwb_m1_2_r2/`, `survey_2`, `m1_1_r2`, `m1_2_r2`, `m1_3`, and local project files confirms all electrical, RF, mechanical, court diagonal, PCN 26-0105, and platform integration specifications are accurately traced with zero fabricated specs and proper NDA exclusions.
3. The three minor findings (Fig. 37 vs Fig. 38 typo, `ISP3080` ~72% volume vs 51.2% area phrasing, and Ranks 13–14 dev-board sub-score leniency) have zero effect on candidate rankings, Top-2 recommendations, or baseline verdicts.
4. Workspace file timestamps confirm no pre-existing files were modified.

---

## 4. Caveats
- Live external distributor stock/pricing URLs were not re-fetched; verification relies on the primary miner handoffs (`survey_2`, `m1_1_r2`, `m1_2_r2`) and cached primary datasheet texts in `/tmp/uwb_datasheets_r2/` and `/tmp/uwb_m1_2_r2/`.
- `ATA8352` standalone `DS70005450A` PDF remains Microchip login-gated (`HTTP 302/403`), which is transparently flagged across all deliverables.

---

## 5. Conclusion
**Verdict: APPROVE.** The Milestone M1 UWB decision matrices and hardware selection summary are technically rigorous, arithmetically verified, aligned with existing project decision matrices and hardware constraints, and directly answer `ORIGINAL_REQUEST.md` R1–R3 with defensible evidence against both baselines (`Ai-Thinker BU03` and `Qorvo DW3220`).

---

## 6. Verification Method
1. Re-run the arithmetic, sorting, and MD↔CSV parity Python script on `Decision Matrix/*.csv` and `Decision Matrix/uwb *.md` (all 24 UWB rows pass with tolerance `< 1e-6`).
2. Inspect `DW3000_C3294486.txt` lines `2436–2465` (`Figure 37` WLCSP p. 48 vs `Figure 38` QFN p. 49) to confirm Minor Finding 1.
3. Compute `1 - (12*12)/(22.7*13)` (`51.20%`) vs `1 - (12*12*1.5)/(22.7*13*2.69)` (`72.79%`) to confirm Minor Finding 2.
4. **Invalidation Conditions**: Verdict would shift to `REQUEST_CHANGES` only if live distributor checks revealed `DW3210` or `DWM3000` was newly placed on EOL/PCN, or if unflagged primary datasheet discrepancies were discovered in `QM33110W` / `ISP3080` full PDFs.
