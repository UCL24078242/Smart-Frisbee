# Handoff Report: Milestone M3 Iteration 1 — Transfer & Resume State Machine Review

**Type:** Hard Handoff  
**Agent:** `android_reviewer_m3_2` (`teamwork_reviewer`)  
**Verdict:** **APPROVE**  
**Overall Risk Assessment:** **LOW**

---

## 1. Observation

1. **Pure-Kotlin Constraint (`TelemetryTransferManager.kt`):**
   - `grep_search` for `android.` in `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt` returned **0 matches**.
   - Lines 1–21 import only `com.smartfrisbee.telemetry.*` and `kotlinx.coroutines.*`.
   - `TelemetryTransferManagerTest.kt:794–797` also asserts via JVM reflection that neither `TelemetryTransferManager` nor `TransferUiState` declares any `android.*` field types.

2. **Static-Gated Auto-Sync & Manual Sync (`TelemetryTransferManager.kt`):**
   - `handleAutoSyncCheck` (lines 362–374) returns early unless `connectionState.isConnected`, `status.state == DiscState.TRANSFER_READY`, `status.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong()`, `autoSyncEnabled`, `!isTransferActive`, `!isCommitting`, and `recentlyAckedFlightId != status.flightId`.
   - `handleSyncNow` (lines 376–404) rejects disconnected state, returns early if `isCommitting || isTransferActive`, retries `commitCompletedBuffer(buf)` only if an already-complete buffer is pending commit (`buf != null && buf.isComplete()`), and otherwise requires `status != null && status.state == DiscState.TRANSFER_READY`, `status.sampleCount != 0L`, and `status.sampleCount <= MAX_SAMPLE_COUNT.toLong()`.
   - `publishUiState()` (lines 648–655) sets `isManualSyncAllowed` under the matching predicate.

3. **`MAX_SAMPLE_COUNT` Allocation Guard (`TelemetryTransferManager.kt`):**
   - `MAX_SAMPLE_COUNT = 5_000_000` (line 49).
   - Checked before buffer allocation in `restorePersistedPartialBuffer` (line 210), `handleStatusPacket` `TRANSFER_READY` (lines 313–332) and `TRANSFERRING` (line 342), `handleAutoSyncCheck` (line 365), `handleSyncNow` (line 398), and `startOrResumeTransfer` (line 409).

4. **Static-Only Control Gating (`TelemetryTransferManager.kt` & `DiscState.kt`):**
   - `DiscState.isStaticControlAllowed` (`DiscState.kt:11–12`) returns `true` exclusively for `IDLE` and `TRANSFER_READY`.
   - `handleStaticControl` (lines 559–572) blocks `ControlCommand.Calibrate` (`0x04`) and `ControlCommand.ZeroYawVel` (`0x05`) with `lastError` whenever `!connectionState.isConnected || currentStatus?.state?.isStaticControlAllowed != true`.
   - `publishUiState()` (lines 645–646) mirrors this exact condition in `isStaticControlAllowed`.

