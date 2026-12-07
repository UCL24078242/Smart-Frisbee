# Review & Challenge Report — `android_reviewer_m4_2` (Milestone M4 Part 2)

**Handoff Type:** Hard (Review complete)
**Verdict:** **REQUEST_CHANGES**

---

## 1. Observation

1. **Build, Unit Test, and Firmware Checksum Verification**:
   - Ran serialized Gradle build & tests:
     - `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --no-daemon --console=plain` exited `0` (`BUILD SUCCESSFUL in 11s`).
     - `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain` exited `0` (`BUILD SUCCESSFUL in 48s`, `24 actionable tasks: 24 executed`).
   - Parsed JUnit XML outputs under `app/build/test-results/testDebugUnitTest/TEST-*.xml`:
     - `TOTAL: tests=87, failures=0, errors=0, skipped=0`
     - `TelemetryChartsMathTest`: `tests=10, failures=0, errors=0, skipped=0`
     - `MainViewModelTest`: `tests=7, failures=0, errors=0, skipped=0`
     - `HomeFormattersTest`: `tests=7, failures=0, errors=0, skipped=0`
   - Verified `esp32_pico_imu_telemetry.ino` SHA-256 via `sha256sum`:
     - Observed: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (matches baseline).

2. **Screen 2 (`FlightDetailScreen.kt` & `TelemetryCharts.kt`)**:
   - `FlightDetailScreen.kt:144-216`: TopAppBar displays `< Flights` back button, `FlightDetailFormatter.formatTopBarTitle` (`"Flight #04 (12.4 s)"` with `Locale.US`), and `[CSV]` `FilledTonalButton` opening a `DropdownMenu` with `"Share CSV (Share Sheet)"` and `"Save to Downloads"`.
   - `FlightDetailScreen.kt:294-360`: Summary card renders `"Flight #XX"`, `formatDurationAndSamples` (`"12.4 s  •  1,240 samples @ 100 Hz"`), `"Peak Speed:"` (`m/s` + `km/h`), `"Peak Spin:"` (`RPM` + `deg/s`), `"Max Roll/Pitch:"` (`±%.1f° / ±%.1f°`), and conditional `"Mag handover active on N samples"` badge.
   - `FlightDetailScreen.kt:363-388` & `TelemetryCharts.kt:80-95, 500-541`: 4 tabbed time-series plots (`Orientation`: Roll/Pitch/Yaw; `Speed`: Speed + optional `"Show vx / vy / vz"` `FilterChip`; `Spin`: defaults to `SpinPlotUnit.RPM` plotting `magSpinRpm` vs `gyroSpinDps / 6.0` with `deg/s | RPM` `SegmentedButton`; `Accel`: Accel X/Y/Z).
   - `TelemetryCharts.kt:307-425`: `decimateMinMax` uses `Long` bucket index arithmetic, preserves min/max in chronological `sampleIndex` order, skips non-finite values, and handles `maxBuckets <= 0` / empty ranges. `detectHandoverIntervalsWithFallback` handles `SampleFlags.BIT_MAG_HANDOVER` (`0x0002`), `BIT_ALT_HANDOVER` (`0x0040`), and `>= 3500.0 dps` heuristic (`GYRO_SAT_START_DPS = 3500.0f` in `esp32_pico_imu_telemetry.ino:169`). `detectStaticIntervals` handles `SampleFlags.BIT_ZUPT` (`0x0001`) and motion-gated static heuristic fallback.
   - `TelemetryCharts.kt:1057-1071`: Empty `samples` renders `"No samples recorded for this flight."` instead of drawing an empty canvas.
   - **Defect observed at `TelemetryCharts.kt:1084`**:
     ```kotlin
     .pointerInput(viewport, timesSec, interactionMode, leftPadPx, plotWidthPx) {
     ```
     Inside `awaitEachGesture`, `onViewportChange(zoomed)` (line 1126, multi-touch pinch/pan) and `onViewportChange(...)` (line 1153, `ChartInteractionMode.PAN` drag) mutate `viewport` in `TelemetryChartCard` (line 638).

3. **`FlightsScreen.kt` & `ExportScreen.kt`**:
   - `FlightsScreen.kt:132-297`: `LazyColumn` keyed by `meta.id` lists saved flights with `Flight #XX`, `yyyy-MM-dd HH:mm:ss` timestamp, `duration • samples @ rate`, `Peak Speed`, `Peak Spin`, `[CSV]` share button (`onShareCsvClick`), delete icon opening an `AlertDialog` confirmation (`Delete` / `Cancel`), and card tap opening Screen 2 (`onFlightClick`).
   - `ExportScreen.kt:96-323`: Lists flights with `RadioButton` selector, renders `CsvFormatter.defaultFileName(selectedMeta)` preview, displays `CsvFormatter.CSV_HEADER` (`"millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`, matching `python_telemetry_logger.py:76-81` verbatim), provides `[ Save to Downloads ]` and `[ Share CSV ]` actions, and renders `ExportFeedbackBanner` for both `lastExportResult` and `exportError`.

