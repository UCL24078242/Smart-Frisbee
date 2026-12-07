# TelemetryCanvas Gesture & State Lifecycle Audit — `android_explorer_m4_iter2_3` (M4 Iteration 2)

**Handoff Type:** Hard (Investigation complete, read-only)  
**Core Summary:** Removing `viewport` alone from `.pointerInput(...)` in `TelemetryCanvas` is insufficient: keeping `interactionMode` as a key still cancels a pinch-out gesture when `LaunchedEffect(viewport.isZoomed)` flips `PAN -> SCRUB`, keeping `timesSec` (`DoubleArray`, reference equality) as a key is fragile against any recomputation of `timesSec`, and keying `viewport` on `remember(domain)` fails to reset zoom if two flights share the same `TimeDomain` during an in-place flight swap. Key `.pointerInput(samples, sampleRateHz)` with `rememberUpdatedState` for `timesSec`/`interactionMode`/`leftPadPx`/`plotWidthPx`/`onScrubIndexChange` plus a functional viewport transform callback (and `key(flight.meta.id)` around `TelemetryChartCard`), while keying `viewport`, `interactionMode`, and `scrubbedIndex` on `timesSec` (derived from `remember(samples, sampleRateHz)`).

---

## 1. Observation

1. **Tab Switching & Flight Lifecycle in `FlightDetailScreen.kt` and `AppNavigation.kt`**:
   - `FlightDetailScreen.kt:129-130`: `selectedTab` (`TelemetryPlotTab.ORIENTATION`) and `spinUnit` (`SpinPlotUnit.RPM`) are `remember { mutableStateOf(...) }` at screen scope.
   - `FlightDetailScreen.kt:363-388`: `PrimaryTabRow` updates `selectedTab` and passes `tab = selectedTab` into `TelemetryChartCard(...)` **without** `key(selectedTab)` and **without** `key(flight.meta.id)`:
     ```kotlin
     TelemetryChartCard(
         tab = selectedTab,
         samples = flight.samples,
         sampleRateHz = flight.meta.sampleRateHz,
         spinUnit = spinUnit,
         onSpinUnitChange = { spinUnit = it },
     )
     ```
   - `AppNavigation.kt:200-237`: `composable(route = AppRoutes.FLIGHT_DETAIL, ...)` passes `flight = uiState.selectedFlight` to `FlightDetailScreen`.
   - `MainViewModel.kt:160-189`: `selectFlight(id)` sets `selectedFlight = if (it.selectedFlight?.meta?.id == id) it.selectedFlight else null` and `isSelectedFlightLoading = true` before asynchronously loading the new flight. In `FlightDetailScreen.kt:219-280`, `when { isLoading -> ...; else -> ... TelemetryChartCard(...) }` tears down `TelemetryChartCard` whenever `isLoading == true`. However, if `flight` ever changes directly from one non-null `SavedFlight` to another without `isLoading = true` (e.g., cached load, preview, or test), `TelemetryChartCard` stays in composition.

2. **`remember` Keys in `TelemetryChartCard` (`TelemetryCharts.kt:631-667`)**:
   - `TelemetryCharts.kt:631`: `var includeVelocityComponents by remember { mutableStateOf(true) }`
   - `TelemetryCharts.kt:632-634`:
     ```kotlin
     val timesSec = remember(samples, sampleRateHz) {
         TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz)
     }
     ```
   - `TelemetryCharts.kt:635-637`:
     ```kotlin
     val domain = remember(timesSec) {
         TelemetryChartMath.computeTimeDomain(timesSec)
     }
     ```
   - `TelemetryCharts.kt:638-640`:
     ```kotlin
     var viewport by remember(domain) {
         mutableStateOf(TelemetryChartMath.fullViewport(domain))
     }
     ```
   - `TelemetryCharts.kt:641`: `var interactionMode by remember { mutableStateOf(ChartInteractionMode.SCRUB) }`
   - `TelemetryCharts.kt:642`: `var scrubbedIndex by remember(samples) { mutableStateOf<Int?>(null) }`
   - `TelemetryCharts.kt:644-648`:
     ```kotlin
     LaunchedEffect(viewport.isZoomed) {
         if (!viewport.isZoomed && interactionMode == ChartInteractionMode.PAN) {
             interactionMode = ChartInteractionMode.SCRUB
         }
     }
     ```
   - `TelemetryCharts.kt:118`: `TimeDomain` is a `data class` (`minSec`, `maxSec`, `actualDurationSec`, `isSinglePoint`) using structural `equals()`, whereas `timesSec` is a `DoubleArray` using JVM reference identity (`Any.equals`).