5. **Partial Buffer Preservation, `nextMissingIdx` Resume, & Stale Invalidation (`TelemetryTransferManager.kt`):**
   - `ActiveBuffer.nextMissingIdx()` (lines 79–84) scans `0 until sampleCount` for the first `!receivedMask[i]`.
   - On BLE disconnect (`handleConnectionChanged`, lines 248–256), `IN_FLIGHT` throw interruption (`handleStatusPacket`, lines 289–300), `pauseTransfer` (`handlePauseTransfer`, lines 540–557), and every `PARTIAL_PERSIST_INTERVAL_SAMPLES = 32` new samples (`handleDataPacket`, lines 490–493), `persistPartialSnapshot(buf)` writes defensive copies (`buf.samples.copyOf()`, `buf.receivedMask.copyOf()`) via `flightRepository.savePartialBuffer(...)`.
   - On `IDLE` (lines 284–287), or when `buf.flightId != status.flightId` / `buf.sampleCount != expectedCount` in `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, or `TRANSFERRING` (lines 291–293, 306–308, 314–321, 344–350), `discardActiveBufferIfPresent()` clears both in-memory `activeBuffer` and persisted partial file.

6. **Idempotency & Bounds Safety on `DATA` Chunks (`TelemetryTransferManager.kt`):**
   - `handleDataPacket` (lines 462–486) safely handles decode errors (`lastError`), ignores inactive transfers / mismatched `flightId` / empty chunks, computes `idxLong = chunk.firstIdx + offset.toLong()` in 64-bit `Long` to avoid `uint32` wraparound, skips any index outside `0L until buf.sampleCount.toLong()`, and guards updates with `if (!buf.receivedMask[idx])` so duplicate samples do not increment `receivedCount` or `sessionSamplesReceived`.

7. **Strict `ACK_FLIGHT` Ordering (`TelemetryTransferManager.kt`):**
   - `ActiveBuffer.isComplete()` (lines 86–90) requires `sampleCount > 0 && receivedCount == sampleCount && samples.all { it != null } && receivedMask.all { it }`.
   - `commitCompletedBuffer(buf)` (lines 496–538) executes `flightRepository.saveFlight(...)` first. If `saveFlight` fails (`saveResult.isFailure`, lines 512–518), it preserves the partial snapshot, sets `isCommitting = false`, and returns **without** calling `writeControl` (`AckFlight`) and **without** clearing `activeBuffer`.
   - Only after `saveResult.getOrThrow()` succeeds does line 523–524 write `ControlCommand.AckFlight(buf.flightId)`. On ACK success, `recentlyAckedFlightId = buf.flightId` suppresses duplicate auto-sync restarts from trailing `TRANSFER_READY` notifications until `IDLE`/`IN_FLIGHT`/new `flightId` resets it (lines 275–281).

8. **Serialized Gradle Unit Test Verification:**
   - Command run:
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
     ```
   - Result: `BUILD SUCCESSFUL in 35s` (`24 actionable tasks: 24 executed`, exit code `0`).
   - Test XML results (`app/build/test-results/testDebugUnitTest/*.xml`):
     - `TelemetryTransferManagerTest`: `tests="12" skipped="0" failures="0" errors="0"`
     - `GattOperationQueueTest`: `tests="8" skipped="0" failures="0" errors="0"`
     - `BlePermissionHelperTest`: `tests="2" skipped="0" failures="0" errors="0"`
     - `FileFlightRepositoryTest`: `tests="9" skipped="0" failures="0" errors="0"`
     - `CsvFormatterTest`: `tests="7" skipped="0" failures="0" errors="0"`
     - `FlightSummaryCalculatorTest`: `tests="5" skipped="0" failures="0" errors="0"`
     - `BinaryCodecTest`: `tests="10" skipped="0" failures="0" errors="0"`
     - `ModelContractsTest`: `tests="10" skipped="0" failures="0" errors="0"`
     - **Total:** `63` tests run, `63` passed, `0` failures, `0` errors, `0` skipped.

