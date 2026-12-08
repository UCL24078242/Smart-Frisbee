package com.smartfrisbee.telemetry.model

import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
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
    fun bleUuidsAndOpcodesMatchV3Spec() {
        assertEquals("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.SERVICE_UUID.toString())
        assertEquals("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.STATUS_CHAR_UUID.toString())
        assertEquals("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.DATA_CHAR_UUID.toString())
        assertEquals("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f", BleUuids.CONTROL_CHAR_UUID.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", BleUuids.CCCD_UUID.toString())

        assertEquals(247, BleUuids.TARGET_MTU)
        assertEquals(24, BleUuids.TELEMETRY_SAMPLE_BYTES)
        assertEquals(9, BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU)

        val maxAttPayload = BleUuids.TARGET_MTU - BleUuids.ATT_HEADER_OVERHEAD_BYTES
        val chunkBytesAtMaxSamples =
            BleUuids.DATA_HEADER_BYTES +
                BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU * BleUuids.TELEMETRY_SAMPLE_BYTES
        assertEquals(222, chunkBytesAtMaxSamples)
        assertTrue(chunkBytesAtMaxSamples <= maxAttPayload)

        assertEquals(0x01.toByte(), BleUuids.OPCODE_START_TRANSFER)
        assertEquals(0x02.toByte(), BleUuids.OPCODE_ACK_FLIGHT)
        assertEquals(0x03.toByte(), BleUuids.OPCODE_PAUSE_TRANSFER)
        assertEquals(0x04.toByte(), BleUuids.OPCODE_CALIBRATE_IMU)
        assertEquals(0x05.toByte(), BleUuids.OPCODE_START_MAG_CAL)
        assertEquals(0x06.toByte(), BleUuids.OPCODE_STOP_MAG_CAL)
        assertEquals(0x07.toByte(), BleUuids.OPCODE_SET_MAG_CAL)
        assertEquals(0x08.toByte(), BleUuids.OPCODE_CLEAR_BUFFER)
        assertEquals(0x09.toByte(), BleUuids.OPCODE_FORCE_TRANSFER)
        assertEquals(53, BleUuids.SET_MAG_CAL_PAYLOAD_BYTES)
        assertEquals(0xFFFF, BleUuids.MAG_CAL_FLIGHT_ID)
    }

    @Test
    fun discStateMappingAndStaticControlGating() {
        assertEquals(DiscState.IDLE, DiscState.fromCode(0))
        assertEquals(DiscState.IN_FLIGHT, DiscState.fromCode(1))
        assertEquals(DiscState.STATIC_WAIT, DiscState.fromCode(2))
        assertEquals(DiscState.TRANSFER_READY, DiscState.fromCode(3))
        assertEquals(DiscState.TRANSFERRING, DiscState.fromCode(4))
        assertEquals(DiscState.CALIBRATING_IMU, DiscState.fromCode(5))
        assertEquals(DiscState.CALIBRATING_MAG, DiscState.fromCode(6))

        assertTrue(DiscState.IDLE.isStaticControlAllowed)
        assertTrue(DiscState.TRANSFER_READY.isStaticControlAllowed)
        assertFalse(DiscState.CALIBRATING_IMU.isStaticControlAllowed)
        assertFalse(DiscState.CALIBRATING_MAG.isStaticControlAllowed)

        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(-1))
        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(7))
        assertEquals(DiscState.UNKNOWN, DiscState.fromCode(255))
    }

    @Test
    fun statusFlagsBitmaskAndUnsignedByteHandling() {
        val none = StatusFlags.fromRaw(0x00)
        assertFalse(none.psramFull)
        assertFalse(none.magOk)
        assertFalse(none.imuOk)
        assertEquals(0, none.raw)

        val psramOnly = StatusFlags.fromRaw(0x01)
        assertTrue(psramOnly.psramFull)
        assertFalse(psramOnly.magOk)
        assertFalse(psramOnly.imuOk)

        val magOnly = StatusFlags.fromRaw(0x02)
        assertFalse(magOnly.psramFull)
        assertTrue(magOnly.magOk)
        assertFalse(magOnly.imuOk)

        val imuOnly = StatusFlags.fromRaw(0x04)
        assertFalse(imuOnly.psramFull)
        assertFalse(imuOnly.magOk)
        assertTrue(imuOnly.imuOk)

        val allFive = StatusFlags.fromRaw(0x1F)
        assertTrue(allFive.psramFull)
        assertTrue(allFive.magOk)
        assertTrue(allFive.imuOk)
        assertTrue(allFive.imuCalibrated)
        assertTrue(allFive.magCalibrated)
        assertEquals(0x1F, allFive.raw)

        val imuCalOnly = StatusFlags.fromRaw(0x08)
        assertTrue(imuCalOnly.imuCalibrated)
        assertFalse(imuCalOnly.magCalibrated)

        val magCalOnly = StatusFlags.fromRaw(0x10)
        assertFalse(magCalOnly.imuCalibrated)
        assertTrue(magCalOnly.magCalibrated)

        val unsignedMaxByte = StatusFlags.fromRaw((-1).toByte())
        assertTrue(unsignedMaxByte.psramFull)
        assertTrue(unsignedMaxByte.magOk)
        assertTrue(unsignedMaxByte.imuOk)
        assertTrue(unsignedMaxByte.imuCalibrated)
        assertTrue(unsignedMaxByte.magCalibrated)
        assertEquals(255, unsignedMaxByte.raw)

        assertThrowsIllegalArgument { StatusFlags(raw = -1) }
        assertThrowsIllegalArgument { StatusFlags(raw = 256) }
    }

    @Test
    fun sampleFlagsBitmaskAndUnsignedWordHandling() {
        val zero = SampleFlags.fromRaw(0x0000)
        assertFalse(zero.magValid)
        assertFalse(zero.preTrigger)
        assertFalse(zero.stationary)
        assertFalse(zero.magCalRaw)
        assertEquals(0, zero.raw)

        val magCalRaw = SampleFlags.fromRaw(SampleFlags.BIT_MAG_CAL_RAW)
        assertTrue(magCalRaw.magCalRaw)
        assertFalse(magCalRaw.magValid)

        val mag = SampleFlags.fromRaw(0x0001)
        assertTrue(mag.magValid)
        assertFalse(mag.preTrigger)
        assertFalse(mag.stationary)

        val pre = SampleFlags.fromRaw(0x0002)
        assertFalse(pre.magValid)
        assertTrue(pre.preTrigger)
        assertFalse(pre.stationary)

        val stat = SampleFlags.fromRaw(0x0004)
        assertFalse(stat.magValid)
        assertFalse(stat.preTrigger)
        assertTrue(stat.stationary)

        val highBit = SampleFlags.fromRaw(0x8007)
        assertTrue(highBit.magValid)
        assertTrue(highBit.preTrigger)
        assertTrue(highBit.stationary)
        assertEquals(32775, highBit.raw)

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
        assertEquals(0xFFFFFFFFL * 24L, maxStatus.payloadBytes)

        val zeroRateStatus = DiscStatus(
            state = DiscState.IDLE,
            flags = StatusFlags(),
            flightId = 1,
            sampleCount = 900L,
            sampleRateHz = 0,
            staticMs = 0,
        )
        assertEquals(0.0, zeroRateStatus.estimatedDurationSec, 1e-9)

        val normalStatus = zeroRateStatus.copy(sampleRateHz = 300)
        assertEquals(3.0, normalStatus.estimatedDurationSec, 1e-9)

        assertThrowsIllegalArgument { normalStatus.copy(flightId = 65536) }
        assertThrowsIllegalArgument { normalStatus.copy(sampleCount = -1L) }
        assertThrowsIllegalArgument { normalStatus.copy(sampleCount = 0x1_0000_0000L) }
        assertThrowsIllegalArgument { normalStatus.copy(staticMs = -1) }
    }

    @Test
    fun rawTelemetrySampleScalingAndUnsignedBounds() {
        val sample = RawTelemetrySample(
            timestampMs = 0xFFFFFFFFL,
            axRaw = 2048,
            ayRaw = -1024,
            azRaw = 4096,
            gxRaw = 8192,
            gyRaw = -4096,
            gzRaw = -16384,
            mxRaw = 4096,
            myRaw = -2048,
            mzRaw = 1024,
            flags = 0x0007,
        )
        assertEquals(1.0, sample.axG, 1e-9)
        assertEquals(-0.5, sample.ayG, 1e-9)
        assertEquals(2.0, sample.azG, 1e-9)
        assertEquals(9.80665, sample.axMps2, 1e-9)
        assertEquals(1000.0, sample.gxDps, 1e-9)
        assertEquals(-500.0, sample.gyDps, 1e-9)
        assertEquals(-2000.0, sample.gzDps, 1e-9)
        assertEquals(100.0, sample.mxUt, 1e-9)
        assertEquals(-50.0, sample.myUt, 1e-9)
        assertEquals(25.0, sample.mzUt, 1e-9)
        assertTrue(sample.isMagValid)
        assertTrue(sample.isPreTrigger)
        assertTrue(sample.isStationary)
        assertEquals(0x0007, sample.sampleFlags.raw)

        assertThrowsIllegalArgument { sample.copy(timestampMs = -1L) }
        assertThrowsIllegalArgument { sample.copy(axRaw = 32768) }
        assertThrowsIllegalArgument { sample.copy(axRaw = -32769) }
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
            sampleRateHz = 300,
            samples = listOf(s0, null, s2),
            receivedMask = listOf(true, false, true),
        )
        assertEquals(2, partial.receivedCount)
        assertEquals(1, partial.nextMissingIdx)
        assertFalse(partial.isComplete)

        val complete = PartialTransferState(
            flightId = 42,
            sampleCount = 2,
            sampleRateHz = 300,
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
                sampleRateHz = 300,
                samples = listOf(s0),
                receivedMask = listOf(true, false),
            )
        }
        assertThrowsIllegalArgument {
            PartialTransferState(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 300,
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

        assertEquals(0x04.toByte(), ControlCommand.CalibrateImu.opcode)
        assertEquals(1, ControlCommand.CalibrateImu.payloadSizeBytes)
        assertEquals(0x05.toByte(), ControlCommand.StartMagCal.opcode)
        assertEquals(1, ControlCommand.StartMagCal.payloadSizeBytes)
        assertEquals(0x06.toByte(), ControlCommand.StopMagCal.opcode)
        assertEquals(1, ControlCommand.StopMagCal.payloadSizeBytes)

        assertEquals(0x08.toByte(), ControlCommand.ClearBuffer.opcode)
        assertEquals(1, ControlCommand.ClearBuffer.payloadSizeBytes)

        val forceZero = ControlCommand.ForceTransfer(0L)
        assertEquals(0x09.toByte(), forceZero.opcode)
        assertEquals(5, forceZero.payloadSizeBytes)
        val forceMax = ControlCommand.ForceTransfer(0xFFFFFFFFL)
        assertEquals(0x09.toByte(), forceMax.opcode)
        assertEquals(5, forceMax.payloadSizeBytes)
        assertThrowsIllegalArgument { ControlCommand.ForceTransfer(-1L) }
        assertThrowsIllegalArgument { ControlCommand.ForceTransfer(0x1_0000_0000L) }

        val setMagCal = ControlCommand.SetMagCal(
            hardIronUt = doubleArrayOf(12.5, -8.0, 3.25),
            softIronMatrix = doubleArrayOf(1.0, 0.02, 0.0, 0.02, 0.98, 0.0, 0.0, 0.0, 1.01),
            fieldStrengthUt = 45.0,
        )
        assertEquals(0x07.toByte(), setMagCal.opcode)
        assertEquals(53, setMagCal.payloadSizeBytes)

        assertThrowsIllegalArgument {
            ControlCommand.SetMagCal(doubleArrayOf(1.0, 2.0), DoubleArray(9) { 1.0 }, 45.0)
        }
        assertThrowsIllegalArgument {
            ControlCommand.SetMagCal(DoubleArray(3), DoubleArray(8), 45.0)
        }
        assertThrowsIllegalArgument {
            ControlCommand.SetMagCal(DoubleArray(3), DoubleArray(9) { 1.0 }, 0.0)
        }
    }

    @Test
    fun contractsCanBeFakedOnPureJvm() = runTest {
        val transport = FakeBleTransport()
        val repository = FakeFlightRepository()
        val exporter = FakeCsvExportPort()

        transport.startScan()
        transport.connect("AA:BB:CC:DD:EE:FF", autoConnect = true)
        assertTrue(transport.connectionState.value.isConnected)
        assertTrue(transport.writeControl(byteArrayOf(BleUuids.OPCODE_PAUSE_TRANSFER)).isSuccess)
        assertTrue(transport.readStatus().isSuccess)

        val samples = listOf(sampleAt(0L), sampleAt(3L))
        val savedMeta = repository.saveFlight(flightId = 7, sampleRateHz = 300, samples = samples).getOrThrow()
        assertEquals(1, repository.flights.value.size)

        val loaded = repository.loadFlight(savedMeta.id).getOrThrow()
        assertEquals(2, loaded.samples.size)

        val exportResult = exporter.exportToDownloads(loaded).getOrThrow()
        assertEquals("flight_7.csv", exportResult.fileName)
        assertTrue(exporter.shareCsv(loaded).isSuccess)

        assertTrue(repository.deleteFlight(savedMeta.id).isSuccess)
        assertTrue(repository.flights.value.isEmpty())
    }

    private fun sampleAt(timestampMs: Long): RawTelemetrySample = RawTelemetrySample.fromPhysical(
        timestampMs = timestampMs,
        axMps2 = 0.0,
        ayMps2 = 0.0,
        azMps2 = RawTelemetrySample.GRAVITY_MPS2,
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
            samples: List<RawTelemetrySample>,
        ): Result<SavedFlightMeta> {
            val id = "flight_$flightId"
            val duration = if (sampleRateHz > 0) samples.size.toDouble() / sampleRateHz else 0.0
            val summary = FlightSummary(
                flightId = flightId,
                sampleCount = samples.size,
                sampleRateHz = sampleRateHz,
                durationSec = duration,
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
            samples: Array<RawTelemetrySample?>,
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
        override suspend fun exportRawToDownloads(
            flight: SavedFlight,
            throwIndex: Int?,
            analysis: SessionAnalysisResult?,
        ): Result<CsvExportResult> =
            Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Downloads"))

        override suspend fun shareRawCsv(
            flight: SavedFlight,
            throwIndex: Int?,
            analysis: SessionAnalysisResult?,
        ): Result<CsvExportResult> =
            Result.success(CsvExportResult("flight_${flight.meta.flightId}.csv", "Share"))

        override suspend fun exportProcessedToDownloads(
            flight: SavedFlight,
            analysis: SessionAnalysisResult,
            throwIndex: Int?,
        ): Result<CsvExportResult> =
            Result.success(CsvExportResult("processed_${flight.meta.flightId}.csv", "Downloads"))

        override suspend fun shareProcessedCsv(
            flight: SavedFlight,
            analysis: SessionAnalysisResult,
            throwIndex: Int?,
        ): Result<CsvExportResult> =
            Result.success(CsvExportResult("processed_${flight.meta.flightId}.csv", "Share"))
    }
}
