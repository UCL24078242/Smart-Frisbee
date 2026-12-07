# M3 Iteration 1 Blueprint: `TelemetryTransferManager.kt` & `TelemetryTransferManagerTest.kt`

**Summary**: `TelemetryTransferManager` should be implemented as a pure-Kotlin (zero `android.*` imports) single-consumer `Channel.UNLIMITED` event actor on `scope` that restores any persisted `PartialTransferState` before processing events, enforces strict static-gated transfer and control rules (`TRANSFER_READY && sampleCount in 1..5_000_000`, `DiscState.isStaticControlAllowed`), preserves/resumes partial buffers via `nextMissingIdx`, and commits `ACK_FLIGHT` strictly after `FileFlightRepository.saveFlight` succeeds. `TelemetryTransferManagerTest` should run deterministically on the JVM using `FakeBleTransport`, `FileFlightRepository` injected with `StandardTestDispatcher(testScheduler)`, and a failing-save wrapper covering all 12 test suites below.

---

## 1. Observation

1. **Pure-Kotlin Domain & Interface Contracts** (`app/src/main/java/com/smartfrisbee/telemetry/model/`):
   - `Contracts.kt:6-22`: `BleTransport` exposes `connectionState: StateFlow<BleConnectionState>`, `discoveredDevices: StateFlow<List<DiscoveredBleDevice>>`, `mtu: StateFlow<Int>`, `rssi: StateFlow<Int?>`, `statusPackets: Flow<ByteArray>`, `dataPackets: Flow<ByteArray>`, `setAutoReconnect(enabled: Boolean)`, `suspend fun readStatus(): Result<ByteArray>`, and `suspend fun writeControl(payload: ByteArray): Result<Unit>`.
   - `Contracts.kt:24-46`: `FlightRepository` exposes `flights: StateFlow<List<SavedFlightMeta>>`, `suspend fun saveFlight(flightId: Int, sampleRateHz: Int, samples: List<TelemetrySample>): Result<SavedFlightMeta>`, `suspend fun savePartialBuffer(flightId: Int, sampleCount: Int, sampleRateHz: Int, samples: Array<TelemetrySample?>, receivedMask: BooleanArray)`, `suspend fun loadPartialBuffer(): PartialTransferState?`, and `suspend fun clearPartialBuffer()`.
   - `DiscState.kt:3-18`: `DiscState` defines `IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)`, and `isStaticControlAllowed` (`this == IDLE || this == TRANSFER_READY`).
   - `ControlCommand.kt:3-43`: `ControlCommand.StartTransfer(startIdx: Long)` (`0x01`, 5B), `AckFlight(flightId: Int)` (`0x02`, 3B), `PauseTransfer` (`0x03`, 1B), `Calibrate` (`0x04`, 1B), `ZeroYawVel` (`0x05`, 1B).
   - `TelemetryModels.kt:205-243`: `PartialTransferState` provides `receivedCount`, `nextMissingIdx` (first index where `!receivedMask[i]`, else `sampleCount`), and `isComplete`.
   - `TelemetryModels.kt:279-310`: `TransferProgress` provides `fraction` (clamped `[0f, 1f]`) and `throughputKbPerSec = bytesPerSecond / 1000.0`.
2. **Binary Codec & Storage Guarantees**:
   - `BinaryCodec.kt:16-97`: `decodeStatus(ByteArray): Result<DiscStatus>`, `decodeDataChunk(ByteArray): Result<TelemetryChunk>`, `encodeControl(ControlCommand): ByteArray`.
   - `FileFlightRepository.kt:37-54`: Constructor accepts `ioDispatcher: CoroutineDispatcher = Dispatchers.IO`; defines `private const val MAX_SAMPLE_COUNT: Int = 5_000_000`.
   - `FileFlightRepository.kt:197-223`: `savePartialBuffer(...)` requires `sampleCount in 0..MAX_SAMPLE_COUNT`, `samples.size == sampleCount`, `receivedMask.size == sampleCount`, and `(samples[i] != null) == receivedMask[i]` for every `i`.
   - `FileFlightRepository.kt:111-112, 159-160, 189-190, 332-333`: Explicitly rethrows `CancellationException` before catching general `Exception`.
