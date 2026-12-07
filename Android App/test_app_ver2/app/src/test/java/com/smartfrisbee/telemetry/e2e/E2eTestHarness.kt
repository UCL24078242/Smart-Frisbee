package com.smartfrisbee.telemetry.e2e

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.MainViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.w3c.dom.Element
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class E2eMainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

/**
 * Raw integer wire representation of one 32-byte TelemetrySample record
 * strictly matching ANDROID_BLE_APP_SPEC.md section 4.2.
 */
data class WireSample(
    val timestampMs: Long,
    val rollCdeg: Short = 0,
    val pitchCdeg: Short = 0,
    val yawCdeg: Short = 0,
    val aLinXCms2: Short = 0,
    val aLinYCms2: Short = 0,
    val aLinZCms2: Short = 0,
    val velXCms: Short = 0,
    val velYCms: Short = 0,
    val velZCms: Short = 0,
    val speedCms: Int = 0,
    val magSpinDps: Short = 0,
    val gyroSpinDps: Short = 0,
    val flags: Int = 0,
    val reserved: Int = 0,
) {
    fun toExpectedTelemetrySample(): TelemetrySample {
        val magDps = magSpinDps.toDouble()
        return TelemetrySample(
            timestampMs = timestampMs and 0xFFFFFFFFL,
            rollDeg = rollCdeg.toDouble() / 100.0,
            pitchDeg = pitchCdeg.toDouble() / 100.0,
            yawDeg = yawCdeg.toDouble() / 100.0,
            aLinXMps2 = aLinXCms2.toDouble() / 100.0,
            aLinYMps2 = aLinYCms2.toDouble() / 100.0,
            aLinZMps2 = aLinZCms2.toDouble() / 100.0,
            velXMps = velXCms.toDouble() / 100.0,
            velYMps = velYCms.toDouble() / 100.0,
            velZMps = velZCms.toDouble() / 100.0,
            speedMps = (speedCms and 0xFFFF).toDouble() / 100.0,
            magSpinDps = magDps,
            magSpinRpm = magDps / 6.0,
            magSpinHz = magDps / 360.0,
            gyroSpinDps = gyroSpinDps.toDouble(),
            flags = flags and 0xFFFF,
            reserved = reserved and 0xFFFF,
        )
    }
}

sealed class DecodedControlPayload {
    data class StartTransfer(val startIdx: Long) : DecodedControlPayload()
    data class AckFlight(val flightId: Int) : DecodedControlPayload()
    data object PauseTransfer : DecodedControlPayload()
    data object Calibrate : DecodedControlPayload()
    data object ZeroYawVel : DecodedControlPayload()
    data class Unknown(val raw: ByteArray) : DecodedControlPayload()
}

data class StagedFlight(
    val flightId: Int,
    val sampleRateHz: Int,
    val samples: List<WireSample>,
    val statusFlagsRaw: Int = 0x06,
    val staticMs: Int = 4_000,
)

/**
 * Wire-accurate simulated ESP32 peripheral implementing BleTransport.
 * Encodes STATUS (12B LE) and DATA (6B + N*32B LE) packets directly from raw
 * specification offsets without depending on production BinaryCodec.
 */
