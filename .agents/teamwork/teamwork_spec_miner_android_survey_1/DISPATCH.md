# DISPATCH Log

## 2026-11-23T08:17:27Z
Sender: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
Agent: `teamwork_spec_miner_android_survey_1` (Spec Miner)
Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/teamwork_spec_miner_android_survey_1`
Read-only role: do NOT modify any source code or project files.

Objective:
Thoroughly mine `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` and `ORIGINAL_REQUEST.md` to enumerate EVERY requirement, constraint, data format, protocol rule, UI screen/component, permission, and open design choice.

Specifically extract and document:
1. Complete BLE GATT profile: service UUID, characteristic UUIDs (`STATUS`, `DATA`, `CONTROL`), properties (Notify/Read/Write), CCCD/descriptor expectations, MTU (247), serialized GATT operation rules, scan/connect/auto-reconnect behaviors.
2. Exact binary packet layouts (little-endian):
   - 12-byte `STATUS` payload (all fields, types, byte offsets, enums/values, bitflags)
   - `DATA` notification chunk (6-byte header + N x 32-byte `TelemetrySample` records, all fields, types, byte offsets, bitflags, scaling factors)
   - All 5 `CONTROL` commands (`0x01`–`0x05`, byte payloads, preconditions)
3. Disc states (`IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`) & transfer/resume state machine rules (static-gated auto-sync, `next_missing_idx` resume after disconnect/throw interruption, `ACK_FLIGHT` precondition, static-only control gating).
4. Complete UI & navigation specification: Screen 1 (Home / Connection & Disc Status), Screen 2 (Flight Summary cards + 4 tabbed plots), Flights history tab/screen, Export / CSV flow, exact wording/labels/badges/toggles/buttons required.
5. Android BLE permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, legacy location fallback, etc.).
6. Open implementation choices left to the team (API level, libraries, persistence, CSV destination, Flights/Export layouts).

Output:
Write a comprehensive, structured report to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/teamwork_spec_miner_android_survey_1/handoff.md` (and keep `progress.md` updated in your working directory).
When done, send a message to the orchestrator (`7a09b8c4-a672-4401-8a3d-6fe70e816843`) with the `handoff.md` path and concise summary.
