# Investigation & Patch Blueprint — `android_explorer_m4_iter2_1` (M4 Iteration 2 Remediation)

**Handoff Type:** Hard (Investigation & exact patch blueprint complete)

**Core Summary:** Removing `viewport`, `interactionMode`, `leftPadPx`, `plotWidthPx`, and raw `timesSec` reference from `.pointerInput(...)` keys in `TelemetryCanvas` (keying on `timesSec.size` with `rememberUpdatedState` plus intra-frame `activeViewport` tracking) eliminates mid-pinch/pan coroutine cancellation, while scanning all finite values in `TelemetryChartMath.computeTimeDomain` fixes non-monotonic and non-finite domain clipping.

---

## 1. Observation

1. **`TelemetryCanvas` `.pointerInput` keys and imports (`TelemetryCharts.kt`)**:
   - `TelemetryCharts.kt:40-46`: Compose runtime imports currently include `Composable`, `LaunchedEffect`, `getValue`, `mutableFloatStateOf`, `mutableStateOf`, `remember`, `setValue`. `rememberUpdatedState` is **not** imported.
   - `TelemetryCharts.kt:632-648`: In `TelemetryChartCard`, `timesSec` is `remember(samples, sampleRateHz) { ... }`, `domain` is `remember(timesSec) { ... }`, `viewport` is `var viewport by remember(domain) { mutableStateOf(TelemetryChartMath.fullViewport(domain)) }`, and `interactionMode` is `var interactionMode by remember { mutableStateOf(ChartInteractionMode.SCRUB) }` with a `LaunchedEffect(viewport.isZoomed)` that resets `ChartInteractionMode.PAN` to `ChartInteractionMode.SCRUB` when `!viewport.isZoomed`.
   - `TelemetryCharts.kt:897-901`: `TelemetryChartCard` passes `viewport`, `interactionMode`, `onViewportChange = { viewport = it }`, and `onScrubIndexChange = { scrubbedIndex = it }` into `TelemetryCanvas`.
   - `TelemetryCharts.kt:1073-1084`:
     ```kotlin
     var canvasWidthPx by remember { mutableFloatStateOf(0f) }
     val plotWidthPx = (canvasWidthPx - leftPadPx - rightPadPx).coerceAtLeast(1f)
     ...
     val gestureModifier = Modifier
         .onSizeChanged { canvasWidthPx = it.width.toFloat() }
         .pointerInput(viewport, timesSec, interactionMode, leftPadPx, plotWidthPx) {
     ```
   - `TelemetryCharts.kt:1113-1131` (multi-touch pinch/pan) & `1151-1169` (single-finger pan/scrub): Inside `awaitEachGesture`, `onViewportChange(...)` is called directly during active gestures (lines `1126` and `1153`), and `viewport`, `interactionMode`, `timesSec`, `leftPadPx`, `plotWidthPx`, `onViewportChange`, and `onScrubIndexChange` are captured directly from composition scope.
   - `grep_search` for `pointerInput` across `app/src` returned only `TelemetryCharts.kt:60` and `TelemetryCharts.kt:1084`.

2. **Pinch / Pan / Centroid math inside `awaitEachGesture` (`TelemetryCharts.kt:1113-1131`)**:
   - Current code computes `centroidX = (p0.x + p1.x) * 0.5f`, `span = hypot(...)`, `panDx = centroidX - prevCentroidX`, `zoomFactor = (span / prevSpan).toDouble()`, `focusFrac = ((centroidX - leftPadPx) / plotWidthPx).toDouble().coerceIn(0.0, 1.0)`, then `panned = TelemetryChartMath.panViewport(viewport, (panDx / plotWidthPx).toDouble())`, then `zoomed = TelemetryChartMath.zoomViewport(panned, zoomFactor, focusFrac)`.
   - **Secondary gesture edge case observed (`TelemetryCharts.kt:1113-1131`)**: If a user pinches with 2 fingers (`isMultiTouch = true`, `prevSpan > 1f`), lifts 1 finger (`pressed.size == 1`), and places a 2nd finger back down before lifting the 1st finger, `prevSpan` and `prevCentroidX` are not reset when `pressed.size < 2`, causing a stale `prevSpan`/`prevCentroidX` delta on re-entry to `pressed.size >= 2`. Likewise, if `pressed.size` changes from `2` to `3`, `pressed[0]`/`pressed[1]` or `prevSpan` can shift without re-anchoring.
   - **Intra-frame coalescing observation**: `rememberUpdatedState(viewport)` updates its backing `State` on **recomposition**. If multiple pointer-move events arrive before Compose recomposes `TelemetryCanvas`, reading only `currentViewport` would compute the second move against the pre-move viewport.

