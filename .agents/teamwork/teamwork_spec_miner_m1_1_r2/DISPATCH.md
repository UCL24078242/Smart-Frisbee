# DISPATCH Log — teamwork_spec_miner_m1_1_r2

## 2026-11-21T14:10:24Z
Sender: e75b9403-86b4-44b1-8510-ae62a6b73a4a
Role: `teamwork_spec_miner_m1_1_r2` (Category 1 UWB Modules & Breakouts Primary Spec Miner — Replacement) for Milestone M1 Iteration 1.
Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1_r2/`

Objective:
Perform exhaustive primary vendor datasheet verification for ALL Category 1 (Pre-Built UWB Modules & Breakout Boards) candidates shortlisted for decision matrix scoring alongside the Ai-Thinker BU03 baseline:
1. Ai-Thinker BU03 (Baseline) — BU03_V1.1.1 Specification-20250103.pdf AND BU03 Power Consumption Test Report-20260703A.pdf
2. Qorvo DWM3000 (DWM3000_datasheet.pdf Rev B) + MikroE UWB 2 Click (MIKROE-5410) + Qorvo DWM3000EVB
3. Insight SiP ISP3080 (isp_uwb_DS3080.pdf R7)
4. Murata Type 2AB (LBUA5QJ2AB-828) (SP-2AB-828 PDF)
5. Qorvo DWM3001C (accessible primary datasheet PDF or official distributor datasheet mirror)
6. Reyax RYUW122 (RYUW122_EN.pdf)
7. Ezurio Sera NX040 (EZ-PB-Sera NX040.pdf + full Sera NX040 datasheet/hardware integration guide on Ezurio's site)
8. MinewSemi MS01SF1 (MS01SF1-DW3120_Datasheet_K_EN.pdf V1.0.0), Ai-Thinker BU04 (BU04_V1.0.2), Makerfabs ESP32 UWB DW3000 / M5Stack Unit U100 / DWM1000 / BU01 legacy/dev-kit reference specs.

Constraints:
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST include exact primary document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Pay special attention to measurement conditions for every current figure (continuous TX/RX vs single-frame 47 µF cap vs Keysight frame-averaged, voltage, channel CH5/CH9, data rate).
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1_r2/`.
- Update `progress.md` frequently as each batch is completed.
- Output: Complete citation-backed Module & Breakout Specification Matrix in `handoff.md` and send concise summary via `send_message` to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.
