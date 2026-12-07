## 2026-11-23T08:22:39Z

Sender: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
Priority: `MESSAGE_PRIORITY_HIGH`

You are `android_explorer_m1_3` (`teamwork_explorer`) for Milestone M1 Iteration 1 (Domain Models & Interface Contracts).
Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m1_3`
Read-only exploration role: investigate and design, do NOT write app source files yet.

MANDATORY FIRST STEP:
Read:
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/orchestrator_1/PROJECT.md`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/teamwork_spec_miner_android_survey_1/handoff.md`
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/teamwork_spec_miner_android_survey_2/handoff.md`

Objective:
Design the exact Kotlin specifications for `app/src/main/java/com/smartfrisbee/telemetry/model/` and M1 unit tests:
1. `BleUuids.kt`: exact `SERVICE_UUID`, `STATUS_CHAR_UUID`, `DATA_CHAR_UUID`, `CONTROL_CHAR_UUID`, `CCCD_UUID`, `TARGET_MTU = 247`, `CONTROL` opcode bytes (`0x01`..`0x05`).
2. `DiscState.kt`: `DiscState` enum (`IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)`), `fromCode(Int)`, `isStaticControlAllowed` (`IDLE` or `TRANSFER_READY`).
3. `TelemetryModels.kt`: `StatusFlags`, `DiscStatus`, `SampleFlags` (bit 0 `ZUPT`, bit 1 `MAG_HANDOVER`), `TelemetrySample`, `TelemetryChunk`, `FlightSummary`, `SavedFlightMeta`, `SavedFlight`, `PartialTransferState`, `BleConnectionState`, `DiscoveredBleDevice`, `TransferProgress`.
4. `ControlCommand.kt`: sealed class `StartTransfer(val startIdx: Long)`, `AckFlight(val flightId: Int)`, `PauseTransfer`, `Calibrate`, `ZeroYawVel`.
5. `Contracts.kt`: clean `BleTransport` and `FlightRepository` interfaces covering M2/M3/M4/E2E needs without coupling to Android framework classes in the interfaces themselves (so JVM tests can fake them cleanly!).
6. Verify every field type handles unsigned `uint8`/`uint16`/`uint32` without sign overflow, and define M1 unit tests (`ModelContractsTest.kt`) verifying UUIDs, enums, flags, and command structures.

Output:
Write your blueprint to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m1_3/handoff.md` (keep `progress.md` updated).
Message `7a09b8c4-a672-4401-8a3d-6fe70e816843` with `handoff.md` path and concise summary.