3. **`pointerInput` Keys and Gesture State in `TelemetryCanvas` (`TelemetryCharts.kt:1031-1176`)**:
   - `TelemetryCharts.kt:1057-1071`: Empty `samples` returns early with a static `Box`, leaving the canvas/gesture modifier unmounted.
   - `TelemetryCharts.kt:1073-1074`: `var canvasWidthPx by remember { mutableFloatStateOf(0f) }` and `val plotWidthPx = (canvasWidthPx - leftPadPx - rightPadPx).coerceAtLeast(1f)`.
   - `TelemetryCharts.kt:1082-1084`:
     ```kotlin
     val gestureModifier = Modifier
         .onSizeChanged { canvasWidthPx = it.width.toFloat() }
         .pointerInput(viewport, timesSec, interactionMode, leftPadPx, plotWidthPx) {
     ```
   - Inside `awaitEachGesture` (`TelemetryCharts.kt:1086-1175`):
     - `pressed.isEmpty()` (lines 1100-1111): reads `viewport`, `leftPadPx`, `plotWidthPx`, `timesSec`; invokes `onScrubIndexChange(...)`.
     - `pressed.size >= 2` (lines 1113-1130): reads `viewport`, `leftPadPx`, `plotWidthPx`; invokes `onViewportChange(zoomed)` on every move.
     - `lockedHorizontal` (lines 1150-1171): reads `interactionMode`, `viewport`, `leftPadPx`, `plotWidthPx`, `timesSec`; invokes `onViewportChange(...)` in `PAN` mode or `onScrubIndexChange(...)` in `SCRUB` mode.

---

## 2. Logic Chain

### Q1. Tab Switching (`Orientation` → `Speed` → `Spin` → `Accel`) & Flight Switching (`flightId` changes)

1. **Tab switching (`selectedTab` changes)**:
   - Because `TelemetryChartCard` is not keyed on `tab`, `timesSec`, `domain`, `viewport`, `interactionMode`, `scrubbedIndex`, and `includeVelocityComponents` are **all preserved** across tab switches.
   - `ScrubReadoutStrip` (`TelemetryCharts.kt:920`) and `TelemetryCanvas` (`TelemetryCharts.kt:1352`) guard `scrubbedIndex` with `takeIf { it in samples.indices && it in timesSec.indices }`, and `clipRect` (`line 1255`) clips the crosshair inside the plot bounds even if `scrubbedIndex` lies outside the zoomed `viewport`. Thus preserving `viewport` and `scrubbedIndex` across tabs is safe and gives consistent cross-channel inspection at the same time window/sample.
   - Note: `Spin` and `Speed` add/remove a secondary control row (`Units:` / `Show vx / vy / vz`), which alters vertical height above the canvas, not `canvasWidthPx` / `plotWidthPx`.

