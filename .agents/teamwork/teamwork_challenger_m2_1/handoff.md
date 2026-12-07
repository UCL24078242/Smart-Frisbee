# Empirical Quantitative & Sensitivity Challenge Report (M1 Iteration 2 Step d)

**Verdict:** **`CONFIRM`**  
**Overall Risk Assessment:** **LOW** *(Zero arithmetic, schema, MD/CSV parity, power sub-score, or geometry defects found; primary conclusions hold across 100% of 20,664 plausible weight vectors and under conservative scoring stress tests.)*  
**Standalone Script:** `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_challenger_m2_1/empirical_challenge.py`  
**Captured Run Log:** `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_challenger_m2_1/challenge_output.txt`

---

## 1. Observation

All checks were executed independently from scratch using Python `3.14.10` with `decimal.Decimal` (`prec = 50`, `ROUND_FLOOR` for 0.5-step power rounding, `ROUND_HALF_UP` for percentage/geometry display) against `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/`:

### 1.1 Exact Decimal Arithmetic & Schema Integrity (All 6 CSVs + MD Parity)
Executing `empirical_challenge.py` (`TEST 1` & `TEST 1B`, exit code `0`) directly observed:
- `6dof imu decision matrix.csv`: 5 rows, 7 criteria, weights sum = `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, Ranks `1..5` descending. (`PASS`)
- `9dof imu decision matrix.csv`: 5 rows, 7 criteria, weights sum = `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, Ranks `1..5` non-increasing (Ranks 3–4 tied at `3.4` / `68.0%`). (`PASS`)
- `component decision matrix.csv`: 6 rows, 7 criteria, weights sum = `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, Ranks `1..6` descending. (`PASS`)
- `magnetometer decision matrix.csv`: 5 rows, 7 criteria, weights sum = `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, Ranks `1..5` descending. (`PASS`)
- `uwb module decision matrix.csv`: 14 rows, 7 criteria `[20, 20, 15, 15, 10, 10, 10]` summing to `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, exact `Weighted Total` and `Final Score (%)` match, Ranks `1..14` strictly descending. (`PASS`)
- `uwb transceiver ic decision matrix.csv`: 10 rows, 7 criteria `[20, 20, 15, 15, 15, 10, 5]` summing to `100%`, all scores $\in [1.0, 5.0]$ in exact `0.5` multiples, exact `Weighted Total` and `Final Score (%)` match, Ranks `1..10` strictly descending. (`PASS`)
- **MD Section 2 & Section 3 Parity:**
  - `uwb module decision matrix.md` Section 2 weights (`['20', '20', '15', '15', '10', '10', '10']`, `TOTAL = 100%`) and all 14 rows $\times$ 12 columns in Section 3 match `uwb module decision matrix.csv` cell-by-cell (`PASS`).
  - `uwb transceiver ic decision matrix.md` Section 2 weights (`['20', '20', '15', '15', '15', '10', '5']`, `TOTAL = 100%`) and all 10 rows $\times$ 12 columns in Section 3 match `uwb transceiver ic decision matrix.csv` cell-by-cell (`PASS`).
  - `uwb hardware selection summary.md` Section 1 score deltas match exact `Decimal` differences:
    - `DWM3000 - BU03`: `+0.950` (`+19.0%`)
    - `ISP3080 - BU03`: `+0.800` (`+16.0%`)
    - `DW3210 - DW3220`: `+0.400` (`+8.0%`)
    - `QM33110W - DW3220`: `+0.225` (`+4.5%`)

### 1.2 Power Sub-Score `A + B + C + D` & Threshold Rule Verification
- **Module Power Audit (`uwb module decision matrix.md` lines 66–85, 12 rows covering all 14 modules):**
  - `DWM3000 (+ UWB 2 Click, DWM3000EVB)`: `2.50 + 0.75 + 0.75 + 0.75 = 4.75 -> 4.5 == CSV`
  - `ISP3080`: `2.00 + 1.00 + 0.75 + 0.75 = 4.50 -> 4.5 == CSV`
  - `DWM3001C`: `2.50 + 0.75 + 0.75 + 0.75 = 4.75 -> 4.5 == CSV`
  - `Type 2AB`: `2.50 + 1.00 + 0.50 + 0.75 = 4.75 -> 4.5 == CSV`
  - `RYUW122`: `1.50 + 1.00 + 0.50 + 0.75 = 3.75 -> 3.5 == CSV`
  - `Ai-Thinker BU03 (Baseline)`: `1.50 + 0.25 + 0.75 + 0.50 = 3.00 -> 3.0 == CSV`
  - `Sera NX040`: `1.00 + 1.00 + 0.50 + 0.50 = 3.00 -> 3.0 == CSV`
  - `BU04`: `2.00 + 0.25 + 0.25 + 0.25 = 2.75 -> 2.5 == CSV`
  - `Makerfabs ESP32 UWB DW3000`: `1.00 + 0.25 + 0.25 + 0.50 = 2.00 -> 2.0 == CSV`
  - `MS01SF1`: `1.00 + 0.25 + 0.25 + 0.50 = 2.00 -> 2.0 == CSV`
  - `DWM1000 (Legacy)`: `0.50 + 0.25 + 0.75 + 0.25 = 1.75 -> 1.5 == CSV`
  - `M5Stack Unit UWB (U100)`: `0.50 + 0.25 + 0.25 + 0.25 = 1.25 -> 1.0 == CSV`
- **IC Power Audit (`uwb transceiver ic decision matrix.md` lines 60–73, 6 rows covering all 10 ICs):**
  - `DW3210 / DW3220 / DW3110 / DW3120`: `2.50 + 0.75 + 0.75 + 0.50 = 4.50 -> 4.5 == CSV`
  - `QM33110W / QM33120W`: `2.50 + 0.75 + 0.75 + 0.50 = 4.50 -> 4.5 == CSV`
  - `Spark SR1020`: `2.50 + 1.00 + 0.75 + 0.75 = 5.00 -> 5.0 == CSV`
  - `Microchip ATA8352`: `2.00 + 1.00 + 0.75 + 0.50 = 4.25 -> 4.0 == CSV`
  - `Qorvo DW1000 (Legacy)`: `0.50 + 0.75 + 0.75 + 0.25 = 2.25 -> 2.0 == CSV`
  - `Qorvo QM35825 (SoC)`: `0.50 + 0.50 + 0.50 + 0.25 = 1.75 -> 1.5 == CSV`
- **Threshold Edge-Case Audit:**
  - `DWM3001C` (`B=0.75`): `18 mA` Ch5 IDLE (`11–20 mA`) gives `0.75`; even if Ch9 IDLE (`32 mA > 20 mA -> B=0.50`) were used, Raw Sum becomes `4.50 -> 4.5` (matrix score invariant).
  - `Type 2AB` (`A=2.50`): `41.9/51.6 mA` Ch5 meets `<=45/<=55 mA = 2.50`; if Ch9 (`50.8/61.2 mA`) were used (`46–65/56–88 = 2.00`), Raw Sum would be `4.25 -> 4.0` (`-0.100` weighted total, `3.775 -> 3.675`, still Rank 5 above `BU03` `3.650`).
  - `DW3xxx / QM33120W` (`B=0.75`): Scored on Ch5 `IDLE_PLL` (`18/16 mA` in `11–20 mA`); if Ch9 `IDLE_PLL` (`32/29 mA > 20 mA -> B=0.50`) were used, Raw Sum drops to `4.25 -> 4.0` (`-0.100` across all `DW3xxx` and `QM33120W`, leaving `DW3210` `#1` and `+0.400` ahead of `DW3220`).
  - `Sera NX040` (`D=0.50`): Peak `115/131 mA` falls in `100–180 mA = 0.50`; `C=0.50` uses `2.7 µA` Doze rather than `0.5 µA` HPD.