4. **`TelemetryChartsMathTest.kt`**:
   - 10 unit tests (`lines 61-298`) exercise real math and formatting functions (`computeElapsedTimesSec`, `computeTimeDomain`, `computeYAxisRange`, `decimateMinMax`, `detectHandoverIntervals`, `detectHandoverIntervalsWithFallback`, `detectStaticIntervals`, `zoomViewport`, `panViewport`, `findNearestSampleIndex`, `buildSeriesForTab`, `FlightDetailFormatter` under `Locale.FRANCE`). No integrity violations or hardcoded test facades detected.

---

## 2. Logic Chain

1. **Why `TelemetryCharts.kt:1084` breaks continuous pinch-to-zoom and drag-pan**:
   - In Jetpack Compose, `.pointerInput(key1, key2, ...)` restarts (cancels and re-invokes) the pointer-input coroutine whenever any key changes.
   - In `TelemetryCanvas`, `viewport` is passed as `key1` to `.pointerInput(viewport, ...)`.
   - During a pinch-to-zoom gesture (`pressed.size >= 2`, lines 1120-1127) or a drag-pan gesture (`interactionMode == ChartInteractionMode.PAN && viewport.isZoomed`, lines 1152-1159), the first pointer move that triggers `onViewportChange(...)` updates `viewport` in `TelemetryChartCard`.
   - Recomposition immediately changes `key1` (`viewport`), causing Compose to cancel the active `awaitEachGesture` loop and restart `awaitFirstDown()`.
   - Because the user's finger(s) are already down, `awaitFirstDown()` suspends until all pointers are lifted and a fresh down event occurs, dropping the rest of the pinch or pan gesture after a single step.
2. **All other reviewed dimensions pass**:
   - Empty/single-point/identical-timestamp/NaN/zero-span edge cases in `TelemetryChartMath` and `TelemetryCanvas` are guarded against division-by-zero and empty-collection crashes.
   - Spec compliance for Screen 2 summary cards, 4 tabbed plots, handover/static shading, `FlightsScreen`, `ExportScreen`, 15-column CSV header matching `python_telemetry_logger.py`, and `.ino` checksum preservation is confirmed.

---

## 3. Review & Adversarial Findings

### Review Summary
**Verdict:** `REQUEST_CHANGES`
**Overall Risk Assessment:** `MEDIUM` (high-visibility UX failure on continuous chart pan/pinch gestures; math, persistence, CSV schema, and state wiring are solid)

### Findings

#### [Major] Finding 1: `pointerInput` keyed on `viewport` cancels active pinch-zoom and drag-pan gestures mid-interaction
- **What:** `TelemetryCanvas` passes `viewport` as a key to `.pointerInput(viewport, timesSec, interactionMode, leftPadPx, plotWidthPx)` while invoking `onViewportChange(...)` inside `awaitEachGesture`.
- **Where:** `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt:1084` (invoking `onViewportChange` at lines `1126` and `1153`).
- **Why:** Updating `viewport` inside the gesture loop changes the `pointerInput` key on the next recomposition, cancelling the active `awaitEachGesture` coroutine after 1 movement frame and dropping the remainder of the pinch or pan gesture until the user lifts all fingers and touches down again. (Zoom `+`/`-` buttons still work, and scrubbing works because `scrubbedIndex` is not a `pointerInput` key.)
- **Suggestion:** Remove `viewport` (and optionally `interactionMode`) from the `.pointerInput(...)` key list and read `val currentViewport by rememberUpdatedState(viewport)`, `val currentOnViewportChange by rememberUpdatedState(onViewportChange)`, `val currentOnScrubIndexChange by rememberUpdatedState(onScrubIndexChange)`, and `val currentInteractionMode by rememberUpdatedState(interactionMode)` inside the gesture coroutine.

