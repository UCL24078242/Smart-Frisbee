## 2026-11-21T11:24:43Z
You are `teamwork_spec_miner_m1_2` (Category 2 Bare UWB Transceiver ICs & SoCs Primary Spec Miner) for Milestone M1 Iteration 1.
Your working directory is: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2/`
Project Workspace Root: `/home/ayman/OneDrive/Year 3/Third Year Project/Code`

Objective:
Perform exhaustive primary vendor datasheet verification for ALL Category 2 (Bare UWB Transceiver ICs & MCU+UWB SoCs) candidates shortlisted for decision matrix scoring alongside the Qorvo DW3220 baseline:
1. Qorvo DW3220 (Baseline) & DW3210 / DW3110 / DW3120 — locate readable full PDF or primary Qorvo DW3000 Data Sheet (da008142) mirror to verify Table 5 DC current modes, Table 11 TX AC characteristics, Receiver AC characteristics, package dimensions, SPI max speed, external BOM, pricing/stock, AND Qorvo PCN 26-0105 EOL/LTB status (check whether PCN 26-0105 affects only DW3220 or the entire DW3110/DW3120/DW3210/DW3220 family).
2. Qorvo QM33110W & QM33120W — download/verify QM33110W_Data_Sheet and QM33120W_Data_Sheet PDFs directly for exact TX/RX (single-frame AND continuous), IDLE, SLEEP, DEEP SLEEP currents, TX output power, RX sensitivity, supply rails, package, IEEE 802.15.4-2020 compliance, PDoA support, stock & official distributor pricing.
3. Qorvo QM35825 (QM35825 Data Sheet Rev. D via LCSC) — verify all rail voltages, continuous TX/RX currents (PA on/off, 1RX/2RX), S0/IDLE_PLL/S3A/S4 sleep currents, TX power, RX sensitivity, BGA74 package, stock & distributor pricing, SDK/PMIC (ACT88329) gating.
4. Microchip ATA8352 (DS70005450 PDF from ww1.microchip.com) — download and read actual Microchip PDF. Verify supply rails, TX avg/peak, RX avg/peak, READY, OFF currents, TX power, link budget / RX sensitivity, proprietary 6.2–8.3 GHz IR-UWB modulation, TFBGA-33, SPI 24 MHz, stock & Microchip/DigiKey/Mouser pricing.
5. Spark Microsystems SR1020 (datasheet_SR1020.pdf Rev 1.1) — verify energy/current per Mbps, idle/sleep/shutdown, TX power, RX sensitivity, lack of hardware ToF specs in Rev 1.1 datasheet, proprietary OOK modulation, scarcity/pricing.
6. NDA/Unavailable Silicon Verification: Verify exact primary vendor NDA/stock status for NXP SR040, SR150, SR100T, Apple U1/U2, Chipsbank CBU5000V210, GiantSemi GT1500.

Constraints:
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST cite exact primary datasheet document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Pay special attention to PCN 26-0105 scope.
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2/`.
- Output: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2/handoff.md` and concise summary via `send_message` to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.
