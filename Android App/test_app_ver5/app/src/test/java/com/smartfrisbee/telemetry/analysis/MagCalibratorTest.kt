package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class MagCalibratorTest {

    private fun invert3x3(m: DoubleArray): DoubleArray {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val k = m[8]
        val det = a * (e * k - f * h) - b * (d * k - f * g) + c * (d * h - e * g)
        require(abs(det) > 1e-9) { "Singular 3x3 matrix" }
        return doubleArrayOf(
            (e * k - f * h) / det, (c * h - b * k) / det, (b * f - c * e) / det,
            (f * g - d * k) / det, (a * k - c * g) / det, (c * d - a * f) / det,
            (d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det,
        )
    }

    private fun fibonacciSpherePoints(count: Int): List<DoubleArray> {
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        return List(count) { i ->
            val z = 1.0 - (2.0 * (i + 0.5)) / count.toDouble()
            val r = sqrt((1.0 - z * z).coerceAtLeast(0.0))
            val theta = goldenAngle * i.toDouble()
            doubleArrayOf(r * cos(theta), r * sin(theta), z)
        }
    }

    @Test
    fun `ellipsoid fit recovers hard-iron offset and non-diagonal soft-iron 3x3 matrix accurately`() {
        val trueB = doubleArrayOf(42.0, -31.5, 18.2)
        val rawA = doubleArrayOf(
            1.22, 0.14, -0.09,
            0.14, 0.88, 0.06,
            -0.09, 0.06, 0.97,
        )
        // Normalize det(trueA) = 1.0 so soft-iron matrix is uniquely identifiable
        val detRaw = MagCalibrator.determinant3x3(rawA)
        val scaleDet = Math.cbrt(detRaw)
        val trueA = DoubleArray(9) { i -> rawA[i] / scaleDet }
        val invA = invert3x3(trueA)
        val trueFieldUt = 48.0

        val unitDirections = fibonacciSpherePoints(320)
        val distortedSamples = unitDirections.map { u ->
            val mxTrue = trueFieldUt * u[0]
            val myTrue = trueFieldUt * u[1]
            val mzTrue = trueFieldUt * u[2]
            // m_raw = A^{-1} * m_true + b
            val mxRaw = invA[0] * mxTrue + invA[1] * myTrue + invA[2] * mzTrue + trueB[0]
            val myRaw = invA[3] * mxTrue + invA[4] * myTrue + invA[5] * mzTrue + trueB[1]
            val mzRaw = invA[6] * mxTrue + invA[7] * myTrue + invA[8] * mzTrue + trueB[2]
            MagSamplePoint(mxRaw, myRaw, mzRaw)
        }

        val result = MagCalibrator.solve(distortedSamples)
        assertFalse("Full 3D ellipsoid cloud must not use fallback", result.usedFallback)
        assertEquals(trueFieldUt, result.fieldStrengthUt, 0.5)
        assertTrue("Expected near-zero RMS residual, got ${result.rmsErrorUt}", result.rmsErrorUt < 0.05)

        for (i in 0 until 3) {
            assertEquals("hardIron[$i] mismatch", trueB[i], result.hardIronUt[i], 0.15)
        }
        for (i in 0 until 9) {
            assertEquals("softIron[$i] mismatch", trueA[i], result.softIronMatrix[i], 0.015)
        }

        // Verify calibrated radius matches trueFieldUt across all samples
        for (pt in distortedSamples) {
            val cal = result.apply(pt.mxUt, pt.myUt, pt.mzUt)
            val norm = sqrt(cal[0] * cal[0] + cal[1] * cal[1] + cal[2] * cal[2])
            assertEquals(trueFieldUt, norm, 0.25)
        }
    }

    @Test
    fun `ill-conditioned planar and sparse clouds fall back cleanly to diagonal scaling`() {
        // Planar XY-only circle (degenerate in Z -> singular 3D ellipsoid)
        val planarSamples = (0 until 120).map { i ->
            val ang = (2.0 * PI * i) / 120.0
            MagSamplePoint(
                mxUt = 30.0 + 40.0 * cos(ang),
                myUt = -15.0 + 25.0 * sin(ang),
                mzUt = 10.0,
            )
        }
        val planarRes = MagCalibrator.solve(planarSamples)
        assertTrue("Planar cloud must trigger diagonal fallback", planarRes.usedFallback)
        assertTrue(MagCalibrator.determinant3x3(planarRes.softIronMatrix) > 0.05)
        assertEquals(30.0, planarRes.hardIronUt[0], 0.5)
        assertEquals(-15.0, planarRes.hardIronUt[1], 0.5)
        assertEquals(10.0, planarRes.hardIronUt[2], 0.5)
        assertTrue(planarRes.fieldStrengthUt.isFinite() && planarRes.fieldStrengthUt > 1.0)

        // Too few samples (< 12) also falls back safely
        val fewSamples = List(5) { i ->
            RawTelemetrySample.fromPhysical(
                timestampMs = i * 30L,
                mxUt = 10.0 + i * 2.0,
                myUt = -5.0,
                mzUt = 40.0,
                flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_MAG_CAL_RAW,
            )
        }
        val fewRes = MagCalibrator.solveRaw(fewSamples)
        assertTrue(fewRes.usedFallback)
        assertTrue(fewRes.softIronMatrix.all { it.isFinite() })
        assertTrue(fewRes.hardIronUt.all { it.isFinite() })
    }

    @Test
    fun `tracker estimates 18-bin spherical coverage with large hard-iron offset and triggers readiness thresholds`() {
        val tracker = MagCalibrationTracker()
        assertEquals(18, tracker.totalBins)
        assertEquals(0, tracker.sampleCount)
        assertEquals(0, tracker.coveredBins)
        assertEquals(0f, tracker.coverageFraction, 1e-6f)
        assertFalse(tracker.canManualFinish)
        assertFalse(tracker.isSufficient)

        val offset = doubleArrayOf(150.0, -95.0, 65.0)
        val sphere = fibonacciSpherePoints(260)

        // Feed first 100 points: manual finish becomes available
        for (i in 0 until 100) {
            val u = sphere[i]
            tracker.addSample(
                mxUt = offset[0] + 45.0 * u[0],
                myUt = offset[1] + 45.0 * u[1],
                mzUt = offset[2] + 45.0 * u[2],
            )
        }
        assertEquals(100, tracker.sampleCount)
        assertTrue(tracker.canManualFinish)
        assertFalse("100 samples is below auto-finish 250 threshold", tracker.isSufficient)

        // Feed remaining 160 points -> >= 250 samples covering >= 75% of 18 sectors
        for (i in 100 until 260) {
            val u = sphere[i]
            tracker.addSample(
                mxUt = offset[0] + 45.0 * u[0],
                myUt = offset[1] + 45.0 * u[1],
                mzUt = offset[2] + 45.0 * u[2],
            )
        }
        assertEquals(260, tracker.sampleCount)
        assertTrue("Expected >= 14/18 bins, got ${tracker.coveredBins}", tracker.coveredBins >= 14)
        assertTrue(tracker.coverageFraction >= 0.75f)
        assertTrue(tracker.isSufficient)

        tracker.reset()
        assertEquals(0, tracker.sampleCount)
        assertEquals(0, tracker.coveredBins)
        assertFalse(tracker.canManualFinish)
        assertFalse(tracker.isSufficient)
    }
}
