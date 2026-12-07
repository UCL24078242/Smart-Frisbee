package com.smartfrisbee.telemetry.transfer

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryTransferManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private inline fun TestScope.runWithManagerScope(block: (CoroutineScope) -> Unit) {
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            block(managerScope)
        } finally {
            managerScope.cancel()
        }
    }

    private class FakeBleTransport : BleTransport {
        val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
        override val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

        val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
        override val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()

        val _mtu = MutableStateFlow(BleUuids.TARGET_MTU)
        override val mtu: StateFlow<Int> = _mtu.asStateFlow()

        val _rssi = MutableStateFlow<Int?>(null)
        override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

        private val _statusPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

        private val _dataPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

        val writtenControlPayloads = mutableListOf<ByteArray>()
        val autoReconnectHistory = mutableListOf<Boolean>()

        var writeControlResult: (ByteArray) -> Result<Unit> = { Result.success(Unit) }
        var readStatusResult: () -> Result<ByteArray> = { Result.success(ByteArray(BleUuids.STATUS_PAYLOAD_BYTES)) }

        override fun startScan() {
            _connectionState.value = BleConnectionState.Scanning
        }

        override fun stopScan() {
            if (_connectionState.value is BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
        }

        override fun connect(address: String, autoConnect: Boolean) {
            _connectionState.value = BleConnectionState.Connected("SmartFrisbee", address)
        }

        override fun disconnect() {
            _connectionState.value = BleConnectionState.Disconnected
        }

        override fun setAutoReconnect(enabled: Boolean) {
            autoReconnectHistory.add(enabled)
        }

        override suspend fun readStatus(): Result<ByteArray> = readStatusResult()

        override suspend fun writeControl(payload: ByteArray): Result<Unit> {
            writtenControlPayloads.add(payload.copyOf())
            return writeControlResult(payload)
        }

        fun setConnected(name: String = "SmartFrisbee", address: String = "AA:BB:CC:DD:EE:FF") {
            _connectionState.value = BleConnectionState.Connected(name, address)
        }

        fun setDisconnected() {
            _connectionState.value = BleConnectionState.Disconnected
        }

        fun emitStatus(
            state: DiscState,
            flightId: Int = 1,
            sampleCount: Long = 0L,
            sampleRateHz: Int = 100,
            staticMs: Int = 0,
            flags: StatusFlags = StatusFlags(magOk = true, calibrated = true),
        ) {
            val buf = ByteBuffer.allocate(BleUuids.STATUS_PAYLOAD_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
            buf.put(state.code.toByte())
            buf.put(flags.raw.toByte())
            buf.putShort(flightId.toShort())
            buf.putInt(sampleCount.toInt())
            buf.putShort(sampleRateHz.toShort())
            buf.putShort(staticMs.toShort())
            assertTrue(_statusPackets.tryEmit(buf.array()))
        }

        fun emitRawStatus(bytes: ByteArray) {
            assertTrue(_statusPackets.tryEmit(bytes))
        }

        fun emitDataChunk(
            flightId: Int,
            firstIdx: Long,
            samples: List<TelemetrySample>,
        ) {
            val totalBytes = BleUuids.DATA_HEADER_BYTES + samples.size * BleUuids.TELEMETRY_SAMPLE_BYTES
            val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(flightId.toShort())
            buf.putInt(firstIdx.toInt())
            samples.forEach { BinaryCodec.writeSample(it, buf) }
            assertTrue(_dataPackets.tryEmit(buf.array()))
        }

        fun emitRawData(bytes: ByteArray) {
            assertTrue(_dataPackets.tryEmit(bytes))
        }
    }

    private class FailingSaveFlightRepository(
        private val delegate: FlightRepository,
    ) : FlightRepository by delegate {
        var shouldFailSave: Boolean = true
        var saveCallCount: Int = 0

        override suspend fun saveFlight(
            flightId: Int,
            sampleRateHz: Int,
            samples: List<TelemetrySample>,
        ): Result<SavedFlightMeta> {
            saveCallCount++
            if (shouldFailSave) {
                return Result.failure(IOException("Simulated disk full"))
            }
            return delegate.saveFlight(flightId, sampleRateHz, samples)
        }
    }

    private fun sampleAt(index: Int): TelemetrySample = TelemetrySample(
        timestampMs = index * 10L,
        rollDeg = (index % 30).toDouble(),
        pitchDeg = if (index % 15 == 0) 0.0 else -(index % 15).toDouble(),
        yawDeg = (index * 5 % 180).toDouble(),
        aLinXMps2 = 1.25,
        aLinYMps2 = -0.75,
        aLinZMps2 = 9.81,
        velXMps = 5.0 + index * 0.1,
        velYMps = -1.0,
        velZMps = 0.5,
        speedMps = 5.5 + index * 0.1,
        magSpinDps = 2400.0 + index,
        gyroSpinDps = 2390.0 + index,
        flags = 0,
        reserved = 0,
    )

    private fun isOpcode(payload: ByteArray, opcode: Byte): Boolean =
        payload.isNotEmpty() && payload[0] == opcode

    private fun startTransferPayloads(transport: FakeBleTransport): List<Long> =
        transport.writtenControlPayloads
            .filter { isOpcode(it, BleUuids.OPCODE_START_TRANSFER) }
            .map { payload ->
                ByteBuffer.wrap(payload, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            }

    private fun ackPayloads(transport: FakeBleTransport): List<Int> =
        transport.writtenControlPayloads
            .filter { isOpcode(it, BleUuids.OPCODE_ACK_FLIGHT) }
            .map { payload ->
                ByteBuffer.wrap(payload, 1, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            }

    @Test
    fun autoSyncDoesNotTriggerDuringIdleInFlightStaticWaitTranserringOrZeroSamples() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t1"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
                staticThresholdMs = 4_000,
            )

            transport.setConnected()
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 10)
            advanceUntilIdle()
            assertEquals(0f, manager.uiState.value.staticWaitProgressFraction, 1e-5f)

            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 2, sampleCount = 10)
            advanceUntilIdle()
            assertEquals(0f, manager.uiState.value.staticWaitProgressFraction, 1e-5f)

            transport.emitStatus(DiscState.STATIC_WAIT, flightId = 2, sampleCount = 10, staticMs = 2_000)
            advanceUntilIdle()
            assertEquals(0.5f, manager.uiState.value.staticWaitProgressFraction, 1e-5f)

            transport.emitStatus(DiscState.STATIC_WAIT, flightId = 2, sampleCount = 10, staticMs = 6_000)
            advanceUntilIdle()
            assertEquals(1.0f, manager.uiState.value.staticWaitProgressFraction, 1e-5f)

            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 0)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isManualSyncAllowed)

            transport.emitStatus(DiscState.TRANSFERRING, flightId = 3, sampleCount = 10)
            advanceUntilIdle()

            assertTrue(transport.writtenControlPayloads.isEmpty())
        }
    }

    @Test
    fun autoSyncTriggersOnTransferReadyWithSamplesAndManualSyncHonorsGate() = runTest {
        runWithManagerScope { managerScope1 ->
            val transport1 = FakeBleTransport()
            val repo1 = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t2a"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            TelemetryTransferManager(
                bleTransport = transport1,
                flightRepository = repo1,
                scope = managerScope1,
            )

            transport1.setConnected()
            transport1.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 4)
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport1))
        }

        runWithManagerScope { managerScope2 ->
            val transport2 = FakeBleTransport()
            val repo2 = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t2b"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager2 = TelemetryTransferManager(
                bleTransport = transport2,
                flightRepository = repo2,
                scope = managerScope2,
            )
            manager2.setAutoSync(false)
            transport2.setConnected()
            transport2.emitStatus(DiscState.STATIC_WAIT, flightId = 5, sampleCount = 4, staticMs = 1_500)
            advanceUntilIdle()

            manager2.syncNow()
            advanceUntilIdle()
            assertTrue(startTransferPayloads(transport2).isEmpty())
            assertNotNull(manager2.uiState.value.lastError)

            transport2.emitStatus(DiscState.TRANSFER_READY, flightId = 5, sampleCount = 4)
            advanceUntilIdle()
            assertTrue(startTransferPayloads(transport2).isEmpty())
            assertTrue(manager2.uiState.value.isManualSyncAllowed)

            manager2.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport2))
        }
    }

    @Test
    fun sampleCountAboveMaxLimitIsRejectedWithoutAllocation() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t3"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            transport.setConnected()
            transport.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 9,
                sampleCount = TelemetryTransferManager.MAX_SAMPLE_COUNT.toLong() + 1L,
            )
            advanceUntilIdle()

            assertTrue(transport.writtenControlPayloads.isEmpty())
            assertNotNull(manager.uiState.value.lastError)
            assertFalse(manager.uiState.value.isManualSyncAllowed)
            assertEquals(0, manager.uiState.value.partialBufferedCount)
        }
    }

    @Test
    fun staticOnlyControlsRejectedOutsideIdleAndTransferReadyAndAcceptedInside() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t4"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            // Disconnected
            manager.calibrateImu()
            manager.zeroYawVel()
            advanceUntilIdle()
            assertTrue(transport.writtenControlPayloads.isEmpty())
            assertFalse(manager.uiState.value.isStaticControlAllowed)

            // Connected with null status
            transport.setConnected()
            manager.calibrateImu()
            advanceUntilIdle()
            assertTrue(transport.writtenControlPayloads.isEmpty())
            assertFalse(manager.uiState.value.isStaticControlAllowed)

            val disallowedStates = listOf(
                DiscState.IN_FLIGHT,
                DiscState.STATIC_WAIT,
                DiscState.TRANSFERRING,
                DiscState.UNKNOWN,
            )
            for (state in disallowedStates) {
                transport.emitStatus(state, flightId = 1, sampleCount = 5)
                advanceUntilIdle()
                assertFalse(manager.uiState.value.isStaticControlAllowed)
                manager.calibrateImu()
                manager.zeroYawVel()
                advanceUntilIdle()
                assertNotNull(manager.uiState.value.lastError)
            }
            assertTrue(transport.writtenControlPayloads.isEmpty())

            // Allowed in IDLE
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0)
            advanceUntilIdle()
            assertTrue(manager.uiState.value.isStaticControlAllowed)
            manager.calibrateImu()
            manager.zeroYawVel()
            advanceUntilIdle()
            assertEquals(2, transport.writtenControlPayloads.size)
            assertArrayEquals(
                BinaryCodec.encodeControl(ControlCommand.Calibrate),
                transport.writtenControlPayloads[0],
            )
            assertArrayEquals(
                BinaryCodec.encodeControl(ControlCommand.ZeroYawVel),
                transport.writtenControlPayloads[1],
            )

            // Allowed in TRANSFER_READY (with autoSync off so it stays in TRANSFER_READY)
            manager.setAutoSync(false)
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 3)
            advanceUntilIdle()
            assertTrue(manager.uiState.value.isStaticControlAllowed)
            manager.calibrateImu()
            manager.zeroYawVel()
            advanceUntilIdle()
            assertEquals(4, transport.writtenControlPayloads.size)
        }
    }

    @Test
    fun bleDisconnectMidTransferPreservesPartialAndResumesAtNextMissingIdxAcrossRestart() = runTest {
        val storageDir = tempFolder.newFolder("t5")
        val allSamples = List(8) { sampleAt(it) }

        runWithManagerScope { managerScope1 ->
            val transport1 = FakeBleTransport()
            val repo1 = FileFlightRepository(
                storageRootDir = storageDir,
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager1 = TelemetryTransferManager(
                bleTransport = transport1,
                flightRepository = repo1,
                scope = managerScope1,
            )

            transport1.setConnected()
            transport1.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 200)
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport1))

            // Non-contiguous chunks: 0..2 and 5..6
            transport1.emitDataChunk(flightId = 7, firstIdx = 0L, samples = allSamples.subList(0, 3))
            transport1.emitDataChunk(flightId = 7, firstIdx = 5L, samples = allSamples.subList(5, 7))
            advanceUntilIdle()
            assertEquals(5, manager1.uiState.value.partialBufferedCount)

            // Disconnect persists partial buffer and never ACKs
            transport1.setDisconnected()
            advanceUntilIdle()
            assertTrue(ackPayloads(transport1).isEmpty())
        }

        // Recreate repository & manager to verify disk persistence across restart
        runWithManagerScope { managerScope2 ->
            val transport2 = FakeBleTransport()
            val repo2 = FileFlightRepository(
                storageRootDir = storageDir,
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager2 = TelemetryTransferManager(
                bleTransport = transport2,
                flightRepository = repo2,
                scope = managerScope2,
            )
            advanceUntilIdle()
            assertEquals(5, manager2.uiState.value.partialBufferedCount)

            transport2.setConnected()
            transport2.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 200)
            advanceUntilIdle()
            assertEquals(listOf(3L), startTransferPayloads(transport2))

            // Duplicate idx=2 plus missing idx=3,4
            transport2.emitDataChunk(flightId = 7, firstIdx = 2L, samples = allSamples.subList(2, 5))
            advanceUntilIdle()
            assertEquals(7, manager2.uiState.value.partialBufferedCount)

            // Second disconnect -> resumes at 7
            transport2.setDisconnected()
            advanceUntilIdle()
            transport2.setConnected()
            transport2.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 200)
            advanceUntilIdle()
            assertEquals(listOf(3L, 7L), startTransferPayloads(transport2))

            transport2.emitDataChunk(flightId = 7, firstIdx = 7L, samples = listOf(allSamples[7]))
            advanceUntilIdle()

            assertEquals(listOf(7), ackPayloads(transport2))
            assertEquals(1, repo2.flights.value.size)
            val loaded = repo2.loadFlight(repo2.flights.value.first().id).getOrThrow()
            assertEquals(allSamples, loaded.samples)
            assertNull(repo2.loadPartialBuffer())
        }
    }

    @Test
    fun throwInterruptionPreservesPartialAndResumesSameFlightOrDiscardsNewFlight() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t6"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val flight11 = List(5) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            transport.emitDataChunk(flightId = 11, firstIdx = 0L, samples = flight11.subList(0, 2))
            advanceUntilIdle()

            // Throw interruption with same flightId preserves partial buffer without ACK
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertTrue(ackPayloads(transport).isEmpty())

            // Same flightId returns to TRANSFER_READY -> resumes at 2
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            assertEquals(listOf(0L, 2L), startTransferPayloads(transport))

            // Another throw interruption, then new flightId=12 discards old partial buffer
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 12, sampleCount = 4)
            advanceUntilIdle()
            assertEquals(0, manager.uiState.value.partialBufferedCount)
            assertEquals(listOf(0L, 2L, 0L), startTransferPayloads(transport))
        }
    }

    @Test
    fun ackFlightNeverSentWhenSamplesMissingOrSaveFlightFails() = runTest {
        runWithManagerScope { managerScope ->
            val storageDir = tempFolder.newFolder("t7")
            val realRepo = FileFlightRepository(
                storageRootDir = storageDir,
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val failingRepo = FailingSaveFlightRepository(realRepo)
            val transport = FakeBleTransport()
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = failingRepo,
                scope = managerScope,
            )

            val samples = List(4) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 20, sampleCount = 4)
            advanceUntilIdle()

            // Receive 0..2 only (sample 3 missing)
            transport.emitDataChunk(flightId = 20, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(0, failingRepo.saveCallCount)
            assertTrue(ackPayloads(transport).isEmpty())

            // Receive final sample 3 while saveFlight fails -> ACK_FLIGHT must NOT be sent
            transport.emitDataChunk(flightId = 20, firstIdx = 3L, samples = listOf(samples[3]))
            advanceUntilIdle()
            assertEquals(1, failingRepo.saveCallCount)
            assertTrue(ackPayloads(transport).isEmpty())
            assertNotNull(manager.uiState.value.lastError)
            assertEquals(4, manager.uiState.value.partialBufferedCount)
            assertNotNull(realRepo.loadPartialBuffer())

            // Fix repository and retry -> saves flight, sends ACK_FLIGHT, clears partial buffer
            failingRepo.shouldFailSave = false
            manager.syncNow()
            advanceUntilIdle()

            assertEquals(2, failingRepo.saveCallCount)
            assertEquals(listOf(20), ackPayloads(transport))
            assertEquals(1, realRepo.flights.value.size)
            assertNull(realRepo.loadPartialBuffer())
        }
    }

    @Test
    fun chunkIngestionIgnoresWrongFlightIdEmptyChunksOutOfRangeAndMalformedPackets() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t8"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val samples = List(3) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 25, sampleCount = 3)
            advanceUntilIdle()

            // Wrong flightId
            transport.emitDataChunk(flightId = 26, firstIdx = 0L, samples = listOf(samples[0]))
            // Empty chunk
            transport.emitDataChunk(flightId = 25, firstIdx = 0L, samples = emptyList())
            // Out-of-bounds uint32 max and >= sampleCount
            transport.emitDataChunk(flightId = 25, firstIdx = 0xFFFFFFFFL, samples = listOf(samples[0]))
            transport.emitDataChunk(flightId = 25, firstIdx = 3L, samples = listOf(samples[0]))
            // Malformed short DATA packet
            transport.emitRawData(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            // Partial OOB tail: firstIdx=1 with 4 samples -> only indices 1 and 2 valid
            transport.emitDataChunk(
                flightId = 25,
                firstIdx = 1L,
                samples = listOf(samples[1], samples[2], sampleAt(99), sampleAt(100)),
            )
            advanceUntilIdle()

            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertTrue(ackPayloads(transport).isEmpty())

            // Supply missing index 0 -> completes cleanly
            transport.emitDataChunk(flightId = 25, firstIdx = 0L, samples = listOf(samples[0]))
            advanceUntilIdle()

            assertEquals(listOf(25), ackPayloads(transport))
            val saved = repo.loadFlight(repo.flights.value.first().id).getOrThrow()
            assertEquals(samples, saved.samples)
        }
    }

    @Test
    fun pauseTransferSendsPauseOpcodeAndPreservesPartialBufferForResume() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t9"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val samples = List(5) { sampleAt(it) }
            manager.setAutoSync(false)
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 28, sampleCount = 5)
            advanceUntilIdle()

            manager.syncNow()
            advanceUntilIdle()
            transport.emitDataChunk(flightId = 28, firstIdx = 0L, samples = samples.subList(0, 2))
            advanceUntilIdle()

            manager.pauseTransfer()
            advanceUntilIdle()

            assertTrue(transport.writtenControlPayloads.any { isOpcode(it, BleUuids.OPCODE_PAUSE_TRANSFER) })
            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertNotNull(repo.loadPartialBuffer())
            assertTrue(manager.uiState.value.isManualSyncAllowed)

            manager.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L, 2L), startTransferPayloads(transport))

            transport.emitDataChunk(flightId = 28, firstIdx = 2L, samples = samples.subList(2, 5))
            advanceUntilIdle()
            assertEquals(listOf(28), ackPayloads(transport))
        }
    }

    @Test
    fun sameFlightWithChangedSampleCountDiscardsStalePartialBuffer() = runTest {
        runWithManagerScope { managerScope ->
            val storageDir = tempFolder.newFolder("t10")
            val repo = FileFlightRepository(
                storageRootDir = storageDir,
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            repo.savePartialBuffer(
                flightId = 30,
                sampleCount = 5,
                sampleRateHz = 100,
                samples = arrayOf(sampleAt(0), sampleAt(1), sampleAt(2), null, null),
                receivedMask = booleanArrayOf(true, true, true, false, false),
            )

            val transport = FakeBleTransport()
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )
            advanceUntilIdle()
            assertEquals(3, manager.uiState.value.partialBufferedCount)

            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 30, sampleCount = 8)
            advanceUntilIdle()

            assertEquals(0, manager.uiState.value.partialBufferedCount)
            assertEquals(listOf(0L), startTransferPayloads(transport))
        }
    }

    @Test
    fun trailingStatusAfterAckDoesNotRestartTransferUntilIdleResets() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t11"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val samples = List(2) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 2)
            advanceUntilIdle()
            transport.emitDataChunk(flightId = 35, firstIdx = 0L, samples = samples)
            advanceUntilIdle()

            assertEquals(listOf(0L), startTransferPayloads(transport))
            assertEquals(listOf(35), ackPayloads(transport))

            // Trailing TRANSFER_READY for the just-ACKed flight must NOT restart transfer
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 2)
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport))

            // IDLE resets guard
            transport.emitStatus(DiscState.IDLE, flightId = 35, sampleCount = 0)
            advanceUntilIdle()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 2)
            advanceUntilIdle()
            assertEquals(listOf(0L, 0L), startTransferPayloads(transport))
        }
    }

    @Test
    fun progressThroughputMetricsMtuRssiAutoReconnectAndZeroAndroidImports() = runTest {
        runWithManagerScope { managerScope ->
            var nowMs = 1_000L
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t12"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
                clockMs = { nowMs },
            )

            transport._mtu.value = 247
            transport._rssi.value = -59
            manager.setAutoReconnect(false)
            manager.setAutoReconnect(true)
            transport.setConnected()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 40, sampleCount = 10)
            advanceUntilIdle()

            nowMs = 1_500L
            transport.emitDataChunk(
                flightId = 40,
                firstIdx = 0L,
                samples = List(5) { sampleAt(it) },
            )
            advanceUntilIdle()

            val state = manager.uiState.value
            assertEquals(247, state.mtu)
            assertEquals(-59, state.rssi)
            assertEquals(listOf(false, true), transport.autoReconnectHistory)

            val progress = state.transferProgress
            assertNotNull(progress)
            progress!!
            assertEquals(40, progress.flightId)
            assertEquals(5, progress.receivedSamples)
            assertEquals(10, progress.totalSamples)
            assertEquals(500L, progress.elapsedMs)
            assertEquals(320.0, progress.bytesPerSecond, 1e-6)
            assertEquals(0.32, progress.throughputKbPerSec, 1e-6)

            // Reflection check: zero android.* types on TelemetryTransferManager or TransferUiState
            val managerFields = TelemetryTransferManager::class.java.declaredFields.map { it.type.name }
            val stateFields = TransferUiState::class.java.declaredFields.map { it.type.name }
            assertTrue((managerFields + stateFields).none { it.startsWith("android.") })
        }
    }
}
