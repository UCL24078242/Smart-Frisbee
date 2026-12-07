# Handoff Report — `android_challenger_m5_2` (Milestone M5 Phase 2 — Part 2)

## 1. Observation

### Baseline Test Execution
- Command:
  ```bash
  export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && \
  cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && \
  flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --no-daemon --console=plain
  ```
- Result: `BUILD SUCCESSFUL in 10s` (`Command exited with code 0`).
- Note in `app/build.gradle.kts:43-45`: `unitTests.isReturnDefaultValues = true` is enabled, so any pure-JVM test invoking `android.*` methods (`android.net.Uri.encode`, `ContextCompat.checkSelfPermission`, `android.util.Log`, etc.) silently receives default `0`/`null`/`false` instead of throwing `RuntimeException: Stub!`.

### Empirical Pure-JVM Probes (Compiled & Executed Against Production `classes.jar` Without `android.jar`)
Compiled via `org.jetbrains.kotlin.cli.jvm.K2JVMCompiler` (`-jvm-target 17 -no-stdlib -no-reflect`) against `app/build/intermediates/runtime_app_classes_jar/debug/bundleDebugClassesToRuntimeJar/classes.jar` and executed via `org.junit.runner.JUnitCore` (without `android.jar` on classpath, then `/tmp/tier5_probe` deleted):

1. **Empirical Bug Probe Output (`ProbeTest`, `Probe2Test`, `Probe3Test`)**:
   - `BUG1a decimateMinMax(10..20 on size 3) = [ChartPoint(sampleIndex=2, xSec=0.2, yValue=3.0)]` (`TelemetryCharts.kt:351-354`)
   - `BUG1b decimateMinMax(-5..-1 on size 3) = [ChartPoint(sampleIndex=0, xSec=0.0, yValue=1.0)]` (`TelemetryCharts.kt:351-354`)
   - `BUG2 decimateMinMax(Int.MAX_VALUE) THREW: IllegalArgumentException: Illegal Capacity: -2` (`TelemetryCharts.kt:356, 368`)
   - `BUG3a findNearestSampleIndex([NaN, NaN], 1.0) = 0` (`TelemetryCharts.kt:505-516`)
   - `BUG3b findNearestSampleIndex([NaN], 1.0) = 0` (`TelemetryCharts.kt:502`)
   - `BUG3c findNearestSampleIndex([NaN, -1e308], 1e308) = 0` (`TelemetryCharts.kt:510-516`)
   - `BUG4a computeYAxisRange([-1e308, 1e308]) = YAxisRange(min=-Infinity, max=Infinity, ticks=[NaN, NaN, NaN, NaN, Infinity])` (`TelemetryCharts.kt:328-338`)
   - `BUG4b computeYAxisRange([MAX, MAX]) = YAxisRange(min=1.6179238213760842E308, max=Infinity, ticks=[NaN, Infinity, Infinity, Infinity, Infinity])` (`TelemetryCharts.kt:324-338`)
   - `BUG4c computeYAxisRange([0.0, 5e-7]) = YAxisRange(min=-1.0, max=1.0, ticks=[-1.0, -0.5, 0.0, 0.5, 1.0])` (`TelemetryCharts.kt:324-327`)
   - `BUG5 zoomViewport(0.04s flight, 2x).isZoomed = false, span=0.04` (`TelemetryCharts.kt:217`)
   - `visibleIndexRange([0.0, 1.0, 2.0, 3.0], 1.2, 1.8, margin=false) = 2..2` (`TelemetryCharts.kt:281-282`)
   - `visibleIndexRange([0.0, 1.0, 2.0, 3.0], NaN, 2.0) = 0..1` (`TelemetryCharts.kt:274-282`)
   - `detectHandoverIntervalsWithFallback(samples=3, times=2, flag@idx2) = []` (`TelemetryCharts.kt:428-431`)
   - `BUG6a formatTransferProgressLine(NaN bps) = '5 / 10 samples  •  1.0 s  •  NaN KB/s'` (`HomeFormatters.kt:128`)
   - `BUG6b HomeFormatters.formatPeakSpin(-1320, -7920) = '0 RPM (0 deg/s)' vs FlightDetailFormatter = '1,320 RPM (7,920 deg/s)'` (`HomeFormatters.kt:138-142` vs `FlightDetailScreen.kt:78-82`)
   - `BUG6c HomeFormatters.formatPeakSpeed(-5, -18) = '-5.0 m/s (-18.0 km/h)' vs FlightDetailFormatter = '0.0 m/s (0.0 km/h)'` (`HomeFormatters.kt:132-136` vs `FlightDetailScreen.kt:72-76`)
   - `BUG6d HomeFormatters.formatPayloadDecimalKb(Long.MAX_VALUE) = '-0.0 KB'` (`HomeFormatters.kt:76`)
   - `After deleteFlight(m2): flightActionMessage=Deleted flight, flightActionError=null, exportError=CSV export failed: Share boom` / `FlightsScreen effective error banner = CSV export failed: Share boom` (`MainViewModel.kt:216-223`, `AppNavigation.kt:183-185`, `FlightsScreen.kt:64-66`)
   - `After share m1 -> share m2 -> m1 finishes while m2 STILL in-flight: isExporting=false, exportingId=null` (`MainViewModel.kt:254-357`, `FlightsScreen.kt:140, 225`)

2. **Verified Tier 5 Suites**:
   - `E2eTier5Part2AdversarialTest`: `OK (11 tests)` (`0.306s`), `javap -c -p` grep for `android/` returned `ZERO_ANDROID_REFERENCES_IN_BYTECODE`.
   - `E2eTier5Part2BugReproTest`: `Tests run: 9, Failures: 9` (all 9 confirmed bugs reproduced).

---

## 2. Logic Chain

