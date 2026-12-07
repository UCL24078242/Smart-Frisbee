# Review & Adversarial Challenge Report — `teamwork_reviewer_m1_2` (M1 Iteration 1)

**Verdict:** **`REQUEST_CHANGES`**  
**Overall Risk Assessment:** **LOW–MEDIUM** *(Core Top-2 selections, baseline verdicts, court diagonals, and 22 of 24 matrix rows are arithmetically sound and strictly grounded; 1 Major zero-extrapolation/rubric inconsistency on lower-ranked dev kits and 3 Minor calculation/documentation issues require targeted correction.)*

---

## 1. Observation

### 1.1 Files Reviewed & Workspace Non-Modification Check
All 13 files in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` were inspected via `view_file` and `ls -la --time-style=full-iso "Decision Matrix/"`:
- **8 Pre-existing Files Untouched:** `6dof imu decision matrix.{csv,md}`, `9dof imu decision matrix.{csv,md}`, `component decision matrix.{csv,md}`, and `magnetometer decision matrix.{csv,md}` all retain their original `2026-10-23` modification timestamps (`12:07:46` to `12:20:37 +0100`).
- **5 New Deliverables Reviewed:**
  1. `uwb module decision matrix.csv` (`3,963` bytes, 14 candidate rows)
  2. `uwb module decision matrix.md` (`26,116` bytes, 144 lines)
  3. `uwb transceiver ic decision matrix.csv` (`2,668` bytes, 10 candidate rows)
  4. `uwb transceiver ic decision matrix.md` (`22,189` bytes, 133 lines)
  5. `uwb hardware selection summary.md` (`11,270` bytes, 76 lines)

### 1.2 Independent Python Audit Output (`verify_audit.py`)
Executed `python3 ".agents/teamwork/teamwork_reviewer_m1_2/verify_audit.py"` (exit code `0`):
- **All 6 CSVs Pass Exact Arithmetic & Schema Rules:**
  - `uwb module decision matrix.csv`: 14 rows, 7 criteria `[20, 20, 15, 15, 10, 10, 10]` summing to `100%`, all scores in `[1.0, 5.0]` in `0.5` increments, descending rank order, exact `Weighted Total (out of 5.0)`, and 1-decimal `%` in `Final Score (%)`.
  - `uwb transceiver ic decision matrix.csv`: 10 rows, 7 criteria `[20, 20, 15, 15, 15, 10, 5]` summing to `100%`, all scores in `[1.0, 5.0]` in `0.5` increments, descending rank order, exact `Weighted Total (out of 5.0)`, and 1-decimal `%` in `Final Score (%)`.
  - All 4 pre-existing CSVs also passed.
- **MD ↔ CSV Parity:**
  - `uwb module decision matrix.md` Section 2 weights (`[20, 20, 15, 15, 10, 10, 10]`) and all 14 rows in Section 3 match `uwb module decision matrix.csv` identically (`3` decimal places on `Weighted Total`, `1` decimal `%` on `Final Score`).
  - `uwb transceiver ic decision matrix.md` Section 2 weights (`[20, 20, 15, 15, 15, 10, 5]`) and all 10 rows in Section 3 match `uwb transceiver ic decision matrix.csv` identically.
- **Court Diagonals Verified:**
  - `40.0 × 20.0 m`: `44.721360 m` (`44.721 m` / `44.72 m`)
  - `44.0 × 22.0 m`: `49.193496 m` (`49.193 m` / `49.19 m`)
  - `36.0 × 18.0 m`: `40.249224 m` (`40.249 m` / `40.25 m`)
  - `30.0 × 15.0 m`: `33.541020 m` (`33.541 m` / `33.54 m`)
  - `53 × 25 yd` (`48.4632 × 22.8600 m`): `53.584152 m` (`53.584 m` / `53.58 m`)
- **Summary Deltas Verified:**
  - Category 1: `DWM3000` (`4.600 / 92.0%`) vs `BU03` (`3.650 / 73.0%`) = `+0.950 (+19.0%)`; `ISP3080-UX` (`4.450 / 89.0%`) vs `BU03` = `+0.800 (+16.0%)`.
  - Category 2: `DW3210` (`4.425 / 88.5%`) vs `DW3220` (`4.025 / 80.5%`) = `+0.400 (+8.0%)`; `QM33110W` (`4.250 / 85.0%`) vs `DW3220` = `+0.225 (+4.5%)`.

### 1.3 Direct Workspace Cross-Check Observations
1. **`esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino:4, 6-8, 26, 46-48`:** Confirms target `Adafruit QT Py ESP32 (ESP32-PICO-V3-02)`, `ICM-45686` + `MMC5983MA` on `GPIO 22 (SDA)` / `GPIO 19 (SCL)` at `400 kHz`, and `>7000 deg/s` spin regime.
2. **`PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb:255-2282, 2299-2308`:** Confirms `15.05 × 15.85 mm` (`109.275, 53.45` to `124.325, 69.3`) I2C-only sensor daughterboard (`U1` `ICM-45686`, `U2` `MMC5983MA`, `U2-SPI_SDO` unconnected, zero MCU/UWB/charger).
3. **`datasheets/esp32-pico-v3-02_datasheet_en.pdf` (verified via `pdftotext`):**
   - Pages 18–23: Confirms `MTMS/IO14`, `MTDI/IO12`, `MTCK/IO13`, `MTDO/IO15`, `32K_XP/IO32`, and Table 7 confirms `GPIO7, can be used freely` on `ESP32-PICO-V3-02`.
   - Section 3 Table 8 (p. 24): Confirms `MTDI` (`GPIO 12`) has default `Pull-down` (`0`) controlling `Internal LDO (VDD_SDIO) Voltage`.
   - Page 39 Tables 19–20: Confirms Wi-Fi TX peak `205–370 mA`, RX `113–120 mA`, Modem-sleep `20–68 mA`.
4. **`datasheets/Selected/TDK_DS_000577_ICM_45686.pdf` (p. 20) & `MMC5983MA_Datasheet.pdf` (p. 2):** Confirms `ICM-45686` `420 µA` (`0.42 mA`) @ 1600 Hz LN and `MMC5983MA` `450 µA` (`0.45 mA`) @ 7 meas/s BW=00 scaling with ODR per Note 1.
5. **`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md:43, 177, 192, 198, 206`:** Confirms `7000°/s`, `175g ± 10g` disc weight, flush central-hub containment with no protruding pins/brackets, `HPL402323-2C` LiPo with PCM, and `MCP73831` (`4.20V ± 0.75%`, `250–400 mA` `≤ 1C`).

### 1.4 Discrepancies Directly Observed in the 5 Target Files
1. **Unverified / Rubric-Contradicting Sub-Scores in `uwb module decision matrix.md:82, 85`:**
   - `uwb module decision matrix.csv:14` and `uwb module decision matrix.md:142` explicitly state for `Makerfabs ESP32 UWB DW3000`: `Active/Sleep Unavailable in Makerfabs spec` (confirmed in `teamwork_spec_miner_m1_1_r2/handoff.md:83`, which lists zero current values).
   - However, `uwb module decision matrix.md:82` scores Makerfabs in the Power Efficiency Normalization Audit as `Sub-Score B = 0.50 (~45 mA ESP32)` and `Sub-Score C = 0.50 (ESP32 + USB bridge)` instead of `0.25 (Unavailable)` per the rubric on lines `67–68` (`B: Unavailable = 0.25`; `C: >10 µA or Unavailable = 0.25`). Furthermore, `~45 mA` is not in Makerfabs' spec (it matches QT Py's PPK2 figure), and `0.50` on Sub-Score C implies `1–10 µA` sleep—unsubstantiated and physically implausible for an `ESP32-WROOM` + USB-UART bridge + linear LDO dev board.
   - Similarly, `uwb module decision matrix.md:85` assigns `M5Stack Unit UWB (U100)` `Sub-Score C = 0.50 (<1 mA BU01)`, whereas `0.50` requires `1–10 µA` (`<1 mA` = up to `1000 µA`, and unit-level sleep is `Unavailable` in M5Stack `U100` docs), so `>10 µA or Unavailable = 0.25` applies.
2. **Incorrect & Inconsistent `ISP3080-UX` Area Reduction Math:**
   - `uwb module decision matrix.md:101`: `"In a 12.0 × 12.0 × 1.5 mm LGA package (~72% smaller footprint than BU03/DWM3000)"`
   - `uwb hardware selection summary.md:46`: `"Cuts UWB area by 67% (12×12×1.5 mm)"`
   - Exact calculation (`python3`): `12.0 × 12.0 = 144.0 mm²` vs `22.7 × 13.0 = 295.1 mm²` (`DWM3000`, **`51.20%` area reduction**) and `23.0 × 13.0 = 299.0 mm²` (`BU03`, **`51.84%` area reduction**). Meanwhile, 3D **volume** (`216.0 mm³`) vs `DWM3000` (`793.8 mm³`) is **`72.79%`** (`71.10%` vs `BU03`'s `747.5 mm³`). Thus `67%` is wrong for both area and volume, and `~72% smaller footprint` conflates 3D volume (`~72%`) with 2D footprint (`~51–52%`).
3. **Missing Power Audit Threshold Legend in `uwb transceiver ic decision matrix.md:57-68`:**
   - Unlike `uwb module decision matrix.md:66-69`, `uwb transceiver ic decision matrix.md` tabulates `A/B/C/D` sub-scores without defining the numeric mA/µA cutoff thresholds for each sub-score.

---

## 2. Logic Chain

### 2.1 Quality Review Assessment

#### Acceptance Criteria Coverage (`ORIGINAL_REQUEST.md`)
| Acceptance Criterion | Status | Evidence |
| :--- | :---: | :--- |
| **Baselines + Modules/Breakouts + Bare ICs Covered** | **PASS** | `BU03` (Rank 6) + 13 pre-built modules & breakouts (`DWM3000`, `ISP3080-UX`, `DWM3001C`, `RYUW122`, `Type 2AB`, `MikroE UWB 2 Click`, `Sera NX040`, `DWM3000EVB`, `MS01SF1`, `BU04`, `DWM1000`, `Makerfabs`, `M5Stack U100`) in Matrix 1; `DW3220` (Rank 5) + 9 bare ICs/SoCs + 7 NDA exclusions in Matrix 2. |
| **Explicit Baseline Conclusion** | **PASS** | `uwb module decision matrix.md:19, 108`, `uwb transceiver ic decision matrix.md:19, 89`, `uwb hardware selection summary.md:9-18` all explicitly conclude better options exist beyond `BU03` and `DW3220` with exact score deltas. |
| **Datasheet Traceability & Zero Extrapolation** | **PARTIAL FAIL** | 22 of 24 scored candidates trace strictly to verified primary docs / `Unavailable` markers; **however**, `Makerfabs` (`md:82`) and `M5Stack U100` (`md:85`) inject unverified `~45 mA` / `1–10 µA` sleep sub-scores despite `Active/Sleep Unavailable` in Section 5 & CSV. |
| **No Third-Party Ranking Copying** | **PASS** | All scores derive from original 7-criterion rubrics and verified primary datasheets/upstream spec-miner audits. |
| **Authoritative Court Dimensions & $\sqrt{L^2+W^2}$** | **PASS** | EUF v10 (§1, §1a), UKU 2025–2028 (§2.1, §2.4.1), USAU 4's, and WFDF v2.0 cited; `44.721 m` and `49.193 m` diagonals derived and applied. |
| **Workspace Format Parity & Untouched Existing Files** | **PASS** | Exact `(<int>%)` CSV headers, 7 criteria = `100%`, `1–5` (`0.5` step), 3-decimal MD / exact CSV totals, 1-decimal `%`, MD §§1–5; existing 8 files untouched (`Oct 23` timestamps). |
| **Explicit Power Efficiency Criterion + Exact Arithmetic** | **PASS (Arithmetic) / PARTIAL FAIL (Audit Rubric)** | `Power Efficiency (20%)` present in both matrices; all CSV/MD arithmetic passes 100%, but `Makerfabs` and `U100` audit sub-scores contradict the stated rubric. |

#### Findings Summary
1. **[Major] Zero-Extrapolation & Rubric Contradiction on `Makerfabs ESP32 UWB DW3000` and `M5Stack Unit UWB (U100)` Power Audit**
   - **Where:** `Decision Matrix/uwb module decision matrix.md:82, 85` (and propagated Power Efficiency score `2.5` / `1.5` in `uwb module decision matrix.csv:14-15` & `md:60-61`).
   - **Why:** Violates `ORIGINAL_REQUEST.md` ("mark unavailable rather than estimate") and contradicts `md:67-68` (`Unavailable = 0.25`) and `md:142` (`Active/Sleep Unavailable`). Correcting `Makerfabs` (`B=0.25, C=0.25 -> raw 2.00 -> 2.0`, total `2.425 / 48.5%`) and `U100` (`C=0.25 -> raw 1.25 -> 1.0`, total `1.800 / 36.0%`) keeps both at Ranks 13 and 14 without affecting Top-2 winners or baseline verdicts.
   - **Suggestion:** Update `Makerfabs` to `B = 0.25 (Unavailable)`, `C = 0.25 (Unavailable)`, Raw `2.00`, Final `2.0` (`2.425 / 48.5%`), and `U100` to `C = 0.25 (<1 mA BU01 / unit Unavailable)`, Raw `1.25`, Final `1.0` (`1.800 / 36.0%`) across `.csv` and `.md`.
2. **[Minor] `ISP3080-UX` Footprint Area vs. Volume Percentage Error & Cross-File Mismatch**
   - **Where:** `Decision Matrix/uwb module decision matrix.md:101` (`~72% smaller footprint than BU03/DWM3000`) and `Decision Matrix/uwb hardware selection summary.md:46` (`Cuts UWB area by 67%`).
   - **Why:** `12×12 mm` (`144 mm²`) is `51.2%` smaller in PCB area than `DWM3000` (`295.1 mm²`) and `51.8%` smaller than `BU03` (`299.0 mm²`); `72%` is the 3D volume reduction (`216` vs `793.8 mm³` = `72.8%`), while `67%` is incorrect for both area and volume.
   - **Suggestion:** Change both to `~51% smaller PCB footprint (~72% smaller volume)` (and verify `67%` is removed).
3. **[Minor] Missing Power Sub-Score Threshold Definitions in `uwb transceiver ic decision matrix.md`**
   - **Where:** `Decision Matrix/uwb transceiver ic decision matrix.md:57-68`.
   - **Why:** Readers cannot verify how raw mA/µA values map to `A/B/C/D` sub-scores without cross-referencing `uwb module decision matrix.md:66-69`.
   - **Suggestion:** Add the concise `A/B/C/D` threshold legend above the IC Power Efficiency audit table.
4. **[Minor] Integration & Reference Polish (`SPI` Clock Voltage Condition, `CSn` Pull-Up, Generic URLs)**
   - **Where:** `uwb module decision matrix.md:93, 130-141`, `uwb hardware selection summary.md:59-60`.
   - **Why & Suggestion:** Note `DWM3000` `38 MHz` SPI rating is `@ 1.8 V` (`DW3000` Table 19 `t10` = `36 MHz` max / `20 MHz` CRC); recommend a `10–100 kΩ` pull-up on `SPI_CSn` (`GPIO 27`) so `DWM3000` `MISO` (`GPIO 12 MTDI`) cannot be driven high while `ESP32` is in reset; optionally replace bare domain URLs (`https://www.digikey.com`) in Section 5 with direct part links where available in `m1_1_r2`/`m1_2_r2`.

