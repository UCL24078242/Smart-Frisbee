# Investigation & Fix Blueprint — `android_explorer_m4_iter2_2` (M4 Iteration 2 Remediation)

**Handoff Type:** Hard (Read-only investigation complete; exact minimal fix blueprint ready)

**Summary:** `HomeFormatters.formatStaticWaitDetail` throws `IllegalArgumentException` on `Float.NaN` because `Float.NaN.coerceIn(0f, 1f)` returns `NaN` prior to `.roundToInt()`; guarding with `fraction.isFinite()` fixes `NaN` and `±Infinity` consistently with neighboring formatters. Separating `deleteFlight()` feedback (`flightActionMessage` / `flightActionError`) from `exportStatusMessage` / `exportError` in `MainViewModel`, clearing transient feedback on navigation to `FlightDetailScreen`, and removing the 3 redundant caller-side `selectFlight()` calls in `AppNavigation.kt` (with a `matchingFlight` / `awaitingInitialLoad` Frame-1 guard) resolves Finding 3 and the duplicate `selectFlight` trigger cleanly without breaking `MainViewModelTest`.

---

## 1. Observation

1. **`HomeFormatters.kt` (`Float.NaN` / `±Infinity` gap)**:
   - `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt:113-121`:
     ```kotlin
     fun formatStaticWaitDetail(
         staticMs: Int,
         fraction: Float,
         thresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
     ): String {
         val clampedMs = staticMs.coerceAtLeast(0)
         val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
         return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"
     }
     ```
   - Other numeric formatters in `HomeFormatters.kt` already guard with `.isFinite()` -> `0`:
     - `formatDurationSec` (`line 48`): `val safe = if (durationSec.isFinite() && durationSec >= 0.0) durationSec else 0.0`
     - `formatPeakSpeed` (`lines 132-133`): `val mps = if (speedMps.isFinite()) speedMps else 0.0`
     - `formatPeakSpin` (`lines 138-139`): `val rpm = if (spinRpm.isFinite()) spinRpm.roundToInt() else 0`
   - Confirmed by `android_challenger_m4_1/handoff.md:34, 48`: calling `HomeFormatters.formatStaticWaitDetail(2400, Float.NaN, 4000)` throws `IllegalArgumentException: Cannot round NaN value.`
   - `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt:80-96` currently tests only `fraction = 0.6f` (`"2,400 / 4,000 ms (60%)"`).

2. **`deleteFlight()` feedback bleed into `FlightDetailScreen` & `ExportScreen`**:
   - `MainViewModel.kt:40-43` (`AppUiState`) and `lines 65-68` (`LocalUiState`) define:
     ```kotlin
     val lastExportResult: CsvExportResult? = null,
     val exportStatusMessage: String? = null,
     val exportError: String? = null,
     val isExportError: Boolean = false,
     ```
   - `MainViewModel.deleteFlight` (`MainViewModel.kt:206-231`):
     - On success (`lines 210-219`): sets `exportStatusMessage = "Deleted flight"`, `exportError = null`, `isExportError = false`.
     - On failure (`lines 221-228`): sets `exportStatusMessage = message`, `exportError = message`, `isExportError = true`.
   - `AppNavigation.kt:180-182` passes `feedbackMessage = if (!uiState.isExportError) uiState.exportStatusMessage else null`, `errorMessage = uiState.exportError`, `onDismissFeedback = viewModel::clearExportStatusMessage` to `FlightsScreen`.
   - `AppNavigation.kt:194-196` passes `lastExportResult = uiState.lastExportResult`, `exportError = uiState.exportError`, `onDismissFeedback = viewModel::clearExportStatusMessage` to `ExportScreen`.
   - `AppNavigation.kt:215, 235` passes `exportMessage = uiState.exportStatusMessage` and `onDismissExportMessage = viewModel::clearExportStatusMessage` to `FlightDetailScreen`.
   - `FlightDetailScreen.kt:134-139` immediately shows a Snackbar whenever `exportMessage` is non-blank:
     ```kotlin
     LaunchedEffect(exportMessage) {
         if (!exportMessage.isNullOrBlank()) {
             snackbarHostState.showSnackbar(exportMessage)
             onDismissExportMessage()
         }
     }
     ```
   - `MainViewModelTest.kt:369-375` (`selectFlightLoadsFlightAndDeleteFlightClearsSelectedAndNewlySaved`) does not assert `exportStatusMessage` after `deleteFlight`. `MainViewModelTest.kt:379-415` (`csvExportAndShareReportSuccessAndFailureFeedback`) asserts `exportStatusMessage`, `exportError`, `lastExportResult`, and `isExportError` for CSV export/share and `clearExportStatusMessage()`.

