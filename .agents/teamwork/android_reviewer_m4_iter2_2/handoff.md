# Review & Challenge Report — `android_reviewer_m4_iter2_2` (Milestone M4 Iteration 2)

**Handoff Type:** Hard (Review complete)
**Verdict:** **APPROVE**

---

## 1. Observation

1. **Build, Unit Test, and Firmware Checksum Verification**:
   - Executed serialized Gradle build & test command with `--rerun-tasks`:
     - `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain`
     - Exited `0` (`BUILD SUCCESSFUL in 51s`, `43 actionable tasks: 43 executed`).
   - Parsed JUnit XML outputs across all 11 test suites in `app/build/test-results/testDebugUnitTest/TEST-*.xml`:
     - `TOTAL: tests=90, failures=0, errors=0, skipped=0`
     - `com.smartfrisbee.telemetry.ui.charts.TelemetryChartsMathTest`: `tests=12, failures=0, errors=0, skipped=0`
     - `com.smartfrisbee.telemetry.ui.HomeFormattersTest`: `tests=8, failures=0, errors=0, skipped=0`
     - `com.smartfrisbee.telemetry.ui.MainViewModelTest`: `tests=7, failures=0, errors=0, skipped=0`
   - Verified `esp32_pico_imu_telemetry.ino` SHA-256 via `sha256sum`:
     - Observed: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (matches baseline verbatim).

2. **`TelemetryCharts.kt` Remediation Verification**:
   - **`.pointerInput` keying (`TelemetryCharts.kt:1129`)**: Confirmed `.pointerInput(samples)` keys **only** on `samples` (does not key on `viewport`, `interactionMode`, `timesSec`, `leftPadPx`, `plotWidthPx`, or callbacks).
   - **`rememberUpdatedState` usage (`TelemetryCharts.kt:1119-1125`)**: Confirmed `rememberUpdatedState` wraps all 7 dynamic inputs:
     - `currentTimesSec by rememberUpdatedState(timesSec)` (`line 1119`)
     - `currentViewport by rememberUpdatedState(viewport)` (`line 1120`)
     - `currentInteractionMode by rememberUpdatedState(interactionMode)` (`line 1121`)
     - `currentLeftPadPx by rememberUpdatedState(leftPadPx)` (`line 1122`)
     - `currentPlotWidthPx by rememberUpdatedState(plotWidthPx)` (`line 1123`)
     - `currentOnTransformViewport by rememberUpdatedState(onTransformViewport)` (`line 1124`)
     - `currentOnScrubIndexChange by rememberUpdatedState(onScrubIndexChange)` (`line 1125`)
   - **Atomic multi-event viewport updates & finger-count transition guards (`TelemetryCharts.kt:1140-1243`)**:
     - `lastObservedStateViewport` / `activeViewport` initialized from `currentViewport` (`lines 1141-1142`) and resynced only when `observedViewport != lastObservedStateViewport` (`lines 1148-1152`).
     - Multi-touch pinch/pan (`lines 1176-1190`) and single-finger pan (`lines 1220-1227`) invoke `currentOnTransformViewport { current -> ... }`, which mutates live `MutableState` `viewport` in `TelemetryChartCard` (`line 937`: `onTransformViewport = { transform -> viewport = transform(viewport) }`) and updates `activeViewport`.
     - Multi-touch transform is gated on `prevMultiTouchCount == pressed.size && prevSpan > 1f && span > 1f` (`line 1176`), and `pressed.size < 2` resets `prevMultiTouchCount = pressed.size` and `prevSpan = 0f` (`lines 1196-1197`) while guarding single-finger actions behind `if (!isMultiTouch)` (`line 1198`).
   - **`TelemetryChartCard` state keying (`TelemetryCharts.kt:667-685`)**:
     - `timesSec` keyed on `(samples, sampleRateHz)`; `domain` keyed on `timesSec`; `viewport`, `interactionMode`, and `scrubbedIndex` all keyed on `timesSec`.
   - **`pinchAndPanViewport` (`TelemetryCharts.kt:242-265`)**:
     - Guards `prevSpan <= 1f || currSpan <= 1f || plotWidthPx <= 0f` and non-finite inputs, computes `panDx`, `zoomFactor`, and clamped `focusFrac`, then composes `panViewport` + `zoomViewport`.
   - **`computeTimeDomain` (`TelemetryCharts.kt:176-199`)**:
     - Scans all finite entries in `timesSec` (`lines 183-190`) for `minT` and `maxT`, handling empty, single-point, all-non-finite, zero-span, and non-monotonic arrays.

