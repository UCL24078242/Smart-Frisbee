package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class ThrowAnalyzerTest {

    @Test
    fun `bodyToWorld and worldToBody are exact inverses across arbitrary angles`() {
        val cases = listOf(
            Triple(0.0, 0.0, 0.0),
            Triple(18.5, -11.2, 47.0),
            Triple(-25.0, 32.0, -135.0),
            Triple(165.0, -14.0, 92.0),
        )
        val vec = doubleArrayOf(7.3, -4.1, 2.9)
        for ((r, p, y) in cases) {
            val body = ThrowAnalyzer.worldToBody(vec[0], vec[1], vec[2], r, p, y)
            val roundTrip = ThrowAnalyzer.bodyToWorld(body[0], body[1], body[2], r, p, y)
            assertEquals(vec[0], roundTrip[0], 1e-9)
            assertEquals(vec[1], roundTrip[1], 1e-9)
            assertEquals(vec[2], roundTrip[2], 1e-9)
        }
    }

    @Test
    fun `double integration recovers analytical constant-acceleration displacement in rotated frame`() {
        // 1.0 s linear-ramp world acceleration a_w(t) = (8.0 * t, 0.0, 4.0 * t) m/s^2 from rest
        // while rolled 20 deg, pitched -10 deg, yawed 35 deg.
        // Over t in [0, 1.0]: v(1.0) = (4.0, 0.0, 2.0), p(1.0) = (4/3, 0.0, 2/3).
        val dtMs = 10L
        val roll = 20.0
        val pitch = -10.0
        val yaw = 35.0

        val samples = (0..120).map { i ->
            val tSec = i * 0.01
            val inStroke = i <= 100
            val axW = if (inStroke) 8.0 * tSec else 0.0
            val azW = if (inStroke) 4.0 * tSec else 0.0
            val aBody = ThrowAnalyzer.worldToBody(axW, 0.0, azW, roll, pitch, yaw)
            val vx = if (inStroke) 4.0 * tSec * tSec else 4.0
            val vy = 0.0
            val vz = if (inStroke) 2.0 * tSec * tSec else 2.0
            val vBody = ThrowAnalyzer.worldToBody(vx, vy, vz, roll, pitch, yaw)
            TelemetrySample(
                timestampMs = 1000L + i * dtMs,
                rollDeg = roll,
                pitchDeg = pitch,
                yawDeg = yaw,
                aLinXMps2 = aBody[0],
                aLinYMps2 = aBody[1],
                aLinZMps2 = aBody[2],
                velXMps = vBody[0],
                velYMps = vBody[1],
                velZMps = vBody[2],
                speedMps = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz),
                magSpinDps = if (i >= 88) -1500.0 else 0.0,
                gyroSpinDps = if (i >= 88) -1500.0 else 0.0,
                flags = 0,
            )
        }

        val result = ThrowAnalyzer.analyze(samples, sampleRateHz = 100)
        assertTrue(result.preReleasePath.isNotEmpty())
        val endPt = result.preReleasePath.last()
        // Release should be right around 1.00 s (where accel drops to 0)
        assertTrue("Expected releaseTimeSec near 1.01, got ${result.releaseTimeSec}", abs(result.releaseTimeSec - 1.01) <= 0.05)
        // Expected displacement at t=1.00s: X_fwd = 4/3 m (~1.33 m), Z_up = 2/3 m (~0.67 m)
        assertEquals(4.0 / 3.0, endPt.xForwardM, 0.15)
        assertEquals(2.0 / 3.0, endPt.zUpM, 0.10)
    }

    @Test
    fun `release detection ignores massive landing impact spike at end of flight`() {
        val samples = DemoThrowGenerator.generateBackhandDemo().toMutableList()
        // Inject huge 90 m/s^2 spike near the end (sample 295) before ZUPT
        val spikeSample = samples[295].copy(
            aLinXMps2 = 65.0,
            aLinYMps2 = -45.0,
            aLinZMps2 = 55.0,
        )
        samples[295] = spikeSample

        val result = ThrowAnalyzer.analyze(samples, sampleRateHz = 100, handedness = ThrowerHandedness.RIGHT)
        // Release index should remain around sample 110 (1.10 s), nowhere near sample 295!
        assertTrue("Expected release near 1.10 s, got ${result.releaseTimeSec}", result.releaseTimeSec in 0.95..1.25)
        assertEquals(ThrowType.BACKHAND, result.throwType)
    }

    @Test
    fun `handedness toggle flips Backhand and Forehand while preserving physical bank side`() {
        val rhForehandIo = DemoThrowGenerator.generateForehandIoDemo()
        val rhResult = ThrowAnalyzer.analyze(rhForehandIo, sampleRateHz = 100, handedness = ThrowerHandedness.RIGHT)
        val lhResult = ThrowAnalyzer.analyze(rhForehandIo, sampleRateHz = 100, handedness = ThrowerHandedness.LEFT)

        assertEquals(ThrowType.FOREHAND, rhResult.throwType)
        assertEquals(ReleaseShape.INSIDE_OUT, rhResult.releaseShape)

        // Same CCW spin + right-side sweep interpreted as Left-Handed corresponds to LH Backhand,
        // and right-edge-down is also the outside edge for a Left-Handed Backhand (IO).
        assertEquals(ThrowType.BACKHAND, lhResult.throwType)
        assertEquals(ReleaseShape.INSIDE_OUT, lhResult.releaseShape)
    }

    @Test
    fun `opposite bank angle separates Inside-Out from Outside-In`() {
        // RH Forehand (+spin) with left edge down (-18 deg roll) -> Outside-In (OI)
        val dtMs = 10L
        val samples = (0..180).map { i ->
            val tSec = i * 0.01
            val inPre = i <= 100
            val axW = if (inPre) 14.0 * (i / 100.0) * (i / 100.0) else -0.5
            val spinDps = if (i >= 70 && i <= 150) 2400.0 else 0.0
            val roll = -18.0
            val aBody = ThrowAnalyzer.worldToBody(axW, 0.0, 0.0, roll, 0.0, 0.0)
            TelemetrySample(
                timestampMs = i * dtMs,
                rollDeg = roll,
                pitchDeg = 0.0,
                yawDeg = 0.0,
                aLinXMps2 = aBody[0],
                aLinYMps2 = aBody[1],
                aLinZMps2 = aBody[2],
                velXMps = if (inPre) 12.0 * (i / 100.0) else 11.0,
                velYMps = 0.0,
                velZMps = 0.0,
                speedMps = if (i <= 150) 11.0 else 0.0,
                magSpinDps = spinDps,
                gyroSpinDps = spinDps,
                flags = if (i > 155) SampleFlags.BIT_ZUPT else 0,
            )
        }
        val oiResult = ThrowAnalyzer.analyze(samples, sampleRateHz = 100, handedness = ThrowerHandedness.RIGHT)
        assertEquals(ThrowType.FOREHAND, oiResult.throwType)
        assertEquals(ReleaseShape.OUTSIDE_IN, oiResult.releaseShape)

        val lhIoResult = ThrowAnalyzer.analyze(samples, sampleRateHz = 100, handedness = ThrowerHandedness.LEFT)
        assertEquals(ThrowType.BACKHAND, lhIoResult.throwType)
        assertEquals(ReleaseShape.OUTSIDE_IN, lhIoResult.releaseShape)
    }

    @Test
    fun `short recording clamps pre-release window and sets isWindowTruncated`() {
        val full = DemoThrowGenerator.generateBackhandDemo()
        // Drop first 60 samples (0.60 s), leaving only 0.50 s before release
        val truncated = full.drop(60)
        val result = ThrowAnalyzer.analyze(truncated, sampleRateHz = 100)
        assertTrue(result.spatialMetrics.isWindowTruncated)
        assertTrue(result.spatialMetrics.windowDurationSec < 0.95)
    }

    @Test
    fun `clean high-spin throw scores Excellent while wobbly low-spin jerky throw scores Needs Work`() {
        val clean = ThrowAnalyzer.analyze(DemoThrowGenerator.generateBackhandDemo(), sampleRateHz = 100)
        assertTrue("Expected >= 85 for clean demo throw, got ${clean.quality.overallScore}", clean.quality.overallScore >= 85)
        assertEquals(QualityTier.EXCELLENT, clean.quality.tier)

        // Construct sloppy throw: low spin (120 RPM = 720 dps), slow speed (5 m/s), heavy wobble (+/- 24 deg), jerky accel
        val sloppySamples = (0..220).map { i ->
            val tSec = i * 0.01
            val isPre = i <= 80
            val jerkAccel = if (isPre) (if (i % 4 < 2) 10.0 else -3.0) else -0.5
            val wobble = if (!isPre) 24.0 * sin(2.0 * PI * 6.0 * (tSec - 0.80)) else 2.0
            val spinDps = if (i in 60..170) -720.0 else 0.0
            TelemetrySample(
                timestampMs = i * 10L,
                rollDeg = wobble,
                pitchDeg = 0.7 * wobble,
                yawDeg = 0.0,
                aLinXMps2 = jerkAccel,
                aLinYMps2 = 0.0,
                aLinZMps2 = 0.0,
                velXMps = 5.0,
                velYMps = 0.0,
                velZMps = 0.0,
                speedMps = if (i < 175) 5.0 else 0.0,
                magSpinDps = spinDps,
                gyroSpinDps = spinDps,
                flags = if (i >= 180) SampleFlags.BIT_ZUPT else 0,
            )
        }
        val sloppy = ThrowAnalyzer.analyze(sloppySamples, sampleRateHz = 100)
        assertTrue("Expected < 50 for sloppy throw, got ${sloppy.quality.overallScore}", sloppy.quality.overallScore < 50)
        assertEquals(QualityTier.NEEDS_WORK, sloppy.quality.tier)
    }

    @Test
    fun `empty and stationary samples return UNKNOWN safely without NaN`() {
        val emptyResult = ThrowAnalyzer.analyze(emptyList(), sampleRateHz = 100)
        assertEquals(ThrowType.UNKNOWN, emptyResult.throwType)
        assertEquals(0, emptyResult.quality.overallScore)
        assertTrue(emptyResult.preReleasePath.isEmpty())

        val stationarySamples = List(50) { i ->
            TelemetrySample(
                timestampMs = i * 10L,
                rollDeg = 0.2,
                pitchDeg = -0.1,
                yawDeg = 0.0,
                aLinXMps2 = 0.02,
                aLinYMps2 = -0.01,
                aLinZMps2 = 0.03,
                velXMps = 0.0,
                velYMps = 0.0,
                velZMps = 0.0,
                speedMps = 0.0,
                magSpinDps = 0.0,
                gyroSpinDps = 0.0,
                flags = SampleFlags.BIT_ZUPT,
            )
        }
        val staticResult = ThrowAnalyzer.analyze(stationarySamples, sampleRateHz = 100)
        assertEquals(ThrowType.UNKNOWN, staticResult.throwType)
        assertFalse(staticResult.confidence.isNaN())
        assertFalse(staticResult.spatialMetrics.pathLengthM.isNaN())
    }
}
