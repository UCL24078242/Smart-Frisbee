# Handoff Report — `android_explorer_m4_3` (M4 Iteration 1: Screen 2 & 4 Interactive Telemetry Plots)

**Summary:** Designed the complete, zero-external-dependency Jetpack Compose + Custom `Canvas` blueprint for Screen 2 (`ui/screens/FlightDetailScreen.kt`), interactive time-series charts and pure-Kotlin chart math (`ui/components/TelemetryCharts.kt`), and JVM unit tests (`ui/TelemetryChartsMathTest.kt`), strictly matching `ANDROID_BLE_APP_SPEC.md:56-84` and existing M1–M3 contracts.

---

## 1. Observation

1. **Specification requirements (`Android App/ANDROID_BLE_APP_SPEC.md:56-84`):**
   - Header bar: `< Flights    Flight #04 (12.4 s)   [CSV]` (`line 61`).
   - Summary lines/cards (`lines 63-65, 77`):
     - `Peak Speed:   21.4 m/s  (77.0 km/h)`
     - `Peak Spin:    1,320 RPM (7,920 deg/s)`
     - `Max Roll/Pitch: ±18.4° / ±9.2°`
   - 4 tabbed interactive plots (`lines 67, 78-82`):
     - `Orientation`: `roll`, `pitch`, `yaw` (°)
     - `Speed`: `speed`, `vel_x`, `vel_y`, `vel_z` (m/s)
     - `Spin`: `mag_spin_rpm` / `mag_spin_dps` vs `gyro_spin_dps` (highlights high-spin magnetometer handover)
     - `Accel`: `a_lin_x`, `a_lin_y`, `a_lin_z` (m/s²)
   - CSV export (`[CSV]`): exports 15-column CSV matching `python_telemetry_logger.py` via Android Share Sheet or local Downloads folder (`line 83`).

2. **Project architecture & toolchain decisions (`.agents/teamwork/orchestrator_1/PROJECT.md:10-14, 58-75, 172`):**
   - Charting decision (`line 11`): **Custom Jetpack Compose `Canvas`** interactive time-series charts (pinch/zoom/pan/scrubbing, dual-series & mag-handover shading, zero external charting dependencies / zero JitPack risk).
   - M4 write ownership (`line 172`): `app/src/main/java/com/smartfrisbee/telemetry/ui/**`, `MainActivity.kt`, and `app/src/test/java/com/smartfrisbee/telemetry/ui/**`.

3. **Existing Gradle dependencies (`app/build.gradle.kts:55-75`):**
   - Compose BOM `2026.06.01` with `androidx.compose.ui:ui`, `ui-graphics`, `material3`, `material-icons-extended`, `lifecycle-runtime-compose`, `junit:4.13.2`, `unitTests.isReturnDefaultValues = true`. No external charting libraries are declared.

4. **Existing domain models & calculators (`TelemetryModels.kt`, `FlightSummaryCalculator.kt`, `Contracts.kt`, `CsvFormatter.kt`):**
   - `TelemetrySample` (`TelemetryModels.kt:93-135`):
     - `timestampMs: Long` (uint32 ms)
     - `rollDeg: Double`, `pitchDeg: Double`, `yawDeg: Double` (°)
     - `aLinXMps2: Double`, `aLinYMps2: Double`, `aLinZMps2: Double` (m/s²)
     - `velXMps: Double`, `velYMps: Double`, `velZMps: Double` (m/s)
     - `speedMps: Double` (m/s)
     - `magSpinDps: Double`, `magSpinRpm: Double = magSpinDps / 6.0`, `magSpinHz: Double = magSpinDps / 360.0`, `gyroSpinDps: Double`
     - `flags: Int`, `isZuptActive: Boolean` (`BIT_ZUPT = 0x0001`), `isMagHandoverActive: Boolean` (`BIT_MAG_HANDOVER = 0x0002`, `TelemetryModels.kt:79-80, 130-134`)
   - `FlightSummary` (`TelemetryModels.kt:152-175`) & `FlightSummaryCalculator.calculate` (`FlightSummaryCalculator.kt:9-71`): already computes `durationSec`, `peakSpeedMps`, `peakSpeedKmh`, `peakSpinRpm`, `peakSpinDps`, `maxAbsRollDeg`, `maxAbsPitchDeg`.
   - `SavedFlight(val meta: SavedFlightMeta, val samples: List<TelemetrySample>)` (`TelemetryModels.kt:200-203`).
   - `CsvExportPort` (`Contracts.kt:54-57`) & `AndroidCsvExporter` (`csv/AndroidCsvExporter.kt:23-98`): exposes `exportToDownloads(flight)` and `shareCsv(flight)`.
   - `CsvFormatter.defaultFileName` (`CsvFormatter.kt:86`) zero-pads flight IDs with `flightId.toString().padStart(2, '0')`.
   - `esp32_pico_imu_telemetry.ino:169-170`: gyro saturates at `3500–3920 deg/s` and hands over to magnetometer spin (`mag_spin_dps`), which is why `Spin` compares `mag_spin_dps` and `gyro_spin_dps` on the same `deg/s` scale (with `mag_spin_rpm` readout/toggle) and shades `isMagHandoverActive` intervals.

---

## 2. Logic Chain

1. **JVM testability without Robolectric (`PROJECT.md:11-14`, `app/build.gradle.kts:43-45`):**
   - Keeping chart math (`TelemetryChartMath`) and plot/summary formatters (`FlightDetailFormatter`) in pure-Kotlin `object`s / data classes using primitive `Long` ARGB colors (not `androidx.compose.ui.graphics.Color`) allows `testDebugUnitTest` to compile and execute all math, decimation, scaling, handover detection, viewport zoom/pan, and formatting tests directly on the JVM.