2. **Flight switching (`flightId` changes)**:
   - In the current `MainViewModel` + `AppNavigation` flow (`MainViewModel.kt:165`), switching to a different flight ID temporarily sets `selectedFlight = null` and `isSelectedFlightLoading = true`, which unmounts `TelemetryChartCard` and resets all remembered state on load.
   - **However, if `FlightDetailScreen` switches `flight` directly in-place (without `isLoading = true`)**, two latent state bugs trigger:
     1. **`viewport` fails to reset on equal-duration flights**: `viewport` is `remember(domain)` (`TelemetryCharts.kt:638`). Because `TimeDomain` is a `data class` with structural equality, if Flight A and Flight B have identical duration/time-domain (e.g., both 500 samples @ 100 Hz → `TimeDomain(0.0, 4.99, 4.99, false)`), `newDomain == oldDomain` is `true`. Compose **retains Flight A's zoomed/panned `viewport`** for Flight B.
     2. **`interactionMode` stays `PAN` synchronously**: `interactionMode` (`line 641`) has no `remember` keys at all; it relies on `LaunchedEffect(viewport.isZoomed)` (`line 644`) one frame later (and does not reset if `viewport` stayed zoomed due to (a)).
     3. **Identical-sample edge case**: If two distinct flights ever had structurally equal `samples` (`List.equals == true`) and `sampleRateHz`, `remember(samples, sampleRateHz)` and `remember(samples)` would also retain `timesSec` and `scrubbedIndex` unless `TelemetryChartCard` is keyed by `flight.meta.id`.

### Q2. CRITICAL CHECK — `timesSec` Identity on Recomposition & `pointerInput` Cancellation

1. **Does `timesSec` identity change on recomposition today?**
   - In `TelemetryChartCard` (`TelemetryCharts.kt:632-634`), `timesSec` is cached via `remember(samples, sampleRateHz)`.
   - Therefore, during recompositions triggered by `viewport`, `scrubbedIndex`, `interactionMode`, `tab`, `spinUnit`, or `includeVelocityComponents`, `samples` and `sampleRateHz` are unchanged, so `remember(samples, sampleRateHz)` returns the **same `DoubleArray` instance** (`===`).
2. **Would `timesSec` as a `pointerInput` key STILL cancel gestures on recomposition if rebuilt (or changed)?**
   - **YES — emphatically.** In Kotlin/JVM, `DoubleArray` inherits `Any.equals` (strict **reference equality `===`**), and Compose treats `DoubleArray` as unstable.
   - If `TelemetryChartCard` (or any caller of `TelemetryCanvas`) rebuilds `timesSec` on recomposition without `remember`, or if `sampleRateHz` updates mid-gesture, `timesSec != prevTimesSec` evaluates to `true` on every recomposition, causing `.pointerInput(..., timesSec, ...)` to **cancel `awaitEachGesture` and drop the active gesture** — the exact same failure mode as keying on `viewport`.
