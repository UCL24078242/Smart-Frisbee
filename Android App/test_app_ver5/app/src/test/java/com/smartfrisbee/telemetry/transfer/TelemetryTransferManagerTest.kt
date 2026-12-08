package com.smartfrisbee.telemetry.transfer

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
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
            sampleRateHz: Int = 300,
            staticMs: Int = 0,
            flags: StatusFlags = StatusFlags(magOk = true, imuOk = true),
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
            samples: List<RawTelemetrySample>,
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
            samples: List<RawTelemetrySample>,
        ): Result<SavedFlightMeta> {
            saveCallCount++
            if (shouldFailSave) {
                return Result.failure(IOException("Simulated disk full"))
            }
            return delegate.saveFlight(flightId, sampleRateHz, samples)
        }
    }

    private fun sampleAt(index: Int): RawTelemetrySample = RawTelemetrySample(
        timestampMs = index * 3L,
        axRaw = 100 + index,
        ayRaw = -50,
        azRaw = 2048,
        gxRaw = 80,
        gyRaw = -40,
        gzRaw = 8192 + index,
        mxRaw = 1024,
        myRaw = -512,
        mzRaw = 256,
        flags = SampleFlags.BIT_MAG_VALID,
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

    private fun forceTransferPayloads(transport: FakeBleTransport): List<Long> =
        transport.writtenControlPayloads
            .filter { isOpcode(it, BleUuids.OPCODE_FORCE_TRANSFER) }
            .map { payload ->
                ByteBuffer.wrap(payload, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            }

    private fun clearBufferCount(transport: FakeBleTransport): Int =
        transport.writtenControlPayloads.count {
            it.size == 1 && it[0] == BleUuids.OPCODE_CLEAR_BUFFER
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
            transport1.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport1))

            transport1.emitDataChunk(flightId = 7, firstIdx = 0L, samples = allSamples.subList(0, 3))
            transport1.emitDataChunk(flightId = 7, firstIdx = 5L, samples = allSamples.subList(5, 7))
            advanceUntilIdle()
            assertEquals(5, manager1.uiState.value.partialBufferedCount)

            transport1.setDisconnected()
            advanceUntilIdle()
            assertTrue(ackPayloads(transport1).isEmpty())
        }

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
            transport2.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(listOf(3L), startTransferPayloads(transport2))

            transport2.emitDataChunk(flightId = 7, firstIdx = 2L, samples = allSamples.subList(2, 5))
            advanceUntilIdle()
            assertEquals(7, manager2.uiState.value.partialBufferedCount)

            transport2.setDisconnected()
            advanceUntilIdle()
            transport2.setConnected()
            transport2.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 8, sampleRateHz = 300)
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

            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertTrue(ackPayloads(transport).isEmpty())

            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 5)
            advanceUntilIdle()
            assertEquals(listOf(0L, 2L), startTransferPayloads(transport))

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

            transport.emitDataChunk(flightId = 20, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(0, failingRepo.saveCallCount)
            assertTrue(ackPayloads(transport).isEmpty())

            transport.emitDataChunk(flightId = 20, firstIdx = 3L, samples = listOf(samples[3]))
            advanceUntilIdle()
            assertEquals(1, failingRepo.saveCallCount)
            assertTrue(ackPayloads(transport).isEmpty())
            assertNotNull(manager.uiState.value.lastError)
            assertEquals(4, manager.uiState.value.partialBufferedCount)
            assertNotNull(realRepo.loadPartialBuffer())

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

            transport.emitDataChunk(flightId = 26, firstIdx = 0L, samples = listOf(samples[0]))
            transport.emitDataChunk(flightId = 25, firstIdx = 0L, samples = emptyList())
            transport.emitDataChunk(flightId = 25, firstIdx = 0xFFFFFFFFL, samples = listOf(samples[0]))
            transport.emitDataChunk(flightId = 25, firstIdx = 3L, samples = listOf(samples[0]))
            transport.emitRawData(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            transport.emitDataChunk(
                flightId = 25,
                firstIdx = 1L,
                samples = listOf(samples[1], samples[2], sampleAt(99), sampleAt(100)),
            )
            advanceUntilIdle()

            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertTrue(ackPayloads(transport).isEmpty())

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
                sampleRateHz = 300,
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

            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 2)
            advanceUntilIdle()
            assertEquals(listOf(0L), startTransferPayloads(transport))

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
            // 5 samples * 24 bytes / 0.5 s = 240.0 B/s
            assertEquals(240.0, progress.bytesPerSecond, 1e-6)
            assertEquals(0.24, progress.throughputKbPerSec, 1e-6)

            val managerFields = TelemetryTransferManager::class.java.declaredFields.map { it.type.name }
            val stateFields = TransferUiState::class.java.declaredFields.map { it.type.name }
            assertTrue((managerFields + stateFields).none { it.startsWith("android.") })
        }
    }

    @Test
    fun calibrateImuChecksStaticStateAndTracksCompletion() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t13"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            // Disconnected -> rejected
            manager.calibrateImu()
            advanceUntilIdle()
            assertTrue(transport.writtenControlPayloads.isEmpty())
            assertNotNull(manager.uiState.value.lastError)

            transport.setConnected()
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 1, sampleCount = 10)
            advanceUntilIdle()
            manager.calibrateImu()
            advanceUntilIdle()
            assertTrue(transport.writtenControlPayloads.isEmpty())

            // IDLE -> sends 0x04 CALIBRATE_IMU
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0)
            advanceUntilIdle()
            manager.calibrateImu()
            advanceUntilIdle()
            assertEquals(1, transport.writtenControlPayloads.size)
            assertArrayEquals(byteArrayOf(BleUuids.OPCODE_CALIBRATE_IMU), transport.writtenControlPayloads[0])

            transport.emitStatus(
                DiscState.CALIBRATING_IMU,
                flightId = 1,
                sampleCount = 0,
                flags = StatusFlags(magOk = true, imuOk = true, imuCalibrated = false),
            )
            advanceUntilIdle()
            assertEquals(DiscState.CALIBRATING_IMU, manager.uiState.value.currentStatus?.state)

            transport.emitStatus(
                DiscState.IDLE,
                flightId = 1,
                sampleCount = 0,
                flags = StatusFlags(magOk = true, imuOk = true, imuCalibrated = true),
            )
            advanceUntilIdle()
            assertEquals(true, manager.uiState.value.currentStatus?.flags?.imuCalibrated)
            assertEquals("IMU calibration complete", manager.uiState.value.statusMessage)
        }
    }

    @Test
    fun magCalibrationRoutes0xFFFFStreamToTrackerAndAutoAppliesSetMagCal() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t14"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            transport.setConnected()
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0)
            advanceUntilIdle()

            manager.startMagCalibration()
            advanceUntilIdle()
            assertEquals(1, transport.writtenControlPayloads.size)
            assertArrayEquals(byteArrayOf(BleUuids.OPCODE_START_MAG_CAL), transport.writtenControlPayloads[0])
            assertTrue(manager.magCalUiState.value.isActive)

            transport.emitStatus(DiscState.CALIBRATING_MAG, flightId = 1, sampleCount = 0)
            advanceUntilIdle()

            // Emit 260 well-distributed spherical points over flightId = 0xFFFF
            val goldenAngle = kotlin.math.PI * (3.0 - kotlin.math.sqrt(5.0))
            val trueB = doubleArrayOf(35.0, -24.0, 14.0)
            for (i in 0 until 260) {
                val z = 1.0 - (2.0 * (i + 0.5)) / 260.0
                val r = kotlin.math.sqrt((1.0 - z * z).coerceAtLeast(0.0))
                val theta = goldenAngle * i.toDouble()
                val s = RawTelemetrySample.fromPhysical(
                    timestampMs = i * 30L,
                    mxUt = trueB[0] + 45.0 * r * kotlin.math.cos(theta),
                    myUt = trueB[1] + 45.0 * r * kotlin.math.sin(theta),
                    mzUt = trueB[2] + 45.0 * z,
                    flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_MAG_CAL_RAW,
                )
                transport.emitDataChunk(flightId = BleUuids.MAG_CAL_FLIGHT_ID, firstIdx = i.toLong(), samples = listOf(s))
            }
            advanceUntilIdle()

            // Auto-triggered SetMagCal (53 B, opcode 0x07) without creating any saved flight
            assertEquals(0, repo.flights.value.size)
            assertEquals(0, manager.uiState.value.partialBufferedCount)
            assertEquals(2, transport.writtenControlPayloads.size)
            val setMagPayload = transport.writtenControlPayloads[1]
            assertEquals(BleUuids.SET_MAG_CAL_PAYLOAD_BYTES, setMagPayload.size)
            assertEquals(BleUuids.OPCODE_SET_MAG_CAL, setMagPayload[0])

            val calState = manager.magCalUiState.value
            assertFalse(calState.isActive)
            assertTrue(calState.isCompleted)
            assertTrue(calState.isSufficient)
            assertEquals(250, calState.sampleCount)
            val solved = calState.result
            assertNotNull(solved)
            solved!!
            assertEquals(trueB[0], solved.hardIronUt[0], 0.5)
            assertEquals(trueB[1], solved.hardIronUt[1], 0.5)
            assertEquals(trueB[2], solved.hardIronUt[2], 0.5)
        }
    }

    @Test
    fun magCalibrationSupportsManualFinishAndStopCancel() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t15"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            transport.setConnected()
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0)
            advanceUntilIdle()

            manager.startMagCalibration()
            advanceUntilIdle()
            transport.emitStatus(DiscState.CALIBRATING_MAG, flightId = 1, sampleCount = 0)
            advanceUntilIdle()

            // Emit 110 samples (>= canManualFinish 100, < auto-finish 250)
            val goldenAngle = kotlin.math.PI * (3.0 - kotlin.math.sqrt(5.0))
            for (i in 0 until 110) {
                val z = 1.0 - (2.0 * (i + 0.5)) / 110.0
                val r = kotlin.math.sqrt((1.0 - z * z).coerceAtLeast(0.0))
                val theta = goldenAngle * i.toDouble()
                val s = RawTelemetrySample.fromPhysical(
                    timestampMs = i * 30L,
                    mxUt = 40.0 * r * kotlin.math.cos(theta),
                    myUt = 40.0 * r * kotlin.math.sin(theta),
                    mzUt = 40.0 * z,
                    flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_MAG_CAL_RAW,
                )
                transport.emitDataChunk(flightId = BleUuids.MAG_CAL_FLIGHT_ID, firstIdx = i.toLong(), samples = listOf(s))
            }
            advanceUntilIdle()
            assertTrue(manager.magCalUiState.value.canManualFinish)
            assertFalse(manager.magCalUiState.value.isSufficient)
            assertFalse(manager.magCalUiState.value.isCompleted)

            // Manual finish sends SET_MAG_CAL
            manager.finishAndApplyMagCalibration()
            advanceUntilIdle()
            assertEquals(2, transport.writtenControlPayloads.size)
            assertEquals(BleUuids.OPCODE_SET_MAG_CAL, transport.writtenControlPayloads[1][0])
            assertTrue(manager.magCalUiState.value.isCompleted)

            // Start again and cancel via stopMagCalibration -> sends 0x06 STOP_MAG_CAL
            manager.startMagCalibration()
            advanceUntilIdle()
            manager.stopMagCalibration()
            advanceUntilIdle()
            assertEquals(BleUuids.OPCODE_START_MAG_CAL, transport.writtenControlPayloads[2][0])
            assertEquals(BleUuids.OPCODE_STOP_MAG_CAL, transport.writtenControlPayloads[3][0])
            assertFalse(manager.magCalUiState.value.isActive)
            assertEquals(0, manager.magCalUiState.value.sampleCount)
        }
    }

    @Test
    fun forceTransferFromInFlightHandlesSampleCountGrowthAndCompletes() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t16"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val allSamples = List(6) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 41, sampleCount = 3)
            advanceUntilIdle()

            assertTrue(manager.uiState.value.isForceTransferAllowed)
            manager.forceTransfer()
            advanceUntilIdle()
            assertEquals(listOf(0L), forceTransferPayloads(transport))
            assertFalse(manager.uiState.value.isForceTransferAllowed)

            // Sample count grew from 3 to 6 on ESP32 before logging froze into TRANSFERRING
            transport.emitStatus(DiscState.TRANSFERRING, flightId = 41, sampleCount = 6, sampleRateHz = 300)
            advanceUntilIdle()

            transport.emitDataChunk(flightId = 41, firstIdx = 0L, samples = allSamples.subList(0, 3))
            transport.emitDataChunk(flightId = 41, firstIdx = 3L, samples = allSamples.subList(3, 6))
            advanceUntilIdle()

            assertEquals(listOf(41), ackPayloads(transport))
            assertEquals(1, repo.flights.value.size)
            val loaded = repo.loadFlight(repo.flights.value.first().id).getOrThrow()
            assertEquals(allSamples, loaded.samples)
            assertNull(repo.loadPartialBuffer())
        }
    }

    @Test
    fun forceTransferFromStaticWaitSendsZeroStartIdxAndCompletesTransfer() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t17"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val samples = List(4) { sampleAt(it) }
            transport.setConnected()
            transport.emitStatus(DiscState.STATIC_WAIT, flightId = 42, sampleCount = 4, staticMs = 1_200)
            advanceUntilIdle()

            assertTrue(manager.uiState.value.isForceTransferAllowed)
            manager.forceTransfer()
            advanceUntilIdle()
            assertEquals(listOf(0L), forceTransferPayloads(transport))

            transport.emitStatus(DiscState.TRANSFERRING, flightId = 42, sampleCount = 4, sampleRateHz = 300)
            transport.emitDataChunk(flightId = 42, firstIdx = 0L, samples = samples)
            advanceUntilIdle()

            assertEquals(listOf(42), ackPayloads(transport))
            assertEquals(1, repo.flights.value.size)
            val loaded = repo.loadFlight(repo.flights.value.first().id).getOrThrow()
            assertEquals(samples, loaded.samples)
        }
    }

    @Test
    fun clearPsramDiscardsLocalPartialBufferAndSendsOpcodeFromAllowedStates() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t18"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            val samples = List(6) { sampleAt(it) }
            manager.setAutoSync(false)
            transport.setConnected()

            // Clear from IN_FLIGHT
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 50, sampleCount = 5)
            advanceUntilIdle()
            manager.clearPsram()
            advanceUntilIdle()
            assertEquals(1, clearBufferCount(transport))

            // Start transfer on TRANSFER_READY, buffer partial chunks, then clear from TRANSFERRING
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 51, sampleCount = 6)
            advanceUntilIdle()
            manager.syncNow()
            advanceUntilIdle()
            transport.emitStatus(DiscState.TRANSFERRING, flightId = 51, sampleCount = 6)
            transport.emitDataChunk(flightId = 51, firstIdx = 0L, samples = samples.subList(0, 3))
            advanceUntilIdle()
            assertEquals(3, manager.uiState.value.partialBufferedCount)

            manager.clearPsram()
            advanceUntilIdle()
            assertEquals(2, clearBufferCount(transport))
            assertEquals(0, manager.uiState.value.partialBufferedCount)
            assertNull(repo.loadPartialBuffer())
            assertNull(manager.uiState.value.transferProgress)

            // Buffer partial again and clear from TRANSFER_READY
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 52, sampleCount = 6)
            advanceUntilIdle()
            manager.syncNow()
            advanceUntilIdle()
            transport.emitDataChunk(flightId = 52, firstIdx = 0L, samples = samples.subList(0, 2))
            advanceUntilIdle()
            manager.pauseTransfer()
            advanceUntilIdle()
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 52, sampleCount = 6)
            advanceUntilIdle()
            assertEquals(2, manager.uiState.value.partialBufferedCount)
            assertNotNull(repo.loadPartialBuffer())

            manager.clearPsram()
            advanceUntilIdle()
            assertEquals(3, clearBufferCount(transport))
            assertEquals(0, manager.uiState.value.partialBufferedCount)
            assertNull(repo.loadPartialBuffer())
        }
    }

    @Test
    fun clearPsramIsRejectedWhileCalibrating() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t19"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )

            transport.setConnected()
            transport.emitStatus(DiscState.CALIBRATING_IMU, flightId = 1, sampleCount = 10)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isClearPsramAllowed)
            manager.clearPsram()
            advanceUntilIdle()
            assertEquals(0, clearBufferCount(transport))
            assertNotNull(manager.uiState.value.lastError)

            transport.emitStatus(DiscState.CALIBRATING_MAG, flightId = 1, sampleCount = 10)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isClearPsramAllowed)
            manager.clearPsram()
            advanceUntilIdle()
            assertEquals(0, clearBufferCount(transport))
        }
    }

    @Test
    fun forceTransferAndClearPsramAllowedFlagsAcrossStates() = runTest {
        runWithManagerScope { managerScope ->
            val transport = FakeBleTransport()
            val repo = FileFlightRepository(
                storageRootDir = tempFolder.newFolder("t20"),
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )
            val manager = TelemetryTransferManager(
                bleTransport = transport,
                flightRepository = repo,
                scope = managerScope,
            )
            manager.setAutoSync(false)

            // Disconnected
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertFalse(manager.uiState.value.isClearPsramAllowed)

            // Connected, IDLE with 0 samples
            transport.setConnected()
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertFalse(manager.uiState.value.isClearPsramAllowed)

            // Connected, IDLE with >0 samples (e.g. partial or residual)
            transport.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 5)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // IN_FLIGHT with samples > 0
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 2, sampleCount = 5)
            advanceUntilIdle()
            assertTrue(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // IN_FLIGHT with 0 samples
            transport.emitStatus(DiscState.IN_FLIGHT, flightId = 2, sampleCount = 0)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // STATIC_WAIT with samples > 0
            transport.emitStatus(DiscState.STATIC_WAIT, flightId = 2, sampleCount = 5, staticMs = 1_000)
            advanceUntilIdle()
            assertTrue(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // TRANSFER_READY with samples > 0
            transport.emitStatus(DiscState.TRANSFER_READY, flightId = 2, sampleCount = 5)
            advanceUntilIdle()
            assertTrue(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // TRANSFERRING
            transport.emitStatus(DiscState.TRANSFERRING, flightId = 2, sampleCount = 5)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertTrue(manager.uiState.value.isClearPsramAllowed)

            // CALIBRATING_IMU / CALIBRATING_MAG
            transport.emitStatus(DiscState.CALIBRATING_IMU, flightId = 2, sampleCount = 5)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertFalse(manager.uiState.value.isClearPsramAllowed)

            transport.emitStatus(DiscState.CALIBRATING_MAG, flightId = 2, sampleCount = 5)
            advanceUntilIdle()
            assertFalse(manager.uiState.value.isForceTransferAllowed)
            assertFalse(manager.uiState.value.isClearPsramAllowed)
        }
    }
}
