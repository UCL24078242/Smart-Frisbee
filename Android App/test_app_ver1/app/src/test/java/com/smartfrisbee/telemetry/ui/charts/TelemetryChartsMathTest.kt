package com.smartfrisbee.telemetry.ui.charts

import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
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

    private fun makeSample(
        timestampMs: Long,
        rollDeg: Double = 0.0,
        pitchDeg: Double = 0.0,
        yawDeg: Double = 0.0,
        aLinXMps2: Double = 0.0,
        aLinYMps2: Double = 0.0,
        aLinZMps2: Double = 0.0,
        velXMps: Double = 0.0,
        velYMps: Double = 0.0,
        velZMps: Double = 0.0,
        speedMps: Double = 0.0,
        magSpinDps: Double = 0.0,
        gyroSpinDps: Double = 0.0,
        flags: Int = 0,
    ) = TelemetrySample(
        timestampMs = timestampMs,
        rollDeg = rollDeg,
        pitchDeg = pitchDeg,
        yawDeg = yawDeg,
        aLinXMps2 = aLinXMps2,
        aLinYMps2 = aLinYMps2,
        aLinZMps2 = aLinZMps2,
        velXMps = velXMps,
        velYMps = velYMps,
        velZMps = velZMps,
        speedMps = speedMps,
        magSpinDps = magSpinDps,
        gyroSpinDps = gyroSpinDps,
        flags = flags,
    )

    @Test
    fun elapsedTimeCalculation_handlesEmptySingleMonotonicAndFallbackRate() {
        assertEquals(0, TelemetryChartMath.computeElapsedTimesSec(emptyList(), 100).size)

        val single = TelemetryChartMath.computeElapsedTimesSec(listOf(makeSample(timestampMs = 5000L)), 100)
        assertEquals(1, single.size)
        assertEquals(0.0, single[0], 1e-9)

        val monotonic = List(4) { i -> makeSample(timestampMs = 5000L + i * 10L) }
        val monotonicTimes = TelemetryChartMath.computeElapsedTimesSec(monotonic, 100)
        assertEquals(listOf(0.0, 0.01, 0.02, 0.03), monotonicTimes.toList())

        val identicalTimestamps = List(3) { makeSample(timestampMs = 1000L) }
        val fallbackTimes = TelemetryChartMath.computeElapsedTimesSec(identicalTimestamps, sampleRateHz = 50)
        assertEquals(listOf(0.0, 0.02, 0.04), fallbackTimes.toList())
    }

    @Test
    fun timeDomain_handlesEmptySingleAndMultiSample() {
        val empty = TelemetryChartMath.computeTimeDomain(DoubleArray(0))
        assertEquals(0.0, empty.actualDurationSec, 1e-9)
        assertFalse(empty.isSinglePoint)

        val single = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.0))
        assertTrue(single.isSinglePoint)
        assertEquals(-0.5, single.minSec, 1e-9)
        assertEquals(0.5, single.maxSec, 1e-9)

        val multi = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.0, 4.0, 8.0, 12.39))
        assertFalse(multi.isSinglePoint)
        assertEquals(0.0, multi.minSec, 1e-9)
        assertEquals(12.39, multi.maxSec, 1e-9)
        assertEquals(12.39, multi.actualDurationSec, 1e-9)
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

        val single = ChartSeriesSpec("s", "Single", "", 0xFF000000L, doubleArrayOf(15.0))
        val singleRange = TelemetryChartMath.computeYAxisRange(listOf(single), 0..0)
        assertEquals(13.5, singleRange.min, 1e-9)
        assertEquals(16.5, singleRange.max, 1e-9)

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

        val allInvalid = ChartSeriesSpec(
            "s",
            "Invalid",
            "",
            0xFF000000L,
            doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY),
        )
        val defaultRange = TelemetryChartMath.computeYAxisRange(listOf(allInvalid), 0..1)
        assertEquals(-1.0, defaultRange.min, 1e-9)
        assertEquals(1.0, defaultRange.max, 1e-9)
    }

    @Test
    fun decimateMinMax_preservesExactPeaksAndTroughsAcross1240Samples() {
        val n = 1240
        val times = DoubleArray(n) { it * 0.01 }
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

        // Small series passes through 1:1
        val small = TelemetryChartMath.decimateMinMax(times, values, 0..19, maxBuckets = 50)
        assertEquals(20, small.size)

        // Non-finite samples skipped cleanly
        val withNaN = doubleArrayOf(1.0, Double.NaN, 3.0)
        val cleanPoints = TelemetryChartMath.decimateMinMax(doubleArrayOf(0.0, 0.1, 0.2), withNaN, 0..2, maxBuckets = 10)
        assertEquals(2, cleanPoints.size)
        assertEquals(0, cleanPoints[0].sampleIndex)
        assertEquals(2, cleanPoints[1].sampleIndex)
    }

    @Test
    fun detectHandoverIntervals_identifiesDisjointSingleAndTrailingRuns() {
        val times = DoubleArray(50) { it * 0.01 }
        val zuptOnly = List(50) { i -> makeSample(i * 10L, flags = SampleFlags.BIT_ZUPT) }
        assertTrue(TelemetryChartMath.detectHandoverIntervals(zuptOnly, times).isEmpty())

        val mixed = List(50) { i ->
            val flag = when (i) {
                in 10..20 -> SampleFlags.BIT_MAG_HANDOVER
                30 -> 0x0040
                in 45..49 -> SampleFlags.BIT_MAG_HANDOVER
                else -> SampleFlags.BIT_ZUPT
            }
            makeSample(i * 10L, flags = flag)
        }
        val intervals = TelemetryChartMath.detectHandoverIntervals(mixed, times)
        assertEquals(3, intervals.size)
        assertEquals(HandoverInterval(10, 20, 0.10, 0.20), intervals[0])
        assertEquals(HandoverInterval(30, 30, 0.30, 0.30), intervals[1])
        assertEquals(HandoverInterval(45, 49, 0.45, 0.49), intervals[2])
    }

    @Test
    fun handoverHeuristicFallbackAndStaticIntervalsWorkWhenFlagsAbsent() {
        val times = DoubleArray(10) { it * 0.1 }
        val samples = List(10) { i ->
            when (i) {
                in 0..2 -> makeSample(i * 100L, speedMps = 0.0, gyroSpinDps = 0.0, magSpinDps = 0.0)
                in 3..5 -> makeSample(i * 100L, speedMps = 18.0, gyroSpinDps = 3800.0, magSpinDps = 4200.0)
                else -> makeSample(i * 100L, speedMps = 12.0, gyroSpinDps = 2000.0, magSpinDps = 2000.0)
            }
        }
        val fallbackHandover = TelemetryChartMath.detectHandoverIntervalsWithFallback(samples, times)
        assertEquals(1, fallbackHandover.size)
        assertEquals(3, fallbackHandover[0].startIdx)
        assertEquals(5, fallbackHandover[0].endIdx)

        val staticRegions = TelemetryChartMath.detectStaticIntervals(samples, times)
        assertEquals(1, staticRegions.size)
        assertEquals(0, staticRegions[0].startIdx)
        assertEquals(2, staticRegions[0].endIdx)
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
    fun buildSeriesForTab_mapsAllFourTabsAndSpinUnitsCorrectly() {
        val sample = makeSample(
            timestampMs = 0L,
            rollDeg = 10.0,
            pitchDeg = -5.0,
            yawDeg = 90.0,
            aLinXMps2 = 1.0,
            aLinYMps2 = 2.0,
            aLinZMps2 = 3.0,
            velXMps = 4.0,
            velYMps = 5.0,
            velZMps = 6.0,
            speedMps = 8.77,
            magSpinDps = 7920.0,
            gyroSpinDps = 3600.0,
        )
        val list = listOf(sample)

        val ori = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ORIENTATION, list)
        assertEquals(listOf("Roll", "Pitch", "Yaw"), ori.map { it.label })

        val speedAll = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, list, includeVelocityComponents = true)
        assertEquals(listOf("Speed", "Vel X", "Vel Y", "Vel Z"), speedAll.map { it.label })

        val speedOnly = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPEED, list, includeVelocityComponents = false)
        assertEquals(listOf("Speed"), speedOnly.map { it.label })

        val spinDps = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, list, SpinPlotUnit.DPS)
        assertEquals(7920.0, spinDps[0].values[0], 1e-6)
        assertEquals(3600.0, spinDps[1].values[0], 1e-6)

        val spinRpm = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.SPIN, list, SpinPlotUnit.RPM)
        assertEquals(1320.0, spinRpm[0].values[0], 1e-6)
        assertEquals(600.0, spinRpm[1].values[0], 1e-6)

        val accel = TelemetryChartMath.buildSeriesForTab(TelemetryPlotTab.ACCEL, list)
        assertEquals(listOf("Accel X", "Accel Y", "Accel Z"), accel.map { it.label })
    }

    @Test
    fun flightDetailFormatter_matchesSpecStringsUnderNonUsDefaultLocale() {
        Locale.setDefault(Locale.FRANCE)
        assertEquals("Flight #04 (12.4 s)", FlightDetailFormatter.formatTopBarTitle(4, 12.4))
        assertEquals("21.4 m/s (77.0 km/h)", FlightDetailFormatter.formatPeakSpeed(21.4, 77.04))
        assertEquals("1,320 RPM (7,920 deg/s)", FlightDetailFormatter.formatPeakSpin(1320.0, 7920.0))
        assertEquals("±18.4° / ±9.2°", FlightDetailFormatter.formatMaxRollPitch(18.4, 9.2))
        assertEquals("1,240 samples @ 100 Hz", FlightDetailFormatter.formatSampleMeta(1240, 100))
    }

    @Test
    fun timeDomain_handlesNonMonotonicAndNonFiniteArrays() {
        val nonMonotonic = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.0, 0.5, 0.2))
        assertFalse(nonMonotonic.isSinglePoint)
        assertEquals(0.0, nonMonotonic.minSec, 1e-9)
        assertEquals(0.5, nonMonotonic.maxSec, 1e-9)
        assertEquals(0.5, nonMonotonic.actualDurationSec, 1e-9)

        val nonZeroMin = TelemetryChartMath.computeTimeDomain(doubleArrayOf(0.4, 0.1, 0.9, 0.3))
        assertEquals(0.1, nonZeroMin.minSec, 1e-9)
        assertEquals(0.9, nonZeroMin.maxSec, 1e-9)
        assertEquals(0.8, nonZeroMin.actualDurationSec, 1e-9)

        val backwardSamples = listOf(
            makeSample(timestampMs = 1000L),
            makeSample(timestampMs = 1500L),
            makeSample(timestampMs = 1200L),
        )
        val elapsed = TelemetryChartMath.computeElapsedTimesSec(backwardSamples, sampleRateHz = 0)
        val elapsedDomain = TelemetryChartMath.computeTimeDomain(elapsed)
        assertEquals(0.0, elapsedDomain.minSec, 1e-9)
        assertEquals(0.5, elapsedDomain.maxSec, 1e-9)
        assertEquals(0.5, elapsedDomain.actualDurationSec, 1e-9)

        val mixedNonFinite = TelemetryChartMath.computeTimeDomain(
            doubleArrayOf(Double.NaN, 1.2, Double.POSITIVE_INFINITY, 3.7, Double.NEGATIVE_INFINITY)
        )
        assertEquals(1.2, mixedNonFinite.minSec, 1e-9)
        assertEquals(3.7, mixedNonFinite.maxSec, 1e-9)
        assertEquals(2.5, mixedNonFinite.actualDurationSec, 1e-9)

        val allNonFinite = TelemetryChartMath.computeTimeDomain(
            doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY)
        )
        assertFalse(allNonFinite.isSinglePoint)
        assertEquals(-0.5, allNonFinite.minSec, 1e-9)
        assertEquals(0.5, allNonFinite.maxSec, 1e-9)
        assertEquals(0.0, allNonFinite.actualDurationSec, 1e-9)
    }

    @Test
    fun continuousMultiFramePinchAndPan_accumulatesAcrossFramesWithoutReset() {
        val domain = TimeDomain(0.0, 20.0, 20.0, isSinglePoint = false)
        val plotLeftPx = 50f
        val plotWidthPx = 1000f

        // 1. Multi-frame stationary pinch-zoom preserves focus time across all frames
        var vp = TelemetryChartMath.fullViewport(domain)
        val focusCentroidX = plotLeftPx + 0.4f * plotWidthPx // 40% across plot -> t = 8.0 s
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

        // 2. Multi-frame combined pinch + centroid pan shifts and zooms continuously
        var pinchPanVp = TelemetryChartMath.fullViewport(domain)
        var centroidX = 450f
        var span = 120f
        for (frame in 1..5) {
            val nextCentroidX = centroidX + 20f
            val nextSpan = span * 1.15f
            val next = TelemetryChartMath.pinchAndPanViewport(
                viewport = pinchPanVp,
                prevCentroidX = centroidX,
                currCentroidX = nextCentroidX,
                prevSpan = span,
                currSpan = nextSpan,
                plotLeftPx = plotLeftPx,
                plotWidthPx = plotWidthPx,
            )
            assertTrue(next.visibleSpanSec < pinchPanVp.visibleSpanSec)
            assertTrue(next.startSec >= domain.minSec - 1e-9 && next.endSec <= domain.maxSec + 1e-9)
            pinchPanVp = next
            centroidX = nextCentroidX
            span = nextSpan
        }
        assertEquals(20.0 / Math.pow(1.15, 5.0), pinchPanVp.visibleSpanSec, 1e-5)

        // 3. Multi-frame single-finger pan accumulates smoothly and clamps at domain edges
        var panVp = PlotViewport(startSec = 5.0, endSec = 10.0, domainMinSec = 0.0, domainMaxSec = 20.0)
        for (frame in 1..4) {
            val next = TelemetryChartMath.panViewport(panVp, deltaXFraction = 0.1) // drag right -> -0.5 s/frame
            assertEquals(5.0 - frame * 0.5, next.startSec, 1e-9)
            assertEquals(5.0, next.visibleSpanSec, 1e-9)
            panVp = next
        }
        assertEquals(3.0, panVp.startSec, 1e-9)
        assertEquals(8.0, panVp.endSec, 1e-9)

        repeat(20) {
            panVp = TelemetryChartMath.panViewport(panVp, deltaXFraction = -0.2)
        }
        assertEquals(15.0, panVp.startSec, 1e-9)
        assertEquals(20.0, panVp.endSec, 1e-9)
    }
}