2. **Plot 3 (`Spin`) units & handover visualization (`ANDROID_BLE_APP_SPEC.md:81`, `TelemetryModels.kt:133-134`):**
   - `mag_spin_dps` and `gyro_spin_dps` share identical physical units (`deg/s`), allowing direct visual comparison of gyro saturation vs. magnetometer spin on a single Y-axis.
   - Adding a compact unit toggle chip (`deg/s` vs `RPM`, dividing `gyroSpinDps` by `6.0` when in `RPM` mode) plus always showing `mag_spin_rpm` alongside `deg/s` in the scrub readout and summary card satisfies both `mag_spin_dps vs gyro_spin_dps` and `mag_spin_rpm` visibility.
   - Scanning `sample.isMagHandoverActive` (`flags & 0x0002`) into contiguous `HandoverInterval(startIdx, endIdx, startSec, endSec)` blocks and rendering translucent vertical bands behind the line paths clearly highlights high-spin handover windows (with a minimum `3.dp` visual width so single-sample handover impulses remain visible).
3. **Large-flight performance (`1,240+` samples) without losing peaks:**
   - Naive stride-`N` subsampling can drop single-sample peaks (e.g., `Peak Speed` or `Peak Spin`). Min-max bucket decimation (`decimateMinMax`) partitions the visible index range into `bucketCount` buckets and emits both the minimum and maximum finite sample per bucket in chronological order, capping vertices at `<= 2 * bucketCount` while preserving every visual extremum.
4. **Gesture coexistence (`pinch/zoom` + `pan` + `scrub` + parent `verticalScroll`):**
   - At `1.0x` zoom, single-finger tap/drag immediately scrubs the crosshair across the flight.
   - When zoomed in (`zoom > 1.0x`), two-finger pinch/pan always zooms/pans horizontally, and toolbar controls (`[-]`, `[Reset]`, `[+]`, plus `[Scrub | Pan]` mode toggle) let single-finger users and emulators pan or scrub unambiguously without gesture fights.
   - Horizontal touch-slop filtering ensures vertical scrolling of `FlightDetailScreen` is never blocked by the chart container.
5. **Defensive math & locale invariants:**
   - `Locale.US` is passed explicitly to all `String.format` calls (`FlightDetailFormatter`) so decimal points (`.`) and thousands commas (`,`) match the spec regardless of device locale.
   - Non-finite (`NaN`/`Infinity`) checks prevent `Canvas` crashes (`Path.lineTo` / `Offset`) and corrupted axis bounds. Zero-span (`min == max` or 1-sample) padding (`max(1.0, abs(v) * 0.1)`) prevents divide-by-zero in Y-coordinate mapping.

---

## 3. Exact Implementation Blueprint

### File 1: `app/src/main/java/com/smartfrisbee/telemetry/ui/components/TelemetryCharts.kt`

#### A. Pure-Kotlin Models & `TelemetryChartMath` (JVM-Testable)

```kotlin
package com.smartfrisbee.telemetry.ui.components

// Pure-Kotlin types (no androidx.compose.* references in data/math classes)

enum class TelemetryPlotTab(val label: String, val unitLabel: String) {
    ORIENTATION("Orientation", "deg (°)"),
    SPEED("Speed", "m/s"),
    SPIN("Spin", "deg/s"),
    ACCEL("Accel", "m/s²"),
}

enum class SpinPlotUnit(val label: String) {
    DPS("deg/s"),
    RPM("RPM"),
}

enum class ChartInteractionMode {
    SCRUB,
    PAN,
}

data class ChartSeriesSpec(
    val id: String,
    val label: String,
    val unit: String,
    val colorArgb: Long,
    val values: DoubleArray,
)

data class ChartPoint(
    val sampleIndex: Int,
    val xSec: Double,
    val yValue: Double,
)

data class HandoverInterval(
    val startIdx: Int,
    val endIdx: Int,
    val startSec: Double,
    val endSec: Double,
)

data class TimeDomain(
    val minSec: Double,
    val maxSec: Double,
    val actualDurationSec: Double,
    val isSinglePoint: Boolean,
)

data class PlotViewport(
    val startSec: Double,
    val endSec: Double,
    val domainMinSec: Double,
    val domainMaxSec: Double,
) {
    val totalSpanSec: Double get() = (domainMaxSec - domainMinSec).coerceAtLeast(0.0)
    val visibleSpanSec: Double get() = (endSec - startSec).coerceAtLeast(0.0)
    val isZoomed: Boolean get() = totalSpanSec > 0.0 && visibleSpanSec < totalSpanSec - 1e-6
    val zoomFactor: Double get() = if (visibleSpanSec > 1e-9 && totalSpanSec > 0.0) totalSpanSec / visibleSpanSec else 1.0
}

data class YAxisRange(
    val min: Double,
    val max: Double,
    val ticks: List<Double>,
)
```

Exact pure-Kotlin helper functions in `object TelemetryChartMath`:

