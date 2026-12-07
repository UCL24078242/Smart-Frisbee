# Hardware Integration & Format Consistency Audit (`teamwork_explorer_m2_3`)

**Core Findings:** All 10 project hardware integration constraints (`GPIO 22/19`, `HSPI 14/12/13`, `UART 32/7`, `AP2112 600 mA`, `HPL402323-2C`, `MCP73831`, `3rd Year Project PCB 15.05 × 15.85 mm`, `175 g ± 10 g`, `7000°/s`, `10 mm` antenna keep-out) are 100% consistent across all 5 UWB deliverables and verified against primary workspace files (`esp32-pico-v3-02_datasheet_en.pdf`, `esp32_pico_imu_telemetry.ino`, `3rd Year Project PCB.kicad_pcb`, `Risk_Assessment_Complete_Draft_COP_Aligned.md`, `DWM3000_hestore.txt`, `DW3000_C3294486.txt`). Exact remediation text is provided below for Reviewer 2's integration polish items (`SPI_CSn` `GPIO 27` `10–100 kΩ` pull-up; `DWM3000` `38 MHz @ 1.8 V` / `DW3000` Table 19 `t10` `36 MHz` max / `20 MHz` CRC), `ISP3080` area vs. volume wording (`~51%` area / `~72%` volume), `uwb transceiver ic decision matrix.md` `A/B/C/D` legend & `Fig. 38` typo, and propagating `Makerfabs`/`U100` score updates (`50.5% -> 48.5%`, `38.0% -> 36.0%`) to `uwb module decision matrix.md:122` (confirmed zero impact on `uwb hardware selection summary.md` deltas/tables).

---

## 1. Observation

### 1.1 Files Audited & Primary Sources Checked
1. **All 5 Milestone M1 UWB Deliverables (`Decision Matrix/`):**
   - `uwb hardware selection summary.md` (76 lines)
   - `uwb module decision matrix.md` (144 lines)
   - `uwb module decision matrix.csv` (16 lines: header + 14 rows)
   - `uwb transceiver ic decision matrix.md` (133 lines)
   - `uwb transceiver ic decision matrix.csv` (12 lines: header + 10 rows)
2. **Baseline Workspace Decision Matrices (`Decision Matrix/`):**
   - `6dof imu decision matrix.{csv,md}`
   - `magnetometer decision matrix.{csv,md}`
   - `9dof imu decision matrix.{csv,md}`
   - `component decision matrix.{csv,md}`
3. **Primary Workspace & Cached Datasheet Ground Truth:**
   - `datasheets/esp32-pico-v3-02_datasheet_en.pdf` (pp. 18–24 Tables 5–9, p. 39 Tables 19–20)
   - `esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` (lines 1–48)
   - `PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb` (lines 281–1320, 2299–2307)
   - `datasheets/Selected/TDK_DS_000577_ICM_45686.pdf` (p. 20) & `MMC5983MA_Datasheet.pdf` (p. 2)
   - `Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md` (lines 43, 177, 192, 198, 206)
   - `/tmp/uwb_datasheets_r2/DWM3000_hestore.txt` (Table 1 p. 6 line 344; §6.1 p. 19 line 1165; Fig. 11 p. 20 lines 1216–1221; §6.3 p. 20 lines 1251–1255)
   - `/tmp/uwb_datasheets_r2/BU03_V1.1.1.txt` (Table 5 lines 257, 337–344)
   - `/tmp/uwb_m1_2_r2/DW3000_C3294486.txt` (Table 19 p. 25 lines 1262–1277; §4.9.5 p. 28 lines 1447–1451; Figs. 37–38 pp. 48–49 lines 137–138)