#### [Minor] Finding 2: `computeTimeDomain` uses `first()`/`last()` instead of min/max for non-monotonic timestamps with `sampleRateHz == 0`
- **What:** When `samples` has non-monotonic `timestampMs` and `sampleRateHz == 0`, `computeElapsedTimesSec` produces non-monotonic `timesSec`, and `computeTimeDomain` (`TelemetryCharts.kt:182-183`) sets `minT = timesSec.first()` and `maxT = timesSec.last().coerceAtLeast(minT)`, which can exclude intermediate samples exceeding `timesSec.last()`.
- **Where:** `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt:182-183`.
- **Why:** If a test or corrupted flight supplies `sampleRateHz = 0` and timestamps `[1000, 1500, 1200]`, the peak at `t = 0.5 s` is clipped outside `[0.0, 0.2]`.
- **Suggestion:** Compute `minT` and `maxT` over all finite entries of `timesSec` (using `timesSec.min()`/`max()` when non-monotonic, keeping `O(1)` fast path when monotonic or simply scanning once).

#### [Minor] Finding 3: Deleting a flight on `FlightsScreen` sets `exportStatusMessage` shared with `FlightDetailScreen`'s Snackbar
- **What:** `MainViewModel.deleteFlight` (`MainViewModel.kt:215`) sets `exportStatusMessage = "Deleted flight"`. If the user does not dismiss that banner before tapping another flight, `FlightDetailScreen` (`FlightDetailScreen.kt:134-139`) immediately displays a `"Deleted flight"` snackbar.
- **Where:** `FlightDetailScreen.kt:134-139` / `MainViewModel.kt:215`.
- **Why:** Minor cross-screen feedback bleed from sharing `exportStatusMessage` across delete and export flows.
- **Suggestion:** Clear `exportStatusMessage` on navigation to `FlightDetailScreen` (or separate delete/flight-list feedback from CSV export feedback), optional polish.

### Verified Claims (from `android_worker_m4_1/handoff.md`)
- `assembleDebug` & `testDebugUnitTest` pass cleanly → verified via serialized Gradle build & `--rerun-tasks` test execution → **PASS** (`87` tests, `0` failures, `0` errors, `0` skipped; `10` in `TelemetryChartsMathTest`).
- `esp32_pico_imu_telemetry.ino` untouched (`c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`) → verified via `sha256sum` → **PASS**.
- 15-column CSV header in `ExportScreen` matches `python_telemetry_logger.py` → verified by inspection of `ExportScreen.kt:190`, `CsvFormatter.kt:15`, and `python_telemetry_logger.py:76-81` → **PASS**.
- Screen 2 summary cards, 4 tabs, `[CSV]` menu, `FlightsScreen` cards/delete dialog, `ExportScreen` controls → verified by code inspection → **PASS**.
- Continuous pinch-to-zoom & drag-pan gestures in `TelemetryCanvas` → verified by static Compose `pointerInput` key inspection → **FAIL (Finding 1)**.

### Coverage Gaps / Unverified Items
- Physical Android device / emulator UI rendering, touch/pinch gestures, `MediaStore.Downloads` write, and `ACTION_CHOOSER` Share Sheet invocation were not executed on an Android runtime (JVM unit tests + static code inspection only).

---

## 4. Caveats

- All Gradle builds and JVM unit tests ran on Linux host with `unitTests.isReturnDefaultValues = true` (`assembleDebug` + `testDebugUnitTest`); Compose UI instrumented tests (`connectedAndroidTest`) were not run because no emulator/device was attached.
- `lintDebug` was not re-run in this review pass (scoped to `assembleDebug testDebugUnitTest`).

---

## 5. Conclusion

Milestone M4 Part 2 demonstrates strong math/edge-case discipline (`TelemetryChartMath`), clean formatting under non-US locales, accurate `ANDROID_BLE_APP_SPEC.md` and `python_telemetry_logger.py` conformance across `FlightDetailScreen`, `FlightsScreen`, and `ExportScreen`, and 87/87 passing JVM unit tests with an unmodified `.ino` firmware file. However, **Verdict is `REQUEST_CHANGES`** due to **Finding 1** (`TelemetryCharts.kt:1084`), where keying `.pointerInput(viewport, ...)` on `viewport` cancels `awaitEachGesture` after the first `onViewportChange` frame, breaking continuous pinch-to-zoom and drag-pan gestures.

---

## 6. Verification Method

After fixing Finding 1 (removing `viewport` from `.pointerInput(...)` keys and using `rememberUpdatedState`):

1. Inspect `TelemetryCharts.kt` around line `1084` to confirm `pointerInput` does not key on `viewport` and uses `rememberUpdatedState` for `viewport`, `interactionMode`, `onViewportChange`, and `onScrubIndexChange`.
2. Re-run serialized Gradle build, unit tests, and `.ino` checksum check:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --no-daemon --console=plain
   sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
   ```
3. **Invalidation conditions**: Any non-zero Gradle exit code, any unit test failure/skip, `.ino` SHA-256 != `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`, or `viewport` remaining a `pointerInput` key in `TelemetryCanvas`.
