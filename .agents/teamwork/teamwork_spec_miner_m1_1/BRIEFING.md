# BRIEFING — 2026-11-21T11:24:41Z

## Mission
Perform exhaustive primary vendor datasheet verification for Category 1 UWB Modules & Breakout Boards shortlisted alongside Ai-Thinker BU03 for Milestone M1 Iteration 1.

## 🔒 My Identity
- Archetype: Specification Miner
- Roles: Category 1 UWB Modules & Breakouts Primary Spec Miner (`teamwork_spec_miner_m1_1`)
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1/`
- Original parent: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Milestone: M1 Iteration 1

## 🔒 Key Constraints
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST include exact primary document ID/URL and section/page/table, or be marked `Unavailable in primary datasheet`.
- Pay special attention to measurement conditions for every current figure (continuous TX/RX vs single-frame 47 uF cap vs Keysight frame-averaged, voltage, channel CH5/CH9, data rate).
- Do NOT modify any project files. Write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_1/`.
- Update `progress.md` as work progresses.
- Output complete citation-backed Module & Breakout Specification Matrix in `handoff.md` and send summary via `send_message` to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.

## Current Parent
- Conversation ID: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Updated: 2026-11-21T11:24:41Z

## Task Summary
- **What to build**: Primary vendor datasheet verification matrix for Category 1 UWB modules & breakouts (BU03, DWM3000 + breakouts, ISP3080, Murata Type 2AB, DWM3001C, RYUW122, Ezurio Sera NX040, MS01SF1, BU04, plus Makerfabs/M5Stack Unit U100 check).
- **Success criteria**: 100% verified specs from primary PDFs/official docs, exact measurement conditions, explicit `Unavailable in primary datasheet` where absent, stock/pricing from official distributors.
- **Interface contracts**: `ORIGINAL_REQUEST.md`, `PROJECT.md`
- **Code layout**: Read-only research; artifacts only in `.agents/teamwork/teamwork_spec_miner_m1_1/`.

## Key Decisions Made
- Initialized workspace and reading foundational survey docs first.

## Artifact Index
- `DISPATCH.md` — Dispatch message log
- `BRIEFING.md` — Persistent working memory
- `progress.md` — Liveness heartbeat & progress log (to create)
- `handoff.md` — Final 5-component handoff report & specification matrix (to create)
