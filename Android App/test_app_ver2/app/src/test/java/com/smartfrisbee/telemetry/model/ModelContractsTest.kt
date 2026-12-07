package com.smartfrisbee.telemetry.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelContractsTest {

    @Test
    fun bleUuidsAndOpcodesMatchSpec() {
        assertEquals("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.SERVICE_UUID.toString())
        assertEquals("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.STATUS_CHAR_UUID.toString())
        assertEquals("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.DATA_CHAR_UUID.toString())
        assertEquals("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.CONTROL_CHAR_UUID.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", BleUuids.CCCD_UUID.toString())

        assertEquals(247, BleUuids.TARGET_MTU)
        val maxAttPayload = BleUuids.TARGET_MTU - BleUuids.ATT_HEADER_OVERHEAD_BYTES
        val chunkBytesAtMaxSamples =
            BleUuids.DATA_HEADER_BYTES +
                BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU * BleUuids.TELEMETRY_SAMPLE_BYTES
        assertEquals(230, chunkBytesAtMaxSamples)
        assertTrue(chunkBytesAtMaxSamples <= maxAttPayload)

        assertEquals(0x01.toByte(), BleUuids.OPCODE_START_TRANSFER)
        assertEquals(0x02.toByte(), BleUuids.OPCODE_ACK_FLIGHT)
        assertEquals(0x03.toByte(), BleUuids.OPCODE_PAUSE_TRANSFER)
        assertEquals(0x04.toByte(), BleUuids.OPCODE_CALIBRATE)
        assertEquals(0x05.toByte(), BleUuids.OPCODE_ZERO_YAW_VEL)
    }

    @Test
    fun discStateMappingAndStaticControlGating() {
        assertEquals(DiscState.IDLE, DiscState.fromCode(0))
        assertEquals(DiscState.IN_FLIGHT, DiscState.fromCode(1))
        assertEquals(DiscState.STATIC_WAIT, DiscState.fromCode(2))
        assertEquals(DiscState.TRANSFER_READY, DiscState.fromCode(3))
        assertEquals(DiscState.TRANSFERRING, DiscState.fromCode(4))

        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(-1))
        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(5))
        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(255))

        assertTrue(DiscState.IDLE.isStaticControlAllowed)
        assertTrue(DiscState.TRANSFER_READY.isStaticControlAllowed)
        assertFalse(DiscState.IN_FLIGHT.isStaticControlAllowed)
        assertFalse(DiscState.STATIC_WAIT.isStaticControlAllowed)
        assertFalse(DiscState.TRANSFERRING.isStaticControlAllowed)
        assertFalse(DiscState.UNKNOWN.isStaticControlAllowed)
    }

    @Test
    fun statusFlagsBitmaskAndUnsignedByteHandling() {
        val none = StatusFlags.fromRaw(0x00)
        assertFalse(none.psramFull)
        assertFalse(none.magOk)
        assertFalse(none.calibrated)
        assertEquals(0, none.raw)

        val psramOnly = StatusFlags.fromRaw(0x01)
        assertTrue(psramOnly.psramFull)
        assertFalse(psramOnly.magOk)
        assertFalse(psramOnly.calibrated)

        val magOnly = StatusFlags.fromRaw(0x02)
        assertFalse(magOnly.psramFull)
        assertTrue(magOnly.magOk)
        assertFalse(magOnly.calibrated)

        val calOnly = StatusFlags.fromRaw(0x04)
        assertFalse(calOnly.psramFull)
        assertFalse(calOnly.magOk)
        assertTrue(calOnly.calibrated)

        val allThree = StatusFlags.fromRaw(0x07)
        assertTrue(allThree.psramFull)
        assertTrue(allThree.magOk)
        assertTrue(allThree.calibrated)
        assertEquals(7, allThree.raw)

        val unsignedMaxByte = StatusFlags.fromRaw((-1).toByte())
        assertTrue(unsignedMaxByte.psramFull)
        assertTrue(unsignedMaxByte.magOk)
        assertTrue(unsignedMaxByte.calibrated)
        assertEquals(255, unsignedMaxByte.raw)

        assertThrowsIllegalArgument { StatusFlags(raw = -1) }
        assertThrowsIllegalArgument { StatusFlags(raw = 256) }
    }

    @Test
    fun sampleFlagsBitmaskAndUnsignedWordHandling() {
        val zero = SampleFlags.fromRaw(0x0000)
        assertFalse(zero.zuptActive)
        assertFalse(zero.magHandoverActive)
        assertEquals(0, zero.raw)

        val zupt = SampleFlags.fromRaw(0x0001)
        assertTrue(zupt.zuptActive)
        assertFalse(zupt.magHandoverActive)

        val mag = SampleFlags.fromRaw(0x0002)
        assertFalse(mag.zuptActive)
        assertTrue(mag.magHandoverActive)

        val highBit = SampleFlags.fromRaw(0x8003)
        assertTrue(highBit.zuptActive)
        assertTrue(highBit.magHandoverActive)
        assertEquals(32771, highBit.raw)

        assertThrowsIllegalArgument { SampleFlags(raw = -1) }
        assertThrowsIllegalArgument { SampleFlags(raw = 65536) }
    }

    @Test
    fun discStatusUnsignedBoundsAndZeroRateGuard() {
        val maxStatus = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags.fromRaw(0xFF),
            flightId = 65535,
            sampleCount = 0xFFFFFFFFL,
            sampleRateHz = 65535,
            staticMs = 65535,
        )
        assertEquals(0xFFFFFFFFL * 32L, maxStatus.payloadBytes)

        val zeroRateStatus = DiscStatus(
            state = DiscState.IDLE,
            flags = StatusFlags(),
            flightId = 1,
            sampleCount = 1240L,
            sampleRateHz = 0,
            staticMs = 0,
        )
        assertEquals(0.0, zeroRateStatus.estimatedDurationSec, 1e-9)

        val normalStatus = zeroRateStatus.copy(sampleRateHz = 100)
        assertEquals(12.4, normalStatus.estimatedDurationSec, 1e-9)

        assertThrowsIllegalArgument { normalStatus.copy(flightId = 65536) }
        assertThrowsIllegalArgument { normalStatus.copy(sampleCount = -1L) }
        assertThrowsIllegalArgument { normalStatus.copy(sampleCount = 0x1_0000_0000L) }
        assertThrowsIllegalArgument { normalStatus.copy(staticMs = -1) }
    }

    @Test
    fun telemetrySampleDerivedSpinAndUnsignedBounds() {
        val sample = TelemetrySample(
            timestampMs = 0xFFFFFFFFL,
            rollDeg = -12.34,
            pitchDeg = 5.67,
            yawDeg = 180.0,
            aLinXMps2 = 0.1,
            aLinYMps2 = -0.2,
            aLinZMps2 = 9.81,
            velXMps = 10.0,
            velYMps = -2.5,
            velZMps = 0.5,
            speedMps = 10.32,
            magSpinDps = -7920.0,
            gyroSpinDps = -7915.0,
            flags = 0xFFFF,
            reserved = 0xFFFF,
        )
        assertEquals(-1320.0, sample.magSpinRpm, 1e-9)
        assertEquals(-22.0, sample.magSpinHz, 1e-9)
        assertTrue(sample.isZuptActive)
        assertTrue(sample.isMagHandoverActive)
        assertEquals(0xFFFF, sample.sampleFlags.raw)

        assertThrowsIllegalArgument { sample.copy(speedMps = -0.01) }
        assertThrowsIllegalArgument { sample.copy(timestampMs = -1L) }
        assertThrowsIllegalArgument { sample.copy(flags = 0x10000) }
    }

    @Test
    fun telemetryChunkAndPartialTransferHelpers() {
        val s0 = sampleAt(0L)
        val s2 = sampleAt(20L)
        val chunk = TelemetryChunk(
            flightId = 65535,
            firstIdx = 0xFFFFFFFFL,
            samples = listOf(s0, s2),
        )
        assertEquals(65535, chunk.flightId)
        assertEquals(0xFFFFFFFFL, chunk.firstIdx)
        assertEquals(2, chunk.samples.size)

        val partial = PartialTransferState(
            flightId = 42,
            sampleCount = 3,
            sampleRateHz = 100,
            samples = listOf(s0, null, s2),
            receivedMask = listOf(true, false, true),
        )
        assertEquals(2, partial.receivedCount)
        assertEquals(1, partial.nextMissingIdx)
        assertFalse(partial.isComplete)

        val complete = PartialTransferState(
            flightId = 42,
            sampleCount = 2,
            sampleRateHz = 100,
            samples = listOf(s0, s2),
            receivedMask = listOf(true, true),
        )
        assertEquals(2, complete.receivedCount)
        assertEquals(2, complete.nextMissingIdx)
        assertTrue(complete.isComplete)

        assertThrowsIllegalArgument {
            PartialTransferState(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 100,
                samples = listOf(s0),
                receivedMask = listOf(true, false),
            )
        }
        assertThrowsIllegalArgument {
            PartialTransferState(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 100,
                samples = listOf(s0, s2),
                receivedMask = listOf(true),
            )
        }
    }

    @Test
    fun transferProgressAndConnectionState() {
        val zeroProgress = TransferProgress(
            flightId = 1,
            receivedSamples = 5,
            totalSamples = 0,
            elapsedMs = 0L,
            bytesPerSecond = 0.0,
        )
        assertEquals(0f, zeroProgress.fraction, 1e-6f)

        val clampedProgress = TransferProgress(
            flightId = 1,
            receivedSamples = 150,
            totalSamples = 100,
            elapsedMs = 1000L,
            bytesPerSecond = 12500.0,
        )
        assertEquals(1f, clampedProgress.fraction, 1e-6f)
        assertEquals(12.5, clampedProgress.throughputKbPerSec, 1e-9)

        val halfProgress = clampedProgress.copy(receivedSamples = 50)
        assertEquals(0.5f, halfProgress.fraction, 1e-6f)

        assertEquals("Disconnected", BleConnectionState.Disconnected.label)
        assertFalse(BleConnectionState.Disconnected.isConnected)
        assertEquals("Scanning", BleConnectionState.Scanning.label)
        assertFalse(BleConnectionState.Scanning.isConnected)
        val connecting = BleConnectionState.Connecting("Disc", "AA:BB:CC:DD:EE:FF")
        assertEquals("Connecting", connecting.label)
        assertFalse(connecting.isConnected)
        val connected = BleConnectionState.Connected("Disc", "AA:BB:CC:DD:EE:FF")
        assertEquals("Connected", connected.label)
        assertTrue(connected.isConnected)
    }

    @Test
    fun controlCommandOpcodesAndUnsignedPayloads() {
        val startZero = ControlCommand.StartTransfer(0L)
        assertEquals(0x01.toByte(), startZero.opcode)
        assertEquals(5, startZero.payloadSizeBytes)

        val startMax = ControlCommand.StartTransfer(0xFFFFFFFFL)
        assertEquals(0x01.toByte(), startMax.opcode)
        assertEquals(5, startMax.payloadSizeBytes)

        assertThrowsIllegalArgument { ControlCommand.StartTransfer(-1L) }
        assertThrowsIllegalArgument { ControlCommand.StartTransfer(0x1_0000_0000L) }

        val ackZero = ControlCommand.AckFlight(0)
        assertEquals(0x02.toByte(), ackZero.opcode)
        assertEquals(3, ackZero.payloadSizeBytes)

        val ackMax = ControlCommand.AckFlight(65535)
        assertEquals(0x02.toByte(), ackMax.opcode)
        assertEquals(3, ackMax.payloadSizeBytes)

        assertThrowsIllegalArgument { ControlCommand.AckFlight(-1) }
        assertThrowsIllegalArgument { ControlCommand.AckFlight(65536) }

        assertEquals(0x03.toByte(), ControlCommand.PauseTransfer.opcode)
        assertEquals(1, ControlCommand.PauseTransfer.payloadSizeBytes)

        assertEquals(0x04.toByte(), ControlCommand.Calibrate.opcode)
        assertEquals(1, ControlCommand.Calibrate.payloadSizeBytes)

        assertEquals(0x05.toByte(), ControlCommand.ZeroYawVel.opcode)
        assertEquals(1, ControlCommand.ZeroYawVel.payloadSizeBytes)
    }

    @Test
    fun contractsCanBeFakedOnPureJvm() = runTest {
        val transport = FakeBleTransport()
        val repository = FakeFlightRepository()
        val exporter = FakeCsvExportPort()

        transport.startScan()
        transport.connect("AA:BB:CC:DD:EE:FF", autoConnect = true)
        assertTrue(transport.connectionState.value.isConnected)
        assertTrue(transport.writeControl(byteArrayOf(BleUuids.OPCODE_CALIBRATE)).isSuccess)
        assertTrue(transport.readStatus().isSuccess)

        val samples = listOf(sampleAt(0L), sampleAt(10L))
        val savedMeta = repository.saveFlight(flightId = 7, sampleRateHz = 100, samples = samples).getOrThrow()
        assertEquals(1, repository.flights.value.size)

        val loaded = repository.loadFlight(savedMeta.id).getOrThrow()
        assertEquals(2, loaded.samples.size)

        val exportResult = exporter.exportToDownloads(loaded).getOrThrow()
        assertEquals("flight_7.csv", exportResult.fileName)
        assertTrue(exporter.shareCsv(loaded).isSuccess)

        assertTrue(repository.deleteFlight(savedMeta.id).isSuccess)
        assertTrue(repository.flights.value.isEmpty())
    }

    private fun sampleAt(timestampMs: Long): TelemetrySample = TelemetrySample(
        timestampMs = timestampMs,
        rollDeg = 1.0,
        pitchDeg = 2.0,
        yawDeg = 3.0,
        aLinXMps2 = 0.0,
        aLinYMps2 = 0.0,
        aLinZMps2 = 0.0,
        velXMps = 0.0,
        velYMps = 0.0,
        velZMps = 0.0,
        speedMps = 0.0,
        magSpinDps = 0.0,
        gyroSpinDps = 0.0,
    )

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }

    private class FakeBleTransport : BleTransport {
        private val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
        override val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

        private val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
        override val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()

        private val _mtu = MutableStateFlow(BleUuids.TARGET_MTU)
        override val mtu: StateFlow<Int> = _mtu.asStateFlow()

        private val _rssi = MutableStateFlow<Int?>(null)
        override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

        private val _statusPackets = MutableSharedFlow<ByteArray>()
        override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

        private val _dataPackets = MutableSharedFlow<ByteArray>()
        override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

        override fun startScan() {
            _connectionState.value = BleConnectionState.Scanning
        }

        override fun stopScan() {
            if (_connectionState.value == BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
        }

        override fun connect(address: String, autoConnect: Boolean) {
            _connectionState.value = BleConnectionState.Connected("SmartFrisbee", address)
            _rssi.value = -58
        }

        override fun disconnect() {
            _connectionState.value = BleConnectionState.Disconnected
        }

        override fun setAutoReconnect(enabled: Boolean) = Unit

        override suspend fun readStatus(): Result<ByteArray> =
            Result.success(ByteArray(BleUuids.STATUS_PAYLOAD_BYTES))

        override suspend fun writeControl(payload: ByteArray): Result<Unit> = Result.success(Unit)
    }

    private class FakeFlightRepository : FlightRepository {
        private val store = LinkedHashMap<String, SavedFlight>()
        private val _flights = MutableStateFlow<List<SavedFlightMeta>>(emptyList())
        override val flights: StateFlow<List<SavedFlightMeta>> = _flights.asStateFlow()
        private var partial: PartialTransferState? = null

        override suspend fun saveFlight(
            flightId: Int,
            sampleRateHz: Int,
            samples: List<TelemetrySample>,
        ): Result<SavedFlightMeta> {
            val id = "flight_$flightId"
            val duration = if (sampleRateHz > 0) samples.size.toDouble() / sampleRateHz else 0.0
            val summary = FlightSummary(
                flightId = flightId,
                sampleCount = samples.size,
                sampleRateHz = sampleRateHz,
                durationSec = duration,
                peakSpeedMps = samples.maxOfOrNull { it.speedMps } ?: 0.0,
                peakSpeedKmh = (samples.maxOfOrNull { it.speedMps } ?: 0.0) * 3.6,
                peakSpinRpm = samples.maxOfOrNull { kotlin.math.abs(it.magSpinRpm) } ?: 0.0,
                peakSpinDps = samples.maxOfOrNull { kotlin.math.abs(it.magSpinDps) } ?: 0.0,
                maxAbsRollDeg = samples.maxOfOrNull { kotlin.math.abs(it.rollDeg) } ?: 0.0,
                maxAbsPitchDeg = samples.maxOfOrNull { kotlin.math.abs(it.pitchDeg) } ?: 0.0,
            )
            val meta = SavedFlightMeta(
                id = id,
                flightId = flightId,
                savedAtEpochMs = 1_700_000_000_000L,
                sampleCount = samples.size,
                sampleRateHz = sampleRateHz,
                durationSec = duration,
                summary = summary,
            )
            store[id] = SavedFlight(meta, samples)
            _flights.value = store.values.map { it.meta }
            return Result.success(meta)
        }

        override suspend fun loadFlight(id: String): Result<SavedFlight> =
            store[id]?.let { Result.success(it) } ?: Result.failure(NoSuchElementException(id))

        override suspend fun deleteFlight(id: String): Result<Unit> {
            store.remove(id)
            _flights.value = store.values.map { it.meta }
            return Result.success(Unit)
        }

        override suspend fun savePartialBuffer(
            flightId: Int,
            sampleCount: Int,
            sampleRateHz: Int,
            samples: Array<TelemetrySample?>,
            receivedMask: BooleanArray,
        ) {
            partial = PartialTransferState(
                flightId = flightId,
                sampleCount = sampleCount,
                sampleRateHz = sampleRateHz,
                samples = samples.toList(),
                receivedMask = receivedMask.toList(),
            )
        }

        override suspend fun loadPartialBuffer(): PartialTransferState? = partial

        override suspend fun clearPartialBuffer() {
            partial = null
        }
    }

    private class FakeCsvExportPort : CsvExportPort {
        override suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> =
            Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Downloads"))

        override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> =
            Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Share"))
    }
}
