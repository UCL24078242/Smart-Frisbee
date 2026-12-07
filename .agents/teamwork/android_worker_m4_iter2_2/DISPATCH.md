# Dispatch Log

## 2026-11-23T09:52:57Z
You are `android_worker_m4_iter2_2` (`teamwork_worker`, replacing `android_worker_m4_iter2_1` which hit a transient API quota limit prior to making edits), applying the **Milestone M4 Iteration 2 Remediation** fixes across `TelemetryCharts.kt`, `FlightDetailScreen.kt`, `HomeFormatters.kt`, `MainViewModel.kt`, `AppNavigation.kt`, and M4 unit tests.

### Required Combined Fixes
1. `TelemetryCharts.kt` & `FlightDetailScreen.kt` (combining `iter2_1` + `iter2_3`):
   - `FlightDetailScreen.kt`: wrap `TelemetryChartCard(...)` in `key(flight.meta.id) { ... }` (not `selectedTab`).
   - `TelemetryChartCard` (`TelemetryCharts.kt`): keep `timesSec = remember(samples, sampleRateHz)` and `domain = remember(timesSec)`, key `viewport`, `interactionMode`, `scrubbedIndex` on `timesSec`, pass functional `onTransformViewport`.
   - `TelemetryCanvas`: key `.pointerInput(samples)` ONLY on `samples`, read `timesSec`, `viewport`, `interactionMode`, `leftPadPx`, `plotWidthPx`, `onTransformViewport`, `onScrubIndexChange` via `rememberUpdatedState`, maintain `lastObservedStateViewport`/`activeViewport` + `onTransformViewport`, reset `prevMultiTouchCount`/`prevSpan` when `pressed.size < 2 || pressed.size != prevMultiTouchCount` using `TelemetryChartMath.pinchAndPanViewport(...)`.
   - `TelemetryChartMath.computeTimeDomain(timesSec)`: scan all finite entries for `minT` and `maxT`.
2. `HomeFormatters.kt`, `MainViewModel.kt`, `AppNavigation.kt` (per `iter2_2` blueprint).
3. Unit tests in `TelemetryChartsMathTest.kt`, `HomeFormattersTest.kt`, `MainViewModelTest.kt`.
4. Verification: `assembleDebug testDebugUnitTest lintDebug` (with `flock`), `90` tests passing, `lintDebug` `0` errors, `.ino` SHA-256 unchanged.
