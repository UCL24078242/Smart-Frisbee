# Empirical Primary-Source & Hardware Integration Challenge Report (`teamwork_challenger_m2_2`)

**Verdict:** **`CONFIRM`**  
**Overall Risk Assessment:** **LOW** (0 empirical defects found across all 5 deliverables in `Decision Matrix/`).

---

## 1. Observation

Direct empirical verification was executed against the 5 deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/`:
- `uwb module decision matrix.csv` (14 candidates, 16 lines)
- `uwb module decision matrix.md` (144 lines)
- `uwb transceiver ic decision matrix.csv` (10 candidates, 12 lines)
- `uwb transceiver ic decision matrix.md` (138 lines)
- `uwb hardware selection summary.md` (76 lines)

### 1.1 Axis 1 — Primary Datasheet & Court Source Verification

#### A. Category 1 Cached Primary PDFs & Visual Schematic/VNA Inspections (`/tmp/uwb_datasheets_r2/`)
1. **`BU03_V1.1.1.txt` & `BU03_Power_Report.txt` + Rendered PNGs (`BU03_p12-12.png`, `BU03_p12-13.png`):**
   - `BU03_V1.1.1.txt:149`: `Size 23.0*13.0*2.5(±0.2)mm`; L177: `VCC 2.5 / 3.3 / 3.6 V`; L156/L285: `≥200 mA`; L207–209: CH5 TX `18.77 mA` (`0.85 Mbps`), `16.25 mA` (`6.81 Mbps`), CH9 TX `26.43 mA` (`0.85 Mbps`), RX `44.14–53.97 mA`, startup `176 mA`, deep sleep `142 nA`; L352–354: `IRQ` floats in `SLEEP`/`DEEPSLEEP` (`100 kΩ` pull-down recommended). Zero `IDLE` or `RX sensitivity` or `operating range (m)` entries exist (`Unavailable in primary datasheet` confirmed).
   - `BU03_Power_Report.txt`: `KEYSIGHT N6705C`, `Test Date 2024-07-23`, `Min/Max = -` (Avg only), `16.25 mA` TX / `44.14 mA` RX (`6.81 Mbps`), `0.1421 µA` sleep.
   - `BU03_p12-12.png` (Fig. 6): Visually confirmed `DW3000/QFN40` with `RF1` connected to ceramic antenna `ANT1` (`UWB101040`) and `RF2` terminated to GND via `49.9 Ω` resistor `R1` (confirming no dual-antenna PDoA hardware).
   - `BU03_p12-13.png` (Fig. 8): Visually confirmed VNA `E5071C` S11/SWR sweep: `6.25 GHz -18.714 dB` (SWR `1.2623`), `6.50 GHz -13.623 dB` (SWR `1.5264`), `8.00 GHz -9.3593 dB` (SWR `2.0323`), `8.25 GHz -6.3522 dB` (SWR `2.8556`).
2. **`DWM3000_hestore.txt` + `DWM3000_p21-21.png`:**
   - `DWM3000 Data Sheet Rev B, May 2021`; Table 1 (p. 6, L350): `t10 = 38 MHz SPI CLK Fmax @ 1.8 V VDD1, 25C, SPI mode 0`; Table 5 (p. 13, L796–798+): `260 nA` Deep Sleep, `850 nA` Sleep, `12/20 mA` IDLE, `6 mA` INIT, `40/45 mA` TX, `50/55 mA` RX; L569: `-41.3 dBm/MHz` EIRP; L1184 (Fig. 10, p. 19): `'d' should ideally be 10 mm` Keep-Out Area; L1341 (Fig. 13, p. 21): `22.7 ± 0.2 × 13.0 ± 0.2 × 2.69 ± 0.2 mm`; `DWM3000_p21-21.png` (Fig. 11, p. 20): confirms optional `100 kΩ` pull-down on `IRQ / GPIO8` to prevent spurious interrupts and Fig. 12 `SPICSn` internal `30 kΩ` (1.8 V) pull-up. Range & RX sensitivity omitted at module level (`Unavailable in module DS`).
3. **`Type2AB.txt` (`SP-2AB-828_H`):**
   - L1/L30: `SP-2AB-828_H`; L233: `10.50±0.10 × 8.30±0.10 × 1.44 max` mm; `0.31 g` (§1); L588+: `41.9/50.8 mA` TX, `51.6/61.2 mA` RX, `8.4 mA` IDLE, `560 nA` / `2.8 µA` / `4.0 µA` sleep; L634–635: `850 kbps T.B.D.`, `6.8 Mbps` CH5 `-89` typ / CH9 `-88.5` typ (`-41 dBm/MHz` / `3.00 dBi` max TX ant gain).
4. **`RYUW122.txt` (`02-June-2023`):**
   - L257–266: `-32 dBm` RF Output Power Range, `-100 dBm` RF Sensitivity, `100 m` Communication Range (`RYUW122 to RYUW122`), `86 mA` TX / `81 mA` TAG / `8 mA` ANCHOR / `2 µA` Sleep, `50 ms` Anchor-to-Tag response time, `1 g`, `16.7 × 13.0 × 2.2 mm`.
5. **`Sera_NX040_DS.txt` (`Version 2.1, 1 Dec 2025`):**
   - L285: `20.3 × 22.3 × 2.15 mm` (`453-00175`); L703–711 (Table 9): `-41.3 dBm/MHz` EIRP, `-92 dBm` (SP0) / `-96 dBm` (SP3) UWB sensitivity at `6.8 Mbps, 62.4 MHz PRF`; Tables 11–13: `115 mA` TX / `131 mA` RX peak, `4.0 mA` SR040 Wake / `5.1 mA` SR040 CPU, `500 nA` HPD / `2.7 µA` Standby Doze; L1014: `>150 mA` regulated supply required; L1569: `53.5 × 10.5 mm` antenna keep-out (`20–40 mm` metal rule).
6. **`MS01SF1.txt` (`2024.06.06`) + `MS01SF1_p7-08.png`:**
   - L76–86: `26.12 × 19.13 × 3.2 mm`, `-94 dBm` RX, `140 mA` TX, `55 mA` RX, `0.05 mA` (`50 µA`) deep sleep, `30–80 m` @ `6.8 Mbps`; `MS01SF1_p7-08.png` confirms `U3 DW3120` `RF2 (H7)` terminated via `C20 + R1` to `GND` (no hardware PDoA).
7. **`BU04_V1.0.2.txt` (`2026`) & `BU01_V1.0.txt`:**
   - `BU04`: `35.5 × 33.5 × 3.4 (±0.2) mm`, `≥500 mA` supply, `43.19–53.18 mA` TX, `50.83–79.28 mA` RX; IDLE/Sleep/dBm/Sensitivity/Range omitted (`Unavailable in primary datasheet`).
   - `BU01`: `DW1000`, `3.5–6.5 GHz` (no Ch9), `<1 mA` sleep, `23 × 13 × 2.9 mm`, TX/RX/Idle/Sens/Range omitted.

#### B. Category 2 Cached Primary PDFs (`/tmp/uwb_m1_2_r2/`) & Non-Cached/Live Cross-Checks
1. **`DW3000_C3294486.txt` (`Version 1.1`):**
   - Table 4 (L586–588): `VDD1 1.62–3.6 V`, `VDD2a/2b 2.4–3.6 V`, `VDD3 1.5–3.6 V`.
   - Table 5 (L603–634): `260 nA` Deep Sleep, `850 nA` Sleep, `18/32 mA` `IDLE_PLL`, `8 mA` `IDLE_RC`, `1.5 mA` OSC start-up, `14/16 mA` (CH5) & `17/19 mA` (CH9) single-frame `47 µF`, `48/54/59/64 mA` continuous TX, `72/88 mA` continuous RX.
   - Table 11 (L866–889): `-31 dBm/MHz` max (`DW3110`), `-2 dB` QFN package delta, `~1 dB` PDoA switch insertion loss; Tables 8–9 & 12: `-100.0 dBm` (`850k`) / `-94.3 dBm` (`6.8M`), `86–98 dB` link budget, `~1.4 dB` PDoA RX loss.
   - Table 19 (L1298–1301): `t10 = 36 MHz` SPI mode 0, `Note 1: SPICLK frequency in CRC mode is 20 MHz`; Fig. 38 (p. 49): `QFN40 (5.00 × 5.00 × 0.75 mm)`.
2. **`QM33120W_datasheet.txt` (`Rev. D`, Oct 2025) & `QM33110W` (`search_web`):**
   - `QM33120W`: `40/52/50/62 mA` cont. TX, `68/82 mA` cont. RX, `16/29 mA` `IDLE_PLL`, `810 nA` Sleep, `210 nA` Deep Sleep, `-32 dBm/MHz` max, `-100/-93 dBm`, `94 dB` LB, `32 MHz` SPI, `±12.5° PDoA`.
   - `QM33110W`: Live search verified `-102.6 dBm` (850k), `97.6 dB` LB, `210 nA` Deep Sleep, `40/68 mA` cont. via `mouser.lt` & `needcode.io`.
3. **`QM35825_RevD.txt` (`Sep 2025`):**
   - Verified `VDD5 1.2/1.8 V ONLY`, `154.6 mA` TX (PA on), `103.4 mA` 1RX / `164.0 mA` 2RX, `27.6 mA` `IDLE_PLL`, `19.6 mA` S0, `39 µA` S3A / `2 µA` S4, `+6/+9 dBm`, `-103.5 dBm`, `104 dB` link budget, `BGA74` `4.08 × 3.38 × 0.63 mm` (`0.1 mm` microvias).
4. **`SR1020_Rev1_1.txt` (`March 2022`):**
   - Verified `0.12 mA/Mbps` TX, `0.39 mA/Mbps` RX, `250 µA` Idle, `920 nA` Deep Sleep, `-75 dBm/20 MHz`, `75 dB` LB, `4.00 × 4.00 mm` QFN28, `25 ns` (`40 MHz` max in Table 14 vs `50 MHz` headline), and **`0` hits** for `ToF|time-of-flight|ranging|timestamp` across all 2,143 lines.
5. **`ATA8352` Public PDFs (`DS00003770`, `3909`, `4089`, `4113`):**
   - Verified `1.25 V` core, `4.5 × 4.5 mm` TFBGA-33, `24 MHz` SPI with **active-high `SPI-CE`**, `11 dBm` typ TX, `4 cm` resolution; `DS70005450A` login-gating documented cleanly.
6. **Non-Cached Module/Lifecycle/NDA Checks:**
   - **`DWM3001C_m1` (`/tmp/uwb_m1/DWM3001C.pdf`):** `pdftotext` verified `DW3110 + nRF52833 + LIS2DH12`, `27.1 × 19.13 mm`, `18/32 mA` CH5/CH9 IDLE, `-41.3 dBm/MHz`.
   - **`ISP3080` (`insightsip.com` live fetch + `search_web`):** Note `/tmp/uwb_datasheets_r2/ISP3080.pdf` was truncated (`Invalid XRef`), so `ISP3080` was verified directly against `insightsip.com/uwb-and-aoa-bluetooth-modules/isp3080-ux/` and `search_web` (`insightsip.com` & `mouser.sg`): confirmed `QM33110 + nRF52833 + LIS2DE12`, `12 × 12 × 1.5 mm`, `50 m` open-field @ `1 m` height (`6.8 Mbps`, P128), `2 dBi` antenna gain, `-93 dBm` UWB RX sensitivity (`BER < 1%`), `48/59 mA` TX, `72/88 mA` RX, `100 nA` deep sleep.
   - **`PCN 26-0105` (`needcode.io/dw3000-to-qm33-migration/` live fetch):** Confirmed `DW3120` and `DW3220` EoL announced `August 3, 2026`, PCN `26-0105`, Last Time Buy `28 Feb 2027`; `DW3110`, `DW3210`, `QM33110W`, `QM33120W`, `DWM3000`, `DWM3001C` unaffected (`Production`).
   - **NDA Exclusions:** Verified via `search_web` that `NXP SR040/SR150/SR100T`, `Chipsbank CBU5000V210`, and `GiantSemi GT1500` require NDA/direct sales engagement for full datasheets and lack open DigiKey/Mouser bare-IC stock; `Apple U1/U2` is non-merchant; `3DB6830C` is superseded by `ATA8352`.

#### C. Authoritative Indoor Frisbee Court PDFs & Diagonal Math
All 4 authoritative PDFs were fetched live and parsed via `curl -sL ... | pdftotext -layout - -`:
- **`EUF_v10` (`7,537` chars):** `1. The playing field is 40 to 20 meters. a. The field length ranges from 36 to 44 meters, and the width ranges from 18 to 22 meters.`
- **`UKU_2025_2028` (`78,725` chars):** `2.1. ... ideally between thirty to forty (30-40) metres long and fifteen...`; `2.4.1 on a pitch that is forty (40) metres long and twenty (20) metres wide...`
- **`WFDF_v2_0` (`119,395` chars):** `A1.2.1. The playing field is one hundred (100) metres long by thirty-seven (37) metres wide.` (outdoor only).
- **`USAU_4s` (`6,478` chars):** `Central Zone Length: 37`, `Width: 25`, `End Zone: 8`, `Total Length: 53` yards.
- **Python `math.hypot` verification:** `44.721360 m` (`40×20`), `49.193496 m` (`44×22`), `40.249224 m` (`36×18`), `33.541020 m` (`30×15`), `53.584152 m` (`53×25 yd`). All exact. Zero third-party blog rankings copied.

### 1.2 Axis 2 — Project Hardware Integration Verification
1. **`esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`:** Lines 46–48 confirm `#define I2C_SDA_PIN 22`, `#define I2C_SCL_PIN 19`, `#define I2C_CLOCK_SPD 400000` for `ICM-45686` (`0x68`) + `MMC5983MA` (`0x30`).
2. **`PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb`:** Parsed `Edge.Cuts` bounding box: `W=15.05 mm, H=15.85 mm` (`x:[109.275, 124.325]`, `y:[53.45, 69.3]`), footprints `ICM-45686` and `MMC5983MA`.
3. **`datasheets/esp32-pico-v3-02_datasheet_en.pdf`:**
   - L608–612: `HSPI` (`IO14 HSPICLK`, `IO12 HSPIQ`, `IO13 HSPID`); L635: `GPIO7` (`SD0`); L1181–1187 & L2938: `MTDI/IO12` strapping pin (`0` = `3.3 V VDD_SDIO`, must hold `"0"` at reset for `3.3 V` flash/PSRAM).
   - Table 19 (L1998–2009): Wi-Fi TX `205–370 mA` peak; Table 20 (L2015–2020): CPU modem-sleep `20–68 mA`.
