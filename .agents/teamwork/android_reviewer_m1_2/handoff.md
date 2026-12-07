# M1 Iteration 1 Review & Adversarial Handoff Report (`android_reviewer_m1_2`)

**Handoff Type:** Hard (Task Complete)
**Verdict:** `APPROVE`
**Overall Risk Assessment:** `LOW`

---

## 1. Observation

### 1.1 Files Directly Inspected
All paths under `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/` unless otherwise noted:
- `app/src/main/java/com/smartfrisbee/telemetry/model/BleUuids.kt` (lines 1–26)
- `app/src/main/java/com/smartfrisbee/telemetry/model/DiscState.kt` (lines 1–19)
- `app/src/main/java/com/smartfrisbee/telemetry/model/TelemetryModels.kt` (lines 1–311)
- `app/src/main/java/com/smartfrisbee/telemetry/model/ControlCommand.kt` (lines 1–44)
- `app/src/main/java/com/smartfrisbee/telemetry/model/Contracts.kt` (lines 1–58)
- `app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt` (lines 1–487)
- `app/src/main/AndroidManifest.xml` (lines 1–61)
- `app/build.gradle.kts` (lines 1–80)
- `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt` (lines 1–37)
- Reference docs: `ANDROID_BLE_APP_SPEC.md`, `.agents/teamwork/ORIGINAL_REQUEST.md`, `.agents/teamwork/orchestrator_1/PROJECT.md`, `.agents/teamwork/android_worker_m1_1/handoff.md`, `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`.

### 1.2 Spec & Contract Checks Observed
1. **GATT UUIDs, MTU & Framing (`BleUuids.kt:5-25`):**
   - `SERVICE_UUID = 7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `STATUS_CHAR_UUID = 7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `DATA_CHAR_UUID = 7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `CONTROL_CHAR_UUID = 7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `CCCD_UUID = 00002902-0000-1000-8000-00805f9b34fb`
   - `TARGET_MTU = 247`, `ATT_HEADER_OVERHEAD_BYTES = 3`, `STATUS_PAYLOAD_BYTES = 12`, `DATA_HEADER_BYTES = 6`, `TELEMETRY_SAMPLE_BYTES = 32`, `MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU = 7` (`6 + 7 * 32 = 230 <= 244`).
   - Opcodes: `OPCODE_START_TRANSFER = 0x01`, `OPCODE_ACK_FLIGHT = 0x02`, `OPCODE_PAUSE_TRANSFER = 0x03`, `OPCODE_CALIBRATE = 0x04`, `OPCODE_ZERO_YAW_VEL = 0x05`.
2. **`DiscState` & Static Control Gating (`DiscState.kt:3-18`):**
   - `IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)`.
   - `isStaticControlAllowed: Boolean get() = this == IDLE || this == TRANSFER_READY`.
   - `fromCode(code: Int)` maps unknown codes to `UNKNOWN`.
3. **Flags, Unsigned Safety & Telemetry Models (`TelemetryModels.kt:3-310`):**
   - `StatusFlags` (`BIT_PSRAM_FULL = 0x01`, `BIT_MAG_OK = 0x02`, `BIT_CALIBRATED = 0x04`): `fromRaw(Int)` masks `and 0xFF`, `fromRaw(Byte)` masks `rawByte.toInt() and 0xFF`, `init` enforces `raw in 0..0xFF`.
   - `SampleFlags` (`BIT_ZUPT = 0x0001`, `BIT_MAG_HANDOVER = 0x0002`): `fromRaw(Int)` masks `and 0xFFFF`, `init` enforces `raw in 0..0xFFFF`.
   - `DiscStatus`: enforces `flightId in 0..0xFFFF`, `sampleCount in 0L..0xFFFFFFFFL`, `sampleRateHz in 0..0xFFFF`, `staticMs in 0..0xFFFF`; `payloadBytes = sampleCount * 32L`; `estimatedDurationSec` guards `sampleRateHz > 0`.
   - `TelemetrySample`: `magSpinRpm = magSpinDps / 6.0`, `magSpinHz = magSpinDps / 360.0`; `init` enforces `timestampMs in 0L..0xFFFFFFFFL`, `speedMps >= 0.0` (also rejects `Double.NaN`), `flags in 0..0xFFFF`, `reserved in 0..0xFFFF`.
   - `TelemetryChunk`, `FlightSummary`, `SavedFlightMeta`, `PartialTransferState`, `TransferProgress`: enforce unsigned ranges (`0..0xFFFF` / `0L..0xFFFFFFFFL`), non-negative counts/durations, matching `samples.size == sampleCount` and `receivedMask.size == sampleCount`, and `PartialTransferState.isComplete` requires `sampleCount > 0`.
4. **`ControlCommand` (`ControlCommand.kt:3-43`):**
   - `StartTransfer(startIdx: Long)`: `0x01`, `payloadSizeBytes = 5`, `startIdx in 0L..0xFFFFFFFFL`.
   - `AckFlight(flightId: Int)`: `0x02`, `payloadSizeBytes = 3`, `flightId in 0..0xFFFF`.
   - `PauseTransfer`: `0x03`, `payloadSizeBytes = 1`.
   - `Calibrate`: `0x04`, `payloadSizeBytes = 1`.
   - `ZeroYawVel`: `0x05`, `payloadSizeBytes = 1`.
