# Handoff Report — `android_challenger_m4_1` (Milestone M4 Empirical Challenge)

**Verdict:** **APPROVE**  
**Handoff Type:** Hard (Challenge & empirical verification complete)  
**Overall Risk Assessment:** LOW

---

## 1. Observation

1. **Serialized Gradle `--rerun-tasks` Execution**:
   - Command run:
     ```bash
     export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
     cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
     flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
     ```
   - Result: Exited `0` (`BUILD SUCCESSFUL in 43s`, `24 actionable tasks: 24 executed`).
2. **Generated JUnit XML Verification (`app/build/test-results/testDebugUnitTest/`)**:
   - Parsed all 11 XML suites (`timestamp="2026-11-23T09:34:53Z"`–`09:34:54Z`): **87 tests, 0 failures, 0 errors, 0 skipped**:
     - `TEST-com.smartfrisbee.telemetry.ui.MainViewModelTest.xml`: **7 tests**, 0 failures, 0 errors, 0 skipped (`time="0.078"`).
     - `TEST-com.smartfrisbee.telemetry.ui.HomeFormattersTest.xml`: **7 tests**, 0 failures, 0 errors, 0 skipped (`time="0.012"`).
     - `TEST-com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest.xml`: **10 tests**, 0 failures, 0 errors, 0 skipped (`time="0.016"`).
     - M1–M3 suites (`BlePermissionHelperTest`: 2, `GattOperationQueueTest`: 8, `CsvFormatterTest`: 7, `ModelContractsTest`: 10, `BinaryCodecTest`: 10, `FlightSummaryCalculatorTest`: 5, `FileFlightRepositoryTest`: 9, `TelemetryTransferManagerTest`: 12): **63 tests**, 0 failures, 0 errors, 0 skipped.
3. **Source Code & Locale Audit**:
   - `MainViewModel.kt:146-151`: `pauseTransfer()` calls `transferManager.setAutoSync(false)` immediately before `transferManager.pauseTransfer()`, enqueuing `Event.SetAutoSync(false)` ahead of `Event.PauseTransfer` into `TelemetryTransferManager`'s `Channel.UNLIMITED` (`TelemetryTransferManager.kt:121, 131-134, 168-182`).
   - `MainViewModel.kt:153-154, 144` & `TelemetryTransferManager.kt:376-404, 559-572, 645-655`: `isStaticControlAllowed` requires `connectionState.isConnected && status?.state?.isStaticControlAllowed == true` (`IDLE` or `TRANSFER_READY`); `isManualSyncAllowed` requires `connectionState.isConnected && !isTransferActive && !isCommitting && ((status?.state == TRANSFER_READY && status.sampleCount in 1..MAX_SAMPLE_COUNT) || buf.isComplete())`.
   - `HomeScreen.kt:709-712, 843-868`: `[ Sync Flight Now ]` is enabled solely by `transferState.isManualSyncAllowed`; `[ Calibrate IMU ]` and `[ Zero Yaw / Vel ]` are enabled solely by `transferState.isStaticControlAllowed`, with no alternative call paths to `onSyncNow`, `onCalibrateImu`, or `onZeroYawVel`.
   - `grep_search` for `format(` and `NumberFormat` across `app/src/main/java/com/smartfrisbee/telemetry/ui/` confirmed every single `String.format` and `NumberFormat.getIntegerInstance` call explicitly passes `Locale.US`.
   - `HomeFormatters.kt:113-121`: `formatStaticWaitDetail` computes `(fraction.coerceIn(0f, 1f) * 100f).roundToInt()`, whereas `HomeFormatters.formatDurationSec`, `formatPeakSpeed`, `formatPeakSpin`, and `FlightDetailFormatter` check `.isFinite()` first.
   - `TelemetryCharts.kt:175-189`: `computeTimeDomain(timesSec)` reads `timesSec.first()` and `timesSec.last()`.
4. **Empirical Standalone Stress-Test Execution (`/tmp/m4_stress/M4StressDriver.kt`, compiled against `bundleDebugClassesToRuntimeJar/classes.jar` and cleaned up afterward)**:
   - `TelemetryChartMath`: empty lists, 1-sample flights, `sampleRateHz == 0` (monotonic, identical, and non-monotonic timestamps), constant-Y plots (`0.0`, `100.0`, `-42.5`, `1e-12`), `NaN`/`±Infinity` in series/viewport/zoom/pan/target lookup, and **55,000-sample** `decimateMinMax(..., maxBuckets = 400)` completed in **6.24 ms**, producing 800 points with strictly increasing `sampleIndex` and preserving injected 1-sample spikes (`1234`, `1235`, `44444`).
   - `HomeFormatters` & `FlightDetailFormatter` under `Locale.FRANCE`: decimal dot preserved across all numeric outputs (`39.7 KB`, `12.4 s`, `Flight #04 (12.4 s)`), `sampleRateHz == 0` safe (`1,240  (-- s @ -- Hz)`), `NaN`/`Infinity` guarded on `formatDurationSec`, `formatPeakSpeed`, `formatPeakSpin`, `formatSeriesValue` — **except** calling `HomeFormatters.formatStaticWaitDetail(2400, Float.NaN, 4000)` directly threw `IllegalArgumentException: Cannot round NaN value.`
   - `MainViewModel`: verified `isStaticControlAllowed` and `isManualSyncAllowed` across `Disconnected` and all 6 `DiscState` values (`IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`, `UNKNOWN`) with direct calls to `calibrateImu()`, `zeroYawVel()`, and `syncNow()` never writing to `BleTransport`; verified `pauseTransfer()` followed immediately by queued `STATUS(TRANSFER_READY)` floods does NOT re-trigger `START_TRANSFER`; verified completing and loading a `sampleRateHz == 0` flight.