3. **Additional hidden `pointerInput` cancellation keys at `TelemetryCharts.kt:1084`**:
   - **`interactionMode`**: At `TelemetryCharts.kt:644-648`, `LaunchedEffect(viewport.isZoomed)` mutates `interactionMode` from `PAN` to `SCRUB` as soon as `viewport.isZoomed` becomes `false`. If a user in `Pan` mode **two-finger pinches out** all the way to full domain (`isZoomed == false`), `interactionMode` changes **mid-pinch**, which immediately cancels `awaitEachGesture` if `interactionMode` remains a `pointerInput` key!
   - **`plotWidthPx` / `leftPadPx`**: `plotWidthPx` starts at `1f` (`canvasWidthPx = 0f`) before `onSizeChanged` fires (`line 1073-1074`), and any layout width change during a gesture (split-screen/foldable resize) cancels the gesture if `plotWidthPx` is a key. Inside `pointerInput`, `PointerInputScope.size.width` is already available directly, or `plotWidthPx` / `leftPadPx` can be read via `rememberUpdatedState`.
   - **Stale `viewport` read across batched pointer events**: If `TelemetryCanvas` removes `viewport` from `.pointerInput(...)` keys and simply reads `val currentViewport by rememberUpdatedState(viewport)`, note that `rememberUpdatedState` only updates **when `TelemetryCanvas` recomposes**. On 120Hz/240Hz touchscreens (or when multiple move events are dispatched before the next frame's composition), Event 2 in `awaitEachGesture` will read the **pre-Event-1 `currentViewport`** and overwrite Event 1's pan/zoom delta. Using a functional updater `onTransformViewport: ((PlotViewport) -> PlotViewport) -> Unit` (in `TelemetryChartCard`: `{ transform -> viewport = transform(viewport) }`) reads/writes the `MutableState` snapshot directly on every event without waiting for recomposition.

### Q3. Recommended `remember` / `pointerInput` Key Strategy

1. **In `FlightDetailScreen.kt` (around line 382)**:
   - Wrap `TelemetryChartCard` in `key(flight.meta.id) { ... }` so switching `flightId` (even in-place without `isLoading = true`) always resets all chart state (`viewport`, `scrubbedIndex`, `interactionMode`, `includeVelocityComponents`, `timesSec`, `domain`, and `pointerInput`), while switching `selectedTab` (`ORIENTATION` ↔ `SPEED` ↔ `SPIN` ↔ `ACCEL`) does **not** reset `viewport` or `scrubbedIndex`.
2. **In `TelemetryChartCard` (`TelemetryCharts.kt:632-642`)**:
   - Keep `val timesSec = remember(samples, sampleRateHz) { TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz) }`.
   - Keep `val domain = remember(timesSec) { TelemetryChartMath.computeTimeDomain(timesSec) }`.
   - Key `viewport`, `interactionMode`, and `scrubbedIndex` on **`timesSec`** (or `(samples, sampleRateHz)`):
     ```kotlin
     var viewport by remember(timesSec) {
         mutableStateOf(TelemetryChartMath.fullViewport(domain))
     }
     var interactionMode by remember(timesSec) {
         mutableStateOf(ChartInteractionMode.SCRUB)
     }
     var scrubbedIndex by remember(timesSec) {
         mutableStateOf<Int?>(null)
     }
     ```
     Because `timesSec` is `remember(samples, sampleRateHz)`, its reference changes **if and only if** `samples` or `sampleRateHz` actually change — guaranteeing `viewport` resets even when two flights share the same `TimeDomain`, and `interactionMode`/`scrubbedIndex` reset synchronously in the same composition, while preserving all three across tab switches, spin unit toggles, and velocity chip toggles.
3. **In `TelemetryCanvas` (`TelemetryCharts.kt:1031-1176`)**:
   - **Key `.pointerInput` ONLY on `(samples, sampleRateHz)`** (or `samples` if `sampleRateHz` isn't passed; since `TelemetryCanvas` is `private`, passing `samples` — or `timesSec` is NOT used as key — `.pointerInput(samples)` guarantees:
     - Neither `viewport` updates, `interactionMode` flips (`PAN -> SCRUB` during pinch-out), `plotWidthPx` layout updates, `tab` switches, **nor even a recomputation/rebuilding of `timesSec`** can ever cancel an active pinch/pan/scrub gesture;
     - Only an actual change to `samples` legitimately cancels and resets an active gesture coroutine for the new dataset).
   - Capture dynamic inputs inside `TelemetryCanvas` with `rememberUpdatedState`:
     ```kotlin
     val currentViewport by rememberUpdatedState(viewport)
     val currentTimesSec by rememberUpdatedState(timesSec)
     val currentInteractionMode by rememberUpdatedState(interactionMode)
     val currentLeftPadPx by rememberUpdatedState(leftPadPx)
     val currentPlotWidthPx by rememberUpdatedState(plotWidthPx)
     val currentOnTransformViewport by rememberUpdatedState(onTransformViewport)
     val currentOnScrubIndexChange by rememberUpdatedState(onScrubIndexChange)
     ```
     (Where `TelemetryChartCard` passes `onTransformViewport = { transform -> viewport = transform(viewport) }` to `private fun TelemetryCanvas`, preventing stale `currentViewport` overwrites between frames on multi-event touch batches.)

---

## 3. Caveats

- This audit is a static code and Compose lifecycle/snapshot-semantics analysis; no source files were modified, and no physical device / Compose UI instrumented gesture test was executed.
- In `TelemetryCanvas`, `samples` is currently passed from `SavedFlight.samples` (an immutable `List<TelemetrySample>`). If a future caller mutated a `MutableList` in-place and passed the same reference, `remember(samples, sampleRateHz)` and `.pointerInput(samples)` would not detect in-place mutation; keeping `samples` as an immutable `List` (standard across `SavedFlight`) is assumed.

---

## 4. Conclusion

1. **Tab switching** preserves `viewport`, `scrubbedIndex`, and `interactionMode` safely across all 4 tabs; **flight switching** currently resets via `isLoading = true` in `MainViewModel`, but an in-place `flight` swap would leak `viewport` across equal-duration flights (`remember(domain)`) and `interactionMode` unless `TelemetryChartCard` is wrapped in `key(flight.meta.id)` and `viewport`/`interactionMode`/`scrubbedIndex` are keyed on `timesSec` (from `remember(samples, sampleRateHz)`).
2. **`timesSec` (`DoubleArray`) MUST NOT remain a `.pointerInput(...)` key**, nor should `viewport`, `interactionMode`, `leftPadPx`, or `plotWidthPx`. Even though `TelemetryChartCard` caches `timesSec` today, `DoubleArray` uses reference equality, so any recomposition rebuilding `timesSec` would cancel active gestures — and keeping `interactionMode` as a key currently breaks pinch-out gestures when `LaunchedEffect(viewport.isZoomed)` switches `PAN` back to `SCRUB`.
3. **Recommended strategy**: Wrap `TelemetryChartCard` in `key(flight.meta.id)` in `FlightDetailScreen.kt`; key `viewport`, `interactionMode`, and `scrubbedIndex` on `timesSec` in `TelemetryChartCard`; key `.pointerInput(samples)` in `TelemetryCanvas`; read `timesSec`, `viewport`, `interactionMode`, `leftPadPx`, `plotWidthPx`, and `onScrubIndexChange` via `rememberUpdatedState`; and apply pinch/pan updates via a functional `onTransformViewport: ((PlotViewport) -> PlotViewport) -> Unit` callback so rapid touch events never overwrite each other with stale composition-time `viewport` values.

---

## 5. Verification Method

Once the M4 Iteration 2 worker applies these changes:
1. Inspect `FlightDetailScreen.kt` around line 382 to verify `key(flight.meta.id)` wraps `TelemetryChartCard(...)` (and does NOT key on `selectedTab`).
2. Inspect `TelemetryCharts.kt` around lines 631-648 to verify `timesSec = remember(samples, sampleRateHz)` and `viewport`, `interactionMode`, `scrubbedIndex` are keyed on `timesSec` (not `domain` alone).
3. Inspect `TelemetryCharts.kt` around lines 1082-1176 to verify:
   - `.pointerInput` does **not** key on `viewport`, `timesSec`, `interactionMode`, `leftPadPx`, or `plotWidthPx` (keys on `samples` or `samples, sampleRateHz` via `flightKey`/dataset).
   - `timesSec`, `interactionMode`, `leftPadPx`, `plotWidthPx`, `onScrubIndexChange` (and `viewport` / `onTransformViewport`) are read via `rememberUpdatedState` without stale multi-event `viewport` overwrites.
4. Run the project build and unit tests:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest --no-daemon --console=plain
   ```
5. **Invalidation conditions**: Any non-zero Gradle exit code, any unit test failure, or any of `viewport`, `timesSec`, `interactionMode`, `leftPadPx`, `plotWidthPx` remaining in `.pointerInput(...)` keys.
