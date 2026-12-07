# DISPATCH Log — `teamwork_spec_miner_m1_2_r2`

## 2026-11-21T14:10:25Z
Sender: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`

You are `teamwork_spec_miner_m1_2_r2` (Category 2 Bare UWB Transceiver ICs & SoCs Primary Spec Miner — Replacement) for Milestone M1 Iteration 1.
Your working directory is: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2_r2/`
Project Workspace Root: `/home/ayman/OneDrive/Year 3/Third Year Project/Code`

Objective:
Perform exhaustive primary vendor datasheet verification for ALL Category 2 (Bare UWB Transceiver ICs & MCU+UWB SoCs) candidates shortlisted for decision matrix scoring alongside the Qorvo DW3220 baseline:
1. Qorvo DW3220 (Baseline) & DW3210 / DW3110 / DW3120 — full primary DW3000 Datasheet v1.1 PDF + Qorvo PCN 26-0105 EOL/LTB scope.
2. Qorvo QM33110W & QM33120W — full primary datasheets + stock & official distributor pricing.
3. Qorvo QM35825 (Rev. D) — all rail voltages, continuous TX/RX currents, S0/IDLE_PLL/S3A/S4, TX power, RX sensitivity, BGA74, stock & pricing, SDK/PMIC (ACT88329) gating.
4. Microchip ATA8352 — public Microchip PDFs (DS50003129A, DS00004089, DS00004113B, DS00003770, DS00003781A, DS00003909) and check DS70005450 public availability vs NDA gating; exact verified figures + stock & pricing.
5. Spark Microsystems SR1020 (Rev 1.1) — energy/current per Mbps, idle/sleep/shutdown, TX power, RX sensitivity, lack of hardware ToF specs in Rev 1.1, proprietary OOK modulation, scarcity/pricing.
6. Qorvo DW1000 (legacy reference) & NDA/Unavailable Silicon Verification (NXP SR040, SR150, SR100T, Apple U1/U2, Chipsbank CBU5000V210, GiantSemi GT1500).

Constraints:
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST cite the exact primary datasheet document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2_r2/`.
- Update `progress.md` frequently.
- Output: Complete citation-backed Bare IC & SoC Specification Matrix in `handoff.md` + `send_message` summary to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.
