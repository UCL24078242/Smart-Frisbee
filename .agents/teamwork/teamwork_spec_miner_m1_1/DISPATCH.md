## 2026-11-21T11:24:41Z
[Message] timestamp=2026-11-21T11:24:41Z sender=e75b9403-86b4-44b1-8510-ae62a6b73a4a priority=MESSAGE_PRIORITY_HIGH content=You are `teamwork_spec_miner_m1_1` (Category 1 UWB Modules & Breakouts Primary Spec Miner) for Milestone M1 Iteration 1.
Your working directory is: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1/`
Project Workspace Root: `/home/ayman/OneDrive/Year 3/Third Year Project/Code`

FIRST: Read `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/ORIGINAL_REQUEST.md` in full before starting.
Also read:
- `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_orchestrator_1/PROJECT.md`
- `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_survey_2/handoff.md`
- `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_explorer_survey_3/handoff.md`

Objective:
Perform exhaustive **primary vendor datasheet verification** for ALL Category 1 (Pre-Built UWB Modules & Breakout Boards) candidates shortlisted for decision matrix scoring alongside the **Ai-Thinker BU03** baseline:
1. **Ai-Thinker BU03** (Baseline) — verify BOTH `BU03_V1.1.1 Specification-20250103.pdf` AND `BU03 Power Consumption Test Report-20260703A.pdf` (exact measurement methodology, voltage, channel, data rate, start-up spike, sleep/deep-sleep, and confirm missing specs like TX dBm / RX sensitivity / idle current / range remain marked `Unavailable in primary datasheet`).
2. **Qorvo DWM3000** (`DWM3000_datasheet.pdf` Rev B) — PLUS verify breakout options **MikroE UWB 2 Click** (`MIKROE-5410`) and **Qorvo DWM3000EVB** (dimensions, interface, supply, pricing/stock).
3. **Insight SiP ISP3080** (`isp_uwb_DS3080.pdf` R7) — verify full electrical, RF (TX PSD, RX sensitivity, 2 dBi AiP gain, 50 m stated range & test conditions), current modes (TX, RX, IDLE, UWB sleep/deep sleep, nRF Sys OFF/ON), mass/dimensions, stock/pricing.
4. **Murata Type 2AB (`LBUA5QJ2AB-828`)** (`SP-2AB-828` PDF) — verify all current modes (Ch5/Ch9 TX/RX, IDLE/INIT, Deep Sleep/Sys ON), RX sensitivity, TX PSD, external antenna requirement & max gain, mass (`0.31 g`), dimensions, SPI/UART, myMurata SDK gating, DigiKey stock/price.
5. **Qorvo DWM3001C** — find an accessible primary datasheet PDF or official distributor datasheet mirror (check `download.mikroe.com` for UWB 3 Click / DWM3001C, DigiKey/LCSC/GitHub/LeapsLabs/Qorvo docs) so TX/RX/idle/sleep currents, TX PSD, RX sensitivity, stated range, mass/dimensions, interfaces, and stock/pricing are verified directly from primary vendor documentation (NOT third-party blogs!). Mark anything unverified in primary docs as `Unavailable in primary datasheet`.
6. **Reyax RYUW122** (`RYUW122_EN.pdf`) — verify TX/TAG/ANCHOR/sleep currents, 100 m range, -100 dBm RX sensitivity, -32 dBm output power, 50 ms AT response time, mass (`1 g`), dimensions, UART AT interface, DigiKey/Mouser/Reyax stock/pricing.
7. **Ezurio Sera NX040** (`EZ-PB-Sera NX040.pdf` + search Ezurio's site for full `Sera NX040` datasheet/hardware integration guide!) — verify UWB TX/RX peak currents (`97/132 mA`), sleep/standby/active CPU, TX power (`+10 dBm`), RX sensitivity (`-92 dBm`), dimensions (both integrated antenna & MHF4L variants), weight if stated, Mouser/DigiKey stock/pricing.
8. **MinewSemi MS01SF1** (`MS01SF1-DW3120_Datasheet_K_EN.pdf` V1.0.0) and **Ai-Thinker BU04** (`BU04_V1.0.2`) — verify whether BU04 (35.5×33.5 mm, dual antenna) or MS01SF1 (26.12×19.13 mm, 140 mA TX) should be included in the Module Decision Matrix alongside the above, with full verified primary figures. Also verify **Makerfabs ESP32 UWB DW3000** / **M5Stack Unit U100** specs if scored or documented as excluded full dev-kits.

Constraints:
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST include the exact primary document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Pay special attention to **measurement conditions** for every current figure (continuous TX/RX vs single-frame 47 µF cap vs Keysight frame-averaged, voltage, channel CH5/CH9, data rate).
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1/`.
- Update `progress.md` in your working directory as you work.

Output:
Write a complete, citation-backed Module & Breakout Specification Matrix in `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1/handoff.md` and send a concise summary via `send_message` to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.
