# Iteration 2 Citation, Geometry Math & Section 5 URL Audit (`teamwork_explorer_m2_2`)

**Core Summary:** Across all 5 UWB deliverables in `Decision Matrix/`, **one figure/page citation typo** (`uwb transceiver ic decision matrix.md:76` citing `DW3000 DS v1.1 Fig. 37, p. 48` [WLCSP] instead of **`Fig. 38, p. 49`** [QFN40]) and **two `ISP3080-UX` geometry-reduction errors** (`uwb module decision matrix.md:101` `"~72% smaller footprint"` and `uwb hardware selection summary.md:46` `"Cuts UWB area by 67%"`, whereas exact 2D PCB area reduction is **`51.2%`** vs `DWM3000` / **`51.8%`** vs `BU03` and 3D volume reduction is **`72.8%`** vs `DWM3000` / **`71.1%`** vs `BU03`) were confirmed. All other figure/table/page citations, court diagonals, mass figures, spin-rate/sleep/RX multipliers, and score deltas across all 5 files are verified exact; additionally, **11 Section 5 entries** have exact primary datasheet/product/distributor URLs in `m1_1_r2`, `m1_2_r2`, `survey_2`, and `survey_3` that can replace unlinked titles or generic root URLs (`https://reyax.com`, `https://www.mouser.com`).

---

## 1. Observation

### 1.1 Objective 1 — Complete Citation, Table, Figure & Page Audit
Cross-checked every figure, table, section, and page citation across `Decision Matrix/uwb module decision matrix.{csv,md}`, `Decision Matrix/uwb transceiver ic decision matrix.{csv,md}`, and `Decision Matrix/uwb hardware selection summary.md` against `teamwork_spec_miner_m1_1_r2/handoff.md`, `teamwork_spec_miner_m1_2_r2/handoff.md`, `teamwork_spec_miner_survey_2/handoff.md`, local project files, and cached primary PDF text extracts in `/tmp/uwb_datasheets_r2/` and `/tmp/uwb_m1_2_r2/`:

1. **Confirmed Citation Typo (Action Required):**
   - **`Decision Matrix/uwb transceiver ic decision matrix.md:76`**:
     - *Current text:* `` `DW3210` uses the exact **`5.00 × 5.00 × 0.75 mm` `QFN40`** (`0.40 mm` pitch) footprint as `DW3220` (`DW3000 DS v1.1` Fig. 37, p. 48) ``
     - *Primary source check (`/tmp/uwb_m1_2_r2/DW3000_C3294486.txt`, pp. 48–49):*
       - Page 48 (§9.1): `Figure 37: Package Dimensions WLCSP`
       - Page 49 (§9.2.1): `Figure 38: Package Dimensions QFN`
     - *Required fix:* Change `Fig. 37, p. 48` → **`Fig. 38, p. 49`**.

2. **Verified Accurate Citations (Zero Other Typos Found):**

