package com.smartfrisbee.telemetry.e2e

import android.Manifest
import android.os.Build
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ble.GattDisconnectedException
import com.smartfrisbee.telemetry.ble.GattOperationQueue
import com.smartfrisbee.telemetry.ble.GattOperationType
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.SpinPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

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
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 20, sampleRateHz = 100)
        ble.stageFlight(flightId = 31, sampleRateHz = 100, samples = samples)
        ble.autoRespondToCommands = true
        // Default ATT MTU 23 -> 1 sample per chunk; drop after 5 samples
        ble.chunkSizeSamples = 1
        ble.disconnectAfterSamplesInCurrentStream = 5

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 20L, sampleRateHz = 100)
            advanceUntilIdle()

            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals(5, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(23, vm.uiState.value.transferState.mtu)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Reconnect with negotiated MTU 247 (7 samples per chunk) and resume from next_missing_idx = 5
            ble.setMtu(BleUuids.TARGET_MTU)
            ble.chunkSizeSamples = BleUuids.MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 31, sampleCount = 20L, sampleRateHz = 100)
            advanceUntilIdle()

            assertEquals(BleUuids.TARGET_MTU, vm.uiState.value.transferState.mtu)
            assertEquals(listOf(0L, 5L), ble.startTransferIndices())
            assertEquals(listOf(31), ble.ackedFlightIds())
            val savedId = vm.uiState.value.flights.single().id
            val loaded = repo.loadFlight(savedId).getOrThrow()
            assertEquals(samples.map { it.toExpectedTelemetrySample() }, loaded.samples)
        }
    }

    @Test
    fun t3_02_autoSyncOnOff_x_pause_x_reconnect() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 14, sampleRateHz = 100)
        ble.stageFlight(flightId = 32, sampleRateHz = 100, samples = samples)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 32, sampleCount = 14L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            // Receive first 4 samples, then Pause via ViewModel (disables Auto-Sync + writes PAUSE_TRANSFER)
            ble.emitWireDataChunk(flightId = 32, firstIdx = 0L, samples = samples.subList(0, 4))
            advanceUntilIdle()
            vm.pauseTransfer()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoSyncEnabled)
            assertTrue(ble.decodedCommands.any { it is DecodedControlPayload.PauseTransfer })
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)

            // Disconnect and reconnect while TRANSFER_READY: Auto-Sync is OFF, so transfer stays paused
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertTrue(ble.simulateAutoReconnectIfEnabled())
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 32, sampleCount = 14L)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            // Re-enable Auto-Sync: immediately resumes from next_missing_idx = 4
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
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 12, sampleRateHz = 100)

        // Session 1: disconnects after 5 samples -> persists partial_transfer.bin to disk
        val ble1 = SimulatedEsp32Transport()
        ble1.stageFlight(flightId = 33, sampleRateHz = 100, samples = samples)
        ble1.autoRespondToCommands = true
        ble1.chunkSizeSamples = 5
        ble1.disconnectAfterSamplesInCurrentStream = 5

        val repo1 = FileFlightRepository(storageRootDir = repoDir, ioDispatcher = mainDispatcherRule.dispatcher)
        withTransferManager(mainDispatcherRule, tempFolder, ble = ble1, repo = repo1) { _, _, _ ->
            ble1.setConnected()
            ble1.emitStatus(DiscState.TRANSFER_READY, flightId = 33, sampleCount = 12L)
            advanceUntilIdle()
            assertEquals(BleConnectionState.Disconnected, ble1.connectionState.value)
        }

        val persistedPartial = repo1.loadPartialBuffer()
        assertNotNull(persistedPartial)
        assertEquals(33, persistedPartial!!.flightId)
        assertEquals(5, persistedPartial.nextMissingIdx)

        // Session 2: fresh repository & ViewModel simulating app restart
        val ble2 = SimulatedEsp32Transport()
        ble2.stageFlight(flightId = 33, sampleRateHz = 100, samples = samples)
        ble2.autoRespondToCommands = true
        val repo2 = FileFlightRepository(storageRootDir = repoDir, ioDispatcher = mainDispatcherRule.dispatcher)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble2, repo = repo2) { vm, _, _, _ ->
            assertEquals(5, vm.uiState.value.transferState.partialBufferedCount)
            vm.connectToDevice(ble2.deviceAddress)
            ble2.emitStatus(DiscState.TRANSFER_READY, flightId = 33, sampleCount = 12L)
            advanceUntilIdle()

            assertEquals(listOf(5L), ble2.startTransferIndices())
            assertEquals(listOf(33), ble2.ackedFlightIds())
            assertNull(repo2.loadPartialBuffer())
            val saved = repo2.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedTelemetrySample() }, saved.samples)
        }
    }

    @Test
    fun t3_04_disconnect_x_partialPersistence_x_newFlightIdOverwrite() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val oldFlightSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 10,
            peakSpeedCms = 900,
            peakSpinDps = 2000,
        )
        val newFlightSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 8,
            peakSpeedCms = 2600,
            peakSpinDps = 8400,
        )

        ble.stageFlight(flightId = 10, sampleRateHz = 100, samples = oldFlightSamples)
        ble.autoRespondToCommands = true
        ble.chunkSizeSamples = 4
        ble.disconnectAfterSamplesInCurrentStream = 4

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 10, sampleCount = 10L)
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.transferState.partialBufferedCount)
            assertNotNull(repo.loadPartialBuffer())

            // Reconnect after player made another throw -> ESP32 now stages flight_id = 11
            ble.stageFlight(flightId = 11, sampleRateHz = 100, samples = newFlightSamples)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 11, sampleCount = 8L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
            assertEquals(listOf(11), ble.ackedFlightIds())
            assertNull(repo.loadPartialBuffer())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(11, saved.meta.flightId)
            assertEquals(newFlightSamples.map { it.toExpectedTelemetrySample() }, saved.samples)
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
                samples: List<TelemetrySample>,
            ): Result<SavedFlightMeta> {
                if (failSave) {
                    return Result.failure(IOException("Simulated disk full"))
                }
                return delegate.saveFlight(flightId, sampleRateHz, samples)
            }
        }

        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 7)
        ble.stageFlight(flightId = 35, sampleRateHz = 100, samples = samples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, repo = flakyRepo) { vm, _, _, _ ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 35, sampleCount = 7L)
            advanceUntilIdle()

            // Save failed -> ACK_FLIGHT must NOT be sent, partial buffer kept on disk, manual retry allowed
            assertTrue(ble.ackedFlightIds().isEmpty())
            assertTrue(flakyRepo.flights.value.isEmpty())
            assertNotNull(flakyRepo.loadPartialBuffer())
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("Simulated disk full"))
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            // Storage recovers -> retry via syncNow commits without re-downloading samples and sends ACK_FLIGHT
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
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 36, sampleCount = 14L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            // Receive partial 6 samples, then disc gets thrown mid-transfer (IN_FLIGHT)
            ble.emitWireDataChunk(flightId = 36, firstIdx = 0L, samples = samples.subList(0, 6))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 36, sampleCount = 14L, staticMs = 0)
            advanceUntilIdle()

            assertEquals(6, vm.uiState.value.transferState.partialBufferedCount)
            assertEquals(DiscState.IN_FLIGHT, vm.uiState.value.transferState.currentStatus?.state)
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            assertTrue(vm.uiState.value.transferState.statusMessage!!.contains("Throw detected"))

            // Disc lands and counts through STATIC_WAIT -> TRANSFER_READY
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 36, sampleCount = 14L, staticMs = 2_000)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            ble.stageFlight(flightId = 36, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 36, sampleCount = 14L, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(0L, 6L), ble.startTransferIndices())
            assertEquals(listOf(36), ble.ackedFlightIds())
            assertEquals(1, repo.flights.value.size)
        }
    }

    @Test
    fun t3_07_staticOnlyControls_x_allDiscStates_and_connectionStates() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            // Disconnected / Scanning / Connecting -> always disallowed
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()
            assertTrue(ble.writtenControlPayloads.isEmpty())

            vm.startScan()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            ble.setConnecting()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            // Connected across all DiscState values
            vm.connectToDevice(ble.deviceAddress)
            vm.setAutoSync(false)
            advanceUntilIdle()

            val disallowedStates = listOf(
                DiscState.IN_FLIGHT,
                DiscState.STATIC_WAIT,
                DiscState.TRANSFERRING,
                DiscState.UNKNOWN,
            )
            for (state in disallowedStates) {
                ble.clearRecordedCommands()
                vm.clearTransferError()
                ble.emitStatus(state, flightId = 37, sampleCount = if (state == DiscState.IDLE) 0L else 5L)
                advanceUntilIdle()

                assertFalse("Expected static controls disabled in $state", vm.uiState.value.transferState.isStaticControlAllowed)
                vm.calibrateImu()
                advanceUntilIdle()
                assertTrue("No control payload allowed in $state", ble.writtenControlPayloads.isEmpty())
                assertNotNull(vm.uiState.value.transferState.lastError)

                vm.clearTransferError()
                vm.zeroYawVel()
                advanceUntilIdle()
                assertTrue("No control payload allowed in $state", ble.writtenControlPayloads.isEmpty())
                assertNotNull(vm.uiState.value.transferState.lastError)
            }

            // Allowed in IDLE and TRANSFER_READY
            for (allowedState in listOf(DiscState.IDLE, DiscState.TRANSFER_READY)) {
                ble.clearRecordedCommands()
                vm.clearTransferError()
                ble.emitStatus(allowedState, flightId = 37, sampleCount = if (allowedState == DiscState.IDLE) 0L else 5L)
                advanceUntilIdle()

                assertTrue("Expected static controls enabled in $allowedState", vm.uiState.value.transferState.isStaticControlAllowed)
                vm.calibrateImu()
                vm.zeroYawVel()
                advanceUntilIdle()
                assertEquals(
                    listOf(DecodedControlPayload.Calibrate, DecodedControlPayload.ZeroYawVel),
                    ble.decodedCommands,
                )
                assertNull(vm.uiState.value.transferState.lastError)
            }
        }
    }

    @Test
    fun t3_08_handoverFlags_x_spinPlotRpmDps_x_summaryAbsPeakSpin() = runTest(mainDispatcherRule.dispatcher) {
        // Forehand throw: negative spin reaching -7920 deg/s (-1320 RPM)
        val wireSamples = listOf(
            WireSample(timestampMs = 0L, magSpinDps = -1200, gyroSpinDps = -1210, flags = SampleFlags.BIT_ZUPT),
            WireSample(timestampMs = 10L, magSpinDps = -4200, gyroSpinDps = -4230, flags = SampleFlags.BIT_MAG_HANDOVER),
            WireSample(timestampMs = 20L, magSpinDps = -7920, gyroSpinDps = -7965, flags = SampleFlags.BIT_MAG_HANDOVER),
            WireSample(timestampMs = 30L, magSpinDps = -3000, gyroSpinDps = -3020, flags = 0),
        )
        val samples = wireSamples.map { it.toExpectedTelemetrySample() }

        val summary = FlightSummaryCalculator.calculate(flightId = 38, sampleRateHz = 100, samples = samples)
        assertEquals(1320.0, summary.peakSpinRpm, 1e-6)
        assertEquals(7920.0, summary.peakSpinDps, 1e-6)
        assertEquals("1,320 RPM (7,920 deg/s)", FlightDetailFormatter.formatPeakSpin(summary.peakSpinRpm, summary.peakSpinDps))

        val dpsSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, samples, SpinPlotUnit.DPS)
        val rpmSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, samples, SpinPlotUnit.RPM)
        assertEquals(-7920.0, dpsSeries[0].values[2], 1e-6)
        assertEquals(-1320.0, rpmSeries[0].values[2], 1e-6)
        assertEquals(-7965.0 / 6.0, rpmSeries[1].values[2], 1e-6)

        val timesSec = TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz = 100)
        val handovers = TelemetryChartMath.detectHandoverIntervalsWithFallback(samples, timesSec)
        assertEquals(1, handovers.size)
        assertEquals(1, handovers[0].startIdx)
        assertEquals(2, handovers[0].endIdx)

        // Without explicit handover flag, heuristic fallback triggers for |spin| >= 3500 dps
        val noFlagSamples = samples.map { it.copy(flags = 0) }
        val fallbackHandovers = TelemetryChartMath.detectHandoverIntervalsWithFallback(noFlagSamples, timesSec)
        assertEquals(1, fallbackHandovers.size)
        assertEquals(1..2, fallbackHandovers[0].startIdx..fallbackHandovers[0].endIdx)
    }

    @Test
    fun t3_09_deleteFlight_x_exportSelection_x_statusIsolation() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, repo, csv ->
            val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
            val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(8).map { it.toExpectedTelemetrySample() }
            val m1 = repo.saveFlight(flightId = 1, sampleRateHz = 100, samples = s1).getOrThrow()
            val m2 = repo.saveFlight(flightId = 2, sampleRateHz = 100, samples = s2).getOrThrow()
            advanceUntilIdle()

            // Select flight 1 in Export tab, then export flight 2
            vm.selectExportFlight(m1.id)
            vm.exportCsvToDownloadsById(m2.id)
            advanceUntilIdle()
            val exportMsgAfterM2 = vm.uiState.value.exportStatusMessage
            assertTrue(exportMsgAfterM2!!.contains("Downloads"))
            assertFalse(vm.uiState.value.isExportError)

            // Delete flight 1 -> clears exportSelectedFlightId (since m1 was selected), isolates flightActionMessage from exportError
            vm.deleteFlight(m1.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.exportSelectedFlightId)
            assertEquals("Deleted flight", vm.uiState.value.flightActionMessage)
            assertEquals(exportMsgAfterM2, vm.uiState.value.exportStatusMessage)
            assertFalse(vm.uiState.value.isExportError)

            // Subsequent export clears flightActionMessage cleanly
            vm.shareCsvById(m2.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.flightActionMessage)
            assertTrue(vm.uiState.value.exportStatusMessage!!.contains("Share Sheet"))
            assertEquals(1, csv.downloadsExports.size)
            assertEquals(1, csv.shareExports.size)
        }
    }

    @Test
    fun t3_10_localeFrance_x_binaryDecode_x_15ColCsv_x_uiFormatters() = runTest(mainDispatcherRule.dispatcher) {
        withDefaultLocale(Locale.FRANCE) {
            val wire = WireSample(
                timestampMs = 1_250L,
                rollCdeg = 1840,
                pitchCdeg = -920,
                yawCdeg = 4567,
                aLinXCms2 = 123,
                aLinYCms2 = -456,
                aLinZCms2 = 981,
                velXCms = 1950,
                velYCms = -425,
                velZCms = 110,
                speedCms = 2140,
                magSpinDps = 7920,
                gyroSpinDps = 7875,
                flags = SampleFlags.BIT_MAG_HANDOVER,
            )
            val chunkBytes = SimulatedEsp32Transport.encodeDataChunkFromWire(
                flightId = 40,
                firstIdx = 0L,
                samples = listOf(wire),
            )
            val decoded = BinaryCodec.decodeDataChunk(chunkBytes).getOrThrow()
            val csv = CsvFormatter.formatCsv(decoded.samples)
            val lines = csv.trimEnd('\n').split('\n')

            assertEquals(
                "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps",
                lines[0],
            )
            assertEquals(
                "1250,18.40,-9.20,45.67,1.230,-4.560,9.810,19.500,-4.250,1.100,21.400,7920.00,1320.00,22.000,7875.00",
                lines[1],
            )

            // UI formatters must also stay Locale.US dot-formatted despite Locale.FRANCE default
            val summary = FlightSummaryCalculator.calculate(40, 100, decoded.samples)
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1_240))
            assertEquals("21.4 m/s (77.0 km/h)", FlightDetailFormatter.formatPeakSpeed(summary.peakSpeedMps, summary.peakSpeedKmh))
            assertEquals("1,320 RPM (7,920 deg/s)", FlightDetailFormatter.formatPeakSpin(summary.peakSpinRpm, summary.peakSpinDps))
            assertEquals("±18.4° / ±9.2°", FlightDetailFormatter.formatMaxRollPitch(summary.maxAbsRollDeg, summary.maxAbsPitchDeg))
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

        // Only 1 operation initiated at a time; remaining 4 sit serialized in pendingQueue
        assertEquals(GattOperationType.REQUEST_MTU, queue.activeOperationType)
        assertEquals(1, tokens.size)
        assertEquals(4, queue.pendingCount)

        // Complete op 1 -> op 2 starts immediately
        assertTrue(queue.completeSuccess(tokens[0], BleUuids.TARGET_MTU))
        runCurrent()
        assertEquals(BleUuids.TARGET_MTU, d1.await().getOrThrow())
        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)
        assertEquals(2, tokens.size)
        assertEquals(3, queue.pendingCount)

        // Disconnect cancels active op 2 and all remaining queued ops 3..5
        queue.cancelAll(GattDisconnectedException("Link dropped mid-handshake"))
        runCurrent()

        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)
        for (deferred in listOf(d2, d3, d4, d5)) {
            val res = deferred.await()
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is GattDisconnectedException)
        }

        // Queue remains healthy and reusable on reconnect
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

        // Legacy API 26..30 vs Android 12+ API 31+ manifest alignment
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

            // psramFull=true with sample_count=0 -> MUST NOT auto-sync
            ble.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 43,
                sampleCount = 0L,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED,
            )
            advanceUntilIdle()
            assertTrue(ble.startTransferIndices().isEmpty())
            assertTrue(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)

            // psramFull=true with sample_count > 0 -> auto-syncs, commits, and ACK resets psramFull on ESP32
            ble.stageFlight(
                flightId = 43,
                sampleRateHz = 100,
                samples = samples,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED,
            )
            ble.autoRespondToCommands = true
            ble.emitStatus(
                state = DiscState.TRANSFER_READY,
                flightId = 43,
                sampleCount = 15L,
                flagsRaw = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED,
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
        ble.stageFlight(flightId = 44, sampleRateHz = 100, samples = samples)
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
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 7L)
            advanceUntilIdle()

            // Local persistence and newlySavedFlight succeeded despite ACK write failure
            assertEquals(1, repo.flights.value.size)
            assertEquals(44, vm.uiState.value.newlySavedFlight?.flightId)
            assertNull(repo.loadPartialBuffer())
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("saved locally, but ACK_FLIGHT failed"))

            // Subsequent repeated TRANSFER_READY for flight 44 retries ACK_FLIGHT only, without re-downloading or duplicating save
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 44, sampleCount = 7L)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(2, ble.ackedFlightIds().size)
            assertEquals(1, repo.flights.value.size)
            val saved = repo.loadFlight(repo.flights.value.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedTelemetrySample() }, saved.samples)
        }
    }

    @Test
    fun t3_15_staticWaitThreshold_x_clockAndStatusFlags_x_progressClamping() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, staticThresholdMs = 3_000) { vm, _, _, _ ->
            // Disconnected badge
            assertEquals(DiscBadgeTone.DISCONNECTED, HomeFormatters.resolveDiscBadge(false, null).tone)

            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, staticMs = 0)
            advanceUntilIdle()
            assertEquals(0.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("0 / 3,000 ms (0%)", HomeFormatters.formatStaticWaitDetail(0, 0f, 3_000))

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, staticMs = 1_500)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("1,500 / 3,000 ms (50%)", HomeFormatters.formatStaticWaitDetail(1_500, 0.5f, 3_000))
            assertEquals(DiscBadgeTone.STATIC_WAIT, HomeFormatters.resolveDiscBadge(true, vm.uiState.value.transferState.currentStatus).tone)

            // Over-threshold static_ms clamps cleanly to 1.0f (100%)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 45, sampleCount = 10L, staticMs = 5_500)
            advanceUntilIdle()
            assertEquals(1.0f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.0001f)
            assertEquals("5,500 / 3,000 ms (100%)", HomeFormatters.formatStaticWaitDetail(5_500, 1.0f, 3_000))

            // Transition to TRANSFER_READY -> fraction stays 1.0f and badge becomes TRANSFER_READY
            vm.setAutoSync(false)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 45, sampleCount = 10L, staticMs = 3_000)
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
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 46, sampleCount = 10L)
            advanceUntilIdle()

            // Out-of-order chunk 6..9, then 0..2, duplicate 0..2, and out-of-bounds 10..11
            ble.emitWireDataChunk(flightId = 46, firstIdx = 6L, samples = samples.subList(6, 10))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 0L, samples = samples.subList(0, 3))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 0L, samples = samples.subList(0, 3))
            ble.emitWireDataChunk(flightId = 46, firstIdx = 10L, samples = samples.subList(0, 2))
            advanceUntilIdle()

            // Only indices 0,1,2,6,7,8,9 = 7 distinct valid samples received; gap at 3..5
            assertEquals(7, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Disconnect and reconnect -> resume must request first missing index = 3
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 46, sampleCount = 10L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 3L), ble.startTransferIndices())

            // Fill remaining gap 3..5 -> completes and commits exact 0..9 sequence
            ble.emitWireDataChunk(flightId = 46, firstIdx = 3L, samples = samples.subList(3, 6))
            advanceUntilIdle()

            assertEquals(listOf(46), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(samples.map { it.toExpectedTelemetrySample() }, saved.samples)
        }
    }

    @Test
    fun t3_17_sampleRateZero_x_summary_x_chartTimeDomain_x_uiFormatters() = runTest(mainDispatcherRule.dispatcher) {
        val wireSamples = List(10) { idx ->
            WireSample(
                timestampMs = idx * 250L,
                rollCdeg = (idx * 150).toShort(),
                pitchCdeg = (-idx * 80).toShort(),
                speedCms = 500 + idx * 50,
                magSpinDps = 600,
                gyroSpinDps = 605,
            )
        }
        val samples = wireSamples.map { it.toExpectedTelemetrySample() }

        val summary = FlightSummaryCalculator.calculate(flightId = 47, sampleRateHz = 0, samples = samples)
        assertEquals(2.25, summary.durationSec, 1e-6)
        assertTrue(summary.durationSec.isFinite())
        assertEquals("10  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(10L, 0))
        assertEquals("10 samples", FlightDetailFormatter.formatSampleMeta(10, 0))

        val times = TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz = 0)
        assertEquals(0.0, times.first(), 1e-6)
        assertEquals(2.25, times.last(), 1e-6)
        val domain = TelemetryChartMath.computeTimeDomain(times)
        assertEquals(2.25, domain.actualDurationSec, 1e-6)

        // Constant timestamps + sampleRateHz == 0 must not NaN or divide by zero
        val constantTsSamples = samples.map { it.copy(timestampMs = 500L) }
        val zeroSummary = FlightSummaryCalculator.calculate(flightId = 47, sampleRateHz = 0, samples = constantTsSamples)
        assertEquals(0.0, zeroSummary.durationSec, 1e-6)
        val zeroDomain = TelemetryChartMath.computeTimeDomain(TelemetryChartMath.computeElapsedTimesSec(constantTsSamples, 0))
        assertTrue(zeroDomain.maxSec > zeroDomain.minSec)
    }

    @Test
    fun t3_18_zoomPanScrub_x_decimation_x_yAxisRange() = runTest(mainDispatcherRule.dispatcher) {
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 2_000,
            sampleRateHz = 200,
            peakSpeedCms = 2_500,
            peakSpinDps = 9_000,
        ).map { it.toExpectedTelemetrySample() }

        val times = TelemetryChartMath.computeElapsedTimesSec(samples, sampleRateHz = 200)
        val domain = TelemetryChartMath.computeTimeDomain(times)
        val full = TelemetryChartMath.fullViewport(domain)

        // Zoom in 4x around center and pan right
        val zoomed = TelemetryChartMath.zoomViewport(full, zoomScaleFactor = 4.0, focusFraction = 0.5)
        assertTrue(zoomed.isZoomed)
        assertEquals(4.0, zoomed.zoomFactor, 0.05)

        val panned = TelemetryChartMath.panViewport(zoomed, deltaXFraction = -0.25)
        assertTrue(panned.startSec > zoomed.startSec)

        val range = TelemetryChartMath.visibleIndexRange(times, panned.startSec, panned.endSec)
        assertTrue(range.first > 0 && range.last < samples.lastIndex)

        val speedSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, samples, includeVelocityComponents = false)
        val decimated = TelemetryChartMath.decimateMinMax(times, speedSeries[0].values, range, maxBuckets = 50)
        assertTrue(decimated.size <= 100)
        assertTrue(decimated.isNotEmpty())

        // Y-axis range fits the zoomed slice rather than global extrema if zoomed slice differs
        val yZoomed = TelemetryChartMath.computeYAxisRange(speedSeries, range)
        val sliceMax = range.maxOf { samples[it].speedMps }
        assertTrue(yZoomed.max >= sliceMax)
        assertEquals(5, yZoomed.ticks.size)

        // Scrubbing maps pixel X -> time -> nearest sample inside zoomed slice
        val targetSec = (panned.startSec + panned.endSec) * 0.5
        val mappedX = TelemetryChartMath.mapTimeToX(targetSec, panned, plotLeftPx = 40f, plotWidthPx = 400f)
        val unmappedSec = TelemetryChartMath.mapXToTime(mappedX, panned, plotLeftPx = 40f, plotWidthPx = 400f)
        val nearestIdx = TelemetryChartMath.findNearestSampleIndex(times, unmappedSec)!!
        assertTrue(nearestIdx in range)
    }

    @Test
    fun t3_19_csvExportDownloadsAndShare_x_errorRecovery_x_viewModel() = runTest(mainDispatcherRule.dispatcher) {
        withMainViewModel(mainDispatcherRule, tempFolder) { vm, _, repo, csv ->
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(6).map { it.toExpectedTelemetrySample() }
            val meta = repo.saveFlight(flightId = 49, sampleRateHz = 100, samples = samples).getOrThrow()
            advanceUntilIdle()

            // First export to Downloads fails
            csv.nextDownloadError = IOException("MediaStore permission denied")
            vm.exportCsvToDownloadsById(meta.id)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isExportError)
            assertTrue(vm.uiState.value.exportError!!.contains("MediaStore permission denied"))
            assertNull(vm.uiState.value.lastExportResult)

            // Share Sheet export succeeds and resets error flags
            vm.shareCsvById(meta.id)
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
        assertTrue(AppManifestInspector.appBuildGradleKts().contains("applicationId = \"com.smartfrisbee.telemetry.v2\""))
        assertEquals("false", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "exported"))
        assertEquals("true", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "grantUriPermissions"))

        val filePathsXml = AppManifestInspector.filePathsXml()
        assertTrue(filePathsXml.contains("cache-path"))
        assertTrue(filePathsXml.contains("exports"))

        // Verify uint16 max flightId = 65535 round-trips through repository and CsvFormatter filename
        val fixedEpochMs = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        val repo = mainDispatcherRule.createRepository(tempFolder, clockEpochMs = { fixedEpochMs })
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
        val meta = repo.saveFlight(flightId = 65535, sampleRateHz = 100, samples = samples).getOrThrow()

        val filename = CsvFormatter.defaultFileName(meta)
        assertEquals("smart_frisbee_flight_65535_20231114_221320.csv", filename)
        assertEquals("2023-11-14 22:13:20", HomeFormatters.formatSavedTimestamp(meta.savedAtEpochMs, ZoneOffset.UTC))
    }

    @Test
    fun t3_21_rssiAndMtuChanges_x_deviceBanner_x_capabilitiesBanner() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport(initialMtu = 23, initialRssi = null)
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            assertEquals("Device: Not Connected  (RSSI --)", HomeFormatters.formatDeviceBannerLine(vm.uiState.value.transferState.connectionState, vm.uiState.value.transferState.rssi))
            assertEquals("MTU: 23 bytes | Mag: -- | Cal: --", HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus))

            vm.connectToDevice(ble.deviceAddress)
            ble.setMtu(247)
            ble.setRssi(-62)
            ble.emitStatus(DiscState.IDLE, flagsRaw = StatusFlags.BIT_MAG_OK)
            advanceUntilIdle()

            val state = vm.uiState.value.transferState
            assertEquals("BLE: Connected (-62)", HomeFormatters.formatBlePillText(state.connectionState, state.rssi))
            assertEquals("Device: SmartFrisbee-ESP32  (RSSI -62)", HomeFormatters.formatDeviceBannerLine(state.connectionState, state.rssi))
            assertEquals("MTU: 247 bytes | Mag: OK | Cal: Needed", HomeFormatters.formatCapabilitiesBannerLine(state.mtu, state.currentStatus))

            ble.setRssi(-85)
            ble.emitStatus(DiscState.IDLE, flagsRaw = StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED)
            advanceUntilIdle()
            val updated = vm.uiState.value.transferState
            assertEquals("BLE: Connected (-85)", HomeFormatters.formatBlePillText(updated.connectionState, updated.rssi))
            assertEquals("MTU: 247 bytes | Mag: OK | Cal: OK", HomeFormatters.formatCapabilitiesBannerLine(updated.mtu, updated.currentStatus))
        }
    }

    @Test
    fun t3_22_connectAutoConnectFlag_x_autoReconnectToggle() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, _ ->
            // Toggle auto-reconnect OFF -> connectToDevice passes autoConnect = false
            vm.setAutoReconnect(false)
            advanceUntilIdle()
            vm.connectToDevice("11:22:33:44:55:66")
            advanceUntilIdle()

            assertEquals(listOf("11:22:33:44:55:66" to false), ble.connectRequests)
            assertFalse(ble.autoReconnectEnabledState)
            ble.simulateUnexpectedDisconnect()
            advanceUntilIdle()
            assertFalse(ble.simulateAutoReconnectIfEnabled())

            // Toggle auto-reconnect ON -> connectToDevice passes autoConnect = true & reconnects on drop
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
    fun t3_23_highSpeedAndNegativeRollPitch_x_binaryRoundTrip_x_summaryAndCsv() = runTest(mainDispatcherRule.dispatcher) {
        val extremeWire = listOf(
            WireSample(
                timestampMs = 0L,
                rollCdeg = -18000,   // -180.00 deg
                pitchCdeg = 9000,    // +90.00 deg
                yawCdeg = -17999,    // -179.99 deg
                aLinXCms2 = -32768,
                aLinYCms2 = 32767,
                aLinZCms2 = 981,
                velXCms = -30000,
                velYCms = 30000,
                velZCms = 0,
                speedCms = 65535,    // uint16 max -> 655.35 m/s
                magSpinDps = -32768, // int16 min -> -32768 deg/s
                gyroSpinDps = -32768,
                flags = SampleFlags.BIT_MAG_HANDOVER,
            )
        )
        val ble = SimulatedEsp32Transport()
        ble.stageFlight(flightId = 53, sampleRateHz = 100, samples = extremeWire)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 53, sampleCount = 1L)
            advanceUntilIdle()

            val meta = repo.flights.value.single()
            assertEquals(655.35, meta.summary.peakSpeedMps, 1e-6)
            assertEquals(655.35 * 3.6, meta.summary.peakSpeedKmh, 1e-4)
            assertEquals(180.0, meta.summary.maxAbsRollDeg, 1e-6)
            assertEquals(90.0, meta.summary.maxAbsPitchDeg, 1e-6)
            assertEquals(32768.0, meta.summary.peakSpinDps, 1e-6)

            val saved = repo.loadFlight(meta.id).getOrThrow()
            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()

            val row = csv.downloadsExports.single().csvContent.trimEnd('\n').split('\n')[1]
            assertTrue(row.startsWith("0,-180.00,90.00,-179.99,-327.680,327.670,9.810,-300.000,300.000,0.000,655.350,-32768.00,"))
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
        val s1 = SimulatedEsp32Transport.buildTrajectoryWireSamples(5).map { it.toExpectedTelemetrySample() }
        val s2 = SimulatedEsp32Transport.buildTrajectoryWireSamples(9).map { it.toExpectedTelemetrySample() }
        val meta1 = repo1.saveFlight(flightId = 1, sampleRateHz = 100, samples = s1).getOrThrow()
        nowEpoch += 5_000L
        val meta2 = repo1.saveFlight(flightId = 2, sampleRateHz = 100, samples = s2).getOrThrow()

        // Restart ViewModel with fresh repository instance on the same directory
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

        // Third instance confirms deleted flight stayed removed and surviving flight loads cleanly
        val repo3 = FileFlightRepository(storageRootDir = storageDir, ioDispatcher = mainDispatcherRule.dispatcher)
        assertEquals(listOf(meta2.id), repo3.flights.value.map { it.id })
        assertEquals(s2, repo3.loadFlight(meta2.id).getOrThrow().samples)
    }
}