3. **Protocol & State Machine Specification** (`Android App/ANDROID_BLE_APP_SPEC.md`):
   - Lines 34, 45–52: Default `Auto-Sync: ON`, `Auto-Reconnect` toggle, `STATIC_WAIT` progress bar (`static_ms / threshold`), `TRANSFERRING` progress (`received_samples / sample_count`, elapsed time, `KB/s`), and static-only controls restricted to `IDLE` or `TRANSFER_READY`.
   - Lines 156–167: Static gate waits for `TRANSFER_READY` + `sample_count > 0`, resumes via `START_TRANSFER(next_missing_idx)` on matching `flight_id`, preserves or discards on `IN_FLIGHT` throw interruption, and sends `ACK_FLIGHT` only after local save succeeds.
4. **Peer BLE Client Responsibility** (`.agents/teamwork/android_explorer_m3_2/DISPATCH.md:28`):
   - `AndroidBleGattClient` performs initial `readCharacteristic(STATUS)` during post-connect setup and emits the payload on `statusPackets`.
   - `ModelContractsTest.kt:375, 402-403`: Note that simple test fakes may have `readStatus()` returning zero-filled `ByteArray(12)` (`IDLE`), whereas real emissions arrive via `statusPackets`.
5. **Gradle Test Dependencies** (`app/build.gradle.kts:71-75`):
   - `kotlinx-coroutines-android:1.11.0`, `junit:junit:4.13.2`, `kotlinx-coroutines-test:1.11.0` are already configured.

---

## 2. Logic Chain

1. **Single-Consumer Event Actor for Zero-Race Serialization**:
   - Because `FileFlightRepository.savePartialBuffer` enforces `(samples[i] != null) == receivedMask[i]` across the entire array (`FileFlightRepository.kt:219-223`) and uses `Dispatchers.IO` (`FileFlightRepository.kt:41`), concurrent `DATA` chunk writes or UI commands racing with `savePartialBuffer` would either trigger `IllegalArgumentException` or corrupt snapshots.
   - Routing all `BleTransport` collectors (`connectionState`, `mtu`, `rssi`, `statusPackets`, `dataPackets`) and all user commands (`syncNow`, `pauseTransfer`, `calibrateImu`, `zeroYawVel`, `setAutoSync`, `setAutoReconnect`, `clearError`) into an `UNLIMITED` `Channel<TransferEvent>` consumed by one sequential actor coroutine guarantees strict FIFO ordering, single-writer `_uiState` updates (no lost updates from MTU/RSSI vs chunk progress), and consistent `samples.copyOf()` / `receivedMask.copyOf()` snapshots.
   - Launching the flow collectors with `CoroutineStart.UNDISPATCHED` ensures `statusPackets` and `dataPackets` subscribe synchronously during construction so tests emitting immediately after construction never lose events.
   - Running `restorePersistedPartialBuffer()` inside the actor coroutine *before* iterating `for (event in eventChannel)` guarantees any persisted partial buffer is loaded before the first `STATUS` or `syncNow()` event is evaluated.

2. **Avoiding Duplicate/Stale Initial `readStatus()` on Connect**:
   - Since `AndroidBleGattClient` already emits the initial `STATUS` notification/read on `statusPackets` (Observation 4), `TelemetryTransferManager` should NOT automatically call `bleTransport.readStatus()` on `Connected` (which would cause redundant GATT reads in production and could let a dummy `FakeBleTransport.readStatus()` overwrite state in tests). Expose an explicit `fun refreshStatus()` if UI ever requests a manual poll.
   - Conversely, if a `STATUS` packet arrives slightly before `connectionState` transitions to `Connected`, `STATUS` still updates `currentStatus`, and transitioning to `Connected` triggers `maybeTriggerAutoSync()` on the current status.

3. **Static-Gated Transfer & `MAX_SAMPLE_COUNT` Allocation Guard**:
   - Before allocating `arrayOfNulls<TelemetrySample>(count)` and `BooleanArray(count)`, check `status.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong()` (`5_000_000`, matching `FileFlightRepository.kt:52`). Reject `0L` silently (no transfer) and `> 5_000_000L` with `lastError` and no allocation.
   - Allocate `ActiveBuffer` and set `isTransferActive = true` *before* awaiting `bleTransport.writeControl(StartTransfer(...))` so immediate `DATA` notifications arriving right after `writeControl` are never dropped.