5. **Interface Contracts (`Contracts.kt:6-57`):**
   - `BleTransport`, `FlightRepository`, `CsvExportResult`, `CsvExportPort` match `PROJECT.md § Interface Contracts` (lines 142–166), using only `kotlinx.coroutines.flow.{Flow, StateFlow}` and `model.*` types.

### 1.3 Verification Commands & Results
1. **Pure-Kotlin Isolation & Firmware Integrity:**
   - Command:
     ```bash
     grep -R "import android\." "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/" || echo "NO_ANDROID_IMPORTS_IN_MODEL"
     sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
     ```
   - Output:
     - `NO_ANDROID_IMPORTS_IN_MODEL` (exit code `0`)
     - `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`
2. **Unit Test Execution (Requested Command + Forced Task Rerun):**
   - Note: An earlier `--rerun-tasks` attempt collided on `mergeDebugResources` because another parallel reviewer process was running `--rerun-tasks` in the same `test_app_ver1/app/build/` directory at the same time. After concurrent builds finished, both commands below ran cleanly:
   - Command 1:
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew testDebugUnitTest --no-daemon
     ```
     Result: exit code `0`, `BUILD SUCCESSFUL in 10s`.
   - Command 2 (forced fresh execution of `:app:testDebugUnitTest`):
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew :app:testDebugUnitTest --rerun --no-daemon
     ```
     Result: exit code `0`, `BUILD SUCCESSFUL in 11s` (`24 actionable tasks: 1 executed, 23 up-to-date`).
   - Test XML (`app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`, `timestamp="2026-11-23T08:39:50.766Z"`):
     `tests="10" skipped="0" failures="0" errors="0"`. All 10 test methods passed.

---

## 2. Review Summary & Adversarial Challenge Assessment

**Verdict:** `APPROVE`

### Verified Claims
- All GATT UUIDs (`7c8a0000`..`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`, `00002902-0000-1000-8000-00805f9b34fb`) and `TARGET_MTU = 247` → verified via `BleUuids.kt` vs `ANDROID_BLE_APP_SPEC.md § 3–4` → **PASS**.
- All `CONTROL` opcodes (`0x01`..`0x05`) and payload sizes (`5`, `3`, `1`, `1`, `1`) → verified via `BleUuids.kt` & `ControlCommand.kt` vs `ANDROID_BLE_APP_SPEC.md § 3.3` → **PASS**.
- `DiscState` codes (`0..4`, `UNKNOWN=-1`) and `isStaticControlAllowed` (`IDLE`, `TRANSFER_READY`) → verified via `DiscState.kt` vs `ANDROID_BLE_APP_SPEC.md § 2, § 3.1` → **PASS**.
- `StatusFlags` & `SampleFlags` bitmasks and unsigned byte/word masking → verified via `TelemetryModels.kt` & `ModelContractsTest.kt` → **PASS**.
- `TelemetrySample` derived spin (`magSpinRpm = magSpinDps / 6.0`, `magSpinHz = magSpinDps / 360.0`) → verified via `TelemetryModels.kt:106-107` vs `ANDROID_BLE_APP_SPEC.md § 3.2` → **PASS**.
- Zero `android.*` imports in `model/*.kt` and unsigned bounds checks on `uint8`/`uint16`/`uint32` fields → verified via `grep` and `TelemetryModels.kt` / `ControlCommand.kt` → **PASS**.
- `Contracts.kt` (`BleTransport`, `FlightRepository`, `CsvExportPort`) matches `PROJECT.md § Interface Contracts` → verified via `Contracts.kt` & `Fake*` JVM test implementations in `ModelContractsTest.kt` → **PASS**.
- `./gradlew testDebugUnitTest --no-daemon` and forced `:app:testDebugUnitTest --rerun` pass 10/10 tests → **PASS**.
- Integrity audit: No hardcoded test answers, no dummy/facade production code, `esp32_pico_imu_telemetry.ino` SHA-256 unchanged → **PASS**.

### Adversarial Challenges (Non-Blocking Notes for Downstream M2/M3)
1. **[Low] `PartialTransferState.sampleCount` (`Int`) vs `DiscStatus.sampleCount` (`Long` / `uint32`):**
   - *Assumption challenged:* `DiscStatus.sampleCount` allows up to `0xFFFFFFFFL`, while `PartialTransferState` and `FlightRepository.savePartialBuffer` index samples with signed `Int`.
   - *Attack scenario:* A malformed or corrupt `STATUS` notification with `sample_count > Int.MAX_VALUE` (or unreasonably large vs 2 MB PSRAM = 65,536 samples) passed straight to `Array<TelemetrySample?>(sampleCount)` in M3 would cause `NegativeArraySizeException` or `OutOfMemoryError`.
   - *Mitigation (for M3):* Enforce an explicit upper-bound check in `TelemetryTransferManager` before allocating the transfer buffer.
