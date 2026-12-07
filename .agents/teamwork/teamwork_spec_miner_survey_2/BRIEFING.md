# BRIEFING — 2026-11-21T11:17:30Z

## Mission
Mine verified primary-source specifications for standard indoor frisbee court dimensions (and required diagonal UWB range) plus full primary datasheet specifications for the two baselines: Ai-Thinker BU03 and Qorvo DW3220.

## 🔒 My Identity
- Archetype: Specification Miner
- Roles: Baseline & Court Spec Miner (`teamwork_spec_miner_survey_2`)
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_survey_2/`
- Original parent: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Milestone: Survey & Baseline Specification Mining

## 🔒 Key Constraints
- ZERO ESTIMATION / EXTRAPOLATION: mark omitted vendor metrics `Unavailable in primary datasheet`.
- Prioritize authoritative primary sources (WFDF / UKU / USAU official rules; official Ai-Thinker and Qorvo datasheets/docs).
- Do NOT modify any project files; write ONLY to working directory.
- Update `progress.md` with heartbeat timestamps.

## Current Parent
- Conversation ID: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Updated: 2026-11-21T11:17:30Z

## Task Summary
- **What to build**: Verified specification report in `handoff.md` covering (1) indoor ultimate frisbee court dimensions + diagonal $D = \sqrt{L^2 + W^2}$, and (2) primary datasheet specs for Ai-Thinker BU03 and Qorvo DW3220.
- **Success criteria**: Every numerical spec has an exact primary-source citation (URL / local path + section/page) or is explicitly marked `Unavailable in primary datasheet`.
- **Interface contracts**: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/ORIGINAL_REQUEST.md`
- **Code layout**: Read-only mining; output in working directory `handoff.md`.

## Key Decisions Made
- Verified primary indoor court standard as **40 m × 20 m** (EUF Indoor Rules Appendix v10 & UKU Indoor Rules 2025–2028) -> **$D = 44.72\text{ m}$** (EUF max allowable `44 m × 22 m` -> **$49.19\text{ m}$**; USAU 4's `53 × 25 yd` -> **$53.58\text{ m}$**).
- Extracted BU03 V1.1.1 (2025-01-03) primary PDF verbatim + visually verified Table 4 & Fig. 6 schematic (`DW3000/QFN40`, `RF2` 49.9Ω terminated).
- Extracted DW3220 primary specs, distributor pricing (`$11.42` qty 1), and PCN 26-0105 EoL/LTB status (`28 Feb 2027`).

## Artifact Index
- `DISPATCH.md` — Logged dispatch assignment
- `BRIEFING.md` — Persistent working memory
- `progress.md` — Liveness heartbeat and task progress
- `handoff.md` — Final 5-component specification report (complete)