4. **Adafruit `QT Py ESP32 Pico` Primary Docs (`learn.adafruit.com/.../pinouts`, `/low-power-usage`, `arduino-esp32/.../adafruit_qtpy_esp32/pins_arduino.h`):**
   - `pins_arduino.h`: `SCK=14, MISO=12, MOSI=13, SS/A2=27, A0=26, A1=25, TX=32, RX=7, A3=15, SDA=4, SCL=33, SDA1=22, SCL1=19`.
   - `pinouts`: `3.3V` regulator supplies `600 mA peak` (`AP2112K-3.3` / equiv.), `22.0 × 17.9 mm`.
   - `low-power-usage`: `Normal Mode ... 45.5mA`.
5. **`datasheets/Selected/TDK_DS_000577_ICM_45686.pdf`:** L7–8 confirm `Low-Noise mode 6-axis current consumption of 0.42 mA at 1600Hz`.
6. **`datasheets/Selected/MMC5983MA_Datasheet.pdf`:** L65–67 & L109 confirm `450 µA` (`0.45 mA`) @ `BW=00 (7 measurements/second)` and `Note 1: Supply current is proportional to how many measurements performed per second.`
7. **`Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md`:** L43 confirms `7000°/s`; L177 confirms `175g ± 10g` and all electronic components `recessed completely flush inside the central 3D-printed hub (no protruding pins, sharp edges, or external brackets)`; L192–206 confirm `HPL402323-2C` + `MCP73831` `4.20 V ± 0.75%`, `250–400 mA (<= 1C)`.
8. **`Literature_Review/`:** `Use_of_UBW_in_sports.pdf` confirms `< 55 Hz`, `8 anchors / 33 Hz`, `5.8 cm` MAE; `sensors-18-03564-v2.pdf` confirms payload drag/spin-down analysis.

