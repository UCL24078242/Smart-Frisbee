# UWB Hardware Selection Summary & Integration Roadmap

**Project:** Smart Frisbee High-Rate Spatial Flight & Spin Tracking System  
**Host Platform:** Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`), `3rd Year Project PCB` (`ICM-45686` + `MMC5983MA` on `Wire1` `GPIO 22/19`), `HPL402323-2C` 1S LiPo (`MCP73831` `4.20 V` / `250–400 mA`, `600 mA` `AP2112` LDO)  
**Deliverable Scope:** Cross-category synthesis of [`uwb module decision matrix.md`](./uwb%20module%20decision%20matrix.md) (14 pre-built modules/breakouts) and [`uwb transceiver ic decision matrix.md`](./uwb%20transceiver%20ic%20decision%20matrix.md) (10 bare ICs/SoCs + 7 NDA exclusions), authoritative indoor court diagonal derivation, explicit baseline verdict against **Ai-Thinker `BU03`** and **Qorvo `DW3220`**, and carrier-PCB integration roadmap.

---

## 1. Explicit Baseline Verdict: Do Better Options Exist Beyond `BU03` and `DW3220`?

**Yes — both baselines are decisively outperformed by active, commercially stocked alternatives in their respective decision matrices:**

| Category | Baseline Candidate | Baseline Rank & Score | Top Recommended Alternative(s) | Top Rank & Score | Score Delta | Primary Engineering Reasons Baseline Is Outperformed |
| :--- | :--- | :---: | :--- | :---: | :---: | :--- |
| **Cat. 1: Pre-Built Modules** | **Ai-Thinker `BU03`** | **Rank 6 / 14**<br>**`3.650 / 5.000` (`73.0%`)** | **1. Qorvo `DWM3000`**<br>**2. Insight SiP `ISP3080-UX`** | **Rank 1: `4.600` (`92.0%`)**<br>**Rank 2: `4.450` (`89.0%`)** | **+0.950 (`+19.0%`)**<br>**+0.800 (`+16.0%`)** | `BU03_V1.1.1` omits TX dBm, RX sensitivity, IDLE current, operating range, and mass (`Unavailable`); exhibits Ch9 antenna S11 degradation (`-9.36 dB` / `SWR 2.03` @ `8.00 GHz`, `-6.35 dB` / `SWR 2.86` @ `8.25 GHz`); spikes to **`176 mA`** at startup; has no hardware PDoA (`RF2` terminated `49.9 Ω` despite §1 text); and relies on Keysight frame-averaged TX (`16.25–26.43 mA`) while RX (`44.14–53.97 mA`) matches `DWM3000` continuous (`50–55 mA`). `DWM3000` delivers full `IDLE` (`12/20 mA`) / `260 nA` sleep transparency, `<2 ppm` crystal, and `>12,500` DigiKey/Mouser stock in the same `22.7×13 mm` `3.3 V` SPI form factor. |
| **Cat. 2: Bare ICs & SoCs** | **Qorvo `DW3220`** | **Rank 5 / 10**<br>**`4.025 / 5.000` (`80.5%`)** | **1. Qorvo `DW3210`**<br>**2. Qorvo `QM33110W`** | **Rank 1: `4.425` (`88.5%`)**<br>**Rank 2: `4.250` (`85.0%`)** | **+0.400 (`+8.0%`)**<br>**+0.225 (`+4.5%`)** | `DW3220` is placed into **EOL / Last-Time-Buy (`28 Feb 2027`) by Qorvo PCN 26-0105** (Discontinued on RFMW; `DW3220SR` EOL on Mouser) and suffers **`~1 dB` TX + `~1.4 dB` RX** insertion loss from an internal PDoA switch unneeded on a `7000°/s` spinning tag. `DW3210` retains the exact `5×5 mm QFN40` package and `3.3 V` SPI with **Active/Production lifecycle** and `+1 dB TX / +1.4 dB RX` link recovery (`-100.0 dBm` @ 850k); `QM33110W` adds `-102.6 dBm` (`97.6 dB` LB) and `210 nA` deep sleep in `WLCSP52`. |

*(Note: In Category 1, `DWM3001C` [`81.5%`], `RYUW122` [`79.0%`], and `Murata Type 2AB` [`75.5%`] also outscore `BU03`; in Category 2, `DW3110` [`84.0%`] and `QM33120W` [`83.0%`] also outscore `DW3220`.)*

---

## 2. Indoor Frisbee Court Dimensions & Required UWB Diagonal Range

WFDF's *Rules of Ultimate 2025–2028 Appendix v2.0* (Appendix A1, p. 3) specifies outdoor fields (`100 m × 37 m`) only and delegates indoor dimensions to regional federations. Authoritative indoor Ultimate competition rules establish the required corner-to-corner line-of-sight UWB diagonal $D = \sqrt{L^2 + W^2}$:

| Standard / Rulebook | Authoritative Citation | Length $L$ | Width $W$ | Exact Diagonal $D = \sqrt{L^2 + W^2}$ | Role in Hardware Evaluation |
| :--- | :--- | :---: | :---: | :---: | :--- |
| **Primary Indoor Standard** | **EUF** *Indoor Rules Appendix v10* (§1) & **UKU** *Rules of Indoor Ultimate 2025–2028* (§2.4.1) | **40.0 m** | **20.0 m** | **$\sqrt{2000} = \mathbf{44.721\text{ m}}$** (`44.72 m`) | **Primary required operating range** |
| **EUF Max Allowable** | **EUF** *Indoor Rules Appendix v10* (§1a) | **44.0 m** | **22.0 m** | **$\sqrt{2420} = \mathbf{49.193\text{ m}}$** (`49.19 m`) | **Conservative indoor design target ($\approx 50\text{ m}$)** |
| **EUF Min Allowable** | **EUF** *Indoor Rules Appendix v10* (§1a) | 36.0 m | 18.0 m | $\sqrt{1620} = 40.249\text{ m}$ (`40.25 m`) | Smaller championship court |
| **UKU Min Ideal** | **UKU** *Rules of Indoor Ultimate 2025–2028* (§2.1) | 30.0 m | 15.0 m | $\sqrt{1125} = 33.541\text{ m}$ (`33.54 m`) | Smaller UK sports-hall court |
| **USAU Ultimate 4's** | **USAU** *Ultimate 4's Proposed Rules Appendix 2022–23* (p. 1) | 53 yd (`48.4632 m`) | 25 yd (`22.8600 m`) | $\sqrt{3434}\text{ yd} = \mathbf{53.584\text{ m}}$ (`53.58 m`) | Small-sided turf/field variant |

### Court Range Compliance of Selected Hardware (Zero-Extrapolation Check)
- **Insight SiP `ISP3080-UX`:** Explicitly guarantees **`50 m`** open-field UWB range at high-rate **`6.8 Mbps` (`P128`, 1 m height)** with `-93 dBm` sensitivity and `2 dBi` integrated AiP — directly clearing both the `44.721 m` primary and `49.193 m` EUF max diagonals.
- **Qorvo `DWM3000` / `DW3210` / `QM33110W`:** Primary Qorvo datasheets omit a fixed meter distance (`Unavailable in primary datasheet`) because range depends on regulatory PSD (`-41.3 dBm/MHz` EIRP) and PHY data rate/preamble length. Instead, verified primary RF link budgets confirm **`86–98 dB`** (`DW3110`/`DW3210`, `-100.0 dBm` @ `850 kbps`, `-94.3 dBm` @ `6.8 Mbps`) and **`97.6 dB`** (`QM33110W`, `-102.6 dBm` @ `850 kbps`) — delivering **`7 dB` to `9.6 dB` more RX sensitivity** at `850 kbps` than `ISP3080`'s `-93 dBm` (`6.8 Mbps`) specification that already achieves `50 m`.
- **Reyax `RYUW122` (`100 m`):** Clears the diagonal on range (`-100 dBm`), **but** its `50 ms` UART AT response time caps updates at `≤ 20 Hz`, making it too slow for `55+ Hz` high-spin sports tracking (*Pino-Ortega & Rico-González 2020*).

---

## 3. Recommended System Architecture (Tag + Anchors + Bench Bring-Up)

| System Role | Recommended Hardware | Score / Price | Why Selected for This Project |
| :--- | :--- | :---: | :--- |
| **Primary Onboard Frisbee Tag** *(Fastest Integration, Lowest RF Risk)* | **Qorvo `DWM3000`** *(Module)* | **`4.600` (`92.0%`)**<br>`$23.62` (DigiKey) | Eliminates `6.5–8 GHz` RF layout, crystal matching, and `WLCSP` assembly risks while fitting flush (`22.7×13×2.69 mm`) on the carrier PCB with `QT Py ESP32 Pico` (`3.3 V` `HSPI`, `>100 Hz` polling). |
| **Miniaturized Module Alternative** *(If `12×12 mm` Hub Space Critical)* | **Insight SiP `ISP3080-UX`** *(Module)* | **`4.450` (`89.0%`)**<br>`~$22.43` (@500u) | Cuts UWB PCB footprint area by `~51%` (`~72%` smaller 3D volume, `12×12×1.5 mm`), verifies `50 m` @ `6.8 Mbps`, and integrates `2 dBi` AiP + `LIS2DE12` + `nRF52833` (requires custom nRF bridge firmware). |
| **Custom Bare-IC Tag Path** *(Only if Spinning Full RF Carrier PCB)* | **Qorvo `DW3210`** *(Bare IC)* | **`4.425` (`88.5%`)**<br>`$10.86` (DigiKey) | Active/Production `5×5 mm` `QFN40` with `+1 dB TX / +1.4 dB RX` link gain over `DW3220` and straightforward reflow/inspection compared to `QM33110W` (`WLCSP52`). |
| **Perimeter Tripod Anchors & Bench Eval** *(Off-Disc)* | **Qorvo `DWM3000EVB`** *(or `DWM3001CDK` / custom `QM33120W`)* | `$29.50` (DigiKey `~1k+` stock) | Affordable, stocked official Qorvo boards for `6–16` perimeter tripod anchors (*Pino-Ortega 2020*) and benchtop TWR/TDoA verification. Use `QM33120W` (`34,561` stock) on custom anchors if anchor-side AoA is desired. |

---

## 4. Project Integration Roadmap (`QT Py ESP32 Pico` + Carrier PCB + Hub)

### 4.1 GPIO & Bus Mapping on `Adafruit QT Py ESP32 Pico` (`ESP32-PICO-V3-02`)
`3rd Year Project PCB` (`15.05 × 15.85 mm`) occupies STEMMA QT `Wire1` (`GPIO 22 SDA1`, `GPIO 19 SCL1` @ `400 kHz`) for `ICM-45686` + `MMC5983MA`. All 11 castellated edge GPIOs operate at **`3.3 V` logic only** and accommodate `DWM3000` (or `DW3210`) SPI cleanly with 4–5 GPIOs to spare:

| QT Py Edge Pad | ESP32-PICO-V3-02 GPIO | Assigned UWB Function (`DWM3000` / `DW3210`) | Critical Hardware / Firmware Constraint |
| :--- | :---: | :--- | :--- |
| `SCK` | `GPIO 14` | `SPI_CLK` (`HSPI`) | Supports up to `38 MHz` (`@ 1.8 V VDD1, 25°C`, `DWM3000` Table 1 `t10`; `DW3000 DS v1.1` Table 19 `t10` specifies `36 MHz` max / `20 MHz` in SPI CRC mode) |
| `MISO` | `GPIO 12` | `SPI_MISO` (`HSPI`) | **BOOT STRAPPING (`MTDI`):** Internal pull-down (`0`) selects `3.3 V VDD_SDIO`. UWB `MISO` must stay Hi-Z at reset (do NOT add external pull-up, or remap `MISO` via ESP32 GPIO Matrix). |
| `MOSI` | `GPIO 13` | `SPI_MOSI` (`HSPI`) | Standard `3.3 V` CMOS |
| `A2` | `GPIO 27` | `SPI_CSn` | Dedicated chip-select; add a **`10–100 kΩ` external pull-up to `3.3 V`** so `CSn` cannot float low during `ESP32` reset/brownout and pull `MISO` (`GPIO 12 MTDI`) out of Hi-Z; leaves `GPIO 15` (`MTDO`) untouched |
| `A0` | `GPIO 26` | `IRQ` | Add optional **`100 kΩ` pull-down** (`DWM3000` Fig. 11 / `BU03` Table 5) to prevent floating sleep interrupts |
| `A1` | `GPIO 25` | `RSTn` | Open-drain / active-low hardware reset |
| `TX` | `GPIO 32` | `WAKEUP` | Hardware wake from `260 nA` `DEEP SLEEP` |
| `RX`, `A3`, `SDA/SCL` | `GPIO 7, 15, 4, 33` | Spare (4 pads free) | Available for `EXTON`, battery ADC divider, or `UART` debug *(verify `GPIO 7` board continuity on physical QT Py unit)* |

### 4.2 Power Budget & `600 mA` `AP2112` LDO Margin
- **Baseline Platform Load (`3.3 V`):** `ESP32-PICO-V3-02` draws `45.5 mA` normal active (`20–68 mA` CPU modem-sleep, up to **`205–370 mA`** during Wi-Fi TX bursts per `ESP32-PICO DS v1.5` Tables 19–20, p. 39), plus `ICM-45686` (`0.42 mA` @ 1600 Hz LN) and `MMC5983MA` (`0.45 mA` @ 7 meas/s BW=00, scaling with ODR per Note 1).
- **Selected `DWM3000` Load (`3.3 V`):** Continuous `40/45 mA` TX, `50/55 mA` RX, `12/20 mA` IDLE, `260 nA` Deep Sleep (using `DW3110` silicon with `14/16 mA` Ch5 `47 µF` single-frame average). Combined steady active draw (`~90–100 mA`) fits comfortably inside the `HPL402323-2C` (`100–300 mAh` class, `MCP73831` `250–400 mA` $\le 1\text{C}$ charge) and `600 mA AP2112` LDO, **provided Wi-Fi TX bursts (`370 mA`) are avoided or staggered during UWB ranging** (e.g., logging IMU+UWB to PSRAM/flash during flight and transmitting via Wi-Fi/BLE after landing).
- **Note on `QM35825` Rejection:** `QM35825` (`VDD5 = 1.2/1.8 V ONLY`) would require bidirectional voltage level shifters and an `ACT88329` PMIC on a 6-layer `0.1 mm` microvia PCB, making it incompatible with rapid `QT Py` integration.

### 4.3 Mechanical & Flush Central-Hub Packaging (`175 g ± 10 g`, `7000°/s`, `>16–30 g`)
1. **Carrier PCB Layout:** Design a compact central carrier PCB inside the rigid PLA/PETG hub holding `QT Py ESP32 Pico` (`22.0 × 17.9 × 5.9 mm`, `2.3 g`), `DWM3000` (`22.7 × 13.0 × 2.69 mm`), `MCP73831` charger, and `HPL402323-2C` LiPo, with `3rd Year Project PCB` (`15.05 × 15.85 mm`) connected via `STEMMA QT` / short headers.
2. **Antenna Keep-Out & Flush Contour:** Place `DWM3000`'s ceramic monopole at the carrier PCB edge observing the datasheet's **`10 mm` copper/ground keep-out** (`DWM3000 Rev B` §5–6, pp. 16–19), completely enclosed beneath the non-conductive PLA/PETG/EVA hub cap with zero protruding pins or external whips (`Risk_Assessment_Complete_Draft_COP_Aligned.md:177`), centered on the disc's rotational axis to minimize centrifugal imbalance at **`7000°/s`** (`19.44 Hz`).
