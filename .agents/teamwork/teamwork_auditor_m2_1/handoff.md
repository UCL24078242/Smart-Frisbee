# Forensic Audit Report — Milestone M1 Iteration 2 Step (e) (`teamwork_auditor_m2_1`)

**Work Product:** `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` (`uwb module decision matrix.csv`, `uwb module decision matrix.md`, `uwb transceiver ic decision matrix.csv`, `uwb transceiver ic decision matrix.md`, `uwb hardware selection summary.md`)  
**Profile:** General Project (`Integrity mode: demo` per `.agents/teamwork/ORIGINAL_REQUEST.md:8`)  
**Verdict:** **`CLEAN`**

---

## Phase Results Summary

| Forensic Check | Verdict | Summary |
| :--- | :---: | :--- |
| **1. No Copied Third-Party Rankings / Comparisons Without Primary Verification** | **PASS** | Original 7-criterion rubrics aligned with pre-existing `Oct 23` matrices; all specs and court dimensions independently verified against primary vendor PDFs/PNGs, live vendor docs, or explicitly flagged indexed primary extracts. |
| **2. No Silent Estimation or Extrapolation** | **PASS** | All 24 scored candidates (14 modules/breakouts + 10 bare ICs/SoCs), all 18 `A+B+C+D` power audit rows, and all 7 NDA exclusions obey strict zero-extrapolation rules with explicit `Unavailable` / `T.B.D.` / `(indexed DS70005450A)` markers. |
| **3. Genuine Search Beyond Baselines** | **PASS** | Both baselines (`Ai-Thinker BU03` Rank 6 / `73.0%` and `Qorvo DW3220` Rank 5 / `80.5%`) are fairly evaluated alongside 13 module/breakout alternatives and 9 bare-IC/SoC alternatives (+ 7 NDA exclusions); conclusions are mathematically and empirically backed. |
| **4. Arithmetic, Parity, Geometry & Anti-Tampering Forensics** | **PASS** | `100%` weight sums, exact Weighted Totals & Final Scores, 100% MD↔CSV parity, 18/18 `A+B+C+D` sums & conservative `0.5`-floor rounding, 5/5 court diagonals, `ISP3080` geometry math, and untouched `2026-10-23` timestamps on all 8 pre-existing matrices. |

---

## 1. Observation

### 1.1 Anti-Tampering & Workspace Integrity Check
Executed `ls -la --full-time "Decision Matrix/"` and `find . -maxdepth 3 -not -path './.agents/*' -printf '%TY-%Tm-%Td %TH:%TM:%TS %p\n' | sort`:
- **8 Pre-existing `Decision Matrix/` files untouched (`2026-10-23` mtimes intact):**
  - `component decision matrix.{csv,md}` (`2026-10-23 12:07:46 / 12:08:20 +0100`)
  - `magnetometer decision matrix.{csv,md}` (`2026-10-23 12:18:20 +0100`)
  - `6dof imu decision matrix.{csv,md}` (`2026-10-23 12:19:05 / 12:19:06 +0100`)
  - `9dof imu decision matrix.{csv,md}` (`2026-10-23 12:20:37 +0100`)
- **All other pre-existing workspace files untouched:** Latest non-`.agents` project file prior to the Initial Request (`2026-11-21T11:04:12Z`) is `./prototype_thomas_code/prototype_thomas_code.ino` (`2026-11-21 10:34:44`). Only the 5 target UWB deliverables in `./Decision Matrix/` carry post-request timestamps (`2026-11-21 14:42:02` to `14:43:26 +0000`).