| Deliverable & Line(s) | Citation in Deliverable | Verified Primary Source Evidence | Status |
| :--- | :--- | :--- | :---: |
| `uwb module decision matrix.md:93, 130` | `DWM3000 Data Sheet Rev B` (`May 2021`), `T1 p.6`, `T4–8 pp.13–14`, `Table 5 p.13`, `Fig. 13 p.21` | `DWM3000_hestore.txt` TOC (p. 2): `Rev B, May 2021`; `Table 1` p. 6 (`t10 = 38 MHz @ 1.8 V VDD1, 25C, SPI mode 0`); `Table 4–5` p. 13; `Table 6–8` p. 14; `Figure 13` p. 21 (`22.7×13×2.69 mm`) | **PASS** *(Note: clarify `38 MHz @ 1.8 V VDD1` per Reviewer M1-2 minor item)* |
| `uwb module decision matrix.md:131` | `isp_uwb_DS3080 R7 (2025-07-15)` | Matches `m1_1_r2/handoff.md:17` verbatim | **PASS** |
| `uwb module decision matrix.md:132` | `DWM3001C Data Sheet Rev B (May 2022) T5–8` | Matches `m1_1_r2/handoff.md:19` verbatim | **PASS** |
| `uwb module decision matrix.md:133` | `RYUW122_EN.pdf (02-Jun-2023, pp. 2–5, 9)` | `RYUW122.txt`: cover `02-June-2023`, electrical/AT specs pp. 2–5, mechanical CAD p. 9 | **PASS** |
| `uwb module decision matrix.md:134` | `Preliminary Spec SP-2AB-828_H (2024-04-08), §§1, 5, 9` | `Type2AB.txt`: Rev `H` `April 8th 2024` (p. 1), §1 Scope (p. 3), §5 Dimensions, §9 Electrical Specs | **PASS** |
| `uwb module decision matrix.md:112, 135` | `BU03_V1.1.1 Specification-20250103.pdf` (§1, Fig. 6, Table 5) & Power Report | `BU03_V1.1.1.txt`: `V1.1.1` `2025.01.03` (p. 2), §1 PDOA text (p. 4–5), `Table 5` IRQ `100kΩ` (pp. 9–11), `Figure 6` (p. 12), `Figure 8` (p. 13) | **PASS** |
| `uwb module decision matrix.md:137` | `EZ-DS-Sera-NX040_v2_1.pdf (2025-12-01), T2–T31` | `Sera_NX040_DS.txt`: Rev `2.1` `1 Dec 2025` (p. 2), `Table 2` (p. 6) to `Table 31` (p. 33) | **PASS** |
| `uwb module decision matrix.md:139` | `MS01SF1-DW3120_Datasheet_K_EN.pdf V1.0.0 (2024-06-06)` | `MS01SF1.txt`: `1.0.0` `2024.06.06` (p. 2), RF2 GND schematic p. 8 | **PASS** |
| `uwb module decision matrix.md:140` | `BU04_V1.0.2 Specification-20260515B.pdf` | `BU04_V1.0.2.txt`: `V1.0.2` `2026.05.15` (p. 2), Tables 1 & 4 (pp. 6–7) | **PASS** |
| `uwb module decision matrix.md:143` | `M5Stack Docs (U100) & BU01_V1.0` | `BU01_V1.0.txt` (`V1.0`, `2019-11-13`) & `m1_1_r2/handoff.md:26` | **PASS** |
| `uwb transceiver ic decision matrix.md:123` | `DW3000 Datasheet v1.1 (Tables 1–19, pp. 6–25)` | `DW3000_C3294486.txt` TOC (p. 3): `TABLE 1` (p. 6) through `TABLE 19` (p. 25) | **PASS** |
| `uwb transceiver ic decision matrix.md:124` | `QM33110W Data Sheet (Tables 5, 8–12, 21; Mouser 3106268)` | Matches `m1_2_r2/handoff.md:13` verbatim | **PASS** |
| `uwb transceiver ic decision matrix.md:126` | `QM33120W DS Rev D (Oct 2025, pp. 10–26)` | `QM33120W_datasheet.txt`: `Rev. D October 2025`, `Table 3–4` (p. 10) through `Table 23` (p. 26) | **PASS** |
| `uwb transceiver ic decision matrix.md:129` | `SR1020 DS Rev 1.1 (Mar 2022, pp. 1, 11–14)` | `SR1020_Rev1_1.txt`: `Rev. 1.1`, `©2022`, `Table 1` (p. 1), `Tables 4–5, 11–15` (pp. 11–14) | **PASS** |
| `uwb transceiver ic decision matrix.md:130` | `ATA8352` (`DS00003770A`, `3909A`, `4016A`, `4113B`; `DS70005450A` gated) | Verified local extracts in `/tmp/uwb_m1_2_r2/ATA8352_DS0000*.txt` & `m1_2_r2/handoff.md:15-22` | **PASS** |
| `uwb transceiver ic decision matrix.md:131` | `QM35825 DS Rev D (Sep 2025, pp. 1, 10–31)` | `QM35825_RevD.txt`: `Rev. D | Sep 2025`, p. 1 (`104 dB`), `Table 3` (p. 10) through `Table 22` (p. 31) | **PASS** |
| `uwb transceiver ic decision matrix.md:132` | `DW1000 Data Sheet (Tables 4, 6; Qorvo/Mouser)` | Matches `m1_2_r2/handoff.md:25, 89–94` | **PASS** |
| `uwb hardware selection summary.md:24, 28–32` | `WFDF Appendix v2.0 (Appendix A1, p. 3)`, `EUF v10 (§1, §1a)`, `UKU 2025–2028 (§2.4.1, §2.1)`, `USAU Proposed Rules Appendix 2022–23 (p. 1)` | Matches `survey_2/handoff.md:15–39` verbatim | **PASS** |
| `uwb hardware selection summary.md:63, 69, 75` | `DWM3000 Fig. 11` / `BU03 Table 5`; `ESP32-PICO DS v1.5 Tables 19–20, p. 39`; `DWM3000 Rev B §5–6, pp. 16–19`; `Risk_Assessment_Complete_Draft_COP_Aligned.md:177` | `DWM3000_hestore.txt` (`Fig. 11` p. 20, `§5` p. 16, `§6.1` keep-out p. 19); `esp32-pico-v3-02_datasheet_en.pdf` p. 39 (`Tables 19–20`); `Risk_Assessment...md:177` (`175g ± 10g`, flush central hub) | **PASS** |

