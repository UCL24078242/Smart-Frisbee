# Handoff Report — `android_challenger_m2_1` (M2 Iteration 1 Empirical Challenger)

**Verdict**: **APPROVE** / **CONFIRMED**

## Challenge Summary

**Overall risk assessment**: **LOW**

All M2 Gradle unit tests (`BinaryCodecTest`, `FlightSummaryCalculatorTest`, `CsvFormatterTest`, plus `FileFlightRepositoryTest` and `ModelContractsTest`) passed with 0 failures and 0 errors, and two standalone Kotlin adversarial probes compiled directly against the debug `classes.jar` (plus a Python AST cross-check against `python_telemetry_logger.py`) failed to reproduce any protocol, math, locale, or boundary bugs in `BinaryCodec`, `FlightSummaryCalculator`, or `CsvFormatter`.

---

## 1. Observation

1. **Gradle Unit Test Run (`:app:testDebugUnitTest`)**:
   - Command:
     `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && flock /tmp/test_app_ver1_gradle.lock ./gradlew :app:testDebugUnitTest --rerun --no-daemon --console=plain`
   - Result: `Command exited with code 0.` (`BUILD SUCCESSFUL in 11s`, `24 actionable tasks: 1 executed, 23 up-to-date`).
2. **JUnit XML Inspection** (`/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build/test-results/testDebugUnitTest/`):
   - `TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml`: `tests="10" skipped="0" failures="0" errors="0"`.
   - `TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml`: `tests="5" skipped="0" failures="0" errors="0"`.
   - `TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml`: `tests="7" skipped="0" failures="0" errors="0"`.
   - `TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml`: `tests="9" skipped="0" failures="0" errors="0"`.
   - `TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`: `tests="10" skipped="0" failures="0" errors="0"`.
   - Total observed across XML suites: **41/41 tests passed, 0 failures, 0 errors, 0 skipped**.