4. **Partial Buffer Preservation, Stale Invalidation & `nextMissingIdx` Resume**:
   - Maintain `activeBuffer` inside the actor.
   - On `STATUS`:
     - If `state == IDLE`: stop active transfer, clear `recentlyAckedFlightId`, and discard any `activeBuffer` + `clearPartialBuffer()`.
     - If `flightId != buf.flightId`: discard stale `activeBuffer` + `clearPartialBuffer()`.
     - If `state in {TRANSFER_READY, TRANSFERRING}` and `sampleCount != buf.sampleCount.toLong()`: discard stale `activeBuffer` + `clearPartialBuffer()`.
     - If `state == IN_FLIGHT` while `isTransferActive` (throw interruption): stop `isTransferActive = false`, persist snapshot if `receivedCount > 0`, never send `ACK_FLIGHT`, and preserve `activeBuffer` so same-`flightId` return to `TRANSFER_READY` resumes from `nextMissingIdx`.
   - On `Connected -> !Connected` (BLE disconnect): stop `isTransferActive = false`, clear `currentStatus = null`, persist snapshot if `activeBuffer != null && receivedCount > 0`, never send `ACK_FLIGHT`, and preserve `activeBuffer`.
   - On `DATA` chunk: ignore if decode fails, `activeBuffer == null`, `!isTransferActive`, `chunk.flightId != buf.flightId`, `chunk.samples.isEmpty()`, or index out of `0 until buf.sampleCount`. Mark only unseen indices (`!buf.receivedMask[idx]`) so duplicates are strictly idempotent.

5. **Verified Commit & `ACK_FLIGHT` Ordering**:
   - Only when `buf.receivedCount == buf.sampleCount` and all `0 until buf.sampleCount` entries are non-null:
     1. Call `flightRepository.saveFlight(...)`.
     2. If `saveFlight` fails -> set `lastError`, persist partial buffer, keep `activeBuffer` intact, NEVER send `ACK_FLIGHT`.
     3. Only after `saveFlight` succeeds -> send `writeControl(BinaryCodec.encodeControl(ControlCommand.AckFlight(buf.flightId)))`, set `recentlyAckedFlightId = buf.flightId` (guards against trailing stale `TRANSFER_READY` before ESP32 enters `IDLE`), update `lastSavedFlightMeta`, clear `activeBuffer` and `clearPartialBuffer()`.

6. **Deterministic JVM Testing with `FileFlightRepository`**:
   - Because `FileFlightRepository` defaults `ioDispatcher` to `Dispatchers.IO` (`FileFlightRepository.kt:41`), passing `ioDispatcher = StandardTestDispatcher(testScheduler)` in `TelemetryTransferManagerTest` ties disk I/O to the `runTest` scheduler so `advanceUntilIdle()` deterministically completes all partial saves, loads, and flight commits without sleeps or thread flakiness.

---

## 3. Exact Blueprint

### 3.1 `app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt`

#### Imports (Strictly Pure Kotlin — ZERO `android.*`)
```kotlin
package com.smartfrisbee.telemetry.transfer

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
```

#### Public UI State Model
```kotlin
data class TransferUiState(
    val connectionState: BleConnectionState = BleConnectionState.Disconnected,
    val mtu: Int = 23,
    val rssi: Int? = null,
    val currentStatus: DiscStatus? = null,
    val autoSyncEnabled: Boolean = true,
    val autoReconnectEnabled: Boolean = true,
    val transferProgress: TransferProgress? = null,
    val partialBufferedCount: Int = 0,
    val staticWaitProgressFraction: Float = 0f,
    val isStaticControlAllowed: Boolean = false,
    val isManualSyncAllowed: Boolean = false,
    val lastSavedFlightMeta: SavedFlightMeta? = null,
    val lastError: String? = null,
    val statusMessage: String? = null,
)
```