---

### 1.2 Objective 2 — Exhaustive Python Geometry, Court Diagonal, Mass & Numerical Audit
Executed Python verification against all dimensions, percentages, court diagonals, masses, and multipliers across all 5 deliverables:

1. **Confirmed Geometry Errors (`ISP3080-UX`):**
   - **`Decision Matrix/uwb module decision matrix.md:101`**: States `12.0 × 12.0 × 1.5 mm` LGA is `~72% smaller footprint than BU03/DWM3000`. **Incorrect phrasing:** `~72%` is the **3D volume** reduction, not the 2D PCB footprint.
   - **`Decision Matrix/uwb hardware selection summary.md:46`**: States `Cuts UWB area by 67% (12×12×1.5 mm)`. **Incorrect figure:** `67%` matches neither 2D area (`51.2%–51.8%`) nor 3D volume (`71.1%–72.8%`).
   - **Exact Python Values:**

| Comparison | Candidate Dimensions (mm) | Area ($\text{mm}^2$) | Volume ($\text{mm}^3$) | Exact 2D Area Reduction | Exact 3D Volume Reduction |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **`ISP3080-UX` vs `DWM3000`** | `12.0×12.0×1.5` vs `22.7×13.0×2.69` | `144.00` vs `295.10` | `216.00` vs `793.819` | **`51.2030%` (`51.2%`)** | **`72.7898%` (`72.8%`)** |
| **`ISP3080-UX` vs `BU03`** | `12.0×12.0×1.5` vs `23.0×13.0×2.5` | `144.00` vs `299.00` | `216.00` vs `747.500` | **`51.8395%` (`51.8%`)** | **`71.1037%` (`71.1%`)** |
| *Reference: `Type 2AB` vs `DWM3000`* | `10.5×8.3×1.44` vs `22.7×13.0×2.69` | `87.15` vs `295.10` | `125.496` vs `793.819` | `70.4676%` (`70.5%`) | `84.1909%` (`84.2%`) |
| *Reference: `Type 2AB` vs `BU03`* | `10.5×8.3×1.44` vs `23.0×13.0×2.5` | `87.15` vs `299.00` | `125.496` vs `747.500` | `70.8528%` (`70.9%`) | `83.2112%` (`83.2%`) |
| *Reference: `DWM3000` vs `BU03`* | `22.7×13.0×2.69` vs `23.0×13.0×2.5` | `295.10` vs `299.00` | `793.819` vs `747.500` | `1.3043%` (`1.3%`) smaller | `-6.1965%` (`6.2%` taller/larger vol) |
| *Reference: `WLCSP52` vs `QFN40` IC* | `3.10×3.50×0.56` vs `5.00×5.00×0.75` | `10.85` vs `25.00` | `6.076` vs `18.750` | `56.6000%` (`56.6%`) | `67.5947%` (`67.6%`) |