3. **`TelemetryChartMath.computeTimeDomain` (`TelemetryCharts.kt:175-189`)**:
   - Verbatim lines `175-189`:
     ```kotlin
     fun computeTimeDomain(timesSec: DoubleArray): TimeDomain {
         if (timesSec.isEmpty()) {
             return TimeDomain(minSec = 0.0, maxSec = 1.0, actualDurationSec = 0.0, isSinglePoint = false)
         }
         if (timesSec.size == 1) {
             return TimeDomain(minSec = -0.5, maxSec = 0.5, actualDurationSec = 0.0, isSinglePoint = true)
         }
         val minT = timesSec.first().takeIf { it.isFinite() } ?: 0.0
         val maxT = (timesSec.last().takeIf { it.isFinite() } ?: minT).coerceAtLeast(minT)
         return if (maxT - minT <= 1e-9) {
             TimeDomain(minSec = minT - 0.5, maxSec = minT + 0.5, actualDurationSec = 0.0, isSinglePoint = false)
         } else {
             TimeDomain(minSec = minT, maxSec = maxT, actualDurationSec = maxT - minT, isSinglePoint = false)
         }
     }
     ```
   - When `sampleRateHz == 0` and timestamps are non-monotonic (e.g., `[1000L, 1500L, 1200L]`), `computeElapsedTimesSec` (`TelemetryCharts.kt:168-171`) returns `doubleArrayOf(0.0, 0.5, 0.2)`, and `computeTimeDomain` produces `minSec = 0.0`, `maxSec = 0.2`, clipping the `0.5 s` sample outside the domain. Similarly, non-finite values at `first()` or `last()` produce `0.0` instead of the true finite min/max.

4. **Existing Unit Tests (`TelemetryChartsMathTest.kt:78-94, 209-235`)**:
   - `timeDomain_handlesEmptySingleAndMultiSample` (`lines 78-94`) only tests `DoubleArray(0)`, `doubleArrayOf(0.0)`, and monotonic `doubleArrayOf(0.0, 4.0, 8.0, 12.39)`.
   - `viewportZoomAndPan_preserveFocusClampBoundsAndRejectInvalidScale` (`lines 209-235`) tests single-step `zoomViewport` and `panViewport`, with no multi-frame pinch/pan accumulation test.

---

## 2. Logic Chain

1. **Why `.pointerInput` cancels mid-gesture (Confirming Reviewer Major Finding 1)**:
   - Observation 1 shows `viewport` and `interactionMode` are passed as keys to `.pointerInput(viewport, timesSec, interactionMode, leftPadPx, plotWidthPx)` at `TelemetryCharts.kt:1084`.
   - When `onViewportChange(...)` updates `viewport` in `TelemetryChartCard` (`line 900`), `TelemetryCanvas` recomposes with a new `viewport` value (and possibly `interactionMode` via `LaunchedEffect(viewport.isZoomed)` at `line 644`).
   - Compose cancels and restarts the `.pointerInput` coroutine whenever any key changes, terminating `awaitEachGesture` after the first move frame and forcing `awaitFirstDown()` to wait until all fingers are lifted and pressed again.