### 1.2 Direct Observations on Reviewer 2's Integration Polish Items
1. **`SPI_CSn` (`GPIO 27`) Pull-Up vs. `GPIO 12 (MTDI)` Boot-Strapping:**
   - `datasheets/esp32-pico-v3-02_datasheet_en.pdf` Table 8 (p. 23): `MTDI` (`GPIO 12`) defaults to `Pull-down` (`0`), selecting `3.3 V VDD_SDIO`. If driven high during reset (`tH = 1 ms` after `CHIP_PU`), `VDD_SDIO` switches to `1.8 V`, breaking the `3.3 V` in-package flash (and `GPIO 7` is also in the `VDD_SDIO` domain per Table 7 Note 2).
   - `DWM3000_hestore.txt` §6.3 (lines 1253–1255) & `DW3000_C3294486.txt` §4.9.5 (lines 1449–1451): *"All of the GPIO pins have a software controllable internal pull down resistor except for SPICSn, which has a pull up... The value of the internal resistors can vary with the VDD1 supply voltage over a range from 10 kΩ (VDD1 is 1.8V) to 30 kΩ (VDD1 is 3.6V)."*
   - Because that internal `SPICSn` pull-up is **software-controllable** (and weak `~30 kΩ` at `3.3 V` or disabled during POR/brownout transients), a floating `GPIO 27` (`SPI_CSn`) during `ESP32` reset/brownout can drift low, causing `DWM3000`/`DW3000` to de-assert Hi-Z and drive `SPIMISO` (`GPIO 12 MTDI`).
   - Current text in `Decision Matrix/uwb hardware selection summary.md:62`:
     ``| `A2` | `GPIO 27` | `SPI_CSn` | Dedicated chip-select; leaves `GPIO 15` (`MTDO`) untouched |``
2. **`DWM3000` / `DW3000` SPI Clock Rating (`38 MHz @ 1.8 V` vs. `36 MHz` / `20 MHz` CRC):**
   - `DWM3000_hestore.txt` Table 1 (`p. 6`, line 344): `t10 | Max: 38 MHz | SPI CLK Fmax @1.8 V VDD1, 25C, SPI mode 0.` (Does not state `20 MHz` CRC mode.)
   - `DW3000_C3294486.txt` §4.9 (p. 24, line 1195): `operate at SPI clock frequencies up to 36MHz.`; Table 19 (p. 25, lines 1275–1277): `t10 | Max: 36 MHz | SPICLK SPI mode 0` with `1Note: SPICLK frequency in CRC mode is 20MHz.`
   - Current deliverable lines:
     - `uwb hardware selection summary.md:59`: ``| `SCK` | `GPIO 14` | `SPI_CLK` (`HSPI`) | Supports up to `38 MHz` (`20 MHz` if SPI CRC enabled) |``
     - `uwb module decision matrix.md:93`: `...and 4-wire SPI up to 38 MHz,`
     - `uwb module decision matrix.md:130`: ``| **Qorvo DWM3000** | ... | `2.5–3.6 V`<br>SPI (`≤38 MHz`) | ...``
     - *(Note: `uwb transceiver ic decision matrix.md:80, 123, 125, 127, 128` already says `36–38 MHz` / `≤36–38 MHz (20 MHz CRC)`.)*