class SimulatedEsp32Transport(
    initialMtu: Int = BleUuids.TARGET_MTU,
    initialRssi: Int? = -58,
    val deviceName: String = "SmartFrisbee-ESP32",
    val deviceAddress: String = "AA:BB:CC:DD:EE:FF",
) : BleTransport {

    private val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
    override val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()

    private val _mtu = MutableStateFlow(initialMtu)
    override val mtu: StateFlow<Int> = _mtu.asStateFlow()

    private val _rssi = MutableStateFlow<Int?>(initialRssi)
    override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

    private val _statusPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16_384)
    override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

    private val _dataPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16_384)
    override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

    // Tracked interactions
    var scanStartCount: Int = 0
        private set
    var scanStopCount: Int = 0
        private set
    var explicitDisconnectCount: Int = 0
        private set
    var autoReconnectEnabledState: Boolean = true
        private set
    val connectRequests = mutableListOf<Pair<String, Boolean>>()
    val autoReconnectHistory = mutableListOf<Boolean>()
    val writtenControlPayloads = mutableListOf<ByteArray>()
    val decodedCommands = mutableListOf<DecodedControlPayload>()
    var calibrateCount: Int = 0
        private set
    var zeroYawVelCount: Int = 0
        private set

    // Peripheral simulation configuration
    var autoRespondToCommands: Boolean = false
    var chunkSizeSamples: Int = BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU
    var disconnectAfterSamplesInCurrentStream: Int? = null
    var inFlightAfterSamplesInCurrentStream: Int? = null
    var failWriteControlWith: ((ByteArray) -> Throwable?)? = null
    var readStatusSupplier: (() -> Result<ByteArray>)? = null

    var stagedFlight: StagedFlight? = null
        private set
    var currentState: DiscState = DiscState.IDLE
        private set
    var currentFlagsRaw: Int = 0x06
        private set
    var currentStaticMs: Int = 0
        private set

    override fun startScan() {
        scanStartCount++
        _connectionState.value = BleConnectionState.Scanning
    }

    override fun stopScan() {
        scanStopCount++
        if (_connectionState.value is BleConnectionState.Scanning) {
            _connectionState.value = BleConnectionState.Disconnected
        }
    }

    override fun connect(address: String, autoConnect: Boolean) {
        connectRequests.add(address to autoConnect)
        val matchedName = _discoveredDevices.value.firstOrNull { it.address == address }?.name ?: deviceName
        _connectionState.value = BleConnectionState.Connected(matchedName, address)
        if (_rssi.value == null) {
            _rssi.value = -58
        }
    }

    override fun disconnect() {
        explicitDisconnectCount++
        _connectionState.value = BleConnectionState.Disconnected
    }

    override fun setAutoReconnect(enabled: Boolean) {
        autoReconnectEnabledState = enabled
        autoReconnectHistory.add(enabled)
    }

    override suspend fun readStatus(): Result<ByteArray> {
        readStatusSupplier?.let { return it.invoke() }
        val staged = stagedFlight
        val bytes = encodeStatusPacket(
            stateCode = currentState.code.coerceAtLeast(0),
            flagsRaw = currentFlagsRaw,
            flightId = staged?.flightId ?: 0,
            sampleCount = staged?.samples?.size?.toLong() ?: 0L,
            sampleRateHz = staged?.sampleRateHz ?: 100,
            staticMs = currentStaticMs,
        )
        return Result.success(bytes)
    }

    override suspend fun writeControl(payload: ByteArray): Result<Unit> {
        val copy = payload.copyOf()
        writtenControlPayloads.add(copy)
        val decoded = decodeControlPayload(copy)
        decodedCommands.add(decoded)

        failWriteControlWith?.invoke(copy)?.let { err ->
            return Result.failure(err)
        }

        if (autoRespondToCommands) {
            handleAutoCommand(decoded)
        }
        return Result.success(Unit)
    }

    private fun handleAutoCommand(decoded: DecodedControlPayload) {
        when (decoded) {
            is DecodedControlPayload.StartTransfer -> {
                val staged = stagedFlight ?: return
                currentState = DiscState.TRANSFERRING
                emitStatus(
                    state = DiscState.TRANSFERRING,
                    flagsRaw = staged.statusFlagsRaw,
                    flightId = staged.flightId,
                    sampleCount = staged.samples.size.toLong(),
                    sampleRateHz = staged.sampleRateHz,
                    staticMs = staged.staticMs,
                )

                val start = decoded.startIdx.toInt().coerceIn(0, staged.samples.size)
                val step = chunkSizeSamples.coerceAtLeast(1)
                val disconnectCap = disconnectAfterSamplesInCurrentStream
                val inFlightCap = inFlightAfterSamplesInCurrentStream
                var sentInStream = 0
                var cursor = start

                while (cursor < staged.samples.size) {
                    val remainingInFlight = staged.samples.size - cursor
                    var batchSize = minOf(step, remainingInFlight)
                    if (disconnectCap != null && sentInStream + batchSize > disconnectCap) {
                        batchSize = (disconnectCap - sentInStream).coerceAtLeast(0)
                    }
                    if (inFlightCap != null && sentInStream + batchSize > inFlightCap) {
                        batchSize = (inFlightCap - sentInStream).coerceAtLeast(0)
                    }
                    if (batchSize > 0) {
                        emitWireDataChunk(
                            flightId = staged.flightId,
                            firstIdx = cursor.toLong(),
                            samples = staged.samples.subList(cursor, cursor + batchSize),
                        )
                        cursor += batchSize
                        sentInStream += batchSize
                    }

                    if (disconnectCap != null && sentInStream >= disconnectCap) {
                        disconnectAfterSamplesInCurrentStream = null
                        simulateUnexpectedDisconnect()
                        return
                    }
                    if (inFlightCap != null && sentInStream >= inFlightCap) {
                        inFlightAfterSamplesInCurrentStream = null
                        currentState = DiscState.IN_FLIGHT
                        emitStatus(
                            state = DiscState.IN_FLIGHT,
                            flagsRaw = staged.statusFlagsRaw,
                            flightId = staged.flightId,
                            sampleCount = staged.samples.size.toLong(),
                            sampleRateHz = staged.sampleRateHz,
                            staticMs = 0,
                        )
                        return
                    }
                }
            }

            is DecodedControlPayload.AckFlight -> {
                val staged = stagedFlight
                if (staged != null && staged.flightId == decoded.flightId) {
                    stagedFlight = null
                    currentState = DiscState.IDLE
                    currentStaticMs = 0
                    emitStatus(
                        state = DiscState.IDLE,
                        flagsRaw = currentFlagsRaw and 0xFE,
                        flightId = decoded.flightId,
                        sampleCount = 0L,
                        sampleRateHz = staged.sampleRateHz,
                        staticMs = 0,
                    )
                }
            }

            DecodedControlPayload.PauseTransfer -> {
                val staged = stagedFlight
                if (staged != null) {
                    currentState = DiscState.TRANSFER_READY
                    emitStatus(
                        state = DiscState.TRANSFER_READY,
                        flagsRaw = staged.statusFlagsRaw,
                        flightId = staged.flightId,
                        sampleCount = staged.samples.size.toLong(),
                        sampleRateHz = staged.sampleRateHz,
                        staticMs = staged.staticMs,
                    )
                }
            }

            DecodedControlPayload.Calibrate -> {
                calibrateCount++
                currentFlagsRaw = currentFlagsRaw or 0x04
            }

            DecodedControlPayload.ZeroYawVel -> {
                zeroYawVelCount++
            }

            is DecodedControlPayload.Unknown -> Unit
        }
    }

    // --- Simulation Helpers ---

    fun setDiscoveredDevices(devices: List<DiscoveredBleDevice>) {
        _discoveredDevices.value = devices
    }

    fun setMtu(mtu: Int) {
        _mtu.value = mtu
    }

    fun setRssi(rssi: Int?) {
        _rssi.value = rssi
    }

    fun setConnected(
        name: String = deviceName,
        address: String = deviceAddress,
        mtu: Int = BleUuids.TARGET_MTU,
        rssi: Int? = -58,
    ) {
        _mtu.value = mtu
        _rssi.value = rssi
        _connectionState.value = BleConnectionState.Connected(name, address)
    }

    fun setConnecting(name: String? = deviceName, address: String? = deviceAddress) {
        _connectionState.value = BleConnectionState.Connecting(name, address)
    }

    fun simulateUnexpectedDisconnect() {
        _connectionState.value = BleConnectionState.Disconnected
    }

    fun simulateAutoReconnectIfEnabled(): Boolean {
        if (!autoReconnectEnabledState) return false
        val target = connectRequests.lastOrNull()?.first ?: deviceAddress
        connect(target, autoConnect = true)
        return true
    }

    fun stageFlight(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<WireSample>,
        flagsRaw: Int = 0x06,
        staticMs: Int = 4_000,
    ) {
        stagedFlight = StagedFlight(
            flightId = flightId,
            sampleRateHz = sampleRateHz,
            samples = samples,
            statusFlagsRaw = flagsRaw,
            staticMs = staticMs,
        )
        currentFlagsRaw = flagsRaw
        currentStaticMs = staticMs
    }

    fun emitStatus(
        state: DiscState,
        flightId: Int = stagedFlight?.flightId ?: 0,
        sampleCount: Long = stagedFlight?.samples?.size?.toLong() ?: 0L,
        sampleRateHz: Int = stagedFlight?.sampleRateHz ?: 100,
        staticMs: Int = currentStaticMs,
        flagsRaw: Int = currentFlagsRaw,
    ) {
        currentState = state
        currentFlagsRaw = flagsRaw
        currentStaticMs = staticMs
        val packet = encodeStatusPacket(
            stateCode = state.code,
            flagsRaw = flagsRaw,
            flightId = flightId,
            sampleCount = sampleCount,
            sampleRateHz = sampleRateHz,
            staticMs = staticMs,
        )
        check(_statusPackets.tryEmit(packet)) { "Status flow buffer overflow" }
    }

    fun emitRawStatus(bytes: ByteArray) {
        check(_statusPackets.tryEmit(bytes)) { "Status flow buffer overflow" }
    }

    fun emitWireDataChunk(
        flightId: Int,
        firstIdx: Long,
        samples: List<WireSample>,
    ) {
        val packet = encodeDataChunkFromWire(flightId, firstIdx, samples)
        check(_dataPackets.tryEmit(packet)) { "Data flow buffer overflow" }
    }

    fun emitRawData(bytes: ByteArray) {
        check(_dataPackets.tryEmit(bytes)) { "Data flow buffer overflow" }
    }

    fun startTransferIndices(): List<Long> =
        decodedCommands.filterIsInstance<DecodedControlPayload.StartTransfer>().map { it.startIdx }

    fun ackedFlightIds(): List<Int> =
        decodedCommands.filterIsInstance<DecodedControlPayload.AckFlight>().map { it.flightId }

    fun clearRecordedCommands() {
        writtenControlPayloads.clear()
        decodedCommands.clear()
    }

    companion object {
        fun encodeStatusPacket(
            stateCode: Int,
            flagsRaw: Int,
            flightId: Int,
            sampleCount: Long,
            sampleRateHz: Int,
            staticMs: Int,
            trailingBytes: Int = 0,
        ): ByteArray {
            val buf = ByteBuffer.allocate(BleUuids.STATUS_PAYLOAD_BYTES + trailingBytes)
                .order(ByteOrder.LITTLE_ENDIAN)
            buf.put((stateCode and 0xFF).toByte())
            buf.put((flagsRaw and 0xFF).toByte())
            buf.putShort((flightId and 0xFFFF).toShort())
            buf.putInt((sampleCount and 0xFFFFFFFFL).toInt())
            buf.putShort((sampleRateHz and 0xFFFF).toShort())
            buf.putShort((staticMs and 0xFFFF).toShort())
            repeat(trailingBytes) { buf.put(0xEE.toByte()) }
            return buf.array()
        }

        fun encodeWireSample(sample: WireSample): ByteArray {
            val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
            writeWireSample(sample, buf)
            return buf.array()
        }

        private fun writeWireSample(sample: WireSample, buf: ByteBuffer) {
            buf.putInt((sample.timestampMs and 0xFFFFFFFFL).toInt())
            buf.putShort(sample.rollCdeg)
            buf.putShort(sample.pitchCdeg)
            buf.putShort(sample.yawCdeg)
            buf.putShort(sample.aLinXCms2)
            buf.putShort(sample.aLinYCms2)
            buf.putShort(sample.aLinZCms2)
            buf.putShort(sample.velXCms)
            buf.putShort(sample.velYCms)
            buf.putShort(sample.velZCms)
            buf.putShort((sample.speedCms and 0xFFFF).toShort())
            buf.putShort(sample.magSpinDps)
            buf.putShort(sample.gyroSpinDps)
            buf.putShort((sample.flags and 0xFFFF).toShort())
            buf.putShort((sample.reserved and 0xFFFF).toShort())
        }

        fun encodeDataChunkFromWire(
            flightId: Int,
            firstIdx: Long,
            samples: List<WireSample>,
        ): ByteArray {
            val buf = ByteBuffer.allocate(
                BleUuids.DATA_HEADER_BYTES + samples.size * BleUuids.TELEMETRY_SAMPLE_BYTES
            ).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort((flightId and 0xFFFF).toShort())
            buf.putInt((firstIdx and 0xFFFFFFFFL).toInt())
            for (sample in samples) {
                writeWireSample(sample, buf)
            }
            return buf.array()
        }

        fun encodeDataChunk(
            flightId: Int,
            firstIdx: Long,
            samples: List<TelemetrySample>,
        ): ByteArray = encodeDataChunkFromWire(
            flightId = flightId,
            firstIdx = firstIdx,
            samples = samples.map { s ->
                WireSample(
                    timestampMs = s.timestampMs,
                    rollCdeg = (s.rollDeg * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    pitchCdeg = (s.pitchDeg * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    yawCdeg = (s.yawDeg * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    aLinXCms2 = (s.aLinXMps2 * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    aLinYCms2 = (s.aLinYMps2 * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    aLinZCms2 = (s.aLinZMps2 * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    velXCms = (s.velXMps * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    velYCms = (s.velYMps * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    velZCms = (s.velZMps * 100.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    speedCms = (s.speedMps * 100.0).roundToInt().coerceIn(0, 0xFFFF),
                    magSpinDps = s.magSpinDps.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    gyroSpinDps = s.gyroSpinDps.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                    flags = s.flags,
                    reserved = s.reserved,
                )
            },
        )

        fun decodeControlPayload(bytes: ByteArray): DecodedControlPayload {
            if (bytes.isEmpty()) return DecodedControlPayload.Unknown(bytes)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return when (bytes[0]) {
                BleUuids.OPCODE_START_TRANSFER -> {
                    if (bytes.size == 5) {
                        DecodedControlPayload.StartTransfer(bb.getInt(1).toLong() and 0xFFFFFFFFL)
                    } else {
                        DecodedControlPayload.Unknown(bytes)
                    }
                }

                BleUuids.OPCODE_ACK_FLIGHT -> {
                    if (bytes.size == 3) {
                        DecodedControlPayload.AckFlight(bb.getShort(1).toInt() and 0xFFFF)
                    } else {
                        DecodedControlPayload.Unknown(bytes)
                    }
                }

                BleUuids.OPCODE_PAUSE_TRANSFER -> {
                    if (bytes.size == 1) DecodedControlPayload.PauseTransfer else DecodedControlPayload.Unknown(bytes)
                }

                BleUuids.OPCODE_CALIBRATE -> {
                    if (bytes.size == 1) DecodedControlPayload.Calibrate else DecodedControlPayload.Unknown(bytes)
                }

                BleUuids.OPCODE_ZERO_YAW_VEL -> {
                    if (bytes.size == 1) DecodedControlPayload.ZeroYawVel else DecodedControlPayload.Unknown(bytes)
                }

                else -> DecodedControlPayload.Unknown(bytes)
            }
        }

        /**
         * Deterministic synthetic frisbee throw trajectory in wire units.
         */
        fun buildTrajectoryWireSamples(
            count: Int,
            sampleRateHz: Int = 100,
            peakSpeedCms: Int = 2140,
            peakSpinDps: Int = 7920,
            includeHandover: Boolean = true,
            includeZupt: Boolean = true,
        ): List<WireSample> {
            val dtMs = if (sampleRateHz > 0) maxOf(1L, 1000L / sampleRateHz) else 10L
            return List(count) { i ->
                val phase = if (count > 1) i.toDouble() / (count - 1).toDouble() else 0.5
                val envelope = sin(Math.PI * phase).coerceAtLeast(0.0)
                val speedCms = (peakSpeedCms * envelope).roundToInt().coerceIn(0, 0xFFFF)
                val spinDps = (peakSpinDps * (0.3 + 0.7 * envelope)).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val gyroDps = (spinDps.toInt() - 45)
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val rollCdeg = (1840.0 * sin(2.0 * Math.PI * phase)).roundToInt().toShort()
                val pitchCdeg = (-920.0 * sin(Math.PI * phase)).roundToInt().toShort()
                val yawCdeg = (((i * 75) % 36000) - 18000).toShort()
                val isHighSpin = includeHandover && abs(spinDps.toInt()) >= 4_000
                val isStaticEdge = includeZupt && (i == 0 || i == count - 1) && count >= 3
                val flags = (if (isStaticEdge) 0x01 else 0) or (if (isHighSpin) 0x02 else 0)
                WireSample(
                    timestampMs = i.toLong() * dtMs,
                    rollCdeg = rollCdeg,
                    pitchCdeg = pitchCdeg,
                    yawCdeg = yawCdeg,
                    aLinXCms2 = (180.0 * envelope).roundToInt().toShort(),
                    aLinYCms2 = (-95.0 * envelope).roundToInt().toShort(),
                    aLinZCms2 = (981.0).roundToInt().toShort(),
                    velXCms = (speedCms * 0.9).roundToInt().toShort(),
                    velYCms = (-speedCms * 0.25).roundToInt().toShort(),
                    velZCms = (speedCms * 0.1).roundToInt().toShort(),
                    speedCms = speedCms,
                    magSpinDps = spinDps,
                    gyroSpinDps = gyroDps,
                    flags = flags,
                    reserved = 0,
                )
            }
        }
    }
}

data class ExportedCsvRecord(
    val flight: SavedFlight,
    val fileName: String,
    val destinationLabel: String,
    val csvContent: String,
)

class RecordingCsvExportPort : CsvExportPort {
    val downloadsExports = mutableListOf<ExportedCsvRecord>()
    val shareExports = mutableListOf<ExportedCsvRecord>()
    var nextDownloadError: Throwable? = null
    var nextShareError: Throwable? = null

    override suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> {
        nextDownloadError?.let { err ->
            nextDownloadError = null
            return Result.failure(err)
        }
        val fileName = CsvFormatter.defaultFileName(flight)
        val csv = CsvFormatter.formatCsv(flight.samples)
        downloadsExports.add(
            ExportedCsvRecord(
                flight = flight,
                fileName = fileName,
                destinationLabel = "Downloads",
                csvContent = csv,
            )
        )
        return Result.success(
            CsvExportResult(
                fileName = fileName,
                destinationLabel = "Downloads",
                uriString = "content://media/external/downloads/$fileName",
            )
        )
    }

    override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> {
        nextShareError?.let { err ->
            nextShareError = null
            return Result.failure(err)
        }
        val fileName = CsvFormatter.defaultFileName(flight)
        val csv = CsvFormatter.formatCsv(flight.samples)
        shareExports.add(
            ExportedCsvRecord(
                flight = flight,
                fileName = fileName,
                destinationLabel = "Share Sheet",
                csvContent = csv,
            )
        )
        return Result.success(
            CsvExportResult(
                fileName = fileName,
                destinationLabel = "Share Sheet",
                uriString = "content://com.smartfrisbee.telemetry.fileprovider/exports_cache/$fileName",
            )
        )
    }
}

object AppManifestInspector {

    fun findProjectRoot(): File {
        val candidates = mutableListOf<File>()
        val userDir = System.getProperty("user.dir")?.let { File(it) }
        var cur = userDir
        repeat(6) {
            val dir = cur
            if (dir != null) {
                candidates.add(dir)
                candidates.add(File(dir, "Android App/test_app_ver1"))
                cur = dir.parentFile
            }
        }
        return candidates.firstOrNull { dir ->
            File(dir, "app/src/main/AndroidManifest.xml").isFile &&
                File(dir, "app/build.gradle.kts").isFile
        } ?: error("Could not locate test_app_ver1 project root from user.dir=$userDir")
    }

    fun readProjectFile(relativePath: String): String {
        val file = File(findProjectRoot(), relativePath)
        require(file.isFile) { "Missing project file: ${file.absolutePath}" }
        return file.readText(Charsets.UTF_8)
    }

    fun manifestXml(): String = readProjectFile("app/src/main/AndroidManifest.xml")
    fun filePathsXml(): String = readProjectFile("app/src/main/res/xml/file_paths.xml")
    fun appBuildGradleKts(): String = readProjectFile("app/build.gradle.kts")
    fun rootBuildGradleKts(): String = readProjectFile("build.gradle.kts")
    fun gradleProperties(): String = readProjectFile("gradle.properties")
    fun stringsXml(): String = readProjectFile("app/src/main/res/values/strings.xml")

    fun parseXmlElements(xmlContent: String, tagName: String): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc = factory.newDocumentBuilder().parse(xmlContent.byteInputStream(Charsets.UTF_8))
        val nodeList = doc.getElementsByTagName(tagName)
        return List(nodeList.length) { i -> nodeList.item(i) as Element }
    }

    fun Element.androidAttr(localName: String): String =
        getAttributeNS("http://schemas.android.com/apk/res/android", localName)
            .ifEmpty { getAttribute("android:$localName") }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun E2eMainDispatcherRule.createRepository(
    tempFolder: TemporaryFolder,
    name: String = "repo_${System.nanoTime()}",
    clockEpochMs: () -> Long = { 1_700_000_000_000L },
): FileFlightRepository = FileFlightRepository(
    storageRootDir = tempFolder.newFolder(name),
    clockEpochMs = clockEpochMs,
    ioDispatcher = dispatcher,
)

@OptIn(ExperimentalCoroutinesApi::class)
inline fun TestScope.withMainViewModel(
    dispatcherRule: E2eMainDispatcherRule,
    tempFolder: TemporaryFolder,
    ble: SimulatedEsp32Transport = SimulatedEsp32Transport(),
    repo: FlightRepository = dispatcherRule.createRepository(tempFolder),
    csv: RecordingCsvExportPort = RecordingCsvExportPort(),
    noinline onRelease: () -> Unit = {},
    noinline clockMs: () -> Long = { 1_000L },
    staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    block: (MainViewModel, SimulatedEsp32Transport, FlightRepository, RecordingCsvExportPort) -> Unit,
) {
    val store = ViewModelStore()
    val factory = MainViewModel.Factory(
        bleTransport = ble,
        flightRepository = repo,
        csvExportPort = csv,
        onRelease = onRelease,
        clockMs = clockMs,
        staticThresholdMs = staticThresholdMs,
    )
    val viewModel = ViewModelProvider(store, factory)[MainViewModel::class.java]
    try {
        advanceUntilIdle()
        block(viewModel, ble, repo, csv)
    } finally {
        store.clear()
        advanceUntilIdle()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
inline fun TestScope.withTransferManager(
    dispatcherRule: E2eMainDispatcherRule,
    tempFolder: TemporaryFolder,
    ble: SimulatedEsp32Transport = SimulatedEsp32Transport(),
    repo: FlightRepository = dispatcherRule.createRepository(tempFolder),
    staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    noinline clockMs: () -> Long = { 1_000L },
    block: (TelemetryTransferManager, SimulatedEsp32Transport, FlightRepository) -> Unit,
) {
    val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
    val manager = TelemetryTransferManager(
        bleTransport = ble,
        flightRepository = repo,
        scope = managerScope,
        staticThresholdMs = staticThresholdMs,
        clockMs = clockMs,
    )
    try {
        advanceUntilIdle()
        block(manager, ble, repo)
    } finally {
        managerScope.cancel()
        advanceUntilIdle()
    }
}
