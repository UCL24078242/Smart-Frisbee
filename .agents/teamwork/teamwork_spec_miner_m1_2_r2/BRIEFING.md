# BRIEFING — 2026-11-21T14:21:00Z

## Mission
Perform exhaustive primary vendor datasheet verification for all Category 2 (Bare UWB Transceiver ICs & MCU+UWB SoCs) candidates alongside Qorvo DW3220 baseline, producing a citation-backed Specification Matrix in `handoff.md`.

## 🔒 My Identity
- Archetype: Specification Miner (`teamwork_spec_miner_m1_2_r2`)
- Roles: Category 2 Bare UWB Transceiver ICs & SoCs Primary Spec Miner (Replacement)
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2_r2/`
- Original parent: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Milestone: M1 Iteration 1

## 🔒 Key Constraints
- ZERO ESTIMATION / EXTRAPOLATION: Every numerical figure MUST cite the exact primary datasheet document ID/URL and section/page/table, or be explicitly marked `Unavailable in primary datasheet`.
- Read-only with respect to project files; write ONLY to `/home/ayman/OneDrive/Year 3/Third Year Project/Code/.agents/teamwork/teamwork_spec_miner_m1_2_r2/`.
- Update `progress.md` frequently as each step completes.
- Output complete Category 2 Bare IC & SoC Specification Matrix in `handoff.md` and send concise summary via `send_message` to `e75b9403-86b4-44b1-8510-ae62a6b73a4a`.

## Current Parent
- Conversation ID: `e75b9403-86b4-44b1-8510-ae62a6b73a4a`
- Updated: `2026-11-21T14:21:00Z`

## Task Summary
- **What to verify**: All Category 2 Bare UWB Transceiver ICs & SoCs (`DW3220/3210/3110/3120`, `QM33110W/33120W`, `QM35825`, `ATA8352`, `SR1020`, `DW1000`, and NDA/unavailable exclusions).
- **Status**: Complete. All primary PDFs parsed in `/tmp/uwb_m1_2_r2/`, `handoff.md` written with full table/page/URL citations.

## Key Decisions Made
- Explicitly documented `DW3000 DS v1.1` SPI discrepancy (`38 MHz` headline vs `36 MHz` Table 19 / `20 MHz` CRC), `SR1020` SPI discrepancy (`50 MHz` p.1 vs `40 MHz` Table 14), `ATA8352` `DS70005450A` login-gating (`"mchp:IsSecure":true`) vs 7 public PDFs, and `DW3220/DW3120` PCN 26-0105 EOL/LTB (`28 Feb 2027`) vs `DW3210/DW3110` active production.

## Artifact Index
- `DISPATCH.md` — recorded dispatch prompt
- `BRIEFING.md` — working memory
- `progress.md` — liveness heartbeat (all steps complete)
- `handoff.md` — final Category 2 Specification Matrix