2. **All Other Numerical, Court Diagonal, Mass & Delta Claims Verified Exact:**
   - **Court Diagonals (`math.hypot`):**
     - `40.0 × 20.0 m`: $\sqrt{2000} = 44.721360\text{ m}$ (`44.721 m` / `44.72 m`) — **PASS**
     - `44.0 × 22.0 m`: $\sqrt{2420} = 49.193496\text{ m}$ (`49.193 m` / `49.19 m`) — **PASS**
     - `36.0 × 18.0 m`: $\sqrt{1620} = 40.249224\text{ m}$ (`40.249 m` / `40.25 m`) — **PASS**
     - `30.0 × 15.0 m`: $\sqrt{1125} = 33.541020\text{ m}$ (`33.541 m` / `33.54 m`) — **PASS**
     - `53 × 25 yd` (`48.4632 × 22.8600 m`): $\sqrt{3434}\text{ yd} = 53.584152\text{ m}$ (`53.584 m` / `53.58 m`) — **PASS**
   - **Die Footprint Envelope (`uwb transceiver ic decision matrix.md:35`):** `10.85–36 mm²` (`WLCSP52` `10.85 mm²` to `DW1000 QFN48` `36.00 mm²`) — **PASS**.
   - **Spin Frequency:** $7000^\circ/\text{s} \div 360^\circ = 19.4444\text{ Hz}$ (`19.44 Hz`) — **PASS**.
   - **Sleep / RX / Link-Budget Multipliers & Deltas:**
     - `MS01SF1` `50 µA` / `DWM3000` `260 nA` = `192.31×` (`192×` at `uwb module decision matrix.md:120`) — **PASS**.
     - `BU03` RX `44.14–53.97 mA` / `DW3000` 1-frame `16–19 mA` = `2.76×–2.84×` (`~2.7×` at `uwb module decision matrix.md:111`) — **PASS**.
     - `RYUW122` `50 ms` response = $1000/50 = 20.00\text{ Hz}$ (`≤ 20 Hz`) — **PASS**.
     - `ISP3080` (`-93 dBm`) vs `DW3110/DW3210` (`-100.0 dBm`) and `QM33110W` (`-102.6 dBm`) = `7.0 dB` to `9.6 dB` (`uwb hardware selection summary.md:36`) — **PASS**.
     - `QM33110W` (`-102.6 dBm`) vs `DW3210` (`-100.0 dBm`) = `+2.6 dB`, vs `DW3220` (`~-98.6 dBm`) = `~+4.0 dB` (`uwb transceiver ic decision matrix.md:84`) — **PASS**.
     - `DWM3000` combined stock `>9,000 + >3,500 = >12,500` — **PASS**.
   - **Score Deltas (`uwb hardware selection summary.md:15–16`):**
     - `DWM3000` (`4.600 / 92.0%`) vs `BU03` (`3.650 / 73.0%`) = **`+0.950 (+19.0%)`** — **PASS**.
     - `ISP3080-UX` (`4.450 / 89.0%`) vs `BU03` (`3.650 / 73.0%`) = **`+0.800 (+16.0%)`** — **PASS**.
     - `DW3210` (`4.425 / 88.5%`) vs `DW3220` (`4.025 / 80.5%`) = **`+0.400 (+8.0%)`** — **PASS**.
     - `QM33110W` (`4.250 / 85.0%`) vs `DW3220` (`4.025 / 80.5%`) = **`+0.225 (+4.5%)`** — **PASS**.
   - **Mass Figures:** `Type 2AB` `0.31 g`, `RYUW122` `1.0 g`, `M5Stack U100` `8.2 g`, `Makerfabs` `~30–32 g`, `QT Py ESP32 Pico` `2.3 g`, `175 g ± 10 g` disc cap — all trace verbatim to `m1_1_r2/handoff.md` and `m1_3/handoff.md`.