1. **`computeElapsedTimesSec(samples: List<TelemetrySample>, sampleRateHz: Int = 0): DoubleArray`**
   - If `samples.isEmpty()` -> return `DoubleArray(0)`.
   - If `samples.size == 1` -> return `doubleArrayOf(0.0)`.
   - Check monotonicity: `isMonotonic = (1 until samples.size).all { samples[it].timestampMs >= samples[it - 1].timestampMs }`.
   - `spanMs = samples.last().timestampMs - samples.first().timestampMs`.
   - If `isMonotonic && spanMs > 0L`:
     - `firstMs = samples[0].timestampMs`
     - `DoubleArray(samples.size) { i -> (samples[i].timestampMs - firstMs) / 1000.0 }`
   - Else if `sampleRateHz > 0`:
     - `DoubleArray(samples.size) { i -> i.toDouble() / sampleRateHz.toDouble() }`
   - Else:
     - `firstMs = samples[0].timestampMs`
     - `DoubleArray(samples.size) { i -> ((samples[i].timestampMs - firstMs) / 1000.0).coerceAtLeast(0.0) }`

2. **`computeTimeDomain(timesSec: DoubleArray): TimeDomain`**
   - If `timesSec.isEmpty()` -> `TimeDomain(0.0, 1.0, 0.0, isSinglePoint = false)`.
   - If `timesSec.size == 1` -> `TimeDomain(-0.5, 0.5, 0.0, isSinglePoint = true)` (centers single sample horizontally at `x = 0.5 * width` while `timesSec[0] == 0.0`).
   - `minT = timesSec.first()`, `maxT = timesSec.last().coerceAtLeast(minT)`.
   - If `maxT - minT <= 1e-9` -> `TimeDomain(minT - 0.5, minT + 0.5, 0.0, isSinglePoint = false)`.
   - Else -> `TimeDomain(minT, maxT, maxT - minT, isSinglePoint = false)`.

3. **`fullViewport(domain: TimeDomain): PlotViewport`**
   - `PlotViewport(domain.minSec, domain.maxSec, domain.minSec, domain.maxSec)`

4. **`zoomViewport(viewport: PlotViewport, zoomScaleFactor: Double, focusFraction: Double = 0.5): PlotViewport`**
   - Guard: if `!zoomScaleFactor.isFinite() || zoomScaleFactor <= 0.0 || viewport.totalSpanSec <= 1e-9` -> return `viewport`.
   - `clampedFocus = focusFraction.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5`
   - `minSpan = minOf(viewport.totalSpanSec, maxOf(0.1, viewport.totalSpanSec / 50.0))` (up to 50x zoom, or 0.1s window).
   - `oldSpan = viewport.visibleSpanSec.coerceAtLeast(minSpan)`
   - `newSpan = (oldSpan / zoomScaleFactor).coerceIn(minSpan, viewport.totalSpanSec)`
   - `focusTime = viewport.startSec + clampedFocus * oldSpan`
   - `maxStart = viewport.domainMaxSec - newSpan`
   - `newStart = (focusTime - clampedFocus * newSpan).coerceIn(viewport.domainMinSec, maxStart)`
   - Return `viewport.copy(startSec = newStart, endSec = (newStart + newSpan).coerceAtMost(viewport.domainMaxSec))`.

5. **`panViewport(viewport: PlotViewport, deltaXFraction: Double): PlotViewport`**
   - Guard: if `!deltaXFraction.isFinite() || viewport.totalSpanSec <= 1e-9` -> return `viewport`.
   - Note sign convention: dragging finger right (`deltaXFraction > 0`) pulls earlier data into view, so `shiftSec = -deltaXFraction * viewport.visibleSpanSec`.
   - `span = viewport.visibleSpanSec`
   - `maxStart = (viewport.domainMaxSec - span).coerceAtLeast(viewport.domainMinSec)`
   - `newStart = (viewport.startSec + shiftSec).coerceIn(viewport.domainMinSec, maxStart)`
   - Return `viewport.copy(startSec = newStart, endSec = (newStart + span).coerceAtMost(viewport.domainMaxSec))`.

6. **`visibleIndexRange(timesSec: DoubleArray, startSec: Double, endSec: Double, includeNeighborMargin: Boolean = true): IntRange`**
   - If `timesSec.isEmpty()` -> `IntRange.EMPTY`.
   - Binary search `first >= startSec` and `last <= endSec` (fallback linear scan if `timesSec` non-monotonic).
   - If `includeNeighborMargin`, expand `[lo - 1 .. hi + 1]` clamped to `0..timesSec.lastIndex` so lines entering/exiting the zoomed viewport render cleanly to the clipped edges.

7. **`computeYAxisRange(seriesList: List<ChartSeriesSpec>, indexRange: IntRange, tickCount: Int = 5): YAxisRange`**
   - Scan `series.values[i]` for `i in indexRange` across all `seriesList`, filtering `value.isFinite()`.
   - If no finite values found -> `rawMin = -1.0`, `rawMax = 1.0`.
   - Else if `rawMax - rawMin < 1e-6` (flat series or 1 sample):
     - `pad = maxOf(1.0, abs(rawMin) * 0.1)`
     - `paddedMin = rawMin - pad`, `paddedMax = rawMin + pad`
   - Else:
     - `pad = (rawMax - rawMin) * 0.08`
     - `paddedMin = rawMin - pad`, `paddedMax = rawMax + pad`
   - Compute `ticks` (`tickCount.coerceAtLeast(2)` evenly spaced ticks from `paddedMin` to `paddedMax`, or nice-step ticks enclosed by `[min, max]` such that `min < max` strictly and all ticks are finite). Keeping evenly spaced `min + k * (max - min) / (tickCount - 1)` or nice step where `min <= rawMin` and `max >= rawMax` ensures deterministic assertions in unit tests! Let's use nice-rounded bounds or exact padded bounds with evenly spaced `tickCount` ticks:
     - `step = (paddedMax - paddedMin) / (count - 1)`
     - `ticks = List(count) { idx -> if (idx == count - 1) paddedMax else paddedMin + idx * step }`
     - Guarantees: `ticks.size == count`, `ticks.first() == paddedMin`, `ticks.last() == paddedMax`, `paddedMin <= rawMin`, `paddedMax >= rawMax`, strictly increasing, zero `NaN`.

