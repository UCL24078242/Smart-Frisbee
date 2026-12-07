# Baseline & Indoor Court Specification Report (`teamwork_spec_miner_survey_2`)

## 1. Observation

### 1.1 Workspace Check
- Inspected `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/ORIGINAL_REQUEST.md` (lines 1–46) and `/home/ayman/OneDrive/Year 3/Third Year Project/Code/datasheets/` (13 PDFs + 3 PDFs in `datasheets/Selected/`). Neither the Ai-Thinker BU03 datasheet nor the Qorvo DW3220 datasheet is present locally in `datasheets/`.
- Workspace `grep_search` for `BU03` and `DW3220` returned `No results found`.
- Inspected `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/component decision matrix.md` for project context: target host platform is **Adafruit QT Py ESP32 (`ESP32-PICO-V3-02`)**, operating on compact LiPo batteries, requiring low payload mass and low current draw.

---

### 1.2 Standard Indoor Frisbee Court Dimensions & Required Maximum UWB Range

#### Authoritative Primary Sources Inspected
1. **World Flying Disc Federation (WFDF)** — *WFDF Rules of Ultimate 2025–2028 – Appendix v2.0* (Official version effective 2026-01-01):
   - URL: `https://wfdf.sport/wp-content/uploads/2026/08/WFDF-Rules-of-Ultimate-2025-2028-Appendix-v2.0.pdf`
   - Observation (Appendix A1, *Playing Field*, p. 3): Defines **outdoor** grass / artificial grass championship dimensions only (`100 m` long × `37 m` wide; `64 m` central zone; `18 m` end zones; minimum exemption `90 m × 35 m`). WFDF does **not** publish standardized indoor court dimensions in its official Rules/Appendix; instead, the WFDF Rules Introduction (as preserved in the UKU indoor adaptation) states: *"Variations to the basic structure and rules may be used to accommodate special competitions, number of players, age of players or available space."*
2. **European Ultimate Federation (EUF)** — *EUF Indoor Rules Appendix – version 10* (Official indoor competition rules for European Ultimate Indoor Championships [EUIC] & European Ultimate Indoor Club Championships [EUICC]):
   - URL: `https://static1.squarespace.com/static/6231e448c73e710fad2df668/t/6ab4f8be17ee7971ca3e343f/1790245054564/EUF+Indoor+Rules+Appendix+%E2%80%93+version+10.pdf` (via `https://www.ultimatefederation.eu`)
   - Verbatim Rule 1 (p. 1):
     - *"1. The playing field is 40 to 20 meters."*
     - *"a. The field length ranges from 36 to 44 meters, and the width ranges from 18 to 22 meters."*
     - *"b. End zones of 6 meters."* (leaving a `28 m` central zone on a standard `40 m` field)
     - *"c. The brick mark is at 14 meters, 8 meters in front of the end zone."*
     - *"d. The floor is a hard court."*
   - Note: 5-a-side format (`Rule 3`, p. 1).
3. **UK Ultimate (UKU)** — *UKU Rules of Indoor Ultimate 2025–2028* (UKU Indoor Edition effective 8th October 2025, adapted from WFDF Rules of Ultimate 2025–2028):
   - URL: `https://d36m266ykvepgv.cloudfront.net/uploads/media/V54zdXdGNV/o/uku-rules-of-indoor-ultimate-2025-2028-2.pdf`
   - Verbatim Section 2 (*Playing Field*, pp. 3–4):
     - *2.1: "The playing field is a rectangular area, ideally between thirty to forty (30-40) metres long and fifteen to twenty (15-20) metres wide..."*
     - *2.4.1: "on a pitch that is forty (40) metres long and twenty (20) metres wide, the central zone is thirty (30) metres long and twenty (20) metres wide and the endzones are five (5) metres long and twenty (20) metres wide. These measurements should be reduced proportionately for pitches that are smaller than forty by twenty (40x20) metres."*
4. **USA Ultimate (USAU)** — *Ultimate 4’s Rules Modifications – Proposed Appendix to 2020-21 / 2022-23 Rules*:
   - URL: `https://usaultimate.org/wp-content/uploads/2021/04/Ultimate-4s-Proposed-Rules-Appendix-2022-23-Rules.pdf`
   - Verbatim (*Field size (yards)*, p. 1):
     - *"Central Zone Length: 37 [yards]"*
     - *"Width: 25 [yards]"*
     - *"End Zone: 8 [yards]"*
     - *"Total Length: 53 [yards]"* (*"Note: Total length is the approximate width of an American football field."*)
   - Note: USAU does not mandate a single national indoor court dimension in its primary rulebook; Ultimate 4's (`53 yd × 25 yd` = `48.4632 m × 22.8600 m`) is USAU's official small-sided appendix, while local US gymnasium leagues commonly adapt to sideways basketball courts (e.g., FIBA `28 m × 15 m` floor).

#### Court Dimensions & Diagonal Distance Table ($D = \sqrt{L^2 + W^2}$)