### 1.3 Court Diagonal & Package Geometry Math
- **5 Court Variants ($\sqrt{L^2 + W^2}$):**
  - Primary Indoor (`40.0 × 20.0 m`): $\sqrt{2000} = 44.721360\text{ m}$ (`44.721 m`, `44.72 m`) — verified in `summary.md` & `module.md`.
  - EUF Max (`44.0 × 22.0 m`): $\sqrt{2420} = 49.193496\text{ m}$ (`49.193 m`, `49.19 m`) — verified in `summary.md` & `module.md`.
  - EUF Min (`36.0 × 18.0 m`): $\sqrt{1620} = 40.249224\text{ m}$ (`40.249 m`, `40.25 m`) — verified (`40.249` in `module.md` line 27; both `40.249` and `40.25` in `summary.md` line 30).
  - UKU Min Ideal (`30.0 × 15.0 m`): $\sqrt{1125} = 33.541020\text{ m}$ (`33.541 m`, `33.54 m`) — verified in `summary.md` & `module.md`.
  - USAU Ultimate 4's (`53 × 25 yd` = `48.4632 × 22.8600 m`): $\sqrt{2871.26135424} = 53.584152\text{ m}$ (`53.584 m`, `53.58 m`) — verified in `summary.md` & `module.md`.