8. **`decimateMinMax(timesSec: DoubleArray, values: DoubleArray, indexRange: IntRange, maxBuckets: Int): List<ChartPoint>`**
   - Guard: `if (timesSec.isEmpty() || values.isEmpty() || indexRange.isEmpty() || maxBuckets <= 0) return emptyList()`.
   - Clamp `start = indexRange.first.coerceIn(0, minOf(timesSec.lastIndex, values.lastIndex))`, `end = indexRange.last.coerceIn(start, minOf(timesSec.lastIndex, values.lastIndex))`.
   - `count = end - start + 1`.
   - If `count <= maxBuckets * 2`:
     - Collect every `i in start..end` where `timesSec[i].isFinite() && values[i].isFinite()` into `ChartPoint(i, timesSec[i], values[i])`.
   - Else (`count > maxBuckets * 2`):
     - Partition `[start..end]` into `maxBuckets` buckets (`bStart = start + (b * count) / maxBuckets`, `bEnd = start + ((b + 1) * count) / maxBuckets - 1`).
     - In each bucket, track `minIdx` and `maxIdx` among indices with finite `(timesSec[i], values[i])`.
     - If none finite in bucket, skip.
     - Emit in chronological index order:
       - If `minIdx == maxIdx` -> emit `ChartPoint(minIdx, ...)`
       - Else if `minIdx < maxIdx` -> emit `min` then `max`
       - Else -> emit `max` then `min`
   - Guarantees: output size `<= maxBuckets * 2`, chronological `sampleIndex`, exact preservation of local & global extrema (peaks/troughs), and zero non-finite coordinates.

9. **`detectHandoverIntervals(samples: List<TelemetrySample>, timesSec: DoubleArray): List<HandoverInterval>`**
   - Guard: `n = minOf(samples.size, timesSec.size)`; if `n == 0` -> `emptyList()`.
   - Iterate `i in 0 until n`:
     - If `samples[i].isMagHandoverActive` (`(flags and SampleFlags.BIT_MAG_HANDOVER) != 0`):
       - If `runStart < 0`, set `runStart = i`.
     - Else if `runStart >= 0`:
       - Close interval `(startIdx = runStart, endIdx = i - 1, startSec = timesSec[runStart], endSec = timesSec[i - 1])`, reset `runStart = -1`.
   - If `runStart >= 0` at loop end -> close `(runStart, n - 1, timesSec[runStart], timesSec[n - 1])`.

10. **`findNearestSampleIndex(timesSec: DoubleArray, targetSec: Double): Int?`**
    - If `timesSec.isEmpty() || !targetSec.isFinite()` -> return `null`.
    - If `timesSec.size == 1` -> return `0`.
    - Binary search when monotonic non-decreasing (`O(log N)`):
      - `if (targetSec <= timesSec.first()) return 0`
      - `if (targetSec >= timesSec.last()) return timesSec.lastIndex`
      - Standard `lo = 0, hi = timesSec.lastIndex` binary search until `lo + 1 >= hi`, then pick `lo` if `abs(timesSec[lo] - targetSec) <= abs(timesSec[hi] - targetSec)` else `hi`.
    - Fallback linear nearest scan if `timesSec` is non-monotonic.

11. **`buildSeriesForTab(tab: TelemetryPlotTab, samples: List<TelemetrySample>, spinUnit: SpinPlotUnit = SpinPlotUnit.DPS): List<ChartSeriesSpec>`**
    - `ORIENTATION`:
      - `Roll` (`°`, `0xFF1E88E5L`, `rollDeg`)
      - `Pitch` (`°`, `0xFFFB8C00L`, `pitchDeg`)
      - `Yaw` (`°`, `0xFF43A047L`, `yawDeg`)
    - `SPEED`:
      - `Speed` (`m/s`, `0xFF1E88E5L`, `speedMps`)
      - `Vel X` (`m/s`, `0xFFE53935L`, `velXMps`)
      - `Vel Y` (`m/s`, `0xFF43A047L`, `velYMps`)
      - `Vel Z` (`m/s`, `0xFF8E24AAL`, `velZMps`)
    - `SPIN`:
      - When `spinUnit == SpinPlotUnit.DPS`:
        - `Mag Spin` (`deg/s`, `0xFF1E88E5L`, `magSpinDps`)
        - `Gyro Spin` (`deg/s`, `0xFFE53935L`, `gyroSpinDps`)
      - When `spinUnit == SpinPlotUnit.RPM`:
        - `Mag Spin` (`RPM`, `0xFF1E88E5L`, `magSpinRpm`)
        - `Gyro Spin` (`RPM`, `0xFFE53935L`, `gyroSpinDps / 6.0`)
    - `ACCEL`:
      - `Accel X` (`m/s²`, `0xFFE53935L`, `aLinXMps2`)
      - `Accel Y` (`m/s²`, `0xFF43A047L`, `aLinYMps2`)
      - `Accel Z` (`m/s²`, `0xFF1E88E5L`, `aLinZMps2`)