---

### 1.3 Objective 3 — Section 5 Datasheet & Product URL Upgrade Audit
Audited every hyperlink in Section 5 of both `.md` deliverables (`uwb module decision matrix.md:130–143` and `uwb transceiver ic decision matrix.md:123–132`) against all verified URLs in `m1_1_r2/handoff.md`, `m1_2_r2/handoff.md`, `survey_2/handoff.md`, and `survey_3/handoff.md`:

#### A. Primary Datasheet / Product URLs Upgradeable Right Now (Verified in Upstream Handoffs)

| Deliverable & Line | Candidate | Current Section 5 Link | Exact Verified URL Available from Upstream Handoffs | Source Handoff |
| :--- | :--- | :--- | :--- | :--- |
| `uwb module decision matrix.md:130` | **Qorvo DWM3000** | `DWM3000 Data Sheet Rev B` *(unlinked)* | `https://download.mikroe.com/documents/datasheets/DWM3000_datasheet.pdf` *(or Hestore `https://www.hestore.hu/prod_getfile.php?id=24573`)* | `survey_3:22,144`, `survey_2:95`, `m1_1_r2:14` |
| `uwb module decision matrix.md:131` | **Insight SiP ISP3080** | `isp_uwb_DS3080 R7` *(unlinked; product page linked)* | `https://www.insightsip.com/fichiers_insightsip/pdf/ble/ISP3080/isp_uwb_DS3080.pdf` | `survey_3:24,148` |
| `uwb module decision matrix.md:132` | **Qorvo DWM3001C** | `DWM3001C Data Sheet Rev B` *(unlinked)* | `https://www.qorvo.com/products/p/DWM3001C` *(official product page; PDF 429/Cloudflare-blocked)* | `survey_3:25` |
| `uwb module decision matrix.md:133` | **Reyax RYUW122** | `[RYUW122_EN.pdf ...](https://reyax.com)` *(generic root)* | `https://reyax.com/upload/products_download/download_file/RYUW122_EN.pdf` | `survey_3:26,149` |
| `uwb module decision matrix.md:134` | **Murata Type 2AB** | `Preliminary Spec SP-2AB-828_H` *(unlinked)* | `https://www.murata.com/-/media/webrenewal/products/connectivitymodule/ultra-wide-band/qorvo/type2ab/uwb-ble-module-preliminary-datasheet-sp-2ab-828f.ashx?la=en&cvid=20240301010000000000` *(serves Rev H `SP-2AB-828_H`)* | `survey_3:23,147` |
| `uwb module decision matrix.md:135` | **Ai-Thinker BU03** | `& Power Report` *(unlinked)* | `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/PowerConsumption/BU03%20Power%20Consumption%20Test%20Report-20260703A.pdf` *(plus Alibaba store `https://aithinkerhk.m.en.alibaba.com/productgrouplist-971251926/UWB_Module.html`)* | `survey_3:145`, `survey_2:87` |
| `uwb module decision matrix.md:139` | **MinewSemi MS01SF1** | `MS01SF1-DW3120_Datasheet_K_EN.pdf` *(unlinked)* | `https://en.minewsemi.com/file/MS01SF1-DW3120_Datasheet_K_EN.pdf` | `survey_3:28` |
| `uwb module decision matrix.md:140` | **Ai-Thinker BU04** | `BU04_V1.0.2 Specification-20260515B.pdf` *(unlinked)* | `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU04_V1.0.2%20Specification-20260515B.pdf` | `survey_3:29,146` |
| `uwb module decision matrix.md:141` | **Qorvo DWM1000** | `DWM1000 Data Sheet` *(unlinked)* | `https://www.qorvo.com/products/p/DWM1000` *(official product page)* | `survey_3:32` |
| `uwb module decision matrix.md:142` | **Makerfabs ESP32 UWB DW3000** | Product URL linked | Can also add `[Wiki](https://wiki.makerfabs.com/ESP32_DW3000_UWB.html)` | `m1_1_r2:27` |
| `uwb module decision matrix.md:143` | **M5Stack Unit UWB (`U100`)** | `& BU01_V1.0` *(unlinked)* | `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU01_V1.0%20Specification-20191113.pdf` | `survey_3:31` |
| `uwb transceiver ic decision matrix.md:124` | **Qorvo QM33110W** | `QM33110W Data Sheet` *(unlinked)* | `https://www.mouser.lt/datasheet/2/412/QM33110W_Data_Sheet-3106268.pdf` *(Mouser Cloudflare-protected in CLI, browser-accessible)* | `m1_2_r2:13`, `survey_3:64` |
| `uwb transceiver ic decision matrix.md:127` | **Qorvo DW3220** | `[DigiKey/Mouser LTB](https://www.mouser.com)` *(generic Mouser)* | `https://www.mouser.com/en/ProductDetail/Qorvo/DW3220SR` *(and Qorvo doc `https://www.qorvo.com/products/d/da008142`)* | `survey_2:98, 187` |
| `uwb transceiver ic decision matrix.md:128` | **Qorvo DW3120** | `& PCN 26-0105` *(unlinked)* | `https://needcode.io/dw3000-to-qm33-migration/` | `m1_2_r2:11` |