### 1.2 Independent Arithmetic, MD↔CSV Parity, `A+B+C+D` & Geometry Verification
Executed independent Python checks directly against the 5 deliverables:
- **Category 1 (`uwb module decision matrix.csv` & `.md`):**
  - Weights: `[20, 20, 15, 15, 10, 10, 10]` -> Sum = `100%`.
  - All 14 rows exact match between Python calculation, CSV, and `.md` Section 3 (`DWM3000` `4.600 / 92.0%`, `ISP3080-UX` `4.450 / 89.0%`, `DWM3001C` `4.075 / 81.5%`, `RYUW122` `3.950 / 79.0%`, `Type 2AB` `3.775 / 75.5%`, `BU03 (Baseline)` `3.650 / 73.0%`, `MikroE UWB 2 Click` `3.600 / 72.0%`, `Sera NX040` `3.550 / 71.0%`, `DWM3000EVB` `3.425 / 68.5%`, `MS01SF1` `3.400 / 68.0%`, `BU04` `3.075 / 61.5%`, `DWM1000` `2.975 / 59.5%`, `Makerfabs` `2.425 / 48.5%`, `M5Stack U100` `1.800 / 36.0%`), strictly descending.
  - All 12 `A+B+C+D` Power Audit rows (`md:74-85`) sum accurately and round conservatively down to `0.5` steps, matching CSV `Power Efficiency`.
- **Category 2 (`uwb transceiver ic decision matrix.csv` & `.md`):**
  - Weights: `[20, 20, 15, 15, 15, 10, 5]` -> Sum = `100%`.
  - All 10 rows exact match between Python calculation, CSV, and `.md` Section 3 (`DW3210` `4.425 / 88.5%`, `QM33110W` `4.250 / 85.0%`, `DW3110` `4.200 / 84.0%`, `QM33120W` `4.150 / 83.0%`, `DW3220 (Baseline)` `4.025 / 80.5%`, `DW3120` `3.850 / 77.0%`, `SR1020` `3.375 / 67.5%`, `ATA8352` `3.250 / 65.0%`, `QM35825` `2.950 / 59.0%`, `DW1000` `2.925 / 58.5%`), strictly descending.
  - All 6 `A+B+C+D` Power Audit rows (`md:68-73`) sum accurately and round conservatively down to `0.5` steps, matching CSV `Power Efficiency`.
- **Court Diagonals ($\sqrt{L^2+W^2}$):**
  - `40.0 × 20.0 m`: `44.721360 m` (`44.721 m` / `44.72 m`) — exact.
  - `44.0 × 22.0 m`: `49.193496 m` (`49.193 m` / `49.19 m`) — exact.
  - `36.0 × 18.0 m`: `40.249224 m` (`40.249 m` / `40.25 m`) — exact.
  - `30.0 × 15.0 m`: `33.541020 m` (`33.541 m` / `33.54 m`) — exact.
  - `53 × 25 yd` (`48.4632 × 22.8600 m`): `53.584152 m` (`53.584 m` / `53.58 m`) — exact.
- **Package Geometry (`ISP3080-UX` `12×12×1.5 mm`):**
  - 2D area reduction: `51.20%` vs `DWM3000` (`22.7×13.0 mm`), `51.84%` vs `BU03` (`23.0×13.0 mm`) — matches `~51%` / `[51.2% vs DWM3000, 51.8% vs BU03]`.
  - 3D volume reduction: `72.79%` vs `DWM3000` (`22.7×13.0×2.69 mm`), `71.10%` vs `BU03` (`23.0×13.0×2.5 mm`) — matches `~72%`.