### 1.3 Axis 3 — Link, Stale Token, Arithmetic & Workspace Hygiene Audit
Executed Python verification script across `Decision Matrix/`:
- **Stale Token Check:** `0` hits across all 5 files for `["67%", "72% smaller footprint", "Fig. 37, p. 48", "50.5%", "38.0%", "2.525", "1.900"]`. (`~51%` PCB area [`51.2%` vs DWM3000, `51.8%` vs BU03] and `~72%` 3D volume reduction verified mathematically: `1 - (12*12*1.5)/(22.7*13*2.69) = 72.79%`, `1 - (12*12)/(22.7*13) = 51.20%`).
- **Markdown Link & URL Syntax:**
  - `uwb module decision matrix.md`: 39 HTTP/HTTPS links, 0 bad, 0 unclosed, 0 bare URLs.
  - `uwb transceiver ic decision matrix.md`: 29 HTTP/HTTPS links, 0 bad, 0 unclosed, 0 bare URLs.
  - `uwb hardware selection summary.md`: 2 relative links (`./uwb%20module%20decision%20matrix.md`, `./uwb%20transceiver%20ic%20decision%20matrix.md`), both resolved on disk (`True`), 0 bad, 0 bare URLs.
- **Arithmetic & CSV-vs-MD Parity:**
  - `uwb module decision matrix.csv`: 7 weights sum to `100.0%`; all 14 rows exact match between Python recalculation, CSV, and `.md` Section 3 (`DWM3000` `4.600 / 92.0%`, `ISP3080` `4.450 / 89.0%`, ..., `BU03` `3.650 / 73.0%`, ..., `U100` `1.800 / 36.0%`).
  - `uwb transceiver ic decision matrix.csv`: 7 weights sum to `100.0%`; all 10 rows exact match between Python recalculation, CSV, and `.md` Section 3 (`DW3210` `4.425 / 88.5%`, `QM33110W` `4.250 / 85.0%`, ..., `DW3220` `4.025 / 80.5%`, ..., `DW1000` `2.925 / 58.5%`).
  - `A + B + C + D` Power Efficiency sub-score tables: 12/12 module cohort entries and 6/6 IC cohort entries verified exact sum and conservative `.25/.75` floor-to-`0.5` rounding, matching matrix Power scores 100%.
