# BRIEFING — 2026-11-21T14:24:00Z

## Mission
Perform exhaustive primary vendor datasheet verification for all Category 1 (Pre-Built UWB Modules & Breakout Boards) candidates and deliver a citation-backed Module & Breakout Specification Matrix in `handoff.md`.

## 🔒 My Identity
- Archetype: Specification Miner
- Roles: Category 1 UWB Modules & Breakouts Primary Spec Miner (Replacement)
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1_r2/
- Original parent: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Milestone: M1 Iteration 1

## 🔒 Key Constraints
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST include exact primary document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Record exact measurement conditions for every current figure (continuous vs single-frame 47 µF cap vs Keysight frame-averaged, voltage, CH5/CH9, data rate).
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1_r2/`.
- Update `progress.md` frequently after each batch.

## Current Parent
- Conversation ID: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Updated: 2026-11-21T14:24:00Z

## Task Summary
- **What to build**: Citation-backed Category 1 UWB Module & Breakout Specification Matrix (`handoff.md`) covering BU03, DWM3000 (+ UWB 2 Click, DWM3000EVB), ISP3080, Murata Type 2AB, DWM3001C, RYUW122, Ezurio Sera NX040, MS01SF1, BU04, and legacy/dev-kits.
- **Success criteria**: Completed and verified with zero extrapolation; every parameter mapped to exact PDF/page/table/URL or marked `Unavailable in primary datasheet`.
- **Interface contracts**: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_orchestrator_1/PROJECT.md`
- **Code layout**: Read-only research; deliverable in `handoff.md`.

## Key Decisions Made
- Discovered and verified the full 49-page `EZ-DS-Sera-NX040_v2_1.pdf` (Dec 2025), updating Sera NX040 UWB TX/RX peak currents from `97/132 mA` (2024 PB) to `115/131 mA` (DS v2.1 Table 11).
- Caught `MS01SF1` `DW3120 RF2` termination to GND via schematic p. 8 (no hardware PDoA despite `DW3120` silicon).
- Corrected `DWM3001C` CH5/CH9 RX current to `50/55 mA` (Table 5 verbatim) and confirmed operating range in meters is `Unavailable in primary datasheet` (`500 m` was forum theoretical / `500 m²` testbed, not datasheet spec).
- Separated `BU03` Keysight N6705C frame-averaged metrics (`Cohort 2`) from continuous-active datasheets (`Cohort 1`).

## Artifact Index
- `DISPATCH.md` — Logged dispatch instructions
- `BRIEFING.md` — Persistent working memory
- `progress.md` — Heartbeat and batch completion tracker (all complete)
- `handoff.md` — Final Category 1 Specification Matrix
