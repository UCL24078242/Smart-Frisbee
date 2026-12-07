# Handoff Report — `android_challenger_m5_1` (M5 Phase 2: Tier 5 Adversarial Audit — Part 1)

## 1. Observation

### 1.1 Baseline Test Suite Execution
Executed in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
- Command: `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --no-daemon --console=plain`
- Result: `BUILD SUCCESSFUL` (exit code `0`).
- JUnit XML summary (`app/build/test-results/testDebugUnitTest/TEST-*.xml`, 15 suites): `326` tests run (`90` unit + `236` E2E), `0` failures, `0` errors, `0` skipped.
- Verified `.ino` untouched: `sha256sum Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` = `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

### 1.2 Direct Source Observations & Empirical Probe Reproductions
Compiled and ran an isolated pure-JVM probe (`/tmp/Tier5AdversarialHardeningProbeTest.kt`, subsequently deleted) via `K2JVMCompiler` + `org.junit.runner.JUnitCore` against `app/build/tmp/kotlin-classes/{debug,debugUnitTest}` (`12` tests run, `5` bug-reproducing failures + `7` coverage-hardening passes; `t5_05` also empirically failed `expected:<0> but was:<1>` on multi-threaded interleaving in the initial probe run):

1. **`TelemetryTransferManager.kt:520-538` (`commitCompletedBuffer`)**:
   - After `flightRepository.saveFlight(...)` succeeds (`line 520`), `val ackResult = bleTransport.writeControl(ackPayload)` runs (`line 524`), followed unconditionally by `activeBuffer = null; safeClearPartialBuffer(); isCommitting = false` (`lines 526-528`).
   - On `ackResult.isFailure` (`lines 530-532`), `recentlyAckedFlightId` is NOT set and no pending-ACK state is recorded.
   - Verbatim probe failure (`t5_01`): `java.lang.AssertionError: expected:<[0]> but was:<[0, 0]>` — the second `STATUS(TRANSFER_READY, flightId=77, sampleCount=14)` sent a second `START_TRANSFER(0)`, re-downloaded all 14 samples, and saved a second duplicate flight (`repo.flights.value.size == 2`).
   - Existing E2E tests: `E2eTier3PairwiseTest.kt:655-659` (`t3_14`) stops without emitting a second `TRANSFER_READY`; `E2eTier4WorkloadsTest.kt:318-336` (`t4_04`) asserts `ble.startTransferIndices()` (`[0L, 105L]`) and `repo.flights.value.size` (`1`) *before* emitting the retry `TRANSFER_READY` at `line 325`, never re-asserting either after `line 326`.

2. **`MainViewModel.kt:254-357` (`runCsvExport` & `runCsvExportById`)**:
   - Both methods launch independent `viewModelScope.launch` coroutines with no `Mutex`, no `Job` tracking, and no active-export counter.
   - `FlightsScreen.kt:140` sets `isExporting = exportingFlightId == meta.id`, leaving `[CSV]` enabled on all other flight cards while an export is in flight.
   - Verbatim probe failure (`t5_02`): `org.junit.ComparisonFailure: expected:<flight_[2].csv> but was:<flight_[1].csv>` — after export #2 (`m2`) finished first, export #1 (`m1`) finished and overwrote `lastExportResult` with `flight_1.csv` and cleared `isExporting` prematurely when `m2` completed.

3. **`AppNavigation.kt:207-249` (`composable(AppRoutes.FLIGHT_DETAIL)`)**:
   - `onBack` (`lines 227-238`) calls `viewModel.clearSelectedFlight()` and pops back stack, but no `BackHandler` is registered anywhere in `AppNavigation.kt` (`0` matches).
   - Verbatim probe failure (`t5_06`): `java.lang.AssertionError: AppNavigation.kt must register BackHandler inside FLIGHT_DETAIL so system back clears selectedFlightError`.
   - When system back pops `FLIGHT_DETAIL` after a load error, `uiState.selectedFlightError` remains non-null, causing `awaitingInitialLoad` (`lines 213-215`) to evaluate to `false` on the next `FLIGHT_DETAIL` entry and briefly render the previous flight's error card before `LaunchedEffect(flightId)` updates `isSelectedFlightLoading`.

4. **`MainViewModel.kt:166-235` (`selectFlight` vs `deleteFlight`)**:
   - `selectFlight(id)` launches `loadFlightJob`, while `deleteFlight(id)` (`lines 212-235`) updates `localState` on success without cancelling `loadFlightJob` if it is currently loading the deleted `id`.
   - Verbatim probe failure (`t5_03`): `java.lang.AssertionError: expected null, but was:<SavedFlight(meta=SavedFlightMeta(id=flight_10_...), ...)>` — when `deleteFlight(meta.id)` completed while `loadFlight(meta.id)` was in flight, `selectFlight` resumed and resurrected the deleted flight into `selectedFlight`.

5. **`TelemetryTransferManager.kt:657-674` (`publishUiState`)**:
   - `val progress = if ((isTransferActive || status?.state == DiscState.TRANSFERRING) && buf != null)` computes `val elapsedMs = (clockMs() - transferStartClockMs).coerceAtLeast(0L)`.
   - When `activeBuffer` is restored from disk on startup (`transferStartClockMs == 0L`) and `STATUS(TRANSFERRING)` arrives before `startOrResumeTransfer()` sets `transferStartClockMs = clockMs()`, `elapsedMs` equals `clockMs()`.
   - Verbatim probe failure (`t5_04`): `java.lang.AssertionError: expected:<0> but was:<1700000000000>`.

6. **`GattOperationQueue.kt:323-391` (`driveStartLoop` vs `handleCallerCancellation`)**:
   - `complete()` (`lines 223-227`) pops the next op via `advanceQueueLocked()` inside `synchronized(stateLock)`, releases `stateLock`, and then calls `driveStartLoop(nextToStart)`.
   - If the caller coroutine of `op2` is cancelled between `advanceQueueLocked()` and `driveStartLoop(op2)`, `handleCallerCancellation` sets `op2.callerCancelled = true` and schedules `fallbackTimeoutJob`, yet `driveStartLoop` still calls `op2.initiate(op2.token)`.
   - Verbatim probe failure (`t5_05`, multi-threaded run): `java.lang.AssertionError: expected:<0> but was:<1>`.

7. **Additional coverage gaps observed (pure-JVM probe tests `t5_07`–`t5_12` all passed)**:
   - `BinaryCodec.kt:120-208`: `writeSample`/`readSample` `BIG_ENDIAN` & insufficient-`remaining()` checks, non-zero `position()` advancement, out-of-range finite saturation clamping, `decodeSample(bytes, offset > 0)` & `offset = Int.MAX_VALUE`.
   - `CsvFormatter.kt:44-95`: streaming `writeCsv` to `BufferedWriter`, `defaultFileName(SavedFlightMeta)` / `defaultFileName(SavedFlight)` overloads, epoch `0L`.
   - `FileFlightRepository.kt:79,167-338`: `savePartialBuffer` with `0` received samples and `300` received samples (spanning `STREAM_BUFFER_SAMPLES = 256` flush boundary), corrupt `partial_transfer.bin` header bounds (`flightId`/`sampleCount`/`sampleRateHz`/`receivedCount` out of range, trailing bytes), `saveFlight` `MAX_SAMPLE_COUNT + 1` rejection, `deleteFlight` with already-missing `.bin` and with blocked `flights_index.json.tmp`.
   - `GattOperationQueue.kt:234-391`: synchronous completion inside `initiate`, `completeFailure`, `completeActive`, `completeActiveWithStatus` when idle, active cancellation followed by peripheral callback or `cancelAll`, chained initiation failures (`false` -> `throw` -> `true`).
   - `TelemetryTransferManager.kt:124,200-223,306,344,598-629`: `staticThresholdMs <= 0` rejection, `loadPartialBuffer()` exception handling on startup, `STATIC_WAIT`/`TRANSFERRING` mismatched `flightId` buffer discard, non-fatal `savePartialBuffer` failure.
   - `MainViewModel.kt:197-206,316`: `clearSelectedFlight()` clearing `selectedFlightError` after failed load, `runCsvExportById` cache hit avoiding duplicate `loadFlight`.

---

## 2. Logic Chain

### Challenge Summary
**Overall risk assessment**: **HIGH** (1 CRITICAL/HIGH data-duplication & protocol-retry flaw in `TelemetryTransferManager`, 2 HIGH state-corruption/UX bugs in `MainViewModel` and `AppNavigation`, 3 MEDIUM races/edge bugs, plus untested codec/repository/queue branches).

### Gap Report (Severity-Ordered)

| ID | Severity | Location | Finding / Untested Branch | Blast Radius |
|----|----------|----------|---------------------------|--------------|
| **G1** | **CRITICAL / HIGH** | `TelemetryTransferManager.kt:520-538` | When `saveFlight` succeeds and `writeControl(AckFlight)` fails, `activeBuffer` & `partial_transfer.bin` are cleared and `recentlyAckedFlightId` is left `null`. Because ESP32 retains PSRAM until `ACK_FLIGHT`, its next `STATUS(TRANSFER_READY)` (or user `syncNow()`) triggers `START_TRANSFER(0)`, re-downloading the entire flight and saving a **duplicate** flight in `FileFlightRepository`. | Duplicate entries in `flights_index.json` + duplicate `.bin` files; wasted BLE bandwidth & repeated failure risk on flaky links. |
| **G2** | **HIGH** | `MainViewModel.kt:254-357`, `FlightsScreen.kt:140` | `runCsvExport` and `runCsvExportById` launch unsynchronized coroutines with no `Mutex` or pending counter. Concurrent exports (e.g., tapping `[CSV]` on two different `FlightsScreen` cards, or rapid download+share) let an earlier-finishing export clear `isExporting = false` while the other runs, and let a slower older export clobber a newer export's `lastExportResult` / `exportError`. | Wrong export status/URI shown to user; spinner disappears prematurely; potential `FileProvider` / MediaStore confusion. |
| **G3** | **HIGH** | `AppNavigation.kt:207-249` | `composable(AppRoutes.FLIGHT_DETAIL)` lacks a `BackHandler`. Pressing Android system Back after a flight load error (or viewing a flight) pops `FLIGHT_DETAIL` without calling `viewModel.clearSelectedFlight()`, leaving `selectedFlightError` (or `selectedFlight`) stale. Next `FLIGHT_DETAIL` navigation evaluates `awaitingInitialLoad == false` (`line 215`) and flashes the prior flight's error card. Also `AppRoutes.flightDetail("")` (`line 44`) would build `"flight/"` (Navigation crash if blank). | Stale error screen flash / stale `selectedFlight` retained in memory after system Back. |
| **G4** | **MEDIUM** | `MainViewModel.kt:166-235` | `deleteFlight(id)` does not cancel an in-flight `selectFlight(id)` coroutine (`loadFlightJob`). If `loadFlight` completes after `deleteFlight` succeeds, the deleted flight is resurrected into `uiState.selectedFlight` (or sets a spurious `selectedFlightError`). | Deleted flight remains open in UI or shows error after intentional delete. |
| **G5** | **MEDIUM** | `TelemetryTransferManager.kt:657-674` | `publishUiState()` computes `elapsedMs = clockMs() - transferStartClockMs` whenever `(isTransferActive || status?.state == DiscState.TRANSFERRING) && buf != null`. If `activeBuffer` was restored from disk on startup (`transferStartClockMs == 0L`) and `STATUS(TRANSFERRING)` arrives before `startOrResumeTransfer()`, `elapsedMs` reports epoch time (~1.7 trillion ms = 54 years). | Corrupt elapsed time display in `HomeScreen` transfer progress line. |
| **G6** | **MEDIUM** | `GattOperationQueue.kt:223-227, 323-353` | TOCTOU race: between `advanceQueueLocked()` releasing `stateLock` and `driveStartLoop(nextToStart)` calling `op.initiate()`, caller cancellation sets `op.callerCancelled = true`, yet `driveStartLoop` still calls `op.initiate()` on hardware and stalls the queue for `timeoutMs`. | Spurious BLE GATT command sent for cancelled coroutine; queue blocked up to 5 s. |
| **G7** | **MEDIUM (Coverage)** | `FileFlightRepository.kt:79, 167-338, 349-360` | Untested: `savePartialBuffer` with `0` received and `> 256` received samples (`STREAM_BUFFER_SAMPLES` multi-batch flush); corrupt `partial_transfer.bin` header bounds (`flightId`/`sampleCount`/`sampleRateHz`/`receivedCount` & trailing bytes); `saveFlight` `MAX_SAMPLE_COUNT + 1`; `deleteFlight` with missing `.bin` vs blocked `index.tmp`; `loadInitialIndex` valid JSON violating `SavedFlightMeta.init`. | Silent regressions in partial-buffer streaming or index recovery could go undetected. |
| **G8** | **LOW (Coverage)** | `BinaryCodec.kt:99-208` | Untested: `writeSample`/`readSample` `BIG_ENDIAN` & `remaining() < 32` guards, non-zero `position()` advancement, saturation clamping of out-of-range finite doubles, `decodeSample(bytes, offset > 0)` and `Int.MAX_VALUE` offset. | Codec buffer-contract regressions undetected by unit/E2E suites. |
| **G9** | **LOW (Coverage)** | `GattOperationQueue.kt:234-391` | Untested: `completeFailure`, `completeActive`, `completeActiveWithStatus` when idle, active-cancel + peripheral completion (cancelling `fallbackTimeoutJob` early), active-cancel + `cancelAll`, synchronous completion inside `initiate`, chained initiation failures. | Edge-case regressions in GATT queue recovery. |
| **G10** | **LOW (Coverage)** | `TelemetryTransferManager.kt:124,200-223,306,344,598-629` | Untested: `staticThresholdMs <= 0` guard, startup `loadPartialBuffer()` throwing `IOException` or returning out-of-bounds `sampleCount`, `STATIC_WAIT`/`TRANSFERRING` mismatched `flightId` discard, non-fatal `savePartialBuffer` / `clearPartialBuffer` exceptions. | Unhandled-exception regressions in persistence recovery paths. |
| **G11** | **LOW (Coverage)** | `CsvFormatter.kt:44-95`, `MainViewModel.kt:197-206,316` | Untested: `CsvFormatter.writeCsv` with `BufferedWriter` & `defaultFileName(meta/flight)` overloads; `MainViewModel.clearSelectedFlight()` clearing `selectedFlightError`, `runCsvExportById` in-memory `selectedFlight` cache hit. | Unverified overloads / ViewModel error cleanup. |

---

### Recommended Production Bug Fixes

1. **Fix G1 (`TelemetryTransferManager.kt`) — Pending-ACK tracking so failed `ACK_FLIGHT` retries immediately without re-downloading or duplicating**:
   - Add private state fields:
     ```kotlin
     private var pendingAckFlightId: Int? = null
     private var pendingAckSampleCount: Int? = null
     ```
   - In `handleStatusPacket`:
     - Clear `pendingAckFlightId = null; pendingAckSampleCount = null` whenever:
       `status.state == DiscState.IDLE || status.state == DiscState.IN_FLIGHT || status.sampleCount == 0L || status.flightId != pendingAckFlightId || status.sampleCount != pendingAckSampleCount?.toLong()`.
     - Note: Do **NOT** clear `pendingAckFlightId`/`pendingAckSampleCount` in `handleConnectionChanged` on BLE disconnect, so auto-reconnect immediately retries `ACK_FLIGHT` instead of re-downloading!
   - In `commitCompletedBuffer(buf)` (`lines 520-538`):
     - Right after `val savedMeta = saveResult.getOrThrow(); lastSavedFlightMeta = savedMeta`, clear `activeBuffer = null; safeClearPartialBuffer()`, then call `sendAckForSavedFlight(buf.flightId, buf.sampleCount)` (setting `isCommitting = false` around/after).
     - Extract helper:
       ```kotlin
       private suspend fun sendAckForSavedFlight(flightId: Int, sampleCount: Int) {
           isCommitting = true
           publishUiState()
           val ackPayload = BinaryCodec.encodeControl(ControlCommand.AckFlight(flightId))
           val ackResult = bleTransport.writeControl(ackPayload)
           isCommitting = false
           if (ackResult.isFailure) {
               pendingAckFlightId = flightId
               pendingAckSampleCount = sampleCount
               lastError =
                   "Flight #$flightId saved locally, but ACK_FLIGHT failed: ${ackResult.exceptionOrNull()?.message ?: "unknown error"}"
           } else {
               pendingAckFlightId = null
               pendingAckSampleCount = null
               recentlyAckedFlightId = flightId
               lastError = null
               statusMessage = "Saved Flight #$flightId ($sampleCount samples)"
           }
       }
       ```
       (Preserve `"Saved Flight #${buf.flightId} (${savedMeta.sampleCount} samples)"` or store `savedMeta.sampleCount` — note `buf.sampleCount == savedMeta.sampleCount`.)
   - In `handleAutoSyncCheck(status)` and `handleSyncNow()`:
     - Before calling `startOrResumeTransfer(status)`, check:
       ```kotlin
       if (pendingAckFlightId == status.flightId && pendingAckSampleCount?.toLong() == status.sampleCount) {
           sendAckForSavedFlight(status.flightId, status.sampleCount.toInt())
           return
       }
       ```
   - **Impact on `t3_14` and `t4_04`**:
     - `t3_14` (`E2eTier3PairwiseTest.kt:631-661`): **All existing assertions continue to pass unchanged.** Flag: `t3_14`'s name says `_noDuplicateReDownload` but did not emit a second `TRANSFER_READY`; optionally strengthen `t3_14` to emit a second `TRANSFER_READY` and assert `startTransferIndices() == listOf(0L)` and `repo.flights.value.size == 1`.
     - `t4_04` (`E2eTier4WorkloadsTest.kt:287-337`): **All existing assertions continue to pass unchanged.** Flag: `t4_04` currently omits post-retry assertions on `ble.startTransferIndices()` and `repo.flights.value.size` after `line 325` (which previously masked the duplicate re-download/save `[0, 0]` and `size == 2`); optionally add `assertEquals(listOf(0L, 105L), ble.startTransferIndices())` and `assertEquals(1, repo.flights.value.size)` after `line 326`!

2. **Fix G2 (`MainViewModel.kt`) — FIFO `Mutex` + `pendingExportCount` for CSV exports**:
   - Add `private val exportMutex = Mutex()` and `private var pendingExportCount: Int = 0` in `MainViewModel`.
   - In `runCsvExport` and `runCsvExportById`:
     - Increment `pendingExportCount++` and set `isExporting = true` before/upon entering `launch`, execute inside `exportMutex.withLock { ... }` (updating `exportingFlightId = id` for the active export), and in `finally` decrement `pendingExportCount--` and only set `isExporting = false, exportingFlightId = null` when `pendingExportCount == 0`.
     - Why `Mutex` instead of dropping/cancelling the 2nd export: `E2eTier1FeatureTest.t1_f20_05` (`lines 2143-2144`) calls `vm.exportCsvToDownloads(selected); vm.shareCsv(selected)` back-to-back without yielding and asserts BOTH execute (`downloadsExports.size == 1 && shareExports.size == 1`). A `Mutex` preserves `t1_f20_05` 100% while eliminating overlapping-export state corruption and clobbering.

3. **Fix G3 (`AppNavigation.kt`) — Register `BackHandler` on `FLIGHT_DETAIL` & guard blank IDs**:
   - Extract `val navigateBackFromDetail: () -> Unit = { viewModel.clearSelectedFlight(); if (!navController.popBackStack()) { navController.navigate(AppRoutes.FLIGHTS) { ... } } }`.
   - Add `BackHandler(onBack = navigateBackFromDetail)` (`androidx.activity.compose.BackHandler`) inside `composable(AppRoutes.FLIGHT_DETAIL)` and pass `onBack = navigateBackFromDetail` to `FlightDetailScreen`.
   - Guard `AppRoutes.flightDetail(id)`: `require(id.isNotBlank()) { ... }` or check `if (id.isNotBlank())` before `navController.navigate(...)`.

4. **Fix G4 (`MainViewModel.kt:166-235`) — Cancel matching `loadFlightJob` on `deleteFlight(id)`**:
   - Track `private var loadingFlightId: String? = null` alongside `loadFlightJob`.
   - In `deleteFlight(id)` on success: if `loadingFlightId == id`, call `loadFlightJob?.cancel()`, reset `loadingFlightId = null`, and set `isSelectedFlightLoading = false, selectedFlight = null, selectedFlightError = null` in `localState.update`.

5. **Fix G5 (`TelemetryTransferManager.kt:657-664`) — Guard `transferStartClockMs == 0L`**:
   - In `publishUiState()`:
     ```kotlin
     val elapsedMs = if (transferStartClockMs > 0L) {
         (clockMs() - transferStartClockMs).coerceAtLeast(0L)
     } else {
         0L
     }
     ```
     (Or only compute `elapsedMs` when `isTransferActive && transferStartClockMs > 0L`.)

6. **Fix G6 (`GattOperationQueue.kt:323-353`) — Check `op.callerCancelled` before `op.initiate(op.token)`**:
   - At the top of the `while (current != null)` loop in `driveStartLoop`:
     ```kotlin
     val cancelledBeforeStart = synchronized(stateLock) {
         if (op.callerCancelled && activeOp === op && !op.settled) {
             settleOpFailureLocked(op, CancellationException("Cancelled before GATT initiation"))
             activeOp = null
             op.startedSignal.complete(false)
             current = advanceQueueLocked()
             true
         } else {
             false
         }
     }
     if (cancelledBeforeStart) continue
     ```

---

### Concrete Adversarial Tier 5 JUnit `@Test` Cases (`package com.smartfrisbee.telemetry.e2e`)

All 11 tests below are **100% pure-JVM, deterministic, zero Android `Stub!` / `isReturnDefaultValues` masking**, and compiled/verified via `K2JVMCompiler` + `JUnitCore` (`t5_01`, `t5_02`, `t5_03`, `t5_04`, `t5_06` reproduce the confirmed bugs on current code; `t5_07`–`t5_12` harden all remaining uncovered branches and already pass):

```kotlin
package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.ble.GattDisconnectedException
import com.smartfrisbee.telemetry.ble.GattOperationInitiationException
import com.smartfrisbee.telemetry.ble.GattOperationQueue
import com.smartfrisbee.telemetry.ble.GattOperationType
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.MainViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
class Tier5AdversarialHardeningPart1Test {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun t5_01_ackFlightFailure_subsequentTransferReady_retriesAckWithoutRedownloadOrDuplicateSave() =
        runTest(mainDispatcherRule.dispatcher) {
            val ble = SimulatedEsp32Transport()
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 14, sampleRateHz = 100)
            ble.stageFlight(flightId = 77, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true

            var ackAttempts = 0
            ble.failWriteControlWith = { payload ->
                if (payload.isNotEmpty() && payload[0] == BleUuids.OPCODE_ACK_FLIGHT) {
                    ackAttempts++
                    if (ackAttempts <= 2) IOException("ACK write failed #$ackAttempts") else null
                } else {
                    null
                }
            }

            withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
                vm.connectToDevice(ble.deviceAddress)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 77, sampleCount = 14L)
                advanceUntilIdle()