1. **Numeric & Range Bugs in `TelemetryChartMath`**:
   - `decimateMinMax` (`TelemetryCharts.kt:352-353`) performs `start = indexRange.first.coerceIn(0, maxIdx)` followed by `end = indexRange.last.coerceIn(start, maxIdx)`. When `indexRange` is completely disjoint from `0..maxIdx` (e.g., `-5..-1` or `10..20` on size 3), both `start` and `end` collapse onto the same boundary index (`0` or `maxIdx`), returning a phantom point outside `indexRange`.
   - `decimateMinMax` (`TelemetryCharts.kt:356, 368`) computes `maxBuckets * 2` in 32-bit `Int`; any `maxBuckets >= 1_073_741_824` wraps negative, skipping the fast path and crashing `ArrayList<ChartPoint>(maxBuckets * 2)` with `IllegalArgumentException`.
   - `computeYAxisRange` (`TelemetryCharts.kt:324-338`) performs `(rawMax - rawMin) * 0.08` and `rawMax + pad` in `Double` without checking overflow; values near `Double.MAX_VALUE` or spanning `[-1e308, 1e308]` overflow to `±Infinity`, producing `step = +Infinity` and `NaN` intermediate ticks (`-Infinity + Infinity`). Meanwhile, spans in `(0.0, 1e-6)` hit the flat-series branch (`rawMax - rawMin < 1e-6`) and jump abruptly to `[-1.0, 1.0]`.
   - `findNearestSampleIndex` (`TelemetryCharts.kt:502, 505-516`) returns `0` unconditionally for `size == 1` and initializes `bestIdx = 0` on the non-monotonic path; if all elements are `NaN` (or `abs(t - targetSec)` overflows to `+Infinity`), it returns `0` pointing to a `NaN` timestamp instead of `null` or a finite index.
   - `visibleIndexRange` (`TelemetryCharts.kt:281-282`) forces `hiIdx = upperBound(...).coerceIn(loIdx, lastIndex)`, preventing an empty range even when `includeNeighborMargin == false` and zero samples lie in `[loBound, hiBound]`, and does not guard `startSec.isNaN() || endSec.isNaN()`.
   - `zoomViewport` (`TelemetryCharts.kt:217`) sets `minSpan = min(totalSpanSec, max(0.1, totalSpanSec / 50.0))`, making flights `< 0.1 s` (e.g., `0.04 s`) completely unzoomable even though `TelemetryChartCard:791` enables ZoomIn for `samples.size > 1`.
   - `TelemetryCanvas` (`TelemetryCharts.kt:1282, 1315`) calls `.coerceIn(0f, size.height - measured.size.height)` and `.coerceIn(plotLeft, size.width - measured.size.width)`; if canvas height `< measured.size.height` or width `< plotLeft + measured.size.width` during layout/resize, `coerceIn` throws `IllegalArgumentException`.

2. **Formatter & ViewModel / UI State Bugs**:
   - `HomeFormatters.formatTransferProgressLine` (`HomeFormatters.kt:128`) relies on `coerceAtLeast(0.0)` without `.isFinite()`, which preserves `Double.NaN` (`"NaN KB/s"`). `HomeFormatters.formatPeakSpin` (`138-142`) passes signed `roundToInt()` into `formatSampleCount` (clamping negative spin to `"0 RPM (0 deg/s)"` instead of `abs(...)`), `formatPeakSpeed` (`132-136`) fails to clamp negative speeds unlike `FlightDetailFormatter`, and `formatPayloadDecimalKb` (`76`) multiplies in `Long` before converting to `Double`.
   - `MainViewModel.deleteFlight` (`MainViewModel.kt:216-223`) leaves `exportError` set; `AppNavigation.kt:183-185` + `FlightsScreen.kt:64-66` prioritize `errorMessage ?: feedbackMessage`, so any prior export error silently hides `"Deleted flight"`.
   - `FlightsScreen.kt:140, 225` disables only the single tapped row's CSV button while `MainViewModel.runCsvExportById` (`299-357`) has no single-flight export lock/mutex, letting a second concurrent CSV tap overwrite `isExporting`/`exportingFlightId` and race on `${targetFile.name}.tmp` in `AndroidCsvExporter.writeFlightCsvAtomically` (`164-176`).

3. **Android-Only BLE / Exporter / Navigation Static Audit**:
   - `AndroidBleGattClient.closeSpecificGattSafely` (`833`) exits early if `BLUETOOTH_CONNECT` was revoked, skipping `gatt.close()` despite already wrapping it in `try/catch (SecurityException)`.
   - `AppRoutes.flightDetail` (`AppNavigation.kt:44`) uses `android.net.Uri.encode(id)`, making route construction untestable on pure JVM under `isReturnDefaultValues = true` (`"flight/null"`).
   - `HomeScreen.DeviceSelectorDialog` (`969`) `Rescan` calls `onStartScan` without checking `hasBlePermissions`.

---

## 3. Caveats

- **Compose UI & Android Framework Runtime**: Compose rendering, pointer/pinch/pan/scrub gesture callbacks (`TelemetryCanvas`), Snackbar/AlertDialog/NavHost transitions, `MainActivity`, `AndroidBleGattClient` (`BluetoothGatt` / `BluetoothLeScanner`), `AndroidCsvExporter` (`MediaStore` / `FileProvider` runtime URI grants), and `BlePermissionHelper.missingPermissions(Context)` were audited statically and cannot be executed in a pure-JVM unit test without Robolectric or Android instrumented tests (`androidTest`).
- **Scope Boundary**: Part 1 modules (`model/`, `protocol/`, `storage/`, `GattOperationQueue`, `TelemetryTransferManager`, `CsvFormatter`) were inspected only where they intersect Part 2 contracts; `esp32_pico_imu_telemetry.ino` was not modified.

---

## 4. Conclusion

### A. Structured Gap Report

