# BRIEFING — 2026-11-23T09:42:00Z

## Mission
Audit TelemetryCanvas gesture and Compose state lifecycle edge cases in `TelemetryCharts.kt` and `FlightDetailScreen.kt` for M4 Iteration 2.

## 🔒 My Identity
- Archetype: teamwork_explorer
- Roles: explorer, synthesizer
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m4_iter2_3
- Original parent: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Milestone: M4 Iteration 2

## 🔒 Key Constraints
- Read-only investigation — do NOT modify source code
- Write only to `.agents/teamwork/android_explorer_m4_iter2_3/`

## Current Parent
- Conversation ID: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Updated: 2026-11-23T09:42:00Z

## Investigation State
- **Explored paths**:
  - `.agents/teamwork/ORIGINAL_REQUEST.md`
  - `.agents/teamwork/orchestrator_1/PROJECT.md`
  - `.agents/teamwork/android_reviewer_m4_2/handoff.md`
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt`
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt`
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt`
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`
  - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/TelemetryModels.kt`
  - `Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/ui/charts/TelemetryChartsMathTest.kt`
- **Key findings**:
  1. Tab switching preserves `viewport`, `scrubbedIndex`, `interactionMode`, `timesSec`, `domain` cleanly (good UX), while `FlightDetailScreen` has no `key(flight.meta.id)` around `TelemetryChartCard` if `flight` swaps in-place without `isLoading`.
  2. `viewport` is `remember(domain)` (`TimeDomain` is a `data class` with structural equality), so two different flights with identical duration/domain will NOT reset `viewport` if swapped in-place. `interactionMode` is `remember { ... }` (not keyed on dataset).
  3. `timesSec` is `remember(samples, sampleRateHz)` so identity stays stable on `viewport`/`scrubbedIndex`/`tab` recompositions today, BUT `DoubleArray.equals` is reference equality (`===`), so keeping `timesSec` (or `interactionMode`, `plotWidthPx`) as a `.pointerInput(...)` key is fragile and still cancels pinch-out gestures when `LaunchedEffect(viewport.isZoomed)` changes `interactionMode` from `PAN` to `SCRUB`!
  4. Reading `currentViewport` via `rememberUpdatedState(viewport)` inside `awaitEachGesture` risks dropping batched 120Hz+ pointer deltas before recomposition commits; using a functional viewport updater (`onTransformViewport: ((PlotViewport) -> PlotViewport) -> Unit`) avoids stale reads.
- **Unexplored areas**: None within assigned scope.

## Key Decisions Made
- Recommend `.pointerInput(samples, sampleRateHz)` (or `.pointerInput(samples)` with `key(flight.meta.id)` around `TelemetryChartCard`) + `rememberUpdatedState` for `timesSec`, `interactionMode`, `leftPadPx`, `plotWidthPx`, `onScrubIndexChange`, and a functional `onTransformViewport` updater (or `rememberUpdatedState(viewport)` paired with `localViewport` tracking).

## Artifact Index
- `.agents/teamwork/android_explorer_m4_iter2_3/DISPATCH.md` — Dispatch log
- `.agents/teamwork/android_explorer_m4_iter2_3/BRIEFING.md` — Working memory
- `.agents/teamwork/android_explorer_m4_iter2_3/progress.md` — Heartbeat log
- `.agents/teamwork/android_explorer_m4_iter2_3/handoff.md` — Final 5-component audit report