12. **Coordinate Mapping Helpers (pure-Kotlin, pixel-independent & testable):**
    - `mapTimeToX(timeSec: Double, viewport: PlotViewport, plotLeftPx: Float, plotWidthPx: Float): Float`
    - `mapXToTime(xPx: Float, viewport: PlotViewport, plotLeftPx: Float, plotWidthPx: Float): Double`
    - `mapValueToY(value: Double, yRange: YAxisRange, plotTopPx: Float, plotHeightPx: Float): Float`
    - `computeTimeTicks(viewport: PlotViewport, tickCount: Int = 5): List<Double>`

#### B. Compose UI Components in `TelemetryCharts.kt`

1. **`TelemetryChartCard(...)`**
   - Parameters:
     - `tab: TelemetryPlotTab`
     - `samples: List<TelemetrySample>`
     - `sampleRateHz: Int`
     - `spinUnit: SpinPlotUnit`
     - `onSpinUnitChange: (SpinPlotUnit) -> Unit`
     - `modifier: Modifier = Modifier`
   - Internal state (keyed via `remember(tab, samples, spinUnit)` / `remember(samples)`):
     - `timesSec = remember(samples, sampleRateHz) { TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz) }`
     - `domain = remember(timesSec) { TelemetryChartMath.computeTimeDomain(timesSec) }`
     - `var viewport by remember(domain) { mutableStateOf(TelemetryChartMath.fullViewport(domain)) }`
     - `var interactionMode by remember { mutableStateOf(ChartInteractionMode.SCRUB) }`
     - `var scrubbedIndex by remember(samples) { mutableStateOf<Int?>(null) }`
     - Note: if `!viewport.isZoomed`, automatically reset `interactionMode = ChartInteractionMode.SCRUB`.
   - Card layout (`ElevatedCard` / `OutlinedCard`):
     1. **Chart Toolbar Row**:
        - Left: Plot unit title (`"Orientation (°)"`, `"Speed (m/s)"`, `"Spin (${spinUnit.label})"`, `"Accel (m/s²)"`) + if `tab == TelemetryPlotTab.SPIN`, segmented `FilterChip` / `SingleChoiceSegmentedButtonRow` for `deg/s` vs `RPM`.
        - Right: Compact zoom/mode controls:
          - When `viewport.isZoomed`: `[Scrub]` / `[Pan]` toggle chip + `[Reset]` button.
          - `[-]` and `[+]` `IconButton`s (32.dp touch-friendly) calling `zoomViewport(viewport, 1 / 1.5, 0.5)` and `zoomViewport(viewport, 1.5, 0.5)`.
     2. **Legend Row** (`FlowRow` or wrapping `Row`):
        - Color dot/line swatch + series label (`roll`, `pitch`, `yaw`, etc.)
        - On `SPIN` tab: translucent amber box swatch + `"Mag Handover"` label (plus count if > 0, e.g., `"Mag Handover (42)"`).
     3. **Scrub Crosshair Readout Strip** (fixed min-height or animated box above the canvas):
        - When `scrubbedIndex != null`:
          - Displays `t = X.XX s` (with tabular numerals `Locale.US`), each series' exact value at `samples[idx]`, plus on `SPIN` tab also shows `mag_spin_rpm` (`%.0f RPM`), plus `[HANDOVER]` badge if `sample.isMagHandoverActive` (and `[ZUPT]` badge if `sample.isZuptActive`), and a `[×]` clear button.
        - When `scrubbedIndex == null`:
          - Subtle hint: `"Tap or drag on plot to inspect sample • Pinch or + / - to zoom"`.
     4. **`TelemetryCanvas(...)` (`height = 240.dp`, `fillMaxWidth()`)**:
        - Empty state (`samples.isEmpty()`): centered `"No samples recorded for this flight."` text inside bordered plot area.
        - Active state:
          - Gesture handling via `pointerInput(viewport, timesSec, interactionMode, plotLeftPx, plotWidthPx)`:
            - **2-finger pinch + pan**: detect `pointerCount >= 2`, compute centroid X & span ratio `zoomChange`, update `viewport = zoomViewport(panViewport(viewport, panDx / plotWidthPx), zoomChange, focusFrac)` and consume events.
            - **Single-finger tap / horizontal drag**:
              - On `down`, record start `(x, y)`. If total movement stays within `touchSlop` on `up`, treat as **tap** -> `scrubbedIndex = findNearestSampleIndex(timesSec, mapXToTime(x, ...))`.
              - Once horizontal movement exceeds `touchSlop` with `abs(dx) > abs(dy)`:
                - Consume horizontal pointer moves so parent `verticalScroll` does not steal it.
                - If `interactionMode == ChartInteractionMode.PAN && viewport.isZoomed`: update `viewport = panViewport(viewport, dx / plotWidthPx)`.
                - Else (`SCRUB`): update `scrubbedIndex = findNearestSampleIndex(timesSec, mapXToTime(currX, ...))`.
          - Drawing (`Canvas` + `rememberTextMeasurer()`):
            1. Compute `plotRect` insets (`leftAxis = 52.dp`, `top = 10.dp`, `right = 12.dp`, `bottom = 24.dp`).
            2. Compute `visRange = TelemetryChartMath.visibleIndexRange(timesSec, viewport.startSec, viewport.endSec)`.
            3. Compute `yRange = TelemetryChartMath.computeYAxisRange(seriesList, visRange)`.
            4. Draw horizontal grid lines + Y-axis labels (`Locale.US` adaptive precision: `%.0f`, `%.1f`, or `%.2f` based on `yRange` span) + zero line if `yRange.min < 0 && yRange.max > 0`.
            5. Draw vertical grid lines + X-axis labels (`0s`, `4s`, `8s`, `12.4s`, using `Locale.US` `%.1fs` or `%.0fs`).
            6. Inside `clipRect(plotLeft, plotTop, plotRight, plotBottom)`:
               - **If `tab == TelemetryPlotTab.SPIN`**: draw `HandoverInterval` translucent amber bands (`Color(0x38FFB300)` fill + `Color(0x99FFB300)` `1.dp` vertical edge hairlines), enforcing `maxOf(bandWidthPx, 3.dp.toPx())` so single-sample handovers remain visible.
               - **For each series in `seriesList`**:
                 - Call `decimateMinMax(timesSec, series.values, visRange, maxBuckets = plotWidthPx.toInt().coerceIn(80, 400))`.
                 - Build `Path` breaking at non-adjacent index gaps if any non-finite gap occurred; draw `drawPath(..., style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))`.
                 - If `points.size == 1` (single-sample flight or isolated finite point): `drawCircle(color, radius = 4.5.dp.toPx(), center = Offset(x, y))`.
               - **If `scrubbedIndex != null`** and `timesSec[idx]` is finite:
                 - Draw vertical crosshair line at `scrubX` (`onSurface.copy(alpha = 0.7f)`, `1.2.dp` dashed `PathEffect.dashPathEffect(floatArrayOf(8f, 6f))`).
                 - For each series, if `series.values[idx].isFinite()`, draw outer halo circle + colored center circle (`radius = 4.dp`).
            7. Draw subtle plot border (`outlineVariant`, `1.dp`).