### 1.3 Direct Primary-Source & Zero-Extrapolation Audit (Phase 1 — Observe All)
Cross-checked directly against `/tmp/uwb_datasheets_r2/`, `/tmp/uwb_m1_2_r2/`, rendered PNG schematics/drawings, live fetched vendor pages (`insightsip.com`, `needcode.io`, `docs.m5stack.com`, `makerfabs.com`, `wiki.makerfabs.com`), `search_web` grounding (`QM33110W`, `DWM3001C`, `ISP3080`, `ATA8352 DS70005450A`, NDA exclusions), and local workspace files (`datasheets/`, `esp32_pico_imu_telemetry/`, `PCB/`, `Risk Assessment/`, `Literature_Review/`):
1. **Cached Primary PDFs & Rendered PNGs Verified:**
   - `BU03_V1.1.1.txt`, `BU03_Power_Report.txt`, `BU03_p12-12.png`, `BU03_p12-13.png`: Confirmed `23.0×13.0×2.5 mm`, Keysight `N6705C` (`2024-07-23`) frame-averaged TX `16.25–26.43 mA` / RX `44.14–53.97 mA`, `142 nA` (`0.1421 µA`) sleep, `176 mA` startup spike, `RF2` terminated `49.9 Ω` (`R1`) to GND (no hardware PDoA), Ch9 S11 `-9.3593 dB` (`SWR 2.0323` @ `8.00 GHz`) and `-6.3522 dB` (`SWR 2.8556` @ `8.25 GHz`), and `Unavailable` TX dBm / RX sens / IDLE / range / mass.
   - `DWM3000_hestore.txt`, `DWM3000_p21-21.png`, `DWM3000_p22-22.png`: Confirmed `Rev B`, `t10 = 38 MHz @ 1.8 V VDD1, 25°C`, Table 5 (`40/45 mA` TX, `50/55 mA` RX, `12/20 mA` IDLE, `6 mA` INIT, `260 nA` Deep Sleep, `850 nA` Sleep), `-41.3 dBm/MHz` EIRP, `10 mm` keep-out, optional `100 kΩ` pull-down on `IRQ`, `SPICSn` `30 kΩ` internal pull-up, and CAD `22.7±0.2 × 13±0.2 × 2.69±0.2 mm`. Module RX sensitivity and meter range are explicitly marked `Unavailable in module DS` (with `DW3110` silicon RF link transparently cross-referenced).
   - `Type2AB.txt` (`SP-2AB-828_H`): Confirmed `10.50×8.30×1.44 mm`, `0.31 g`, `41.9/50.8 mA` TX, `51.6/61.2 mA` RX, `8.4 mA` IDLE, `850 kbps T.B.D.`, `6.8 Mbps` `-89/-88.5 dBm`, range `Unavailable`.
   - `RYUW122.txt` + `RYUW122_p9-09.png`: Confirmed `16.7×13.0×2.2 mm`, `1 g`, `100 m`, `-100 dBm`, `-32 dBm`, `86/81/8 mA`, `2 µA`, `50 ms` Anchor-to-Tag response (`≤ 20 Hz`).
   - `Sera_NX040_DS.txt`: Confirmed `20.3×22.3×2.15 mm` (`453-00175`), `-41.3 dBm/MHz`, `-92/-96 dBm`, `115 mA` TX / `131 mA` RX peak, `4.0/5.1 mA` SR040, `500 nA` HPD / `2.7 µA` Doze, `>150 mA` Responder supply, `53.5×10.5 mm` keep-out, range `Unavailable`.
   - `MS01SF1.txt` + `MS01SF1_p7-08.png`: Confirmed `26.12×19.13×3.2 mm`, `-94 dBm`, `30–80 m`, `140 mA` TX / `55 mA` RX / `0.05 mA` (`50 µA`) deep sleep, `U3 DW3120` `RF2` terminated to GND (`C20+R1`), TX dBm & IDLE `Unavailable`.
   - `BU04_V1.0.2.txt`: Confirmed `35.5×33.5×3.4 mm`, `≥500 mA` supply, `Cohort 1 / System` `45.39/43.19 mA` Ch5 TX, `53.18/51.16 mA` Ch9 TX, `50.83/51.19 mA` Ch5 RX, `79.28/79 mA` Ch9 RX; IDLE/Sleep/dBm/Sensitivity/Range all `Unavailable in primary datasheet`.
   - `BU01_V1.0.txt`: Confirmed `DW1000`, `3.5–6.5 GHz` (no Ch9), `<1 mA` sleep, `23×13×2.9 mm`.
   - `DW3000_C3294486.txt` + `dw3000_pkg-49.png`: Confirmed `QFN40` `5.00×5.00×0.75 mm` (`Fig. 38, p. 49`), `14/16 mA` (Ch5) & `17/19 mA` (Ch9) 1-frame, `48/54/59/64 mA` cont. TX, `72/88 mA` cont. RX, `18/32 mA` `IDLE_PLL`, `260 nA` Deep Sleep, `-31 dBm/MHz` (`DW3110`) with `-2 dB` QFN & `~1 dB` TX / `~1.4 dB` RX PDoA switch deltas (Tables 8–9, 11 Footnote 1), `-100.0/-94.3 dBm`, `86–98 dB` link budget, Table 19 `t10 = 36 MHz` (`20 MHz` CRC).
   - `QM33120W_datasheet.txt`: Confirmed `40/52/50/62 mA` cont. TX, `68/82 mA` cont. RX, `16/29 mA` `IDLE_PLL`, `810 nA` Sleep, `210 nA` Deep Sleep, `-32 dBm/MHz`, `-100/-93 dBm`, `94 dB` LB, `32 MHz` SPI, `±12.5°` PDoA.
   - `QM35825_RevD.txt`: Confirmed `VDD5 1.2/1.8 V ONLY`, `154.6 mA` TX (`4.6+30+30+90`), `103.4 mA` 1RX (`4.5+4+85+9.9`), `164.0 mA` 2RX (`4.5+4+137+18.5`), `27.6 mA` `IDLE_PLL` (`1+2.6+24`), `19.6 mA` S0 (`1+1.6+17`), `39 µA` S3A, `2 µA` S4, `+6/+9 dBm`, `-103.5 dBm`, `104 dB` LB, `BGA74` `4.08×3.38×0.63 mm`, and `1-frame Unavailable`.
   - `SR1020_Rev1_1.txt`: Confirmed `0.12 mA/Mbps` TX, `0.39 mA/Mbps` RX, `250 µA` Idle, `920 nA` Deep Sleep, `-75 dBm/20 MHz`, `75 dB` LB, `4.00×4.00 mm` QFN28, `25 ns` (`40 MHz`) Table 14 vs `50 MHz` headline, and zero hardware ToF/ranging/timestamp features.
   - `ATA8352_DS0000*.txt`: Confirmed `1.25 V` core, `TFBGA-33`, `24 MHz` SPI with active-high `SPI-CE`, `11 dBm` typ, `4 cm` resolution, `48 MHz` XTAL, `6.2–8.3 GHz`; `15/30 mA avg`, `47 mA pk`, `250 µA READY`, `25 nA OFF`, `90.5 dB` LB verified via `search_web` against `microchip.com` `DS70005450` and transparently tagged `(indexed DS70005450A)` in both CSV and MD, with standalone RX sensitivity marked `Unavailable (DS gated)`.