### 1.3 Direct Observations on ALL Integration Claims Across All 5 Deliverables
| Integration Claim | Ground-Truth Source | Checked Across All 5 UWB Deliverables | Status |
| :--- | :--- | :--- | :---: |
| **`GPIO 22/19` (`Wire1` / `STEMMA QT`)** | `esp32_pico_imu_telemetry.ino:46-48` (`I2C_SDA_PIN 22`, `I2C_SCL_PIN 19`, `400000`) | `summary.md:4, 55`; `module md:4, 33, 95`; `ic md:4` | **100% Consistent** |
| **`HSPI 14/12/13` + `CS 27/IRQ 26/RST 25/WAKE 32`** | `esp32-pico-v3-02` DS pp. 18–23 (`MTMS/IO14`, `MTDI/IO12`, `MTCK/IO13`, `IO27/26/25/32`, Table 8 `MTDI` PD `0`); `DWM3000` Fig. 11 & `BU03` Table 5 (`100 kΩ` PD on `IRQ`) | `summary.md:59-66`; `module md:33, 95`; `ic md:32` *(pending `CSn` pull-up polish at `summary.md:62`)* | **Consistent (Polish Needed)** |
| **`UART 32/7`** | `esp32-pico-v3-02` DS Table 7 p. 22 (Pin 32: `GPIO7, can be used freely`) | `module md:33`; `summary.md:65-66` | **100% Consistent** |
| **`AP2112 600 mA` LDO** | `explorer_m1_3/handoff.md:37`; `ESP32-PICO` DS Tables 19–20 p. 39 (`205–370 mA` Wi-Fi TX, `20–68 mA` Modem-sleep); `ICM-45686` `420 µA` (p. 20); `MMC5983MA` `450 µA` (p. 2, scales w/ ODR) | `summary.md:4, 68-70`; `module md:4, 19, 32, 69, 112, 121`; `ic md:4, 29` | **100% Consistent** |
| **`HPL402323-2C` LiPo + `MCP73831` (`4.20 V`, `≤1C / 250–400 mA`)** | `Risk_Assessment_Complete_Draft_COP_Aligned.md:192, 198, 206` | `summary.md:4, 70, 74`; `module md:4, 32`; `ic md:4, 29` | **100% Consistent** |
| **`3rd Year Project PCB` (`15.05 × 15.85 mm`)** | `3rd Year Project PCB.kicad_pcb:2300-2301` (`124.325 - 109.275 = 15.05 mm`, `69.3 - 53.45 = 15.85 mm`), `ICM-45686` + `MMC5983MA` | `summary.md:4, 55, 74`; `module md:4, 33`; `ic md:4` | **100% Consistent** |
| **`175 g ± 10 g` disc cap** | `Risk_Assessment_Complete_Draft_COP_Aligned.md:177` | `summary.md:73`; `module md:5, 35, 122`; `ic md:5, 35` | **100% Consistent** |
| **`7000°/s` (`19.44 Hz`) spin** | `Risk_Assessment_Complete_Draft_COP_Aligned.md:43`; `esp32_pico_imu_telemetry.ino:26`; `6dof/9dof/mag/component md:5` | `summary.md:16, 73, 75`; `module md:5, 31, 35`; `ic md:5, 17, 78` | **100% Consistent** |
| **`10 mm` antenna keep-out** | `DWM3000_hestore.txt:1165` (§6.1 Fig. 10 p. 19: `'d' should ideally be 10 mm`; §5 pp. 16–18) | `summary.md:75` (`DWM3000 Rev B §5–6, pp. 16–19`) | **100% Consistent** |

### 1.4 Direct Observations on Formatting Parity & `Makerfabs`/`U100` Score Propagation
1. **CSV Parity (`6dof imu decision matrix.csv`, `magnetometer decision matrix.csv` vs. UWB CSVs):**
   - Verified via Python script: all 6 CSVs in `Decision Matrix/` have 7 criteria columns formatted with `(<int>%)` summing to `100%`, `1`-decimal criterion scores (`0.5` step), unpadded exact `Weighted Total (out of 5.0)`, and `1`-decimal `%` `Final Score (%)`. All 14 Module rows and 10 IC rows pass exact weighted sum checks.
2. **Markdown Parity (`6dof imu` / `magnetometer` MDs vs. UWB MDs):**
   - Title + 5-field metadata block, `## 1. Executive Summary & Top 2 Selection`, `## 2. Evaluation Criteria & Weighting Rationale` (`**TOTAL** | **100%**`), `## 3. Weighted Decision Matrix Table` (`[XX%]`, 3-decimal `Weighted Total`, 1-decimal `%`), `## 4. In-Depth Comparative Analysis`, `## 5. Component Specifications, Datasheets & Purchase Links`.
   - **Formatting/Content Gaps Found:**
     - `uwb transceiver ic decision matrix.md:57-68` lacks the `A/B/C/D` numeric cutoff threshold legend present in `uwb module decision matrix.md:66-70`.
     - `uwb transceiver ic decision matrix.md:76` cites `Fig. 37, p. 48` (WLCSP) instead of `Fig. 38, p. 49` (QFN).
     - `uwb module decision matrix.md:101` (`~72% smaller footprint`) and `uwb hardware selection summary.md:46` (`Cuts UWB area by 67%`) disagree with each other and with exact geometry (`144.0 mm²` vs `295.1 mm²` `DWM3000` / `299.0 mm²` `BU03` = **`51.20%`–`51.84%` area reduction**; `216.0 mm³` vs `793.8 mm³` / `747.5 mm³` = **`72.79%`–`71.10%` volume reduction**).
     - `uwb module decision matrix.md:131-143` and `uwb transceiver ic decision matrix.md:123-132` use bare domain purchase URLs (`https://www.digikey.com`, `https://www.mouser.com`) on several rows whereas `6dof`/`magnetometer` MDs use direct product links (minor/optional).
