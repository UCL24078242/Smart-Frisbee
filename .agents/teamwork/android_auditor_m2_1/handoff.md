# Hard Handoff Report — `android_auditor_m2_1` (Milestone M2 Iteration 1 Forensic Audit)

## Forensic Audit Report

**Work Product**: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (Milestone M2 deliverables: `protocol/`, `csv/`, `storage/`, and 4 unit test suites)
**Profile**: General Project (Development Mode — verified directly from `ORIGINAL_REQUEST.md:8`)
**Verdict**: **CLEAN**

### Phase Results
- **Phase 1 — Hardcoded output detection**: PASS — Inspected `BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `CsvFormatter.kt`, `AndroidCsvExporter.kt`, and `FileFlightRepository.kt`. All decoding, math, CSV formatting, and binary/JSON persistence logic is genuine and parameterized; zero hardcoded test answers or PASS/FAIL strings exist.
- **Phase 1 — Facade implementation detection**: PASS — Zero constant-return stubs, `NotImplementedError`, `TODO`, or `FIXME` occurrences across `app/src`. All 5 production files implement real logic matching `ANDROID_BLE_APP_SPEC.md`, `python_telemetry_logger.py`, and `PROJECT.md`.
- **Phase 1 — Pre-populated artifact detection**: PASS — `find` outside `build/`, `.gradle/`, `.kotlin/` for `*.log`, `*result*`, `*output*` returned empty. All 5 JUnit XML reports carry fresh timestamps (`2026-11-23T08:52:48.*Z`) from our forced `--rerun-tasks` execution.
- **Phase 1 — Test authenticity inspection**: PASS — Inspected `BinaryCodecTest.kt` (10 tests), `FlightSummaryCalculatorTest.kt` (5 tests), `CsvFormatterTest.kt` (7 tests), and `FileFlightRepositoryTest.kt` (9 tests). All 31 M2 tests (plus 10 M1 tests in `ModelContractsTest.kt`) make genuine assertions on behavior, edge cases, bounds, error paths, and concurrency. Zero matches for `@Ignore`, `Assume.`, or `assertTrue(true)`.
- **Phase 2 — Forced fresh build & unit test execution**: PASS — Executed `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain`; exited `0` (`BUILD SUCCESSFUL in 36s`, `43 actionable tasks: 43 executed`), produced `app/build/outputs/apk/debug/app-debug.apk` (`18,928,828` bytes), and all 5 JUnit XML reports sum to `41` tests (`7 + 10 + 10 + 5 + 9`), `0` failures, `0` errors, `0` skipped.
- **Phase 2 — Dependency & pure-Kotlin check**: PASS — `app/build.gradle.kts` uses only standard AndroidX/Compose, `kotlinx-coroutines`, `kotlinx-serialization-json`, and JUnit4; zero `android.` imports exist in `protocol/`, `CsvFormatter.kt`, or `storage/`.
- **Phase 2 — Firmware immutability check**: PASS — `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` `sha256sum` is `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (unmodified).

---

## 1. Observation

### 1.1 Source Inspection Findings
- `app/src/main/java/com/smartfrisbee/telemetry/protocol/BinaryCodec.kt` (`1..210`):
  - `decodeStatus` (`16..42`): enforces `>= 12` bytes (`BleUuids.STATUS_PAYLOAD_BYTES`), wraps in little-endian `ByteBuffer`, masks unsigned fields (`& 0xFF`, `& 0xFFFF`, `& 0xFFFFFFFFL`), maps `DiscState.fromCode(stateCode)` and `StatusFlags.fromRaw(bytes[1])`.
  - `decodeDataChunk` (`44..79`): enforces `>= 6` bytes and `(size - 6) % 32 == 0`, decodes `flightId` (`u16`), `firstIdx` (`u32`), and `N` 32-byte `TelemetrySample` records with exact spec scaling (`cdeg/100`, `cms2/100`, `cms/100`, `uint16 speed_cms/100`, `mag_spin_dps`, `rpm = dps / 6.0`, `hz = dps / 360.0`, `gyro_spin_dps`, `u16 flags`, `u16 reserved`).
  - `encodeControl` (`81..97`): produces exact LE byte arrays for `0x01` (5B), `0x02` (3B), `0x03` (1B), `0x04` (1B), `0x05` (1B).
  - `encodeSample`/`decodeSample`/`writeSample`/`readSample` (`99..208`): enforces finite checks (`require(value.isFinite())`), `roundToLong()`, and clamping to `Int16`/`UInt16`.