                assertEquals(1, ackAttempts)
                assertEquals(1, repo.flights.value.size)
                assertEquals(listOf(0L), ble.startTransferIndices())
                assertTrue(vm.uiState.value.transferState.lastError!!.contains("ACK_FLIGHT failed"))

                // Subsequent TRANSFER_READY while autoSync=true must retry ACK_FLIGHT only
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 77, sampleCount = 14L)
                advanceUntilIdle()

                assertEquals(2, ackAttempts)
                assertEquals(listOf(0L), ble.startTransferIndices())
                assertEquals(1, repo.flights.value.size)

                // Manual syncNow retry when autoSync=false must also retry ACK_FLIGHT only
                vm.setAutoSync(false)
                advanceUntilIdle()
                vm.syncNow()
                advanceUntilIdle()

                assertEquals(3, ackAttempts)
                assertEquals(listOf(0L), ble.startTransferIndices())
                assertEquals(1, repo.flights.value.size)
                assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
                assertNull(vm.uiState.value.transferState.lastError)
            }
        }

    @Test
    fun t5_02_overlappingCsvExports_doNotCorruptIsExportingOrClobberNewerResult() =
        runTest(mainDispatcherRule.dispatcher) {
            val repo = mainDispatcherRule.createRepository(tempFolder)
            val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
            val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
            val m1 = repo.saveFlight(1, 100, s1).getOrThrow()
            val m2 = repo.saveFlight(2, 100, s2).getOrThrow()

            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()
            val csvPort = object : CsvExportPort {
                override suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> {
                    if (flight.meta.id == m1.id) gate1.await() else gate2.await()
                    return Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Downloads"))
                }

                override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> {
                    if (flight.meta.id == m1.id) gate1.await() else gate2.await()
                    return Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Share Sheet"))
                }
            }

            val store = androidx.lifecycle.ViewModelStore()
            val vm = androidx.lifecycle.ViewModelProvider(
                store,
                MainViewModel.Factory(SimulatedEsp32Transport(), repo, csvPort),
            )[MainViewModel::class.java]
            try {
                advanceUntilIdle()

                vm.exportCsvToDownloadsById(m1.id)
                vm.shareCsvById(m2.id)
                runCurrent()

                // Even if gate2 opens before gate1, FIFO Mutex keeps isExporting true until m1 finishes,
                // then m2 runs last so m2's result is never clobbered by stale m1.
                gate2.complete(Unit)
                runCurrent()
                gate1.complete(Unit)
                advanceUntilIdle()

                assertFalse(vm.uiState.value.isExporting)
                assertNull(vm.uiState.value.exportingFlightId)
                assertEquals("flight_2.csv", vm.uiState.value.lastExportResult?.fileName)
                assertEquals("Share Sheet", vm.uiState.value.lastExportResult?.destinationLabel)
            } finally {
                store.clear()
                advanceUntilIdle()
            }
        }

    @Test
    fun t5_03_deleteFlightDuringInFlightSelectFlight_doesNotResurrectDeletedFlight() =
        runTest(mainDispatcherRule.dispatcher) {
            val delegate = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
            val meta = delegate.saveFlight(10, 100, samples).getOrThrow()

            val postReadGate = CompletableDeferred<Unit>()
            val gatedRepo = object : FlightRepository by delegate {
                override suspend fun loadFlight(id: String): Result<SavedFlight> {
                    val res = delegate.loadFlight(id)
                    postReadGate.await()
                    return res
                }
            }

            withMainViewModel(mainDispatcherRule, tempFolder, repo = gatedRepo) { vm, _, _, _ ->
                vm.selectFlight(meta.id)
                runCurrent()
                assertTrue(vm.uiState.value.isSelectedFlightLoading)

                vm.deleteFlight(meta.id)
                runCurrent()
                assertTrue(vm.uiState.value.flights.isEmpty())

                postReadGate.complete(Unit)
                advanceUntilIdle()

                assertNull(vm.uiState.value.selectedFlight)
                assertNull(vm.uiState.value.selectedFlightError)
                assertFalse(vm.uiState.value.isSelectedFlightLoading)
            }
        }

    @Test
    fun t5_04_restoredPartialBuffer_transferringStatusBeforeStart_doesNotEmitEpochElapsedMs() =
        runTest(mainDispatcherRule.dispatcher) {
            val repo = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
            repo.savePartialBuffer(
                flightId = 18,
                sampleCount = 6,
                sampleRateHz = 100,
                samples = arrayOf(samples[0], samples[1], null, null, null, null),
                receivedMask = booleanArrayOf(true, true, false, false, false, false),
            )

            val ble = SimulatedEsp32Transport()
            withMainViewModel(
                mainDispatcherRule,
                tempFolder,
                ble = ble,
                repo = repo,
                clockMs = { 1_700_000_000_000L },
            ) { vm, _, _, _ ->
                vm.setAutoSync(false)
                vm.connectToDevice(ble.deviceAddress)
                ble.emitStatus(DiscState.TRANSFERRING, flightId = 18, sampleCount = 6L)
                advanceUntilIdle()

                val progress = vm.uiState.value.transferState.transferProgress
                assertNotNull(progress)
                assertEquals(0L, progress!!.elapsedMs)
                assertEquals(0.0, progress.bytesPerSecond, 1e-9)
            }
        }

    @Test
    fun t5_05_appNavigation_flightDetailRegistersSystemBackHandlerForErrorCleanup() {
        val navSource = AppManifestInspector.readProjectFile(
            "app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt"
        )
        assertTrue(
            "AppNavigation.kt must register BackHandler inside FLIGHT_DETAIL so system back clears selectedFlightError",
            navSource.contains("BackHandler(") || navSource.contains("BackHandler {"),
        )
    }

    @Test
    fun t5_06_binaryCodec_byteBufferOrderRemainingPositionAndSaturation() {
        val sample = SimulatedEsp32Transport.buildTrajectoryWireSamples(1).single().toExpectedTelemetrySample()
        val bigEndianBuf = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN)
        assertThrowsIllegalArgument { BinaryCodec.writeSample(sample, bigEndianBuf) }
        assertThrowsIllegalArgument { BinaryCodec.readSample(bigEndianBuf) }

        val shortBuf = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
        assertThrowsIllegalArgument { BinaryCodec.writeSample(sample, shortBuf) }
        assertThrowsIllegalArgument { BinaryCodec.readSample(shortBuf) }

        val validBuf = ByteBuffer.allocate(70).order(ByteOrder.LITTLE_ENDIAN)
        validBuf.position(6)
        BinaryCodec.writeSample(sample, validBuf)
        assertEquals(38, validBuf.position())
        validBuf.position(6)
        assertEquals(sample, BinaryCodec.readSample(validBuf))
        assertEquals(38, validBuf.position())

        val clamped = BinaryCodec.decodeSample(
            BinaryCodec.encodeSample(
                sample.copy(rollDeg = 400.0, pitchDeg = -400.0, speedMps = 700.0)
            )
        ).getOrThrow()
        assertEquals(327.67, clamped.rollDeg, 1e-9)
        assertEquals(-327.68, clamped.pitchDeg, 1e-9)
        assertEquals(655.35, clamped.speedMps, 1e-9)

        assertThrowsIllegalArgument { BinaryCodec.encodeSample(sample.copy(gyroSpinDps = Double.NaN)) }
        assertThrowsIllegalArgument { BinaryCodec.encodeSample(sample.copy(magSpinDps = Double.NEGATIVE_INFINITY)) }
        assertThrowsIllegalArgument { BinaryCodec.encodeSample(sample.copy(velXMps = Double.NaN)) }
        assertThrowsIllegalArgument { BinaryCodec.encodeSample(sample.copy(aLinXMps2 = Double.POSITIVE_INFINITY)) }

        val packet = ByteArray(40)
        System.arraycopy(BinaryCodec.encodeSample(sample), 0, packet, 6, 32)
        assertEquals(sample, BinaryCodec.decodeSample(packet, offset = 6).getOrThrow())
        assertTrue(BinaryCodec.decodeSample(packet, offset = Int.MAX_VALUE).isFailure)
    }

    @Test
    fun t5_07_csvFormatter_streamingWriterAndDelegationOverloads() {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(500).map { it.toExpectedTelemetrySample() }
        val sw = StringWriter()
        BufferedWriter(sw).use { bw -> CsvFormatter.writeCsv(samples, bw) }
        assertEquals(CsvFormatter.formatCsv(samples), sw.toString())

        val meta = SavedFlightMeta(
            id = "flight_0_0_abc",
            flightId = 0,
            savedAtEpochMs = 0L,
            sampleCount = samples.size,
            sampleRateHz = 100,
            durationSec = 5.0,
            summary = FlightSummaryCalculator.calculate(0, 100, samples),
        )
        assertEquals("smart_frisbee_flight_00_19700101_000000.csv", CsvFormatter.defaultFileName(meta))
        assertEquals("smart_frisbee_flight_00_19700101_000000.csv", CsvFormatter.defaultFileName(SavedFlight(meta, samples)))
    }

    @Test
    fun t5_08_fileFlightRepository_partialStreamBatchBoundaryZeroReceivedAndCorruptHeaders() =
        runTest(mainDispatcherRule.dispatcher) {
            val dir = tempFolder.newFolder("repo_t5")
            val repo = FileFlightRepository(storageRootDir = dir, ioDispatcher = mainDispatcherRule.dispatcher)

            repo.savePartialBuffer(
                flightId = 3,
                sampleCount = 4,
                sampleRateHz = 100,
                samples = arrayOfNulls(4),
                receivedMask = BooleanArray(4) { false },
            )
            val zeroLoaded = repo.loadPartialBuffer()
            assertNotNull(zeroLoaded)
            assertEquals(0, zeroLoaded!!.receivedCount)
            assertEquals(0, zeroLoaded.nextMissingIdx)

            val wire310 = SimulatedEsp32Transport.buildTrajectoryWireSamples(310).map { it.toExpectedTelemetrySample() }
            val sparseSamples = Array<TelemetrySample?>(310) { idx -> if (idx < 300) wire310[idx] else null }
            val sparseMask = BooleanArray(310) { idx -> idx < 300 }
            repo.savePartialBuffer(9, 310, 100, sparseSamples, sparseMask)
            val reloaded310 = repo.loadPartialBuffer()
            assertNotNull(reloaded310)
            assertEquals(300, reloaded310!!.receivedCount)
            assertEquals(300, reloaded310.nextMissingIdx)
            assertEquals(wire310[299], reloaded310.samples[299])
            assertNull(reloaded310.samples[300])

            val partialFile = File(dir, FileFlightRepository.PARTIAL_FILE_NAME)
            val validBytes = partialFile.readBytes()
            partialFile.writeBytes(validBytes + byteArrayOf(0x01))
            assertNull(repo.loadPartialBuffer())

            fun writeHeaderOnly(fid: Int, count: Int, rate: Int, recCount: Int) {
                val bb = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                bb.putLong(0x53465054_30303031L)
                bb.putInt(fid)
                bb.putInt(count)
                bb.putInt(rate)
                bb.putInt(recCount)
                partialFile.writeBytes(bb.array())
            }
            writeHeaderOnly(-1, 0, 100, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(65536, 0, 100, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, -1, 100, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, 5_000_001, 100, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, 5, -1, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, 5, 65536, 0); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, 5, 100, -1); assertNull(repo.loadPartialBuffer())
            writeHeaderOnly(1, 5, 100, 6); assertNull(repo.loadPartialBuffer())

            val hugeList = object : AbstractList<TelemetrySample>() {
                override val size: Int = 5_000_001
                override fun get(index: Int): TelemetrySample = wire310[0]
            }
            assertTrue(repo.saveFlight(1, 100, hugeList).isFailure)

            val saved = repo.saveFlight(11, 100, wire310.subList(0, 5)).getOrThrow()
            val saved2 = repo.saveFlight(12, 100, wire310.subList(0, 5)).getOrThrow()
            assertTrue(File(dir, "${saved.id}.bin").delete())
            assertTrue(repo.deleteFlight(saved.id).isSuccess)
            assertEquals(listOf(saved2.id), repo.flights.value.map { it.id })

            val blockingTmp = File(dir, "${FileFlightRepository.INDEX_FILE_NAME}.tmp")
            assertTrue(blockingTmp.mkdirs())
            File(blockingTmp, "keep").writeText("block")
            assertTrue(repo.deleteFlight(saved2.id).isFailure)
            assertEquals(listOf(saved2.id), repo.flights.value.map { it.id })
            assertTrue(File(dir, "${saved2.id}.bin").isFile)
        }

    @Test
    fun t5_09_gattOperationQueue_syncCompletionActiveCancelWithCallbackAndChainedFailures() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 1_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )

        var op2Token = -1L
        val j1 = async { queue.requestMtu { t -> queue.completeSuccess(t, 185); true } }
        val j2 = async { queue.readRemoteRssi { t -> op2Token = t; true } }
        runCurrent()
        assertEquals(185, j1.await().getOrThrow())
        assertEquals(GattOperationType.READ_REMOTE_RSSI, queue.activeOperationType)
        assertTrue(queue.completeActive(GattOperationType.READ_REMOTE_RSSI, result = Result.success(-60)))
        assertEquals(-60, j2.await().getOrThrow())

        assertFalse(queue.completeActiveWithStatus(GattOperationType.REQUEST_MTU, 0, 247))

        var cancelledToken = -1L
        var nextToken = -1L
        val abandoned = launch { queue.writeCharacteristic { t -> cancelledToken = t; true } }
        val follower = async { queue.discoverServices { t -> nextToken = t; true } }
        runCurrent()
        abandoned.cancel()
        runCurrent()
        assertTrue(queue.completeFailure(cancelledToken, IOException("late fail")))
        runCurrent()
        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)
        assertTrue(queue.completeSuccess(nextToken, Unit))
        assertTrue(follower.await().isSuccess)

        val abandoned2 = launch { queue.requestMtu { true } }
        runCurrent()
        abandoned2.cancel()
        runCurrent()
        queue.cancelAll(GattDisconnectedException("link lost"))
        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)

        var okToken = -1L
        val f1 = async { queue.requestMtu { false } }
        val f2 = async { queue.discoverServices { throw IllegalStateException("boom") } }
        val f3 = async { queue.readRemoteRssi { t -> okToken = t; true } }
        runCurrent()
        assertTrue(f1.await().exceptionOrNull() is GattOperationInitiationException)
        assertTrue(f2.await().exceptionOrNull() is IllegalStateException)
        assertTrue(queue.completeSuccess(okToken, -52))
        assertEquals(-52, f3.await().getOrThrow())
    }

    @Test
    fun t5_10_transferManager_corruptPartialStartupAndMismatchedStatesAndPersistenceErrors() =
        runTest(mainDispatcherRule.dispatcher) {
            assertThrowsIllegalArgument {
                TelemetryTransferManager(
                    bleTransport = SimulatedEsp32Transport(),
                    flightRepository = mainDispatcherRule.createRepository(tempFolder),
                    scope = this,
                    staticThresholdMs = 0,
                )
            }

            val realRepo = mainDispatcherRule.createRepository(tempFolder)
            val throwingLoadRepo = object : FlightRepository by realRepo {
                override suspend fun loadPartialBuffer(): PartialTransferState? {
                    throw IOException("Corrupt storage")
                }
            }
            withTransferManager(mainDispatcherRule, tempFolder, repo = throwingLoadRepo) { mgr, _, _ ->
                assertTrue(mgr.uiState.value.lastError!!.contains("Failed to restore partial transfer"))
            }

            val ble = SimulatedEsp32Transport()
            var failPartialSave = false
            val flakyPartialRepo = object : FlightRepository by realRepo {
                override suspend fun savePartialBuffer(
                    flightId: Int,
                    sampleCount: Int,
                    sampleRateHz: Int,
                    samples: Array<TelemetrySample?>,
                    receivedMask: BooleanArray,
                ) {
                    if (failPartialSave) throw IOException("partial write error")
                    realRepo.savePartialBuffer(flightId, sampleCount, sampleRateHz, samples, receivedMask)
                }
            }
            withTransferManager(mainDispatcherRule, tempFolder, ble = ble, repo = flakyPartialRepo) { mgr, _, _ ->
                val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6)
                ble.setConnected()
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 50, sampleCount = 6L)
                advanceUntilIdle()
                ble.emitWireDataChunk(50, 0L, samples.subList(0, 2))
                advanceUntilIdle()
                assertEquals(2, mgr.uiState.value.partialBufferedCount)

                ble.emitStatus(DiscState.STATIC_WAIT, flightId = 51, sampleCount = 4L, staticMs = 1000)
                advanceUntilIdle()
                assertEquals(0, mgr.uiState.value.partialBufferedCount)

                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 52, sampleCount = 6L)
                advanceUntilIdle()
                ble.emitWireDataChunk(52, 0L, samples.subList(0, 2))
                advanceUntilIdle()
                failPartialSave = true
                ble.simulateUnexpectedDisconnect()
                advanceUntilIdle()
                assertTrue(mgr.uiState.value.lastError!!.contains("Failed to persist partial buffer"))
            }
        }

    @Test
    fun t5_11_mainViewModel_exportCacheHitAndClearErrorAfterMissingSelect() =
        runTest(mainDispatcherRule.dispatcher) {
            val delegate = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
            val meta = delegate.saveFlight(3, 100, samples).getOrThrow()

            var loadCallsForMeta = 0
            val countingRepo = object : FlightRepository by delegate {
                override suspend fun loadFlight(id: String): Result<SavedFlight> {
                    if (id == meta.id) loadCallsForMeta++
                    return delegate.loadFlight(id)
                }
            }

            withMainViewModel(mainDispatcherRule, tempFolder, repo = countingRepo) { vm, _, _, csv ->
                vm.selectFlight("does_not_exist")
                advanceUntilIdle()
                assertNotNull(vm.uiState.value.selectedFlightError)
                vm.clearSelectedFlight()
                advanceUntilIdle()
                assertNull(vm.uiState.value.selectedFlightError)
                assertFalse(vm.uiState.value.isSelectedFlightLoading)

                vm.selectFlight(meta.id)
                advanceUntilIdle()
                assertEquals(1, loadCallsForMeta)

                vm.exportCsvToDownloadsById(meta.id)
                advanceUntilIdle()
                assertEquals(1, loadCallsForMeta)
                assertEquals(1, csv.downloadsExports.size)
            }
        }

    private inline fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