9. **Firmware Integrity Verification:**
   - `sha256sum "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"` returned `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (unmodified).

---

## 2. Logic Chain

### Quality Review
- **Correctness & Spec Conformance:** Every state-machine invariant required by `ANDROID_BLE_APP_SPEC.md` §3–§4, `PROJECT.md` (F12–F16), and `ORIGINAL_REQUEST.md` (R1 & Acceptance Criteria) is directly enforced in `TelemetryTransferManager.kt` and exercised with real `BinaryCodec` + `FileFlightRepository` instances in `TelemetryTransferManagerTest.kt` (no hardcoded outputs, dummy logic, or integrity violations).
- **Concurrency & Serialization:** Using a single consumer coroutine over `Channel.UNLIMITED` (`TelemetryTransferManager.kt:128–135`) paired with `CoroutineStart.UNDISPATCHED` collectors (`lines 137–161`) eliminates shared-state data races between BLE callbacks, repository I/O, and UI actions. Restoring `partial_transfer.bin` via `restorePersistedPartialBuffer()` before draining `eventChannel` ensures persisted partial state is available before the first `ConnectionChanged`/`StatusPacket` event is handled.
- **Test Rigor:** All 12 tests in `TelemetryTransferManagerTest.kt` test substantive behaviors including cross-restart disk persistence (`bleDisconnectMidTransferPreservesPartialAndResumesAtNextMissingIdxAcrossRestart`), disk-full `saveFlight` failure + retry (`ackFlightNeverSentWhenSamplesMissingOrSaveFlightFails`), `0xFFFFFFFFL` `uint32` OOB + partial tail chunk clipping (`chunkIngestionIgnoresWrongFlightIdEmptyChunksOutOfRangeAndMalformedPackets`), and trailing `TRANSFER_READY` suppression (`trailingStatusAfterAckDoesNotRestartTransferUntilIdleResets`).

### Adversarial Challenge Results
- **Assumption 1 (Hostile `uint32` `sampleCount` / `firstIdx`):** Checked. `MAX_SAMPLE_COUNT` prevents OOM allocation on bogus `sampleCount`, and `Long` arithmetic prevents `Int` overflow on `firstIdx = 0xFFFFFFFFL`.
- **Assumption 2 (Out-of-order `Connected` vs initial `STATUS` flow delivery):** Checked. `handleConnectionChanged` (lines 261–263) re-evaluates `currentStatus?.let { handleAutoSyncCheck(it) }` on transition to `Connected`, so even if `statusPackets` delivers initial `STATUS` ahead of `connectionState` becoming `Connected`, auto-sync still triggers cleanly.
- **Assumption 3 (UI `Pause` while `Auto-Sync` is ON — Minor Note):** `handlePauseTransfer` (lines 540–557) sets `isTransferActive = false` and sends `PAUSE_TRANSFER` without turning off `autoSyncEnabled`. If the ESP32 responds to `PAUSE_TRANSFER` by emitting `STATUS(TRANSFER_READY)` while `autoSyncEnabled == true`, `handleAutoSyncCheck` will immediately re-issue `START_TRANSFER`. In M4 UI integration, a Pause button (if exposed) should call `setAutoSync(false)` before/with `pauseTransfer()`, or remain hidden/disabled while Auto-Sync is enabled.
- **Assumption 4 (`saveFlight` succeeds but `ACK_FLIGHT` fails — Minor Note):** In `commitCompletedBuffer` (lines 523–537), if `saveFlight` succeeds and `writeControl(AckFlight)` fails (e.g., BLE drops at that exact instant), `activeBuffer` and the partial file are cleared and `recentlyAckedFlightId` remains `null`. On reconnect, because the ESP32 never received `ACK_FLIGHT`, it will still report `TRANSFER_READY` for that flight and the app will re-download and save a second copy before retrying `ACK_FLIGHT`. This safely preserves both zero-data-loss and ESP32 PSRAM cleanup, with only a rare duplicate saved flight entry on link drop during the 3-byte ACK write.

---

## 3. Caveats

1. Live hardware testing against a physical `ESP32-PICO-V3-02` over BLE was not performed in this JVM environment; verification rests on `FakeBleTransport` using real little-endian `BinaryCodec` packets and real `FileFlightRepository` file I/O.
2. Review scope was `transfer/TelemetryTransferManager.kt` and `transfer/TelemetryTransferManagerTest.kt` (along with their direct model/codec/repository/BLE contracts). `GattOperationQueue.kt`, `BlePermissionHelper.kt`, and `AndroidBleGattClient.kt` were not the primary target of this instance (covered by peer reviewer `android_reviewer_m3_1`), though `AndroidBleGattClient.kt` emission behavior (`_connectionState` / `_statusPackets`) was cross-checked for integration compatibility.

---

## 4. Conclusion

**Verdict: `APPROVE`**

`TelemetryTransferManager.kt` and `TelemetryTransferManagerTest.kt` satisfy all Milestone M3 Iteration 1 correctness, pure-Kotlin isolation, safety gating, resume/idempotency, `ACK_FLIGHT` ordering, and unit-test verification requirements. No Critical or Major findings were identified; two minor behavioral edge cases (UI Pause + Auto-Sync interaction for M4, and re-download on post-save ACK write failure) are documented as non-blocking notes.

---

## 5. Verification Method

Re-run the serialized unit test suite and pure-Kotlin/firmware checks from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace`:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
```

```bash
grep -n "android\." "Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt"
sha256sum "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```

Expected:
- Gradle exits `0` with `63/63` tests passing (`12/12` in `TelemetryTransferManagerTest`).
- `grep` exits `1` (0 matches).
- `.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