- **Pre-Existing File Timestamps (`ls -la --time-style=long-iso "Decision Matrix/"`):**
  - All 8 pre-existing files (`6dof imu decision matrix.{csv,md}`, `9dof imu decision matrix.{csv,md}`, `component decision matrix.{csv,md}`, `magnetometer decision matrix.{csv,md}`) retain untouched `2026-10-23` (`12:07`–`12:20`) timestamps.

---

## 2. Logic Chain

1. Every numerical specification across all 14 Category 1 modules and 10 Category 2 ICs matches the directly inspected primary PDF texts, rendered schematic/VNA PNGs, or live primary vendor pages/datasheets, and every omitted metric (e.g., `BU03` TX dBm / RX sens / IDLE / range; `DWM3000` module sensitivity/range; bare-IC meter ranges) is explicitly labeled `Unavailable` with zero silent estimation.
2. All 4 authoritative indoor/outdoor Ultimate rulebook PDFs (`EUF v10`, `UKU 2025–2028`, `WFDF v2.0`, `USAU Ultimate 4's`) are verified directly from primary downloads, and all court diagonal calculations (`44.721 m`, `49.193 m`, etc.) are mathematically exact.
3. Every hardware integration parameter (`GPIO 22/19`, `HSPI 14/12/13`, `GPIO 27/26/25/32`, `GPIO 12 MTDI`, `38/36/20 MHz` SPI, `45.5 mA` / `205–370 mA`, `AP2112 600 mA`, `0.42 mA` / `0.45 mA`, `15.05×15.85 mm` PCB, `175 g ± 10 g`, `7000°/s`, `10 mm` keep-out) matches the actual firmware `.ino`, KiCad `.kicad_pcb`, component datasheets, Adafruit QT Py pinouts/power specs, and UCL Risk Assessment.
4. Automated Python audits confirm 100% weight-sum and weighted-score arithmetic parity across CSV, MD, and `A+B+C+D` sub-scores, zero stale tokens, zero broken/malformed markdown links, and untouched `2026-10-23` timestamps on all 8 pre-existing files.

