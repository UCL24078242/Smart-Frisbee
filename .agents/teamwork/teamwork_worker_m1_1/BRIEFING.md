# BRIEFING — 2026-11-21T14:31:00Z

## Mission
Produce the 5 UWB decision matrix and selection summary deliverables in `Decision Matrix/` with strict primary-datasheet traceability, zero extrapolation, normalized power/range rubrics, and independent Python arithmetic verification.

## 🔒 My Identity
- Archetype: Worker (implementer)
- Roles: implementer
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_worker_m1_1/
- Original parent: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Milestone: M1 Iteration 1

## 🔒 Key Constraints
- Write ONLY to the 5 specified files in `Decision Matrix/` plus agent metadata (`progress.md`, `BRIEFING.md`, `DISPATCH.md`, `handoff.md`) in own folder. Never modify existing workspace files.
- Strict zero extrapolation: cite primary datasheet IDs/revs/pages/tables/URLs from `m1_1_r2`, `m1_2_r2`, `survey_2`; mark omitted specs `Unavailable in primary datasheet`.
- Exact parity with `teamwork_explorer_m1_3/handoff.md` and `Decision Matrix/*.{csv,md}` conventions.
- Transparent `A + B + C + D` Power Efficiency sub-score breakdown in Markdown.
- Independent Python verification of CSVs, MD Section 3 tables, existing CSVs, and `math.hypot` court diagonals.

## Current Parent
- Conversation ID: e75b9403-86b4-44b1-8510-ae62a6b73a4a
- Updated: 2026-11-21T14:31:00Z

## Task Summary
- **What to build**: `uwb module decision matrix.{csv,md}`, `uwb transceiver ic decision matrix.{csv,md}`, `uwb hardware selection summary.md`.
- **Success criteria**: Exact weighted math, full candidate coverage (14 modules/breakouts + 10 bare ICs/SoCs + 7 NDA exclusions), auditable power & range rubrics, explicit BU03 & DW3220 baseline conclusions, Python verification passing.
- **Interface contracts**: `teamwork_orchestrator_1/PROJECT.md`, `teamwork_explorer_m1_3/handoff.md`.
- **Code layout**: `PROJECT.md` § Code / Deliverable Layout.

## Change Tracker
- **Files created (exclusively 5 deliverables in `Decision Matrix/`)**:
  - `Decision Matrix/uwb module decision matrix.csv` (14 candidates, 7 criteria = 100%)
  - `Decision Matrix/uwb module decision matrix.md` (Sections 1–5 + Power `A+B+C+D` audit)
  - `Decision Matrix/uwb transceiver ic decision matrix.csv` (10 candidates, 7 criteria = 100%)
  - `Decision Matrix/uwb transceiver ic decision matrix.md` (Sections 1–5 + Power audit + 7 NDA exclusions)
  - `Decision Matrix/uwb hardware selection summary.md` (Baseline verdict, court diagonals, QT Py roadmap)
- **Build status**: Python verification PASSED on all 6 CSVs, both MD Section 3 tables, `0.5`-step bounds, and 5 court diagonals.
- **Pending issues**: None.

## Key Decisions Made
- Category 1 Winner: Qorvo `DWM3000` (`4.600 / 92.0%`), Runner-Up: Insight SiP `ISP3080-UX` (`4.450 / 89.0%`) — both outperform Baseline `Ai-Thinker BU03` (`Rank 6, 3.650 / 73.0%`).
- Category 2 Winner: Qorvo `DW3210` (`4.425 / 88.5%`), Runner-Up: Qorvo `QM33110W` (`4.250 / 85.0%`) — 4 active Qorvo ICs outperform Baseline `Qorvo DW3220` (`Rank 5, 4.025 / 80.5%`, PCN 26-0105 EOL/LTB).

## Artifact Index
- `.agents/teamwork/teamwork_worker_m1_1/DISPATCH.md` — Dispatch record
- `.agents/teamwork/teamwork_worker_m1_1/progress.md` — Liveness heartbeat
- `.agents/teamwork/teamwork_worker_m1_1/handoff.md` — Hard Handoff Report
