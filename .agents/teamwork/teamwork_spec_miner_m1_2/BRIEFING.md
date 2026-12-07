# BRIEFING — 2026-11-21T11:25:00Z

## Mission
Perform exhaustive primary vendor datasheet verification for all Category 2 (Bare UWB Transceiver ICs & MCU+UWB SoCs) candidates alongside Qorvo DW3220 baseline, including Qorvo PCN 26-0105 scope and NDA silicon verification.

## 🔒 My Identity
- Archetype: Specification Miner (`teamwork_spec_miner_m1_2`)
- Roles: Category 2 Bare UWB Transceiver ICs & SoCs Primary Spec Miner
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2/`
- Original parent: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Milestone: M1 Iteration 1

## 🔒 Key Constraints
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST cite exact primary datasheet doc ID/URL and section/page/table, or be marked `Unavailable in primary datasheet`.
- Pay special attention to Qorvo PCN 26-0105 scope (DW3220 only vs entire DW3110/DW3120/DW3210/DW3220 family).
- Do NOT modify any project files. Write ONLY to working directory.
- Keep `.agents/teamwork/` strictly metadata only (no PDFs/data files there).

## Current Parent
- Conversation ID: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Updated: 2026-11-21T11:25:00Z

## Task Summary
- **What to build**: Primary datasheet-verified Bare IC & SoC Specification Matrix in `handoff.md`
- **Success criteria**: Direct primary PDF / vendor verification of DW3220/DW3210/DW3110/DW3120, PCN 26-0105 scope, QM33110W/QM33120W, QM35825, ATA8352, SR1020, and NDA silicon exclusions.
- **Interface contracts**: `.agents/teamwork/teamwork_orchestrator_1/PROJECT.md`
- **Code layout**: `.agents/teamwork/teamwork_orchestrator_1/PROJECT.md` § Code / Deliverable Layout

## Key Decisions Made
- Use `/tmp/uwb_spec_probe/` for temporary PDF inspection via `curl` + `pdftotext` and clean up afterward; keep `.agents/teamwork/teamwork_spec_miner_m1_2/` strictly markdown metadata.

## Artifact Index
- `DISPATCH.md` — Dispatch record
- `BRIEFING.md` — Situational awareness
- `progress.md` — Heartbeat log
- `handoff.md` — Final Category 2 Primary Spec Matrix