- **2D PCB Area & 3D Volume Reductions:**
  - `ISP3080-UX` (`12.0 × 12.0 × 1.5 mm`, `144.00 mm²`, `216.000 mm³`) vs `DWM3000` (`22.7 × 13.0 × 2.69 mm`, `295.10 mm²`, `793.819 mm³`): **Area `-51.20%`** (stated `51.2%` / `~51%`), **Volume `-72.79%`** (stated `~72%`).
  - `ISP3080-UX` vs `BU03` (`23.0 × 13.0 × 2.5 mm`, `299.00 mm²`, `747.500 mm³`): **Area `-51.84%`** (stated `51.8%` / `~51%`), **Volume `-71.10%`** (average of `72.79%` and `71.10%` is `71.95%`, matching `~72%`).
  - `Type 2AB` (`10.50 × 8.30 × 1.44 mm`, `87.15 mm²`, `125.496 mm³`): vs `DWM3000` **Area `-70.47%`, Volume `-84.19%`**; vs `BU03` **Area `-70.85%`, Volume `-83.21%`**.
  - `WLCSP52` (`3.10 × 3.50 × 0.56 mm`, `10.85 mm²`, `6.076 mm³`) vs `QFN40` (`5.00 × 5.00 × 0.75 mm`, `25.00 mm²`, `18.750 mm³`): **Area `-56.60%`, Volume `-67.59%`**.
  - Secondary checks: IC die footprint range `10.85–36 mm²` (`3.10×3.50 = 10.85`, `6.00×6.00 = 36.00`), `7000°/s / 360 = 19.44 Hz`, `50 µA / 260 nA = 192×`.

