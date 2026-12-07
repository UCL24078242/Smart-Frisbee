# Project: Smart Frisbee UWB Hardware Selection & Decision Matrices

## Architecture & Context
- **Host Platform (from workspace survey)**: Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`), 3.3 V logic/supply (`3.0–3.6 V`), `SPI2 (HSPI)` / `SPI3 (VSPI)` / 3× `UART` / `I2C`. Note: STEMMA QT `I2C` (`GPIO 22 SDA`, `GPIO 19 SCL`) is already consumed by the custom `15.05 × 15.85 mm` 2-layer sensor PCB (`ICM-45686` + `MMC5983MA`).
- **Power System**: 1S `3.7 V` LiPo (`HPL402323-2C` with PCM, `100–300 mAh` class) charged via `MCP73831` (`4.20 V`, `≤1C / 250–400 mA`).
- **Mechanical & Environmental Envelope**: Total disc mass limit `175 g ± 10 g`; electronics recessed flush inside central 3D-printed hub with smooth contours (no protruding external antennas/pins); spin up to `7000°/s`, throws `10–25 m/s`, landing shocks `>16–30 g`.
- **UWB System Role**: Onboard frisbee UWB tag communicating with perimeter tripod anchors for 3D indoor spatial flight tracking.
- **Required Operating Range (Court Diagonal)**:
  - **Primary Indoor Standard** (EUF Indoor Rules Appendix v10 §1 & UKU Rules of Indoor Ultimate 2025–2028 §2.4.1): $L = 40.0\text{ m}, W = 20.0\text{ m} \Rightarrow D = \sqrt{40^2 + 20^2} = \mathbf{44.721\text{ m}}$ ($44.72\text{ m}$).
  - **Conservative Indoor Upper Bound** (EUF max allowable $44.0\text{ m} \times 22.0\text{ m}$): $D = \sqrt{44^2 + 22^2} = \mathbf{49.193\text{ m}}$ ($49.19\text{ m}$, $\approx 50\text{ m}$ design target).
  - **Additional Reference Variants**: EUF min ($36 \times 18\text{ m} \rightarrow 40.25\text{ m}$), UKU min ($30 \times 15\text{ m} \rightarrow 33.54\text{ m}$), USAU Ultimate 4's ($53 \times 25\text{ yd} \rightarrow 53.58\text{ m}$).

## Feature Inventory
| # | Feature / Requirement | Description | Milestone | Source |
|---|-----------------------|-------------|-----------|--------|
| 1 | Indoor Frisbee Court Range Derivation | Cite authoritative court specs (EUF/UKU/WFDF/USAU) & compute $\sqrt{L^2 + W^2}$ diagonal (`44.72 m` primary / `49.19 m` EUF max) | M1 | `ORIGINAL_REQUEST.md` R2, `survey_2` |
| 2 | Baseline 1: Ai-Thinker BU03 Evaluation | Primary datasheet verification (`BU03_V1.1.1` & Power Report), TX/RX/sleep/startup metrics, SPI-only bare module distinction, missing specs marked `Unavailable` | M1 | `ORIGINAL_REQUEST.md` R1, `survey_2` |
| 3 | Baseline 2: Qorvo DW3220 Evaluation | Primary datasheet verification (`DW3000 da008142`), TX/RX/idle/sleep metrics, RF sensitivity/PDoA delta, PCN 26-0105 EOL/LTB status | M1 | `ORIGINAL_REQUEST.md` R1, `survey_2` |
| 4 | Alternative Pre-Built UWB Modules & Breakouts | Primary datasheet research & scoring for DWM3000, ISP3080, Murata Type 2AB, DWM3001C, Reyax RYUW122, Ezurio Sera NX040, MinewSemi MS01SF1, Ai-Thinker BU04, and breakout boards (MikroE UWB 2 Click, DWM3000EVB, Makerfabs) | M1 | `ORIGINAL_REQUEST.md` R1, `survey_3` |
| 5 | Alternative Bare UWB Transceiver ICs & SoCs | Primary datasheet research & scoring for Qorvo DW3210, DW3110, DW3120, QM33110W, QM33120W, QM35825, Microchip ATA8352, Spark SR1020, plus documented NDA exclusions (NXP SR040/SR150/SR100T, Apple U1/U2, Chipsbank, GiantSemi) | M1 | `ORIGINAL_REQUEST.md` R1, `survey_3` |
| 6 | Decision Matrices & Power Efficiency Scoring | Paired `.csv` + `.md` matrices in `Decision Matrix/` matching workspace format (7 criteria = 100%, 1–5 scale 0.5 steps, normalized Power Efficiency criterion with quantitative vendor figures) | M1 | `ORIGINAL_REQUEST.md` R3, `survey_1` |
| 7 | Project Integration Alignment | Evaluate SPI/UART interface, 3.3 V compatibility, LiPo peak/average load, flush hub packaging, mass/footprint vs `ESP32-PICO-V3-02` & `175 g` disc | M1 | `ORIGINAL_REQUEST.md` R2, `survey_1` |
| 8 | Baseline Comparison Conclusion & Verification | Explicit conclusion on whether alternatives outperform BU03 and DW3220; independent arithmetic recalculation & primary-datasheet forensic audit | M1 | `ORIGINAL_REQUEST.md` AC, `survey_1–3` |

## Milestones
| # | Name | Scope | Dependencies | Status |
|---|------|-------|-------------|--------|
| M1 | UWB Primary Datasheet Verification, Decision Matrices & Hardware Selection | Complete Feature Inventory items 1–8 via single 2B iteration loop (3 Explorers/Spec Miners -> Worker -> 2 Reviewers -> 2 Challengers -> Forensic Auditor) | Phase 0 Survey (done) | DONE (`Decision Matrix/uwb module decision matrix.{csv,md}`, `uwb transceiver ic decision matrix.{csv,md}`, `uwb hardware selection summary.md`) |

## Code / Deliverable Layout
All deliverables must be placed in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/` matching existing naming & format conventions:
- `Decision Matrix/uwb module decision matrix.csv`
- `Decision Matrix/uwb module decision matrix.md`
- `Decision Matrix/uwb transceiver ic decision matrix.csv`
- `Decision Matrix/uwb transceiver ic decision matrix.md`
- `Decision Matrix/uwb hardware selection summary.md` (cross-category synthesis, court diagonal derivation, baseline comparison conclusion vs BU03 and DW3220, and integration roadmap)