2. **[Low] `PartialTransferState` mask/sample consistency:**
   - *Assumption challenged:* `nextMissingIdx` and `receivedCount` inspect `receivedMask`, while `isComplete` checks both `receivedMask.all { it }` and `samples.all { it != null }`.
   - *Attack scenario:* If a caller sets `receivedMask[i] = true` while leaving `samples[i] = null`, `nextMissingIdx` returns `sampleCount` while `isComplete` remains `false`.
   - *Mitigation (for M2/M3):* Keep `samples[i]` and `receivedMask[i]` updated atomically in `FileFlightRepository` and `TelemetryTransferManager`.
3. **[Low] Constructor default overrides in `StatusFlags` and `TelemetrySample`:**
   - *Assumption challenged:* `StatusFlags(psramFull = true, raw = 0)` or `TelemetrySample(..., magSpinDps = 600.0, magSpinRpm = 0.0, ...)` is syntactically legal because computed properties are default constructor parameters (as specified in `PROJECT.md`).
   - *Mitigation (for M2):* Ensure `BinaryCodec` constructs `StatusFlags` via `StatusFlags.fromRaw(...)` and leaves `magSpinRpm` / `magSpinHz` at their derived defaults.

---

## 3. Logic Chain

1. Inspecting `BleUuids.kt`, `DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, and `Contracts.kt` line-by-line confirms 1:1 parity with `ANDROID_BLE_APP_SPEC.md`, `ORIGINAL_REQUEST.md`, and `PROJECT.md § Interface Contracts` (Observations 1.1, 1.2).
2. Explicit `init` range checks (`0..0xFF`, `0..0xFFFF`, `0L..0xFFFFFFFFL`, `speedMps >= 0.0`) and `and 0xFF` / `and 0xFFFF` masking in `fromRaw` protect against JVM signed `Byte`/`Short` sign-extension and negative/overflow inputs, while `DiscStatus.payloadBytes` (`Long`) and `estimatedDurationSec` (`sampleRateHz > 0` guard) prevent arithmetic overflow and division by zero (Observation 1.2.3).
3. `grep` confirms zero `android.*` imports in `model/*.kt`, and `ModelContractsTest.kt` compiles and exercises `BleTransport`, `FlightRepository`, and `CsvExportPort` with pure-JVM fakes, proving M2/M3/M4/E2E can build and unit-test on top of `model/` without Android runtime dependencies (Observations 1.2.5, 1.3.1, 1.3.2).
4. Fresh execution of `./gradlew testDebugUnitTest --no-daemon` and `./gradlew :app:testDebugUnitTest --rerun --no-daemon` exited `0` with all 10 unit tests passing (`TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`), while `esp32_pico_imu_telemetry.ino` retained its exact original SHA-256 checksum (Observation 1.3).

---

## 4. Caveats

- Scope of this review is Milestone M1 Iteration 1 (`model/*.kt` and `ModelContractsTest.kt`). M2 (`protocol/`, `csv/`, `storage/`), M3 (`ble/`, `transfer/`), and M4 (`ui/`) are not yet implemented and could not be executed.
- Note that `app/build.gradle.kts` uses resolved published library versions (`compose-bom:2026.06.01`, `navigation-compose:2.9.8`, `lifecycle-*-compose:2.10.0`, `kotlinx-serialization-json:1.11.0`) rather than the draft version numbers in `PROJECT.md` prose (`2026.11.01`, `2.10.2`, `2.11.1`, `1.13.0`); this builds cleanly and does not affect `model/*.kt` contracts.

---

## 5. Conclusion

**APPROVE.** Milestone M1 Iteration 1 domain models (`BleUuids.kt`, `DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, `Contracts.kt`) and unit tests (`ModelContractsTest.kt`) strictly conform to `ANDROID_BLE_APP_SPEC.md`, `ORIGINAL_REQUEST.md`, and `PROJECT.md § Interface Contracts`, maintain pure-Kotlin isolation with zero `android.*` imports, enforce unsigned bounds safety, pass all 10 JVM unit tests, and leave `esp32_pico_imu_telemetry.ino` untouched. M2, M3, M4, and E2E tracks are unblocked to build on top of these contracts.

---

## 6. Verification Method

Run the following independent verification commands:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21"
export ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
./gradlew testDebugUnitTest --no-daemon
./gradlew :app:testDebugUnitTest --rerun --no-daemon
grep -R "import android\." "app/src/main/java/com/smartfrisbee/telemetry/model/" || echo "NO_ANDROID_IMPORTS_IN_MODEL"
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
- **Expected:** Exit code `0`, `10` tests passing with `0` failures/errors/skips in `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`, `NO_ANDROID_IMPORTS_IN_MODEL`, and SHA-256 `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
- **Invalidation conditions:** Any subsequent modification to `app/src/main/java/com/smartfrisbee/telemetry/model/*.kt`, `app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt`, or `app/build.gradle.kts` invalidates this approval and requires re-running the verification commands above.
