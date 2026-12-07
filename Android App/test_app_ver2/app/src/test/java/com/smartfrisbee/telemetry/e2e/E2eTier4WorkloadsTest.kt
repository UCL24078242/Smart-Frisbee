package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.charts.SpinPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * Tier 4 E2E Real-World Application Workloads Suite:
 * 12 realistic end-to-end frisbee field session tests from BLE scan through Screen 2 plots and CSV export.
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
        assertEquals(
            "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps",
            lines[0],
        )
        for (i in expectedWireSamples.indices) {
            val expectedSample = expectedWireSamples[i].toExpectedTelemetrySample()
            assertEquals(CsvFormatter.formatRow(expectedSample), lines[i + 1])
            val cols = lines[i + 1].split(',')
            assertEquals(15, cols.size)
        }
    }

    @Test
    fun t4_01_backhandFlight_positiveSpin_handoverAndZupt_endToEnd() = runTest(mainDispatcherRule.dispatcher) {
        var simClockMs = 10_000L
        val ble = SimulatedEsp32Transport()
        val backhandSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 140,
            sampleRateHz = 100,
            peakSpeedCms = 2_140,
            peakSpinDps = 7_920,
            includeHandover = true,
            includeZupt = true,
        )
        ble.stageFlight(flightId = 4, sampleRateHz = 100, samples = backhandSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(
            mainDispatcherRule,
            tempFolder,
            ble = ble,
            clockMs = { simClockMs },
            staticThresholdMs = 4_000,
        ) { vm, _, repo, csv ->
            // 1. Scan & Connect
            vm.startScan()
            ble.setDiscoveredDevices(listOf(DiscoveredBleDevice("SmartFrisbee-ESP32", ble.deviceAddress, -58)))
            advanceUntilIdle()
            assertEquals(BleConnectionState.Scanning, vm.uiState.value.transferState.connectionState)
            vm.stopScan()
            vm.connectToDevice(ble.deviceAddress)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)

            // 2. IDLE -> IN_FLIGHT -> STATIC_WAIT countdown -> TRANSFER_READY -> auto-sync & ACK
            ble.emitStatus(DiscState.IDLE, flightId = 4, sampleCount = 0L, staticMs = 0)
            advanceUntilIdle()
            assertEquals(DiscBadgeTone.IDLE, HomeFormatters.resolveDiscBadge(true, vm.uiState.value.transferState.currentStatus).tone)

            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 4, sampleCount = 65L, staticMs = 0)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 4, sampleCount = 140L, staticMs = 1_000)
            advanceUntilIdle()
            assertEquals(0.25f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 4, sampleCount = 140L, staticMs = 2_500)
            advanceUntilIdle()
            assertEquals(0.625f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            simClockMs += 500L
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 4, sampleCount = 140L, staticMs = 4_000)
            advanceUntilIdle()

            // 3. Verified commit + ACK_FLIGHT + auto-navigation trigger
            assertEquals(listOf(0L), ble.startTransferIndices())
            assertEquals(listOf(4), ble.ackedFlightIds())
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            val newlySaved = vm.uiState.value.newlySavedFlight!!
            assertEquals(4, newlySaved.flightId)
            assertEquals(140, newlySaved.sampleCount)

            // 4. Open Screen 2 & verify summary, 4 plots, handover shading, ZUPT, zoom/pan/scrub
            vm.selectFlight(newlySaved.id)
            vm.consumeNewlySavedFlight()
            advanceUntilIdle()
            assertNull(vm.uiState.value.newlySavedFlight)

            val loaded = vm.uiState.value.selectedFlight!!
            assertEquals("Flight #04 (1.4 s)", FlightDetailFormatter.formatTopBarTitle(loaded.meta.flightId, loaded.meta.durationSec))
            assertTrue(loaded.meta.summary.peakSpeedMps in 21.39..21.41)
            assertTrue(loaded.meta.summary.peakSpinDps >= 7900.0)

            val times = TelemetryChartMath.computeElapsedTimesSec(loaded.samples, loaded.meta.sampleRateHz)
            val handovers = TelemetryChartMath.detectHandoverIntervalsWithFallback(loaded.samples, times)
            assertTrue(handovers.isNotEmpty())
            val zupts = TelemetryChartMath.detectStaticIntervals(loaded.samples, times)
            assertEquals(2, zupts.size) // start and landing ZUPT edges

            for (tab in TelemetryPlotTab.entries) {
                val series = TelemetryChartMath.buildSeriesForTab(tab, loaded.samples, SpinPlotUnit.RPM)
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

            // 5. Flights history line & 15-column CSV export (Downloads + Share Sheet)
            assertEquals(1, repo.flights.value.size)
            assertEquals("1.4 s  •  140 samples @ 100 Hz", HomeFormatters.formatSavedFlightMetaLine(loaded.meta))

            vm.exportCsvToDownloads(loaded)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, backhandSamples)

            vm.shareCsvById(loaded.meta.id)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.shareExports.single().csvContent, backhandSamples)
        }
    }

    @Test
    fun t4_02_forehandFlight_negativeSpin_signedCsvAndPlots_vs_unsignedSummary() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val forehandSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 101,
            sampleRateHz = 100,
            peakSpeedCms = 1_950,
            peakSpinDps = -7_200, // negative forehand spin (-1200 RPM)
            includeHandover = true,
            includeZupt = true,
        )
        ble.stageFlight(flightId = 5, sampleRateHz = 100, samples = forehandSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 5, sampleCount = 50L)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 5, sampleCount = 101L, staticMs = 4_000)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 5, sampleCount = 101L, staticMs = 4_000)
            advanceUntilIdle()

            val meta = vm.uiState.value.newlySavedFlight!!
            vm.selectFlight(meta.id)
            advanceUntilIdle()
            val flight = vm.uiState.value.selectedFlight!!

            // Summary uses unsigned abs peak spin (+1200 RPM / +7200 deg/s)
            assertEquals(7200.0, flight.meta.summary.peakSpinDps, 1e-6)
            assertEquals(1200.0, flight.meta.summary.peakSpinRpm, 1e-6)
            assertEquals("1,200 RPM (7,200 deg/s)", FlightDetailFormatter.formatPeakSpin(flight.meta.summary.peakSpinRpm, flight.meta.summary.peakSpinDps))

            // SPIN plot series preserve negative signs
            val rpmSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, flight.samples, SpinPlotUnit.RPM)
            val dpsSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, flight.samples, SpinPlotUnit.DPS)
            assertTrue(rpmSeries[0].values.min() <= -1199.0)
            assertTrue(dpsSeries[0].values.min() <= -7199.0)
            assertTrue(TelemetryChartMath.detectHandoverIntervalsWithFallback(
                flight.samples,
                TelemetryChartMath.computeElapsedTimesSec(flight.samples, 100),
            ).isNotEmpty())

            // Exported CSV preserves negative mag_spin_dps, mag_spin_rpm, mag_spin_hz, gyro_spin_dps
            vm.exportCsvToDownloads(flight)
            advanceUntilIdle()
            val csvText = csv.downloadsExports.single().csvContent
            verifyCsvMatchesWireSamples(csvText, forehandSamples)
            val peakRow = csvText.trimEnd('\n').split('\n')[50].split(',')
            assertTrue(peakRow[11].toDouble() < -6500.0) // mag_spin_dps
            assertTrue(peakRow[12].toDouble() < -1000.0) // mag_spin_rpm
            assertTrue(peakRow[13].toDouble() < -18.0)   // mag_spin_hz
            assertTrue(peakRow[14].toDouble() < -6500.0) // gyro_spin_dps
        }
    }

    @Test
    fun t4_03_highRate200Hz_2500SampleLongThrow_mtu247Chunks_decimationAndDecimalKb() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport(initialMtu = BleUuids.TARGET_MTU)
        val longSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
            count = 2_500,
            sampleRateHz = 200,
            peakSpeedCms = 2_650,
            peakSpinDps = 8_640,
            includeHandover = true,
            includeZupt = true,
        )
        ble.stageFlight(flightId = 6, sampleRateHz = 200, samples = longSamples)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)

            // Verify Home UI formatters for 2,500 @ 200 Hz = 12.5 s, 80,000 bytes = 80.0 KB
            assertEquals("2,500  (12.5 s @ 200 Hz)", HomeFormatters.formatSamplesWithRate(2_500L, 200))
            assertEquals("80.0 KB", HomeFormatters.formatPayloadDecimalKb(2_500L))

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 6, sampleCount = 2_500L, sampleRateHz = 200, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(6), ble.ackedFlightIds())
            val meta = vm.uiState.value.flights.single()
            assertEquals(12.5, meta.durationSec, 1e-6)
            vm.selectFlight(meta.id)
            advanceUntilIdle()

            val flight = vm.uiState.value.selectedFlight!!
            assertEquals(2_500, flight.samples.size)

            // Canvas decimation keeps <= maxBuckets*2 points while preserving peak extrema
            val times = TelemetryChartMath.computeElapsedTimesSec(flight.samples, 200)
            val fullRange = 0..flight.samples.lastIndex
            val speedSeries = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, flight.samples)
            val decimated = TelemetryChartMath.decimateMinMax(times, speedSeries[0].values, fullRange, maxBuckets = 120)
            assertTrue(decimated.size <= 240)
            assertEquals(flight.meta.summary.peakSpeedMps, decimated.maxOf { it.yValue }, 1e-6)

            // Zoom, pan, scrub on 2,500-sample flight
            val domain = TelemetryChartMath.computeTimeDomain(times)
            val zoomed = TelemetryChartMath.zoomViewport(TelemetryChartMath.fullViewport(domain), 5.0, 0.5)
            val panned = TelemetryChartMath.panViewport(zoomed, 0.1)
            val zoomedRange = TelemetryChartMath.visibleIndexRange(times, panned.startSec, panned.endSec)
            assertTrue(zoomedRange.count() < 1_000)

            // Export 2,501-line CSV
            vm.exportCsvToDownloads(flight)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, longSamples)
        }
    }

    @Test
    fun t4_04_midTransferBleRangeDrop_autoReconnect_resumeNextMissingIdx_andRetryAck() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 210, sampleRateHz = 100)
        ble.stageFlight(flightId = 7, sampleRateHz = 100, samples = samples)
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
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L)
            advanceUntilIdle()

            // BLE range dropped mid-transfer at 105 samples
            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
            assertEquals(105, vm.uiState.value.transferState.partialBufferedCount)

            // Auto-reconnect -> ESP32 still has flight 7 TRANSFER_READY -> resumes at next_missing_idx = 105
            assertTrue(ble.simulateAutoReconnectIfEnabled())
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 105L), ble.startTransferIndices())
            // First ACK_FLIGHT failed, but local save succeeded (zero data loss)
            assertEquals(1, ackAttempts)
            assertEquals(1, repo.flights.value.size)
            assertTrue(vm.uiState.value.transferState.lastError!!.contains("ACK_FLIGHT failed"))

            // ESP32 did not clear PSRAM on failed ACK, so it reports TRANSFER_READY again -> retry completes ACK
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 7, sampleCount = 210L)
            advanceUntilIdle()

            assertEquals(2, ackAttempts)
            assertEquals(listOf(0L, 105L), ble.startTransferIndices())
            assertEquals(1, repo.flights.value.size)
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertNull(vm.uiState.value.transferState.lastError)

            val saved = repo.loadFlight(repo.flights.value.first().id).getOrThrow()
            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_05_discRethrownMidTransfer_inFlightInterruption_reSettle_andResume() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 140, sampleRateHz = 100)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, staticThresholdMs = 4_000) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 8, sampleCount = 140L)
            advanceUntilIdle()

            // Stream 70 samples, then player picks up & re-throws disc -> IN_FLIGHT interruption
            ble.emitWireDataChunk(flightId = 8, firstIdx = 0L, samples = samples.subList(0, 70))
            advanceUntilIdle()
            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 8, sampleCount = 140L, staticMs = 0)
            advanceUntilIdle()

            assertEquals(70, vm.uiState.value.transferState.partialBufferedCount)
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)
            assertTrue(ble.ackedFlightIds().isEmpty())

            // Disc lands -> STATIC_WAIT countdown -> TRANSFER_READY -> resumes at idx 70
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 8, sampleCount = 140L, staticMs = 2_000)
            advanceUntilIdle()
            assertEquals(0.5f, vm.uiState.value.transferState.staticWaitProgressFraction, 0.001f)

            ble.stageFlight(flightId = 8, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 8, sampleCount = 140L, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(0L, 70L), ble.startTransferIndices())
            assertEquals(listOf(8), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportCsvToDownloads(saved)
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

        val f1Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 35, peakSpeedCms = 1_500, peakSpinDps = 4_000)
        val f2Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 42, peakSpeedCms = 1_800, peakSpinDps = 5_000)
        val f3Samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 56, peakSpeedCms = 2_300, peakSpinDps = 7_500)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble, repo = repo) { vm, _, _, csv ->
            vm.connectToDevice(ble.deviceAddress)

            for ((fid, s) in listOf(1 to f1Samples, 2 to f2Samples, 3 to f3Samples)) {
                ble.emitStatus(DiscState.IN_FLIGHT, flightId = fid, sampleCount = s.size.toLong())
                ble.stageFlight(flightId = fid, sampleRateHz = 100, samples = s)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = fid, sampleCount = s.size.toLong())
                advanceUntilIdle()
            }

            // History sorted newest first: #3, #2, #1
            assertEquals(listOf(3, 2, 1), vm.uiState.value.flights.map { it.flightId })
            val id2 = vm.uiState.value.flights[1].id
            val id3 = vm.uiState.value.flights[0].id

            // Delete flight #2 without polluting exportStatusMessage
            vm.deleteFlight(id2)
            advanceUntilIdle()
            assertEquals(listOf(3, 1), vm.uiState.value.flights.map { it.flightId })
            assertEquals("Deleted flight", vm.uiState.value.flightActionMessage)
            assertNull(vm.uiState.value.exportStatusMessage)

            // Select flight #3 -> Screen 2 -> export to Downloads & Share Sheet
            vm.selectFlight(id3)
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.selectedFlight?.meta?.flightId)
            vm.exportCsvToDownloadsById(id3)
            advanceUntilIdle()
            assertNull(vm.uiState.value.flightActionMessage)
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, f3Samples)
        }
    }

    @Test
    fun t4_07_uncalibratedDisc_preFlightCalibrateAndZeroYawVel_beforeThrow() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 70, sampleRateHz = 100)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)

            // Disc connects uncalibrated with Mag FAIL
            ble.emitStatus(DiscState.IDLE, flightId = 0, sampleCount = 0L, flagsRaw = 0x00)
            advanceUntilIdle()
            assertEquals(
                "MTU: 247 bytes | Mag: FAIL | Cal: Needed",
                HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus),
            )
            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)

            // User calibrates IMU & zeros yaw/vel before throwing
            vm.calibrateImu()
            vm.zeroYawVel()
            advanceUntilIdle()
            assertEquals(1, ble.calibrateCount)
            assertEquals(1, ble.zeroYawVelCount)

            // Firmware reports Mag OK + Cal OK, then throw begins (controls disabled)
            ble.emitStatus(DiscState.IDLE, flightId = 0, sampleCount = 0L, flagsRaw = StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED)
            advanceUntilIdle()
            assertEquals(
                "MTU: 247 bytes | Mag: OK | Cal: OK",
                HomeFormatters.formatCapabilitiesBannerLine(vm.uiState.value.transferState.mtu, vm.uiState.value.transferState.currentStatus),
            )

            ble.emitStatus(DiscState.IN_FLIGHT, flightId = 9, sampleCount = 20L, flagsRaw = StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.transferState.isStaticControlAllowed)

            ble.stageFlight(flightId = 9, sampleRateHz = 100, samples = samples)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 9, sampleCount = 70L, staticMs = 4_000)
            advanceUntilIdle()

            assertEquals(listOf(9), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_08_psramFullCatch_highSampleCount_fullSync_andAckClearsPsram() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 1_800, sampleRateHz = 100)
        val psramFullFlags = StatusFlags.BIT_PSRAM_FULL or StatusFlags.BIT_MAG_OK or StatusFlags.BIT_CALIBRATED
        ble.stageFlight(flightId = 10, sampleRateHz = 100, samples = samples, flagsRaw = psramFullFlags)
        ble.autoRespondToCommands = true

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.STATIC_WAIT, flightId = 10, sampleCount = 1_800L, staticMs = 3_000, flagsRaw = psramFullFlags)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)

            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 10, sampleCount = 1_800L, staticMs = 4_000, flagsRaw = psramFullFlags)
            advanceUntilIdle()

            // Full sync + ACK frees PSRAM on ESP32 (psramFull becomes false, state IDLE)
            assertEquals(listOf(10), ble.ackedFlightIds())
            assertEquals(DiscState.IDLE, vm.uiState.value.transferState.currentStatus?.state)
            assertFalse(vm.uiState.value.transferState.currentStatus!!.flags.psramFull)
            assertEquals("57.6 KB", HomeFormatters.formatPayloadDecimalKb(1_800L))

            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(1_800, saved.samples.size)
            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }

    @Test
    fun t4_09_interruptedPartialFlight_replacedByNewerFlightId_noStaleSampleMixing() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val oldSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 140, peakSpeedCms = 800, peakSpinDps = 1_500)
        val newSamples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 180, peakSpeedCms = 2_450, peakSpinDps = 8_100)

        ble.stageFlight(flightId = 12, sampleRateHz = 100, samples = oldSamples)
        ble.autoRespondToCommands = true
        ble.disconnectAfterSamplesInCurrentStream = 42

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 12, sampleCount = 140L)
            advanceUntilIdle()
            assertEquals(42, vm.uiState.value.transferState.partialBufferedCount)

            // Player throws again out of range -> ESP32 discards 12 and logs new flight 13
            ble.stageFlight(flightId = 13, sampleRateHz = 100, samples = newSamples)
            vm.connectToDevice(ble.deviceAddress)
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 13, sampleCount = 180L)
            advanceUntilIdle()

            assertEquals(listOf(0L, 0L), ble.startTransferIndices())
            assertEquals(listOf(13), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            assertEquals(13, saved.meta.flightId)
            assertEquals(newSamples.map { it.toExpectedTelemetrySample() }, saved.samples)
            assertTrue(abs(saved.meta.summary.peakSpeedMps - 24.50) < 0.05)

            vm.exportCsvToDownloads(saved)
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
                rollCdeg = (i * 25).toShort(),
                pitchCdeg = (-i * 15).toShort(),
                yawCdeg = (i * 90).toShort(),
                speedCms = 300 + i * 10,
                magSpinDps = (400 + i * 20).toShort(),
                gyroSpinDps = (405 + i * 20).toShort(),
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

            val times = TelemetryChartMath.computeElapsedTimesSec(saved.samples, sampleRateHz = 0)
            assertEquals(0.0, times.first(), 1e-6)
            assertEquals(9.75, times.last(), 1e-6)
            for (tab in TelemetryPlotTab.entries) {
                val series = TelemetryChartMath.buildSeriesForTab(tab, saved.samples)
                assertEquals(40, series[0].values.size)
            }

            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, diagWire)
        }
    }

    @Test
    fun t4_11_localeFrance_fullPhoneToCsvExportPipeline() = runTest(mainDispatcherRule.dispatcher) {
        withDefaultLocale(Locale.FRANCE) {
            val ble = SimulatedEsp32Transport()
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(
                count = 70,
                sampleRateHz = 100,
                peakSpeedCms = 2_140,
                peakSpinDps = 7_920,
            )
            ble.stageFlight(flightId = 15, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true

            withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, _, csv ->
                vm.connectToDevice(ble.deviceAddress)
                ble.emitStatus(DiscState.IN_FLIGHT, flightId = 15, sampleCount = 30L)
                ble.emitStatus(DiscState.STATIC_WAIT, flightId = 15, sampleCount = 70L, staticMs = 4_000)
                ble.emitStatus(DiscState.TRANSFER_READY, flightId = 15, sampleCount = 70L, staticMs = 4_000)
                advanceUntilIdle()

                val meta = vm.uiState.value.flights.single()
                vm.selectFlight(meta.id)
                advanceUntilIdle()
                val loaded = vm.uiState.value.selectedFlight!!

                // UI summary formatting remains dot-decimal
                assertEquals(
                    "21.4 m/s (77.0 km/h)",
                    FlightDetailFormatter.formatPeakSpeed(loaded.meta.summary.peakSpeedMps, loaded.meta.summary.peakSpeedKmh),
                )

                // Both Downloads and Share Sheet exports produce valid US dot-decimal 15-col CSV
                vm.exportCsvToDownloadsById(loaded.meta.id)
                advanceUntilIdle()
                vm.shareCsvById(loaded.meta.id)
                advanceUntilIdle()

                for (exported in listOf(csv.downloadsExports.single().csvContent, csv.shareExports.single().csvContent)) {
                    verifyCsvMatchesWireSamples(exported, samples)
                    val dataRows = exported.trimEnd('\n').split('\n').drop(1)
                    for (row in dataRows) {
                        val cols = row.split(',')
                        assertEquals(15, cols.size)
                        cols.forEach { it.toDouble() } // Fails if French comma decimal ever leaked
                    }
                }
            }
        }
    }

    @Test
    fun t4_12_autoSyncOff_manualSync_pause_andResume_throughMainViewModel() = runTest(mainDispatcherRule.dispatcher) {
        val ble = SimulatedEsp32Transport()
        val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(count = 105, sampleRateHz = 100)

        withMainViewModel(mainDispatcherRule, tempFolder, ble = ble) { vm, _, repo, csv ->
            vm.connectToDevice(ble.deviceAddress)
            vm.setAutoSync(false)
            advanceUntilIdle()

            // Disc reaches TRANSFER_READY with Auto-Sync OFF -> waits for manual user tap
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 16, sampleCount = 105L)
            advanceUntilIdle()
            assertTrue(ble.startTransferIndices().isEmpty())
            assertTrue(vm.uiState.value.transferState.isManualSyncAllowed)

            // User taps [ Sync Flight Now ]
            vm.syncNow()
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            // Receive 56 samples, then user pauses transfer
            ble.emitWireDataChunk(flightId = 16, firstIdx = 0L, samples = samples.subList(0, 56))
            advanceUntilIdle()
            vm.pauseTransfer()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.transferState.autoSyncEnabled)
            assertTrue(ble.decodedCommands.any { it is DecodedControlPayload.PauseTransfer })
            assertEquals(56, vm.uiState.value.transferState.partialBufferedCount)

            // ESP32 returns to TRANSFER_READY -> remains paused because autoSync is OFF
            ble.emitStatus(DiscState.TRANSFER_READY, flightId = 16, sampleCount = 105L)
            advanceUntilIdle()
            assertEquals(listOf(0L), ble.startTransferIndices())

            // User taps [ Sync Flight Now ] again -> resumes from index 56 and completes
            ble.stageFlight(flightId = 16, sampleRateHz = 100, samples = samples)
            ble.autoRespondToCommands = true
            vm.syncNow()
            advanceUntilIdle()

            assertEquals(listOf(0L, 56L), ble.startTransferIndices())
            assertEquals(listOf(16), ble.ackedFlightIds())
            val saved = repo.loadFlight(vm.uiState.value.flights.single().id).getOrThrow()
            vm.exportCsvToDownloads(saved)
            advanceUntilIdle()
            verifyCsvMatchesWireSamples(csv.downloadsExports.single().csvContent, samples)
        }
    }
}
