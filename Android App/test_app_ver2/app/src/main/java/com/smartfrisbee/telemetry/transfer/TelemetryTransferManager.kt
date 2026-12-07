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

class TelemetryTransferManager(
    private val bleTransport: BleTransport,
    private val flightRepository: FlightRepository,
    private val scope: CoroutineScope,
    private val staticThresholdMs: Int = DEFAULT_STATIC_THRESHOLD_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val DEFAULT_STATIC_THRESHOLD_MS: Int = 4_000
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

    private var connectionState: BleConnectionState = bleTransport.connectionState.value
    private var mtu: Int = bleTransport.mtu.value
    private var rssi: Int? = bleTransport.rssi.value
    private var currentStatus: DiscStatus? = null
    private var autoSyncEnabled: Boolean = true
    private var autoReconnectEnabled: Boolean = true

    private var activeBuffer: ActiveBuffer? = null
    private var isTransferActive: Boolean = false
    private var isCommitting: Boolean = false
    private var recentlyAckedFlightId: Int? = null
    private var pendingAckFlightId: Int? = null
    private var pendingAckSampleCount: Int? = null

    private var transferStartClockMs: Long = 0L
    private var sessionSamplesReceived: Int = 0

    private var lastSavedFlightMeta: SavedFlightMeta? = null
    private var lastError: String? = null
    private var statusMessage: String? = null

    private val _uiState = MutableStateFlow(
        TransferUiState(
            connectionState = connectionState,
            mtu = mtu,
            rssi = rssi,
        )
    )
    val uiState: StateFlow<TransferUiState> = _uiState.asStateFlow()

    private val eventChannel = Channel<Event>(Channel.UNLIMITED)

    init {
        require(staticThresholdMs > 0) {
            "staticThresholdMs must be > 0, got $staticThresholdMs"
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            restorePersistedPartialBuffer()
            publishUiState()
            for (event in eventChannel) {
                handleEvent(event)
                publishUiState()
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleTransport.connectionState.collect { state ->
                eventChannel.trySend(Event.ConnectionChanged(state))
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleTransport.mtu.collect { value ->
                eventChannel.trySend(Event.MtuChanged(value))
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleTransport.rssi.collect { value ->
                eventChannel.trySend(Event.RssiChanged(value))
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleTransport.statusPackets.collect { payload ->
                eventChannel.trySend(Event.StatusPacket(payload))
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bleTransport.dataPackets.collect { payload ->
                eventChannel.trySend(Event.DataPacket(payload))
            }
        }
    }

    fun syncNow() {
        eventChannel.trySend(Event.SyncNow)
    }

    fun pauseTransfer() {
        eventChannel.trySend(Event.PauseTransfer)
    }

    fun calibrateImu() {
        eventChannel.trySend(Event.CalibrateImu)
    }

    fun zeroYawVel() {
        eventChannel.trySend(Event.ZeroYawVel)
    }

    fun setAutoSync(enabled: Boolean) {
        eventChannel.trySend(Event.SetAutoSync(enabled))
    }

    fun setAutoReconnect(enabled: Boolean) {
        eventChannel.trySend(Event.SetAutoReconnect(enabled))
    }

    fun refreshStatus() {
        eventChannel.trySend(Event.RefreshStatus)
    }

    fun clearError() {
        eventChannel.trySend(Event.ClearError)
    }

    fun clearStatusMessage() {
        eventChannel.trySend(Event.ClearStatusMessage)
    }

    private suspend fun restorePersistedPartialBuffer() {
        val restored = try {
            flightRepository.loadPartialBuffer()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            lastError = "Failed to restore partial transfer: ${e.message ?: "unknown error"}"
            null
        } ?: return

        if (restored.sampleCount !in 1..MAX_SAMPLE_COUNT) {
            safeClearPartialBuffer()
            return
        }

        activeBuffer = ActiveBuffer(
            flightId = restored.flightId,
            sampleCount = restored.sampleCount,
            sampleRateHz = restored.sampleRateHz,
            samples = restored.samples.toTypedArray(),
            receivedMask = restored.receivedMask.toBooleanArray(),
            receivedCount = restored.receivedCount,
        )
    }

    private suspend fun handleEvent(event: Event) {
        when (event) {
            is Event.ConnectionChanged -> handleConnectionChanged(event.state)
            is Event.MtuChanged -> mtu = event.mtu
            is Event.RssiChanged -> rssi = event.rssi
            is Event.StatusPacket -> handleStatusPacket(event.bytes)
            is Event.DataPacket -> handleDataPacket(event.bytes)
            Event.SyncNow -> handleSyncNow()
            Event.PauseTransfer -> handlePauseTransfer()
            Event.CalibrateImu -> handleStaticControl(ControlCommand.Calibrate, "Calibration command sent")
            Event.ZeroYawVel -> handleStaticControl(ControlCommand.ZeroYawVel, "Zero yaw/velocity command sent")
            is Event.SetAutoSync -> handleSetAutoSync(event.enabled)
            is Event.SetAutoReconnect -> handleSetAutoReconnect(event.enabled)
            Event.RefreshStatus -> handleRefreshStatus()
            Event.ClearError -> lastError = null
            Event.ClearStatusMessage -> statusMessage = null
        }
    }

    private suspend fun handleConnectionChanged(newState: BleConnectionState) {
        val wasConnected = connectionState.isConnected
        connectionState = newState

        if (wasConnected && !newState.isConnected) {
            isTransferActive = false
            recentlyAckedFlightId = null
            currentStatus = null
            activeBuffer?.let { buf ->
                if (buf.receivedCount > 0) {
                    persistPartialSnapshot(buf)
                }
            }
            statusMessage = "BLE ${newState.label}"
        } else if (!wasConnected && newState is BleConnectionState.Connected) {
            val label = newState.deviceName ?: newState.address.ifBlank { "Smart Frisbee" }
            statusMessage = "Connected to $label"
            currentStatus?.let { status ->
                handleAutoSyncCheck(status)
            }
        }
    }

    private suspend fun handleStatusPacket(bytes: ByteArray) {
        val statusResult = BinaryCodec.decodeStatus(bytes)
        val status = statusResult.getOrElse { err ->
            lastError = "Malformed STATUS packet: ${err.message ?: "decode failure"}"
            return
        }

        currentStatus = status
        if (status.state == DiscState.IDLE ||
            status.state == DiscState.IN_FLIGHT ||
            status.sampleCount == 0L ||
            status.flightId != recentlyAckedFlightId
        ) {
            recentlyAckedFlightId = null
        }
        if (status.state == DiscState.IDLE ||
            status.state == DiscState.IN_FLIGHT ||
            status.sampleCount == 0L ||
            status.flightId != pendingAckFlightId ||
            status.sampleCount != pendingAckSampleCount?.toLong()
        ) {
            pendingAckFlightId = null
            pendingAckSampleCount = null
        }

        when (status.state) {
            DiscState.IDLE -> {
                isTransferActive = false
                discardActiveBufferIfPresent()
            }

            DiscState.IN_FLIGHT -> {
                val buf = activeBuffer
                if (buf != null && buf.flightId != status.flightId) {
                    isTransferActive = false
                    discardActiveBufferIfPresent()
                } else if (isTransferActive) {
                    isTransferActive = false
                    if (buf != null && buf.receivedCount > 0) {
                        persistPartialSnapshot(buf)
                    }
                    statusMessage = "Throw detected — partial transfer preserved"
                }
            }

            DiscState.STATIC_WAIT -> {
                isTransferActive = false
                val buf = activeBuffer
                if (buf != null && buf.flightId != status.flightId) {
                    discardActiveBufferIfPresent()
                }
            }

            DiscState.TRANSFER_READY -> {
                val buf = activeBuffer
                val expectedCount = status.sampleCount.toIntOrNullSafe()
                if (buf != null &&
                    (buf.flightId != status.flightId ||
                        expectedCount == null ||
                        buf.sampleCount != expectedCount)
                ) {
                    isTransferActive = false
                    discardActiveBufferIfPresent()
                }

                when {
                    status.sampleCount == 0L -> {
                        isTransferActive = false
                    }

                    status.sampleCount > MAX_SAMPLE_COUNT.toLong() -> {
                        isTransferActive = false
                        lastError =
                            "Flight #${status.flightId} sampleCount (${status.sampleCount}) exceeds limit ($MAX_SAMPLE_COUNT)"
                    }

                    else -> {
                        handleAutoSyncCheck(status)
                    }
                }
            }

            DiscState.TRANSFERRING -> {
                val buf = activeBuffer
                val expectedCount = status.sampleCount.toIntOrNullSafe()
                if (buf != null) {
                    if (buf.flightId != status.flightId ||
                        expectedCount == null ||
                        buf.sampleCount != expectedCount
                    ) {
                        isTransferActive = false
                        discardActiveBufferIfPresent()
                    } else {
                        buf.sampleRateHz = status.sampleRateHz
                    }
                }
            }

            DiscState.UNKNOWN -> {
                isTransferActive = false
            }
        }
    }

    private suspend fun handleAutoSyncCheck(status: DiscStatus) {
        if (!connectionState.isConnected ||
            status.state != DiscState.TRANSFER_READY ||
            status.sampleCount !in 1L..MAX_SAMPLE_COUNT.toLong() ||
            !autoSyncEnabled ||
            isTransferActive ||
            isCommitting ||
            recentlyAckedFlightId == status.flightId
        ) {
            return
        }
        if (pendingAckFlightId == status.flightId && pendingAckSampleCount?.toLong() == status.sampleCount) {
            sendAckForSavedFlight(status.flightId, status.sampleCount.toInt())
            return
        }
        startOrResumeTransfer(status)
    }

    private suspend fun handleSyncNow() {
        if (!connectionState.isConnected) {
            lastError = "Cannot sync: BLE device is not connected"
            return
        }
        if (isCommitting || isTransferActive) {
            return
        }
        val buf = activeBuffer
        if (buf != null && buf.isComplete()) {
            commitCompletedBuffer(buf)
            return
        }
        val status = currentStatus
        if (status == null || status.state != DiscState.TRANSFER_READY) {
            lastError = "Cannot sync: disc must be in TRANSFER_READY state"
            return
        }
        if (status.sampleCount == 0L) {
            statusMessage = "No buffered flight samples to sync"
            return
        }
        if (status.sampleCount > MAX_SAMPLE_COUNT.toLong()) {
            lastError =
                "Flight #${status.flightId} sampleCount (${status.sampleCount}) exceeds limit ($MAX_SAMPLE_COUNT)"
            return
        }
        if (pendingAckFlightId == status.flightId && pendingAckSampleCount?.toLong() == status.sampleCount) {
            sendAckForSavedFlight(status.flightId, status.sampleCount.toInt())
            return
        }
        startOrResumeTransfer(status)
    }

    private suspend fun startOrResumeTransfer(status: DiscStatus) {
        if (!connectionState.isConnected ||
            status.state != DiscState.TRANSFER_READY ||
            status.sampleCount !in 1L..MAX_SAMPLE_COUNT.toLong() ||
            isCommitting
        ) {
            return
        }

        val expectedCount = status.sampleCount.toInt()
        val existing = activeBuffer
        val buf = if (existing != null &&
            existing.flightId == status.flightId &&
            existing.sampleCount == expectedCount
        ) {
            existing.sampleRateHz = status.sampleRateHz
            existing
        } else {
            safeClearPartialBuffer()
            ActiveBuffer(
                flightId = status.flightId,
                sampleCount = expectedCount,
                sampleRateHz = status.sampleRateHz,
                samples = arrayOfNulls(expectedCount),
                receivedMask = BooleanArray(expectedCount),
                receivedCount = 0,
            ).also { activeBuffer = it }
        }

        if (buf.isComplete()) {
            commitCompletedBuffer(buf)
            return
        }

        val startIdx = buf.nextMissingIdx()
        isTransferActive = true
        transferStartClockMs = clockMs()
        sessionSamplesReceived = 0
        publishUiState()

        val payload = BinaryCodec.encodeControl(ControlCommand.StartTransfer(startIdx.toLong()))
        val writeResult = bleTransport.writeControl(payload)
        if (writeResult.isFailure) {
            isTransferActive = false
            lastError =
                "Failed to start transfer for flight #${buf.flightId}: ${writeResult.exceptionOrNull()?.message ?: "write failed"}"
        } else {
            lastError = null
            statusMessage = if (startIdx > 0) {
                "Resuming flight #${buf.flightId} from sample $startIdx"
            } else {
                "Transferring flight #${buf.flightId}"
            }
        }
    }

    private suspend fun handleDataPacket(bytes: ByteArray) {
        val chunk = BinaryCodec.decodeDataChunk(bytes).getOrElse { err ->
            lastError = "Malformed DATA chunk: ${err.message ?: "decode failure"}"
            return
        }

        val buf = activeBuffer ?: return
        if (!isTransferActive || chunk.flightId != buf.flightId || chunk.samples.isEmpty()) {
            return
        }

        for ((offset, sample) in chunk.samples.withIndex()) {
            val idxLong = chunk.firstIdx + offset.toLong()
            if (idxLong !in 0L until buf.sampleCount.toLong()) {
                continue
            }
            val idx = idxLong.toInt()
            if (!buf.receivedMask[idx]) {
                buf.receivedMask[idx] = true
                buf.samples[idx] = sample
                buf.receivedCount++
                buf.samplesSincePersist++
                sessionSamplesReceived++
            }
        }

        if (buf.isComplete()) {
            commitCompletedBuffer(buf)
        } else if (buf.samplesSincePersist >= PARTIAL_PERSIST_INTERVAL_SAMPLES) {
            persistPartialSnapshot(buf)
            buf.samplesSincePersist = 0
        }
    }

    private suspend fun commitCompletedBuffer(buf: ActiveBuffer) {
        if (!buf.isComplete()) {
            return
        }

        isTransferActive = false
        isCommitting = true
        publishUiState()

        val samplesList = List(buf.sampleCount) { idx -> buf.samples[idx]!! }
        val saveResult = flightRepository.saveFlight(
            flightId = buf.flightId,
            sampleRateHz = buf.sampleRateHz,
            samples = samplesList,
        )

        if (saveResult.isFailure) {
            isCommitting = false
            persistPartialSnapshot(buf)
            lastError =
                "Failed to save flight #${buf.flightId}: ${saveResult.exceptionOrNull()?.message ?: "unknown error"}"
            return
        }

        val savedMeta = saveResult.getOrThrow()
        lastSavedFlightMeta = savedMeta

        activeBuffer = null
        safeClearPartialBuffer()
        sendAckForSavedFlight(buf.flightId, savedMeta.sampleCount)
    }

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

    private suspend fun handlePauseTransfer() {
        if (!connectionState.isConnected || (!isTransferActive && currentStatus?.state != DiscState.TRANSFERRING)) {
            return
        }
        isTransferActive = false
        activeBuffer?.let { buf ->
            if (buf.receivedCount > 0) {
                persistPartialSnapshot(buf)
            }
        }
        val result = bleTransport.writeControl(BinaryCodec.encodeControl(ControlCommand.PauseTransfer))
        if (result.isFailure) {
            lastError = "Pause transfer failed: ${result.exceptionOrNull()?.message ?: "write failed"}"
        } else {
            lastError = null
            statusMessage = "Transfer paused"
        }
    }

    private suspend fun handleStaticControl(command: ControlCommand, successMessage: String) {
        val state = currentStatus?.state
        if (!connectionState.isConnected || state?.isStaticControlAllowed != true) {
            lastError = "Control disabled: disc must be connected and in IDLE or TRANSFER_READY"
            return
        }
        val result = bleTransport.writeControl(BinaryCodec.encodeControl(command))
        if (result.isFailure) {
            lastError = "Command failed: ${result.exceptionOrNull()?.message ?: "write failed"}"
        } else {
            lastError = null
            statusMessage = successMessage
        }
    }

    private suspend fun handleSetAutoSync(enabled: Boolean) {
        autoSyncEnabled = enabled
        if (enabled) {
            currentStatus?.let { handleAutoSyncCheck(it) }
        }
    }

    private fun handleSetAutoReconnect(enabled: Boolean) {
        autoReconnectEnabled = enabled
        bleTransport.setAutoReconnect(enabled)
    }

    private suspend fun handleRefreshStatus() {
        if (!connectionState.isConnected) {
            return
        }
        val result = bleTransport.readStatus()
        if (result.isSuccess) {
            handleStatusPacket(result.getOrThrow())
        } else {
            lastError = "Failed to read status: ${result.exceptionOrNull()?.message ?: "read failed"}"
        }
    }

    private suspend fun persistPartialSnapshot(buf: ActiveBuffer) {
        try {
            flightRepository.savePartialBuffer(
                flightId = buf.flightId,
                sampleCount = buf.sampleCount,
                sampleRateHz = buf.sampleRateHz,
                samples = buf.samples.copyOf(),
                receivedMask = buf.receivedMask.copyOf(),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            lastError = "Failed to persist partial buffer: ${e.message ?: "unknown error"}"
        }
    }

    private suspend fun discardActiveBufferIfPresent() {
        if (activeBuffer != null) {
            activeBuffer = null
        }
        safeClearPartialBuffer()
    }

    private suspend fun safeClearPartialBuffer() {
        try {
            flightRepository.clearPartialBuffer()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Non-fatal cleanup error
        }
    }

    private fun publishUiState() {
        val status = currentStatus
        val buf = activeBuffer

        val staticProgress = when (status?.state) {
            DiscState.STATIC_WAIT ->
                (status.staticMs.toFloat() / staticThresholdMs.toFloat()).coerceIn(0f, 1f)

            DiscState.TRANSFER_READY,
            DiscState.TRANSFERRING -> 1f

            else -> 0f
        }

        val staticControlAllowed =
            connectionState.isConnected && status?.state?.isStaticControlAllowed == true

        val manualSyncAllowed = connectionState.isConnected &&
            !isTransferActive &&
            !isCommitting &&
            (
                (status?.state == DiscState.TRANSFER_READY &&
                    status.sampleCount in 1L..MAX_SAMPLE_COUNT.toLong()) ||
                    (buf != null && buf.isComplete())
                )

        val progress = if ((isTransferActive || status?.state == DiscState.TRANSFERRING) && buf != null) {
            val elapsedMs = if (transferStartClockMs > 0L) {
                (clockMs() - transferStartClockMs).coerceAtLeast(0L)
            } else {
                0L
            }
            val bps = if (elapsedMs > 0L) {
                (sessionSamplesReceived.toDouble() * BleUuids.TELEMETRY_SAMPLE_BYTES.toDouble()) /
                    (elapsedMs.toDouble() / 1_000.0)
            } else {
                0.0
            }
            TransferProgress(
                flightId = buf.flightId,
                receivedSamples = buf.receivedCount,
                totalSamples = buf.sampleCount,
                elapsedMs = elapsedMs,
                bytesPerSecond = bps,
            )
        } else {
            null
        }

        _uiState.value = TransferUiState(
            connectionState = connectionState,
            mtu = mtu,
            rssi = rssi,
            currentStatus = status,
            autoSyncEnabled = autoSyncEnabled,
            autoReconnectEnabled = autoReconnectEnabled,
            transferProgress = progress,
            partialBufferedCount = buf?.receivedCount ?: 0,
            staticWaitProgressFraction = staticProgress,
            isStaticControlAllowed = staticControlAllowed,
            isManualSyncAllowed = manualSyncAllowed,
            lastSavedFlightMeta = lastSavedFlightMeta,
            lastError = lastError,
            statusMessage = statusMessage,
        )
    }

    private fun Long.toIntOrNullSafe(): Int? =
        if (this in 0L..MAX_SAMPLE_COUNT.toLong()) toInt() else null
}
