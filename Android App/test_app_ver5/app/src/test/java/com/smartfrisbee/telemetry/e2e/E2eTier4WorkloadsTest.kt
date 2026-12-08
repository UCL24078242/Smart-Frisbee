package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.csv.AnalysisCsvFormatter
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.AccelPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Tier 4 E2E Real-World Application Workloads Suite:
 * Realistic end-to-end frisbee field session tests from BLE scan through Screen 2 plots and CSV export.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier4WorkloadsTest {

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

    private fun verifyCsvMatchesWireSamples(
        csvContent: String,
        expectedWireSamples: List<WireSample>,
    ) {
        val lines = csvContent.trimEnd('\n').split('\n')
        assertEquals(expectedWireSamples.size + 1, lines.size)
        assertEquals(CsvFormatter.RAW_CSV_HEADER, lines[0])
        for (i in expectedWireSamples.indices) {
            val expectedSample = expectedWireSamples[i].toExpectedRawSample()
            assertEquals(CsvFormatter.formatRow(expectedSample), lines[i + 1])
            val cols = lines[i + 1].split(',')
            assertEquals(23, cols.size)
        }
    }

    @Test
    fun t4_01_backhandFlight_300Hz_rawToProcessedPipeline_and_csvExport() = runTest(mainDispatcherRule.dispatcher) {
        var simClockMs = 10_000L
        val ble = SimulatedEsp32Transport()
        val backhandSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 900,
            sampleRateHz = 300,
            peakSpinHz = -10.0,
            includePreTrigger = true,
            includeStationary = true,
        )
        ble.stageFlight(flightId = 4, sampleRateHz = 300, samples = backhandSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(
            mainDispatcherRule,
            tempFolder,
            ble = ble,
            clockMs = { simClockMs },
            staticThresholdMs = 4_000,
        ) { vm, _, repo, csv ->
            vm.startScan()
            ble.setDiscoveredDevices(listOf(DiscoveredBleDevice("SmartFrisbee-ESP32", ble.deviceAddress, -58)))
            advanceUntilIdle()
            assertEquals(BleConnectionState.Scanning, vm.uiState.value.transferState.connectionState)
            vm.stopScan()
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)

            ble.emitStatus(DiscState.IDLE, flightId = 4, sampleCount = 0L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()
            assertEquals(DiscBadgeTone.IDLE, HomeFormatters.resolveDiscBadge(true, vm.uiState.value.transferState.currentStatus).tone)

            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 4, sampleCount = 450L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 4, sampleCount = 900L, sampleRateHz = 300, staticMs = 1_000)
            advanceUntilIdle()
            assertEquals(0.25f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 4, sampleCount = 900L, sampleRateHz = 300, staticMs = 2_500)
            advanceUntilIdle()
            assertEquals(0.625f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            simClockMs += 500L
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 900L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(4), ble.ackedFlightIds())
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            val newlySaved = vm.uiState.value.newlySavedFlight!!
            assertEquals(4, newlySaved.flightId)
            assertEquals(900, newlySaved.sampleCount)

            vm.selectFlight(newlySaved.id)
            vm.consumeNewlySavedFlight()
            advanceUntilIdle()
            assertNull(vm.uiState.value.newlySavedFlight)

            val loaded = vm.uiState.value.selectedFlight!!
            val analysis = vm.uiState.value.selectedFlightAnalysis!!
            assertEquals("Flight #04 (3.0 s)", FlightDetailFormatter.formatTopBarTitle(loaded.meta.flightId, loaded.meta.durationSec))
            assertTrue(analysis.throwCount >= 1)
            assertEquals(600.0, analysis.peakGyroRpm, 15.0)
            assertEquals(600.0, analysis.peakMagRpm, 30.0)

            val times = TelemetryChartMath.extractTimesSec(analysis.processedSamples)
            val (windUps, events) = TelemetryChartMath.buildEventMarkers(analysis.throws)
            assertEquals(analysis.throwCount, windUps.size)
            assertEquals(analysis.throwCount * 2, events.size)

            for (tab in TelemetryPlotTab.entries) {
                val series = TelemetryChartMath.buildSeriesForTab(tab, analysis.processedSamples, AccelPlotUnit.G)
                assertTrue(series.isNotEmpty())
                val domain = TelemetryChartMath.computeTimeDomain(times)
                val zoomed = TelemetryChartMath.zoomViewport(TelemetryChartMath.fullViewport(domain), 2.0, 0.5)
                val panned = TelemetryChartMath.panViewport(zoomed, -0.2)
                val range = TelemetryChartMath.visibleIndexRange(times, panned.startSec, panned.endSec)
                val decimated = TelemetryChartMath.decimateMinMax(times, series[0].values, range, maxBuckets = 60)
                assertTrue(decimated.isNotEmpty())
                val scrubIdx = TelemetryChartMath.findNearestSampleIndex(times, (panned.startSec + panned.endSec) * 0.5)!!
                assertTrue(scrubIdx in range)
            }

            assertEquals(1, repo.flights.value.size)
            assertEquals("3.0 s  •  900 samples @ 300 Hz", HomeFormatters.formatSavedFlightMetaLine(loaded.meta))

            vm.exportRawToDownloads(loaded)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, backhandSamples)

            vm.shareProcessedCsv(loaded)
            advanceUntilIdle()
            val procLines = csv.shareExports.single().csvContent.trimEnd('\n').split('\n')
            assertTrue(procLines.contains(AnalysisCsvFormatter.PROCESSED_CSV_HEADER))
        }
    }

    @Test
    fun t4_02_forehandFlight_ccwSpin_magVsGyroRpmAndAngleCharts() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val forehandSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 900,
            sampleRateHz = 300,
            peakSpinHz = 11.0, // +660 RPM CCW (within +/-4000 dps int16 range)
        )
        ble.stageFlight(flightId = 5, sampleRateHz = 300, samples = forehandSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 5, sampleCount = 450L, sampleRateHz = 300)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 5, sampleCount = 900L, sampleRateHz = 300, staticMs = 4_000)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 5, sampleCount = 900L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            val meta = vm.uiState.value.newlySavedFlight!!
            vm.selectFlight(meta.id)
            advanceUntilIdle()
            val flight = vm.uiState.value.selectedFlight!!
            val analysis = vm.uiState.value.selectedFlightAnalysis!!

            assertEquals(660.0, flight.meta.summary.peakGyroRpm, 15.0)
            assertEquals(660.0, flight.meta.summary.peakMagRpm, 30.0)

            val rpmSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.RPM, analysis.processedSamples)
            assertEquals(listOf("Mag RPM", "Gyro RPM"), rpmSeries.map { it.label })
            assertTrue(rpmSeries[0].values.max() > 630.0)
            assertTrue(rpmSeries[1].values.max() > 645.0)

            val angleSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ANGLE, analysis.processedSamples)
            assertEquals(listOf("Pitch", "Yaw", "Roll"), angleSeries.map { it.label })

            vm.exportRawToDownloads(flight)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, forehandSamples)
        }
    }

    @Test
    fun t4_03_highRate300Hz_2500SampleLongThrow_mtu247Chunks_decimationAndDecimalKb() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport(initialMtu = BleUuids.TARGET_MTU)
        val longSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 2_500,
            sampleRateHz = 300,
            peakSpinHz = 14.0,
        )
        ble.stageFlight(flightId = 6, sampleRateHz = 300, samples = longSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)

            // 2,500 * 24 / 1000 = 60.0 KB
            assertEquals("60.0 KB", HomeFormatters.formatPayloadDecimalKb(2_500L))

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 6, sampleCount = 2_500L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(6), ble.ackedFlightIds())
            val meta = vm.uiState.value.flights.single()
            assertEquals(2500.0 / 300.0, meta.durationSec, 1e-6)
            vm.selectFlight(meta.id)
            advanceUntilIdle()

            val flight = vm.uiState.value.selectedFlight!!
            val analysis = vm.uiState.value.selectedFlightAnalysis!!
            assertEquals(2_500, flight.samples.size)

            val times = TelemetryChartMath.extractTimesSec(analysis.processedSamples)
            val fullRange = 0..analysis.processedSamples.lastIndex
            val accelSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ACCELERATION, analysis.processedSamples, AccelPlotUnit.G)
            val decimated = TelemetryChartMath.decimateMinMax(times, accelSeries[0].values, fullRange, maxBuckets = 120)
            assertTrue(decimated.size <= 240)
            assertEquals(analysis.peakAccelG, decimated.maxOf { it.yValue }, 1e-6)

            val domain = TelemetryChartMath.computeTimeDomain(times)
            val zoomed = TelemetryChartMath.zoomViewport(TelemetryChartMath.fullViewport(domain), 5.0, 0.5)
            val panned = TelemetryChartMath.panViewport(zoomed, 0.1)
            val zoomedRange = TelemetryChartMath.visibleIndexRange(times, panned.startSec, panned.endSec)
            assertTrue(zoomedRange.count() < 1_000)

            vm.exportRawToDownloads(flight)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, longSamples)
        }
    }

    @Test
    fun t4_04_midTransferBleRangeDrop_autoReconnect_resumeNextMissingIdx_andRetryAck() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 210, sampleRateHz = 300)
        ble.stageFlight(flightId = 7, sampleRateHz = 300, samples = samples)
        ble.autoRespondToCommands = true
        ble.disconnectAfterSamplesInCurrentStream = 105

        var ackAttempts = 0
        ble.failWriteControlWith = { payload ->
            if (payload.isNotEmpty() && payload[0] == BleUuids.OPCODE_ACK_FLIGHT) {
                ackAttempts++
                if (ackAttempts == 1) IOException("Temporary ACK write failure") else null
            } else {
                null
            }
        }

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals(105, vm.uiState.value.transferState.partialBufferedCount)

            assertTrue(ble.simulateAutoReconnectIfEnabled())
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L, 105L), ble.startTransferIndices())
            assertEquals(1, ackAttempts)
            assertEquals(1, repo.flights.value.size)
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("ACK_FLIGHT failed"))

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(2, ackAttempts)
            assertEquals(listOf(0L, 105L), ble.startTransferIndices())
            assertEquals(1, repo.flights.value.size)
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertNull(vm.uiState.value.transferState.lastError)

            val saved = repo.loadFlight(repo.flights.value.first().id).getOrThrow()
            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_05_discRethrownMidTransfer_inFlightInterruption_reSettle_andResume() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 140, sampleRateHz = 300)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, staticThresholdMs = 4_000) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 8, sampleCount = 140L, sampleRateHz = 300)
            advanceUntilIdle()

            ble.emitWireDataChunk(flightId = 8, firstIdx = 0L, samples = samples.subList(0, 70))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 8, sampleCount = 140L, sampleRateHz = 300, staticMs = 0)
            advanceUntilIdle()

            assertEquals(70, vm.uiState.value.transferState.partialBufferedCount)
            assertTrue(ble.ackedFlightIds().isEmpty())

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 8, sampleCount = 140L, sampleRateHz = 300, staticMs = 2_000)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            ble.stageFlight(flightId = 8, sampleRateHz = 300, samples = samples)
            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 8, sampleCount = 140L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(0L, 70L), ble.startTransferIndices())
            assertEquals(listOf(8), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_06_multiFlightTournamentSession_3Throws_historyOrdering_delete2_export3() = runTest(mainDispatcherRule.dispatcher) {
        var epochMs = 1_700_000_000_000L
        val repo = mainDispatcherRule.createRepository(tempFolder, clockEpochMs = {
            epochMs += 60_000L
            epochMs
        })
        val ble = SimulatedEsp32Transport()
        ble.autoRespondToCommands = true

        val f1Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 35, sampleRateHz = 300)
        val f2Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 42, sampleRateHz = 300)
        val f3Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 56, sampleRateHz = 300)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, repo = repo) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)

            for ((fid, s) in listOf(1 to f1Samples, 2 to f2Samples, 3 to f3Samples)) {
                ble.emitStatus(DiscState.IN_FLIGHT, flightId = fid, sampleCount = s.size.toLong(), sampleRateHz = 300)
                ble.stageFlight(flightId = fid, sampleRateHz = 300, samples = s)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = fid, sampleCount = s.size.toLong(), sampleRateHz = 300)
                advanceUntilIdle()
            }

            assertEquals(listOf(3, 2, 1), vm.uiState.value.flights.map { it.flightId })
            val id2 = vm.uiState.value.flights[1].id
            val id3 = vm.uiState.value.flights[0].id

            vm.deleteFlight(id2)
            advanceUntilIdle()
            assertEquals(listOf(3, 1), vm.uiState.value.flights.map { it.flightId })
            assertEquals("Deleted flight", vm.uiState.value.flightActionMessage)
            assertNull(vm.uiState.value.exportStatusMessage)

            vm.selectFlight(id3)
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.selectedFlight?.meta?.flightId)
            vm.exportRawToDownloadsById(id3)
            advanceUntilIdle()
            assertNull(vm.uiState.value.flightActionMessage)
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, f3Samples)
        }
    }

    @Test
    fun t4_07_sensorFlagsBanner_imuOkAndMagOk_reflectedAcrossStatusUpdates() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 70, sampleRateHz = 300)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)

            ble.emitStatus(DiscState.IDLE, flightId = 0, sampleCount = 0L, sampleRateHz = 300, flagsRaw = 0x00)
            advanceUntilIdle()
            assertEquals(
                "MTU: 247 bytes | IMU: FAIL | Mag: FAIL",
                HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus),
            )

            ble.emitStatus(
                DiscState.IDLE,
                flightId = 0,
                sampleCount = 0L,
                sampleRateHz = 300,
                flagsRaw = StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK,
            )
            advanceUntilIdle()
            assertEquals(
                "MTU: 247 bytes | IMU: OK | Mag: OK",
                HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus),
            )

            ble.stageFlight(flightId = 9, sampleRateHz = 300, samples = samples)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 9, sampleCount = 70L, sampleRateHz = 300, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(9), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_08_psramFullCatch_highSampleCount_fullSync_andAckClearsPsram() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 1_800, sampleRateHz = 300)
        val psramFullFlags = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_IMU_OK
        ble.stageFlight(flightId = 10, sampleRateHz = 300, samples = samples, flagsRaw = psramFullFlags)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 10, sampleCount = 1_800L, sampleRateHz = 300, staticMs = 3_000, flagsRaw = psramFullFlags)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 10, sampleCount = 1_800L, sampleRateHz = 300, staticMs = 4_000, flagsRaw = psramFullFlags)
            advanceUntilIdle()

            assertEquals(listOf(10), ble.ackedFlightIds())
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertFalse(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)
            // 1800 * 24 / 1000 = 43.2 KB
            assertEquals("43.2 KB", HomeFormatters.formatPayloadDecimalKb(1_800L))

            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(1_800, saved.samples.size)
            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_09_interruptedPartialFlight_replacedByNewerFlightId_noStaleSampleMixing() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val oldSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 140, sampleRateHz = 300, peakSpinHz = 6.0)
        val newSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 300, sampleRateHz = 300, peakSpinHz = 12.0)

        ble.stageFlight(flightId = 12, sampleRateHz = 300, samples = oldSamples)
        ble.autoRespondToCommands = true
        ble.disconnectAfterSamplesInCurrentStream = 42

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 12, sampleCount = 140L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(42, vm.uiState.value.transferState.partialBufferedCount)

            ble.stageFlight(flightId = 13, sampleRateHz = 300, samples = newSamples)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 13, sampleCount = 300L, sampleRateHz = 300)
            advanceUntilIdle()

            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
            assertEquals(listOf(13), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(13, saved.meta.flightId)
            assertEquals(newSamples.map { it.toExpectedRawSample() }, saved.samples)

            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, newSamples)
        }
    }

    @Test
    fun t4_10_sampleRateZero_lowRateDiagnosticLog_endToEndResilience() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val diagWire = List(40) { i ->
            WireSample(
                timestampMs = i * 250L,
                axRaw = 0,
                ayRaw = 0,
                azRaw = 2048,
                gzRaw = (400 * RawTelemetrySample.GYRO_LSB_PER_DPS).roundToInt().toShort(),
            )
        }
        ble.stageFlight(flightId = 14, sampleRateHz = 0, samples = diagWire)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 14, sampleCount = 40L, sampleRateHz = 0)
            advanceUntilIdle()

            assertEquals(listOf(14), ble.ackedFlightIds())
            assertEquals("40  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(40L, 0))

            val saved = repo.loadFlight(repo.flights.value.single().id).getOrThrow()
            assertEquals(9.75, saved.meta.durationSec, 1e-6)
            assertTrue(saved.meta.durationSec.isFinite())

            val analysis = SessionProcessor.process(saved.samples, sampleRateHz = 0)
            val times = TelemetryChartMath.extractTimesSec(analysis.processedSamples)
            assertEquals(0.0, times.first(), 1e-6)
            assertTrue(times.last() > 0.0)
            for (tab in TelemetryPlotTab.entries) {
                val series = TelemetryChartMath.buildSeriesForTab(tab, analysis.processedSamples)
                assertEquals(40, series[0].values.size)
            }

            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, diagWire)
        }
    }

    @Test
    fun t4_11_localeFrance_fullPhoneToCsvExportPipeline() = runTest(mainDispatcherRule.dispatcher) {
        withDefaultLocale(Locale.FRANCE) {
            val ble = SimulatedEsp32Transport()
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
                count = 450,
                sampleRateHz = 300,
                peakSpinHz = 10.0,
            )
            ble.stageFlight(flightId = 15, sampleRateHz = 300, samples = samples)
            ble.autoRespondToCommands = true

            withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
                vm.connectToDevice(ble.deviceAddress)
                ble.emitStatus(DiscState.IN_FLIGHT, flightId = 15, sampleCount = 200L, sampleRateHz = 300)
                ble.emitStatus(DiscState.STATIC_WAIT, flightId = 15, sampleCount = 450L, sampleRateHz = 300, staticMs = 4_000)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 15, sampleCount = 450L, sampleRateHz = 300, staticMs = 4_000)
                advanceUntilIdle()

                val meta = vm.uiState.value.flights.single()
                vm.selectFlight(meta.id)
                advanceUntilIdle()
                val loaded = vm.uiState.value.selectedFlight!!

                assertEquals("1.5 s", HomeFormatters.formatDurationSec(loaded.meta.durationSec))

                vm.exportRawToDownloadsById(loaded.meta.id)
                advanceUntilIdle()
                vm.shareRawCsvById(loaded.meta.id)
                advanceUntilIdle()

                for (exported in listOf(csv.downloadsExports.single().csvContent, csv.shareExports.single().csvContent)) {
                    verifyCsvMatchesWireSamples(exported, samples)
                    val dataRows = exported.trimEnd('\n').split('\n').drop(1)
                    for (row in dataRows) {
                        val cols = row.split(',')
                        assertEquals(23, cols.size)
                        cols.forEach { it.toDouble() }
                    }
                }
            }
        }
    }

    @Test
    fun t4_12_autoSyncOff_manualSync_pause_andResume_throughMainViewModel() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 105, sampleRateHz = 300)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            vm.setAutoSync(false)
            advanceUntilIdle()

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 16, sampleCount = 105L, sampleRateHz = 300)
            advanceUntilIdle()
            assertTrue(ble.startTransferIndices().isEmpty())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            vm.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            ble.emitWireDataChunk(flightId = 16, firstIdx = 0L, samples = samples.subList(0, 56))
            advanceUntilIdle()
            vm.pauseTransfer()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoSyncEnabled)
            assertTrue(ble.decodedCommands.any { it is DecodedControlPayload.PauseTransfer })
            assertEquals(56, vm.uiState.value.transferState.partialBufferedCount)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 16, sampleCount = 105L, sampleRateHz = 300)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            ble.stageFlight(flightId = 16, sampleRateHz = 300, samples = samples)
            ble.autoRespondToCommands = true
            vm.syncNow()
            advanceUntilIdle()

            assertEquals(listOf(0L, 56L), ble.startTransferIndices())
            assertEquals(listOf(16), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportRawToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }
}