| ID | Severity | Location (`file:line`) | Gap / Defect Description |
|---|---|---|---|
| **G-01** | **High** | `ui/charts/TelemetryCharts.kt:1282, 1315` | `TelemetryCanvas` calls `.coerceIn(0f, size.height - measured.size.height)` and `.coerceIn(plotLeft, size.width - measured.size.width)`. On narrow/short canvas layout passes (`size.height < measured.size.height` or `size.width - measured.size.width < plotLeft`), `coerceIn` throws `IllegalArgumentException: Cannot coerce value to an empty range` and crashes Compose. Zero Compose canvas layout tests exist. |
| **G-02** | **High** | `ui/charts/TelemetryCharts.kt:356, 368` | `decimateMinMax` overflows `maxBuckets * 2` when `maxBuckets >= 1_073_741_824` (e.g., `Int.MAX_VALUE`), throwing `IllegalArgumentException: Illegal Capacity: -2`. |
| **G-03** | **High** | `ui/MainViewModel.kt:254-357`, `ui/screens/FlightsScreen.kt:140, 225`, `csv/AndroidCsvExporter.kt:164-176` | `FlightsScreen` disables CSV only for `exportingFlightId == meta.id`, and `MainViewModel` lacks an export mutex/guard. Concurrent CSV exports overwrite `isExporting`/`exportingFlightId` prematurely and race on `${targetFile.name}.tmp` in `writeFlightCsvAtomically`. |
| **G-04** | **Medium** | `ui/MainViewModel.kt:216-223`, `ui/navigation/AppNavigation.kt:183-185`, `ui/screens/FlightsScreen.kt:64-66` | `deleteFlight` does not clear stale `exportError`; `AppNavigation` / `FlightsScreen` prioritize `errorMessage ?: feedbackMessage`, causing a prior CSV export error to completely mask `"Deleted flight"`. |
| **G-05** | **Medium** | `ui/charts/TelemetryCharts.kt:324-338` | `computeYAxisRange` overflows to `±Infinity` on huge finite values (e.g., `[-1e308, 1e308]` or `[Double.MAX_VALUE, Double.MAX_VALUE]`), producing `Double.NaN` in `ticks` (`-Infinity + Infinity`). Also creates a `1e-6` discontinuity where micro-scale spans `(0, 1e-6)` jump to `[-1.0, 1.0]`. |
| **G-06** | **Medium** | `ui/charts/TelemetryCharts.kt:351-354` | `decimateMinMax` clamps disjoint `indexRange` (e.g., `-5..-1` or `10..20` on size 3) onto `0` or `maxIdx`, emitting a phantom `ChartPoint` instead of `emptyList()`. |
| **G-07** | **Medium** | `ui/charts/TelemetryCharts.kt:502, 505-516` | `findNearestSampleIndex` returns `0` when all `timesSec` values are `NaN`/`Inf` (both `size == 1` and non-monotonic scan) or when `abs(t - targetSec)` overflows to `+Infinity`, instead of returning `null` or a finite index. |
| **G-08** | **Medium** | `ui/HomeFormatters.kt:128, 132-142, 76` | `formatTransferProgressLine` omits `.isFinite()` on `throughputKbPerSec` (`NaN` -> `"NaN KB/s"`); `formatPeakSpin` clamps negative spin to `"0 RPM (0 deg/s)"` instead of `abs(...)`; `formatPeakSpeed` prints negative speeds unlike `FlightDetailFormatter`; `formatPayloadDecimalKb` multiplies in `Long` (overflows near `Long.MAX_VALUE / 32`). |
| **G-09** | **Medium** | `ui/charts/TelemetryCharts.kt:217, 791` | `zoomViewport` enforces a `0.1 s` `minSpan` floor, making flights `< 0.1 s` unzoomable while `TelemetryChartCard` keeps ZoomIn enabled for `samples.size > 1`. |
| **G-10** | **Medium** | `ble/AndroidBleGattClient.kt:833-850` | `closeSpecificGattSafely` returns before `gatt.close()` if `BLUETOOTH_CONNECT` was revoked, leaking the Android `BluetoothGatt` `clientIf` registration despite `SecurityException` already being caught. Also `AndroidBleGattClient` and `AndroidCsvExporter` have zero unit/Robolectric tests. |
| **G-11** | **Low** | `ui/charts/TelemetryCharts.kt:274-282, 428-460, 1328-1350` | `visibleIndexRange(..., includeNeighborMargin = false)` returns a 1-element range even when zero samples lie in `[lo, hi]`, and doesn't guard `NaN` bounds; `detectHandoverIntervalsWithFallback` / `detectStaticIntervals` scan all `samples` rather than `0 until n` when `samples.size > timesSec.size`; `TelemetryCanvas` does not normalize `rawX2 < rawX1` for non-monotonic interval shading. |
| **G-12** | **Low** | `ui/screens/FlightDetailScreen.kt:135-140`, `ui/screens/HomeScreen.kt:969`, `ui/screens/ExportScreen.kt:213-227`, `ui/navigation/AppNavigation.kt:44` | Unconsumed `exportStatusMessage` from `ExportScreen` triggers a stale Snackbar when opening `FlightDetailScreen` (and backing out mid-Snackbar leaves state unconsumed); `DeviceSelectorDialog` `Rescan` skips `hasBlePermissions` check; `ExportScreen` spinner shows on `Save to Downloads` even during `Share CSV`; `AppRoutes.flightDetail` uses `android.net.Uri.encode` (breaks pure-JVM route tests); `Theme.kt` and Compose screens have 0 UI/snapshot tests. |

---

### B. Recommended Production Bug Fixes