#### Class Signature, Constants & Event Types
```kotlin
class TelemetryTransferManager(
    private val bleTransport: BleTransport,
    private val flightRepository: FlightRepository,
    private val scope: CoroutineScope,
    private val staticThresholdMs: Int = DEFAULT_STATIC_THRESHOLD_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val DEFAULT_STATIC_THRESHOLD_MS: Int = 4000
        const val MAX_SAMPLE_COUNT: Int = 5_000_000
        private const val PARTIAL_PERSIST_INTERVAL_SAMPLES: Int = 32
    }

    private sealed interface Event {
        data class ConnectionChanged(val state: BleConnectionState) : Event
        data class MtuChanged(val mtu: Int) : Event
        data class RssiChanged(val rssi: Int?) : Event
        data class StatusPacket(val bytes: ByteArray) : Event
        data class DataPacket(val bytes: ByteArray) : Event
        data object SyncNow : Event
        data object PauseTransfer : Event
        data object CalibrateImu : Event
        data object ZeroYawVel : Event
        data class SetAutoSync(val enabled: Boolean) : Event
        data class SetAutoReconnect(val enabled: Boolean) : Event
        data object RefreshStatus : Event
        data object ClearError : Event
        data object ClearStatusMessage : Event
    }

    private class ActiveBuffer(
        val flightId: Int,
        val sampleCount: Int,
        var sampleRateHz: Int,
        val samples: Array<TelemetrySample?>,
        val receivedMask: BooleanArray,
        var receivedCount: Int,
        var samplesSincePersist: Int = 0,
    ) {
        fun nextMissingIdx(): Int {
            for (i in 0 until sampleCount) {
                if (!receivedMask[i]) return i
            }
            return sampleCount
        }

        fun isComplete(): Boolean =
            sampleCount > 0 &&
                receivedCount == sampleCount &&
                samples.all { it != null } &&
                receivedMask.all { it }
    }
```

#### Internal State & Initialization
- `init { require(staticThresholdMs > 0) { "staticThresholdMs must be > 0, got $staticThresholdMs" } }`
- Actor state (exclusively read/written inside the single actor coroutine):
  - `connectionState`: initialized to `bleTransport.connectionState.value`
  - `mtu`: initialized to `bleTransport.mtu.value`
  - `rssi`: initialized to `bleTransport.rssi.value`
  - `currentStatus: DiscStatus? = null`
  - `autoSyncEnabled: Boolean = true`
  - `autoReconnectEnabled: Boolean = true`
  - `activeBuffer: ActiveBuffer? = null`
  - `isTransferActive: Boolean = false`
  - `isCommitting: Boolean = false`
  - `recentlyAckedFlightId: Int? = null`
  - `transferStartClockMs: Long = 0L`
  - `sessionSamplesReceived: Int = 0`
  - `lastSavedFlightMeta: SavedFlightMeta? = null`
  - `lastError: String? = null`
  - `statusMessage: String? = null`
- `_uiState = MutableStateFlow(TransferUiState(connectionState = connectionState, mtu = mtu, rssi = rssi))`
- `val uiState: StateFlow<TransferUiState> = _uiState.asStateFlow()`
- `private val eventChannel = Channel<Event>(Channel.UNLIMITED)`
- In `init`:
  1. Launch actor coroutine (`scope.launch(start = CoroutineStart.UNDISPATCHED)`):
     - `restorePersistedPartialBuffer()`
     - `publishUiState()`
     - `for (event in eventChannel) { handleEvent(event); publishUiState() }`
  2. Launch 5 `UNDISPATCHED` collectors forwarding `connectionState`, `mtu`, `rssi`, `statusPackets`, `dataPackets` via `eventChannel.trySend(...)`.
- Public methods (`Unit`): `syncNow()`, `pauseTransfer()`, `calibrateImu()`, `zeroYawVel()`, `setAutoSync(enabled: Boolean)`, `setAutoReconnect(enabled: Boolean)`, `refreshStatus()`, `clearError()`, `clearStatusMessage()` — each calls `eventChannel.trySend(...)`.

#### Exact Handler Logic
1. **`restorePersistedPartialBuffer()`**:
   - `val restored = try { flightRepository.loadPartialBuffer() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { lastError = ...; null }`
   - If `restored != null`:
     - If `restored.sampleCount !in 1..MAX_SAMPLE_COUNT`: call `safeClearPartialBuffer()`.
     - Else build `ActiveBuffer` from `restored.samples.toTypedArray()`, `restored.receivedMask.toBooleanArray()`, `receivedCount = restored.receivedCount`.