2. **Live Web / Search Grounding Verified:**
   - `insightsip.com/uwb-and-aoa-bluetooth-modules/isp3080-ux/` + `search_web` confirmed `12×12×1.5 mm`, `QM33110 + nRF52833 + LIS2DE12`, `50 m` range, `-93 dBm`, `48/59 mA` TX, `72/88 mA` RX, `100 nA` deep sleep.
   - `needcode.io/dw3000-to-qm33-migration/` confirmed `PCN 26-0105` EOL / LTB `28 Feb 2027` for `DW3120` and `DW3220` (`DW3110` and `DW3210` remain `Production`).
   - `docs.m5stack.com/en/unit/uwb` confirmed `BU01` (`DW1000`), `STM32F103C8T6`, `48.0×24.0×8.0 mm`, `8.2 g`, `115200` UART, 1-tag cap; `U100` active/idle/sleep explicitly marked `Unavailable` (`C=0.25`) in CSV and MD.
   - `makerfabs.com` / `wiki.makerfabs.com` confirmed `ESP32-WROOM/WROVER + DW3000`; board active/idle/sleep explicitly marked `Unavailable` (`B=0.25, C=0.25`) in CSV and MD.
   - `QM33110W` (`-102.6 dBm`, `97.6 dB`, `210 nA`, `40/68 mA`), `DWM3001C` (`27.1×19.13 mm`, `18/32 mA` IDLE, `40/50/55 mA`, `260 nA`), and all 7 NDA/proprietary/obsolete exclusions (`NXP SR040/150/100T`, `Apple U1/U2`, `Chipsbank CBU5000V210`, `GiantSemi GT1500`, `3db Access 3DB6830C`) verified.