3. **Duplicate `selectFlight` triggers in `AppNavigation.kt` & Frame-1 rendering behavior**:
   - `AppNavigation.kt` invokes `viewModel.selectFlight(...)` at 5 sites:
     - `line 96`: inside `LaunchedEffect(uiState.newlySavedFlight?.id)` right before `navController.navigate(AppRoutes.flightDetail(saved.id))`
     - `line 160`: inside `HomeScreen` `onViewLastSavedFlight` right before `navController.navigate(AppRoutes.flightDetail(id))`
     - `line 172`: inside `FlightsScreen` `onFlightClick` right before `navController.navigate(AppRoutes.flightDetail(id))`
     - `line 207`: inside `composable(AppRoutes.FLIGHT_DETAIL)`'s `LaunchedEffect(flightId)`
     - `line 232`: inside `FlightDetailScreen`'s `onRetry`
   - `MainViewModel.selectFlight(id)` (`MainViewModel.kt:160-189`) cancels `loadFlightJob`, updates `isSelectedFlightLoading = true`, and launches `flightRepository.loadFlight(id)`.
   - `FlightDetailScreen.kt:219-279` renders:
     ```kotlin
     when {
         isLoading -> { /* CircularProgressIndicator */ }
         errorMessage != null || flight == null -> { /* "Flight could not be loaded." */ }
         else -> { /* Flight details */ }
     }
     ```
   - Note: `onBack` (`AppNavigation.kt:216-226`) calls `viewModel.clearSelectedFlight()`, whereas the Android system back button pops `FLIGHT_DETAIL` without calling `onBack` (so `uiState.selectedFlight` can temporarily hold the previously opened flight when returning to `FlightsScreen`).

---

## 2. Logic Chain

1. **`formatStaticWaitDetail` NaN / Infinity Guard**:
   - In Kotlin, `Float.NaN.coerceIn(0f, 1f)` returns `Float.NaN` because range comparisons against `NaN` are all `false`. Passing `Float.NaN` to `.roundToInt()` throws `IllegalArgumentException`.
   - Guarding `fraction` via `val safeFraction = (if (fraction.isFinite()) fraction else 0f).coerceIn(0f, 1f)` before `* 100f` and `.roundToInt()` eliminates the exception for `Float.NaN`, `Float.POSITIVE_INFINITY`, and `Float.NEGATIVE_INFINITY`, mapping all non-finite inputs to `0%` (matching `formatDurationSec`, `formatPeakSpeed`, and `formatPeakSpin` in `HomeFormatters.kt`) while still clamping finite values `< 0f` to `0%` and `> 1f` to `100%`.

2. **Eliminating `deleteFlight()` Feedback Bleed (and Export Bleed) into `FlightDetailScreen`**:
   - The root cause of Finding 3 is overloading `exportStatusMessage` / `exportError` for `deleteFlight()`. Sharing those fields causes two leaks:
     1. Navigating to `FlightDetailScreen` while `"Deleted flight"` is still in `exportStatusMessage` pops a `"Deleted flight"` Snackbar (`FlightDetailScreen.kt:134-139`).
     2. A `deleteFlight()` failure writes to `exportError`, which `ExportScreen` (`ExportScreen.kt:105, 286`) displays under `"Export Failed"`.
   - Introducing dedicated `flightActionMessage: String? = null` and `flightActionError: String? = null` in `AppUiState` and `LocalUiState` for `deleteFlight()` completely isolates delete feedback from `FlightDetailScreen` and `ExportScreen` while keeping `exportStatusMessage`, `exportError`, `lastExportResult`, and `isExportError` intact for `MainViewModelTest`.
   - Clearing `flightActionMessage` / `flightActionError` at the start of `runCsvExport` / `runCsvExportById` ensures a subsequent `[CSV]` tap on `FlightsScreen` is never shadowed by an earlier `"Deleted flight"` banner.
   - Additionally clearing `flightActionMessage`/`flightActionError` and `exportStatusMessage` (via `clearFlightActionFeedback()` + `clearExportStatusMessage()`) on navigation actions to `FlightDetailScreen` (`AppNavigation.kt:95, 160, 172`) prevents a leftover `[CSV]` export banner from `FlightsScreen` from popping a Snackbar on `FlightDetailScreen`, without clearing an active `FlightDetailScreen` export across configuration changes.