2. **Why `.pointerInput(timesSec.size)` + `rememberUpdatedState` + `activeViewport` is complete and race-free**:
   - Wrapping `timesSec`, `viewport`, `interactionMode`, `onViewportChange`, `onScrubIndexChange`, `leftPadPx`, and `plotWidthPx` in `rememberUpdatedState` ensures the gesture coroutine always observes the latest values across recompositions (including `onSizeChanged` updating `plotWidthPx` from `1f` to the laid-out width) without restarting `.pointerInput`.
   - Keying on `timesSec.size` (rather than `viewport`, `interactionMode`, callbacks, layout pixels, or `timesSec` array identity) guarantees that neither viewport mutations, `interactionMode` transitions, lambda reallocations, layout resizes, nor same-size array reallocations cancel an active gesture, while switching to a flight of different length still cleanly resets gesture state.
   - Maintaining `lastObservedStateViewport` and `activeViewport` inside `awaitEachGesture` solves the intra-frame coalescing gap of `rememberUpdatedState`: if two pointer events arrive before Compose recomposes, event 2 operates on `activeViewport` from event 1 instead of stale `currentViewport`; once Compose recomposes (or an external button modifies `viewport`), `currentViewport != lastObservedStateViewport` syncs `activeViewport` back to `currentViewport`.
