# Handoff Report: Milestone M3 Iteration 1 — Serialized BLE GATT Client & Transfer State Machine

**Type:** Hard Handoff  
**Agent:** `android_worker_m3_1`  
**Target Project:** `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`

---

## 1. Observation

1. **Created Production Files (strictly within write ownership):**
   - `app/src/main/java/com/smartfrisbee/telemetry/ble/GattOperationQueue.kt` (pure Kotlin, zero `android.*` imports)
   - `app/src/main/java/com/smartfrisbee/telemetry/ble/BlePermissionHelper.kt`
   - `app/src/main/java/com/smartfrisbee/telemetry/ble/AndroidBleGattClient.kt`
   - `app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt` (pure Kotlin, zero `android.*` imports)

2. **Created Unit Test Files (strictly within write ownership):**
   - `app/src/test/java/com/smartfrisbee/telemetry/ble/GattOperationQueueTest.kt` (8 tests)
   - `app/src/test/java/com/smartfrisbee/telemetry/ble/BlePermissionHelperTest.kt` (2 tests)
   - `app/src/test/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManagerTest.kt` (12 tests)

3. **Serialized Gradle Verification (`flock /tmp/test_app_ver1_gradle.lock`):**
   - Command:
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
     cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
     flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
     ```
   - Result: `BUILD SUCCESSFUL in 32s` (exit code `0`).

4. **Test XML Counts (`app/build/test-results/testDebugUnitTest/*.xml`):**
   - `BlePermissionHelperTest`: `tests="2" skipped="0" failures="0" errors="0"`
   - `GattOperationQueueTest`: `tests="8" skipped="0" failures="0" errors="0"`
   - `TelemetryTransferManagerTest`: `tests="12" skipped="0" failures="0" errors="0"`
   - `ModelContractsTest` (M1): `tests="10" skipped="0" failures="0" errors="0"`
   - `BinaryCodecTest` (M2): `tests="10" skipped="0" failures="0" errors="0"`
   - `FlightSummaryCalculatorTest` (M2): `tests="5" skipped="0" failures="0" errors="0"`
   - `CsvFormatterTest` (M2): `tests="7" skipped="0" failures="0" errors="0"`
   - `FileFlightRepositoryTest` (M2): `tests="9" skipped="0" failures="0" errors="0"`
   - **Total:** `63` tests run, `63` passed, `0` failures, `0` errors, `0` skipped.

5. **Lint Report (`app/build/reports/lint-results-debug.xml`):**
   - `grep -nE 'severity="Error"|MissingPermission|NewApi|InlinedApi'` returned zero matches (`0` errors, `0` `MissingPermission`, `0` `NewApi`, `0` `InlinedApi`, `0` issues in `ble/` or `transfer/`).

6. **Pure-Kotlin Import Verification:**
   - `grep -n "android\." .../ble/GattOperationQueue.kt` -> 0 matches.
   - `grep -n "android\." .../transfer/TelemetryTransferManager.kt` -> 0 matches.

7. **Firmware Checksum Verification:**
   - `sha256sum "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"` -> `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (unmodified).

---

## 2. Logic Chain

1. **`GattOperationQueue.kt` & `BlePermissionHelper.kt` (`android_explorer_m3_1`):**
   - From `GattOperationQueue.kt`, an explicit synchronized `ArrayDeque<PendingOp<*>>` and single `activeOp` enforce strictly 1 GATT operation in flight, start `withTimeoutOrNull(timeoutMs)` only after `startedSignal` confirms initiation succeeded, support `cancelAll(reason)` for active and queued ops without breaking reuse across reconnects, enforce dual token + `(GattOperationType, tag)` callback validation, and rethrow `CancellationException` cleanly (with a `fallbackTimeoutJob` if cancelled while active on hardware).
   - From `BlePermissionHelper.kt`, `sdkInt: Int = Build.VERSION.SDK_INT` and `@SuppressLint("InlinedApi")` enable deterministic JVM testing for API 26/30 (`ACCESS_FINE_LOCATION`) vs API 31/35 (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`) while keeping `lintDebug` error-free.

2. **`AndroidBleGattClient.kt` (`android_explorer_m3_2` reconciled to `m3_1`):**
   - Reconciled directly to `GattOperationQueue`'s `GattOperationType`, `requestMtu`, `discoverServices`, `writeDescriptor(tag = ...)`, `readCharacteristic(tag = ...)`, `writeCharacteristic(tag = ...)`, `readRemoteRssi`, and `completeActiveWithStatus` (using `BleUuids.STATUS_CHAR_UUID`, `DATA_CHAR_UUID`, `CONTROL_CHAR_UUID` tags).
   - Uses `BluetoothManager.getAdapter()`, `ScanFilter` on `BleUuids.SERVICE_UUID` with `SCAN_MODE_LOW_LATENCY`, `BluetoothDevice.TRANSPORT_LE`, `connectAttemptId` generation fencing + `gatt.close()` cleanup, exponential-backoff auto-reconnect, serialized post-connect init (`requestMtu(247)` -> `discoverServices()` -> `STATUS` CCCD -> `DATA` CCCD -> initial `STATUS` read -> emit `Connected` + initial status -> `2500 ms` RSSI polling), API 33+ vs < 33 read/write/callback branching, and a zero-drop `Channel.UNLIMITED` `dataOutbox` feeding `MutableSharedFlow(extraBufferCapacity = 512)`.
   - Handles the early `onConnectionStateChange` race where Binder delivers a callback before `connectGatt` returns by initializing `bluetoothGatt` under `gattLock` if `attemptId == connectAttemptId.get()`.

3. **`TelemetryTransferManager.kt` (`android_explorer_m3_3`):**
   - Single-consumer `Channel.UNLIMITED` actor + 5 `CoroutineStart.UNDISPATCHED` flow collectors (`connectionState`, `mtu`, `rssi`, `statusPackets`, `dataPackets`) serialize all state transitions, UI state publications, and `FileFlightRepository` calls.
   - Restores any persisted `PartialTransferState` before draining `eventChannel`, enforces `MAX_SAMPLE_COUNT = 5_000_000`, gates auto-sync and manual sync strictly on `TRANSFER_READY && sampleCount > 0`, gates `Calibrate` (`0x04`) and `ZeroYawVel` (`0x05`) strictly on `IDLE || TRANSFER_READY`, preserves partial snapshots (`samples.copyOf()`, `receivedMask.copyOf()`) on disconnect / `IN_FLIGHT` interruption / pause and resumes from `nextMissingIdx`, invalidates stale flight IDs or changed sample counts, handles empty/OOB/duplicate/malformed chunks safely, guards trailing `TRANSFER_READY` via `recentlyAckedFlightId`, and sends `ACK_FLIGHT` strictly after `saveFlight` returns `Result.success`.

4. **Test Verification Findings Resolved During Implementation:**
   - In `kotlinx-coroutines-test:1.11.0`, `TestScope.advanceUntilIdle()` drains only `isForeground = true` events (`TestCoroutineScheduler$advanceUntilIdle$1$1`), whereas `TestScope.backgroundScope` attaches `BackgroundWork` (`isForeground = false`), which prevented `restorePersistedPartialBuffer()` / actor continuations from resuming under `advanceUntilIdle()`. Using a foreground child scope `CoroutineScope(coroutineContext + SupervisorJob())` (cancelled in `finally`) in `TelemetryTransferManagerTest` made `advanceUntilIdle()` drain all actor and collector resumptions deterministically.
   - `sampleAt(0)` in `TelemetryTransferManagerTest` previously computed `-(0 % 15).toDouble() = -0.0`, which differs from decoded `+0.0` under boxed `Double.equals`; fixed to `0.0`.

---

## 3. Caveats

1. `AndroidBleGattClient.kt` targets real Android `android.bluetooth.*` framework APIs and is verified via compilation (`assembleDebug`), `lintDebug`, and API signature verification against `android-36/android.jar` (`android_explorer_m3_2`), rather than live radio hardware (no physical ESP32 device attached in this environment).
2. No files outside the declared write-ownership matrix were modified (`model/`, `protocol/`, `csv/`, `storage/`, `AndroidManifest.xml`, `build.gradle.kts`, and `esp32_pico_imu_telemetry.ino` remain untouched).

---

## 4. Conclusion

Milestone M3 Iteration 1 is complete: `GattOperationQueue.kt`, `BlePermissionHelper.kt`, `AndroidBleGattClient.kt`, `TelemetryTransferManager.kt`, and all three unit test suites (`GattOperationQueueTest.kt`, `BlePermissionHelperTest.kt`, `TelemetryTransferManagerTest.kt`) are implemented, verified with `assembleDebug`, `63/63` passing JVM unit tests, `0` lint errors, zero `android.*` imports in `GattOperationQueue.kt` and `TelemetryTransferManager.kt`, and an unmodified `.ino` checksum. Ready for M3 audit and M4 UI integration.

---

## 5. Verification Method

Run the following serialized verification commands from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace`:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
```

And verify pure-Kotlin constraints and untouched firmware:

```bash
grep -n "android\." "Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ble/GattOperationQueue.kt"
grep -n "android\." "Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt"
sha256sum "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```

Expected:
- Gradle exits `0` with `63` tests (`0` failures, `0` errors, `0` skipped) and `0` lint errors.
- Both `grep` commands return exit code `1` (zero matches).
- `.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