3. **Standalone `/tmp` Adversarial Probe 1 + Python AST Cross-Check** (compiled against `app/build/intermediates/compile_app_classes_jar/debug/bundleDebugClassesToCompileJar/classes.jar` with `kotlin-compiler-embeddable-2.3.21.jar` and executed on JDK 21):
   - `[PASS] Adversarial DATA sample: speed=655.35, ts=4294967295, magSpinDps=-7920` (confirmed `speed_cms = 0xFFFF` -> `655.35`, `timestamp_ms = 0xFFFFFFFFL` -> `4294967295L`, `mag_spin_dps = -7920` -> `-7920.0`, `magSpinRpm = -1320.0`, `magSpinHz = -22.0`, `flightId = 32769`, `firstIdx = 2147483649L`, `flags = 0x0002`, `reserved = 0x1234`).
   - `[PASS] Truncated / non-multiple-of-32 DATA chunks rejected (17 lengths), 230B chunk accepted` (tested lengths `0, 1, 2, 3, 4, 5, 7, 8, 31, 32, 37, 39, 69, 71, 229, 231, 261` all returned `Result.failure`; `6 + 7*32 = 230`-byte MTU-247 chunk decoded 7 samples).
   - `[PASS] encodeControl exact LE byte arrays for 0x01-0x05` (`StartTransfer(0xAABBCCDDL)` -> `[0x01, 0xDD, 0xCC, 0xBB, 0xAA]`; `AckFlight(0xBEEF)` -> `[0x02, 0xEF, 0xBE]`; `PauseTransfer` -> `[0x03]`; `Calibrate` -> `[0x04]`; `ZeroYawVel` -> `[0x05]`).
   - `[PASS] STATUS 12-byte decoding unsigned extremes and truncation` (lengths `0..11` failed; `0xFFFF` / `0xFFFFFFFF` / `0x07` decoded without sign extension).
   - `[PASS] CsvFormatter locale independence under Locale.GERMANY and Locale.FRANCE`:
     - `HEADER=millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`
     - `ROW=4294967295,-18.40,9.20,-179.99,-1.234,2.345,-9.807,-12.345,0.500,-0.010,655.350,-7920.00,-1320.00,-22.000,-3900.00`
     - Exact string identity across `Locale.US`, `Locale.GERMANY`, and `Locale.FRANCE` for `formatRow`, `formatCsv`, and `writeCsv`.
   - `[PASS] Python cross-verification: 15-col header exact match & row parses cleanly as 15 floats: millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps` (AST-extracted `fieldnames` from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` lines 76–81).
   - `[PASS] FlightSummaryCalculator edge cases (empty, single, non-monotonic, uint32 span)` (`sampleRateHz=0` with empty -> `0.0`, single -> `0.0`, non-monotonic `[0, 1000, 999]` -> `0.0`, `[0, 0xFFFFFFFFL]` -> `4294967.295`, negative `magSpinDps = -7920.0` -> `peakSpinRpm = 1320.0`, `peakSpinDps = 7920.0`).
4. **Standalone `/tmp` Adversarial Probe 2**:
   - `[PASS] Probe2 extra boundary checks all passed`: `decodeSample(ByteArray(32), Int.MAX_VALUE)` returned `Result.failure` (no int-overflow wrap), `readSample` advanced `ByteBuffer.position()` from `16` to `48`, equal timestamps `[1000L, 1000L]` with `sampleRateHz=0` yielded `durationSec=0.0`, `sampleRateHz=-1` threw `IllegalArgumentException`, and `CsvFormatter.defaultFileName(0xFFFF, 0L)` returned `smart_frisbee_flight_65535_19700101_000000.csv`.
5. **Cleanup & Workspace Integrity**:
   - `ls -d /tmp/m2_challenger_probe*` returned `[CLEAN] /tmp probes cleaned`.
   - `esp32_pico_imu_telemetry.ino` and `test_app_ver1` were not modified.

---

## 2. Logic Chain

1. Observation 1 & 2 show that the authoritative Gradle test task `:app:testDebugUnitTest` executes and passes all 41 JVM unit tests across M1 and M2 suites (`BinaryCodecTest` 10, `FlightSummaryCalculatorTest` 5, `CsvFormatterTest` 7, `FileFlightRepositoryTest` 9, `ModelContractsTest` 10).
2. Observation 3 & 4 independently verify the compiled debug bytecode (`classes.jar`) against every adversarial vector required by the specification without relying on M2's own test sources:
   - Little-endian unsigned masking (`& 0xFFFF`, `& 0xFFFFFFFFL`) prevents sign-extension on `speed_cms = 0xFFFF`, `timestamp_ms = 0xFFFFFFFFL`, `flight_id = 0xFFFF`, `sample_count = 0xFFFFFFFFL`, and `CONTROL` payloads `0x01`–`0x05`, while preserving signed `int16` decoding for `mag_spin_dps = -7920`.
   - Truncated and misaligned `DATA` chunks and short `STATUS` payloads fail cleanly via `Result.failure` rather than throwing uncaught exceptions or silently truncating samples.
   - `CsvFormatter` hardcodes `Locale.US` in `String.format`, `Formatter`, and `DateTimeFormatter`, defeating `Locale.GERMANY` and `Locale.FRANCE` decimal comma substitution, and produces an exact 15-column header matching `python_telemetry_logger.py`.
   - `FlightSummaryCalculator` guards `emptyList()`, `sampleRateHz == 0`, single-sample, equal-timestamp, and non-monotonic-timestamp inputs against division by zero and negative durations while computing `abs()` peaks for negative spin/roll/pitch.
3. Observation 5 confirms no temporary probes remain in `/tmp` and no stray files exist in `test_app_ver1`.

---

## 3. Stress Test Results

| Scenario | Expected Behavior | Actual Empirical Behavior | Result |
|---|---|---|---|
| `DATA` chunk with `speed_cms=0xFFFF`, `timestamp_ms=0xFFFFFFFFL`, `mag_spin_dps=-7920` | `speedMps=655.35`, `timestampMs=4294967295L`, `magSpinDps=-7920.0`, `rpm=-1320.0`, `hz=-22.0` | Exact match within `1e-9` | **PASS** |
| Truncated / non-32B-aligned `DATA` chunks (`len in {0..5,7,8,31,32,37,39,69,71,229,231,261}`) | `Result.failure` for all 17 lengths; `230B` MTU-247 chunk decodes 7 samples | All 17 failed; `230B` returned 7 samples | **PASS** |
| `encodeControl` for `0x01`–`0x05` | Exact LE byte arrays (`5B`, `3B`, `1B`, `1B`, `1B`) | Exact byte-for-byte match | **PASS** |
| `STATUS` 12B extremes & `<12B` truncation | `<12B` -> `Result.failure`; `0xFFFF`/`0xFFFFFFFF` unsigned | Exact match | **PASS** |
| `CsvFormatter` under `Locale.GERMANY` & `Locale.FRANCE` vs `python_telemetry_logger.py` | Decimal `.`, 15 cols, exact header match with Python `fieldnames` | Identical to `Locale.US` & Python AST `fieldnames` | **PASS** |
| `FlightSummaryCalculator` (`sampleRateHz==0`, empty, single, equal, non-monotonic, `0xFFFFFFFFL` span) | `0.0` for empty/single/equal/non-monotonic; `4294967.295` for max span; `abs()` peaks | Exact match | **PASS** |
| `decodeSample(..., offset=Int.MAX_VALUE)` & `readSample` buffer position | `Result.failure` (no overflow); `position` advances by 32 | Exact match | **PASS** |

---

## 4. Caveats

- **Serial vs BLE `mag_spin_rpm`/`mag_spin_hz` sign convention**: In `esp32_pico_imu_telemetry.ino` (lines 590–591, read-only firmware reference), the USB-Serial CSV telemetry computes `fabsf(mag_spin_dps) / 6.0f` and `fabsf(mag_spin_dps) / 360.0f` (unsigned magnitude), whereas `ANDROID_BLE_APP_SPEC.md` (line 132) and `ORIGINAL_REQUEST.md` (line 37) explicitly require signed `rpm = dps / 6.0`, `hz = dps / 360.0`, and `FlightSummaryCalculator` computes `max(|mag_spin_rpm|)` (spec line 77). `BinaryCodec` strictly implements the Android specification.
- **Scope note**: `AndroidCsvExporter` relies on Android framework `MediaStore`/`FileProvider`/`Context` APIs and was compiled in debug/unit-test builds rather than executed on an Android emulator; `FileFlightRepository` was verified via Gradle's 9 passing JVM unit tests (`FileFlightRepositoryTest`) and not separately probed in `/tmp` because the adversarial probe scope targeted `BinaryCodec`, `FlightSummaryCalculator`, and `CsvFormatter`.

---

## 5. Conclusion

**Verdict: `APPROVE` / `CONFIRMED`**

No bugs were reproduced in `BinaryCodec`, `FlightSummaryCalculator`, or `CsvFormatter`. The M2 implementation satisfies the binary protocol layout, endianness/signedness rules, malformed-chunk rejection, locale-independent 15-column CSV export matching `python_telemetry_logger.py`, and summary edge-case guards.

---

## 6. Verification Method

Re-run the full Gradle unit test suite and inspect the XML test reports:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew :app:testDebugUnitTest --rerun --no-daemon --console=plain
```
Inspect:
- `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml`
- `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml`
- `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml`

**Invalidation conditions**: Any subsequent edit to `BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `CsvFormatter.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, or `BleUuids.kt` invalidates this empirical sign-off and requires re-running both `:app:testDebugUnitTest` and the adversarial probe.