2. **`handleConnectionChanged(newState)`**:
   - `val wasConnected = connectionState.isConnected`
   - `connectionState = newState`
   - If `wasConnected && !newState.isConnected`:
     - `isTransferActive = false`
     - `recentlyAckedFlightId = null`
     - `currentStatus = null`
     - `activeBuffer?.let { if (it.receivedCount > 0) persistPartialSnapshot(it) }`
     - `statusMessage = "BLE ${newState.label}"`
   - Else if `!wasConnected && newState.isConnected`:
     - `statusMessage = "Connected to ${newState.deviceName ?: newState.address.ifBlank { "Smart Frisbee" }}"`
     - `currentStatus?.let { handleAutoSyncCheck(it) }`
3. **`handleStatusPacket(bytes)`**:
   - Decode via `BinaryCodec.decodeStatus(bytes)`. On failure: `lastError = ...`, return.
   - `currentStatus = status`
   - Clear `recentlyAckedFlightId` if `status.state == DiscState.IDLE || status.state == DiscState.IN_FLIGHT || status.sampleCount == 0L || status.flightId != recentlyAckedFlightId`.
   - Switch on `status.state`:
     - `DiscState.IDLE`:
       - `isTransferActive = false`
       - Discard `activeBuffer` + `safeClearPartialBuffer()` if non-null.
     - `DiscState.IN_FLIGHT`:
       - If `activeBuffer != null && activeBuffer!!.flightId != status.flightId`:
         - `isTransferActive = false`
         - Discard stale `activeBuffer` + `safeClearPartialBuffer()`.
       - Else if `isTransferActive`:
         - `isTransferActive = false`
         - `activeBuffer?.let { if (it.receivedCount > 0) persistPartialSnapshot(it) }`
         - Never send `ACK_FLIGHT`.
         - `statusMessage = "Throw detected — partial transfer preserved"`
     - `DiscState.STATIC_WAIT`:
       - `isTransferActive = false`
       - If `activeBuffer != null && activeBuffer!!.flightId != status.flightId`:
         - Discard stale `activeBuffer` + `safeClearPartialBuffer()`.
     - `DiscState.TRANSFER_READY`:
       - If `activeBuffer != null && (activeBuffer!!.flightId != status.flightId || activeBuffer!!.sampleCount != status.sampleCount.toIntOrNullSafe())`:
         - Discard stale `activeBuffer` + `safeClearPartialBuffer()`.
       - If `status.sampleCount == 0L`:
         - `isTransferActive = false`
       - Else if `status.sampleCount > MAX_SAMPLE_COUNT.toLong()`:
         - `isTransferActive = false`
         - `lastError = "Flight #${status.flightId} sampleCount (${status.sampleCount}) exceeds limit ($MAX_SAMPLE_COUNT)"`
       - Else:
         - `handleAutoSyncCheck(status)`
     - `DiscState.TRANSFERRING`:
       - If `activeBuffer != null && (activeBuffer!!.flightId != status.flightId || activeBuffer!!.sampleCount != status.sampleCount.toIntOrNullSafe())`:
         - `isTransferActive = false`
         - Discard stale `activeBuffer` + `safeClearPartialBuffer()`.
       - Else if `activeBuffer != null`:
         - `activeBuffer!!.sampleRateHz = status.sampleRateHz`
     - `DiscState.UNKNOWN`:
       - `isTransferActive = false`
4. **`handleAutoSyncCheck(status)`**:
   - Trigger `startOrResumeTransfer(status)` ONLY if:
     `connectionState.isConnected && status.state == DiscState.TRANSFER_READY && status.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong() && autoSyncEnabled && !isTransferActive && !isCommitting && recentlyAckedFlightId != status.flightId`.
