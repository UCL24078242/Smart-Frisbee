# DISPATCH Log — teamwork_worker_m1_1

## 2026-11-21T14:25:43Z
Sender: e75b9403-86b4-44b1-8510-ae62a6b73a4a
Role: UWB Hardware Research & Decision Matrix Worker (Milestone M1 Iteration 1)

Write Ownership (EXCLUSIVELY these 5 new files):
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/uwb module decision matrix.csv`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/uwb module decision matrix.md`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/uwb transceiver ic decision matrix.csv`
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/uwb transceiver ic decision matrix.md`
5. `/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix/uwb hardware selection summary.md`

Requirements:
- Follow `teamwork_explorer_m1_3/handoff.md` Blueprint strictly (1-5 scale 0.5 increments, 7 weighted criteria summing to 100%, Power Efficiency 20%, Weighted Total out of 5.0 exact in CSV / 3 decimal places in MD, Final Score % 1 decimal place with %, Sections 1-5 in MD).
- Matrix 1 (14 candidates): Ai-Thinker BU03 (Baseline), Qorvo DWM3000, Insight SiP ISP3080 (ISP3080-UX), Murata Type 2AB (LBUA5QJ2AB-828), Qorvo DWM3001C, Reyax RYUW122, Ezurio Sera NX040 (453-00175/174), MinewSemi MS01SF1, Ai-Thinker BU04, MikroE UWB 2 Click (MIKROE-5410), Qorvo DWM3000EVB, Makerfabs ESP32 UWB DW3000, M5Stack Unit UWB (U100), Qorvo DWM1000.
- Matrix 2 (10 candidates + NDA table): Qorvo DW3220 (Baseline), Qorvo DW3210, Qorvo DW3110, Qorvo DW3120, Qorvo QM33110W, Qorvo QM33120W, Qorvo QM35825, Microchip ATA8352, Spark Microsystems SR1020, Qorvo DW1000, plus NDA-Restricted / Proprietary Excluded Silicon Table (NXP SR040, SR150, SR100T, Apple U1/U2, Chipsbank CBU5000V210, GiantSemi GT1500, 3db Access 3DB6830C).
- Strict Zero-Extrapolation & Primary Traceability + Power Efficiency Normalization Rubric (A+B+C+D).
- Court Range & Integration Alignment (40x20 m -> 44.721 m, 44x22 m -> 49.193 m, QT Py ESP32 Pico, HPL402323-2C, MCP73831, AP2112, 175 g +/- 10 g).
- Explicit Baseline Conclusion in `uwb hardware selection summary.md`.
- Run Python verification script checking both new CSVs and MD Section 3 tables alongside existing CSVs, plus court diagonals.