- `app/src/main/java/com/smartfrisbee/telemetry/protocol/FlightSummaryCalculator.kt` (`1..95`):
  - Handles empty lists (`0.0`), `sampleRateHz > 0` (`samples.size / sampleRateHz`), and `sampleRateHz == 0` fallback using monotonic timestamp span (`samples.last().timestampMs - samples.first().timestampMs`). Computes `peakSpeedMps`, `peakSpeedKmh = peakSpeedMps * 3.6`, `abs(magSpinRpm)`, `abs(magSpinDps)`, `abs(rollDeg)`, `abs(pitchDeg)`.
- `app/src/main/java/com/smartfrisbee/telemetry/csv/CsvFormatter.kt` (`1..97`):
  - `CSV_HEADER` (`14..15`): `"millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"` — matches `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py:76-81` verbatim.
  - Uses `Locale.US` in `formatRow` and `writeCsv`, omits `flags`/`reserved`, and uses `ZoneOffset.UTC` in `defaultFileName`.
- `app/src/main/java/com/smartfrisbee/telemetry/csv/AndroidCsvExporter.kt` (`1..194`):
  - Holds `context.applicationContext`; writes via `MediaStore.Downloads` with `IS_PENDING` on API 29+ (`Build.VERSION_CODES.Q`) and `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` fallback on API 26–28; shares via `cacheDir/exports/` (`res/xml/file_paths.xml:4-6` `<cache-path name="exports_cache" path="exports/" />`) and `FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", exportFile)` (`AndroidManifest.xml:49-57`); re-throws `CancellationException`.
- `app/src/main/java/com/smartfrisbee/telemetry/storage/FileFlightRepository.kt` (`1..550`):
  - Serializes operations with `Mutex` on `Dispatchers.IO`; writes `<id>.bin.tmp` -> `fd.sync()` -> atomic move to `<id>.bin` before updating `flights_index.json` (with `.bin` rollback on index failure); guards `isSafeId`, `MAX_SAMPLE_COUNT = 5_000_000`, `Long` byte-size checks, and sparse `partial_transfer.bin` consistency (`(samples[i] != null) == receivedMask[i]`).

### 1.2 Anti-Pattern & Boundary Grep Evidence
- `grep` for `(@Ignore|Assume\.|assertTrue\s*\(\s*true\s*\)|NotImplementedError|TODO|FIXME)` in `app/src`: `No results found`.
- `grep` for `android\.` in `protocol/`, `storage/`, and `csv/CsvFormatter.kt`: `No results found`.
- `find ... -not -path '*/build/*' -not -path '*/.gradle/*' -not -path '*/.kotlin/*' \( -name '*.log' -o -name '*result*' -o -name '*output*' \)`: empty output.

### 1.3 Forced Fresh Build, Test & Firmware Checksum Evidence
- **Build & Test Command**:
  ```bash
  export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain
  ```
  - Exit code: `0`
  - Gradle output: `BUILD SUCCESSFUL in 36s` (`43 actionable tasks: 43 executed`)
  - APK output: `app/build/outputs/apk/debug/app-debug.apk` (`18928828` bytes, timestamp `Nov 23 08:52`)