5. **`startOrResumeTransfer(status)`**:
   - Validate `connectionState.isConnected`, `status.state == DiscState.TRANSFER_READY`, `status.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong()`, `!isCommitting`.
   - Reuse `activeBuffer` if `flightId == status.flightId && sampleCount == status.sampleCount.toInt()`; otherwise `safeClearPartialBuffer()` and allocate `ActiveBuffer(flightId, count, sampleRateHz, arrayOfNulls(count), BooleanArray(count), 0)`.
   - If `buf.isComplete()`: call `commitCompletedBuffer(buf)` and return.
   - Compute `val startIdx = buf.nextMissingIdx()`.
   - Set `isTransferActive = true`, `transferStartClockMs = clockMs()`, `sessionSamplesReceived = 0`, `publishUiState()`.
   - Send `bleTransport.writeControl(BinaryCodec.encodeControl(ControlCommand.StartTransfer(startIdx.toLong())))`.
   - On failure: `isTransferActive = false`, set `lastError` (keep `activeBuffer` intact!).
   - On success: `lastError = null`, set `statusMessage`.
6. **`handleDataPacket(bytes)`**:
   - Decode via `BinaryCodec.decodeDataChunk(bytes)`. On failure: `lastError = ...`, return.
   - `val buf = activeBuffer ?: return`
   - If `!isTransferActive || chunk.flightId != buf.flightId || chunk.samples.isEmpty()` -> return.
   - For `(i, sample)` in `chunk.samples.withIndex()`:
     - `val idxLong = chunk.firstIdx + i.toLong()`
     - If `idxLong !in 0L until buf.sampleCount.toLong()` -> continue.
     - `val idx = idxLong.toInt()`
     - If `!buf.receivedMask[idx]`:
       - `buf.receivedMask[idx] = true`
       - `buf.samples[idx] = sample`
       - `buf.receivedCount++`
       - `buf.samplesSincePersist++`
       - `sessionSamplesReceived++`
   - If `buf.isComplete()`:
     - `commitCompletedBuffer(buf)`
   - Else if `buf.samplesSincePersist >= PARTIAL_PERSIST_INTERVAL_SAMPLES`:
     - `persistPartialSnapshot(buf)`
     - `buf.samplesSincePersist = 0`
7. **`commitCompletedBuffer(buf)`**:
   - Verify `buf.isComplete()` (all `0 .. sampleCount - 1` non-null and masked `true`). If not, return without saving or ACKing.
   - `isTransferActive = false`
   - `isCommitting = true`
   - `publishUiState()`
   - Build `val samplesList = List(buf.sampleCount) { idx -> buf.samples[idx]!! }`.
   - Call `val saveResult = flightRepository.saveFlight(buf.flightId, buf.sampleRateHz, samplesList)`.
   - If `saveResult.isFailure`:
     - `isCommitting = false`
     - `persistPartialSnapshot(buf)`
     - `lastError = "Failed to save flight #${buf.flightId}: ${saveResult.exceptionOrNull()?.message ?: "unknown error"}"`
     - Return (NEVER send `ACK_FLIGHT`!).
   - `val savedMeta = saveResult.getOrThrow()`
   - `lastSavedFlightMeta = savedMeta`
   - `val ackResult = bleTransport.writeControl(BinaryCodec.encodeControl(ControlCommand.AckFlight(buf.flightId)))`
   - `activeBuffer = null`
   - `safeClearPartialBuffer()`
   - `isCommitting = false`
   - If `ackResult.isFailure`:
     - `lastError = "Flight #${buf.flightId} saved locally, but ACK_FLIGHT failed: ${ackResult.exceptionOrNull()?.message ?: "unknown error"}"`
   - Else:
     - `recentlyAckedFlightId = buf.flightId`
     - `lastError = null`
     - `statusMessage = "Saved Flight #${buf.flightId} (${savedMeta.sampleCount} samples)"`
8. **`handleCalibrateImu()` / `handleZeroYawVel()`**:
   - Check `connectionState.isConnected && currentStatus?.state?.isStaticControlAllowed == true`.
   - If false -> set `lastError`, NEVER call `bleTransport.writeControl`.
   - If true -> call `bleTransport.writeControl(BinaryCodec.encodeControl(cmd))`, update `lastError` or `statusMessage`.
