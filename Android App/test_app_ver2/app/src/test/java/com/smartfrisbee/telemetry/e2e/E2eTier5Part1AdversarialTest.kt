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
import com.smartfrisbee.telemetry.ui.navigation.AppRoutes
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
class E2eTier5Part1AdversarialTest {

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
        assertEquals("flight/flight%201", AppRoutes.flightDetail("flight 1"))
        assertThrowsIllegalArgument { AppRoutes.flightDetail("   ") }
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