---

### File 2: `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt`

#### A. Pure-Kotlin Formatting Helper `object FlightDetailFormatter` (JVM-Testable)

Exact signatures and `Locale.US` formatting matching `ANDROID_BLE_APP_SPEC.md:61-65`:
1. `formatTopBarTitle(flightId: Int, durationSec: Double): String`
   - Padded ID: `flightId.coerceAtLeast(0).toString().padStart(2, '0')`
   - Safe duration: `val safeDur = if (durationSec.isFinite() && durationSec >= 0.0) durationSec else 0.0`
   - Result: `String.format(Locale.US, "Flight #%s (%.1f s)", paddedId, safeDur)`
   - Example: `flightId = 4, durationSec = 12.4` -> `"Flight #04 (12.4 s)"` (exact spec parity).
2. `formatPeakSpeed(peakSpeedMps: Double, peakSpeedKmh: Double): String`
   - Safe finite guards -> `String.format(Locale.US, "%.1f m/s (%.1f km/h)", safeMps, safeKmh)`
   - Example: `21.4, 77.04` -> `"21.4 m/s (77.0 km/h)"` (exact spec parity).
3. `formatPeakSpin(peakSpinRpm: Double, peakSpinDps: Double): String`
   - Safe finite guards -> `String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)`
   - Example: `1320.0, 7920.0` -> `"1,320 RPM (7,920 deg/s)"` (exact spec parity).
4. `formatMaxRollPitch(maxAbsRollDeg: Double, maxAbsPitchDeg: Double): String`
   - Safe finite guards (`abs(...)`) -> `String.format(Locale.US, "±%.1f° / ±%.1f°", safeRoll, safePitch)`
   - Example: `18.4, 9.2` -> `"±18.4° / ±9.2°"` (exact spec parity).
5. `formatSampleMeta(sampleCount: Int, sampleRateHz: Int): String`
   - `val countStr = String.format(Locale.US, "%,d", sampleCount.coerceAtLeast(0))`
   - `if (sampleRateHz > 0) "$countStr samples @ $sampleRateHz Hz" else "$countStr samples"`
6. `formatScrubTimestamp(tSec: Double): String`
   - `String.format(Locale.US, "%.2f s", if (tSec.isFinite()) tSec else 0.0)`
7. `formatSeriesValue(value: Double, unit: String): String`
   - If `!value.isFinite()` -> `"—"`
   - Else if `unit == "deg/s" || unit == "RPM"` -> `String.format(Locale.US, "%,.0f %s", value, unit)`
   - Else -> `String.format(Locale.US, "%.2f %s", value, unit)`

#### B. `FlightDetailScreen` Composable Layout

```kotlin
@Composable
fun FlightDetailScreen(
    flight: SavedFlight?,
    isLoading: Boolean,
    errorMessage: String?,
    isExporting: Boolean,
    exportMessage: String?,
    onBack: () -> Unit,
    onShareCsv: (SavedFlight) -> Unit,
    onExportDownloads: (SavedFlight) -> Unit,
    onRetry: (() -> Unit)? = null,
    onDismissExportMessage: () -> Unit = {},
    modifier: Modifier = Modifier,
)
```

Visual hierarchy matching `ANDROID_BLE_APP_SPEC.md:60-74`:
1. **`Scaffold`** with:
   - `topBar`: Custom compact `Surface` / `TopAppBar` with:
     - Navigation button: `TextButton(onClick = onBack)` containing `Icons.AutoMirrored.Filled.ArrowBack` + `Text("Flights")` (renders `< Flights` cleanly without clipping).
     - Title: `Text(text = flight?.let { FlightDetailFormatter.formatTopBarTitle(it.meta.flightId, it.meta.summary.durationSec) } ?: "Flight Details", maxLines = 1, overflow = TextOverflow.Ellipsis)`.
     - Action: `Box` containing `FilledTonalButton` / `OutlinedButton(onClick = { exportMenuExpanded = true }, enabled = flight != null && !isExporting)` with text `"CSV"` (or small `CircularProgressIndicator` while `isExporting`), anchored to a `DropdownMenu`:
       - `DropdownMenuItem(text = { Text("Share CSV (Share Sheet)") }, leadingIcon = { Icon(Icons.Filled.Share, ...) }, onClick = { ... onShareCsv(flight) })`
       - `DropdownMenuItem(text = { Text("Save to Downloads") }, leadingIcon = { Icon(Icons.Filled.Download, ...) }, onClick = { ... onExportDownloads(flight) })`
   - `snackbarHost`: displays `exportMessage` via `LaunchedEffect(exportMessage)` + `onDismissExportMessage()`.
