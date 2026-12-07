# M1 Iteration 1 Empirical Challenge Handoff Report

**Verdict:** `APPROVE` / `CONFIRMED`

---

## 1. Observation

### 1.1 `ModelContractsTest` & Domain Model Boundary Assertions
Inspected `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt` and all 5 domain files under `app/src/main/java/com/smartfrisbee/telemetry/model/`:

- **`uint16` max (`65535`) & range guards**:
  - `ModelContractsTest.kt:125-132, 148, 151` tests `DiscStatus` with `flightId = 65535`, `sampleRateHz = 65535`, `staticMs = 65535`, and asserts `IllegalArgumentException` for `flightId = 65536` and `staticMs = -1`.
  - `ModelContractsTest.kt:170-171, 181` tests `TelemetrySample` with `flags = 0xFFFF`, `reserved = 0xFFFF`, and asserts `IllegalArgumentException` for `flags = 0x10000`.
  - `ModelContractsTest.kt:188-193` tests `TelemetryChunk(flightId = 65535, ...)`.
  - `ModelContractsTest.kt:114-120` tests `SampleFlags.fromRaw(0x8003)` -> `raw == 32771`, `zuptActive == true`, `magHandoverActive == true`, and rejects `SampleFlags(raw = -1)` and `SampleFlags(raw = 65536)`.
- **`uint32` max (`4294967295L` / `0xFFFFFFFFL`) & range guards**:
  - `ModelContractsTest.kt:129, 133, 149-150` tests `DiscStatus.sampleCount = 0xFFFFFFFFL`, verifies `maxStatus.payloadBytes == 0xFFFFFFFFL * 32L` (`137438953440L`, no 32-bit overflow), and asserts `IllegalArgumentException` for `-1L` and `0x1_0000_0000L`.
  - `ModelContractsTest.kt:157, 180` tests `TelemetrySample.timestampMs = 0xFFFFFFFFL` and rejects `-1L`.
  - `ModelContractsTest.kt:190, 194` tests `TelemetryChunk.firstIdx = 0xFFFFFFFFL`.
- **`sampleRateHz == 0` guard**:
  - `TelemetryModels.kt:62-63`: `if (sampleRateHz > 0) sampleCount.toDouble() / sampleRateHz.toDouble() else 0.0`.
  - `ModelContractsTest.kt:135-146`: tests `sampleRateHz = 0` with `sampleCount = 1240L`, asserting `estimatedDurationSec == 0.0` (`1e-9` delta), and `sampleRateHz = 100` asserting `12.4`.
- **Negative spin (`mag_spin_dps < 0`) & unsigned `speedMps` guard**:
  - `ModelContractsTest.kt:168-174`: tests `magSpinDps = -7920.0`, `gyroSpinDps = -7915.0`, asserting `magSpinRpm == -1320.0` and `magSpinHz == -22.0` (`1e-9` delta).
  - `TelemetryModels.kt:116-118` & `ModelContractsTest.kt:179`: `require(speedMps >= 0.0)` accepts `0.0` and rejects `-0.01`.
- **`StatusFlags.fromRaw((-1).toByte())`**:
  - `TelemetryModels.kt:22-32`: `fromRaw(rawByte: Byte)` calls `fromRaw(rawByte.toInt() and 0xFF)`.
  - `ModelContractsTest.kt:89-96`: asserts `StatusFlags.fromRaw((-1).toByte())` sets `psramFull = true`, `magOk = true`, `calibrated = true`, `raw == 255`, and rejects `StatusFlags(raw = -1)` / `StatusFlags(raw = 256)`.
- **`PartialTransferState.nextMissingIdx` & `isComplete`**:
  - `TelemetryModels.kt:233-242`: `nextMissingIdx` returns `receivedMask.indexOfFirst { !it }` or `sampleCount` if none; `isComplete` requires `sampleCount > 0 && receivedMask.all { it } && samples.all { it != null }`.
  - `ModelContractsTest.kt:197-236`: asserts `receivedCount == 2`, `nextMissingIdx == 1`, `isComplete == false` for `[s0, null, s2]` / `[true, false, true]`; asserts `nextMissingIdx == 2`, `isComplete == true` for `[s0, s2]` / `[true, true]`; asserts length-mismatch `IllegalArgumentException`.
- **`ControlCommand` opcodes and sizes**:
  - `ControlCommand.kt:3-43` & `ModelContractsTest.kt:276-307`:
    - `StartTransfer(0L)` and `StartTransfer(0xFFFFFFFFL)`: `opcode == 0x01`, `payloadSizeBytes == 5` (rejects `-1L` and `0x1_0000_0000L`).
    - `AckFlight(0)` and `AckFlight(65535)`: `opcode == 0x02`, `payloadSizeBytes == 3` (rejects `-1` and `65536`).
    - `PauseTransfer`: `opcode == 0x03`, `payloadSizeBytes == 1`.
    - `Calibrate`: `opcode == 0x04`, `payloadSizeBytes == 1`.
    - `ZeroYawVel`: `opcode == 0x05`, `payloadSizeBytes == 1`.