3. **Tidying Redundant `selectFlight` Triggers Safely**:
   - Calling `viewModel.selectFlight(id)` at `AppNavigation.kt:96, 160, 172` starts a `loadFlight` coroutine that is immediately cancelled on the next composition frame by `LaunchedEffect(flightId)` at `AppNavigation.kt:207`, causing double file I/O.
   - Removing the 3 caller-side `viewModel.selectFlight(...)` calls makes `LaunchedEffect(flightId)` (and `onRetry`) the single trigger inside `FLIGHT_DETAIL` without modifying `MainViewModel.selectFlight()` or breaking `MainViewModelTest`.
   - However, if caller-side `selectFlight` is removed, `uiState.isSelectedFlightLoading` is `false` on Frame 1 before `LaunchedEffect(flightId)` executes, which would briefly flash `"Flight could not be loaded."` (or a previous flight if the user navigated back with the system back button instead of `< Flights`).
   - Computing `matchingFlight = uiState.selectedFlight?.takeIf { it.meta.id == flightId }` and `awaitingInitialLoad = flightId.isNotBlank() && matchingFlight == null && uiState.selectedFlightError == null`, and passing `flight = matchingFlight` and `isLoading = uiState.isSelectedFlightLoading || awaitingInitialLoad` in `AppNavigation.kt` prevents any Frame-1 error flash or stale-flight flash while still showing `"Flight could not be loaded."` if `flightId` is blank.

---

## 3. Exact Minimal Fix Blueprint

### File 1: `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt`
**Target:** Lines `113-121` (`formatStaticWaitDetail`)
```kotlin
// Before (lines 118-120):
        val clampedMs = staticMs.coerceAtLeast(0)
        val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
        return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"

// After:
        val clampedMs = staticMs.coerceAtLeast(0)
        val safeFraction = (if (fraction.isFinite()) fraction else 0f).coerceIn(0f, 1f)
        val pct = (safeFraction * 100f).roundToInt()
        return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"
```

### File 2: `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt`
**Target:** Insert after line `96` (`formatStaticWaitAndTransferProgressFormatCorrectly`)
```kotlin
    @Test
    fun formatStaticWaitDetailGuardsNonFiniteAndOutOfRangeFractions() {
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.NaN, thresholdMs = 4000),
        )
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.POSITIVE_INFINITY, thresholdMs = 4000),
        )
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.NEGATIVE_INFINITY, thresholdMs = 4000),
        )
        assertEquals(
            "0 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = -50, fraction = -0.25f, thresholdMs = 4000),
        )
        assertEquals(
            "4,500 / 4,000 ms (100%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 4500, fraction = 1.5f, thresholdMs = 4000),
        )
    }
```

### File 3: `app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`
1. **`AppUiState` (around line `43`)** — add:
   ```kotlin
   val flightActionMessage: String? = null,
   val flightActionError: String? = null,
   ```
2. **`LocalUiState` (around line `68`)** — add:
   ```kotlin
   val flightActionMessage: String? = null,
   val flightActionError: String? = null,
   ```
3. **`combine` transform (`lines 106-107`)** — map:
   ```kotlin
   flightActionMessage = local.flightActionMessage,
   flightActionError = local.flightActionError,
   ```
