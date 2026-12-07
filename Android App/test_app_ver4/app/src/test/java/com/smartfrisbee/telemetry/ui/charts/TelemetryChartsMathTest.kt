package com.smartfrisbee.telemetry.ui.charts

import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.PreReleaseSpatialMetrics
import com.smartfrisbee.telemetry.analysis.ProcessedSample
import com.smartfrisbee.telemetry.analysis.QualityTier
import com.smartfrisbee.telemetry.analysis.ThrowPhase
import com.smartfrisbee.telemetry.analysis.ThrowQualityBreakdown
import com.smartfrisbee.telemetry.ui.screens.FlightDetailFormatter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class TelemetryChartsMathTest {

    private var savedLocale: Locale? = null

    @Before
    fun saveLocale() {
        savedLocale = Locale.getDefault()
    }

    @After
    fun restoreLocale() {
        savedLocale?.let { Locale.setDefault(it) }
    }

    private fun makeProcessedSample(
        sampleIndex: Int,
        timeSec: Double,
        accelMagMps2: Double = 9.80665,
        accelMagG: Double = 1.0,
        aLinXMps2: Double = 0.0,
        aLinYMps2: Double = 0.0,
        aLinZMps2: Double = 0.0,
        speedMps: Double = 0.0,
        rollDeg: Double = 0.0,
        pitchDeg: Double = 0.0,
        yawDeg: Double = 0.0,
        gyroRpm: Double = 0.0,
        magRpm: Double = 0.0,
        throwIndex: Int = -1,
        phase: ThrowPhase = ThrowPhase.IDLE,
    ) = ProcessedSample(
        sampleIndex = sampleIndex,
        timestampMs = (timeSec * 1000.0).toLong(),
        timeSec = timeSec,
        accelMagMps2 = accelMagMps2,
        accelMagG = accelMagG,
        aLinXMps2 = aLinXMps2,
        aLinYMps2 = aLinYMps2,
        aLinZMps2 = aLinZMps2,
        speedMps = speedMps,
        rollDeg = rollDeg,
        pitchDeg = pitchDeg,
        yawDeg = yawDeg,
        gyroRpm = gyroRpm,
        signedGyroRpm = gyroRpm,
        magRpm = magRpm,
        throwIndex = throwIndex,
        phase = phase,
    )

    private fun makeDetectedThrow(
        throwIndex: Int,
        windUpStartTimeSec: Double,
        releaseTimeSec: Double,
        landingTimeSec: Double,
    ) = DetectedThrow(
        throwIndex = throwIndex,
        windUpStartIndex = 0,
        releasePeakIndex = 200,
        releaseIndex = 300,
        landingIndex = 600,
        windUpStartTimeSec = windUpStartTimeSec,
        releaseTimeSec = releaseTimeSec,
        landingTimeSec = landingTimeSec,
        flightDurationSec = landingTimeSec - releaseTimeSec,
        avgFlightSpeedMps = 16.0,
        peakFlightSpeedMps = 22.0,
        avgMagRpm = 620.0,
        peakMagRpm = 700.0,
        avgGyroRpm = 615.0,
        peakGyroRpm = 695.0,
        peakAccelG = 11.5,
        quality = ThrowQualityBreakdown(
            overallScore = 88,
            tier = QualityTier.EXCELLENT,
            stabilityScore = 90,
            spinScore = 86,
            speedScore = 88,
            smoothnessScore = 87,
            wobbleRmsDeg = 2.0,
            releaseSpinRpm = 680.0,
            releaseSpeedMps = 20.0,
            normalizedJerk = 1.5,
        ),
        spatialMetrics = PreReleaseSpatialMetrics(
            windowDurationSec = 1.0,
            isWindowTruncated = false,
            pathLengthM = 1.4,
            netForwardM = 1.1,
            netLateralM = 0.3,
            verticalLiftM = 0.15,
            releaseHeightDeltaM = 0.12,
            releaseBankAngleDeg = 1.5,
            releaseNoseAngleDeg = -2.0,
            releaseUpDot = 0.99,
            releaseSpinDps = -4080.0,
        ),
        preReleasePath = emptyList(),
        diagnostics = emptyList(),
    )

    @Test
    fun extractTimesSecAndTimeDomain_handleEmptySingleAndMultiSample() {
        assertEquals(0, TelemetryChartMath.extractTimesSec(emptyList()).size)

        val empty = TelemetryChartMath.computeTimeDomain(DoubleArray(0))
        assertEquals(0.0, empty.actualDurationSec, 1e-9)
        assertFalse(empty.isSinglePoint)

        val single = TelemetryChartMath.computeTimeDomain(doubleArrayOf(2.0))
        assertTrue(single.isSinglePoint)
        assertEquals(1.5, single.minSec, 1e-9)
        assertEquals(2.5, single.maxSec, 1e-9)

        val samples = List(4) { i -> makeProcessedSample(sampleIndex = i, timeSec = i * 4.0) }
        val times = TelemetryChartMath.extractTimesSec(samples)
        val multi = TelemetryChartMath.computeTimeDomain(times)
        assertFalse(multi.isSinglePoint)
        assertEquals(0.0, multi.minSec, 1e-9)
        assertEquals(12.0, multi.maxSec, 1e-9)
        assertEquals(12.0, multi.actualDurationSec, 1e-9)
    }

    @Test
    fun yAxisRange_padsFlatSeriesSingleSampleAndFiltersNonFinite() {
        val zeros = ChartSeriesSpec("s", "Zero", "", 0xFF000000L, DoubleArray(5) { 0.0 })
        val zeroRange = TelemetryChartMath.computeYAxisRange(listOf(zeros), 0..4, tickCount = 5)
        assertEquals(-1.0, zeroRange.min, 1e-9)
        assertEquals(1.0, zeroRange.max, 1e-9)
        assertEquals(5, zeroRange.ticks.size)

        val flat100 = ChartSeriesSpec("s", "Flat", "", 0xFF000000L, doubleArrayOf(100.0, 100.0))
        val flatRange = TelemetryChartMath.computeYAxisRange(listOf(flat100), 0..1)
        assertEquals(90.0, flatRange.min, 1e-9)
        assertEquals(110.0, flatRange.max, 1e-9)

        val dirty = ChartSeriesSpec(
            "s",
            "Dirty",
            "",
            0xFF000000L,
            doubleArrayOf(Double.NaN, -5.0, Double.POSITIVE_INFINITY, 10.0, Double.NEGATIVE_INFINITY),
        )
        val dirtyRange = TelemetryChartMath.computeYAxisRange(listOf(dirty), 0..4)
        assertTrue(dirtyRange.min.isFinite() && dirtyRange.max.isFinite())
        assertTrue(dirtyRange.min < -5.0)
        assertTrue(dirtyRange.max > 10.0)
    }

    @Test
    fun decimateMinMax_preservesExactPeaksAndTroughsAcross1240Samples() {
        val n = 1240
        val times = DoubleArray(n) { it * 0.0033 }
        val values = DoubleArray(n) { 10.0 }
        values[500] = 21.4
        values[501] = -4.2

        val decimated = TelemetryChartMath.decimateMinMax(times, values, 0 until n, maxBuckets = 100)
        assertTrue(decimated.size <= 200)
        for (i in 1 until decimated.size) {
            assertTrue(decimated[i].sampleIndex > decimated[i - 1].sampleIndex)
        }
        assertTrue(decimated.any { it.sampleIndex == 500 && it.yValue == 21.4 })
        assertTrue(decimated.any { it.sampleIndex == 501 && it.yValue == -4.2 })

        val small = TelemetryChartMath.decimateMinMax(times, values, 0..19, maxBuckets = 50)
        assertEquals(20, small.size)
    }

    @Test
    fun buildEventMarkersAndDetectIdleIntervals_labelWindUpReleaseAndCatch() {
        val singleThrow = listOf(makeDetectedThrow(0, windUpStartTimeSec = 0.5, releaseTimeSec = 1.5, landingTimeSec = 3.2))
        val (singleWindUp, singleEvents) = TelemetryChartMath.buildEventMarkers(singleThrow)
        assertEquals(1, singleWindUp.size)
        assertEquals("Wind-Up", singleWindUp[0].label)
        assertEquals(0.5, singleWindUp[0].startSec, 1e-9)
        assertEquals(1.5, singleWindUp[0].endSec, 1e-9)

        assertEquals(2, singleEvents.size)
        assertEquals("Release", singleEvents[0].label)
        assertEquals(ThrowEventKind.RELEASE, singleEvents[0].kind)
        assertEquals("Catch/Landing", singleEvents[1].label)
        assertEquals(ThrowEventKind.LANDING, singleEvents[1].kind)

        val multiThrows = listOf(
            makeDetectedThrow(0, windUpStartTimeSec = 0.5, releaseTimeSec = 1.5, landingTimeSec = 3.0),
            makeDetectedThrow(1, windUpStartTimeSec = 4.0, releaseTimeSec = 5.0, landingTimeSec = 6.5),
        )
        val (multiWindUp, multiEvents) = TelemetryChartMath.buildEventMarkers(multiThrows)
        assertEquals(listOf("Wind-Up #1", "Wind-Up #2"), multiWindUp.map { it.label })
        assertEquals(listOf("Release #1", "Catch #1", "Release #2", "Catch #2"), multiEvents.map { it.label })

        val samples = List(6) { i ->
            val phase = if (i in 0..1 || i == 5) ThrowPhase.IDLE else ThrowPhase.FLIGHT
            makeProcessedSample(sampleIndex = i, timeSec = i * 0.1, phase = phase)
        }
        val times = TelemetryChartMath.extractTimesSec(samples)
        val idle = TelemetryChartMath.detectIdleIntervals(samples, times)
        assertEquals(2, idle.size)
        assertEquals(PhaseInterval(0, 1, 0.0, 0.1), idle[0])
        assertEquals(PhaseInterval(5, 5, 0.5, 0.5), idle[1])
    }

    @Test
    fun buildSeriesForTab_mapsAllThreeFrameworkGraphsCorrectly() {
        val sample = makeProcessedSample(
            sampleIndex = 0,
            timeSec = 1.0,
            accelMagMps2 = 19.6133,
            accelMagG = 2.0,
            aLinXMps2 = 9.80665,
            aLinYMps2 = 0.0,
            aLinZMps2 = 0.0,
            rollDeg = 10.0,
            pitchDeg = -5.0,
            yawDeg = 90.0,
            gyroRpm = 600.0,
            magRpm = 620.0,
        )
        val list = listOf(sample)

        val accelG = TelemetryChartMath.buildSeriesForTab(
            TelemetryPlotTab.ACCELERATION,
            list,
            accelUnit = AccelPlotUnit.G,
            includeAccelComponents = false,
        )
        assertEquals(listOf("Accel Mag"), accelG.map { it.label })
        assertEquals(2.0, accelG[0].values[0], 1e-6)

        val accelWithComponents = TelemetryChartMath.buildSeriesForTab(
            TelemetryPlotTab.ACCELERATION,
            list,
            accelUnit = AccelPlotUnit.MPS2,
            includeAccelComponents = true,
        )
        assertEquals(listOf("Accel Mag", "Lin X", "Lin Y", "Lin Z"), accelWithComponents.map { it.label })
        assertEquals(19.6133, accelWithComponents[0].values[0], 1e-4)
        assertEquals(9.80665, accelWithComponents[1].values[0], 1e-4)

        val rpm = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.RPM, list)
        assertEquals(listOf("Mag RPM", "Gyro RPM"), rpm.map { it.label })
        assertEquals(620.0, rpm[0].values[0], 1e-6)
        assertEquals(600.0, rpm[1].values[0], 1e-6)

        val angle = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ANGLE, list)
        assertEquals(listOf("Pitch", "Yaw", "Roll"), angle.map { it.label })
        assertEquals(-5.0, angle[0].values[0], 1e-6)
        assertEquals(90.0, angle[1].values[0], 1e-6)
        assertEquals(10.0, angle[2].values[0], 1e-6)
    }

    @Test
    fun viewportZoomAndPan_preserveFocusClampBoundsAndRejectInvalidScale() {
        val domain = TimeDomain(0.0, 10.0, 10.0, isSinglePoint = false)
        val full = TelemetryChartMath.fullViewport(domain)

        val zoomed = TelemetryChartMath.zoomViewport(full, zoomScaleFactor = 2.0, focusFraction = 0.25)
        assertEquals(5.0, zoomed.visibleSpanSec, 1e-9)
        val focusAfter = zoomed.startSec + 0.25 * zoomed.visibleSpanSec
        assertEquals(2.5, focusAfter, 1e-9)
        assertTrue(zoomed.isZoomed)

        val zoomedOut = TelemetryChartMath.zoomViewport(zoomed, zoomScaleFactor = 0.1, focusFraction = 0.5)
        assertEquals(0.0, zoomedOut.startSec, 1e-9)
        assertEquals(10.0, zoomedOut.endSec, 1e-9)
        assertFalse(zoomedOut.isZoomed)

        assertEquals(zoomed, TelemetryChartMath.zoomViewport(zoomed, Double.NaN))
        assertEquals(zoomed, TelemetryChartMath.zoomViewport(zoomed, 0.0))
        assertEquals(zoomed, TelemetryChartMath.zoomViewport(zoomed, -2.0))

        val pannedLeft = TelemetryChartMath.panViewport(zoomed, deltaXFraction = -0.2)
        assertTrue(pannedLeft.startSec > zoomed.startSec)
        val clampedEnd = TelemetryChartMath.panViewport(zoomed, deltaXFraction = -10.0)
        assertEquals(10.0, clampedEnd.endSec, 1e-9)
        val clampedStart = TelemetryChartMath.panViewport(zoomed, deltaXFraction = 10.0)
        assertEquals(0.0, clampedStart.startSec, 1e-9)
    }

    @Test
    fun nearestSampleLookup_binarySearchFindsExactAndBoundaryIndices() {
        assertNull(TelemetryChartMath.findNearestSampleIndex(DoubleArray(0), 1.0))
        assertEquals(0, TelemetryChartMath.findNearestSampleIndex(doubleArrayOf(0.0), 5.0))

        val times = DoubleArray(1240) { it * 0.01 }
        assertEquals(0, TelemetryChartMath.findNearestSampleIndex(times, -1.0))
        assertEquals(1239, TelemetryChartMath.findNearestSampleIndex(times, 99.0))
        assertEquals(500, TelemetryChartMath.findNearestSampleIndex(times, 5.002))
        assertEquals(501, TelemetryChartMath.findNearestSampleIndex(times, 5.008))
    }

    @Test
    fun flightDetailFormatter_matchesSpecStringsUnderNonUsDefaultLocale() {
        Locale.setDefault(Locale.FRANCE)
        assertEquals("Flight #04 (12.4 s)", FlightDetailFormatter.formatTopBarTitle(4, 12.4))
        assertEquals("21.4 m/s (77.0 km/h)", FlightDetailFormatter.formatPeakSpeed(21.4, 77.04))
        assertEquals("16.5 m/s (59.4 km/h)", FlightDetailFormatter.formatAvgSpeed(16.5))
        assertEquals("1,320 RPM peak  •  1,100 RPM avg", FlightDetailFormatter.formatPeakAndAvgRpm(1320.0, 1100.0))
        assertEquals("±18.4° / ±9.2°", FlightDetailFormatter.formatMaxRollPitch(18.4, 9.2))
        assertEquals("3,720 samples @ 300 Hz", FlightDetailFormatter.formatSampleMeta(3720, 300))
    }

    @Test
    fun continuousMultiFramePinchAndPan_accumulatesAcrossFramesWithoutReset() {
        val domain = TimeDomain(0.0, 20.0, 20.0, isSinglePoint = false)
        val plotLeftPx = 50f
        val plotWidthPx = 1000f

        var vp = TelemetryChartMath.fullViewport(domain)
        val focusCentroidX = plotLeftPx + 0.4f * plotWidthPx
        var prevSpan = 100f
        for (frame in 1..4) {
            val currSpan = prevSpan * 1.2f
            val next = TelemetryChartMath.pinchAndPanViewport(
                viewport = vp,
                prevCentroidX = focusCentroidX,
                currCentroidX = focusCentroidX,
                prevSpan = prevSpan,
                currSpan = currSpan,
                plotLeftPx = plotLeftPx,
                plotWidthPx = plotWidthPx,
            )
            assertTrue("Frame $frame must continue zooming in", next.visibleSpanSec < vp.visibleSpanSec)
            assertTrue(next.isZoomed)
            val focusTime = next.startSec + 0.4 * next.visibleSpanSec
            assertEquals(8.0, focusTime, 1e-5)
            vp = next
            prevSpan = currSpan
        }
        assertEquals(20.0 / Math.pow(1.2, 4.0), vp.visibleSpanSec, 1e-5)
    }
}
