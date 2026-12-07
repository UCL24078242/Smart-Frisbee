# BRIEFING — 2026-11-23T08:19:00Z

## Mission
Cross-verify exact binary structures, scaling, state machine semantics, and CSV output format across `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, and `ANDROID_BLE_APP_SPEC.md`.

## 🔒 My Identity
- Archetype: Specification Miner (Firmware & CSV Spec Miner)
- Roles: specification_miner
- Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/teamwork_spec_miner_android_survey_2`
- Original parent: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
- Milestone: android_survey

## 🔒 Key Constraints
- Read-only role: do NOT modify `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, or any source files.
- Write all reports/metadata only to own teamwork folder.
- Mandatory first step: read `ORIGINAL_REQUEST.md` before starting work.

## Current Parent
- Conversation ID: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
- Updated: 2026-11-23T08:19:00Z

## Task Summary
- **What to build**: Specification mining report (`handoff.md`) comparing firmware, Python CSV logger, and Android BLE app spec.
- **Success criteria**: Exact struct/byte layouts, endianness, scaling factors, state machine semantics, 15 CSV columns/types/precision, and all discrepancies/alignment requirements documented.
- **Interface contracts**: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
- **Code layout**: Read-only survey of `Code/esp32_pico_imu_telemetry/` and `Android App/`.

## Key Decisions Made
- Confirmed `esp32_pico_imu_telemetry.ino` is USB-Serial-only (no BLE/PSRAM structs); `ANDROID_BLE_APP_SPEC.md` is authoritative for binary BLE layouts while `.ino` & `.py` are authoritative for physics, calibration/zeroing, units, and 15-col CSV format.
- Documented key subtle discrepancies: signed `mag_spin_dps` vs firmware `fabsf` on `mag_spin_rpm`/`mag_spin_hz` vs spec `dps/6.0` & `dps/360.0`; `millis` int vs Python `float`; `static_threshold_ms` absent from `STATUS`; `Locale.US` required for CSV export.

## Artifact Index
- `.agents/teamwork/teamwork_spec_miner_android_survey_2/DISPATCH.md` — Dispatch log
- `.agents/teamwork/teamwork_spec_miner_android_survey_2/BRIEFING.md` — Working memory
- `.agents/teamwork/teamwork_spec_miner_android_survey_2/progress.md` — Liveness heartbeat
- `.agents/teamwork/teamwork_spec_miner_android_survey_2/handoff.md` — Final specification report