3. **`Makerfabs` / `U100` Score Update Propagation Check:**
   - Grep across all 5 files for `Makerfabs`, `M5Stack`, `U100`, `2.525`, `1.900`, `50.5%`, `38.0%`:
     - **`uwb hardware selection summary.md`:** **0 matches** — `Makerfabs` and `U100` do not appear in any table, score, or delta in `uwb hardware selection summary.md`. All baseline comparisons (`BU03` Rank 6 / 14 `3.650 / 73.0%`; `DW3220` Rank 5 / 10 `4.025 / 80.5%`) and deltas (`+0.950 / +19.0%`, `+0.800 / +16.0%`, `+0.400 / +8.0%`, `+0.225 / +4.5%`) are **100% unaffected**.
     - **`uwb module decision matrix.md:122`:** **MATCH FOUND** — line 122 states `Makerfabs ESP32 UWB DW3000 (Rank 13 — 50.5%), M5Stack Unit UWB (Rank 14 — 38.0%)`. When `uwb module decision matrix.{csv,md}` updates `Makerfabs` (`2.5 -> 2.0` -> `2.425 / 48.5%`) and `U100` (`1.5 -> 1.0` -> `1.800 / 36.0%`), **`uwb module decision matrix.md:122` MUST also be updated to `48.5%` and `36.0%`**.

---

## 2. Logic Chain

1. **Integration Polish Remediation (`summary.md` & `module md`):** Because `DWM3000`/`DW3000` `SPICSn` internal pull-up (`10–30 kΩ`) is software-controllable and `GPIO 27` tri-states during `ESP32-PICO-V3-02` reset, an external `10–100 kΩ` pull-up to `3.3 V` on `GPIO 27` (`SPI_CSn`) prevents `DWM3000` `SPIMISO` from exiting Hi-Z and pulling `GPIO 12 (MTDI)` high (which would switch `VDD_SDIO` to `1.8 V`). Similarly, qualifying `38 MHz` with `@ 1.8 V VDD1, 25°C` (`DWM3000` Table 1 `t10`) and `DW3000 DS v1.1` Table 19 `t10` (`36 MHz` max / `20 MHz` CRC) prevents `3.3 V` host clock over-specification.
2. **Project Constraint Consistency:** Cross-checking every pin, regulator, battery, PCB dimension, disc mass, spin rate, and keep-out parameter directly against local workspace files confirms 100% factual alignment across all 5 UWB deliverables once the two polish notes above are applied.
3. **Formatting Parity & Score Propagation:** All CSV/MD structural conventions match `6dof imu` and `magnetometer` baselines except the missing `A/B/C/D` legend in `uwb transceiver ic decision matrix.md`, the `Fig. 37 -> Fig. 38` typo, and the `ISP3080` `51% area / 72% volume` mismatch. Propagating `Makerfabs` (`48.5%`) and `U100` (`36.0%`) only touches `uwb module decision matrix.{csv,md}` (including `md:122`) and leaves `uwb hardware selection summary.md` completely intact.

---

## 3. Caveats

- Read-only audit: no files in `Decision Matrix/` were modified.
- `uwb module decision matrix.md:131-143` and `uwb transceiver ic decision matrix.md:123-132` bare distributor domain URLs (`digikey.com`/`mouser.com`) were noted for optional polish; full part URLs were not re-queried live during this pass.

---

## 4. Conclusion — Exact Remediation Snippets for Iteration 2 Worker