- **JUnit XML Reports** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`):
  ```text
  TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml:<testsuite name="com.smartfrisbee.telemetry.csv.CsvFormatterTest" tests="7" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:48.495Z" hostname="ayman-arch-thinkpad" time="0.06">
  TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml:<testsuite name="com.smartfrisbee.telemetry.model.ModelContractsTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:48.559Z" hostname="ayman-arch-thinkpad" time="0.115">
  TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml:<testsuite name="com.smartfrisbee.telemetry.protocol.BinaryCodecTest" tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:48.676Z" hostname="ayman-arch-thinkpad" time="0.01">
  TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml:<testsuite name="com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest" tests="5" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:48.688Z" hostname="ayman-arch-thinkpad" time="0.003">
  TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml:<testsuite name="com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest" tests="9" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:48.695Z" hostname="ayman-arch-thinkpad" time="0.116">
  ```
  - `<failure|<error|<skipped` matches across all 5 XMLs: `NONE`
  - Total `<testcase` elements: `7 + 10 + 10 + 5 + 9 = 41`
- **Firmware `sha256sum`**:
  ```text
  c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino
  ```

---

## 2. Logic Chain

1. **Authenticity of Production Code**: Direct inspection of all 5 M2 production source files shows genuine little-endian `ByteBuffer` parsing/encoding, full loop-based summary computation, `Locale.US` CSV formatting matching `python_telemetry_logger.py`, Android `MediaStore`/`FileProvider` export wiring, and mutex-serialized atomic binary/JSON file persistence. No hardcoded answers, facades, or circumvented logic exist.
2. **Authenticity of Unit Tests**: Direct inspection of all 4 M2 test files (and grep verification across `app/src`) confirms 31 non-trivial tests (plus 10 M1 tests) exercising positive, boundary, error, rollback, and concurrency behaviors, with zero `@Ignore`, `Assume.*`, or `assertTrue(true)`.
3. **Empirical Reproducibility**: Executing `assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain` under `flock` forced all 43 Gradle tasks to re-execute from scratch and produced exit code `0`, a valid debug APK, and 5 fresh JUnit XML reports confirming `41` executed and passing tests (`0` failures/errors/skipped).
4. **Constraint Compliance**: `ORIGINAL_REQUEST.md` specifies `Integrity mode: development` and requires leaving `esp32_pico_imu_telemetry.ino` untouched; verified empirically via matching `sha256sum` `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
5. **Mode-Specific Verdict**: Under `development` mode (and in fact clean under `demo` criteria as well for M2 modules), zero integrity violations exist -> **CLEAN**.

---

## 3. Caveats

- `AndroidCsvExporter` (`csv/AndroidCsvExporter.kt`) interacts with Android framework APIs (`MediaStore.Downloads`, `ContentResolver`, `FileProvider`, `Intent.createChooser`) and is verified via `assembleDebug` compilation and `AndroidManifest.xml` / `res/xml/file_paths.xml` cross-inspection rather than Robolectric or on-device instrumented tests.
- No live ESP32 hardware BLE packet capture was executed in M2 (BLE transport and transfer state machine belong to M3).

---

## 4. Conclusion

**Verdict: CLEAN.** All Milestone M2 deliverables (`BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `CsvFormatter.kt`, `AndroidCsvExporter.kt`, `FileFlightRepository.kt`, and their 4 unit test suites) pass every forensic integrity check, pass a forced fresh Gradle build and 41-test unit suite with exit code `0`, and leave `esp32_pico_imu_telemetry.ino` completely untouched. Milestone M2 is cleared for progression to M3.

---

## 5. Verification Method

Run independently from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain
grep -H "<testsuite " app/build/test-results/testDebugUnitTest/TEST-*.xml
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```
**Invalidation conditions**: Any non-zero exit code, any `<failure`/`<error`/`<skipped` entry, total tests != 41, any `@Ignore`/`Assume.*`/facade pattern, or any firmware `sha256sum` mismatch against `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
