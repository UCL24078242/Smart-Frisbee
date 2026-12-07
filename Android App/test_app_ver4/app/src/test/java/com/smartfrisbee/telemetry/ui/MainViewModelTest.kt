package com.smartfrisbee.telemetry.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.ThrowAnalyzer
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    class MainDispatcherRule(
        val testDispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(testDispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeBleTransport : BleTransport {
        val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
        override val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

        val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
        override val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()

        val _mtu = MutableStateFlow(BleUuids.TARGET_MTU)
        override val mtu: StateFlow<Int> = _mtu.asStateFlow()

        val _rssi = MutableStateFlow<Int?>(null)
        override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

        private val _statusPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

        private val _dataPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

        var scanStartCount = 0
        var scanStopCount = 0
        var disconnectCount = 0
        val connectRequests = mutableListOf<Pair<String, Boolean>>()
        val writtenControlPayloads = mutableListOf<ByteArray>()
        val autoReconnectHistory = mutableListOf<Boolean>()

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
            _connectionState.value = BleConnectionState.Connected("SmartFrisbee-ESP32", address)
        }

        override fun disconnect() {
            disconnectCount++
            _connectionState.value = BleConnectionState.Disconnected
        }

        override fun setAutoReconnect(enabled: Boolean) {
            autoReconnectHistory.add(enabled)
        }

        override suspend fun readStatus(): Result<ByteArray> =
            Result.success(ByteArray(BleUuids.STATUS_PAYLOAD_BYTES))

        override suspend fun writeControl(payload: ByteArray): Result<Unit> {
            writtenControlPayloads.add(payload.copyOf())
            return Result.success(Unit)
        }

        fun emitStatus(
            state: DiscState,
            flightId: Int,
            sampleCount: Long,
            sampleRateHz: Int = 300,
            staticMs: Int = 4000,
            flags: Int = 0x06,
        ) {
            val buf = ByteBuffer.allocate(BleUuids.STATUS_PAYLOAD_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            buf.put(state.code.toByte())
            buf.put(flags.toByte())
            buf.putShort(flightId.toShort())
            buf.putInt(sampleCount.toInt())
            buf.putShort(sampleRateHz.toShort())
            buf.putShort(staticMs.toShort())
            _statusPackets.tryEmit(buf.array())
        }

        fun emitDataChunk(flightId: Int, firstIdx: Int, count: Int) {
            val buf = ByteBuffer.allocate(
                BleUuids.DATA_HEADER_BYTES + count * BleUuids.TELEMETRY_SAMPLE_BYTES
            ).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(flightId.toShort())
            buf.putInt(firstIdx)
            for (i in 0 until count) {
                val sampleIdx = firstIdx + i
                val sample = RawTelemetrySample(
                    timestampMs = sampleIdx * 3L,
                    axRaw = 100 + sampleIdx,
                    ayRaw = -50,
                    azRaw = 2048,
                    gxRaw = 10,
                    gyRaw = -20,
                    gzRaw = 8192,
                    mxRaw = 1000,
                    myRaw = -800,
                    mzRaw = 500,
                    flags = SampleFlags.BIT_MAG_VALID,
                )
                BinaryCodec.writeSample(sample, buf)
            }
            _dataPackets.tryEmit(buf.array())
        }

        fun emitMagCalChunk(samples: List<Triple<Double, Double, Double>>) {
            val buf = ByteBuffer.allocate(
                BleUuids.DATA_HEADER_BYTES + samples.size * BleUuids.TELEMETRY_SAMPLE_BYTES
            ).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(BleUuids.MAG_CAL_FLIGHT_ID.toShort())
            buf.putInt(0)
            samples.forEachIndexed { idx, (mx, my, mz) ->
                val sample = RawTelemetrySample.fromPhysical(
                    timestampMs = idx * 30L,
                    mxUt = mx,
                    myUt = my,
                    mzUt = mz,
                    flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_MAG_CAL_RAW,
                )
                BinaryCodec.writeSample(sample, buf)
            }
            _dataPackets.tryEmit(buf.array())
        }
    }

    private class FakeCsvExportPort : CsvExportPort {
        val rawDownloads = mutableListOf<Triple<SavedFlight, Int?, SessionAnalysisResult?>>()
        val rawShares = mutableListOf<Triple<SavedFlight, Int?, SessionAnalysisResult?>>()
        val processedDownloads = mutableListOf<Triple<SavedFlight, SessionAnalysisResult, Int?>>()
        val processedShares = mutableListOf<Triple<SavedFlight, SessionAnalysisResult, Int?>>()
        var exportResultOverride: Result<CsvExportResult>? = null
        var shareResultOverride: Result<CsvExportResult>? = null

        override suspend fun exportRawToDownloads(
            flight: SavedFlight,
            throwIndex: Int?,
            analysis: SessionAnalysisResult?,
        ): Result<CsvExportResult> {
            rawDownloads.add(Triple(flight, throwIndex, analysis))
            return exportResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "raw_flight_${flight.meta.flightId}_${throwIndex ?: "full"}.csv",
                    destinationLabel = "Downloads",
                    uriString = "content://downloads/raw_flight_${flight.meta.flightId}.csv",
                )
            )
        }

        override suspend fun shareRawCsv(
            flight: SavedFlight,
            throwIndex: Int?,
            analysis: SessionAnalysisResult?,
        ): Result<CsvExportResult> {
            rawShares.add(Triple(flight, throwIndex, analysis))
            return shareResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "raw_flight_${flight.meta.flightId}_${throwIndex ?: "full"}.csv",
                    destinationLabel = "Share Sheet",
                    uriString = "content://share/raw_flight_${flight.meta.flightId}.csv",
                )
            )
        }

        override suspend fun exportProcessedToDownloads(
            flight: SavedFlight,
            analysis: SessionAnalysisResult,
            throwIndex: Int?,
        ): Result<CsvExportResult> {
            processedDownloads.add(Triple(flight, analysis, throwIndex))
            return exportResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "processed_flight_${flight.meta.flightId}_${throwIndex ?: "full"}.csv",
                    destinationLabel = "Downloads",
                )
            )
        }

        override suspend fun shareProcessedCsv(
            flight: SavedFlight,
            analysis: SessionAnalysisResult,
            throwIndex: Int?,
        ): Result<CsvExportResult> {
            processedShares.add(Triple(flight, analysis, throwIndex))
            return shareResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "processed_flight_${flight.meta.flightId}_${throwIndex ?: "full"}.csv",
                    destinationLabel = "Share Sheet",
                )
            )
        }
    }

    private fun createRepo(): FileFlightRepository =
        FileFlightRepository(
            storageRootDir = tempFolder.newFolder(),
            ioDispatcher = mainDispatcherRule.testDispatcher,
        )

    private inline fun TestScope.withViewModel(
        ble: FakeBleTransport = FakeBleTransport(),
        repo: FileFlightRepository = createRepo(),
        csv: FakeCsvExportPort = FakeCsvExportPort(),
        noinline onRelease: () -> Unit = {},
        block: (MainViewModel, FakeBleTransport, FileFlightRepository, FakeCsvExportPort) -> Unit,
    ) {
        val store = ViewModelStore()
        val factory = MainViewModel.Factory(
            bleTransport = ble,
            flightRepository = repo,
            csvExportPort = csv,
            onRelease = onRelease,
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

    private fun sampleFixture(count: Int): List<RawTelemetrySample> =
        List(count) { i ->
            RawTelemetrySample.fromPhysical(
                timestampMs = i * 3L,
                axMps2 = 0.5,
                ayMps2 = 0.0,
                azMps2 = RawTelemetrySample.GRAVITY_MPS2,
                gxDps = 0.0,
                gyDps = 0.0,
                gzDps = 3600.0,
                mxUt = 30.0,
                myUt = 0.0,
                mzUt = 15.0,
            )
        }

    private fun syntheticMultiThrowSession(sampleRateHz: Int = 300): List<RawTelemetrySample> {
        val g = RawTelemetrySample.GRAVITY_MPS2
        val totalSamples = (6.0 * sampleRateHz).toInt()
        return (0 until totalSamples).map { i ->
            val t = i.toDouble() / sampleRateHz.toDouble()
            val ts = (t * 1000.0).toLong()

            // Throw 1: wind-up [0.3..1.3s], release @ 1.3s, flight [1.3..2.3s], catch @ 2.3s
            // Throw 2: wind-up [3.0..4.0s], release @ 4.0s, flight [4.0..5.0s], catch @ 5.0s
            val throw1WindUp = t in 0.3..1.3
            val throw1Flight = t in 1.3..2.3
            val throw1Catch = t in 2.3..2.32

            val throw2WindUp = t in 3.0..4.0
            val throw2Flight = t in 4.0..5.0
            val throw2Catch = t in 5.0..5.02

            val axWorld = when {
                throw1WindUp -> {
                    val p = (t - 0.3)
                    18.0 * p * p
                }
                throw1Catch -> 44.0
                throw2WindUp -> {
                    val p = (t - 3.0)
                    18.0 * p * p
                }
                throw2Catch -> 44.0
                else -> 0.0
            }
            val ayWorld = when {
                throw1WindUp && t > 0.8 -> -8.0 * (t - 0.8) * 2.0
                throw2WindUp && t > 3.5 -> 8.0 * (t - 3.5) * 2.0
                else -> 0.0
            }
            val spinHz = when {
                throw1Flight || (t in 1.25..1.3) -> 10.0 // CCW (+10 Hz)
                throw2Flight || (t in 3.95..4.0) -> -10.0 // CW (-10 Hz)
                else -> 0.0
            }
            val aBody = ThrowAnalyzer.worldToBody(axWorld, ayWorld, g, 0.0, 0.0, 0.0)
            val phase = 2.0 * PI * spinHz * t
            val spinning = spinHz != 0.0
            val mx = if (spinning) 35.0 * cos(phase) else 35.0
            val my = if (spinning) 35.0 * sin(phase) else 0.0

            val isStationary = !throw1WindUp && !throw1Flight && !throw1Catch &&
                !throw2WindUp && !throw2Flight && !throw2Catch
            val flags = SampleFlags.BIT_MAG_VALID or (if (isStationary) SampleFlags.BIT_STATIONARY else 0)

            RawTelemetrySample.fromPhysical(
                timestampMs = ts,
                axMps2 = aBody[0],
                ayMps2 = aBody[1],
                azMps2 = aBody[2],
                gzDps = spinHz * 360.0,
                mxUt = mx,
                myUt = my,
                mzUt = 20.0,
                flags = flags,
            )
        }
    }

    @Test
    fun initialStateAndRefreshPermissionsUpdatesPermissionFields() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, _, _, _ ->
            val initial = viewModel.uiState.value
            assertEquals(BleConnectionState.Disconnected, initial.transferState.connectionState)
            assertTrue(initial.flights.isEmpty())
            assertNull(initial.selectedFlight)
            assertNull(initial.selectedThrowIndex)
            assertFalse(initial.permissionsGranted)

            viewModel.refreshPermissions(
                granted = false,
                missingPermissions = listOf("android.permission.BLUETOOTH_SCAN"),
            )
            advanceUntilIdle()
            val missingState = viewModel.uiState.value
            assertFalse(missingState.permissionsGranted)
            assertEquals(listOf("android.permission.BLUETOOTH_SCAN"), missingState.permissionMissingList)

            viewModel.refreshPermissions(granted = true)
            advanceUntilIdle()
            val grantedState = viewModel.uiState.value
            assertTrue(grantedState.permissionsGranted)
            assertTrue(grantedState.permissionMissingList.isEmpty())
        }
    }

    @Test
    fun bleActionsWireThroughToTransportAndTransferManager() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, ble, _, _ ->
            ble._discoveredDevices.value = listOf(
                DiscoveredBleDevice(name = "SmartFrisbee-ESP32", address = "AA:BB:CC:DD:EE:FF", rssi = -58)
            )
            advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.discoveredDevices.size)

            viewModel.startScan()
            assertEquals(1, ble.scanStartCount)
            viewModel.stopScan()
            assertEquals(1, ble.scanStopCount)

            viewModel.setAutoReconnect(false)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.transferState.autoReconnectEnabled)

            viewModel.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()
            assertEquals(listOf("AA:BB:CC:DD:EE:FF" to false), ble.connectRequests)

            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.transferState.isManualSyncAllowed)

            viewModel.disconnect()
            advanceUntilIdle()
            assertEquals(1, ble.disconnectCount)
            assertEquals(BleConnectionState.Disconnected, viewModel.uiState.value.transferState.connectionState)
        }
    }

    @Test
    fun completedTransferPopulatesFlightsAndConsumesNewlySavedFlightOnce() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, ble, _, _ ->
            viewModel.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 3L)
            advanceUntilIdle()
            ble.emitDataChunk(flightId = 7, firstIdx = 0, count = 3)
            advanceUntilIdle()

            val stateAfterSave = viewModel.uiState.value
            assertEquals(1, stateAfterSave.flights.size)
            assertEquals(7, stateAfterSave.transferState.lastSavedFlightMeta?.flightId)
            assertEquals(7, stateAfterSave.newlySavedFlight?.flightId)

            viewModel.consumeNewlySavedFlight()
            advanceUntilIdle()

            val afterConsume = viewModel.uiState.value
            assertNull(afterConsume.newlySavedFlight)
            assertNotNull(afterConsume.transferState.lastSavedFlightMeta)
            assertEquals(7, afterConsume.transferState.lastSavedFlightMeta?.flightId)
        }
    }

    @Test
    fun selectFlightLoadsSessionAnalysisAndDeleteFlightClearsSelectedAndExportState() = runTest(mainDispatcherRule.testDispatcher) {
        val repo = createRepo()
        val f1 = repo.saveFlight(flightId = 1, sampleRateHz = 300, samples = sampleFixture(10)).getOrThrow()
        repo.saveFlight(flightId = 2, sampleRateHz = 300, samples = sampleFixture(5)).getOrThrow()

        withViewModel(repo = repo) { viewModel, _, _, _ ->
            assertEquals(2, viewModel.uiState.value.flights.size)

            viewModel.selectFlight(f1.id)
            advanceUntilIdle()
            assertEquals(f1.id, viewModel.uiState.value.selectedFlight?.meta?.id)
            assertEquals(10, viewModel.uiState.value.selectedFlight?.samples?.size)
            assertNotNull(viewModel.uiState.value.selectedFlightAnalysis)
            assertNull(viewModel.uiState.value.selectedFlightError)

            viewModel.selectFlight("missing_id")
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.selectedFlight)
            assertNull(viewModel.uiState.value.selectedFlightAnalysis)
            assertNotNull(viewModel.uiState.value.selectedFlightError)

            viewModel.selectFlight(f1.id)
            viewModel.selectExportFlight(f1.id)
            advanceUntilIdle()
            assertEquals(f1.id, viewModel.uiState.value.exportSelectedFlightId)
            assertEquals(f1.id, viewModel.uiState.value.exportSelectedFlight?.meta?.id)
            assertNotNull(viewModel.uiState.value.exportSelectedAnalysis)

            viewModel.deleteFlight(f1.id)
            advanceUntilIdle()
            val afterDelete = viewModel.uiState.value
            assertEquals(1, afterDelete.flights.size)
            assertNull(afterDelete.selectedFlight)
            assertNull(afterDelete.selectedFlightAnalysis)
            assertEquals("Deleted flight", afterDelete.flightActionMessage)
            assertNull(afterDelete.flightActionError)
            assertNull(afterDelete.exportStatusMessage)
            assertNull(afterDelete.exportError)

            viewModel.clearFlightActionFeedback()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.flightActionMessage)
            assertNull(viewModel.uiState.value.flightActionError)

            viewModel.deleteFlight("missing_id")
            advanceUntilIdle()
            val afterMissingDelete = viewModel.uiState.value
            assertNull(afterMissingDelete.flightActionMessage)
            assertTrue(afterMissingDelete.flightActionError?.startsWith("Failed to delete flight:") == true)
        }
    }

    @Test
    fun rawAndProcessedCsvExportsForFullSessionAndIndividualThrowsReportFeedback() = runTest(mainDispatcherRule.testDispatcher) {
        val repo = createRepo()
        val meta = repo.saveFlight(
            flightId = 4,
            sampleRateHz = 300,
            samples = syntheticMultiThrowSession(),
        ).getOrThrow()

        withViewModel(repo = repo) { viewModel, _, _, csv ->
            viewModel.selectFlight(meta.id)
            advanceUntilIdle()
            val loaded = viewModel.uiState.value.selectedFlight!!
            val analysis = viewModel.uiState.value.selectedFlightAnalysis!!
            assertTrue(analysis.throwCount >= 1)

            // Full session Raw + Processed exports
            viewModel.exportRawToDownloads(loaded, throwIndex = null)
            advanceUntilIdle()
            assertEquals(1, csv.rawDownloads.size)
            assertNull(csv.rawDownloads[0].second)
            assertFalse(viewModel.uiState.value.isExportError)
            assertEquals("Downloads", viewModel.uiState.value.lastExportResult?.destinationLabel)

            viewModel.exportProcessedToDownloads(loaded, throwIndex = null)
            advanceUntilIdle()
            assertEquals(1, csv.processedDownloads.size)
            assertNull(csv.processedDownloads[0].third)

            // Individual throw Raw + Processed exports via ById (ExportScreen path)
            viewModel.shareRawCsvById(meta.id, throwIndex = 0)
            advanceUntilIdle()
            assertEquals(1, csv.rawShares.size)
            assertEquals(0, csv.rawShares[0].second)

            viewModel.shareProcessedCsvById(meta.id, throwIndex = 0)
            advanceUntilIdle()
            assertEquals(1, csv.processedShares.size)
            assertEquals(0, csv.processedShares[0].third)

            // Failure path
            csv.exportResultOverride = Result.failure(IOException("Disk full"))
            viewModel.exportRawToDownloadsById(meta.id, throwIndex = null)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isExportError)
            assertNull(viewModel.uiState.value.lastExportResult)
            assertTrue(viewModel.uiState.value.exportError?.contains("Disk full") == true)

            viewModel.clearExportStatusMessage()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.exportStatusMessage)
            assertNull(viewModel.uiState.value.exportError)
            assertNull(viewModel.uiState.value.lastExportResult)
            assertFalse(viewModel.uiState.value.isExportError)
        }
    }

    @Test
    fun selectThrowUpdatesSelectedThrowIndexAndRejectsOutOfBounds() = runTest(mainDispatcherRule.testDispatcher) {
        val repo = createRepo()
        val meta = repo.saveFlight(
            flightId = 12,
            sampleRateHz = 300,
            samples = syntheticMultiThrowSession(),
        ).getOrThrow()

        withViewModel(repo = repo) { viewModel, _, _, _ ->
            viewModel.selectFlight(meta.id)
            advanceUntilIdle()

            val analysis = viewModel.uiState.value.selectedFlightAnalysis
            assertNotNull(analysis)
            assertEquals(2, analysis!!.throwCount)
            assertNull(viewModel.uiState.value.selectedThrowIndex)

            viewModel.selectThrow(1)
            advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.selectedThrowIndex)

            viewModel.selectThrow(99)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.selectedThrowIndex)

            viewModel.selectThrow(0)
            advanceUntilIdle()
            assertEquals(0, viewModel.uiState.value.selectedThrowIndex)

            viewModel.selectThrow(null)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.selectedThrowIndex)
        }
    }

    @Test
    fun pauseTransferDisablesAutoSyncSoTransferReadyDoesNotImmediatelyRestart() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, ble, _, _ ->
            assertTrue(viewModel.uiState.value.transferState.autoSyncEnabled)

            viewModel.connectToDevice("AA:BB:CC:DD:EE:FF")
            advanceUntilIdle()

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 9, sampleCount = 5L)
            advanceUntilIdle()
            assertEquals(1, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.StartTransfer(0L)), ble.writtenControlPayloads[0])

            ble.emitDataChunk(flightId = 9, firstIdx = 0, count = 2)
            advanceUntilIdle()

            viewModel.pauseTransfer()
            advanceUntilIdle()

            val pausedState = viewModel.uiState.value.transferState
            assertFalse(pausedState.autoSyncEnabled)
            assertEquals(2, pausedState.partialBufferedCount)
            assertEquals(2, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.PauseTransfer), ble.writtenControlPayloads[1])

            // ESP32 responds with STATUS(TRANSFER_READY): must NOT auto-restart START_TRANSFER
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 9, sampleCount = 5L)
            advanceUntilIdle()
            assertEquals(2, ble.writtenControlPayloads.size)

            // Manual sync resumes cleanly from next_missing_idx = 2
            viewModel.syncNow()
            advanceUntilIdle()
            assertEquals(3, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.StartTransfer(2L)), ble.writtenControlPayloads[2])
        }
    }

    @Test
    fun calibrationActionsWireThroughViewModelAndStreamMagCalState() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, ble, _, _ ->
            viewModel.connectToDevice("AA:BB:CC:DD:EE:FF")
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()

            viewModel.calibrateImu()
            advanceUntilIdle()
            assertEquals(1, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.CalibrateImu), ble.writtenControlPayloads[0])

            viewModel.startMagCalibration()
            advanceUntilIdle()
            assertEquals(2, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.StartMagCal), ble.writtenControlPayloads[1])
            assertTrue(viewModel.uiState.value.magCalState.isActive)

            ble.emitStatus(DiscState.CALIBRATING_MAG, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()

            // Emit 120 samples distributed across a 3D sphere with hard-iron offset (20, -10, 15) uT
            val calSamples = (0 until 120).map { i ->
                val phi = 2.0 * PI * i / 20.0
                val cosTheta = -0.9 + 1.8 * (i.toDouble() / 119.0)
                val sinTheta = kotlin.math.sqrt((1.0 - cosTheta * cosTheta).coerceAtLeast(0.0))
                Triple(
                    20.0 + 45.0 * sinTheta * cos(phi),
                    -10.0 + 45.0 * sinTheta * sin(phi),
                    15.0 + 45.0 * cosTheta,
                )
            }
            calSamples.chunked(9).forEach { chunk ->
                ble.emitMagCalChunk(chunk)
            }
            advanceUntilIdle()

            val streamingState = viewModel.uiState.value.magCalState
            assertEquals(120, streamingState.sampleCount)
            assertTrue(streamingState.coveredBins > 0)
            assertTrue(streamingState.coverageFraction > 0f)
            assertTrue(streamingState.canManualFinish)

            viewModel.finishAndApplyMagCalibration()
            advanceUntilIdle()

            val completedState = viewModel.uiState.value.magCalState
            assertFalse(completedState.isActive)
            assertTrue(completedState.isCompleted)
            assertNotNull(completedState.result)
            assertEquals(3, ble.writtenControlPayloads.size)
            assertEquals(BleUuids.SET_MAG_CAL_PAYLOAD_BYTES, ble.writtenControlPayloads[2].size)
            assertEquals(BleUuids.OPCODE_SET_MAG_CAL, ble.writtenControlPayloads[2][0])

            viewModel.resetMagCalibrationUiState()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.magCalState.isCompleted)
            assertEquals(0, viewModel.uiState.value.magCalState.sampleCount)

            // Verify StopMagCal cancellation path once disc returns to IDLE
            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
            advanceUntilIdle()
            viewModel.startMagCalibration()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.magCalState.isActive)
            viewModel.stopMagCalibration()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.magCalState.isActive)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.StopMagCal), ble.writtenControlPayloads.last())
        }
    }

    @Test
    fun onClearedInvokesOnReleaseViaViewModelStore() = runTest(mainDispatcherRule.testDispatcher) {
        var releaseCalls = 0
        val store = ViewModelStore()
        val factory = MainViewModel.Factory(
            bleTransport = FakeBleTransport(),
            flightRepository = createRepo(),
            csvExportPort = FakeCsvExportPort(),
            onRelease = { releaseCalls++ },
        )
        ViewModelProvider(store, factory)[MainViewModel::class.java]
        advanceUntilIdle()

        assertEquals(0, releaseCalls)
        store.clear()
        advanceUntilIdle()
        assertEquals(1, releaseCalls)
    }
}