Apply the following verified `before → after` edits (in addition to Reviewer 2's `Makerfabs`/`U100` sub-score fixes in `uwb module decision matrix.{csv,md}`):

1. **`Decision Matrix/uwb hardware selection summary.md:59, 62` (§4.1):**
   - **Line 59 (`SCK`):**
     - *Before:* ``| `SCK` | `GPIO 14` | `SPI_CLK` (`HSPI`) | Supports up to `38 MHz` (`20 MHz` if SPI CRC enabled) |``
     - *After:* ``| `SCK` | `GPIO 14` | `SPI_CLK` (`HSPI`) | Supports up to `38 MHz` (`@ 1.8 V VDD1, 25°C`, `DWM3000` Table 1 `t10`; `DW3000 DS v1.1` Table 19 `t10` specifies `36 MHz` max / `20 MHz` in SPI CRC mode) |``
   - **Line 62 (`A2 / SPI_CSn`):**
     - *Before:* ``| `A2` | `GPIO 27` | `SPI_CSn` | Dedicated chip-select; leaves `GPIO 15` (`MTDO`) untouched |``
     - *After:* ``| `A2` | `GPIO 27` | `SPI_CSn` | Dedicated chip-select; add **`10–100 kΩ` external pull-up to `3.3 V`** so `CSn` cannot float low during `ESP32` reset/brownout and pull `MISO` (`GPIO 12 MTDI`) out of Hi-Z; leaves `GPIO 15` (`MTDO`) untouched |``
2. **`Decision Matrix/uwb module decision matrix.md:93, 130` (`DWM3000` SPI clock):**
   - **Line 93:** `4-wire SPI up to 38 MHz` → `4-wire SPI up to 38 MHz (@ 1.8 V VDD1, 25°C per DWM3000 Rev B Table 1; DW3000 DS v1.1 Table 19 t10 specifies 36 MHz max / 20 MHz CRC)`
   - **Line 130:** ``SPI (`≤38 MHz`)`` → ``SPI (`≤38 MHz @ 1.8 V`; `DW3000` T19 `36 MHz` max / `20 MHz` CRC)``
3. **`Decision Matrix/uwb hardware selection summary.md:46` & `Decision Matrix/uwb module decision matrix.md:101` (`ISP3080` area vs. volume):**
   - **`summary.md:46`:** `Cuts UWB area by 67% (12×12×1.5 mm)` → `~51% smaller PCB area (~72% smaller volume, 12×12×1.5 mm)`
   - **`module md:101`:** `(~72% smaller footprint than BU03/DWM3000)` → `(~51% smaller PCB area / ~72% smaller volume than BU03/DWM3000)`
4. **`Decision Matrix/uwb module decision matrix.md:122` (`Makerfabs` / `U100` narrative score propagation):**
   - **Line 122:** `(Rank 13 — 50.5%), M5Stack Unit UWB (Rank 14 — 38.0%)` → `(Rank 13 — 48.5%), M5Stack Unit UWB (Rank 14 — 36.0%)`
5. **`Decision Matrix/uwb transceiver ic decision matrix.md:59, 76` (Legend & Fig. 38):**
   - **Above line 61:** Add the `A/B/C/D` sub-score numeric cutoff legend matching `uwb module decision matrix.md:66-70` (adapted for Cohort 1 + Cohort 2 bare-IC thresholds).
   - **Line 76:** `DW3000 DS v1.1 Fig. 37, p. 48` → `DW3000 DS v1.1 Fig. 38, p. 49`.

---

## 5. Verification Method

1. **Re-verify `DWM3000` & `DW3000` SPI and `SPICSn` datasheet text:**
   ```bash
   sed -n '332,345p;1251,1256p' /tmp/uwb_datasheets_r2/DWM3000_hestore.txt
   sed -n '1262,1278p;1447,1452p' /tmp/uwb_m1_2_r2/DW3000_C3294486.txt
   ```
2. **Re-verify `ESP32-PICO-V3-02` strapping & `GPIO 7` Table 7:**
   `pdftotext -f 21 -l 24 -layout "datasheets/esp32-pico-v3-02_datasheet_en.pdf" -`
3. **Re-verify CSV arithmetic & parity after Worker edits:**
   `python3 ".agents/teamwork/teamwork_reviewer_m1_2/verify_audit.py"`
4. **Invalidation Conditions:** Any change to `Makerfabs`/`U100` scoring weights or changes to `uwb hardware selection summary.md` Section 1–3 tables requires re-running grep parity checks across all 5 files.