3. **Project Integration & Literature Verified:**
   - `esp32_pico_imu_telemetry.ino:46-48` (`GPIO 22 SDA / 19 SCL @ 400 kHz`), `3rd Year Project PCB.kicad_pcb:2299-2301` (`15.05 × 15.85 mm`), `esp32-pico-v3-02_datasheet_en.pdf` (`MTDI/IO12` PD `0`, `GPIO7` free, Table 19 `205–370 mA` Wi-Fi TX, Table 20 `20–68 mA`), `TDK_DS_000577_ICM_45686.pdf` (`0.42 mA` / `420 µA`), `MMC5983MA_Datasheet.pdf` (`450 µA` + Note 1), `Risk_Assessment_Complete_Draft_COP_Aligned.md` (`7000°/s`, `175g ± 10g` flush hub, `HPL402323-2C`, `MCP73831`), and `Literature_Review/Use_of_UBW_in_sports.pdf` (`<55 Hz`, `6–16` anchors, `~4–10 cm` MAE).

---

## 2. Logic Chain

1. **Phase 1 (Mode-Agnostic Observation):** Across all 5 deliverables, every technical figure, citation, court diagonal, geometry reduction, `A+B+C+D` sub-score, weighted total, and percentage was independently cross-checked against primary datasheets, live vendor sources, and workspace design files. The Iteration 1 zero-extrapolation defect on `Makerfabs` and `M5Stack U100` (`md:82, 85` and `csv:14-15`) was confirmed fully remediated (`Makerfabs` `2.425 / 48.5%`, `U100` `1.800 / 36.0%`, `B/C = 0.25 Unavailable`). All 24 scored candidates and 7 NDA exclusions show zero fabricated or extrapolated specs.
2. **Phase 2 (Mode-Specific Flagging — `Integrity mode: demo`):** Under `demo` mode in `ORIGINAL_REQUEST.md`, no hardcoded test results, facade implementations, fabricated verification artifacts, copied unverified third-party rankings/comparisons, silent spec extrapolations, baseline-search shortcuts, or pre-existing file tampering were observed.
3. **Verdict Derivation:** Because every check in all four mandate areas passed empirically with raw tool evidence, the verdict is **`CLEAN`**.

---

## 3. Caveats

- Microchip `ATA8352` primary datasheet `DS70005450A` is login-gated on Microchip's server (`HTTP 302/403`); its current/link-budget figures (`15/30 mA avg`, `47 mA pk`, `250 µA READY`, `25 nA OFF`, `90.5 dB`) were independently verified via `search_web` against Microchip's indexed `DS70005450` summary while architecture/rails/interface were verified in the 7 downloaded public `ATA8352` PDFs, and both deliverables transparently tag `(indexed DS70005450A)` and mark standalone RX sensitivity `Unavailable (DS gated)`.
- Cloudflare/rate-limit-protected PDFs (`QM33110W`, `DWM3001C`, `DW1000`) and throttled `ISP3080` PDF were cross-verified via live vendor pages and `search_web` primary extracts.

---

## 4. Conclusion

**Verdict: `CLEAN`**

All 5 UWB deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` pass the Forensic Integrity Audit under `Integrity mode: demo` with **zero integrity violations**, complete primary-source traceability, zero silent extrapolation, rigorous baseline comparison beyond `Ai-Thinker BU03` and `Qorvo DW3220`, exact arithmetic/parity/geometry, and intact `2026-10-23` timestamps on all 8 pre-existing decision matrices.

---

## 5. Verification Method

Re-run from `/home/ayman/OneDrive/Year 3/Third Year Project/Code`:
1. **Anti-tampering timestamp check:** `ls -la --full-time "Decision Matrix/"` (confirm all 8 pre-existing files retain `2026-10-23 12:07–12:20 +0100`).
2. **Arithmetic, MD↔CSV parity, `A+B+C+D`, and geometry verification:** Run `python3 ".agents/teamwork/teamwork_reviewer_m1_2/verify_audit.py"` and `python3 ".agents/teamwork/teamwork_challenger_m2_1/empirical_challenge.py"` (both exit code `0`).
3. **Primary PDF spot-checks:** Inspect `/tmp/uwb_datasheets_r2/*.txt` & PNGs (`BU03_p12-12.png`, `BU03_p12-13.png`, `DWM3000_p21-21.png`, `DWM3000_p22-22.png`, `RYUW122_p9-09.png`, `MS01SF1_p7-08.png`) and `/tmp/uwb_m1_2_r2/*.txt` & `dw3000_pkg-49.png`.
4. **Invalidation Conditions:** Any future modification to `Decision Matrix/` files invalidates this `CLEAN` certificate and requires re-auditing.