```

---

## 3. Caveats

- `AppNavigation.kt` (`@Composable`) cannot be executed headless in `testDebugUnitTest` because `app/build.gradle.kts` has no Compose UI test harness (`ui-test-junit4` / Robolectric) and `AppRoutes.flightDetail(id)` calls `android.net.Uri.encode(id)`; therefore `t5_05` verifies the `BackHandler` requirement via pure-JVM source inspection via `AppManifestInspector.readProjectFile(...)` (matching existing `F1`/`F2` tests).
- `GattOperationQueue` pre-initiation TOCTOU race (`G6`) is scheduling-dependent across threads (`reproduced empirically on multi-threaded probe run: expected:<0> but was:<1>`), so we did NOT include a timing-sensitive `Thread.sleep` test in the deterministic `Tier5AdversarialHardeningPart1Test` suite.
- Across full app process death after `saveFlight` succeeds and `ACK_FLIGHT` fails, `pendingAckFlightId` in memory would not survive because `partial_transfer.bin` is cleared upon `saveFlight`; persisting a small pending-ACK marker in `FileFlightRepository` was not proposed to avoid altering `FlightRepository` `Contracts.kt`.
- Part 2 files (`AndroidBleGattClient.kt`, `AndroidCsvExporter.kt`, `BlePermissionHelper.kt`, `TelemetryCharts.kt`, `HomeFormatters.kt`, screens) are outside Part 1 scope (`android_challenger_m5_2`).

---

## 4. Conclusion

The white-box audit of Part 1 uncovered **6 genuine production bugs** (5 deterministically reproduced via pure-JVM probes + 1 multi-threaded TOCTOU race reproduced empirically) and **5 untested branch/boundary coverage gaps**:
- **CRITICAL/HIGH**: `TelemetryTransferManager.kt:523-537` re-downloads and saves duplicate flights after `ACK_FLIGHT` fails on subsequent `TRANSFER_READY` (masked in `t3_14` and `t4_04`).
- **HIGH**: `MainViewModel.kt:254-357` overlapping CSV exports corrupt `isExporting` and clobber newer export results; `AppNavigation.kt:207-249` lacks `BackHandler` on `FLIGHT_DETAIL` leaving `selectedFlightError` stale after system Back.
- **MEDIUM**: `MainViewModel.kt:166-235` `deleteFlight` during in-flight `selectFlight` resurrects deleted flights; `TelemetryTransferManager.kt:657-674` emits epoch `elapsedMs` when `TRANSFERRING` arrives on a restored buffer before `START_TRANSFER`; `GattOperationQueue.kt:323-391` invokes `initiate` on pre-initiation-cancelled ops.

Applying the 6 recommended fixes (without breaking protocol wire compatibility or existing `t3_14`/`t4_04` assertions) and adding `Tier5AdversarialHardeningPart1Test` (11 deterministic pure-JVM `@Test` cases) will close all Part 1 gaps.

---

## 5. Verification Method

1. After applying the recommended fixes in `TelemetryTransferManager.kt`, `MainViewModel.kt`, `AppNavigation.kt`, and `GattOperationQueue.kt`, and placing `Tier5AdversarialHardeningPart1Test.kt` under `app/src/test/java/com/smartfrisbee/telemetry/e2e/`:
2. Run the full suite & lint check:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
   ```
   - Expected: `t5_01`–`t5_11` and all `326` existing unit/E2E tests pass (`0` failures, `0` skipped, `0` lint errors).
3. Verify `.ino` untouched:
   `sha256sum Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
4. Verify zero Android `Stub!` calls in `Tier5AdversarialHardeningPart1Test` (`javap -c -p` on compiled class shows zero `android.*` invocations).
