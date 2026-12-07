package com.smartfrisbee.telemetry.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.smartfrisbee.telemetry.analysis.ReleaseShape
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.analysis.ThrowType
import com.smartfrisbee.telemetry.analysis.ThrowerHandedness
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.TelemetrySample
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
            sampleRateHz: Int = 100,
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
                buf.putInt(sampleIdx * 10) // timestamp_ms
                buf.putShort((100 + sampleIdx).toShort()) // roll_cdeg
                buf.putShort((-50).toShort()) // pitch_cdeg
                buf.putShort(250.toShort()) // yaw_cdeg
                buf.putShort(10.toShort()) // a_lin_x
                buf.putShort(20.toShort()) // a_lin_y
                buf.putShort(30.toShort()) // a_lin_z
                buf.putShort(500.toShort()) // vel_x
                buf.putShort(0.toShort()) // vel_y
                buf.putShort(0.toShort()) // vel_z
                buf.putShort(500.toShort()) // speed_cms
                buf.putShort(3600.toShort()) // mag_spin_dps
                buf.putShort(3550.toShort()) // gyro_spin_dps
                buf.putShort(0.toShort()) // flags
                buf.putShort(0.toShort()) // reserved
            }
            _dataPackets.tryEmit(buf.array())
        }
    }

    private class FakeCsvExportPort : CsvExportPort {
        val exportedFlights = mutableListOf<SavedFlight>()
        val sharedFlights = mutableListOf<SavedFlight>()
        val exportedAnalyses = mutableListOf<Pair<SavedFlight, ThrowAnalysisResult>>()
        val sharedAnalyses = mutableListOf<Pair<SavedFlight, ThrowAnalysisResult>>()
        var exportResultOverride: Result<CsvExportResult>? = null
        var shareResultOverride: Result<CsvExportResult>? = null

        override suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> {
            exportedFlights.add(flight)
            return exportResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "flight_${flight.meta.flightId}.csv",
                    destinationLabel = "Downloads",
                    uriString = "content://downloads/flight_${flight.meta.flightId}.csv",
                )
            )
        }

        override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> {
            sharedFlights.add(flight)
            return shareResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "flight_${flight.meta.flightId}.csv",
                    destinationLabel = "Share Sheet",
                    uriString = "content://share/flight_${flight.meta.flightId}.csv",
                )
            )
        }

        override suspend fun exportAnalysisToDownloads(
            flight: SavedFlight,
            analysis: ThrowAnalysisResult,
        ): Result<CsvExportResult> {
            exportedAnalyses.add(flight to analysis)
            return exportResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "analysis_${flight.meta.flightId}.csv",
                    destinationLabel = "Downloads",
                )
            )
        }

        override suspend fun shareAnalysisCsv(
            flight: SavedFlight,
            analysis: ThrowAnalysisResult,
        ): Result<CsvExportResult> {
            sharedAnalyses.add(flight to analysis)
            return shareResultOverride ?: Result.success(
                CsvExportResult(
                    fileName = "analysis_${flight.meta.flightId}.csv",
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

    private fun sampleFixture(count: Int): List<TelemetrySample> =
        List(count) { i ->
            TelemetrySample(
                timestampMs = i * 10L,
                rollDeg = 5.0,
                pitchDeg = -2.0,
                yawDeg = 10.0,
                aLinXMps2 = 0.5,
                aLinYMps2 = 0.0,
                aLinZMps2 = 0.1,
                velXMps = 12.0,
                velYMps = 0.0,
                velZMps = 0.0,
                speedMps = 12.0,
                magSpinDps = 3600.0,
                gyroSpinDps = 3500.0,
            )
        }

    @Test
    fun initialStateAndRefreshPermissionsUpdatesPermissionFields() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, _, _, _ ->
            val initial = viewModel.uiState.value
            assertEquals(BleConnectionState.Disconnected, initial.transferState.connectionState)
            assertTrue(initial.flights.isEmpty())
            assertNull(initial.selectedFlight)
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
    fun bleActionsAndStaticControlsWireThroughToTransportAndTransferManager() = runTest(mainDispatcherRule.testDispatcher) {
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
            assertTrue(viewModel.uiState.value.transferState.isStaticControlAllowed)

            viewModel.calibrateImu()
            viewModel.zeroYawVel()
            advanceUntilIdle()
            assertEquals(2, ble.writtenControlPayloads.size)
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.Calibrate), ble.writtenControlPayloads[0])
            assertArrayEquals(BinaryCodec.encodeControl(ControlCommand.ZeroYawVel), ble.writtenControlPayloads[1])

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
    fun selectFlightLoadsFlightAndDeleteFlightClearsSelectedAndNewlySaved() = runTest(mainDispatcherRule.testDispatcher) {
        val repo = createRepo()
        val f1 = repo.saveFlight(flightId = 1, sampleRateHz = 100, samples = sampleFixture(4)).getOrThrow()
        repo.saveFlight(flightId = 2, sampleRateHz = 100, samples = sampleFixture(2)).getOrThrow()

        withViewModel(repo = repo) { viewModel, _, _, _ ->
            assertEquals(2, viewModel.uiState.value.flights.size)

            viewModel.selectFlight(f1.id)
            advanceUntilIdle()
            assertEquals(f1.id, viewModel.uiState.value.selectedFlight?.meta?.id)
            assertEquals(4, viewModel.uiState.value.selectedFlight?.samples?.size)
            assertNull(viewModel.uiState.value.selectedFlightError)

            viewModel.selectFlight("missing_id")
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.selectedFlight)
            assertNotNull(viewModel.uiState.value.selectedFlightError)

            viewModel.selectFlight(f1.id)
            viewModel.selectExportFlight(f1.id)
            advanceUntilIdle()
            assertEquals(f1.id, viewModel.uiState.value.exportSelectedFlightId)

            viewModel.deleteFlight(f1.id)
            advanceUntilIdle()
            val afterDelete = viewModel.uiState.value
            assertEquals(1, afterDelete.flights.size)
            assertNull(afterDelete.selectedFlight)
            assertNull(afterDelete.exportSelectedFlightId)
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
            assertNull(afterMissingDelete.exportStatusMessage)
            assertNull(afterMissingDelete.exportError)

            viewModel.clearFlightActionFeedback()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.flightActionMessage)
            assertNull(viewModel.uiState.value.flightActionError)
        }
    }

    @Test
    fun csvExportAndShareReportSuccessAndFailureFeedback() = runTest(mainDispatcherRule.testDispatcher) {
        val repo = createRepo()
        val meta = repo.saveFlight(flightId = 4, sampleRateHz = 100, samples = sampleFixture(5)).getOrThrow()

        withViewModel(repo = repo) { viewModel, _, _, csv ->
            viewModel.selectFlight(meta.id)
            advanceUntilIdle()
            val loaded = viewModel.uiState.value.selectedFlight!!

            viewModel.exportCsvToDownloads(loaded)
            advanceUntilIdle()
            assertEquals(1, csv.exportedFlights.size)
            assertFalse(viewModel.uiState.value.isExportError)
            assertEquals("Downloads", viewModel.uiState.value.lastExportResult?.destinationLabel)
            assertTrue(viewModel.uiState.value.exportStatusMessage?.contains("Downloads") == true)

            viewModel.shareCsv(loaded)
            advanceUntilIdle()
            assertEquals(1, csv.sharedFlights.size)
            assertFalse(viewModel.uiState.value.isExportError)
            assertEquals("Share Sheet", viewModel.uiState.value.lastExportResult?.destinationLabel)

            csv.exportResultOverride = Result.failure(IOException("Disk full"))
            viewModel.exportCsvToDownloadsById(meta.id)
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

    @Test
    fun loadDemoThrowsPopulatesFlightsAndHandednessRecomputesAnalysis() = runTest(mainDispatcherRule.testDispatcher) {
        withViewModel { viewModel, _, _, csv ->
            viewModel.loadDemoThrows()
            advanceUntilIdle()

            val flights = viewModel.uiState.value.flights
            assertEquals(3, flights.size)
            assertTrue(flights.all { it.throwBadge != null })

            val forehandMeta = flights.first { it.flightId == 92 }
            viewModel.selectFlight(forehandMeta.id)
            advanceUntilIdle()

            val rhAnalysis = viewModel.uiState.value.selectedFlightAnalysis
            assertNotNull(rhAnalysis)
            assertEquals(ThrowType.FOREHAND, rhAnalysis!!.throwType)
            assertEquals(ReleaseShape.INSIDE_OUT, rhAnalysis.releaseShape)

            viewModel.setHandedness(ThrowerHandedness.LEFT)
            advanceUntilIdle()

            val lhAnalysis = viewModel.uiState.value.selectedFlightAnalysis
            assertNotNull(lhAnalysis)
            assertEquals(ThrowType.BACKHAND, lhAnalysis!!.throwType)
            assertEquals(ReleaseShape.INSIDE_OUT, lhAnalysis.releaseShape)

            val selected = viewModel.uiState.value.selectedFlight!!
            viewModel.exportAnalysisCsvToDownloads(selected)
            advanceUntilIdle()
            assertEquals(1, csv.exportedAnalyses.size)
        }
    }
}
