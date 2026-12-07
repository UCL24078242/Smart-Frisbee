# BRIEFING — 2026-11-21T11:10:00Z

## Mission
Comprehensive read-only survey of the Smart Frisbee project workspace (`Decision Matrix/`, `datasheets/`, `PCB/`, `Footprints/`, `Literature_Review/`, `esp32_pico_imu_telemetry/`, `prototype_thomas_code/`, `3D Prints/`, `Risk_Assessment_Draft_Smart_Frisbee.md`, `Risk Assessment/`) to ground UWB hardware selection and decision matrices in exact observed project files.

## 🔒 My Identity
- Archetype: explorer
- Roles: Workspace Explorer
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_explorer_survey_1/
- Original parent: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Milestone: Workspace Survey for UWB Hardware Selection

## 🔒 Key Constraints
- Read-only investigation — do NOT implement or modify any project files
- Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_explorer_survey_1/`
- Update `progress.md` as work progresses
- Do NOT estimate or extrapolate missing specs — report exact observed facts and file paths, or mark items as not present in workspace

## Current Parent
- Conversation ID: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Updated: 2026-11-21T11:10:00Z

## Investigation State
- **Explored paths**:
  - `.agents/teamwork/ORIGINAL_REQUEST.md`
  - `Decision Matrix/` (all 8 files: 4 `.csv` + 4 `.md`)
  - `datasheets/` (listed all 17 PDFs; extracted specs from `esp32-pico-v3-02_datasheet_en.pdf`, `esp32-pico-d4_datasheet_en.pdf`, `Selected/TDK_DS_000577_ICM_45686.pdf`, `Selected/MMC5983MA_Datasheet.pdf`, `Selected/ICM_20649_Datasheet.pdf`)
  - `PCB/3rd Year Project PCB/3rd Year Project PCB/` (BOM CSV, `.kicad_pcb`, `.kicad_sch`, Gerber zip listings)
  - `Footprints/` (`ICM-45686/`, `MMC5983MA/`)
  - `Literature_Review/` (all 5 PDFs; extracted `Use_of_UBW_in_sports.pdf`, `sensors-18-03564-v2.pdf`, `Lorenz_2005_Meas._Sci._Technol._16_738.pdf`, `semiautomated_offside_technology.pdf`)
  - `esp32_pico_imu_telemetry/` (`README.md`, `esp32_pico_imu_telemetry.ino`, `Prototype_test/Prototype_test.ino`)
  - `prototype_thomas_code/prototype_thomas_code.ino`
  - `3D Prints/Rotating Rig/Rig Plate.stl`
  - `Risk_Assessment_Draft_Smart_Frisbee.md`, `Risk Assessment/Risk_Assessment_Complete_Draft_COP_Aligned.md`, `ra1_text.txt`, `ra2_text.txt`
  - `bldc_test_rig_controller/README.md`, `photodiode_tachometer_test/README.md`
- **Key findings**:
  - **No UWB datasheets, UWB modules, UWB schematics, or UWB firmware exist in the workspace yet.** (Neither BU03 nor DW3220 appears anywhere in the workspace.)
  - **Decision Matrix conventions**: `.csv` + `.md` pairs, 1–5 scoring scale (0.5 increments), 7 weighted criteria summing to 100%, `Weighted Total (out of 5.0)` to 3 decimals, `Final Score (%)` = `Total / 5.0 * 100`.
  - **MCU / Platform**: Adafruit QT Py ESP32 Pico (`ESP32-PICO-V3-02`, 3.0–3.6 V typ 3.3 V, 240 MHz dual-core Xtensa LX6, 8 MB flash + 2 MB PSRAM, 7x7x1.11 mm, Wi-Fi/BLE, SPI1/SPI2(HSPI)/SPI3(VSPI), 3x UART, I2C, up to 31 GPIOs on SiP — breakout exposes fewer pads).
  - **Current Sensor PCB**: `15.05 mm x 15.85 mm` 2-layer 1.5 mm FR4 I2C daughterboard with `ICM-45686` (0.42 mA @ 1.6 kHz LN, 1.71–3.6 V) + `MMC5983MA` (450 µA @ 7 Hz BW=00, 2.8–3.6 V) + 2.7k I2C pull-ups.
  - **Battery / Power**: 1S 3.7 V LiPo `HPL402323-2C` (with built-in PCM) + Microchip `MCP73831` charger (clamped 4.20 V, <=1C 250–400 mA); Decision Matrices reference 100–300 mAh LiPo cells; no battery datasheet locally.
  - **Mechanical / Mass**: Standard WFDF / USA Ultimate disc mass limit `175 g ± 10 g`; electronics recessed flush inside central 3D-printed hub; smooth exterior contours.
  - **UWB System Intent**: 3D spatial flight localization of the frisbee (tag onboard disc, perimeter anchors on tripods/stands around pitch/hall); `Use_of_UBW_in_sports.pdf` reviews 6–12 anchors, TDOA/TOA/TWR, 18–55 Hz typical sports sampling (up to 1000 Hz KINEXON); no indoor frisbee court dimensions exist in workspace.
- **Unexplored areas**: None within requested scope.

## Key Decisions Made
- Verified all 4 existing decision matrices arithmetically via Python script (100% match).
- Documented every missing artifact explicitly as "Not present in workspace" to comply with no-extrapolation rule.

## Artifact Index
- `.agents/teamwork/teamwork_explorer_survey_1/DISPATCH.md` — Dispatch log
- `.agents/teamwork/teamwork_explorer_survey_1/BRIEFING.md` — Persistent working memory
- `.agents/teamwork/teamwork_explorer_survey_1/progress.md` — Liveness heartbeat
- `.agents/teamwork/teamwork_explorer_survey_1/handoff.md` — Final 5-component survey report