5. **Repo & Firmware Integrity**:
   - `/tmp/m4_stress` removed; M4 test files in `app/src/test/.../ui/` untouched.
   - `esp32_pico_imu_telemetry.ino` SHA-256: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (unmodified).

---

## 2. Logic Chain

1. **Gradle & XML Integrity**: Running `./gradlew testDebugUnitTest --rerun-tasks` forced re-execution of all 24 tasks (`0` cached/up-to-date test tasks), and the fresh XML timestamps (`09:34:53Z`–`09:34:54Z`) confirm all 87 tests (including all 24 M4 tests across `MainViewModelTest`, `HomeFormattersTest`, and `TelemetryChartsMathTest`) ran cleanly with 0 failures and 0 skipped.
2. **State Machine, Gating & `pauseTransfer()` Ordering**: Because `TelemetryTransferManager` processes all commands and BLE events sequentially from an unbounded FIFO `Channel`, `MainViewModel.pauseTransfer()`'s `setAutoSync(false)` is guaranteed to execute before `pauseTransfer()`, and empirical stress testing with immediate `STATUS(TRANSFER_READY)` emissions confirmed zero unintended `START_TRANSFER` restarts. Static-only gating (`isStaticControlAllowed`, `isManualSyncAllowed`) is enforced in both `TelemetryTransferManager` and `HomeScreen` with no bypass path.
3. **Math, Decimation, Formatting & Locale**: `TelemetryChartMath` handles empty, 1-sample, `sampleRateHz == 0`, constant-Y, `NaN`/`Infinity`, and 55,000-sample flights in ~6.2 ms without OOB or division-by-zero errors, and all UI formatters enforce `Locale.US`.
4. **Risk Assessment of Discovered Edge Cases**:
   - *Challenge 1 (Low)*: `HomeFormatters.formatStaticWaitDetail(2400, Float.NaN, 4000)` throws `IllegalArgumentException` because `Float.NaN.coerceIn(0f, 1f)` returns `Float.NaN`. In the live app, `fraction` comes from `TelemetryTransferManager.kt:637` (`status.staticMs.toFloat() / staticThresholdMs.toFloat()`), where `staticThresholdMs > 0` (`require` at line 124) and `status.staticMs >= 0` (`require` in `DiscStatus`), so `Float.NaN` is unreachable via normal ViewModel/UI flow. Mitigation (for M5 Tier 5 Hardening): guard with `(if (fraction.isFinite()) fraction else 0f).coerceIn(0f, 1f)`.
   - *Challenge 2 (Low)*: `TelemetryChartMath.computeTimeDomain(timesSec)` uses `first()`/`last()` rather than `min()`/`max()`, which would under-bound the X-axis if `sampleRateHz == 0` AND timestamps jumped backwards. Unlikely on monotonic firmware timestamps, but easy to harden in Tier 5 by scanning finite min/max when non-monotonic.
   - Neither Low-severity edge case impairs M4 correctness or runtime safety, so **APPROVE** is justified.

---

## 3. Caveats

- Execution environment is headless JVM; Jetpack Compose rendering, touch/pinch Canvas pointer gestures, live Android `BluetoothGatt`, `MediaStore.Downloads`, and `ACTION_CHOOSER` were verified by code inspection and unit/stress execution rather than on physical Android hardware or an emulator.
- Standalone stress harness `/tmp/m4_stress/M4StressDriver.kt` was compiled against the debug classes JAR (`bundleDebugClassesToRuntimeJar/classes.jar`) and deleted after execution so no stray files remain in the repository.

---

## 4. Conclusion

**APPROVE** Milestone M4. `MainViewModel`, `HomeFormatters`, `TelemetryChartMath`, `HomeScreen`, `FlightDetailScreen`, `FlightsScreen`, `ExportScreen`, and `AppNavigation` satisfy all M4 functional, protocol-gating, locale-isolation, and chart-math requirements, and all 87/87 JVM unit tests (24 M4 + 63 M1–M3) pass on a clean `--rerun-tasks` run. Recommend fixing the two Low-severity API edge cases (`formatStaticWaitDetail(Float.NaN)` guard and `computeTimeDomain` non-monotonic min/max) during M5 Tier 5 hardening.

---

## 5. Verification Method

1. Re-run serialized Gradle unit tests:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   ```
   Expected: `BUILD SUCCESSFUL`, exit code `0`.
2. Inspect XML reports in `app/build/test-results/testDebugUnitTest/` (`TEST-com.smartfrisbee.telemetry.ui.MainViewModelTest.xml` [7], `TEST-com.smartfrisbee.telemetry.ui.HomeFormattersTest.xml` [7], `TEST-com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest.xml` [10], total `87` tests, `0` failures/errors/skipped).
3. Verify `.ino` integrity:
   ```bash
   sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
   ```
   Expected: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
4. **Invalidation conditions**: Any failure/skip in `testDebugUnitTest --rerun-tasks`, any `Locale`-dependent formatting regression, any bypass of `isStaticControlAllowed`/`isManualSyncAllowed`, or any `.ino` checksum mismatch.