1. **`TelemetryCharts.kt`**:
   - **`decimateMinMax` (`lines 351-356`)**: Return `emptyList()` early if `indexRange.last < 0 || indexRange.first > maxIdx`, then `start = indexRange.first.coerceAtLeast(0)`, `end = indexRange.last.coerceAtMost(maxIdx)`, `if (start > end) return emptyList()`, and compare `count.toLong() <= maxBuckets.toLong() * 2L` to eliminate `Int` overflow.
   - **`findNearestSampleIndex` (`lines 501-516`)**: For `size == 1`, return `if (timesSec[0].isFinite()) 0 else null`. In the non-monotonic loop, start with `var bestIdx = -1` and accept `d < bestDist || (d == bestDist && bestIdx < 0)` (or normalize `abs(t - targetSec)`), returning `bestIdx.takeIf { it >= 0 }`.
   - **`computeYAxisRange` (`lines 324-338`)**: Guard `val rawSpan = rawMax - rawMin`; if `!rawSpan.isFinite()`, clamp/compute midpoint in scaled space or fall back safely so `paddedMin`, `paddedMax`, and all `ticks` are always finite. For tiny positive spans `(0.0, 1e-6)`, use relative padding instead of jumping to `[-1.0, 1.0]` when `rawSpan > 0.0`.
   - **`visibleIndexRange` (`lines 274-286`)**: Guard `!startSec.isFinite() || !endSec.isFinite()` (`isNaN()`), and when `!includeNeighborMargin && loIdx > hiIdx` (after `upperBound`), return `IntRange.EMPTY`.
   - **`zoomViewport` (`line 217`)**: Lower the floor from `0.1` to `1e-3` (`min(viewport.totalSpanSec, max(1e-3, viewport.totalSpanSec / 50.0))`) so short `< 100 ms` flights can zoom, and disable ZoomIn when `!TelemetryChartMath.zoomViewport(viewport, 1.5, 0.5).isZoomed`.
   - **`detectHandoverIntervalsWithFallback` / `detectStaticIntervals` (`lines 428, 448, 454`)**: Inspect only `0 until n` (`(0 until n).any { ... }`) to stay consistent with `collectContiguousIntervals(n, ...)`.
   - **`TelemetryCanvas` (`lines 1282, 1315, 1328-1350`)**: Guard `coerceIn` max bounds with `coerceAtLeast(minBound)` (`val maxY = (size.height - measured.size.height).coerceAtLeast(0f)` and `val maxX = (size.width - measured.size.width).coerceAtLeast(plotLeft)`), and normalize `min(rawX1, rawX2)` / `max(rawX1, rawX2)` for interval shading.

2. **`HomeFormatters.kt`**:
   - **`formatTransferProgressLine` (`line 128`)**: Use `val safeKbps = progress.throughputKbPerSec.let { if (it.isFinite() && it >= 0.0) it else 0.0 }`.
   - **`formatPeakSpin` (`lines 138-142`)**: Use `abs(...)` and format with `String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)` (matching `FlightDetailFormatter.formatPeakSpin`), avoiding both negative clamping to `0` and `roundToInt()` saturation.
   - **`formatPeakSpeed` (`lines 132-135`)**: Clamp `>= 0.0` (matching `FlightDetailFormatter.formatPeakSpeed`).
   - **`formatPayloadDecimalKb` (`line 76`)**: Compute `val kb = sampleCount.coerceAtLeast(0L).toDouble() * BleUuids.TELEMETRY_SAMPLE_BYTES.toDouble() / 1_000.0` to avoid `Long` overflow.

3. **`MainViewModel.kt` / `FlightsScreen.kt` / `FlightDetailScreen.kt` / `HomeScreen.kt` / `AppNavigation.kt`**:
   - **`MainViewModel.deleteFlight` (`line 216`)**: Clear `exportError = null, isExportError = false` (or `AppNavigation.kt:185` clear stale export error when `flightActionMessage != null`) so `"Deleted flight"` is never masked by an unrelated prior export error.
   - **`MainViewModel.runCsvExport` / `runCsvExportById` + `FlightsScreen.kt:225`**: Guard against concurrent exports (`if (localState.value.isExporting) return` or a `Mutex`) and disable `FlightsScreen` CSV buttons whenever `exportingFlightId != null` (showing spinner only on the active flight row). Also use `File.createTempFile` in `AndroidCsvExporter.writeFlightCsvAtomically`.
   - **`HomeScreen.DeviceSelectorDialog` (`line 969`)**: Guard `Rescan` with `if (hasBlePermissions) onRescan() else onRequestBlePermissions()`.
   - **`AppRoutes.flightDetail` (`AppNavigation.kt:44`)**: Use `java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")` instead of `android.net.Uri.encode` so route generation is pure-JVM testable.

4. **`AndroidBleGattClient.kt`**:
   - **`closeSpecificGattSafely` (`lines 831-850`)**: Always attempt `gatt.close()` inside `try/catch (SecurityException)` even if `hasConnectPermission` is false, preventing `BluetoothGatt` `clientIf` leaks on permission revocation.

---

### C. Concrete Adversarial Tier 5 JUnit `@Test` Cases (`package com.smartfrisbee.telemetry.e2e`, Pure-JVM, Zero `android.*` / `Stub!` Masking)

#### Group 1: Ready-to-Run Coverage Hardening Tests (Verified 11/11 PASS Today & Zero `android/` Bytecode Refs)