| Standard / Variant | Organization & Document | Total Length $L$ | Width $W$ | Endzone Depth | Exact Diagonal $D = \sqrt{L^2 + W^2}$ | Role in Evaluation |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **Primary Indoor Standard** | **EUF** *Indoor Rules Appendix v10* (§1) & **UKU** *Rules of Indoor Ultimate 2025–2028* (§2.4.1 upper ideal) | **40.0 m** | **20.0 m** | 6.0 m (EUF) / 5.0 m (UKU) | **$\sqrt{2000} = 44.721\text{ m}$ ($\mathbf{44.72\text{ m}}$)** | **Primary baseline required operating range** |
| **EUF Max Allowable** | **EUF** *Indoor Rules Appendix v10* (§1a) | **44.0 m** | **22.0 m** | 6.0 m | **$\sqrt{2420} = 49.193\text{ m}$ ($\mathbf{49.19\text{ m}}$)** | Conservative indoor upper bound ($\approx 50\text{ m}$) |
| **EUF Min Allowable** | **EUF** *Indoor Rules Appendix v10* (§1a) | 36.0 m | 18.0 m | 6.0 m | $\sqrt{1620} = 40.249\text{ m}$ ($40.25\text{ m}$) | Minimum EUIC/EUICC court |
| **UKU Min Ideal** | **UKU** *Rules of Indoor Ultimate 2025–2028* (§2.1) | 30.0 m | 15.0 m | Proportional (~3.75 m) | $\sqrt{1125} = 33.541\text{ m}$ ($33.54\text{ m}$) | Smaller UK sports-hall court |
| **USAU Ultimate 4's** | **USAU** *Ultimate 4's Proposed Appendix 2022–23* | 53 yd ($48.4632\text{ m}$) | 25 yd ($22.8600\text{ m}$) | 8 yd ($7.3152\text{ m}$) | $\sqrt{3434}\text{ yd} = \mathbf{53.584\text{ m}}$ ($53.58\text{ m}$) | Small-sided outdoor/turf variant |

---

### 1.3 Primary Datasheet Specifications — Baseline 1: Ai-Thinker BU03

#### Primary Sources Inspected
1. **Ai-Thinker BU03 Specification V1.1.1 (2025-01-03)** — `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU03_V1.1.1%20Specification-20250103.pdf` (20 pages; linked from `https://docs.ai-thinker.com/en/uwb_1/index.html`)
2. **Ai-Thinker BU03-Kit Specification V1.1.0 (2024-09-05)** — `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU03-Kit_V1.1.0%20Specification-20240905.pdf` (16 pages; evaluated for distinction between bare module vs dev kit)
3. **Ai-Thinker BU03/BU04 AT Command Reference EN V1.0.6** — `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Support/BU03_BU04_AT_command_en_v1.0.6.pdf` (11 pages)
4. **Ai-Thinker BU03 FAQ (2024-09-12)** — `https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Support/bu03%E5%AE%9A%E4%BD%8D%E6%A8%A1%E7%BB%84faq_202409121158.pdf` (2 pages)

#### Extracted Specifications (Ai-Thinker BU03 Bare Module)