9. **`publishUiState()` Calculation**:
   - `staticWaitProgressFraction`:
     - `STATIC_WAIT` -> `(status.staticMs.toFloat() / staticThresholdMs.toFloat()).coerceIn(0f, 1f)`
     - `TRANSFER_READY` or `TRANSFERRING` -> `1f`
     - Otherwise -> `0f`
   - `isStaticControlAllowed = connectionState.isConnected && currentStatus?.state?.isStaticControlAllowed == true`
   - `isManualSyncAllowed = connectionState.isConnected && currentStatus?.state == DiscState.TRANSFER_READY && currentStatus!!.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong() && !isTransferActive && !isCommitting`
   - `transferProgress`:
     - If `(isTransferActive || currentStatus?.state == DiscState.TRANSFERRING) && activeBuffer != null`:
       - `val elapsedMs = (clockMs() - transferStartClockMs).coerceAtLeast(0L)`
       - `val bps = if (elapsedMs > 0L) (sessionSamplesReceived.toDouble() * BleUuids.TELEMETRY_SAMPLE_BYTES) / (elapsedMs.toDouble() / 1000.0) else 0.0`
       - `TransferProgress(buf.flightId, buf.receivedCount, buf.sampleCount, elapsedMs, bps)`
     - Else `null`
   - `partialBufferedCount = activeBuffer?.receivedCount ?: 0`

---

### 3.2 `app/src/test/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManagerTest.kt`

#### Test Doubles
1. **`FakeBleTransport : BleTransport`**:
   - Backed by `MutableStateFlow` for `connectionState`, `discoveredDevices`, `mtu` (default `247`), `rssi`, and `MutableSharedFlow(extraBufferCapacity = 512)` for `statusPackets` & `dataPackets`.
   - Records `writtenControlPayloads: MutableList<ByteArray>`, `autoReconnectHistory: MutableList<Boolean>`.
   - Configurable `writeControlResult: (ByteArray) -> Result<Unit>` and `readStatusResult: () -> Result<ByteArray>`.
   - Helper methods to build spec-compliant LE `STATUS` packets (`emitStatus(...)`) and `DATA` chunk packets (`emitDataChunk(...)`, `emitRawStatus(...)`, `emitRawData(...)`).
2. **`FailingSaveFlightRepository(private val delegate: FlightRepository) : FlightRepository`**:
   - Delegates all calls except `saveFlight(...)`, which returns `Result.failure(IOException("Simulated disk full"))` when `shouldFailSave == true`.