### 1.4 Adversarial Sensitivity & Weight-Perturbation Stress Tests
- **Category 1 (Modules) Targeted Stress Tests:**
  - Baseline (`20/20/15/15/10/10/10`): `#1 DWM3000 (4.6000)`, `#2 ISP3080 (4.4500)`, `#6 BU03 (3.6500)`, margin **`+0.9500 (+19.00%)`**.
  - Power boosted `30%` / `40%`: `#1 DWM3000 (4.5625 / 4.5500)`, `#2 ISP3080 (4.4750)`, `BU03` drops to `#7 / #8`, margin **`+1.0000 (+20.00%)` / `+1.0750 (+21.50%)`**.
  - Range boosted `30%` / `40%`: `#1 DWM3000 (4.5625 / 4.5500)`, `#2 ISP3080 (4.4750)`, `BU03` drops to `#8 / #10`, margin **`+1.0000 (+20.00%)` / `+1.0750 (+21.50%)`**.
  - Equal weights (`1/7` each): `#1 DWM3000 (4.5714)`, `#2 ISP3080 (4.4286)`, `#6 BU03 (3.7143)`, margin **`+0.8571 (+17.14%)`**.
  - Conservative `DWM3000` RF Range `= 4.0` (omitting `DW3110` cross-ref): **`#1 DWM3000 (4.5000)`** still beats `#2 ISP3080 (4.4500)` and `#6 BU03 (3.6500)` by **`+0.8500 (+17.00%)`**.
  - Harsh `DWM3000` RF Range `= 3.5` or `3.0`, or `Range=4.0 + Range Weight 30%`, or Miniaturization (`Size=25%`): `#1 ISP3080` (`4.4500–4.5625`), `#2 DWM3000` (`4.3000–4.5000`), `#6–#8 BU03`, margin **`+0.8000 (+16.00%)` to `+0.9125 (+18.25%)`**.
- **Category 2 (Bare ICs) Targeted Stress Tests:**
  - Baseline (`20/20/15/15/15/10/5`): `#1 DW3210 (4.4250)`, `#2 QM33110W (4.2500)`, `#5 DW3220 (4.0250)`, margin **`+0.4000 (+8.00%)`**.
  - Power boosted `30%`, RF Link boosted `30%` / `40%`, Standards/PDoA boosted `30%`, Lifecycle halved to `5%`, Equal weights (`1/7`), `QM33110W` Package `= 3.5`, Ch9 `IDLE_PLL=32 mA`, Cohort 1 Continuous (`Power=4.0`): **`DW3210` remains `#1` in ALL 10 scenarios**, `DW3220` ranks `#4–#5`, and `#1 - DW3220` margin ranges from **`+0.2625 (+5.25%)`** (when halving Lifecycle weight to `5%`) up to **`+0.5000 (+10.00%)`** (`RF=40%` or Equal Weights).
- **Exhaustive Simplex Grid Search (`20,664` weight vectors, all 7 weights $\in [5\%, 35\%]$ in `5%` steps summing to `100%`):**
  - **Cat. 1 Winners:** `DWM3000` wins **`15,987 / 20,664` (`77.37%`)**, `ISP3080-UX` wins **`4,677 / 20,664` (`22.63%`)**. **`BU03` ranks #1 in `0 / 20,664` (`0%`)** (rank range `#3–#11`, min `#1 - BU03` margin = **`+0.4750` / `+9.50%`**).
  - **Cat. 2 Winners:** `DW3210` wins **`13,273 / 20,664` (`64.23%`)**, `QM33110W` wins **`5,211 / 20,664` (`25.22%`)**, `QM33120W` wins **`2,180 / 20,664` (`10.55%`)**. **`DW3220` ranks #1 in `0 / 20,664` (`0%`)** (rank range `#2–#9`, min `#1 - DW3220` margin = **`+0.0500` / `+1.00%`**).
- **Criterion-by-Criterion Pareto Dominance Check:**
  - `DWM3000 - BU03` diffs = `[+1.5, +1.5, +0.5, +0.5, 0.0, +0.5, +1.5]` — **`DWM3000` strictly Pareto-dominates `BU03`** (`>=` on all 7 criteria, strictly `>` on 6 of 7).

---

## 2. Logic Chain