### 1.2 Independent Adversarial Bytecode Probe (`/tmp/m1_probe`, cleaned up)
Compiled and ran a standalone Java probe against `app/build/tmp/kotlin-classes/debug` (`kotlin-stdlib-2.3.21.jar`):
- `TelemetrySample` with `speedMps = Double.NaN` -> threw `IllegalArgumentException` (`NaN >= 0.0` is `false`).
- `TelemetrySample` with `speedMps = -0.0001` -> threw `IllegalArgumentException`.
- `SampleFlags.Companion.fromRaw(-1)` -> masked signed int `-1` to `raw == 65535`, `zuptActive == true`, `magHandoverActive == true`.
- `PartialTransferState` with `sampleCount = 0` -> `nextMissingIdx == 0`, `isComplete == false`.
- `PartialTransferState` with mismatched `receivedMask = [true, true]` and `samples = [sample, null]` -> `isComplete == false`.
- Output: `ALL ADVERSARIAL PROBE CHECKS PASSED` (exit code 0); `/tmp/m1_probe` removed afterward, zero stray files left in `test_app_ver1`.

### 1.3 Gradle `testDebugUnitTest --rerun-tasks --no-daemon` & JUnit XML
- Initial run (`./gradlew testDebugUnitTest --rerun-tasks --no-daemon --info`) collided with a concurrent Gradle build in the same workspace directory, failing in `:app:mergeDebugResources` (`ResourceCompilerRunnable` `No such file or directory` on `merged.dir/values/values.xml`).
- Clean standalone run (`JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain`):
  - Exited with code `0`: `BUILD SUCCESSFUL in 52s`, `24 actionable tasks: 24 executed`.
  - Note: Kotlin daemon emitted `dirty-sources.txt NoSuchFileException` / `Detected multiple Kotlin daemon sessions` from stale/concurrent daemon state and fell back cleanly to in-process compilation (`Using fallback strategy: Compile without Kotlin daemon`).
- JUnit XML report (`app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`, mtime `2026-11-23 08:39:21.442 +0000`):
  - `<testsuite name="com.smartfrisbee.telemetry.model.ModelContractsTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:39:20.840Z" hostname="ayman-arch-thinkpad" time="0.199">`
  - All 10 `@Test` methods executed with non-cached fresh timestamp (`bleUuidsAndOpcodesMatchSpec`, `contractsCanBeFakedOnPureJvm`, `discStatusUnsignedBoundsAndZeroRateGuard`, `controlCommandOpcodesAndUnsignedPayloads`, `sampleFlagsBitmaskAndUnsignedWordHandling`, `transferProgressAndConnectionState`, `telemetryChunkAndPartialTransferHelpers`, `discStateMappingAndStaticControlGating`, `statusFlagsBitmaskAndUnsignedByteHandling`, `telemetrySampleDerivedSpinAndUnsignedBounds`).

### 1.4 Debug APK & Merged `AndroidManifest.xml` Inspection
Inspected `app/build/outputs/apk/debug/app-debug.apk` (`18,879,502` bytes) via `$HOME/Android/Sdk/build-tools/36.0.0/aapt2 dump xmltree` and `unzip -l`, plus `app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml`:
- Package & SDK: `package="com.smartfrisbee.telemetry"`, `minSdkVersion=26`, `targetSdkVersion=35`, `compileSdkVersion=36`.
- Permissions in APK `AndroidManifest.xml`:
  - `android.permission.BLUETOOTH` (`maxSdkVersion=30`)
  - `android.permission.BLUETOOTH_ADMIN` (`maxSdkVersion=30`)
  - `android.permission.ACCESS_FINE_LOCATION` (`maxSdkVersion=30`)
  - `android.permission.ACCESS_COARSE_LOCATION` (`maxSdkVersion=30`)
  - `android.permission.BLUETOOTH_SCAN` (`usesPermissionFlags=0x00010000` -> `neverForLocation`)
  - `android.permission.BLUETOOTH_CONNECT`
- Feature in APK: `android.hardware.bluetooth_le` (`required=true`).
- Activity in APK: `com.smartfrisbee.telemetry.MainActivity` (`exported=true`, `android.intent.action.MAIN` + `android.intent.category.LAUNCHER`).
- Provider in APK: `androidx.core.content.FileProvider` (`authorities="com.smartfrisbee.telemetry.fileprovider"`, `exported=false`, `grantUriPermissions=true`, `meta-data` `android.support.FILE_PROVIDER_PATHS` -> `@xml/file_paths`).
- `res/xml/file_paths.xml` verified inside APK via `unzip -l` and `aapt2 dump xmltree`: `cache-path` (`exports/`), `files-path` (`exports/`), `external-files-path` (`Download/`).
- Firmware integrity: `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` mtime `2026-11-05 11:40:01` (untouched).