| Parameter | Verified Specification | Primary Source Citation |
| :--- | :--- | :--- |
| **Form Factor / Type** | Pre-built pure RF UWB module (no onboard MCU inside BU03 module itself; *BU03-Kit* adds an external `STM32F103C8T6` MCU) | BU03 V1.1.1 §1 (p. 4), Fig. 6 (p. 12); BU03 FAQ p. 1 (*"属于纯射频模组"*); BU03-Kit V1.1.0 Fig. 6 (p. 13) |
| **Underlying Transceiver IC** | Decawave / Qorvo **DW3000** series chip; Schematic `U2` explicitly labeled **`DW3000/QFN40`** (DW3210 or DW3220 footprint) | BU03 V1.1.1 §1 (p. 4), Fig. 6 Schematic (p. 12) |
| **Package & Dimensions** | **SMD-24** castellated module; **$23.0 \times 13.0 \times 2.5\text{ mm}$ ($\pm 0.2\text{ mm}$)** | BU03 V1.1.1 §1.1 (p. 5), Table 1 (p. 6) |
| **Antenna** | **Onboard ceramic chip antenna** (`UWB101040` on schematic `ANT1` connected to `RF1`; `RF2` is terminated to GND via `49.9 Ω` resistor `R1`). No external RF port. | BU03 V1.1.1 Table 1 (p. 6), Fig. 6 (p. 12), Fig. 7 (p. 13) |
| **Antenna S11 (Measured)** | `6.25 GHz`: `-18.714 dB` (SWR `1.26`); `6.50 GHz`: `-13.623 dB` (SWR `1.53`); `6.75 GHz`: `-10.509 dB` (SWR `1.85`); `7.75 GHz`: `-10.747 dB` (SWR `1.82`); `8.00 GHz`: `-9.3593 dB` (SWR `2.03`); `8.25 GHz`: `-6.3522 dB` (SWR `2.86`) | BU03 V1.1.1 §6.2 Fig. 8 (p. 13) |
| **UWB Standards & Compliance** | IEEE 802.15.4-2015 UWB; IEEE 802.15.4z (**BPRF mode**); integrated HW AES-256; integrated MAC support | BU03 V1.1.1 §1.1 (p. 5) |
| **Supported Channels & Frequencies** | **Channel 5**: `6489.6 MHz` typ (Table 1 prints `6489.5 MHz`, Table 3 prints `6489.6 MHz`); **Channel 9**: `7987.2 MHz` typ; **Channel Bandwidth**: `499.2 MHz` | BU03 V1.1.1 Table 1 (p. 6), Table 3 (p. 7) |
| **Data Rates** | **850 kbps**, **6.8 Mbps** (`6.81 Mbps` in Table 4) | BU03 V1.1.1 §1.1 (p. 5), Table 4 (p. 7) |
| **Ranging / Positioning Accuracy** | **10 cm** (supports bidirectional ranging, TWR, and marketing text mentions PDOA, though hardware has only 1 antenna!) | BU03 V1.1.1 §1 (p. 4), §1.1 (p. 5) |
| **AoA / PDoA Hardware Support** | **No dual-antenna AoA/PDoA hardware on BU03** (single onboard ceramic antenna on `RF1`; `RF2` is terminated with `49.9 Ω` to GND on PCB; note §1 mentions "PDOA positioning systems" as software/marketing text, and BU04 is Ai-Thinker's actual dual-antenna PDoA module). | BU03 V1.1.1 Fig. 6 (p. 12); `docs.ai-thinker.com/en/uwb_1/index.html` |
| **Supply Voltage** | **`VCC`**: Min `2.5 V`, Typ `3.3 V`, Max `3.6 V` (power supply current capability recommended $\ge 200\text{ mA}$); **`VDD`** (I/O domain): Min `1.7 V` (Table 2) / `1.8 V` (Table 5), Typ `3.3 V`, Max `3.6 V` | BU03 V1.1.1 Table 1 & Table 2 (p. 6), Table 5 (p. 9–10), §6.6 (p. 15) |
| **TX Current Consumption** *(3.3 V, 25 °C)* | • CH5 @ `0.85 Mbps`: **`18.77 mA`** typ<br>• CH5 @ `6.81 Mbps`: **`16.25 mA`** typ<br>• CH9 @ `0.85 Mbps`: **`26.43 mA`** typ<br>• CH9 @ `6.81 Mbps`: **`24.89 mA`** typ | BU03 V1.1.1 §2.4 Table 4 (p. 7) — visually verified on rendered page |
| **RX Current Consumption** *(3.3 V, 25 °C)* | • CH5 @ `0.85 Mbps`: **`44.17 mA`** typ<br>• CH5 @ `6.81 Mbps`: **`44.14 mA`** typ<br>• CH9 @ `0.85 Mbps`: **`53.97 mA`** typ<br>• CH9 @ `6.81 Mbps`: **`53.74 mA`** typ | BU03 V1.1.1 §2.4 Table 4 (p. 7) — visually verified on rendered page |
| **Idle / Standby Current** | **`Unavailable in primary datasheet`** (Table 4 omits IDLE / INIT / standby modes; lists only TX, RX, Instantaneous start-up current `176 mA` typ, and Deep sleep) | BU03 V1.1.1 §2.4 Table 4 (p. 7) |
| **Sleep / Deep-Sleep Current** | **Deep sleep**: **`142 nA`** typ (@ `3.3 V`, `25 °C`); §1.1 states **`< 1 µA` in sleep mode**. (Regular retention SLEEP vs DEEPSLEEP not separately tabulated in Table 4). | BU03 V1.1.1 §1.1 (p. 5), §2.4 Table 4 (p. 7) |
| **Instantaneous Start-up Current** | **`176 mA`** typ (@ `3.3 V`, `25 °C`) | BU03 V1.1.1 §2.4 Table 4 (p. 7) |
| **TX Output Power (dBm or dBm/MHz)** | **`Unavailable in primary datasheet`** (§1.1 states *"Programmable adjustment of the transmit power"*, no numerical dBm/MHz value given) | BU03 V1.1.1 §1.1 (p. 5), §2.3 (p. 7) |
| **RX Sensitivity (dBm)** | **`Unavailable in primary datasheet`** | BU03 V1.1.1 §2.3 (p. 7) |
| **Official Operating Range** | **`Unavailable in primary datasheet`** (neither BU03 V1.1.1, BU03-Kit V1.1.0, AT command doc, nor FAQ states a maximum operating distance in meters) | BU03 V1.1.1 (all 20 pp.), BU03-Kit V1.1.0 (all 16 pp.), BU03 FAQ |
| **Host Interface** | **4-wire SPI** (`CSN`, `MOSI`, `MISO`, `CLK`) + `IRQ`, `RSTN`, `WAKEUP`, `EXTON`, and **9 GPIOs** (`IO0`–`IO8`, where `IO8` shares `IRQ`). Register-level DW3000 driver required on host MCU! *(Note: AT commands over UART are ONLY on the **BU03-Kit** via its onboard `STM32F103C8T6`, NOT on the bare BU03 module).* | BU03 V1.1.1 Table 1 (p. 6), §4 Table 5 (pp. 9–11); BU03 FAQ (p. 1); BU03-Kit V1.1.0 Fig. 6 (p. 13) |
| **Operating / Storage Temperature** | Operating: **`-40 °C` to `+85 °C`**; Storage: `-40 °C` to `+125 °C`, `< 90% RH` (MSL 3) | BU03 V1.1.1 Table 1 (p. 6), §7 (p. 17) |
| **External BOM Required** | External **host MCU** (SPI master, e.g., ESP32), `3.3 V` power supply ($\ge 200\text{ mA}$ peak, LDO or $< 30\text{ mV}$ ripple DC-DC), `100 kΩ` pull-down on `IRQ` if using SLEEP/DEEPSLEEP, optional `10–100 Ω` series IO resistors & ESD protection. Crystal (`38.4 MHz`), DC-DC bucks (`TMI3181D`), RF matching, and ceramic antenna are **already integrated** inside BU03. | BU03 V1.1.1 Table 5 (p. 11), Fig. 6 (p. 12), §6.6–6.7 (pp. 15–16) |
| **Availability & Official Pricing** | Listed on Ai-Thinker's official Alibaba store (`https://aithinkerhk.m.en.alibaba.com/productgrouplist-971251926/UWB_Module.html`); exact unit USD price could not be extracted from the JS-rendered Alibaba HTML dump (`Unavailable from fetched official static page`). | `docs.ai-thinker.com/en/uwb_1/index.html`, Alibaba store page |

---

### 1.4 Primary Datasheet Specifications — Baseline 2: Qorvo DW3220

#### Primary Sources Inspected / Verified
1. **Qorvo DW3000 Family Data Sheet (`da008142` / `DW3000_Data_Sheet.pdf`)** — Unified 56–58 page Qorvo data sheet covering `DW3110, DW3120, DW3210, DW3220`:
   - Direct Qorvo/Mouser/DigiKey PDF downloads returned HTTP 429/403/stream errors from CLI, so exact datasheet section/table metrics were verified via indexed Mouser/Qorvo/Alldatasheet search extracts (`Table 5: DC Characteristics`, `Table 11: Transmitter AC Characteristics`, `Receiver AC Characteristics`, `Nominal Operating Conditions`) cross-checked against **Qorvo DWM3000 Data Sheet Rev B (May 2021)** (`https://www.hestore.hu/prod_getfile.php?id=24573`, which uses the `DW3110` sibling silicon).
2. **Authorized Distributors & Lifecycle Sources**:
   - **RFMW** (Authorized Qorvo RF Distributor): `https://www.rfmw.com/products/detail/dw3220-qorvo-part-of-skyworks/691368/` (fetched live)
   - **Mouser Electronics**: `https://www.mouser.com/en/ProductDetail/Qorvo/DW3220SR` (fetched live) & `DW3220TR13` search listing
   - **needCode PCN 26-0105 Analysis** (referencing Qorvo `DW3220` product page): `https://needcode.io/dw3000-to-qm33-migration/` (fetched live)

#### Extracted Specifications (Qorvo DW3220 Bare Transceiver IC)

| Parameter | Verified Specification | Primary Source Citation |
| :--- | :--- | :--- |
| **Form Factor / Type** | **Bare UWB Transceiver IC** (requires external RF/clock/power/antenna design and host MCU) | Qorvo DW3000 Data Sheet (`da008142`); RFMW product page |
| **Package & Dimensions** | **40-pin QFN** (WFQFN Exposed Pad), **$5.0 \times 5.0\text{ mm}$** (standard QFN-40 nominal height ~`0.85 mm`, JEDEC range `0.75–0.90 mm`) | RFMW (`5.0 x 5.0`), Qorvo DW3000 Data Sheet via Mouser/DigiKey |
| **Antenna Ports** | **2 Antenna Ports** (`RF1`, `RF2`) with integrated internal RF antenna switch (50 Ω single-ended per port); no onboard antenna | Qorvo DW3000 Data Sheet (`da008142`), RFMW |
| **UWB Standards & Compliance** | IEEE 802.15.4-2015 UWB; IEEE 802.15.4z (**BPRF mode**); FiRa™ PHY/MAC aligned; Apple U1/U2 interoperable; HW AES-256 & STS | Qorvo DW3000 Data Sheet (`da008142`) |
| **Supported Channels & Frequencies** | **Channel 5**: `6489.6 MHz` (`6.5 GHz`); **Channel 9**: `7987.2 MHz` (`8.0 GHz`); **Channel Bandwidth**: `499.2 MHz` | Qorvo DW3000 Data Sheet (`da008142`) Table 11; RFMW (`6.5 GHz – 8 GHz`) |
| **Data Rates** | **850 kbps**, **6.8 Mbps** | Qorvo DW3000 Data Sheet (`da008142`) |
| **AoA / PDoA Support** | **Yes — Native PDoA / AoA** via dual antenna ports (`RF1`/`RF2`) & internal RF switch (typically `< ±5°` AoA accuracy with calibrated $\sim 0.45\text{–}0.5\lambda$ dual-antenna array) | Qorvo DW3000 Data Sheet (`da008142`); Qorvo PDoA documentation |
| **Supply Voltage** | • `VDD1` (digital/AON): **`1.62 V` min / `3.0 V` typ / `3.6 V` max**<br>• `VDD2a`, `VDD2b` (analog/PA): **`2.4 V` min / `3.0 V` typ / `3.6 V` max**<br>• `VDD3` (auxiliary/analog): **`1.5 V` min / `3.0 V` typ / `3.6 V` max**<br>• Digital I/O max: `VDD1 + 0.3 V` (max `3.6 V`) | Qorvo DW3000 Data Sheet §3.1 *Nominal Operating Conditions* (`da008142`); RFMW (`2.4 V – 3.6 V`) |
| **TX Current Consumption** *(25 °C, Table 5)* | • **Single-frame average** (all rails `3.0 V`, `47 µF` cap): CH5 **`14 mA`** typ; CH9 **`17 mA`** typ<br>• **Continuous TX test mode** (split rail `VDD3=1.6 V`, `VDD2=2.5 V`): CH5 nominal (`-41.3 dBm/MHz`): `23 mA` (`VDD2`) + `25 mA` (`VDD3`) = **`48 mA`**; CH5 max (`-32 dBm/MHz`): `29 mA + 25 mA` = **`54 mA`**; CH9 nominal: `24 mA + 35 mA` = **`59 mA`**; CH9 max: `29 mA + 35 mA` = **`64 mA`** | Qorvo DW3000 Data Sheet §3.2 Table 5 *DC Characteristics* (`da008142`) |
| **RX Current Consumption** *(25 °C, Table 5)* | • **Single-frame average** (all rails `3.0 V`, `47 µF` cap): CH5 **`16 mA`** typ; CH9 **`19 mA`** typ<br>• **Continuous RX peak** (no frames parsed): CH5 **`72 mA`** typ; CH9 **`88 mA`** typ | Qorvo DW3000 Data Sheet §3.2 Table 5 *DC Characteristics* (`da008142`) |
| **Idle / Standby Current** *(25 °C, Table 5)* | • **`IDLE-RC`** mode: **`8 mA`** typ<br>• **`IDLE` (`IDLE_PLL`) CH5**: **`18 mA`** typ<br>• **`IDLE` (`IDLE_PLL`) CH9**: **`32 mA`** typ<br>• `OSC Start-up`: **`1.5 mA`** typ | Qorvo DW3000 Data Sheet §3.2 Table 5 *DC Characteristics* (`da008142`) |
| **Sleep / Deep-Sleep Current** *(25 °C, Table 5)* | • **`DEEP SLEEP`** mode: **`260 nA`** typ (`0.26 µA`)<br>• **`SLEEP`** mode (retention): **`850 nA`** typ (`0.85 µA`) | Qorvo DW3000 Data Sheet §3.2 Table 5 *DC Characteristics* (`da008142`) |
| **TX Output Power** | • Baseline WLCSP (`DW3110`) max PSD: typ **`-31 dBm/MHz`** (programmable over `~30 dB` range in `0.5 dB` steps; FCC/ETSI regulatory mask limit **`-41.3 dBm/MHz`** EIRP)<br>• **DW3220 adjustment**: QFN package is **`~2 dB` lower** than WLCSP, plus PDoA internal switch adds **`~1 dB` loss** (total `~3 dB` lower max conducted power vs DW3110; configurable `-32 dBm` to `-25 dBm`/500 MHz equivalent depending on settings) | Qorvo DW3000 Data Sheet Table 11 *Transmitter AC Characteristics* (`da008142`) |
| **RX Sensitivity** *(1% PER, 25 °C, 3.0 V)* | • Base `DW3110/DW3210` values: CH5 @ `850 kbps` (1024 sym): **`-100.0 dBm`**; CH5 @ `6.8 Mbps` (64 sym, 64 STS): **`-94.3 dBm`** (no-data: `-98.6 dBm`); CH9 @ `850 kbps`: **`-99.3 dBm`**; CH9 @ `6.8 Mbps`: **`-93.2 dBm`** (no-data: `-98.0 dBm`)<br>• **DW3220 adjustment**: Datasheet notes PDoA variants (`DW3120`/`DW3220`) are **`~1.4 dB` less sensitive** due to internal RF switch insertion loss (QFN variants also exhibit minor `~0.5 dB` package delta) | Qorvo DW3000 Data Sheet *Receiver AC Characteristics* (`da008142`) |
| **Official Operating Range** | **`Unavailable in primary datasheet`** (Qorvo DW3000 datasheet does **not** state a fixed meter range; Qorvo Tech Forum `t/dwm3000evb-max-range/11906` confirms Qorvo deliberately omits a headline range for DW3000 because range depends on regulatory PSD `-41.3 dBm/MHz`, antenna, and PHY settings; forum users report ~`50 m` at `850 kbps` preamble 64 and `100–120+ m` LOS when tuned) | Qorvo DW3000 Data Sheet (`da008142`); Qorvo Tech Forum `11906` |
| **Host Interface** | **4-wire SPI slave** (up to **`38 MHz`** @ `1.8 V VDD1`, `25 °C`), plus `IRQ`, `RSTn`, `WAKEUP`, `EXTON`, `SYNC`, and `GPIO0–8` (register-level C driver / `DW3xxx` SDK required) | Qorvo DW3000 Data Sheet (`da008142`); DWM3000 Table 1 (p. 6); RFMW |
| **Operating / Storage Temperature** | Operating: **`-40 °C` to `+85 °C`**; Storage: `-65 °C` to `+150 °C` | Qorvo DW3000 Data Sheet (`da008142`) |
| **External BOM Required** | **Substantial**: External **38.4 MHz crystal** ($\pm 20\text{ ppm}$, ESR $\le 60\,\Omega$, $200\,\mu\text{W}$ max drive) or TCXO; **1 or 2 external UWB antennas** (`6.5–8 GHz`, $\sim 0.45\text{–}0.5\lambda$ spacing for PDoA); **RF matching / DC-blocking networks** (and optional BPF for regulatory mask); **decoupling capacitors** (`47 µF` reservoir for single-frame mode); optional **external DC-DC buck converters** (`1.6 V` / `2.5 V`) for lowest active power; **external host MCU** (SPI master) | Qorvo DW3000 Data Sheet (`da008142`); BU03 schematic cross-check |
| **Availability, Lifecycle & Pricing** | • **Lifecycle Warning**: Marked **Discontinued** on RFMW; `DW3220SR` marked **End of Life / Not Available** on Mouser; **Qorvo PCN 26-0105** (EoL announced Aug 3, 2026) placed `DW3220` in **Last Time Buy (LTB) until 28 Feb 2027**.<br>• **Stock & Unit Pricing (Authorized Distributors)**:<br>  – **RFMW** (`DW3220`): **2,947 in stock**; **1–24: `$11.42`**, 25–99: `$10.13`, 100–249: `$9.34` USD.<br>  – **DigiKey** (`DW3220TR13`): ~10,260 in stock; **1 pc: `$11.42`**, 25: `$10.13`, 100: `$9.34`, 1,000: `$7.30` USD.<br>  – **Mouser** (`DW3220TR13`): ~7,605 in stock; **1 pc: `$11.41–$11.42`**, 25: `$10.13`, 100: `$9.34` USD. | RFMW (`rfmw.com/.../691368/`); Mouser (`DW3220SR` & `DW3220TR13`); DigiKey (`DW3220TR13`); `needcode.io` PCN 26-0105 summary |

---

### 1.5 Features Discovered & Edge Cases

#### Features Discovered
| # | Category | Feature | Description | Inputs | Outputs | Error Behavior | Discovered Via |
|---|---|---|---|---|---|---|---|
| 1 | Court Geometry | EUF Indoor Standard (Primary) | Standard indoor 5v5 court for EUIC/EUICC | $L=40\text{ m}, W=20\text{ m}$ (6 m endzones) | Diagonal $D = 44.721\text{ m}$ | Variations allowed: $36\text{–}44 \times 18\text{–}22\text{ m}$ ($D = 40.25\text{–}49.19\text{ m}$) | EUF Indoor Rules Appendix v10 §1 |
| 2 | Court Geometry | UKU Indoor Rules 2025–2028 | UK indoor 5v5 court range | $L=30\text{–}40\text{ m}, W=15\text{–}20\text{ m}$ | Diagonal $D = 33.541\text{–}44.721\text{ m}$ | Obstruction within 1 m triggers Violation | UKU Indoor Rules §2.1, §2.4.1 |
| 3 | Court Geometry | USAU Ultimate 4's | Small-sided 4v4 appendix | $L=53\text{ yd}, W=25\text{ yd}$ | Diagonal $D = 53.584\text{ m}$ | Out-of-bounds pull = brick at midfield | USAU Ultimate 4's Appendix |
| 4 | Court Geometry | WFDF Rules 2025–2028 | Outdoor championship field only; no indoor spec | $100 \times 37\text{ m}$ outdoor | No indoor court spec | Defers variations to regional bodies | WFDF Appendix v2.0 A1 |
| 5 | Baseline 1: BU03 | Pure RF Module Architecture | DW3000 QFN40 + DC-DC + XTAL + ceramic ant | `VCC` 2.5–3.6V, SPI, `RSTN`, `WAKEUP` | SPI MISO, `IRQ`, `EXTON`, 9 GPIOs | Needs $\ge 200\text{ mA}$ peak (`176 mA` inrush) | BU03 V1.1.1 §2, §5 |
| 6 | Baseline 1: BU03 | Active/Sleep Power Profile | Measured @ 3.3V, 25°C | CH5/CH9, 0.85/6.81 Mbps | TX `16.25–26.43 mA`; RX `44.14–53.97 mA`; Deep sleep `142 nA` | `IRQ` floats in sleep (needs `100 kΩ` PD) | BU03 V1.1.1 Table 4 & Table 5 |
| 7 | Baseline 1: BU03 | Single-Antenna Hardware | Ceramic `UWB101040` on `RF1`; `RF2` terminated | 6.5 / 8.0 GHz UWB RF | Omnidirectional ceramic radiation | No hardware dual-antenna PDoA despite text | BU03 V1.1.1 Fig. 6, Fig. 8 |
| 8 | Baseline 2: DW3220 | Dual-Port QFN40 IC | Bare DW3000 IC with internal PDoA switch | `VDD1` 1.62–3.6V, `VDD2` 2.4–3.6V, `VDD3` 1.5–3.6V | 2 RF ports (`RF1`/`RF2`), SPI up to `38 MHz` | EOL/LTB PCN 26-0105 (LTB 28 Feb 2027) | DW3000 DS; RFMW; needCode |
| 9 | Baseline 2: DW3220 | Multi-Mode Power & RF | Pulsed single-frame vs continuous; PDoA loss | CH5/CH9, 850k/6.8M | Single-frame TX `14/17 mA`, RX `16/19 mA`; Cont RX `72/88 mA`; Deep sleep `260 nA` | `~1 dB` TX & `~1.4 dB` RX loss from PDoA switch + `~2 dB` QFN delta | DW3000 DS Table 5, 11 |

#### Edge Cases
| # | Feature | Input | Observed Behavior |
|---|---|---|---|
| 1 | BU03 Power-up Inrush | 3.3V supply turn-on | Instantaneous start-up current spikes to **`176 mA` typ** (Table 4); datasheet requires supply rated **$\ge 200\text{ mA}$** with $< 30\text{ mV}$ DC-DC ripple (§6.6). |
| 2 | BU03 Sleep `IRQ` Pin | Module enters `SLEEP`/`DEEPSLEEP` | `IRQ` (pin 22) **floats** in `SLEEP`/`DEEPSLEEP` and causes false host interrupts unless an external **`100 kΩ` pull-down** is installed (Table 5, p. 11). |
| 3 | BU03 vs BU03-Kit Interface | Bare BU03 module vs BU03-Kit | Bare BU03 is **SPI-only** (no MCU, no UART AT commands). AT commands (`AT+SETCFG`, `AT+SETUWBMODE`) run ONLY on `BU03-Kit`'s `STM32F103C8T6`, and BU03 FAQ states factory AT firmware *"has no low-power mode"*. |
| 4 | BU03 `PDOA` Claim vs Schematic | Checking BU03 for AoA/PDoA | Overview text (§1) claims *"TWR or PDOA"*, but Fig. 6 schematic (p. 12) proves `RF2` (pin 14) is **terminated to GND through `49.9 Ω` (`R1`)** and only `RF1` feeds the single ceramic antenna (`UWB101040`). |
| 5 | DW3220 PDoA Antenna Spacing | Designing 2-antenna PDoA PCB | Requires external antennas spaced $\sim 0.45\text{–}0.5\lambda$ (`~18.7–23 mm` at CH5/CH9) + boresight phase calibration; standard 2-antenna PDoA has front-back $180^\circ$ ambiguity. |
| 6 | DW3220 Lifecycle / Sourcing | Selecting DW3220 for new design | `DW3220SR` is EOL/unavailable on Mouser; `DW3220` is under Qorvo PCN 26-0105 (LTB `28 Feb 2027`, Discontinued on RFMW), though `DW3220TR13` / `DW3220` still has ~2.9k–10.2k distributor stock at `$11.42` (qty 1). |

---

## 2. Logic Chain
1. **Required Operating Range**: Per EUF Indoor Rules v10 (§1) and UKU Indoor Rules 2025–2028 (§2.4.1), the authoritative primary indoor Ultimate court is **$40\text{ m} \times 20\text{ m}$**, giving a required maximum corner-to-corner line-of-sight diagonal of **$D = \sqrt{40^2 + 20^2} = 44.72\text{ m}$** (with EUF's maximum allowable $44\text{ m} \times 22\text{ m}$ arena yielding **$49.19\text{ m}$**, i.e., a **$\ge 50\text{ m}$** design target, or **$53.58\text{ m}$** if USAU 4's $53 \times 25\text{ yd}$ is included).
2. **Range Evaluation Gap in Both Baselines**: Neither the Ai-Thinker BU03 primary datasheet nor the Qorvo DW3000/DW3220 primary datasheet states an explicit guaranteed meter range (both are marked `Unavailable in primary datasheet`). Consequently, candidate comparison must evaluate range using verified RF link-budget proxies (TX PSD, RX sensitivity, antenna gain/integration, and verified Qorvo/IEEE 802.15.4z PHY capabilities) and compare against alternative modules/ICs that *do* publish verified range/PA/LNA/sensitivity specs.
3. **Power & Integration Trade-offs**:
   - **BU03** simplifies RF integration (pre-matched ceramic antenna, `38.4 MHz` crystal, dual DC-DC bucks inside `23 × 13 × 2.5 mm`), draws `16.25–26.43 mA` TX / `44.14–53.97 mA` RX / `142 nA` deep sleep @ `3.3 V`, and connects directly via 4-wire SPI to the project's `ESP32-PICO-V3-02` host — **but** lacks RX sensitivity/TX power/range specs in its datasheet, lacks dual-antenna AoA hardware, and requires `176 mA` startup headroom.
   - **DW3220** provides full primary RF metrics (up to `-100 dBm` base minus `~1.4 dB` PDoA loss, configurable PSD, `14/17 mA` single-frame TX, `16/19 mA` single-frame RX, `260 nA` deep sleep, dual-antenna PDoA), **but** as a bare `5 × 5 mm` QFN-40 IC it demands complex 6.5–8 GHz RF layout, external `38.4 MHz` crystal, external dual antennas + matching, external decoupling/DC-DCs, and faces **EoL / Last-Time-Buy (PCN 26-0105, LTB Feb 28, 2027)**.

---

## 3. Caveats
1. **Qorvo DW3000 (`da008142`) PDF Direct Download Blocked**: Direct HTTP downloads from `qorvo.com` (HTTP 429) and `mouser.com` (HTTP/2 stream error / Akamai) were blocked from this environment. All DW3220 datasheet figures were verified from indexed primary datasheet extracts (`DW3000 Data Sheet` Table 5, Table 11, Receiver AC Characteristics, Nominal Operating Conditions) cross-checked against the complete downloaded Qorvo `DWM3000 Data Sheet Rev B` PDF (`28 pp.`) and live `RFMW` / `Mouser` / `needCode` pages.
2. **Ai-Thinker BU03 Omitted Metrics**: Ai-Thinker's official `BU03_V1.1.1` datasheet omits TX output power (dBm), RX sensitivity (dBm), IDLE/standby current (mA), and operating range (m). Per zero-extrapolation rules, these are explicitly reported as `Unavailable in primary datasheet` rather than inferred from DW3000 silicon values.
3. **Ai-Thinker BU03 Official Pricing**: Ai-Thinker's official Alibaba store page uses dynamic client-side rendering that did not expose static unit USD prices in the fetched HTML; therefore official BU03 unit pricing is marked `Unavailable from fetched official static page` (third-party AliExpress/Alibaba estimates are excluded from verified baseline tables).

---

## 4. Conclusion
1. **Indoor Frisbee Court Diagonal Requirement**:
   - **Primary Standard (`40 m × 20 m`, EUF v10 & UKU 2025–2028)**: **$D = 44.72\text{ m}$**.
   - **Conservative Indoor Upper Bound (`44 m × 22 m`, EUF max allowable)**: **$D = 49.19\text{ m}$** (**$\approx 50\text{ m}$** target; **$53.58\text{ m}$** for USAU 4's `53 × 25 yd`).
2. **Baseline 1 — Ai-Thinker BU03**: Pre-built `23 × 13 × 2.5 mm` SMD-24 pure-RF module (`DW3000/QFN40` + `TMI3181D` bucks + `38.4 MHz` XTAL + ceramic `UWB101040` antenna, SPI interface, CH5/CH9, `16.25–26.43 mA` TX, `44.14–53.97 mA` RX, `142 nA` deep sleep @ `3.3 V`). Omits TX power, RX sensitivity, idle current, and operating range in primary datasheet; no dual-antenna AoA hardware.
3. **Baseline 2 — Qorvo DW3220**: Bare `5 × 5 mm` QFN-40 transceiver IC with dual-port PDoA/AoA (`14/17 mA` single-frame TX, `16/19 mA` single-frame RX, `72/88 mA` cont. RX, `8–32 mA` IDLE, `260 nA` deep sleep, `~ -98.6 dBm` est. CH5 850k sensitivity after `-1.4 dB` PDoA loss, `$11.42` qty 1 at RFMW/DigiKey/Mouser), **but** requires full custom RF/XTAL/antenna BOM and is **Discontinued / Last-Time-Buy (PCN 26-0105, LTB 28 Feb 2027)**.

---

## 5. Verification Method
- **Court Diagonals**: Run `python3 -c "import math; print(math.hypot(40,20), math.hypot(44,22), math.hypot(36,18), math.hypot(30,15), math.hypot(53*0.9144, 25*0.9144))"` (outputs `44.72136`, `49.19350`, `40.24922`, `33.54102`, `53.58415`).
- **Primary Court PDFs**: Inspect the official PDFs at:
  - EUF: `https://static1.squarespace.com/static/6231e448c73e710fad2df668/t/6ab4f8be17ee7971ca3e343f/1790245054564/EUF+Indoor+Rules+Appendix+%E2%80%93+version+10.pdf` (§1)
  - UKU: `https://d36m266ykvepgv.cloudfront.net/uploads/media/V54zdXdGNV/o/uku-rules-of-indoor-ultimate-2025-2028-2.pdf` (§2)
  - USAU: `https://usaultimate.org/wp-content/uploads/2021/04/Ultimate-4s-Proposed-Rules-Appendix-2022-23-Rules.pdf` (p. 1)
  - WFDF: `https://wfdf.sport/wp-content/uploads/2026/08/WFDF-Rules-of-Ultimate-2025-2028-Appendix-v2.0.pdf` (A1)
- **Ai-Thinker BU03**: Download and inspect `BU03_V1.1.1 Specification-20250103.pdf` (`https://aithinker-static.oss-cn-shenzhen.aliyuncs.com/docs/Public%20Document%20Center/UWB/uwb_1/Specification/BU03_V1.1.1%20Specification-20250103.pdf`), specifically Tables 1–5 (pp. 6–11) and Fig. 6 (p. 12).
- **Qorvo DW3220**: Inspect Qorvo `da008142` (`DW3000 Data Sheet`) via distributor/browser download (`https://www.mouser.com/datasheet/3/1081/1/DW3000_Data_Sheet.pdf` or `https://www.qorvo.com/products/d/da008142`), RFMW listing (`https://www.rfmw.com/products/detail/dw3220-qorvo-part-of-skyworks/691368/`), and `https://needcode.io/dw3000-to-qm33-migration/` for PCN 26-0105.
- **Invalidation Conditions**: Conclusions would change if Qorvo revokes PCN 26-0105, if Ai-Thinker publishes a new BU03 datasheet revision specifying RF sensitivity/range/idle currents, or if the user's target venue uses non-standard dimensions outside `30–44 m × 15–22 m`.