1. **Exact Decimal & Schema Integrity:** From Obs. 1.1, every one of the 6 CSV files in `Decision Matrix/` satisfies strict 7-criterion `100%` weighting, `0.5`-increment scoring, monotonic rank ordering, exact `Decimal` weighted totals, and 1-decimal `%` conversion. Both UWB Markdown documents have 100% cell-by-cell parity with their CSVs and `uwb hardware selection summary.md`.
2. **Power Normalization Integrity:** From Obs. 1.2, every `A + B + C + D` sum and conservative `ROUND_FLOOR` to `0.5` in the 12 Module and 6 IC audit rows matches both the Markdown tables and CSV `Power Efficiency` columns across all 24 candidates (`14 + 10`), and Ch5/Ch9 boundary sensitivities (`Type 2AB`, `DWM3001C`, `DW3xxx`) do not affect either winner or baseline conclusions.
3. **Court & Package Geometry Accuracy:** From Obs. 1.3, all 5 court diagonals (`44.721 m`, `49.193 m`, `40.249 m`, `33.541 m`, `53.584 m`), `ISP3080-UX` area reductions (`51.2%`, `51.8%`), `~72%` 3D volume claim (`72.79%` vs `DWM3000`, `71.10%` vs `BU03`), `10.85–36 mm²` die area bounds, and secondary unit conversions (`19.44 Hz`, `192×`) are exact.
4. **Conclusion Robustness:** From Obs. 1.4, because `DWM3000` strictly Pareto-dominates `BU03` (`>= 0` on all 7 criteria, `> 0` on 6), **no non-negative weight vector can ever rank `BU03` above `DWM3000`**. Across all 20,664 plausible weightings and all conservative/harsh sensitivity scenarios (including downgrading `DWM3000` Range to `4.0`/`3.5`/`3.0`), `DWM3000` or `ISP3080-UX` always wins Category 1 (`+9.50%` to `+21.50%` margin over `BU03`) and `DW3210`, `QM33110W`, or `QM33120W` always wins Category 2 (`+1.00%` to `+10.00%` margin over `DW3220`).

---

## 3. Caveats

1. **Ch5 vs. Ch9 Power Boundary Sensitivity:** `Type 2AB` (`41.9/51.6 mA` Ch5 vs. `50.8/61.2 mA` Ch9) and `DW3xxx/QM33120W` (`18/16 mA` Ch5 `IDLE_PLL` vs. `32/29 mA` Ch9 `IDLE_PLL`) are scored on their better Ch5 figures; scoring Ch9 reduces each by `0.5` Power points (`-0.100` Weighted Total) without altering rankings or conclusions.
2. **`DWM3000` RF Range (`4.5`) Cross-Reference Sensitivity:** `DWM3000`'s `4.5` RF Range score incorporates its `DW3110` silicon link budget (`-100.0 dBm` @ `850 kbps`); if strictly penalized to `3.5` or `3.0` for module-datasheet omission (`4.0` remains `#1 DWM3000`), `ISP3080-UX` takes `#1` (`4.450`) and `DWM3000` moves to `#2`, still beating `BU03` by `+16.0%`.
3. **Scope Boundary:** This challenge verified quantitative arithmetic, schema, geometry, and weighting sensitivity; raw PDF primary-datasheet provenance was outside this agent's test script scope.

---

## 4. Conclusion

**`CONFIRM`** — All quantitative calculations, schema rules, Markdown/CSV parity, `A + B + C + D` power sub-scores, court diagonals, and package area/volume reductions across the 5 UWB deliverables and 6 Decision Matrix CSVs are verified exact. Both baseline verdicts ("better options exist beyond `Ai-Thinker BU03` and `Qorvo DW3220`") and the recommended winners (`DWM3000`/`ISP3080-UX` and `DW3210`/`QM33110W`) are mathematically robust across `100%` of the 20,664 tested plausible weightings and all conservative sensitivity stress tests.

---

## 5. Verification Method

Run the standalone verification script independently:
```bash
python3 "/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_challenger_m2_1/empirical_challenge.py"
```
- **Expected Result:** Exit code `0`, `Test 1`, `Test 1B`, `Test 2`, and `Test 3` all print `PASS`, and final line prints `OVERALL VERDICT: CONFIRM`.
- **Files Inspected:** All 6 `.csv` files and 3 UWB `.md` files in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/`.
- **Invalidation Conditions:** Any future edit to weights, scores, `A+B+C+D` sub-scores, or geometry claims in `Decision Matrix/` requires re-running `empirical_challenge.py`.