4. **`deleteFlight(id: String)` (`lines 206-231`)** — write to `flightActionMessage` / `flightActionError` instead of `exportStatusMessage` / `exportError` / `isExportError`:
   ```kotlin
   result.onSuccess {
       localState.update { state ->
           state.copy(
               selectedFlight = if (state.selectedFlight?.meta?.id == id) null else state.selectedFlight,
               newlySavedFlight = if (state.newlySavedFlight?.id == id) null else state.newlySavedFlight,
               exportSelectedFlightId = if (state.exportSelectedFlightId == id) null else state.exportSelectedFlightId,
               flightActionMessage = "Deleted flight",
               flightActionError = null,
           )
       }
   }.onFailure { err ->
       val message = "Failed to delete flight: ${err.message ?: "unknown error"}"
       localState.update {
           it.copy(
               flightActionMessage = null,
               flightActionError = message,
           )
       }
   }
   ```
5. **`runCsvExport` (`lines 255-264`) and `runCsvExportById` (`lines 298-307`)** — also clear `flightActionMessage = null, flightActionError = null` in the initial `localState.update` block so a fresh CSV export from `FlightsScreen` is not masked by an undismissed delete banner.
6. **Feedback clear helper (right after `clearExportStatusMessage()` at line `377`)** — add:
   ```kotlin
   fun clearFlightActionFeedback() {
       localState.update {
           it.copy(
               flightActionMessage = null,
               flightActionError = null,
           )
       }
   }
   ```

### File 4: `app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt`
1. **Auto-navigation (`lines 93-100`)** — remove `viewModel.selectFlight(saved.id)` and clear stale feedback before navigating:
   ```kotlin
   LaunchedEffect(uiState.newlySavedFlight?.id) {
       val saved = uiState.newlySavedFlight ?: return@LaunchedEffect
       viewModel.consumeNewlySavedFlight()
       viewModel.clearFlightActionFeedback()
       viewModel.clearExportStatusMessage()
       navController.navigate(AppRoutes.flightDetail(saved.id)) {
           launchSingleTop = true
       }
   }
   ```
2. **`HomeScreen` `onViewLastSavedFlight` (`lines 159-164`)** — remove `viewModel.selectFlight(id)` and clear stale feedback:
   ```kotlin
   onViewLastSavedFlight = { id ->
       viewModel.clearFlightActionFeedback()
       viewModel.clearExportStatusMessage()
       navController.navigate(AppRoutes.flightDetail(id)) {
           launchSingleTop = true
       }
   },
   ```
3. **`FlightsScreen` (`lines 168-184`)** — remove `viewModel.selectFlight(id)` in `onFlightClick`, clear stale feedback on navigation, and wire `flightActionMessage` / `flightActionError`:
   ```kotlin
   FlightsScreen(
       flights = uiState.flights,
       onFlightClick = { id ->
           viewModel.clearFlightActionFeedback()
           viewModel.clearExportStatusMessage()
           navController.navigate(AppRoutes.flightDetail(id)) {
               launchSingleTop = true
           }
       },
       onShareCsvClick = viewModel::shareCsvById,
       onDeleteFlight = viewModel::deleteFlight,
       exportingFlightId = uiState.exportingFlightId,
       feedbackMessage = uiState.flightActionMessage
           ?: if (!uiState.isExportError) uiState.exportStatusMessage else null,
       errorMessage = uiState.flightActionError ?: uiState.exportError,
       onDismissFeedback = {
           viewModel.clearFlightActionFeedback()
           viewModel.clearExportStatusMessage()
       },
   )
   ```
4. **`FLIGHT_DETAIL` composable (`lines 204-216`)** — guard Frame 1 with `matchingFlight` + `awaitingInitialLoad` while keeping `LaunchedEffect(flightId)` as the single navigation-entry loader:
   ```kotlin
   val flightId = backStackEntry.arguments?.getString("id").orEmpty()
   val matchingFlight = uiState.selectedFlight?.takeIf { it.meta.id == flightId }
   val awaitingInitialLoad = flightId.isNotBlank() &&
       matchingFlight == null &&
       uiState.selectedFlightError == null
   LaunchedEffect(flightId) {
       if (flightId.isNotBlank()) {
           viewModel.selectFlight(flightId)
       }
   }
   FlightDetailScreen(
       flight = matchingFlight,
       isLoading = uiState.isSelectedFlightLoading || awaitingInitialLoad,
       errorMessage = uiState.selectedFlightError,
       ...
   ```