#### B. Generic Distributor Root Links (`https://www.digikey.com`, `https://www.mouser.com`, `https://www.lcsc.com`)
- Exhaustive regex scan across all files in `.agents/teamwork/` confirms that **neither `m1_1_r2/handoff.md` nor `m1_2_r2/handoff.md` stores exact DigiKey/Mouser/LCSC product-detail URLs** for `ISP3080-UX-RS`, `DWM3001C`, `RYUW122`, `Type 2AB`, `MikroE UWB 2 Click`, `Sera NX040`, `DWM3000EVB`, `BU03/BU04` (LCSC), `DWM1000`, `DW3210`, `QM33110W`, `DW3110`, `QM33120W`, `DW3120`, `SR1020`, `ATA8352`, `QM35825`, or `DW1000`.
- Only `DWM3000` (`.../qorvo/DWM3000/13999596`), `Makerfabs`, `M5Stack U100`, `DW3220` RFMW (`.../691368/`), and `DW3220SR` Mouser (`.../Qorvo/DW3220SR`) have exact distributor URLs in the workspace.
- For all remaining rows, the Worker should either keep the generic distributor homepages or replace them with plain part numbers/search labels (e.g., `DigiKey: QM33110WTR13`) unless the Worker performs live distributor lookups during Iteration 2 remediation.

---

## 2. Logic Chain

1. **Citation Typo Isolation:** Inspecting `DW3000_C3294486.txt` directly proves `Figure 37 (p. 48)` is WLCSP and `Figure 38 (p. 49)` is QFN40. Checking every other Table/Figure/Page/Section citation across all 5 files against the cached PDFs and `m1_1_r2`/`m1_2_r2`/`survey_2` confirms **no other figure/table/page citation typos exist**.
2. **Geometry Reduction Reconciliation:** Python arithmetic confirms `ISP3080-UX` (`144.0 mm²`, `216.0 mm³`) reduces 2D PCB footprint by **`51.2%`** vs `DWM3000` (`295.1 mm²`) and **`51.8%`** vs `BU03` (`299.0 mm²`), and reduces 3D volume by **`72.8%`** vs `DWM3000` (`793.819 mm³`) and **`71.1%`** vs `BU03` (`747.500 mm³`). Therefore, `"~72% smaller footprint"` (`uwb module decision matrix.md:101`) conflates volume with area, and `"Cuts UWB area by 67%"` (`uwb hardware selection summary.md:46`) is arithmetically false. All other percentages, court diagonals, mass figures, and score deltas are verified exact.
3. **URL Traceability Upgrade:** Although exact DigiKey/Mouser SKU URLs are mostly absent from `m1_1_r2` and `m1_2_r2`, **14 exact primary datasheet PDF, product-page, wiki, and PCN URLs** verified in `m1_1_r2`, `m1_2_r2`, `survey_2`, and `survey_3` can immediately upgrade unlinked citations and generic links (`https://reyax.com`, `https://www.mouser.com` on `DW3220`) in Section 5 of both matrices.

