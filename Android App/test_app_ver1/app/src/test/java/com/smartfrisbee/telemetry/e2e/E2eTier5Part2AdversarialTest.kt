package com.smartfrisbee.telemetry.e2e

import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.charts.ChartSeriesSpec
import com.smartfrisbee.telemetry.ui.charts.PlotViewport
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartMath
import com.smartfrisbee.telemetry.ui.charts.TimeDomain
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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

@OptIn(ExperimentalCoroutinesApi::class)
class E2eTier5Part2AdversarialTest {

    @get:Rule
    val mainDispatcherRule = E2eMainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeSample(
        ts: Long = 0L,
        speedMps: Double = 0.0,
        magSpinDps: Double = 0.0,
        gyroSpinDps: Double = 0.0,
        flags: Int = 0,
    ) = TelemetrySample(
        timestampMs = ts,
        rollDeg = 0.0,
        pitchDeg = 0.0,
        yawDeg = 0.0,
        aLinXMps2 = 0.0,
        aLinYMps2 = 0.0,
        aLinZMps2 = 0.0,
        velXMps = 0.0,
        velYMps = 0.0,
        velZMps = 0.0,
        speedMps = speedMps,
        magSpinDps = magSpinDps,
        gyroSpinDps = gyroSpinDps,
        flags = flags,
    )

    @Test
    fun t5_p2_01_decimateMinMax_allNanBuckets_tinyBuckets_and_mismatchedArrays() {
        val t9 = DoubleArray(9) { it * 0.1 }
        val allNan = DoubleArray(9) { Double.NaN }
        assertTrue(TelemetryChartMath.decimateMinMax(t9, allNan, 0..8, maxBuckets = 3).isEmpty())

        val mixedNan = doubleArrayOf(1.0, 2.0, 3.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NaN, 10.0, 4.0, 7.0)
        val decMixed = TelemetryChartMath.decimateMinMax(t9, mixedNan, 0..8, maxBuckets = 3)
        assertEquals(listOf(0, 2, 6, 7), decMixed.map { it.sampleIndex })
        assertEquals(listOf(1.0, 3.0, 10.0, 4.0), decMixed.map { it.yValue })
        assertTrue(decMixed[2].sampleIndex < decMixed[3].sampleIndex)

        val t100 = DoubleArray(100) { it * 0.01 }
        val v100 = DoubleArray(100) { 5.0 }.apply {
            this[17] = 99.0
            this[82] = -12.0
        }
        val singleBucket = TelemetryChartMath.decimateMinMax(t100, v100, 0..99, maxBuckets = 1)
        assertEquals(listOf(17, 82), singleBucket.map { it.sampleIndex })
        assertEquals(listOf(99.0, -12.0), singleBucket.map { it.yValue })

        assertTrue(TelemetryChartMath.decimateMinMax(t9, mixedNan, 0..8, maxBuckets = -5).isEmpty())

        val shortTimes = DoubleArray(4) { it * 0.1 }
        val longVals = DoubleArray(10) { it.toDouble() }
        val capped = TelemetryChartMath.decimateMinMax(shortTimes, longVals, 0..9, maxBuckets = 10)
        assertEquals(listOf(0, 1, 2, 3), capped.map { it.sampleIndex })
    }

    @Test
    fun t5_p2_02_visibleIndexRange_nonMonotonicZeroRate_swappedBounds_and_noMargin() {
        val nonMonoSamples = listOf(makeSample(1000L), makeSample(1500L), makeSample(500L), makeSample(1200L))
        val times = TelemetryChartMath.computeElapsedTimesSec(nonMonoSamples, sampleRateHz = 0)
        assertEquals(listOf(0.0, 0.5, 0.0, 0.2), times.toList())
        assertEquals(0..3, TelemetryChartMath.visibleIndexRange(times, 0.1, 0.3, includeNeighborMargin = false))

        val mono = doubleArrayOf(0.0, 1.0, 2.0, 3.0)
        assertEquals(1..2, TelemetryChartMath.visibleIndexRange(mono, 2.0, 1.0, includeNeighborMargin = false))
        assertEquals(0..3, TelemetryChartMath.visibleIndexRange(mono, 2.0, 1.0, includeNeighborMargin = true))

        val dupTimes = doubleArrayOf(0.0, 1.0, 1.0, 1.0, 2.0)
        assertEquals(1..3, TelemetryChartMath.visibleIndexRange(dupTimes, 1.0, 1.0, includeNeighborMargin = false))
    }