### 2.2 Adversarial Challenge Assessment
1. **[Medium] `GPIO 12 (MTDI)` Reset Race via Floating `SPI_CSn`:**
   - *Assumption challenged:* Leaving `MISO` (`GPIO 12`) without a pull-up guarantees `VDD_SDIO = 3.3 V` at reset (`uwb hardware selection summary.md:60`).
   - *Attack scenario:* During `ESP32-PICO-V3-02` reset, `GPIO 27` (`SPI_CSn`) is floating/tri-stated; noise or stray capacitance could pull `CSn` low, causing `DWM3000` to exit Hi-Z and drive `MISO` (`GPIO 12`) high—latching `MTDI = 1`, switching `VDD_SDIO` to `1.8 V`, and failing to boot the `3.3 V` internal flash.
   - *Mitigation:* Add an explicit `10–100 kΩ` pull-up resistor on `SPI_CSn` (`GPIO 27`) in Section 4.1 of `uwb hardware selection summary.md` (or remap `HSPI MISO` off `GPIO 12`).
2. **[Medium] `DWM3000` `10 mm` Keep-Out & Spinning Hub Detuning (`7000°/s`):**
   - *Assumption challenged:* `DWM3000` (`4.5` Range) cleanly closes the `49.19 m` EUF max court diagonal inside the central hub.
   - *Attack scenario:* If the carrier PCB ground plane, `HPL402323-2C` LiPo pouch, or `3rd Year Project PCB` sits within the `10 mm` ceramic monopole keep-out inside a `~25–35 mm` hub, antenna efficiency drops and directional nulls occur during `19.44 Hz` rotation.
   - *Mitigation:* Already well-mitigated in `uwb hardware selection summary.md:75` (explicit `10 mm` keep-out cited from `DWM3000 Rev B` §5–6); keep `ESP32` Wi-Fi TX off during flight (`summary.md:70`) to preserve both RF isolation and `AP2112` `600 mA` margin.