2. **Body** (`Column` with `verticalScroll(rememberScrollState())`, `padding(horizontal = 16.dp, vertical = 12.dp)`):
   - Loading state -> centered `CircularProgressIndicator` + `"Loading flight data..."`.
   - Error / null flight state -> error `Card` + `"Back to Flights"` + optional `"Retry"` button.
   - Loaded `flight` state:
     1. **Summary Section Card** (3 crisp metric rows/cards matching spec lines `63-65`):
        - Row 1: `"Peak Speed"` -> `FlightDetailFormatter.formatPeakSpeed(summary.peakSpeedMps, summary.peakSpeedKmh)` (`21.4 m/s (77.0 km/h)`)
        - Row 2: `"Peak Spin"` -> `FlightDetailFormatter.formatPeakSpin(summary.peakSpinRpm, summary.peakSpinDps)` (`1,320 RPM (7,920 deg/s)`)
        - Row 3: `"Max Roll/Pitch"` -> `FlightDetailFormatter.formatMaxRollPitch(summary.maxAbsRollDeg, summary.maxAbsPitchDeg)` (`±18.4° / ±9.2°`)
        - Subtle footer strip inside card: `FlightDetailFormatter.formatSampleMeta(flight.meta.sampleCount, flight.meta.sampleRateHz)` + handover count badge if any samples have `isMagHandoverActive`.
     2. **4-Tab Plot Switcher**:
        - `PrimaryTabRow(selectedTabIndex = selectedTab.ordinal)` (or `SecondaryTabRow`) with tabs `[Orientation, Speed, Spin, Accel]` (`maxLines = 1`, `softWrap = false`, compact `fontSize` / padding so none wrap on 360dp screens).
     3. **`TelemetryChartCard`**:
        - Renders the active plot (`ORIENTATION`, `SPEED`, `SPIN`, or `ACCEL`) with full zoom/pan/scrubbing, handover bands on `SPIN`, legend, and edge-case safety.

---

### File 3: `app/src/test/java/com/smartfrisbee/telemetry/ui/TelemetryChartsMathTest.kt`

Unit test suite specification (pure JUnit 4, zero Android/Compose runtime dependencies):
1. `elapsedTimeCalculation_handlesEmptySingleMonotonicAndFallbackRate`
   - Empty -> size 0
   - Single sample with non-zero `timestampMs` -> `[0.0]`
   - Monotonic 100 Hz timestamps starting at offset `5000L` -> `[0.0, 0.01, 0.02, ...]`
   - Non-monotonic or identical timestamps with `sampleRateHz = 50` -> falls back to `[0.0, 0.02, 0.04]`
2. `timeDomain_handlesEmptySingleAndMultiSample`
   - Empty -> `actualDurationSec == 0.0`, `isSinglePoint == false`
   - Single sample -> `isSinglePoint == true`, `minSec == -0.5`, `maxSec == 0.5` (centers `t = 0.0`)
   - Multi-sample -> `minSec == 0.0`, `maxSec == 12.39`, `actualDurationSec == 12.39`
3. `yAxisRange_padsFlatSeriesSingleSampleAndFiltersNonFinite`
   - All-zero flat series -> `min == -1.0`, `max == 1.0`, `ticks.size == 5`
   - Flat non-zero series (`100.0`) -> `[90.0, 110.0]`
   - Single sample (`15.0`) -> `[13.5, 16.5]`
   - Series with `NaN`, `+Infinity`, `-Infinity` alongside `[-5.0, 10.0]` -> bounds exclude non-finite values and strictly enclose `[-5.0, 10.0]`
   - All non-finite values -> safe default `[-1.0, 1.0]`
4. `decimateMinMax_preservesExactPeaksAndTroughsAcross1240Samples`
   - `1,240`-sample fixture with baseline `10.0`, spike `21.4` at `idx = 500`, trough `-4.2` at `idx = 501`, `maxBuckets = 100`:
     - Emitted count `<= 200`
     - Strictly ascending `sampleIndex`
     - Peak `21.4` at `idx = 500` and trough `-4.2` at `idx = 501` are both present in decimated output
   - Small flight (`<= maxBuckets * 2`) -> 1:1 un-decimated points
   - Non-finite samples -> skipped cleanly without corrupting neighbors
5. `detectHandoverIntervals_identifiesDisjointSingleAndTrailingRuns`
   - Samples with `BIT_ZUPT (0x0001)` only -> empty handover list
   - Contiguous run `10..20`, single-sample spike `30..30`, trailing run `45..49` -> 3 exact `HandoverInterval`s matching `startIdx`, `endIdx`, `startSec`, `endSec`
6. `viewportZoomAndPan_preserveFocusClampBoundsAndRejectInvalidScale`
   - Zoom `2.0x` at `focusFraction = 0.25` keeps `focusTime` invariant within `1e-9`
   - Zoom out clamps to `[domainMinSec, domainMaxSec]`; repeated zoom-in clamps to `minSpan`
   - `NaN` / `0.0` / `-1.0` zoom scale returns unchanged viewport
   - Pan left/right shifts window and clamps cleanly to domain bounds