3. **`FlightDetailScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`, and Navigation/ViewModel Compliance**:
   - `FlightDetailScreen.kt:383-391`: `key(flight.meta.id)` wraps `TelemetryChartCard(...)` (not keyed on `selectedTab`), preserving zoom/pan/scrub state across tab switches while resetting when switching flights.
   - `FlightDetailScreen.kt:144-216, 294-391`: `< Flights` back action, `Flight #XX (duration)` title (`Locale.US`), `[CSV]` Share/Downloads menu, summary cards (`Peak Speed`, `Peak Spin`, `Max Roll/Pitch`, handover badge), and 4 tabs (`Orientation`, `Speed`, `Spin`, `Accel`) remain intact.
   - `MainViewModel.kt:212-235, 387-394` & `AppNavigation.kt:96-97, 161-162, 174-175, 183-189`: Iter 1 Minor Finding 3 (delete feedback bleeding into `FlightDetailScreen` snackbar) is also resolved via separate `flightActionMessage`/`flightActionError` fields and feedback clearing on navigation to `FLIGHT_DETAIL`.
   - `FlightsScreen.kt:132-297` & `ExportScreen.kt:96-323`: Card list, delete confirmation dialog, `[CSV]` actions, filename preview (`CsvFormatter.defaultFileName`), `CsvFormatter.CSV_HEADER` matching `python_telemetry_logger.py:76-81` (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`), and feedback banners remain fully compliant.

4. **`TelemetryChartsMathTest.kt` (`12` tests)**:
   - Lines `61-410`: All `12` tests exercise real production logic (`TelemetryChartMath` and `FlightDetailFormatter`), including the 2 new Iter 2 tests `timeDomain_handlesNonMonotonicAndNonFiniteArrays` (`lines 300-337`) and `continuousMultiFramePinchAndPan_accumulatesAcrossFramesWithoutReset` (`lines 340-409`). No integrity violations, hardcoded outputs, or dummy facades detected.

---

## 2. Logic Chain

1. **Resolution of Iter 1 Finding 1 (`TelemetryCharts.kt` `pointerInput` gesture cancellation)**:
   - Keying `.pointerInput(samples)` solely on `samples` ensures neither `viewport` updates during pinch/pan nor `interactionMode` transitions (`PAN -> SCRUB` via `LaunchedEffect(viewport.isZoomed)` when zooming back out to 1.0x) cancel `awaitEachGesture`.
   - Reading dynamic values via `rememberUpdatedState` keeps `timesSec`, `viewport`, `interactionMode`, `leftPadPx`, `plotWidthPx`, `onTransformViewport`, and `onScrubIndexChange` current across recompositions.
   - Executing transforms via functional `currentOnTransformViewport { current -> ... }` ensures multiple batched pointer events within a single Compose frame transform the live `MutableState` `viewport` sequentially without losing intermediate deltas, while `lastObservedStateViewport`/`activeViewport` tracking prevents stale `rememberUpdatedState(viewport)` snapshots from overwriting `activeViewport` before recomposition completes, yet immediately picks up external `viewport` changes (e.g., `+`, `-`, `Reset`).
   - Gating `pinchAndPanViewport` on `prevMultiTouchCount == pressed.size && prevSpan > 1f && span > 1f`, resetting `prevSpan = 0f` and `prevMultiTouchCount = pressed.size` on `pressed.size < 2`, and guarding single-finger drag/tap on `!isMultiTouch` prevents coordinate/span jumps across `1 -> 2`, `2 -> 3`, `2 -> 1 -> 2`, and `2 -> 0` pointer transitions.
2. **Resolution of Iter 1 Finding 2 & Finding 3 + Tab-Switch Stability**:
   - `computeTimeDomain` scans every finite element in `timesSec`, eliminating intermediate peak clipping on non-monotonic `sampleRateHz == 0` inputs (verified by `timeDomain_handlesNonMonotonicAndNonFiniteArrays`).
   - `key(flight.meta.id)` around `TelemetryChartCard` (without `selectedTab`) preserves chart viewport/scrub/mode across tab switches while resetting per flight.
   - `flightActionMessage`/`flightActionError` separation + navigation feedback clearing eliminates delete-to-detail snackbar bleed.
3. **Full Verification Gate**:
   - Clean `--rerun-tasks` build/test (`90/90` tests passing, `12/12` in `TelemetryChartsMathTest`) and matching `.ino` SHA-256 confirm no regressions or scope violations.

---

## 3. Review & Adversarial Challenge Summary

### Review Summary
**Verdict:** **APPROVE**
**Overall Risk Assessment:** **LOW** (Iter 1 Major and Minor findings resolved cleanly; math, gesture state machine, spec conformance, and tests are solid)

### Verified Claims (from `android_worker_m4_iter2_2/handoff.md`)
- `.pointerInput(samples)` keys only on `samples` with `rememberUpdatedState` for all 7 dynamic inputs → verified at `TelemetryCharts.kt:1119-1129` → **PASS**.
- `lastObservedStateViewport`/`activeViewport` + `currentOnTransformViewport` prevent stale multi-event `viewport` overwrites and `prevMultiTouchCount`/`prevSpan` handle `1->2`, `2->3`, `2->1->2` cleanly → verified by static trace of `TelemetryCharts.kt:937, 1140-1243` and `TelemetryChartsMathTest.kt:340-409` → **PASS**.
- `key(flight.meta.id)` wraps `TelemetryChartCard` (not keyed on `selectedTab`) and `viewport`/`interactionMode`/`scrubbedIndex` key on `timesSec` → verified at `FlightDetailScreen.kt:383-391` and `TelemetryCharts.kt:673-679` → **PASS**.
- `computeTimeDomain` scans all finite entries in `timesSec` for `minT`/`maxT` → verified at `TelemetryCharts.kt:176-199` → **PASS**.
- `assembleDebug` & `testDebugUnitTest --rerun-tasks` pass cleanly (`90` total tests, `12` in `TelemetryChartsMathTest`, `0` failures/errors/skipped) → verified via Gradle execution + JUnit XML parsing → **PASS**.
- `esp32_pico_imu_telemetry.ino` SHA-256 == `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` → verified via `sha256sum` → **PASS**.

### Adversarial Stress-Test Scenarios Checked
- **Rapid batched multi-touch events before recomposition**: `currentOnTransformViewport` transforms live `MutableState` `viewport` directly; `observedViewport == lastObservedStateViewport` avoids clobbering `activeViewport` with pre-recomposition snapshot → **PASS**.
- **External `viewport` reset (`+` / `-` / `Reset` buttons) between gestures or recompositions**: `observedViewport != lastObservedStateViewport` resyncs `activeViewport` immediately → **PASS**.
- **`1 -> 2 -> 3 -> 2 -> 1 -> 2 -> 0` finger count transitions**: `prevMultiTouchCount == pressed.size` skips single transition frames without jumps; `prevSpan = 0f` on `< 2` pointers resets span cleanly; `isMultiTouch` suppresses post-pinch single-finger scrub/pan → **PASS**.
- **Pinch-zoom back to `1.0x` triggering `LaunchedEffect(viewport.isZoomed)` (`PAN -> SCRUB`)**: `interactionMode` is not a `pointerInput` key, so active gesture is not cancelled → **PASS**.
- **Non-monotonic `sampleRateHz == 0` timestamps & non-finite values**: `computeTimeDomain` scans all finite elements; `visibleIndexRange` and `findNearestSampleIndex` fall back safely when `isMonotonicNonDecreasing` is false → **PASS**.

### Coverage Gaps / Unverified Items
- Physical Android device / emulator Compose runtime rendering, multi-touch `MotionEvent` dispatch, `MediaStore.Downloads` write, and `ACTION_CHOOSER` Share Sheet intent execution were not run in this headless Linux JVM environment.

---

## 4. Caveats

- All Gradle builds and JVM unit tests ran on Linux host with `unitTests.isReturnDefaultValues = true` (`assembleDebug testDebugUnitTest --rerun-tasks`); no Android device/emulator was attached for `connectedAndroidTest`.
- `lintDebug` was not re-run in this review pass (previously reported `0 errors, 8 warnings` by worker; review scope specified `assembleDebug testDebugUnitTest --rerun-tasks`).

---

## 5. Conclusion

All M4 Iteration 2 requirements and Iter 1 `REQUEST_CHANGES` remediation items in `TelemetryCharts.kt`, `FlightDetailScreen.kt`, `TelemetryChartsMathTest.kt`, `FlightsScreen.kt`, and `ExportScreen.kt` are verified complete, spec-compliant, and free of regressions (`assembleDebug` + `90/90` unit tests passing with `--rerun-tasks`, `12/12` in `TelemetryChartsMathTest`, `.ino` SHA-256 unchanged). **Verdict: APPROVE.**

---

## 6. Verification Method

Re-run the serialized Gradle clean-rerun build/test and `.ino` checksum verification:

```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --rerun-tasks --no-daemon --console=plain
sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
```

- **Files to inspect**:
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt` (lines `176-265`, `667-685`, `937`, `1119-1246`)
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt` (lines `383-391`)
  - `Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/ui/charts/TelemetryChartsMathTest.kt` (lines `15-410`)
- **Invalidation conditions**: Non-zero Gradle exit code, total tests `< 90` or `TelemetryChartsMathTest` `< 12` or any failure/skip, `.pointerInput` keyed on anything other than `samples`, or `.ino` SHA-256 != `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