```kotlin
package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec
import com.smartfrisbee.telemetry.ui.charts.PlotViewport
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TimeDomain
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier5Part2AdversarialTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeSample(
        ts: Long = 0L,
        speedMps: Double = 0.0,
        magSpinDps: Double = 0.0,
        gyroSpinDps: Double = 0.0,
        flags: Int = 0,
    ) = TelemetrySample(
        timestampMs = ts,
        rollDeg = 0.0,
        pitchDeg = 0.0,
        yawDeg = 0.0,
        aLinXMps2 = 0.0,
        aLinYMps2 = 0.0,
        aLinZMps2 = 0.0,
        velXMps = 0.0,
        velYMps = 0.0,
        velZMps = 0.0,
        speedMps = speedMps,
        magSpinDps = magSpinDps,
        gyroSpinDps = gyroSpinDps,
        flags = flags,
    )

    @Test
    fun t5_p2_01_decimateMinMax_allNanBuckets_tinyBuckets_and_mismatchedArrays() {
        val t9 = DoubleArray(9) { it * 0.1 }
        val allNan = DoubleArray(9) { Double.NaN }
        assertTrue(TelemetryChartMath.decimateMinMax(t9, allNan, 0..8, maxBuckets = 3).isEmpty())

        val mixedNan = doubleArrayOf(1.0, 2.0, 3.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NaN, 10.0, 4.0, 7.0)
        val decMixed = TelemetryChartMath.decimateMinMax(t9, mixedNan, 0..8, maxBuckets = 3)
        assertEquals(listOf(0, 2, 6, 7), decMixed.map { it.sampleIndex })
        assertEquals(listOf(1.0, 3.0, 10.0, 4.0), decMixed.map { it.yValue })
        assertTrue(decMixed[2].sampleIndex < decMixed[3].sampleIndex)

        val t100 = DoubleArray(100) { it * 0.01 }
        val v100 = DoubleArray(100) { 5.0 }.apply {
            this[17] = 99.0
            this[82] = -12.0
        }
        val singleBucket = TelemetryChartMath.decimateMinMax(t100, v100, 0..99, maxBuckets = 1)
        assertEquals(listOf(17, 82), singleBucket.map { it.sampleIndex })
        assertEquals(listOf(99.0, -12.0), singleBucket.map { it.yValue })

        assertTrue(TelemetryChartMath.decimateMinMax(t9, mixedNan, 0..8, maxBuckets = -5).isEmpty())

        val shortTimes = DoubleArray(4) { it * 0.1 }
        val longVals = DoubleArray(10) { it.toDouble() }
        val capped = TelemetryChartMath.decimateMinMax(shortTimes, longVals, 0..9, maxBuckets = 10)
        assertEquals(listOf(0, 1, 2, 3), capped.map { it.sampleIndex })
    }

    @Test
    fun t5_p2_02_visibleIndexRange_nonMonotonicZeroRate_swappedBounds_and_noMargin() {
        val nonMonoSamples = listOf(makeSample(1000L), makeSample(1500L), makeSample(500L), makeSample(1200L))
        val times = TelemetryChartMath.computeElapsedTimesSec(nonMonoSamples, sampleRateHz = 0)
        assertEquals(listOf(0.0, 0.5, 0.0, 0.2), times.toList())
        assertEquals(0..3, TelemetryChartMath.visibleIndexRange(times, 0.1, 0.3, includeNeighborMargin = false))

        val mono = doubleArrayOf(0.0, 1.0, 2.0, 3.0)
        assertEquals(1..2, TelemetryChartMath.visibleIndexRange(mono, 2.0, 1.0, includeNeighborMargin = false))
        assertEquals(0..3, TelemetryChartMath.visibleIndexRange(mono, 2.0, 1.0, includeNeighborMargin = true))

        val dupTimes = doubleArrayOf(0.0, 1.0, 1.0, 1.0, 2.0)
        assertEquals(1..3, TelemetryChartMath.visibleIndexRange(dupTimes, 1.0, 1.0, includeNeighborMargin = false))
    }

    @Test
    fun t5_p2_03_findNearestSampleIndex_nonMonotonicFinite_duplicates_and_midpointTie() {
        val nonMono = doubleArrayOf(0.5, 0.1, 0.9, 0.3)
        assertEquals(1, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.12))
        assertEquals(2, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.85))
        assertEquals(3, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.28))
        assertEquals(1, TelemetryChartMath.findNearestSampleIndex(nonMono, -10.0))
        assertEquals(2, TelemetryChartMath.findNearestSampleIndex(nonMono, 10.0))

        val dups = doubleArrayOf(0.0, 1.0, 1.0, 1.0, 2.0)
        val dupIdx = TelemetryChartMath.findNearestSampleIndex(dups, 1.0)!!
        assertEquals(1.0, dups[dupIdx], 1e-9)

        assertEquals(0, TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(0.0, 1.0), 0.5))

        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.POSITIVE_INFINITY))
        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.NEGATIVE_INFINITY))
        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.NaN))
    }

    @Test
    fun t5_p2_04_handoverAndStaticIntervals_thresholds_and_explicitPrecedence() {
        val times = DoubleArray(6) { it * 0.1 }

        val boundaryHandover = listOf(
            makeSample(0, magSpinDps = 3499.99, gyroSpinDps = -3499.99),
            makeSample(100, magSpinDps = 3500.0, gyroSpinDps = 0.0),
            makeSample(200, magSpinDps = 0.0, gyroSpinDps = -3500.0),
            makeSample(300, magSpinDps = 100.0, gyroSpinDps = 100.0),
            makeSample(400, magSpinDps = -3500.0, gyroSpinDps = -3500.0),
            makeSample(500, magSpinDps = 0.0, gyroSpinDps = 0.0),
        )
        val handover = TelemetryChartMath.detectHandoverIntervalsWithFallback(boundaryHandover, times)
        assertEquals(2, handover.size)
        assertEquals(1..2, handover[0].startIdx..handover[0].endIdx)
        assertEquals(4..4, handover[1].startIdx..handover[1].endIdx)

        val altFlag = listOf(
            makeSample(0, magSpinDps = 5000.0, gyroSpinDps = 5000.0, flags = 0),
            makeSample(100, magSpinDps = 100.0, gyroSpinDps = 100.0, flags = 0x0040),
        )
        val altOnly = TelemetryChartMath.detectHandoverIntervalsWithFallback(altFlag, doubleArrayOf(0.0, 0.1))
        assertEquals(1, altOnly.size)
        assertEquals(1..1, altOnly[0].startIdx..altOnly[0].endIdx)

        val explicitZupt = listOf(
            makeSample(0, speedMps = 12.0, gyroSpinDps = 1000.0, flags = SampleFlags.BIT_ZUPT),
            makeSample(100, speedMps = 0.0, gyroSpinDps = 0.0, flags = 0),
        )
        val zuptRes = TelemetryChartMath.detectStaticIntervals(explicitZupt, doubleArrayOf(0.0, 0.1))
        assertEquals(1, zuptRes.size)
        assertEquals(0..0, zuptRes[0].startIdx..zuptRes[0].endIdx)

        val noMotionBoundary = listOf(
            makeSample(0, speedMps = 0.49, gyroSpinDps = 59.9),
            makeSample(100, speedMps = 0.0, gyroSpinDps = 0.0),
        )
        assertTrue(TelemetryChartMath.detectStaticIntervals(noMotionBoundary, doubleArrayOf(0.0, 0.1)).isEmpty())

        val motionBoundary = listOf(
            makeSample(0, speedMps = 0.5, gyroSpinDps = 0.0),
            makeSample(100, speedMps = 0.24, gyroSpinDps = 29.9, magSpinDps = -29.9),
            makeSample(200, speedMps = 0.25, gyroSpinDps = 0.0, magSpinDps = 0.0),
            makeSample(300, speedMps = 0.0, gyroSpinDps = -30.0, magSpinDps = 0.0),
        )
        val staticRes = TelemetryChartMath.detectStaticIntervals(motionBoundary, doubleArrayOf(0.0, 0.1, 0.2, 0.3))
        assertEquals(1, staticRes.size)
        assertEquals(1..1, staticRes[0].startIdx..staticRes[0].endIdx)
    }

    @Test
    fun t5_p2_05_computeYAxisRange_emptyReversedOobNegativeFlatAndTickClamp() {
        val emptyY = TelemetryChartMath.computeYAxisRange(emptyList(), 0..5, tickCount = 1)
        assertEquals(-1.0, emptyY.min, 1e-9)
        assertEquals(1.0, emptyY.max, 1e-9)
        assertEquals(listOf(-1.0, 1.0), emptyY.ticks)

        val spec = ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(-100.0, -100.0, -100.0))
        val reversedY = TelemetryChartMath.computeYAxisRange(listOf(spec), 2..0)
        assertEquals(-1.0, reversedY.min, 1e-9)
        assertEquals(1.0, reversedY.max, 1e-9)

        val oobY = TelemetryChartMath.computeYAxisRange(listOf(spec), 10..20)
        assertEquals(-1.0, oobY.min, 1e-9)
        assertEquals(1.0, oobY.max, 1e-9)

        val negFlatY = TelemetryChartMath.computeYAxisRange(listOf(spec), 0..2, tickCount = 3)
        assertEquals(-110.0, negFlatY.min, 1e-9)
        assertEquals(-90.0, negFlatY.max, 1e-9)
        assertEquals(listOf(-110.0, -100.0, -90.0), negFlatY.ticks)
    }

    @Test
    fun t5_p2_06_pinchAndPan_degenerateGuards_outOfBoundsFocus_and_nonFinite() {
        val domain = TimeDomain(0.0, 10.0, 10.0, isSinglePoint = false)
        val full = TelemetryChartMath.fullViewport(domain)

        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 1f, currSpan = 50f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 50f, currSpan = 1f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 50f, currSpan = 100f, 0f, 0f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, Float.NaN, 120f, prevSpan = 50f, currSpan = 100f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, Float.POSITIVE_INFINITY, prevSpan = 50f, currSpan = 100f, 0f, 500f))

        val leftFocus = TelemetryChartMath.pinchAndPanViewport(full, -50f, -50f, 100f, 200f, plotLeftPx = 50f, plotWidthPx = 500f)
        assertEquals(0.0, leftFocus.startSec, 1e-6)
        assertEquals(5.0, leftFocus.endSec, 1e-6)

        val rightFocus = TelemetryChartMath.pinchAndPanViewport(full, 900f, 900f, 100f, 200f, plotLeftPx = 50f, plotWidthPx = 500f)
        assertEquals(5.0, rightFocus.startSec, 1e-6)
        assertEquals(10.0, rightFocus.endSec, 1e-6)

        assertEquals(full, TelemetryChartMath.zoomViewport(full, Double.POSITIVE_INFINITY, 0.5))
        assertEquals(full, TelemetryChartMath.panViewport(full, Double.NaN))
        assertEquals(full, TelemetryChartMath.panViewport(full, Double.NEGATIVE_INFINITY))
        val nanFocusZoom = TelemetryChartMath.zoomViewport(full, 2.0, Double.NaN)
        assertEquals(2.5, nanFocusZoom.startSec, 1e-9)
        assertEquals(7.5, nanFocusZoom.endSec, 1e-9)
    }

    @Test
    fun t5_p2_07_mapTimeValueAndTicks_degenerateAndOutOfRangePixels() {
        val vp = PlotViewport(2.0, 6.0, 0.0, 10.0)
        assertEquals(2.0, TelemetryChartMath.mapXToTime(0f, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-9)
        assertEquals(6.0, TelemetryChartMath.mapXToTime(1000f, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-9)
        assertEquals(250f, TelemetryChartMath.mapTimeToX(4.0, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-5f)

        val yRange = TelemetryChartMath.computeYAxisRange(
            listOf(ChartSeriesSpec("s", "S", "", 0L, doubleArrayOf(0.0, 10.0))),
            0..1,
        )
        assertEquals(listOf(2.0, 6.0), TelemetryChartMath.computeTimeTicks(vp, tickCount = 1))
        assertTrue(TelemetryChartMath.mapValueToY(yRange.min, yRange, 10f, 200f) in 209.9f..210.1f)
        assertTrue(TelemetryChartMath.mapValueToY(yRange.max, yRange, 10f, 200f) in 9.9f..10.1f)
    }

    @Test
    fun t5_p2_08_formatters_nonLatinDigitLocale_and_allBannerCombinations() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("1,240", HomeFormatters.formatSampleCount(1240))
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("12.4 s", HomeFormatters.formatDurationSec(12.4))
            assertEquals("Flight #04 (12.4 s)", FlightDetailFormatter.formatTopBarTitle(4, 12.4))
            assertEquals("12.4 s  •  1,240 samples @ 100 Hz", FlightDetailFormatter.formatDurationAndSamples(12.4, 1240, 100))
            assertEquals("-0.50 s", FlightDetailFormatter.formatScrubTimestamp(-0.5))
        } finally {
            Locale.setDefault(original)
        }

        assertEquals("Device: Scanning...  (RSSI --)", HomeFormatters.formatDeviceBannerLine(BleConnectionState.Scanning, null))
        assertEquals("BLE: Scanning", HomeFormatters.formatBlePillText(BleConnectionState.Scanning, null))
        assertEquals("BLE: Disconnected", HomeFormatters.formatBlePillText(BleConnectionState.Disconnected, -60))
        assertEquals("BLE: Connecting", HomeFormatters.formatBlePillText(BleConnectionState.Connecting("Disc"), -60))
        assertEquals("BLE: Connected (-55)", HomeFormatters.formatBlePillText(BleConnectionState.Connected("Disc", "AA"), -55))

        val zeroRateMeta = SavedFlightMeta(
            id = "f1",
            flightId = 1,
            savedAtEpochMs = 1_700_000_000_000L,
            sampleCount = 50,
            sampleRateHz = 0,
            durationSec = 2.5,
            summary = FlightSummary(1, 50, 0, 2.5, 10.0, 36.0, 600.0, 3600.0, 10.0, 5.0),
        )
        assertEquals("2.5 s  •  50 samples", HomeFormatters.formatSavedFlightMetaLine(zeroRateMeta))
    }

    @Test
    fun t5_p2_09_blePermissionHelper_exactSdkBoundaries_26_to_36() {
        for (api in listOf(26, 28, 29, 30)) {
            assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), BlePermissionHelper.requiredPermissions(api))
            assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), BlePermissionHelper.scanPermissions(api))
            assertTrue(BlePermissionHelper.connectPermissions(api).isEmpty())
        }
        for (api in listOf(31, 33, 34, 35, 36)) {
            assertEquals(
                listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
                BlePermissionHelper.requiredPermissions(api),
            )
            assertEquals(listOf("android.permission.BLUETOOTH_SCAN"), BlePermissionHelper.scanPermissions(api))
            assertEquals(listOf("android.permission.BLUETOOTH_CONNECT"), BlePermissionHelper.connectPermissions(api))
        }
    }

    @Test
    fun t5_p2_10_manifestAndFilePathsXmlContractsMatchAndroidCsvExporterDirectories() {
        val filePathsXml = AppManifestInspector.filePathsXml()
        val cachePaths = AppManifestInspector.parseXmlElements(filePathsXml, "cache-path")
        val filesPaths = AppManifestInspector.parseXmlElements(filePathsXml, "files-path")
        val extFilesPaths = AppManifestInspector.parseXmlElements(filePathsXml, "external-files-path")

        assertTrue(cachePaths.any { it.getAttribute("path") == "exports/" && it.getAttribute("name") == "exports_cache" })
        assertTrue(filesPaths.any { it.getAttribute("path") == "exports/" && it.getAttribute("name") == "exports_files" })
        assertTrue(extFilesPaths.any { it.getAttribute("path") == "Download/" && it.getAttribute("name") == "exports_external_downloads" })

        val manifest = AppManifestInspector.manifestXml()
        val providers = AppManifestInspector.parseXmlElements(manifest, "provider")
        assertEquals(1, providers.size)
        val fp = providers.single()
        assertEquals("androidx.core.content.FileProvider", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "name"))
        assertEquals("\${applicationId}.fileprovider", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "authorities"))
        assertEquals("false", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "exported"))
        assertEquals("true", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "grantUriPermissions"))
    }

    @Test
    fun t5_p2_11_viewModel_clearSelectedFlightCancelsInFlightLoadWithoutOverwriting() = runTest(mainDispatcherRule.dispatcher) {
        val delegate = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
        val meta = delegate.saveFlight(3, 100, samples).getOrThrow()

        val loadGate = CompletableDeferred<Unit>()
        val gatedRepo = object : com.smartfrisbee.telemetry.model.FlightRepository by delegate {
            override suspend fun loadFlight(id: String): Result<com.smartfrisbee.telemetry.model.SavedFlight> {
                loadGate.await()
                return delegate.loadFlight(id)
            }
        }

        withMainViewModel(mainDispatcherRule, tempFolder, repo = gatedRepo) { vm, _, _, _ ->
            vm.selectFlight(meta.id)
            runCurrent()
            assertTrue(vm.uiState.value.isSelectedFlightLoading)

            vm.clearSelectedFlight()
            loadGate.complete(Unit)
            advanceUntilIdle()

            assertNull(vm.uiState.value.selectedFlight)
            assertFalse(vm.uiState.value.isSelectedFlightLoading)
            assertNull(vm.uiState.value.selectedFlightError)
        }
    }
}
```