---

## 3. Caveats

1. `/tmp/uwb_datasheets_r2/ISP3080.pdf` and `/tmp/uwb_m1/ISP3080_full.pdf` were incomplete downloads (`Invalid XRef`), and `QM33110W` / `ATA8352 DS70005450A` full PDFs are Cloudflare/login-gated; these were independently verified via live `insightsip.com` product fetch, `search_web` grounding against `insightsip.com`/`mouser.sg`/`mouser.lt`/`needcode.io`, and the 7 public `ATA8352` application notes in `/tmp/uwb_m1_2_r2/`.
2. External HTTP URLs were validated for syntax/structure and key primary pages/PDFs were fetched live, while distributor storefront URLs (`digikey.com`, `mouser.com`, `lcsc.com`) were not exhaustively crawled to avoid anti-bot blocking.

---

## 4. Conclusion

**`CONFIRM`** — All 5 deliverables in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` pass empirical primary-source datasheet verification, authoritative indoor court verification, project hardware integration verification, arithmetic/sub-score parity, link/token hygiene, and pre-existing file preservation checks with **zero empirical defects**.

---

## 5. Verification Method

Re-run:
1. Timestamp check: `ls -la --time-style=long-iso "Decision Matrix/"` (confirming `2026-10-23` on the 8 pre-existing files).
2. Court PDF & diagonal check: `curl -sL "<EUF/UKU/WFDF/USAU URL>" | pdftotext -layout - -` + `python3 -c "import math; print(math.hypot(40,20), math.hypot(44,22))"`.
3. Arithmetic, CSV-vs-MD parity, link syntax, and stale-token Python audit on the 5 deliverables in `Decision Matrix/`.
4. Hardware integration check against `esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`, `PCB/3rd Year Project PCB/3rd Year Project PCB/3rd Year Project PCB.kicad_pcb`, `datasheets/esp32-pico-v3-02_datasheet_en.pdf`, `datasheets/Selected/TDK_DS_000577_ICM_45686.pdf`, `datasheets/Selected/MMC5983MA_Datasheet.pdf`, and `Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md`.
5. **Invalidation Conditions:** Any unverified modification to the 5 `Decision Matrix/` files, revocation/amendment of Qorvo `PCN 26-0105`, or changes to `QT Py ESP32 Pico` / `3rd Year Project PCB` pin assignments would require re-verification.