7. `nearestSampleLookup_binarySearchFindsExactAndBoundaryIndices`
   - Empty -> `null`; 1-sample -> `0`
   - `1,240` samples at `0.01 s` step: negative target -> `0`, beyond end -> `1239`, midpoint/exact targets resolve to nearest index
8. `buildSeriesForTab_mapsAllFourTabsAndSpinUnitsCorrectly`
   - `ORIENTATION` -> 3 series (`roll`, `pitch`, `yaw`)
   - `SPEED` -> 4 series (`speed`, `vel_x`, `vel_y`, `vel_z`)
   - `SPIN` (`DPS` vs `RPM`) -> 2 series (`mag_spin_dps` / `gyro_spin_dps`, and `/ 6.0` for `RPM`)
   - `ACCEL` -> 3 series (`a_lin_x`, `a_lin_y`, `a_lin_z`)
9. `flightDetailFormatter_matchesSpecStringsUnderNonUsDefaultLocale`
   - Set `Locale.setDefault(Locale.FRANCE)` in `@Before` / restore in `@After`:
   - `formatTopBarTitle(4, 12.4)` -> `"Flight #04 (12.4 s)"`
   - `formatPeakSpeed(21.4, 77.04)` -> `"21.4 m/s (77.0 km/h)"`
   - `formatPeakSpin(1320.0, 7920.0)` -> `"1,320 RPM (7,920 deg/s)"`
   - `formatMaxRollPitch(18.4, 9.2)` -> `"±18.4° / ±9.2°"`

---

## 4. Caveats

1. **No source files modified:** Per read-only explorer assignment, `FlightDetailScreen.kt`, `TelemetryCharts.kt`, and `TelemetryChartsMathTest.kt` have not been created yet; this document is the implementation blueprint for M4 worker execution.
2. **Sibling M4 explorer alignment:** `android_explorer_m4_1` (`MainViewModel.kt`, `Theme.kt`, `AppNavigation.kt`) and `android_explorer_m4_2` (`HomeScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`) are running in parallel. Their `handoff.md` files did not exist yet when this investigation ran; therefore `FlightDetailScreen` is designed with pure state-hoisted composable parameters (`SavedFlight?`, `isLoading`, `errorMessage`, `isExporting`, `exportMessage`, callbacks) so `AppNavigation.kt` can bind any ViewModel state shape directly with zero coupling.
3. **Compose UI rendering behavior:** Verified `app/build.gradle.kts` includes Compose BOM `2026.06.01`, `material3`, `material-icons-extended`, and `ui` (`Canvas`, `rememberTextMeasurer`, `drawText`, `pointerInput`); exact touch ergonomics (pinch vs scrub) are designed from standard Compose pointer APIs and should be sanity-checked during M4 build & instrumentation/manual review.

---

## 5. Conclusion

The Screen 2 and custom `Canvas` telemetry chart design cleanly satisfies `ANDROID_BLE_APP_SPEC.md:56-84` and `PROJECT.md` with zero external charting dependencies:
- **`FlightDetailScreen.kt`** delivers exact spec parity (`< Flights`, `Flight #04 (12.4 s)`, `[CSV]` with Share Sheet & Save to Downloads menu, `Peak Speed`, `Peak Spin`, `Max Roll/Pitch` summary cards, and the 4-tab switcher) plus loading/error/export feedback states.
- **`TelemetryCharts.kt`** isolates all math (`TelemetryChartMath`) in pure Kotlin for fast JVM verification while rendering 4 multi-series `Canvas` plots (`Orientation`, `Speed`, `Spin` with `SampleFlags.BIT_MAG_HANDOVER` translucent highlight bands and `deg/s`–`RPM` toggle, `Accel`), min-max decimation for `1,240+` samples, zoom/pan, and a live scrub crosshair readout.
- **`TelemetryChartsMathTest.kt`** provides deterministic JVM coverage for all math, edge cases (`empty`, `1-sample`, flat `min == max`, `NaN`/`Infinity`, `1,240+` samples), and `Locale.US` spec formatting.

---

## 6. Verification Method

Once the M4 worker implements `FlightDetailScreen.kt`, `TelemetryCharts.kt`, and `TelemetryChartsMathTest.kt` in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
1. Run Gradle unit tests & debug APK build from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```
   - Expected: Exit code `0`, all tests in `TelemetryChartsMathTest` pass, and `app-debug.apk` builds cleanly.
2. Inspect files to verify:
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/components/TelemetryCharts.kt` has zero external charting imports and pure-Kotlin `TelemetryChartMath`.
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt` renders all spec elements (`< Flights`, `Flight #XX (Y.Y s)`, `[CSV]`, `Peak Speed`, `Peak Spin`, `Max Roll/Pitch`, 4 tabs) and wires `onShareCsv` / `onExportDownloads`.
   - `app/src/test/java/com/smartfrisbee/telemetry/ui/TelemetryChartsMathTest.kt` covers empty, 1-sample, flat `min == max`, `NaN`/`Infinity`, `1,240+` sample decimation, handover interval detection, viewport zoom/pan, nearest-sample lookup, and `Locale.US` formatting.
3. Invalidation conditions:
   - Any external charting dependency added to `app/build.gradle.kts`.
   - Any `Double.NaN`/`Infinity` or zero-span `min == max` condition causing `Canvas` exceptions or missing handover bands on `Spin`.
   - Any `testDebugUnitTest` or `assembleDebug` non-zero exit code.