    @Test
    fun t5_p2_03_findNearestSampleIndex_nonMonotonicFinite_duplicates_and_midpointTie() {
        val nonMono = doubleArrayOf(0.5, 0.1, 0.9, 0.3)
        assertEquals(1, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.12))
        assertEquals(2, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.85))
        assertEquals(3, TelemetryChartMath.findNearestSampleIndex(nonMono, 0.28))
        assertEquals(1, TelemetryChartMath.findNearestSampleIndex(nonMono, -10.0))
        assertEquals(2, TelemetryChartMath.findNearestSampleIndex(nonMono, 10.0))

        val dups = doubleArrayOf(0.0, 1.0, 1.0, 1.0, 2.0)
        val dupIdx = TelemetryChartMath.findNearestSampleIndex(dups, 1.0)!!
        assertEquals(1.0, dups[dupIdx], 1e-9)

        assertEquals(0, TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(0.0, 1.0), 0.5))

        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.POSITIVE_INFINITY))
        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.NEGATIVE_INFINITY))
        assertNull(TelemetryChartMath.findNearestSampleIndex(dups, Double.NaN))
    }

    @Test
    fun t5_p2_04_handoverAndStaticIntervals_thresholds_and_explicitPrecedence() {
        val times = DoubleArray(6) { it * 0.1 }

        val boundaryHandover = listOf(
            makeSample(0, magSpinDps = 3499.99, gyroSpinDps = -3499.99),
            makeSample(100, magSpinDps = 3500.0, gyroSpinDps = 0.0),
            makeSample(200, magSpinDps = 0.0, gyroSpinDps = -3500.0),
            makeSample(300, magSpinDps = 100.0, gyroSpinDps = 100.0),
            makeSample(400, magSpinDps = -3500.0, gyroSpinDps = -3500.0),
            makeSample(500, magSpinDps = 0.0, gyroSpinDps = 0.0),
        )
        val handover = TelemetryChartMath.detectHandoverIntervalsWithFallback(boundaryHandover, times)
        assertEquals(2, handover.size)
        assertEquals(1..2, handover[0].startIdx..handover[0].endIdx)
        assertEquals(4..4, handover[1].startIdx..handover[1].endIdx)

        val altFlag = listOf(
            makeSample(0, magSpinDps = 5000.0, gyroSpinDps = 5000.0, flags = 0),
            makeSample(100, magSpinDps = 100.0, gyroSpinDps = 100.0, flags = 0x0040),
        )
        val altOnly = TelemetryChartMath.detectHandoverIntervalsWithFallback(altFlag, doubleArrayOf(0.0, 0.1))
        assertEquals(1, altOnly.size)
        assertEquals(1..1, altOnly[0].startIdx..altOnly[0].endIdx)

        val explicitZupt = listOf(
            makeSample(0, speedMps = 12.0, gyroSpinDps = 1000.0, flags = SampleFlags.BIT_ZUPT),
            makeSample(100, speedMps = 0.0, gyroSpinDps = 0.0, flags = 0),
        )
        val zuptRes = TelemetryChartMath.detectStaticIntervals(explicitZupt, doubleArrayOf(0.0, 0.1))
        assertEquals(1, zuptRes.size)
        assertEquals(0..0, zuptRes[0].startIdx..zuptRes[0].endIdx)

        val noMotionBoundary = listOf(
            makeSample(0, speedMps = 0.49, gyroSpinDps = 59.9),
            makeSample(100, speedMps = 0.0, gyroSpinDps = 0.0),
        )
        assertTrue(TelemetryChartMath.detectStaticIntervals(noMotionBoundary, doubleArrayOf(0.0, 0.1)).isEmpty())

        val motionBoundary = listOf(
            makeSample(0, speedMps = 0.5, gyroSpinDps = 0.0),
            makeSample(100, speedMps = 0.24, gyroSpinDps = 29.9, magSpinDps = -29.9),
            makeSample(200, speedMps = 0.25, gyroSpinDps = 0.0, magSpinDps = 0.0),
            makeSample(300, speedMps = 0.0, gyroSpinDps = -30.0, magSpinDps = 0.0),
        )
        val staticRes = TelemetryChartMath.detectStaticIntervals(motionBoundary, doubleArrayOf(0.0, 0.1, 0.2, 0.3))
        assertEquals(1, staticRes.size)
        assertEquals(1..1, staticRes[0].startIdx..staticRes[0].endIdx)
    }

    @Test
    fun t5_p2_05_computeYAxisRange_emptyReversedOobNegativeFlatAndTickClamp() {
        val emptyY = TelemetryChartMath.computeYAxisRange(emptyList(), 0..5, tickCount = 1)
        assertEquals(-1.0, emptyY.min, 1e-9)
        assertEquals(1.0, emptyY.max, 1e-9)
        assertEquals(listOf(-1.0, 1.0), emptyY.ticks)

        val spec = ChartSeriesSpec("s", "S", "u", 0L, doubleArrayOf(-100.0, -100.0, -100.0))
        val reversedY = TelemetryChartMath.computeYAxisRange(listOf(spec), 2..0)
        assertEquals(-1.0, reversedY.min, 1e-9)
        assertEquals(1.0, reversedY.max, 1e-9)

        val oobY = TelemetryChartMath.computeYAxisRange(listOf(spec), 10..20)
        assertEquals(-1.0, oobY.min, 1e-9)
        assertEquals(1.0, oobY.max, 1e-9)

        val negFlatY = TelemetryChartMath.computeYAxisRange(listOf(spec), 0..2, tickCount = 3)
        assertEquals(-110.0, negFlatY.min, 1e-9)
        assertEquals(-90.0, negFlatY.max, 1e-9)
        assertEquals(listOf(-110.0, -100.0, -90.0), negFlatY.ticks)
    }

    @Test
    fun t5_p2_06_pinchAndPan_degenerateGuards_outOfBoundsFocus_and_nonFinite() {
        val domain = TimeDomain(0.0, 10.0, 10.0, isSinglePoint = false)
        val full = TelemetryChartMath.fullViewport(domain)

        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 1f, currSpan = 50f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 50f, currSpan = 1f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, 120f, prevSpan = 50f, currSpan = 100f, 0f, 0f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, Float.NaN, 120f, prevSpan = 50f, currSpan = 100f, 0f, 500f))
        assertEquals(full, TelemetryChartMath.pinchAndPanViewport(full, 100f, Float.POSITIVE_INFINITY, prevSpan = 50f, currSpan = 100f, 0f, 500f))

        val leftFocus = TelemetryChartMath.pinchAndPanViewport(full, -50f, -50f, 100f, 200f, plotLeftPx = 50f, plotWidthPx = 500f)
        assertEquals(0.0, leftFocus.startSec, 1e-6)
        assertEquals(5.0, leftFocus.endSec, 1e-6)

        val rightFocus = TelemetryChartMath.pinchAndPanViewport(full, 900f, 900f, 100f, 200f, plotLeftPx = 50f, plotWidthPx = 500f)
        assertEquals(5.0, rightFocus.startSec, 1e-6)
        assertEquals(10.0, rightFocus.endSec, 1e-6)

        assertEquals(full, TelemetryChartMath.zoomViewport(full, Double.POSITIVE_INFINITY, 0.5))
        assertEquals(full, TelemetryChartMath.panViewport(full, Double.NaN))
        assertEquals(full, TelemetryChartMath.panViewport(full, Double.NEGATIVE_INFINITY))
        val nanFocusZoom = TelemetryChartMath.zoomViewport(full, 2.0, Double.NaN)
        assertEquals(2.5, nanFocusZoom.startSec, 1e-9)
        assertEquals(7.5, nanFocusZoom.endSec, 1e-9)
    }

    @Test
    fun t5_p2_07_mapTimeValueAndTicks_degenerateAndOutOfRangePixels() {
        val vp = PlotViewport(2.0, 6.0, 0.0, 10.0)
        assertEquals(2.0, TelemetryChartMath.mapXToTime(0f, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-9)
        assertEquals(6.0, TelemetryChartMath.mapXToTime(1000f, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-9)
        assertEquals(250f, TelemetryChartMath.mapTimeToX(4.0, vp, plotLeftPx = 50f, plotWidthPx = 400f), 1e-5f)

        val yRange = TelemetryChartMath.computeYAxisRange(
            listOf(ChartSeriesSpec("s", "S", "", 0L, doubleArrayOf(0.0, 10.0))),
            0..1,
        )
        assertEquals(listOf(2.0, 6.0), TelemetryChartMath.computeTimeTicks(vp, tickCount = 1))
        assertTrue(TelemetryChartMath.mapValueToY(yRange.min, yRange, 10f, 200f) in 209.9f..210.1f)
        assertTrue(TelemetryChartMath.mapValueToY(yRange.max, yRange, 10f, 200f) in 9.9f..10.1f)
    }

    @Test
    fun t5_p2_08_formatters_nonLatinDigitLocale_and_allBannerCombinations() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("1,240", HomeFormatters.formatSampleCount(1240))
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("12.4 s", HomeFormatters.formatDurationSec(12.4))
            assertEquals("Flight #04 (12.4 s)", FlightDetailFormatter.formatTopBarTitle(4, 12.4))
            assertEquals("12.4 s  •  1,240 samples @ 100 Hz", FlightDetailFormatter.formatDurationAndSamples(12.4, 1240, 100))
            assertEquals("-0.50 s", FlightDetailFormatter.formatScrubTimestamp(-0.5))
        } finally {
            Locale.setDefault(original)
        }

        assertEquals("Device: Scanning...  (RSSI --)", HomeFormatters.formatDeviceBannerLine(BleConnectionState.Scanning, null))
        assertEquals("BLE: Scanning", HomeFormatters.formatBlePillText(BleConnectionState.Scanning, null))
        assertEquals("BLE: Disconnected", HomeFormatters.formatBlePillText(BleConnectionState.Disconnected, -60))
        assertEquals("BLE: Connecting", HomeFormatters.formatBlePillText(BleConnectionState.Connecting("Disc"), -60))
        assertEquals("BLE: Connected (-55)", HomeFormatters.formatBlePillText(BleConnectionState.Connected("Disc", "AA"), -55))

        val zeroRateMeta = SavedFlightMeta(
            id = "f1",
            flightId = 1,
            savedAtEpochMs = 1_700_000_000_000L,
            sampleCount = 50,
            sampleRateHz = 0,
            durationSec = 2.5,
            summary = FlightSummary(1, 50, 0, 2.5, 10.0, 36.0, 600.0, 3600.0, 10.0, 5.0),
        )
        assertEquals("2.5 s  •  50 samples", HomeFormatters.formatSavedFlightMetaLine(zeroRateMeta))
    }

    @Test
    fun t5_p2_09_blePermissionHelper_exactSdkBoundaries_26_to_36() {
        for (api in listOf(26, 28, 29, 30)) {
            assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), BlePermissionHelper.requiredPermissions(api))
            assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), BlePermissionHelper.scanPermissions(api))
            assertTrue(BlePermissionHelper.connectPermissions(api).isEmpty())
        }
        for (api in listOf(31, 33, 34, 35, 36)) {
            assertEquals(
                listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
                BlePermissionHelper.requiredPermissions(api),
            )
            assertEquals(listOf("android.permission.BLUETOOTH_SCAN"), BlePermissionHelper.scanPermissions(api))
            assertEquals(listOf("android.permission.BLUETOOTH_CONNECT"), BlePermissionHelper.connectPermissions(api))
        }
    }

    @Test
    fun t5_p2_10_manifestAndFilePathsXmlContractsMatchAndroidCsvExporterDirectories() {
        val filePathsXml = AppManifestInspector.filePathsXml()
        val cachePaths = AppManifestInspector.parseXmlElements(filePathsXml, "cache-path")
        val filesPaths = AppManifestInspector.parseXmlElements(filePathsXml, "files-path")
        val extFilesPaths = AppManifestInspector.parseXmlElements(filePathsXml, "external-files-path")

        assertTrue(cachePaths.any { it.getAttribute("path") == "exports/" && it.getAttribute("name") == "exports_cache" })
        assertTrue(filesPaths.any { it.getAttribute("path") == "exports/" && it.getAttribute("name") == "exports_files" })
        assertTrue(extFilesPaths.any { it.getAttribute("path") == "Download/" && it.getAttribute("name") == "exports_external_downloads" })

        val manifest = AppManifestInspector.manifestXml()
        val providers = AppManifestInspector.parseXmlElements(manifest, "provider")
        assertEquals(1, providers.size)
        val fp = providers.single()
        assertEquals("androidx.core.content.FileProvider", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "name"))
        assertEquals("\${applicationId}.fileprovider", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "authorities"))
        assertEquals("false", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "exported"))
        assertEquals("true", fp.getAttributeNS("http://schemas.android.com/apk/res/android", "grantUriPermissions"))
    }

    @Test
    fun t5_p2_11_viewModel_clearSelectedFlightCancelsInFlightLoadWithoutOverwriting() =
        runTest(mainDispatcherRule.dispatcher) {
            val delegate = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(4).map { it.toExpectedTelemetrySample() }
            val meta = delegate.saveFlight(3, 100, samples).getOrThrow()

            val loadGate = CompletableDeferred<Unit>()
            val gatedRepo = object : FlightRepository by delegate {
                override suspend fun loadFlight(id: String): Result<SavedFlight> {
                    loadGate.await()
                    return delegate.loadFlight(id)
                }
            }

            withMainViewModel(mainDispatcherRule, tempFolder, repo = gatedRepo) { vm, _, _, _ ->
                vm.selectFlight(meta.id)
                runCurrent()
                assertTrue(vm.uiState.value.isSelectedFlightLoading)

                vm.clearSelectedFlight()
                loadGate.complete(Unit)
                advanceUntilIdle()

                assertNull(vm.uiState.value.selectedFlight)
                assertFalse(vm.uiState.value.isSelectedFlightLoading)
                assertNull(vm.uiState.value.selectedFlightError)
            }
        }

    // --- Regression tests for the 9 verified Part 2 bugs ---

    @Test
    fun bug_decimateMinMax_disjointIndexRange_mustReturnEmpty() {
        val t = doubleArrayOf(0.0, 0.1, 0.2)
        val v = doubleArrayOf(1.0, 2.0, 3.0)
        assertTrue(TelemetryChartMath.decimateMinMax(t, v, 10..20, maxBuckets = 10).isEmpty())
    }

    @Test
    fun bug_decimateMinMax_hugeMaxBuckets_mustNotOverflowArrayListCapacity() {
        val t = doubleArrayOf(0.0, 0.1, 0.2)
        val v = doubleArrayOf(1.0, 2.0, 3.0)
        val res = TelemetryChartMath.decimateMinMax(t, v, 0..2, maxBuckets = Int.MAX_VALUE)
        assertEquals(3, res.size)
    }

    @Test
    fun bug_findNearestSampleIndex_allNonFinite_mustReturnNull() {
        assertNull(TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(Double.NaN, Double.NaN), 1.0))
    }

    @Test
    fun bug_computeYAxisRange_hugeFiniteValues_mustProduceFiniteTicks() {
        val huge = listOf(ChartSeriesSpec("h", "Huge", "", 0L, doubleArrayOf(-1e308, 1e308)))
        val range = TelemetryChartMath.computeYAxisRange(huge, 0..1)
        assertTrue("min/max/ticks must be finite: $range", range.ticks.all { it.isFinite() })
    }

    @Test
    fun bug_zoomViewport_shortFlightBelow100ms_mustAllowZoom() {
        val samples = List(5) { i ->
            TelemetrySample(
                timestampMs = i * 10L,
                rollDeg = 0.0, pitchDeg = 0.0, yawDeg = 0.0,
                aLinXMps2 = 0.0, aLinYMps2 = 0.0, aLinZMps2 = 0.0,
                velXMps = 0.0, velYMps = 0.0, velZMps = 0.0, speedMps = 0.0,
                magSpinDps = 0.0, gyroSpinDps = 0.0,
            )
        }
        val vp = TelemetryChartMath.fullViewport(
            TelemetryChartMath.computeTimeDomain(TelemetryChartMath.computeElapsedTimesSec(samples, 100))
        )
        val zoomed = TelemetryChartMath.zoomViewport(vp, zoomScaleFactor = 2.0, focusFraction = 0.5)
        assertTrue("0.04s flight should be zoomable", zoomed.isZoomed)
    }

    @Test
    fun bug_homeFormatters_nanThroughputMustFormatZero() {
        val nanProg = TransferProgress(1, 5, 10, 1000L, Double.NaN)
        assertEquals("5 / 10 samples  •  1.0 s  •  0.0 KB/s", HomeFormatters.formatTransferProgressLine(nanProg))
    }

    @Test
    fun bug_homeFormatters_negativePeakSpinUsesMagnitude() {
        assertEquals("1,320 RPM (7,920 deg/s)", HomeFormatters.formatPeakSpin(-1320.0, -7920.0))
    }

    @Test
    fun bug_viewModel_deleteFlightClearsStaleExportErrorForFlightsScreenBanner() =
        runTest(mainDispatcherRule.dispatcher) {
            val repo = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
            val m1 = repo.saveFlight(1, 100, samples).getOrThrow()
            val m2 = repo.saveFlight(2, 100, samples).getOrThrow()

            withMainViewModel(mainDispatcherRule, tempFolder, repo = repo) { vm, _, _, csv ->
                csv.nextShareError = IOException("Disk full")
                vm.shareCsvById(m1.id)
                advanceUntilIdle()

                vm.deleteFlight(m2.id)
                advanceUntilIdle()
                val flightsBannerError = vm.uiState.value.flightActionError ?: vm.uiState.value.exportError
                assertNull("Deleted flight feedback should not be masked by stale exportError", flightsBannerError)
            }
        }

    @Test
    fun bug_viewModel_concurrentExportsMustPreserveIsExportingUntilAllFinish() =
        runTest(mainDispatcherRule.dispatcher) {
            val repo = mainDispatcherRule.createRepository(tempFolder)
            val samples = SimulatedEsp32Transport.buildTrajectoryWireSamples(3).map { it.toExpectedTelemetrySample() }
            val m1 = repo.saveFlight(1, 100, samples).getOrThrow()
            val m2 = repo.saveFlight(2, 100, samples).getOrThrow()

            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()
            val gatedExport = object : CsvExportPort {
                override suspend fun exportToDownloads(flight: SavedFlight) =
                    Result.success(CsvExportResult("f.csv", "Downloads"))

                override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> {
                    if (flight.meta.id == m1.id) gate1.await() else gate2.await()
                    return Result.success(CsvExportResult("f_${flight.meta.flightId}.csv", "Share Sheet"))
                }
            }
            val store = androidx.lifecycle.ViewModelStore()
            val vm = androidx.lifecycle.ViewModelProvider(
                store,
                MainViewModel.Factory(SimulatedEsp32Transport(), repo, gatedExport),
            )[MainViewModel::class.java]
            try {
                advanceUntilIdle()

                vm.shareCsvById(m1.id)
                runCurrent()
                vm.shareCsvById(m2.id)
                runCurrent()
                gate1.complete(Unit)
                runCurrent()
                assertTrue("Second export m2 is still in-flight so isExporting must remain true", vm.uiState.value.isExporting)
                gate2.complete(Unit)
                advanceUntilIdle()
                assertFalse(vm.uiState.value.isExporting)
            } finally {
                store.clear()
                advanceUntilIdle()
            }
        }
}