3. **Why the pinch/pan/centroid math is accurate (and how to verify it directly in JVM tests)**:
   - Observation 2 confirms `panViewport(viewport, panDx / plotWidthPx)` shifts `startSec` by `-(panDx / plotWidthPx) * span`, which moves the time that was under `prevCentroidX` (`f_prev`) to `f_prev + panDx / plotWidthPx = focusFrac` (`currCentroidX`), and `zoomViewport(panned, zoomFactor, focusFrac)` then scales `span` by `1 / zoomFactor` while keeping that exact `time_focus` pinned at `focusFrac`.
   - Note why keeping explicit `prevCentroidX`/`prevSpan` tracking (rather than Compose's `event.calculatePan()`) is safer here: Compose's `calculatePan()` computes `calculateCentroid(useCurrent = true) - calculateCentroid(useCurrent = false)`, which jumps by half the finger separation on the exact frame a 2nd finger touches down (because `useCurrent = false` excludes the newly-pressed pointer). Resetting `prevSpan = 0f` and `prevMultiTouchCount = pressed.size` whenever `pressed.size < 2` or `pressed.size != prevMultiTouchCount` guarantees zero jump on 1→2, 2→3, or 2→1→2 pointer transitions.
   - Extracting `TelemetryChartMath.pinchAndPanViewport(...)` puts the exact multi-touch pinch+pan step under pure-Kotlin JVM unit test coverage in `TelemetryChartsMathTest.kt`.
4. **Why scanning all finite elements fixes `computeTimeDomain` (Confirming Reviewer Minor Finding 2 & Challenger Challenge 2)**:
   - Observation 3 shows `computeTimeDomain` only checks `first()` and `last()` for `timesSec.size >= 2`.
   - Scanning all entries for finite `minT` and `maxT` (preserving existing empty `DoubleArray(0)` and `size == 1` outputs, plus `[-0.5, 0.5]` / `[minT - 0.5, minT + 0.5]` degenerate guards) guarantees all finite samples fall inside `[minSec, maxSec]` even for non-monotonic or partially non-finite inputs.

---

## 3. Caveats

- **Read-only inspection**: No source or test files were modified during this investigation. Build/test commands below were not re-executed here (baseline `87` tests passing and `.ino` SHA-256 were already verified on the unchanged files in `android_reviewer_m4_2` and `android_challenger_m4_1`).
- **Headless JVM scope**: Live Android touch dispatch (`MotionEvent` multi-touch on physical hardware/emulator) cannot execute in JVM unit tests; continuous gesture non-cancellation is guaranteed by Compose `.pointerInput` key stability + static inspection, while continuous multi-frame viewport accumulation math is verified by JVM unit tests.
- **Out-of-scope item**: `android_reviewer_m4_2` Minor Finding 3 (`MainViewModel.deleteFlight` sharing `exportStatusMessage` with `FlightDetailScreen`'s Snackbar) was not included in this M4 Iteration 2 remediation blueprint because it is outside `TelemetryCharts.kt` / `TelemetryChartsMathTest.kt`.

---

## 4. Conclusion — Exact Patch Blueprint for Iteration 2 Worker

Apply the following 3 targeted patches (only in `TelemetryCharts.kt` and `TelemetryChartsMathTest.kt`; leave `esp32_pico_imu_telemetry.ino` untouched).

### Patch 1: `TelemetryCharts.kt` — Imports, `computeTimeDomain`, and `pinchAndPanViewport`

**Target file:** `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt`

#### 1A. Add `rememberUpdatedState` import (around line 45)
Before (`lines 40-46`):
```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
```
After:
```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
```

#### 1B. Fix `TelemetryChartMath.computeTimeDomain` (`lines 175-189`)
Before (`lines 175-189`):
```kotlin
    fun computeTimeDomain(timesSec: DoubleArray): TimeDomain {
        if (timesSec.isEmpty()) {
            return TimeDomain(minSec = 0.0, maxSec = 1.0, actualDurationSec = 0.0, isSinglePoint = false)
        }
        if (timesSec.size == 1) {
            return TimeDomain(minSec = -0.5, maxSec = 0.5, actualDurationSec = 0.0, isSinglePoint = true)
        }
        val minT = timesSec.first().takeIf { it.isFinite() } ?: 0.0
        val maxT = (timesSec.last().takeIf { it.isFinite() } ?: minT).coerceAtLeast(minT)
        return if (maxT - minT <= 1e-9) {
            TimeDomain(minSec = minT - 0.5, maxSec = minT + 0.5, actualDurationSec = 0.0, isSinglePoint = false)
        } else {
            TimeDomain(minSec = minT, maxSec = maxT, actualDurationSec = maxT - minT, isSinglePoint = false)
        }
    }
```
After:
```kotlin
    fun computeTimeDomain(timesSec: DoubleArray): TimeDomain {
        if (timesSec.isEmpty()) {
            return TimeDomain(minSec = 0.0, maxSec = 1.0, actualDurationSec = 0.0, isSinglePoint = false)
        }
        if (timesSec.size == 1) {
            return TimeDomain(minSec = -0.5, maxSec = 0.5, actualDurationSec = 0.0, isSinglePoint = true)
        }
        var minT = Double.POSITIVE_INFINITY
        var maxT = Double.NEGATIVE_INFINITY
        for (t in timesSec) {
            if (t.isFinite()) {
                if (t < minT) minT = t
                if (t > maxT) maxT = t
            }
        }
        if (!minT.isFinite() || !maxT.isFinite()) {
            return TimeDomain(minSec = -0.5, maxSec = 0.5, actualDurationSec = 0.0, isSinglePoint = false)
        }
        return if (maxT - minT <= 1e-9) {
            TimeDomain(minSec = minT - 0.5, maxSec = minT + 0.5, actualDurationSec = 0.0, isSinglePoint = false)
        } else {
            TimeDomain(minSec = minT, maxSec = maxT, actualDurationSec = maxT - minT, isSinglePoint = false)
        }
    }
```

#### 1C. Add `TelemetryChartMath.pinchAndPanViewport` right after `panViewport` (`after line 230`)
Insert immediately after `panViewport` (`line 230`):
```kotlin
    fun pinchAndPanViewport(
        viewport: PlotViewport,
        prevCentroidX: Float,
        currCentroidX: Float,
        prevSpan: Float,
        currSpan: Float,
        plotLeftPx: Float,
        plotWidthPx: Float,
    ): PlotViewport {
        if (prevSpan <= 1f || currSpan <= 1f || plotWidthPx <= 0f) {
            return viewport
        }
        if (!prevCentroidX.isFinite() || !currCentroidX.isFinite() ||
            !prevSpan.isFinite() || !currSpan.isFinite() ||
            !plotLeftPx.isFinite() || !plotWidthPx.isFinite()
        ) {
            return viewport
        }
        val panDx = currCentroidX - prevCentroidX
        val zoomFactor = (currSpan / prevSpan).toDouble()
        val focusFrac = ((currCentroidX - plotLeftPx) / plotWidthPx).toDouble().coerceIn(0.0, 1.0)
        val panned = panViewport(viewport, (panDx / plotWidthPx).toDouble())
        return zoomViewport(panned, zoomFactor, focusFrac)
    }
```

### Patch 2: `TelemetryCharts.kt` — `TelemetryCanvas` `.pointerInput` & `rememberUpdatedState` (`lines 1082-1176`)

**Target file:** `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt`

Replace `lines 1082-1176` with:
```kotlin
    val currentTimesSec by rememberUpdatedState(timesSec)
    val currentViewport by rememberUpdatedState(viewport)
    val currentInteractionMode by rememberUpdatedState(interactionMode)
    val currentOnViewportChange by rememberUpdatedState(onViewportChange)
    val currentOnScrubIndexChange by rememberUpdatedState(onScrubIndexChange)
    val currentLeftPadPx by rememberUpdatedState(leftPadPx)
    val currentPlotWidthPx by rememberUpdatedState(plotWidthPx)

    val gestureModifier = Modifier
        .onSizeChanged { canvasWidthPx = it.width.toFloat() }
        .pointerInput(timesSec.size) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startX = down.position.x
                val startY = down.position.y
                var isMultiTouch = false
                var lockedHorizontal = false
                var lockedVertical = false
                var prevCentroidX = startX
                var prevSpan = 0f
                var prevMultiTouchCount = 0
                var lastObservedStateViewport = currentViewport
                var activeViewport = lastObservedStateViewport

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = event.changes.filter { it.pressed }

                    val observedViewport = currentViewport
                    if (observedViewport != lastObservedStateViewport) {
                        lastObservedStateViewport = observedViewport
                        activeViewport = observedViewport
                    }

                    if (pressed.isEmpty()) {
                        if (!isMultiTouch && !lockedHorizontal && !lockedVertical) {
                            val targetTime = TelemetryChartMath.mapXToTime(
                                xPx = startX,
                                viewport = activeViewport,
                                plotLeftPx = currentLeftPadPx,
                                plotWidthPx = currentPlotWidthPx,
                            )
                            currentOnScrubIndexChange(
                                TelemetryChartMath.findNearestSampleIndex(currentTimesSec, targetTime)
                            )
                        }
                        break
                    }

                    if (pressed.size >= 2) {
                        isMultiTouch = true
                        val p0 = pressed[0].position
                        val p1 = pressed[1].position
                        val centroidX = (p0.x + p1.x) * 0.5f
                        val span = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()

                        if (prevMultiTouchCount == pressed.size && prevSpan > 1f && span > 1f) {
                            val updated = TelemetryChartMath.pinchAndPanViewport(
                                viewport = activeViewport,
                                prevCentroidX = prevCentroidX,
                                currCentroidX = centroidX,
                                prevSpan = prevSpan,
                                currSpan = span,
                                plotLeftPx = currentLeftPadPx,
                                plotWidthPx = currentPlotWidthPx,
                            )
                            activeViewport = updated
                            currentOnViewportChange(updated)
                        }
                        prevCentroidX = centroidX
                        prevSpan = span
                        prevMultiTouchCount = pressed.size
                        pressed.forEach { if (it.positionChanged()) it.consume() }
                    } else {
                        prevMultiTouchCount = pressed.size
                        prevSpan = 0f
                        if (!isMultiTouch) {
                            val curr = pressed.first()
                            val totalDx = curr.position.x - startX
                            val totalDy = curr.position.y - startY

                            if (!lockedHorizontal && !lockedVertical) {
                                if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                    if (abs(totalDx) >= abs(totalDy)) {
                                        lockedHorizontal = true
                                    } else {
                                        lockedVertical = true
                                    }
                                }
                            }

                            if (lockedVertical) {
                                break
                            }

                            if (lockedHorizontal) {
                                val stepDx = curr.position.x - prevCentroidX
                                if (currentInteractionMode == ChartInteractionMode.PAN && activeViewport.isZoomed) {
                                    val panned = TelemetryChartMath.panViewport(
                                        viewport = activeViewport,
                                        deltaXFraction = (stepDx / currentPlotWidthPx).toDouble(),
                                    )
                                    activeViewport = panned
                                    currentOnViewportChange(panned)
                                } else {
                                    val targetTime = TelemetryChartMath.mapXToTime(
                                        xPx = curr.position.x,
                                        viewport = activeViewport,
                                        plotLeftPx = currentLeftPadPx,
                                        plotWidthPx = currentPlotWidthPx,
                                    )
                                    currentOnScrubIndexChange(
                                        TelemetryChartMath.findNearestSampleIndex(currentTimesSec, targetTime)
                                    )
                                }
                                if (curr.positionChanged()) curr.consume()
                            }
                            prevCentroidX = curr.position.x
                        }
                    }
                }
            }
        }
```

### Patch 3: `TelemetryChartsMathTest.kt` — Unit Tests for Non-Monotonic `computeTimeDomain` & Continuous Multi-Frame Pinch/Pan

**Target file:** `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/ui/charts/TelemetryChartsMathTest.kt`

Add the following two `@Test` functions inside `TelemetryChartsMathTest` (before the closing `}` at line `298`):
```kotlin
    @Test
    fun timeDomain_handlesNonMonotonicAndNonFiniteArrays() {
        val nonMonotonic = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.0, 0.5, 0.2))
        assertFalse(nonMonotonic.isSinglePoint)
        assertEquals(0.0, nonMonotonic.minSec, 1e-9)
        assertEquals(0.5, nonMonotonic.maxSec, 1e-9)
        assertEquals(0.5, nonMonotonic.actualDurationSec, 1e-9)

        val nonZeroMin = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.4, 0.1, 0.9, 0.3))
        assertEquals(0.1, nonZeroMin.minSec, 1e-9)
        assertEquals(0.9, nonZeroMin.maxSec, 1e-9)
        assertEquals(0.8, nonZeroMin.actualDurationSec, 1e-9)

        val backwardSamples = listOf(
            makeSample(timestampMs = 1000L),
            makeSample(timestampMs = 1500L),
            makeSample(timestampMs = 1200L),
        )
        val elapsed = TelemetryChartMath.computeElapsedTimesSec(backwardSamples, sampleRateHz = 0)
        val elapsedDomain = TelemetryChartMath.computeTimeDomain(elapsed)
        assertEquals(0.0, elapsedDomain.minSec, 1e-9)
        assertEquals(0.5, elapsedDomain.maxSec, 1e-9)
        assertEquals(0.5, elapsedDomain.actualDurationSec, 1e-9)

        val mixedNonFinite = TelemetryChartMath.computeTimeDomain(
            doubleArrayOf(Double.NaN, 1.2, Double.POSITIVE_INFINITY, 3.7, Double.NEGATIVE_INFINITY)
        )
        assertEquals(1.2, mixedNonFinite.minSec, 1e-9)
        assertEquals(3.7, mixedNonFinite.maxSec, 1e-9)
        assertEquals(2.5, mixedNonFinite.actualDurationSec, 1e-9)

        val allNonFinite = TelemetryChartMath.computeTimeDomain(
            doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY)
        )
        assertFalse(allNonFinite.isSinglePoint)
        assertEquals(-0.5, allNonFinite.minSec, 1e-9)
        assertEquals(0.5, allNonFinite.maxSec, 1e-9)
        assertEquals(0.0, allNonFinite.actualDurationSec, 1e-9)
    }

    @Test
    fun continuousMultiFramePinchAndPan_accumulatesAcrossFramesWithoutReset() {
        val domain = TimeDomain(0.0, 20.0, 20.0, isSinglePoint = false)
        val plotLeftPx = 50f
        val plotWidthPx = 1000f

        // 1. Multi-frame stationary pinch-zoom preserves focus time across all frames
        var vp = TelemetryChartMath.fullViewport(domain)
        val focusCentroidX = plotLeftPx + 0.4f * plotWidthPx // 40% across plot -> t = 8.0 s
        var prevSpan = 100f
        for (frame in 1..4) {
            val currSpan = prevSpan * 1.2f
            val next = TelemetryChartMath.pinchAndPanViewport(
                viewport = vp,
                prevCentroidX = focusCentroidX,
                currCentroidX = focusCentroidX,
                prevSpan = prevSpan,
                currSpan = currSpan,
                plotLeftPx = plotLeftPx,
                plotWidthPx = plotWidthPx,
            )
            assertTrue("Frame $frame must continue zooming in", next.visibleSpanSec < vp.visibleSpanSec)
            assertTrue(next.isZoomed)
            val focusTime = next.startSec + 0.4 * next.visibleSpanSec
            assertEquals(8.0, focusTime, 1e-5)
            vp = next
            prevSpan = currSpan
        }
        assertEquals(20.0 / Math.pow(1.2, 4.0), vp.visibleSpanSec, 1e-5)

        // 2. Multi-frame combined pinch + centroid pan shifts and zooms continuously
        var pinchPanVp = TelemetryChartMath.fullViewport(domain)
        var centroidX = 450f
        var span = 120f
        for (frame in 1..5) {
            val nextCentroidX = centroidX + 20f
            val nextSpan = span * 1.15f
            val next = TelemetryChartMath.pinchAndPanViewport(
                viewport = pinchPanVp,
                prevCentroidX = centroidX,
                currCentroidX = nextCentroidX,
                prevSpan = span,
                currSpan = nextSpan,
                plotLeftPx = plotLeftPx,
                plotWidthPx = plotWidthPx,
            )
            assertTrue(next.visibleSpanSec < pinchPanVp.visibleSpanSec)
            assertTrue(next.startSec >= domain.minSec - 1e-9 && next.endSec <= domain.maxSec + 1e-9)
            pinchPanVp = next
            centroidX = nextCentroidX
            span = nextSpan
        }
        assertEquals(20.0 / Math.pow(1.15, 5.0), pinchPanVp.visibleSpanSec, 1e-5)

        // 3. Multi-frame single-finger pan accumulates smoothly and clamps at domain edges
        var panVp = PlotViewport(startSec = 5.0, endSec = 10.0, domainMinSec = 0.0, domainMaxSec = 20.0)
        for (frame in 1..4) {
            val next = TelemetryChartMath.panViewport(panVp, deltaXFraction = 0.1) // drag right -> -0.5 s/frame
            assertEquals(5.0 - frame * 0.5, next.startSec, 1e-9)
            assertEquals(5.0, next.visibleSpanSec, 1e-9)
            panVp = next
        }
        assertEquals(3.0, panVp.startSec, 1e-9)
        assertEquals(8.0, panVp.endSec, 1e-9)

        repeat(20) {
            panVp = TelemetryChartMath.panViewport(panVp, deltaXFraction = -0.2)
        }
        assertEquals(15.0, panVp.startSec, 1e-9)
        assertEquals(20.0, panVp.endSec, 1e-9)
    }
```

---

## 5. Verification Method

After the Iteration 2 Worker applies Patches 1–3:

1. **Static Inspection of `TelemetryCharts.kt`**:
   - Confirm `rememberUpdatedState` is imported and used for `timesSec`, `viewport`, `interactionMode`, `onViewportChange`, `onScrubIndexChange`, `leftPadPx`, and `plotWidthPx`.
   - Confirm `.pointerInput(timesSec.size)` does **not** key on `viewport`, `interactionMode`, callbacks, `leftPadPx`, or `plotWidthPx`, and resets `prevMultiTouchCount` / `prevSpan` when `pressed.size < 2` or `pressed.size != prevMultiTouchCount`.
   - Confirm `computeTimeDomain` scans all finite entries in `timesSec` for `minT` and `maxT`.
2. **Build, Unit Tests & Firmware Integrity Commands**:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
   ```
   - Expected: `BUILD SUCCESSFUL` with exit code `0`; `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest.xml` reports `12` tests (`0` failures, `0` errors, `0` skipped; `89` total tests across all suites); `.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
3. **Invalidation Conditions**:
   - Any non-zero Gradle exit code or any unit test failure/skip.
   - `viewport`, `interactionMode`, `leftPadPx`, `plotWidthPx`, or callback references remaining in `.pointerInput(...)` keys.
   - `computeTimeDomain(doubleArrayOf(0.0, 0.5, 0.2))` returning `maxSec != 0.5`.
   - Any modification to `esp32_pico_imu_telemetry.ino`.