### File 5: `app/src/test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt`
**Target:** In `selectFlightLoadsFlightAndDeleteFlightClearsSelectedAndNewlySaved` (after line `374`):
```kotlin
assertEquals("Deleted flight", afterDelete.flightActionMessage)
assertNull(afterDelete.flightActionError)
assertNull(afterDelete.exportStatusMessage)
assertNull(afterDelete.exportError)

viewModel.clearFlightActionFeedback()
advanceUntilIdle()
assertNull(viewModel.uiState.value.flightActionMessage)
assertNull(viewModel.uiState.value.flightActionError)
```
*(Optional extra assertion: call `viewModel.deleteFlight("missing_id")`, verify `flightActionError?.startsWith("Failed to delete flight:") == true`, `flightActionMessage == null`, `exportError == null`, `exportStatusMessage == null`.)*

*(Note: `FlightDetailScreen.kt` requires no edits under this blueprint.)*

---

## 4. Caveats

- Read-only investigation; no source files were modified and Gradle was not re-run by this explorer (existing test baseline `87/87` cited from `android_reviewer_m4_2/handoff.md` and `android_challenger_m4_1/handoff.md`).
- Edge case noted for `FLIGHT_DETAIL` Frame 1: if a flight previously failed to load (`uiState.selectedFlightError != null`) and the user exited `FlightDetailScreen` using the Android system back button (bypassing `onBack` / `clearSelectedFlight()`), then tapped another flight, `uiState.selectedFlightError` remains non-null for 1 frame until `LaunchedEffect(flightId)` calls `viewModel.selectFlight(flightId)`. If desired, `onFlightClick` / `onViewLastSavedFlight` could also call `clearSelectedFlight()`, though that is optional and low-risk.
- `FlightDetailScreen.kt` was confirmed not to need edits because `AppNavigation.kt:215` passes `uiState.exportStatusMessage` directly.

---

## 5. Conclusion

The exact minimal remediation spans 5 files (`HomeFormatters.kt`, `HomeFormattersTest.kt`, `MainViewModel.kt`, `AppNavigation.kt`, `MainViewModelTest.kt`) with zero changes to `FlightDetailScreen.kt` or `MainViewModel.selectFlight()`'s public contract. Guarding `fraction` with `isFinite()` fixes the `Float.NaN` crash and handles `±Infinity` consistently; isolating `deleteFlight()` feedback in `flightActionMessage`/`flightActionError` and clearing transient feedback on navigation eliminates cross-screen Snackbar/banner bleed; and moving `selectFlight` exclusively to `FLIGHT_DETAIL`'s `LaunchedEffect(flightId)` with a `matchingFlight`/`awaitingInitialLoad` Frame-1 guard removes duplicate disk loads without breaking `MainViewModelTest`.

---

## 6. Verification Method

After applying the blueprint:
1. Inspect `HomeFormatters.kt:113-122`, `MainViewModel.kt`, `AppNavigation.kt`, `HomeFormattersTest.kt`, and `MainViewModelTest.kt` to confirm all changes match the blueprint.
2. Run serialized Gradle build, unit tests (`--rerun-tasks`), lint, and `.ino` checksum verification:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
   flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
   ```
3. **Expected**:
   - Exit code `0` on both Gradle commands; `lint-results-debug.txt` reports `0 errors`.
   - `HomeFormattersTest` passes `8` tests (including `formatStaticWaitDetailGuardsNonFiniteAndOutOfRangeFractions`) and `MainViewModelTest` passes `7` tests (`88` total tests, `0` failures, `0` skipped).
   - `.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
4. **Invalidation conditions**: Any test failure/skip, `Float.NaN` still throwing in `formatStaticWaitDetail`, `deleteFlight` still mutating `exportStatusMessage`/`exportError`, or `.ino` checksum mismatch.