3. **[Low] `AP2112` `600 mA` Brownout Margin if `Wi-Fi` + `UWB` Overlap:**
   - *Verified robust:* `uwb hardware selection summary.md:70` explicitly identifies `ESP32` Wi-Fi TX bursts (`205–370 mA`, `ESP32-PICO DS v1.5` p. 39) and prescribes post-flight Wi-Fi/BLE offload so flight steady-state load (`~90–100 mA`) stays well within `600 mA`.

---

## 3. Caveats
- This review verified all local workspace files, arithmetic, format parity, `ESP32-PICO-V3-02` / `ICM-45686` / `MMC5983MA` PDFs, KiCad PCB, Risk Assessment, and consistency with upstream spec-miner handoffs (`m1_1_r2`, `m1_2_r2`, `survey_2`). Direct re-downloading of external UWB vendor PDFs from the internet was not repeated here (covered by `m1_1_r2`, `m1_2_r2`, and peer Reviewer `teamwork_reviewer_m1_1`).

---

## 4. Conclusion
**Verdict: `REQUEST_CHANGES`**

The UWB decision matrices and selection summary are thorough, well-structured, arithmetically consistent across CSV/MD tables, and tightly aligned with the Smart Frisbee hardware (`QT Py ESP32 Pico`, `3rd Year Project PCB`, `HPL402323-2C` + `MCP73831`, `175 g ± 10 g` flush hub, `44.72 m` / `49.19 m` indoor court diagonals). However, **before approval**, `teamwork_worker_m1_1` must resolve:
1. **Major:** Remove the unverified `~45 mA` / `1–10 µA` Power Audit estimates on `Makerfabs ESP32 UWB DW3000` (`md:82`, correcting `2.5 -> 2.0`, `2.525 -> 2.425 / 48.5%`) and `M5Stack Unit UWB U100` (`md:85`, correcting `1.5 -> 1.0`, `1.900 -> 1.800 / 36.0%`) in both `uwb module decision matrix.csv` and `uwb module decision matrix.md` so `Unavailable` / `>10 µA` rules (`0.25`) are enforced uniformly.
2. **Minor:** Fix `ISP3080-UX` footprint area reduction from `~72%` (`md:101`) and `67%` (`summary.md:46`) to `~51% smaller PCB footprint (~72% smaller volume)`.
3. **Minor:** Add the `A/B/C/D` sub-score threshold legend to `uwb transceiver ic decision matrix.md`, and add the `SPI_CSn` (`GPIO 27`) pull-up note + `38 MHz @ 1.8 V` SPI note in `uwb hardware selection summary.md` / `uwb module decision matrix.md`.

---

## 5. Verification Method
Run from `/home/ayman/OneDrive/Year 3/Third Year Project/Code`:
1. **Re-run full CSV, MD↔CSV parity, court diagonal, and summary delta checks:**
   ```bash
   python3 ".agents/teamwork/teamwork_reviewer_m1_2/verify_audit.py"
   ```
2. **Verify `ISP3080` area/volume math and `Makerfabs`/`U100` adjusted scores:**
   ```bash
   python3 -c '
   print("Area reduction vs DWM3000:", round((1 - (12*12)/(22.7*13.0))*100, 2), "%")
   print("Vol reduction vs DWM3000:", round((1 - (12*12*1.5)/(22.7*13.0*2.69))*100, 2), "%")
   '
   ```
3. **Verify existing 8 files in `Decision Matrix/` remain untouched:**
   ```bash
   ls -la --time-style=full-iso "Decision Matrix/"
   ```
4. **Invalidation Conditions:** Any updates to scores, sub-scores, or narrative claims in `Decision Matrix/uwb *.{csv,md}` require re-running `verify_audit.py` and re-verifying MD↔CSV parity and `uwb hardware selection summary.md` consistency.