#### Test Cases (12 Deterministic `runTest` Tests with `StandardTestDispatcher(testScheduler)`)
| # | Test Name | Verifies |
|---|---|---|
| 1 | `autoSyncDoesNotTriggerDuringIdleInFlightStaticWaitTranserringOrZeroSamples` | `START_TRANSFER` never sent in `IDLE`, `IN_FLIGHT`, `STATIC_WAIT` (with clamped `staticWaitProgressFraction`), `TRANSFER_READY(sampleCount=0)`, or `TRANSFERRING`. |
| 2 | `autoSyncTriggersOnTransferReadyWithSamplesAndManualSyncHonorsGate` | `autoSyncEnabled=true` sends `START_TRANSFER(0)` on `TRANSFER_READY`; `autoSyncEnabled=false` waits until `syncNow()`; `syncNow()` rejected in non-ready states. |
| 3 | `sampleCountAboveMaxLimitIsRejectedWithoutAllocation` | `sampleCount = 5_000_001L` rejected safely with `lastError` and no `START_TRANSFER` or OOM. |
| 4 | `staticOnlyControlsRejectedOutsideIdleAndTransferReadyAndAcceptedInside` | `calibrateImu()` (`0x04`) & `zeroYawVel()` (`0x05`) rejected when disconnected, `currentStatus==null`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFERRING`, `UNKNOWN`; allowed when connected + `IDLE` or `TRANSFER_READY`. |
| 5 | `bleDisconnectMidTransferPreservesPartialAndResumesAtNextMissingIdxAcrossRestart` | Non-contiguous chunks (`0..2`, `5..6`), disconnect persists to real `FileFlightRepository`, new `TelemetryTransferManager` instance loads partial buffer, reconnect resumes with `START_TRANSFER(3)`, handles duplicate/overlapping samples idempotently, second disconnect resumes at `START_TRANSFER(7)`, completes and ACKs. |
| 6 | `throwInterruptionPreservesPartialAndResumesSameFlightOrDiscardsNewFlight` | `TRANSFERRING -> IN_FLIGHT` preserves partial buffer without `ACK_FLIGHT`; returning to `TRANSFER_READY` with same `flightId` resumes from `nextMissingIdx`; new `flightId` discards stale partial buffer and starts at `0`. |
| 7 | `ackFlightNeverSentWhenSamplesMissingOrSaveFlightFails` | Missing sample prevents `saveFlight` and `ACK_FLIGHT`; when all samples arrive and `FailingSaveFlightRepository` fails `saveFlight`, `ACK_FLIGHT` is NOT sent and partial buffer remains intact; retrying after `shouldFailSave=false` saves flight, sends `ACK_FLIGHT`, and clears partial buffer. |
| 8 | `chunkIngestionIgnoresWrongFlightIdEmptyChunksOutOfRangeAndMalformedPackets` | Wrong `flightId`, 0-sample chunk, OOB `firstIdx` (`0xFFFFFFFFL`, `>= sampleCount`), partial OOB tail, and malformed short packets do not corrupt buffer or stall transfer. |
| 9 | `pauseTransferSendsPauseOpcodeAndPreservesPartialBufferForResume` | `pauseTransfer()` sends `0x03`, persists partial buffer, and `syncNow()` resumes at `nextMissingIdx`. |
| 10 | `sameFlightWithChangedSampleCountDiscardsStalePartialBuffer` | Restored/in-memory partial buffer for `(flightId=30, sampleCount=5)` is discarded if `TRANSFER_READY` reports `(flightId=30, sampleCount=8)` and restarts at `0`. |
| 11 | `trailingStatusAfterAckDoesNotRestartTransferUntilIdleResets` | Stale `TRANSFER_READY` for just-ACKed `flightId` does not re-trigger `START_TRANSFER` until `IDLE` arrives. |
| 12 | `progressThroughputMetricsMtuRssiAutoReconnectAndZeroAndroidImports` | Verifies `clockMs`-based `elapsedMs`, `bytesPerSecond`, `throughputKbPerSec`, `mtu`/`rssi` propagation, `setAutoReconnect`, and reflection/class-import check confirming zero `android.*` references in `TelemetryTransferManager`. |

---

## 4. Caveats

1. **Read-Only Exploration**: No application source or test files were modified during this exploration; verification below covers existing codebase contracts and will be executed once M3 implementation lands.
2. **Peer Coordination with M3_2 (`AndroidBleGattClient`)**: Design assumes `AndroidBleGattClient` emits the initial `STATUS` payload onto `statusPackets` after enabling CCCDs and reading `STATUS`, and cancels pending `GattOperationQueue` operations on disconnect so `writeControl` does not hang indefinitely across disconnects.
3. **Pure-Kotlin Reflection Check**: Test #12 can verify class/field types via Java reflection (`TelemetryTransferManager::class.java`) or `javap`/source grep; Gradle `testDebugUnitTest` runs on the JVM where `android.*` dependencies would fail if unmocked.

---

## 5. Conclusion

The `TelemetryTransferManager` design satisfies Features F12–F16 with zero `android.*` dependencies, strict single-consumer event serialization, `MAX_SAMPLE_COUNT` OOM protection, atomic snapshot persistence via `FileFlightRepository.savePartialBuffer`, deterministic `nextMissingIdx` resume across disconnects and throw interruptions, static-only control gating, and verified-save-before-`ACK_FLIGHT` commit semantics. The 12-case `TelemetryTransferManagerTest` plan exercises every acceptance criterion using a `FakeBleTransport`, real `FileFlightRepository` with `StandardTestDispatcher`, and a failing-save repository wrapper.

---

## 6. Verification Method

Once implemented by the M3 worker:
1. Inspect `app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt` to verify zero `android.*` imports (`grep -n "^import android\."` returns empty).
2. Run in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
   - `./gradlew testDebugUnitTest` (must exit 0, executing all `TelemetryTransferManagerTest` cases)
   - `./gradlew assembleDebug` (must exit 0)
   - `./gradlew lintDebug` (must exit 0)
3. Verify `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` remains unmodified (`git status` / checksum).