#### Group 2: Bug-Exposing Regression `@Test` Cases (Empirically Verified 9/9 FAIL on Current Production Code; Turn Green Once Recommended Fixes Are Applied)

```kotlin
package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier5Part2BugReproTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun bug_decimateMinMax_disjointIndexRange_mustReturnEmpty() {
        val t = doubleArrayOf(0.0, 0.1, 0.2)
        val v = doubleArrayOf(1.0, 2.0, 3.0)
        assertTrue(TelemetryChartMath.decimateMinMax(t, v, 10..20, maxBuckets = 10).isEmpty())
    }

    @Test
    fun bug_decimateMinMax_hugeMaxBuckets_mustNotOverflowArrayListCapacity() {
        val t = doubleArrayOf(0.0, 0.1, 0.2)
        val v = doubleArrayOf(1.0, 2.0, 3.0)
        val res = TelemetryChartMath.decimateMinMax(t, v, 0..2, maxBuckets = Int.MAX_VALUE)
        assertEquals(3, res.size)
    }

    @Test
    fun bug_findNearestSampleIndex_allNonFinite_mustReturnNull() {
        assertNull(TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(Double.NaN, Double.NaN), 1.0))
    }

    @Test
    fun bug_computeYAxisRange_hugeFiniteValues_mustProduceFiniteTicks() {
        val huge = listOf(ChartSeriesSpec("h", "Huge", "", 0L, doubleArrayOf(-1e308, 1e308)))
        val range = TelemetryChartMath.computeYAxisRange(huge, 0..1)
        assertTrue("min/max/ticks must be finite: $range", range.ticks.all { it.isFinite() })
    }

    @Test
    fun bug_zoomViewport_shortFlightBelow100ms_mustAllowZoom() {
        val samples = List(5) { i ->
            TelemetrySample(
                timestampMs = i * 10L,
                rollDeg = 0.0, pitchDeg = 0.0, yawDeg = 0.0,
                aLinXMps2 = 0.0, aLinYMps2 = 0.0, aLinZMps2 = 0.0,
                velXMps = 0.0, velYMps = 0.0, velZMps = 0.0, speedMps = 0.0,
                magSpinDps = 0.0, gyroSpinDps = 0.0,
            )
        }
        val vp = TelemetryChartMath.fullViewport(
            TelemetryChartMath.computeTimeDomain(TelemetryChartMath.computeElapsedTimesSec(samples, 100))
        )
        val zoomed = TelemetryChartMath.zoomViewport(vp, zoomScaleFactor = 2.0, focusFraction = 0.5)
        assertTrue("0.04s flight should be zoomable", zoomed.isZoomed)
    }

    @Test
    fun bug_homeFormatters_nanThroughputMustFormatZero() {
        val nanProg = TransferProgress(1, 5, 10, 1000L, Double.NaN)
        assertEquals("5 / 10 samples  •  1.0 s  •  0.0 KB/s", HomeFormatters.formatTransferProgressLine(nanProg))
    }

    @Test
    fun bug_homeFormatters_negativePeakSpinUsesMagnitude() {
        assertEquals("1,320 RPM (7,920 deg/s)", HomeFormatters.formatPeakSpin(-1320.0, -7920.0))
    }

    @Test
    fun bug_viewModel_deleteFlightClearsStaleExportErrorForFlightsScreenBanner() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val m1 = repo.saveFlight(1, 100, samples).getOrThrow()
        val m2 = repo.saveFlight(2, 100, samples).getOrThrow()

        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
            csv.nextShareError = IOException("Disk full")
            vm.shareCsvById(m1.id)
            advanceUntilIdle()

            vm.deleteFlight(m2.id)
            advanceUntilIdle()
            val flightsBannerError = vm.uiState.value.flightActionError ?: vm.uiState.value.exportError
            assertNull("Deleted flight feedback should not be masked by stale exportError", flightsBannerError)
        }
    }

    @Test
    fun bug_viewModel_concurrentExportsMustPreserveIsExportingUntilAllFinish() = runTest(mainDispatcherRule.dispatcher) {
        val repo = mainDispatcherRule.createRepository(tempFolder)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val m1 = repo.saveFlight(1, 100, samples).getOrThrow()
        val m2 = repo.saveFlight(2, 100, samples).getOrThrow()

        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val gatedExport = object : CsvExportPort {
            override suspend fun exportToDownloads(flight: SavedFlight) =
                Result.success(CsvExportResult("f.csv", "Downloads"))
            override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> {
                if (flight.meta.id == m1.id) gate1.await() else gate2.await()
                return Result.success(CsvExportResult("f_${flight.meta.flightId}.csv", "Share Sheet"))
            }
        }
        val store = androidx.lifecycle.ViewModelStore()
        val vm = androidx.lifecycle.ViewModelProvider(
            store,
            MainViewModel.Factory(SimulatedEsp32Transport(), repo, gatedExport),
        )[MainViewModel::class.java]
        advanceUntilIdle()

        vm.shareCsvById(m1.id)
        runCurrent()
        vm.shareCsvById(m2.id)
        runCurrent()
        gate1.complete(Unit)
        runCurrent()
        assertTrue("Second export m2 is still in-flight so isExporting must remain true", vm.uiState.value.isExporting)
        gate2.complete(Unit)
        advanceUntilIdle()
        store.clear()
    }
}
```

---

## 5. Verification Method

1. **Full Unit & E2E Suite**:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && \
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && \
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
   ```
2. **Zero Android `Stub!` / `isReturnDefaultValues` Masking Verification** (after placing Group 1 into `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier5Part2AdversarialTest.kt`, and Group 2 after applying Recommended Fixes):
   ```bash
   javap -c -p app/build/tmp/kotlin-classes/debugUnitTest/com/smartfrisbee/telemetry/e2e/E2eTier5Part2AdversarialTest*.class | grep -i "android/"
   ```
   Must return empty (`0` matches).
3. **Invalidation Conditions**:
   - Any `android.*` reference in Tier 5 test bytecode invalidates pure-JVM verification.
   - Any modification to `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` invalidates scope compliance.
