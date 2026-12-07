package com.smartfrisbee.telemetry.e2e

import android.Manifest
import android.os.Build
import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ble.GattDisconnectedException
import com.smartfrisbee.telemetry.ble.GattOperationQueue
import com.smartfrisbee.telemetry.ble.GattOperationType
import com.smartfrisbee.telemetry.csv.AnalysisCsvFormatter
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.AccelPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tier 3 E2E Cross-Feature Pairwise Combinations Suite:
 * 24 distinct requirement-driven tests exercising pairwise interactions across F1..F20.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier3PairwiseTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private inline fun withDefaultLocale(locale: Locale, block: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(locale)
        try {
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun t3_01_mtuChunkSize_x_resumeOffset() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport(initialMtu = 23)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 20, sampleRateHz = 300)
        ble.stageFlight(flightId = 31, sampleRateHz = 300, samples = samples)
        ble.autoRespondToCommands = true
        ble.chunkSizeSamples = 1
        ble.disconnectAfterSamplesInCurrentStream = 5

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 20L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals(5, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(23, vm.uiState.value.transferState.mtu)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Reconnect with negotiated MTU 247 (9 samples per chunk) and resume from next_missing_idx = 5
            ble.setMtu(BleUuids.TARGET_MTU)
            ble.chunkSizeSamples = BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 20L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(BleUuids.TARGET_MTU, vm.uiState.value.transferState.mtu)
            assertEquals(listOf(0L, 5L), ble.startTransferIndices())
            assertEquals(listOf(31), ble.ackedFlightIds())
            val savedId = vm.uiState.value.flights.single().id
            val loaded = repo.loadFlight(savedId).getOrThrow()
            assertEquals(samples.map { it.toExpectedRawSample() }, loaded.samples)
        }
    }

    @Test
    fun t3_02_autoSyncOnOff_x_pause_x_reconnect() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 14, sampleRateHz = 300)
        ble.stageFlight(flightId = 32, sampleRateHz = 300, samples = samples)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 32, sampleCount = 14L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            ble.emitWireDataChunk(flightId = 32, firstIdx = 0L, samples = samples.subList(0, 4))
            advanceUntilIdle()
            vm.pauseTransfer()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoSyncEnabled)
            assertTrue(ble.decodedCommands.any { it is DecodedControlPayload.PauseTransfer })
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertTrue(ble.simulateAutoReconnectIfEnabled())
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 32, sampleCount = 14L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            ble.autoRespondToCommands = true
            vm.setAutoSync(true)
            advanceUntilIdle()

            assertEquals(listOf(0L, 4L), ble.startTransferIndices())
            assertEquals(listOf(32), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
        }
    }

    @Test
    fun t3_03_disconnect_x_partialPersistence_x_sameFlightIdResumeAcrossRestart() = runTest(mainDispatcherRule.dispatcher) {
        val repoDir = tempFolder.newFolder("shared_repo_same_id")
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 12, sampleRateHz = 300)

        val ble1 = SimulatedEsp32Transport()
        ble1.stageFlight(flightId = 33, sampleRateHz = 300, samples = samples)
        ble1.autoRespondToCommands = true
        ble1.chunkSizeSamples = 5
        ble1.disconnectAfterSamplesInCurrentStream = 5

        val repo1 = FileFlightRepository(storageRootDir = repoDir, ioDispatcher = mainDispatcherRule.dispatcher)
        withTransferManager(mainDispatcherRule, tempFolder, ble = ble1, repo = repo1) { _, _, _ ->
            ble1.setConnected()
            ble1.emitStatus(DiscState.TRANSFER_READY, flightId = 33, sampleCount = 12L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, ble1.connectionState.value)
        }

        val persistedPartial = repo1.loadPartialBuffer()
        assertNotNull(persistedPartial)
        assertEquals(33, persistedPartial!!.flightId)
        assertEquals(5, persistedPartial.nextMissingIdx)

        val ble2 = SimulatedEsp32Transport()
        ble2.stageFlight(flightId = 33, sampleRateHz = 300, samples = samples)
        ble2.autoRespondToCommands = true
        val repo2 = FileFlightRepository(storageRootDir = repoDir, ioDispatcher = mainDispatcherRule.dispatcher)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble2, repo = repo2) { vm, _, _, _ ->
            assertEquals(5, vm.uiState.value.transferState.partialBufferedCount)
            vm.connectToDevice(ble2.deviceAddress)
            ble2.emitStatus(DiscState.TRANSFER_READY, flightId = 33, sampleCount = 12L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(5L), ble2.startTransferIndices())
            assertEquals(listOf(33), ble2.ackedFlightIds())
            assertNull(repo2.loadPartialBuffer())
            val saved = repo2.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedRawSample() }, saved.samples)
        }
    }

    @Test
    fun t3_04_disconnect_x_partialPersistence_x_newFlightIdOverwrite() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val oldFlightSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 10, peakSpinHz = 5.0)
        val newFlightSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 8, peakSpinHz = 14.0)

        ble.stageFlight(flightId = 10, sampleRateHz = 300, samples = oldFlightSamples)
        ble.autoRespondToCommands = true
        ble.chunkSizeSamples = 4
        ble.disconnectAfterSamplesInCurrentStream = 4

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 10, sampleCount = 10L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)
            assertNotNull(repo.loadPartialBuffer())

            ble.stageFlight(flightId = 11, sampleRateHz = 300, samples = newFlightSamples)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 8L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
            assertEquals(listOf(11), ble.ackedFlightIds())
            assertNull(repo.loadPartialBuffer())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(11, saved.meta.flightId)
            assertEquals(newFlightSamples.map { it.toExpectedRawSample() }, saved.samples)
        }
    }

    @Test
    fun t3_05_saveFailure_x_ackFlightGating_x_retry() = runTest(mainDispatcherRule.dispatcher) {
        val delegate = mainDispatcherRule.createRepository(tempFolder)
        var failSave = true
        val flakyRepo = object : FlightRepository by delegate {
            override suspend fun saveFlight(
                flightId: Int,
                sampleRateHz: Int,
                samples: List<RawTelemetrySample>,
            ): Result<SavedFlightMeta> {
                if (failSave) {
                    return Result.failure(IOException("Simulated disk full"))
                }
                return delegate.saveFlight(flightId, sampleRateHz, samples)
            }
        }

        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 7)
        ble.stageFlight(flightId = 35, sampleRateHz = 300, samples = samples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, repo = flakyRepo) { vm, _, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 7L, sampleRateHz = 300)
            advanceUntilIdle()

            assertTrue(ble.ackedFlightIds().isEmpty())
            assertTrue(flakyRepo.flights.value.isEmpty())
            assertNotNull(flakyRepo.loadPartialBuffer())
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("Simulated disk full"))
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            failSave = false
            vm.syncNow()
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(35), ble.ackedFlightIds())
            assertEquals(1, flakyRepo.flights.value.size)
            assertNull(flakyRepo.loadPartialBuffer())
            assertNull(vm.uiState.value.transferState.lastError)
        }
    }

    @Test
    fun t3_06_inFlightThrowInterrupt_x_reSettle_x_resume() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 14)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, staticThresholdMs = 4_000) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 36, sampleCount = 14L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            ble.emitWireDataChunk(flightId = 36, firstIdx = 0L, samples = samples.subList(0, 6))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 36, sampleCount = 14L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()

            assertEquals(6, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(DiscState.IN_FLIGHT, vm.uiState.value.transferState.currentStatus?.state)
            assertTrue(vm.uiState.value.transferState.statusMessage!!.contains("Throw detected"))

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 36, sampleCount = 14L, sampleRateHz = 300, staticMs = 2_000)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            ble.stageFlight(flightId = 36, sampleRateHz = 300, samples = samples)
            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 36, sampleCount = 14L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(0L, 6L), ble.startTransferIndices())
            assertEquals(listOf(36), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
        }
    }

    @Test
    fun t3_07_manualSyncGating_x_allDiscStates_and_connectionStates() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            assertFalse(vm.uiState.value.transferState.isManualSyncAllowed)
            vm.syncNow()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())
            assertNotNull(vm.uiState.value.transferState.lastError)

            vm.connectToDevice(ble.deviceAddress)
            vm.setAutoSync(false)
            advanceUntilIdle()

            for (state in listOf(DiscState.IDLE, DiscState.IN_FLIGHT, DiscState.STATIC_WAIT, DiscState.TRANSFERRING, DiscState.UNKNOWN)) {
                ble.clearRecordedCommands()
                vm.clearTransferError()
                ble.emitStatus(state, flightId = 37, sampleCount = if (state == DiscState.IDLE) 0L else 5L, sampleRateHz = 300)
                advanceUntilIdle()

                assertFalse("Expected manual sync disabled in $state", vm.uiState.value.transferState.isManualSyncAllowed)
                vm.syncNow()
                advanceUntilIdle()
                assertTrue(ble.writtenControlPayloads.isEmpty())
                assertNotNull(vm.uiState.value.transferState.lastError)
            }

            ble.clearRecordedCommands()
            vm.clearTransferError()
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 37, sampleCount = 5L, sampleRateHz = 300)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)
            vm.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())
        }
    }

    @Test
    fun t3_08_fftAndGyroRpm_x_rpmComparisonChart_x_summaryMetrics() = runTest(mainDispatcherRule.dispatcher) {
        val rate = 300
        val spinHz = -11.0 // CW 660 RPM (within +/-4000 dps int16 range)
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 900,
            sampleRateHz = rate,
            peakSpinHz = spinHz,
        ).map { it.toExpectedRawSample() }

        val analysis = SessionProcessor.process(samples, sampleRateHz = rate)
        val summary = FlightSummaryCalculator.calculate(flightId = 38, sampleRateHz = rate, samples = samples, sessionAnalysis = analysis)
        assertEquals(660.0, summary.peakGyroRpm, 10.0)
        assertEquals(660.0, summary.peakMagRpm, 25.0)
        assertEquals("660 RPM", HomeFormatters.formatRpm(660.0))

        val rpmSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.RPM, analysis.processedSamples)
        assertEquals(listOf("Mag RPM", "Gyro RPM"), rpmSeries.map { it.label })
        assertTrue(rpmSeries[0].values.max() > 630.0)
        assertTrue(rpmSeries[1].values.max() > 650.0)

        val (windUps, events) = TelemetryChartMath.buildEventMarkers(analysis.throws)
        assertEquals(analysis.throwCount, windUps.size)
        assertEquals(analysis.throwCount * 2, events.size)
    }

    @Test
    fun t3_09_deleteFlight_x_exportSelection_x_statusIsolation() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, repo, csv ->
            val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedRawSample() }
            val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(8).map { it.toExpectedRawSample() }
            val m1 = repo.saveFlight(flightId = 1, sampleRateHz = 300, samples = s1).getOrThrow()
            val m2 = repo.saveFlight(flightId = 2, sampleRateHz = 300, samples = s2).getOrThrow()
            advanceUntilIdle()

            vm.selectExportFlight(m1.id)
            vm.exportRawToDownloadsById(m2.id)
            advanceUntilIdle()
            val exportMsgAfterM2 = vm.uiState.value.exportStatusMessage
            assertTrue(exportMsgAfterM2!!.contains("Downloads"))
            assertFalse(vm.uiState.value.isExportError)

            vm.deleteFlight(m1.id)
            advanceUntilIdle()
            assertEquals("Deleted flight", vm.uiState.value.flightActionMessage)
            assertEquals(exportMsgAfterM2, vm.uiState.value.exportStatusMessage)
            assertFalse(vm.uiState.value.isExportError)

            vm.shareRawCsvById(m2.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.flightActionMessage)
            assertTrue(vm.uiState.value.exportStatusMessage!!.contains("Share Sheet"))
            assertEquals(1, csv.downloadsExports.size)
            assertEquals(1, csv.shareExports.size)
        }
    }

    @Test
    fun t3_10_localeFrance_x_binaryDecode_x_rawAndProcessedCsv_x_uiFormatters() = runTest(mainDispatcherRule.dispatcher) {
        withDefaultLocale(Locale.FRANCE) {
            val wire = WireSample(
                timestampMs = 1_250L,
                axRaw = 2048,
                ayRaw = -1024,
                azRaw = 4096,
                gxRaw = 819,
                gyRaw = -410,
                gzRaw = 8192,
                mxRaw = 4096,
                myRaw = -2048,
                mzRaw = 1024,
                flags = SampleFlags.BIT_MAG_VALID,
            )
            val chunkBytes = SimulatedEsp32Transport.encodeDataChunkFromWire(
                flightId = 40,
                firstIdx = 0L,
                samples = listOf(wire),
            )
            val decoded = BinaryCodec.decodeDataChunk(chunkBytes).getOrThrow()
            val rawCsv = CsvFormatter.formatCsv(decoded.samples)
            val rawLines = rawCsv.trimEnd('\n').split('\n')

            assertEquals(CsvFormatter.RAW_CSV_HEADER, rawLines[0])
            assertEquals(23, rawLines[1].split(',').size)
            rawLines[1].split(',').forEach { it.toDouble() }

            val analysis = SessionProcessor.process(decoded.samples, sampleRateHz = 300)
            val procCsv = AnalysisCsvFormatter.formatSessionProcessedCsv(analysis)
            val procHeaderIdx = procCsv.trimEnd('\n').split('\n').indexOf(AnalysisCsvFormatter.PROCESSED_CSV_HEADER)
            assertTrue(procHeaderIdx >= 0)

            assertEquals("29.8 KB", HomeFormatters.formatPayloadDecimalKb(1_240))
            assertEquals("21.4 m/s (77.0 km/h)", FlightDetailFormatter.formatPeakSpeed(21.4, 77.04))
            assertEquals("1,320 RPM", HomeFormatters.formatRpm(1320.0))
        }
    }

    @Test
    fun t3_11_gattQueueConcurrency_x_disconnectCancellation() = runTest(mainDispatcherRule.dispatcher) {
        val queue = GattOperationQueue(defaultTimeoutMs = 5_000L, fallbackDispatcher = mainDispatcherRule.dispatcher)
        val tokens = mutableListOf<Long>()

        val d1 = async { queue.requestMtu { tokens.add(it); true } }
        val d2 = async { queue.discoverServices { tokens.add(it); true } }
        val d3 = async { queue.writeDescriptor(tag = BleUuids.STATUS_CHAR_UUID) { tokens.add(it); true } }
        val d4 = async { queue.readCharacteristic(tag = BleUuids.STATUS_CHAR_UUID) { tokens.add(it); true } }
        val d5 = async { queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) { tokens.add(it); true } }
        runCurrent()

        assertEquals(GattOperationType.REQUEST_MTU, queue.activeOperationType)
        assertEquals(1, tokens.size)
        assertEquals(4, queue.pendingCount)

        assertTrue(queue.completeSuccess(tokens[0], BleUuids.TARGET_MTU))
        runCurrent()
        assertEquals(BleUuids.TARGET_MTU, d1.await().getOrThrow())
        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)
        assertEquals(2, tokens.size)
        assertEquals(3, queue.pendingCount)

        queue.cancelAll(GattDisconnectedException("Link dropped mid-handshake"))
        runCurrent()

        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)
        for (deferred in listOf(d2, d3, d4, d5)) {
            val res = deferred.await()
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is GattDisconnectedException)
        }

        var reconnectToken = -1L
        val d6 = async { queue.requestMtu { reconnectToken = it; true } }
        runCurrent()
        assertTrue(queue.completeSuccess(reconnectToken, 247))
        assertEquals(247, d6.await().getOrThrow())
    }

    @Test
    fun t3_12_blePermissions_api26to30_vs_api31Plus_x_viewModel() = runTest(mainDispatcherRule.dispatcher) {
        val manifest = AppManifestInspector.manifestXml()
        val permissions = AppManifestInspector.parseXmlElements(manifest, "uses-permission")
            .associate { el ->
                el.getAttributeNS("http://schemas.android.com/apk/res/android", "name")
                    .ifEmpty { el.getAttribute("android:name") } to el
            }

        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.O))
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.R))
        assertTrue(BlePermissionHelper.connectPermissions(Build.VERSION_CODES.R).isEmpty())
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BlePermissionHelper.scanPermissions(Build.VERSION_CODES.R))

        val api31Reqs = BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.S)
        assertEquals(listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT), api31Reqs)
        assertEquals("30", permissions[Manifest.permission.ACCESS_FINE_LOCATION]?.getAttributeNS("http://schemas.android.com/apk/res/android", "maxSdkVersion"))
        assertEquals("neverForLocation", permissions[Manifest.permission.BLUETOOTH_SCAN]?.getAttributeNS("http://schemas.android.com/apk/res/android", "usesPermissionFlags"))

        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, _, _ ->
            vm.refreshPermissions(granted = false, missingPermissions = api31Reqs)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.permissionsGranted)
            assertEquals(api31Reqs, vm.uiState.value.permissionMissingList)

            vm.refreshPermissions(granted = true, missingPermissions = api31Reqs)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.permissionsGranted)
            assertTrue(vm.uiState.value.permissionMissingList.isEmpty())
        }
    }

    @Test
    fun t3_13_psramFullFlag_x_sampleCountZeroVsNonZero_x_syncAndAck() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 15)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)

            ble.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 43,
                sampleCount = 0L,
                sampleRateHz = 300,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK,
            )
            advanceUntilIdle()
            assertTrue(ble.startTransferIndices().isEmpty())
            assertTrue(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)

            ble.stageFlight(
                flightId = 43,
                sampleRateHz = 300,
                samples = samples,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK,
            )
            ble.autoRespondToCommands = true
            ble.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 43,
                sampleCount = 15L,
                sampleRateHz = 300,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK,
            )
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(43), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertFalse(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)
        }
    }

    @Test
    fun t3_14_ackFlightWriteFailure_x_localPersistence_x_noDuplicateReDownload() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 7)
        ble.stageFlight(flightId = 44, sampleRateHz = 300, samples = samples)
        ble.autoRespondToCommands = true
        ble.failWriteControlWith = { payload ->
            if (payload.isNotEmpty() && payload[0] == BleUuids.OPCODE_ACK_FLIGHT) {
                IOException("GATT write ACK timed out")
            } else {
                null
            }
        }

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 7L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(1, repo.flights.value.size)
            assertEquals(44, vm.uiState.value.newlySavedFlight?.flightId)
            assertNull(repo.loadPartialBuffer())
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("saved locally, but ACK_FLIGHT failed"))

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 7L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(2, ble.ackedFlightIds().size)
            assertEquals(1, repo.flights.value.size)
            val saved = repo.loadFlight(repo.flights.value.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedRawSample() }, saved.samples)
        }
    }

    @Test
    fun t3_15_staticWaitThreshold_x_clockAndStatusFlags_x_progressClamping() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, staticThresholdMs = 3_000) { vm, _, _, _ ->
            assertEquals(DiscBadgeTone.DISCONNECTED, HomeFormatters.resolveDiscBadge(false, null).tone)

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()
            assertEquals(0.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("0 / 3,000 ms (0%)", HomeFormatters.formatStaticWaitDetail(0, 0f, 3_000))

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, sampleRateHz = 300, staticMs = 1_500)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("1,500 / 3,000 ms (50%)", HomeFormatters.formatStaticWaitDetail(1_500, 0.5f, 3_000))
            assertEquals(DiscBadgeTone.STATIC_WAIT, HomeFormatters.resolveDiscBadge(true, vm.uiState.value.transferState.currentStatus).tone)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, sampleRateHz = 300, staticMs = 5_500)
            advanceUntilIdle()
            assertEquals(1.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("5,500 / 3,000 ms (100%)", HomeFormatters.formatStaticWaitDetail(5_500, 1.0f, 3_000))

            vm.setAutoSync(false)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 45, sampleCount = 10L, sampleRateHz = 300, staticMs = 3_000)
            advanceUntilIdle()
            assertEquals(1.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals(DiscBadgeTone.TRANSFER_READY, HomeFormatters.resolveDiscBadge(true, vm.uiState.value.transferState.currentStatus).tone)
        }
    }

    @Test
    fun t3_16_duplicateAndOutOfOrderChunks_x_missingIdxResume() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 10)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 46, sampleCount = 10L, sampleRateHz = 300)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 46, firstIdx = 6L, samples = samples.subList(6, 10))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 0L, samples = samples.subList(0, 3))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 0L, samples = samples.subList(0, 3))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 10L, samples = samples.subList(0, 2))
            advanceUntilIdle()

            assertEquals(7, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 46, sampleCount = 10L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L, 3L), ble.startTransferIndices())

            ble.emitWireDataChunk(flightId = 46, firstIdx = 3L, samples = samples.subList(3, 6))
            advanceUntilIdle()

            assertEquals(listOf(46), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedRawSample() }, saved.samples)
        }
    }

    @Test
    fun t3_17_sampleRateZero_x_summary_x_chartTimeDomain_x_uiFormatters() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = List(10) { idx ->
            WireSample(
                timestampMs = idx * 250L,
                azRaw = 2048,
                gzRaw = 4096,
            )
        }
        val samples = wireSamples.map { it.toExpectedRawSample() }

        val summary = FlightSummaryCalculator.calculate(flightId = 47, sampleRateHz = 0, samples = samples)
        assertEquals(2.25, summary.durationSec, 1e-6)
        assertTrue(summary.durationSec.isFinite())
        assertEquals("10  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(10L, 0))
        assertEquals("10 samples", FlightDetailFormatter.formatSampleMeta(10, 0))

        val analysis = SessionProcessor.process(samples, sampleRateHz = 0)
        val times = TelemetryChartMath.extractTimesSec(analysis.processedSamples)
        assertEquals(0.0, times.first(), 1e-6)
        assertTrue(times.last() > 0.0)
        val domain = TelemetryChartMath.computeTimeDomain(times)
        assertTrue(domain.actualDurationSec > 0.0)

        val constantTsSamples = samples.map { it.copy(timestampMs = 500L) }
        val zeroSummary = FlightSummaryCalculator.calculate(flightId = 47, sampleRateHz = 0, samples = constantTsSamples)
        assertEquals(0.0, zeroSummary.durationSec, 1e-6)
    }

    @Test
    fun t3_18_zoomPanScrub_x_decimation_x_yAxisRange() = runTest(mainDispatcherRule.dispatcher) {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 2_000,
            sampleRateHz = 300,
            peakSpinHz = 12.0,
        ).map { it.toExpectedRawSample() }

        val analysis = SessionProcessor.process(samples, sampleRateHz = 300)
        val times = TelemetryChartMath.extractTimesSec(analysis.processedSamples)
        val domain = TelemetryChartMath.computeTimeDomain(times)
        val full = TelemetryChartMath.fullViewport(domain)

        val zoomed = TelemetryChartMath.zoomViewport(full, zoomScaleFactor = 4.0, focusFraction = 0.5)
        assertTrue(zoomed.isZoomed)
        assertEquals(4.0, zoomed.zoomFactor, 0.05)

        val panned = TelemetryChartMath.panViewport(zoomed, deltaXFraction = -0.25)
        assertTrue(panned.startSec > zoomed.startSec)

        val range = TelemetryChartMath.visibleIndexRange(times, panned.startSec, panned.endSec)
        assertTrue(range.first > 0 && range.last < samples.lastIndex)

        val accelSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ACCELERATION, analysis.processedSamples, AccelPlotUnit.G)
        val decimated = TelemetryChartMath.decimateMinMax(times, accelSeries[0].values, range, maxBuckets = 50)
        assertTrue(decimated.size <= 100)
        assertTrue(decimated.isNotEmpty())

        val yZoomed = TelemetryChartMath.computeYAxisRange(accelSeries, range)
        val sliceMax = range.maxOf { analysis.processedSamples[it].accelMagG }
        assertTrue(yZoomed.max >= sliceMax)
        assertEquals(5, yZoomed.ticks.size)

        val targetSec = (panned.startSec + panned.endSec) * 0.5
        val mappedX = TelemetryChartMath.mapTimeToX(targetSec, panned, plotLeftPx = 40f, plotWidthPx = 400f)
        val unmappedSec = TelemetryChartMath.mapXToTime(mappedX, panned, plotLeftPx = 40f, plotWidthPx = 400f)
        val nearestIdx = TelemetryChartMath.findNearestSampleIndex(times, unmappedSec)!!
        assertTrue(nearestIdx in range)
    }

    @Test
    fun t3_19_csvExportDownloadsAndShare_x_errorRecovery_x_viewModel() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, repo, csv ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedRawSample() }
            val meta = repo.saveFlight(flightId = 49, sampleRateHz = 300, samples = samples).getOrThrow()
            advanceUntilIdle()

            csv.nextDownloadError = IOException("MediaStore permission denied")
            vm.exportRawToDownloadsById(meta.id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError!!.contains("MediaStore permission denied"))
            assertNull(vm.uiState.value.lastExportResult)

            vm.shareRawCsvById(meta.id)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isExportError)
            assertNull(vm.uiState.value.exportError)
            assertNotNull(vm.uiState.value.lastExportResult)
            assertEquals("Share Sheet", vm.uiState.value.lastExportResult!!.destinationLabel)
            assertEquals(1, csv.shareExports.size)
            assertEquals(CsvFormatter.formatCsv(samples), csv.shareExports[0].csvContent)
        }
    }

    @Test
    fun t3_20_manifestFileProvider_x_csvFilename_x_repoMetadata() = runTest(mainDispatcherRule.dispatcher) {
        val manifest = AppManifestInspector.manifestXml()
        val providers = AppManifestInspector.parseXmlElements(manifest, "provider")
        val fp = providers.single {
            it.getAttributeNS("http://schemas.android.com/apk/res/android", "authorities") ==
                "\${applicationId}.fileprovider"
        }
        assertTrue(AppManifestInspector.appBuildGradleKts().contains("applicationId = \"com.smartfrisbee.telemetry.v4\""))
        assertEquals("false", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "exported"))
        assertEquals("true", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "grantUriPermissions"))

        val filePathsXml = AppManifestInspector.filePathsXml()
        assertTrue(filePathsXml.contains("cache-path"))
        assertTrue(filePathsXml.contains("exports"))

        val fixedEpochMs = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        val repo = mainDispatcherRule.createRepository(tempFolder, clockEpochMs = { fixedEpochMs })
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedRawSample() }
        val meta = repo.saveFlight(flightId = 65535, sampleRateHz = 300, samples = samples).getOrThrow()

        val filename = CsvFormatter.defaultRawFileName(meta)
        assertEquals("smart_frisbee_raw_flight_65535_20231114_221320.csv", filename)
        assertEquals("2023-11-14 22:13:20", HomeFormatters.formatSavedTimestamp(meta.savedAtEpochMs, ZoneOffset.UTC))
    }

    @Test
    fun t3_21_rssiAndMtuChanges_x_deviceBanner_x_capabilitiesBanner() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport(initialMtu = 23, initialRssi = null)
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            assertEquals("Device: Not Connected  (RSSI --)", HomeFormatters.formatDeviceBannerLine(vm.uiState.value.transferState.connectionState, vm.uiState.value.transferState.rssi))
            assertEquals("MTU: 23 bytes | IMU: -- | Mag: --", HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus))

            vm.connectToDevice(ble.deviceAddress)
            ble.setMtu(247)
            ble.setRssi(-62)
            ble.emitStatus(DiscState.IDLE, flagsRaw = StatusFlags.BIT_MAG_OK)
            advanceUntilIdle()

            val state = vm.uiState.value.transferState
            assertEquals("BLE: Connected (-62)", HomeFormatters.formatBlePillText(state.connectionState, state.rssi))
            assertEquals("Device: SmartFrisbee-ESP32  (RSSI -62)", HomeFormatters.formatDeviceBannerLine(state.connectionState, state.rssi))
            assertEquals("MTU: 247 bytes | IMU: FAIL | Mag: OK", HomeFormatters.formatCapabilitiesBannerLine(state.mtu, state.currentStatus))

            ble.setRssi(-85)
            ble.emitStatus(DiscState.IDLE, flagsRaw = StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK)
            advanceUntilIdle()
            val updated = vm.uiState.value.transferState
            assertEquals("BLE: Connected (-85)", HomeFormatters.formatBlePillText(updated.connectionState, updated.rssi))
            assertEquals("MTU: 247 bytes | IMU: OK | Mag: OK", HomeFormatters.formatCapabilitiesBannerLine(updated.mtu, updated.currentStatus))
        }
    }

    @Test
    fun t3_22_connectAutoConnectFlag_x_autoReconnectToggle() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            vm.setAutoReconnect(false)
            advanceUntilIdle()
            vm.connectToDevice("11:22:33:44:55:66")
            advanceUntilIdle()

            assertEquals(listOf("11:22:33:44:55:66" to false), ble.connectRequests)
            assertFalse(ble.autoReconnectEnabledState)
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertFalse(ble.simulateAutoReconnectIfEnabled())

            vm.setAutoReconnect(true)
            advanceUntilIdle()
            vm.connectToDevice("11:22:33:44:55:66")
            advanceUntilIdle()

            assertEquals("11:22:33:44:55:66" to true, ble.connectRequests.last())
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertTrue(ble.simulateAutoReconnectIfEnabled())
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)
        }
    }

    @Test
    fun t3_23_extremeRawValues_x_binaryRoundTrip_x_summaryAndCsv() = runTest(mainDispatcherRule.dispatcher) {
        val extremeWire = listOf(
            WireSample(
                timestampMs = 0L,
                axRaw = Short.MIN_VALUE,
                ayRaw = Short.MAX_VALUE,
                azRaw = 2048,
                gxRaw = -32768,
                gyRaw = 32767,
                gzRaw = -32768,
                mxRaw = -4096,
                myRaw = 4096,
                mzRaw = 1024,
                flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_PRE_TRIGGER,
            )
        )
        val ble = SimulatedEsp32Transport()
        ble.stageFlight(flightId = 53, sampleRateHz = 300, samples = extremeWire)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 53, sampleCount = 1L, sampleRateHz = 300)
            advanceUntilIdle()

            val meta = repo.flights.value.single()
            assertEquals(1, meta.sampleCount)
            assertEquals(4000.0 / 6.0, meta.summary.peakGyroRpm, 1e-6)

            val saved = repo.loadFlight(meta.id).getOrThrow()
            assertEquals(extremeWire.single().toExpectedRawSample(), saved.samples.single())

            vm.exportRawToDownloads(saved)
            advanceUntilIdle()

            val row = csv.downloadsExports.single().csvContent.trimEnd('\n').split('\n')[1]
            assertTrue(row.startsWith("0,-32768,32767,2048,-32768,32767,-32768,-4096,4096,1024,"))
        }
    }

    @Test
    fun t3_24_multiRepoRestartPersistence_x_deleteCleanup_x_viewModelLoad() = runTest(mainDispatcherRule.dispatcher) {
        val storageDir = tempFolder.newFolder("persistent_flights_dir")
        var nowEpoch = 1_700_000_000_000L
        val repo1 = FileFlightRepository(
            storageRootDir = storageDir,
            clockEpochMs = { nowEpoch },
            ioDispatcher = mainDispatcherRule.dispatcher,
        )
        val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedRawSample() }
        val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(9).map { it.toExpectedRawSample() }
        val meta1 = repo1.saveFlight(flightId = 1, sampleRateHz = 300, samples = s1).getOrThrow()
        nowEpoch += 5_000L
        val meta2 = repo1.saveFlight(flightId = 2, sampleRateHz = 300, samples = s2).getOrThrow()

        val repo2 = FileFlightRepository(
            storageRootDir = storageDir,
            clockEpochMs = { nowEpoch },
            ioDispatcher = mainDispatcherRule.dispatcher,
        )
        withMainViewModel(mainDispatcherRule, tempFolder, repo = repo2) { vm, _, _, _ ->
            assertEquals(listOf(meta2.id, meta1.id), vm.uiState.value.flights.map { it.id })

            vm.selectFlight(meta1.id)
            advanceUntilIdle()
            assertEquals(s1, vm.uiState.value.selectedFlight?.samples)

            vm.deleteFlight(meta1.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.selectedFlight)
            assertFalse(File(storageDir, "${meta1.id}.bin").exists())
            assertTrue(File(storageDir, "${meta2.id}.bin").exists())
        }

        val repo3 = FileFlightRepository(storageRootDir = storageDir, ioDispatcher = mainDispatcherRule.dispatcher)
        assertEquals(listOf(meta2.id), repo3.flights.value.map { it.id })
        assertEquals(s2, repo3.loadFlight(meta2.id).getOrThrow().samples)
    }
}