---

## 2. Logic Chain
1. `ModelContractsTest.kt` defines 10 non-trivial test methods directly exercising all unsigned (`uint8`/`uint16`/`uint32`), signed negative spin, zero-rate, bitflag, partial-transfer resume, and `ControlCommand` opcode/size invariants against `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md` (Obs 1.1).
2. Re-running `./gradlew testDebugUnitTest --rerun-tasks --no-daemon` executed all 24 Gradle tasks without cache reuse and produced a fresh JUnit XML report with 10/10 passing tests and 0 skipped/failures/errors (Obs 1.3), while an independent Java probe compiled directly against the debug `.class` outputs confirmed edge-case behavior including `Double.NaN` rejection and `0`-sample/mismatched `PartialTransferState` handling (Obs 1.2).
3. Inspecting the binary `AndroidManifest.xml` and `res/xml/file_paths.xml` inside `app-debug.apk` with `aapt2` and `unzip -l` (rather than trusting source XML alone) proved that the packaged APK contains all required legacy and Android 12+ BLE permissions, `neverForLocation`, `bluetooth_le` hardware feature, `MainActivity` launcher activity, and `FileProvider` configuration (Obs 1.4).

---

## 3. Caveats
- **Kotlin `data class` `.copy()` quirk on `TelemetrySample` (non-blocking for M1, relevant to M2/M3)**: `magSpinRpm` and `magSpinHz` are primary-constructor properties with default expressions (`magSpinDps / 6.0`, `magSpinDps / 360.0`). Calling `sample.copy(magSpinDps = newValue)` without explicitly overriding `magSpinRpm` and `magSpinHz` retains the previous instance's values. M2/M3/tests should construct new `TelemetrySample` instances rather than using `.copy(magSpinDps = ...)`.
- **`DiscStatus.sampleCount` (`Long`) vs `PartialTransferState.sampleCount` (`Int`) (relevant to M3)**: `DiscStatus.sampleCount` supports full `uint32` (`0..4294967295`), whereas `PartialTransferState` and `FlightSummary` use `Int`. M3 should guard against `sampleCount > Int.MAX_VALUE` (or PSRAM capacity) on malformed `STATUS` packets before converting `.toInt()`.
- **`PartialTransferState.nextMissingIdx` vs `samples` nullability**: `nextMissingIdx` inspects `receivedMask` (`indexOfFirst { !it }`), while `isComplete` checks both `receivedMask.all { it }` and `samples.all { it != null }`. Callers must keep `receivedMask[i]` and `samples[i] != null` synchronized.
- **Concurrent Gradle builds**: Running multiple `./gradlew` processes simultaneously in `test_app_ver1` causes `:app:mergeDebugResources` and Kotlin daemon cache collisions (observed in the first run). Orchestrator/workers should serialize Gradle runs.
- **On-device runtime**: `MainActivity` launch and `FileProvider` URI sharing on a physical Android device/emulator are out of scope for M1 and remain to be verified in M4/E2E.

---

## 4. Conclusion
**Verdict: `APPROVE` / `CONFIRMED`** for Milestone M1 Iteration 1.
All M1 domain models, interface contracts, boundary validations (`uint16`/`uint32` max, `sampleRateHz == 0`, negative `magSpinDps`, `StatusFlags.fromRaw((-1).toByte())`, `PartialTransferState.nextMissingIdx`, `ControlCommand` opcodes/sizes), unit test execution (`10/10` passing in fresh JUnit XML), and packaged `app-debug.apk` manifest/resources (`MainActivity`, `FileProvider`, `file_paths.xml`, Android 12+ and legacy BLE permissions) are empirically verified and conform to `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md`. No implementation bugs were found in M1.

---

## 5. Verification Method
Re-run the exact verification commands in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (ensure no other Gradle build is running concurrently):
1. Unit tests (non-cached):
   ```bash
   JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   ```
   Inspect `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml` (`tests="10" skipped="0" failures="0" errors="0"`).
2. APK manifest & resources:
   ```bash
   "$HOME/Android/Sdk/build-tools/36.0.0/aapt2" dump xmltree app/build/outputs/apk/debug/app-debug.apk --file AndroidManifest.xml
   "$HOME/Android/Sdk/build-tools/36.0.0/aapt2" dump xmltree app/build/outputs/apk/debug/app-debug.apk --file res/xml/file_paths.xml
   unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E "AndroidManifest.xml|file_paths.xml|classes.*dex"
   ```
   Invalidation conditions: any test failure/skip in `ModelContractsTest.xml`, missing BLE permission or `FileProvider` entry in `aapt2` dump, or modified `esp32_pico_imu_telemetry.ino`.