---

## 3. Caveats

- This audit did not fetch live web pages from `digikey.com` or `mouser.com` to harvest part-specific distributor SKU URLs not already recorded in `m1_1_r2`, `m1_2_r2`, `survey_2`, or `survey_3`.
- `/tmp/uwb_datasheets_r2/ISP3080.pdf` is a throttled partial download (~2.14 MB of 2.26 MB) and could not be re-parsed locally via `pdftotext`; `ISP3080` citations rely on `m1_1_r2/handoff.md:17` and `survey_3/handoff.md:24`.
- `DWM3000` `38 MHz` SPI rating in `uwb module decision matrix.md:93, 130` and `uwb hardware selection summary.md:59` is technically valid per `DWM3000 Rev B` Table 1 (p. 6), but should note `@ 1.8 V VDD1` (and `DW3000` Table 19 `36 MHz` max / `20 MHz` CRC) for `3.3 V` ESP32-PICO accuracy.

---

## 4. Conclusion

Before closing Iteration 2 remediation, the Worker should apply these exact edits across `Decision Matrix/`:
1. **`Decision Matrix/uwb transceiver ic decision matrix.md:76`:** Fix `Fig. 37, p. 48` → **`Fig. 38, p. 49`** (`QFN40` package dimensions).
2. **`Decision Matrix/uwb module decision matrix.md:101` & `Decision Matrix/uwb hardware selection summary.md:46`:** Replace `~72% smaller footprint` and `Cuts UWB area by 67%` with **`51.2%` smaller PCB area vs `DWM3000` (`51.8%` vs `BU03`) and `72.8%` smaller volume (`71.1%` vs `BU03`)** (or `~51% smaller PCB footprint, ~71–73% smaller volume`).
3. **`Decision Matrix/uwb module decision matrix.md:93, 130` & `Decision Matrix/uwb hardware selection summary.md:59`:** Note `38 MHz @ 1.8 V VDD1` (`DW3000` Table 19: `36 MHz` max / `20 MHz` CRC).
4. **Section 5 URLs (`uwb module decision matrix.md:130–143` & `uwb transceiver ic decision matrix.md:124, 127–128`):** Upgrade the 14 unlinked/generic datasheet, product, wiki, and PCN links listed in Section 1.3A above using the exact verified URLs from `m1_1_r2`, `m1_2_r2`, `survey_2`, and `survey_3`.

---

## 5. Verification Method

Run from `/home/ayman/OneDrive/Year 3/Third Year Project/Code`:
1. **Confirm `DW3000 DS v1.1` Fig. 37 vs Fig. 38:**
   ```bash
   grep -n "Figure 3[78]:" /tmp/uwb_m1_2_r2/DW3000_C3294486.txt
   ```
2. **Confirm `ISP3080-UX`, `Type 2AB`, and Court Diagonal Math:**
   ```bash
   python3 -c '
   import math
   print("ISP3080 area red vs DWM3000:", round((1 - (12*12)/(22.7*13.0))*100, 2), "%")
   print("ISP3080 area red vs BU03:   ", round((1 - (12*12)/(23.0*13.0))*100, 2), "%")
   print("ISP3080 vol  red vs DWM3000:", round((1 - (12*12*1.5)/(22.7*13.0*2.69))*100, 2), "%")
   print("ISP3080 vol  red vs BU03:   ", round((1 - (12*12*1.5)/(23.0*13.0*2.50))*100, 2), "%")
   print("Diagonals:", [round(math.hypot(l,w), 3) for l,w in [(40,20),(44,22),(36,18),(30,15),(53*0.9144,25*0.9144)]])
   '
   ```
3. **Invalidation Conditions:** Any change to module/IC dimensions, Section 5 links, or `Decision Matrix/uwb *.{csv,md}` score values requires re-running the geometry checks and `teamwork_reviewer_m1_2/verify_audit.py`.
