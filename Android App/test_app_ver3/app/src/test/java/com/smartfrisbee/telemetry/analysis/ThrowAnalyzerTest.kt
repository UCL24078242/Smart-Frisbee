package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class ThrowAnalyzerTest {

    private fun buildSyntheticRawThrow(
        sampleRateHz: Int = 300,
        preRestSec: Double = 0.5,
        windUpSec: Double = 1.0,
        flightSec: Double = 1.5,
        postRestSec: Double = 0.5,
        spinHz: Double = -10.0, // negative = CW spin, positive = CCW spin
        rollTiltDeg: Double = 0.0,
        startTimestampMs: Long = 0L,
        includeCatchSpike: Boolean = true,
        lateralSweepMps2: Double = -8.0, // lateral pull acceleration during wind-up
    ): List<RawTelemetrySample> {
        val totalSec = preRestSec + windUpSec + flightSec + postRestSec
        val totalSamples = (totalSec * sampleRateHz).toInt()
        val releaseIdx = ((preRestSec + windUpSec) * sampleRateHz).toInt()
        val preRestEnd = (preRestSec * sampleRateHz).toInt()
        val landingIdx = ((preRestSec + windUpSec + flightSec) * sampleRateHz).toInt()
        val g = RawTelemetrySample.GRAVITY_MPS2

        return (0 until totalSamples).map { i ->
            val t = i.toDouble() / sampleRateHz.toDouble()
            val ts = startTimestampMs + (t * 1000.0).toLong()

            val inWindUp = i in preRestEnd until releaseIdx
            val inFlight = i in releaseIdx until landingIdx
            val isCatch = includeCatchSpike && i in landingIdx..(landingIdx + 4)

            val prog = if (inWindUp) {
                (i - preRestEnd).toDouble() / (releaseIdx - preRestEnd).coerceAtLeast(1).toDouble()
            } else {
                0.0
            }

            val axWorld = when {
                inWindUp -> 16.0 * prog * prog
                isCatch -> 42.0
                else -> 0.0
            }
            val ayWorld = when {
                inWindUp && prog > 0.5 -> lateralSweepMps2 * (prog - 0.5) * 2.0
                else -> 0.0
            }
            val azWorld = g

            val aBody = ThrowAnalyzer.worldToBody(axWorld, ayWorld, azWorld, rollTiltDeg, 0.0, 0.0)
            val gzDps = when {
                i in (releaseIdx - 20)..landingIdx -> spinHz * 360.0
                else -> 0.0
            }

            val phase = 2.0 * PI * spinHz * t
            val spinning = i in (releaseIdx - 20)..landingIdx
            val mx = if (spinning) 35.0 * cos(phase) + 12.0 else 35.0 + 12.0
            val my = if (spinning) 35.0 * sin(phase) - 8.0 else -8.0

            val stationaryFlag = if (i < preRestEnd || i > landingIdx + 10) SampleFlags.BIT_STATIONARY else 0

            RawTelemetrySample.fromPhysical(
                timestampMs = ts,
                axMps2 = aBody[0],
                ayMps2 = aBody[1],
                azMps2 = aBody[2],
                gxDps = 0.0,
                gyDps = 0.0,
                gzDps = gzDps,
                mxUt = mx,
                myUt = my,
                mzUt = 20.0,
                flags = SampleFlags.BIT_MAG_VALID or stationaryFlag,
            )
        }
    }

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
    fun `Lee 2018 Complex FFT recovers exact RPM from 300 Hz sinusoidal Bx By across positive and negative spin`() {
        val rate = 300
        for (targetRpm in listOf(360.0, 600.0, 840.0, -720.0)) {
            val freqHz = targetRpm / 60.0
            val samples = (0 until 300).map { i ->
                val t = i.toDouble() / rate.toDouble()
                val phase = 2.0 * PI * freqHz * t
                RawTelemetrySample.fromPhysical(
                    timestampMs = (t * 1000.0).toLong(),
                    mxUt = 38.0 * cos(phase) + 15.0, // includes DC hard-iron offset
                    myUt = 38.0 * sin(phase) - 9.0,
                    mzUt = 22.0,
                    flags = SampleFlags.BIT_MAG_VALID,
                )
            }
            val rpmSeries = MagnetometerRpmEstimator.estimateRpmSeries(samples, rate)
            assertEquals(300, rpmSeries.size)
            val midRpm = rpmSeries[150]
            assertEquals(
                "Expected ~${abs(targetRpm)} RPM, got $midRpm",
                abs(targetRpm),
                midRpm,
                6.0,
            )
        }
    }

    @Test
    fun `quaternion integration accurately tracks tilted initial gravity and constant spin yaw`() {
        val rate = 300
        val spinDps = 360.0 // 1 rev/sec
        val rollTilt = 20.0
        val g = RawTelemetrySample.GRAVITY_MPS2
        val aBodyStatic = ThrowAnalyzer.worldToBody(0.0, 0.0, g, rollTilt, 0.0, 0.0)

        val samples = (0 until 150).map { i ->
            val t = i.toDouble() / rate.toDouble()
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                axMps2 = aBodyStatic[0],
                ayMps2 = aBodyStatic[1],
                azMps2 = aBodyStatic[2],
                gzDps = if (i >= 30) spinDps else 0.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val times = SessionProcessor.computeTimesSec(samples, rate)
        val attitude = QuaternionAttitudeEstimator.estimate(samples, times, stationaryRealign = false)

        // Initial roll should match tilted gravity (~20 deg)
        assertEquals(rollTilt, attitude.rollDeg[0], 0.5)
        // Linear acceleration at rest after gravity subtraction should be ~0
        assertEquals(0.0, attitude.aLinXMps2[0], 0.1)
        assertEquals(0.0, attitude.aLinYMps2[0], 0.1)
        assertEquals(0.0, attitude.aLinZMps2[0], 0.1)
        // After 0.4 s of 360 dps spin (from sample 30 to 150), yaw should advance ~144 deg
        val yawDegEnd = attitude.yawDeg.last()
        assertTrue("Expected yaw near 144 deg, got $yawDegEnd", abs(yawDegEnd - 144.0) < 8.0)
    }

    @Test
    fun `double integration recovers analytical displacement in rotated frame`() {
        val rate = 300
        val roll = 20.0
        val pitch = -10.0
        val g = RawTelemetrySample.GRAVITY_MPS2

        val samples = (0..450).map { i ->
            val tSec = i.toDouble() / rate.toDouble()
            val inPre = i < 30
            val inStroke = i in 30..330
            val tau = if (inStroke) (i - 30).toDouble() / rate.toDouble() else 0.0
            val axW = if (inStroke) 12.0 * tau else 0.0
            val azW = g + (if (inStroke) 6.0 * tau else 0.0)
            val aBody = ThrowAnalyzer.worldToBody(axW, 0.0, azW, roll, pitch, 0.0)
            val isCatch = i in 440..445
            val aFinal = if (isCatch) ThrowAnalyzer.worldToBody(35.0, 0.0, g, roll, pitch, 0.0) else aBody
            RawTelemetrySample.fromPhysical(
                timestampMs = (tSec * 1000.0).toLong(),
                axMps2 = aFinal[0],
                ayMps2 = aFinal[1],
                azMps2 = aFinal[2],
                gzDps = if (i in 331..440) -3000.0 else 0.0,
                flags = if (inPre) SampleFlags.BIT_STATIONARY else SampleFlags.BIT_MAG_VALID,
            )
        }

        val session = SessionProcessor.process(samples, sampleRateHz = rate)
        assertEquals(1, session.throwCount)
        val t0 = session.throws.first()
        assertTrue(t0.preReleasePath.isNotEmpty())
        val endPt = t0.preReleasePath.last()
        // Release around 1.10 s (sample 330); analytical displacement over 1.0 s ramp:
        // vx(1)=6, px(1)=2.0; vz(1)=3, pz(1)=1.0 -> total path ~2.24 m
        assertTrue("Expected releaseTimeSec near 1.10, got ${t0.releaseTimeSec}", abs(t0.releaseTimeSec - 1.10) <= 0.12)
        assertEquals(
            "idx=${t0.windUpStartIndex}..${t0.releasePeakIndex}..${t0.releaseIndex} tWind=${t0.windUpStartTimeSec} tRel=${t0.releaseTimeSec} endPt=$endPt",
            2.0,
            endPt.xForwardM,
            0.35,
        )
        assertEquals(1.0, endPt.zUpM, 0.25)
    }

    @Test
    fun `multi-throw segmentation detects multiple throws with 1s wind-up release and landing`() {
        val throw1 = buildSyntheticRawThrow(
            sampleRateHz = 300,
            preRestSec = 0.6,
            windUpSec = 1.0,
            flightSec = 1.4,
            postRestSec = 0.8,
            spinHz = -10.0,
            startTimestampMs = 0L,
        )
        val offsetMs = throw1.last().timestampMs + 10L
        val throw2 = buildSyntheticRawThrow(
            sampleRateHz = 300,
            preRestSec = 0.6,
            windUpSec = 1.0,
            flightSec = 1.2,
            postRestSec = 0.6,
            spinHz = 11.0,
            lateralSweepMps2 = 8.0,
            startTimestampMs = offsetMs,
        )
        val combined = throw1 + throw2

        val session = SessionProcessor.process(combined, sampleRateHz = 300)
        assertEquals(2, session.throwCount)

        val t1 = session.throws[0]
        val t2 = session.throws[1]
        assertEquals(1, t1.throwNumber)
        assertEquals(2, t2.throwNumber)

        // Each throw should include ~1.0 s wind-up before release
        assertTrue(t1.releaseTimeSec - t1.windUpStartTimeSec >= 0.90)
        assertTrue(t2.releaseTimeSec - t2.windUpStartTimeSec >= 0.90)
        // Throw 1 ends before Throw 2 begins
        assertTrue(t1.landingIndex < t2.windUpStartIndex)

        // Speed & Mag/Gyro RPM populated
        assertTrue(t1.avgFlightSpeedMps > 2.0)
        assertEquals(600.0, t1.avgMagRpm, 30.0)
        assertEquals(600.0, t1.avgGyroRpm, 20.0)
        assertEquals(660.0, t2.avgMagRpm, 30.0)
        assertEquals(660.0, t2.avgGyroRpm, 20.0)

        // Processed samples carry throwIndex & phases
        assertTrue(session.processedSamples.any { it.throwIndex == 0 && it.phase == ThrowPhase.WIND_UP })
        assertTrue(session.processedSamples.any { it.throwIndex == 0 && it.phase == ThrowPhase.FLIGHT })
        assertTrue(session.processedSamples.any { it.throwIndex == 1 && it.phase == ThrowPhase.FLIGHT })
    }

    @Test
    fun `spatial metrics preserve physical release bank angle and spin rate without classification`() {
        val tiltedCcwThrow = buildSyntheticRawThrow(
            spinHz = 11.0, // CCW
            rollTiltDeg = 18.0,
            lateralSweepMps2 = 8.0,
        )
        val result = ThrowAnalyzer.analyze(tiltedCcwThrow, sampleRateHz = 300)

        assertTrue(
            "Expected bank angle < -8 deg for +18 deg roll tilt, got ${result.spatialMetrics.releaseBankAngleDeg}",
            result.spatialMetrics.releaseBankAngleDeg < -8.0,
        )
        assertTrue(result.spatialMetrics.releaseSpinDps > 3000.0)
        assertTrue(result.quality.overallScore > 0)
    }

    @Test
    fun `short recording clamps pre-release window and sets isWindowTruncated`() {
        val truncated = buildSyntheticRawThrow(
            preRestSec = 0.0,
            windUpSec = 0.50,
            flightSec = 1.0,
            postRestSec = 0.3,
        )
        val result = ThrowAnalyzer.analyze(truncated, sampleRateHz = 300)
        assertTrue(result.spatialMetrics.isWindowTruncated)
        assertTrue(result.spatialMetrics.windowDurationSec < 0.95)
    }

    @Test
    fun `empty and stationary samples return zero throws safely without NaN`() {
        val emptySession = SessionProcessor.process(emptyList(), sampleRateHz = 300)
        assertEquals(0, emptySession.throwCount)
        assertTrue(emptySession.processedSamples.isEmpty())

        val emptyResult = ThrowAnalyzer.analyze(emptyList(), sampleRateHz = 300)
        assertEquals(0, emptyResult.quality.overallScore)
        assertTrue(emptyResult.preReleasePath.isEmpty())

        val stationarySamples = List(150) { i ->
            RawTelemetrySample.fromPhysical(
                timestampMs = i * 3L,
                axMps2 = 0.05,
                ayMps2 = -0.02,
                azMps2 = RawTelemetrySample.GRAVITY_MPS2,
                flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_STATIONARY,
            )
        }
        val staticSession = SessionProcessor.process(stationarySamples, sampleRateHz = 300)
        assertEquals(0, staticSession.throwCount)
        assertEquals(150, staticSession.processedSamples.size)
        assertTrue(staticSession.processedSamples.all { it.phase == ThrowPhase.IDLE && !it.speedMps.isNaN() })

        val staticResult = ThrowAnalyzer.analyze(stationarySamples, sampleRateHz = 300)
        assertEquals(0, staticResult.quality.overallScore)
        assertFalse(staticResult.spatialMetrics.pathLengthM.isNaN())
    }

    @Test
    fun `two-stage throw confirmation rejects accel-only shaking and gyro-only hand twists while detecting real throws`() {
        val g = RawTelemetrySample.GRAVITY_MPS2
        val rate = 300

        // 1. Accel-only motion (walking/shaking): ~6.0 m/s^2 accel deviation, only 20 dps gyro -> REJECTED
        val walkingOrShaking = List(600) { i ->
            val t = i.toDouble() / rate.toDouble()
            val active = i in 90..450
            val ax = if (active) 6.0 * sin(2.0 * PI * 2.5 * t) else 0.0
            val gz = if (active) 20.0 else 0.0
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                axMps2 = ax,
                ayMps2 = 0.0,
                azMps2 = g,
                gzDps = gz,
                flags = if (!active) SampleFlags.BIT_STATIONARY else SampleFlags.BIT_MAG_VALID,
            )
        }
        val accelOnlySession = SessionProcessor.process(walkingOrShaking, sampleRateHz = rate)
        assertEquals("Accel-only shaking must be rejected as 0 throws", 0, accelOnlySession.throwCount)
        assertTrue(accelOnlySession.processedSamples.all { it.throwIndex == -1 && it.phase == ThrowPhase.IDLE })

        // 2. Gyro-only motion (hand twist): ~0.5 m/s^2 accel deviation, 400 dps gyro -> REJECTED
        val handTwist = List(600) { i ->
            val t = i.toDouble() / rate.toDouble()
            val active = i in 90..450
            val ax = if (active) 0.5 * sin(2.0 * PI * 3.0 * t) else 0.0
            val gz = if (active) 400.0 else 0.0
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                axMps2 = ax,
                ayMps2 = 0.0,
                azMps2 = g,
                gzDps = gz,
                flags = if (!active) SampleFlags.BIT_STATIONARY else SampleFlags.BIT_MAG_VALID,
            )
        }
        val gyroOnlySession = SessionProcessor.process(handTwist, sampleRateHz = rate)
        assertEquals("Gyro-only hand twist must be rejected as 0 throws", 0, gyroOnlySession.throwCount)
        assertTrue(gyroOnlySession.processedSamples.all { it.throwIndex == -1 && it.phase == ThrowPhase.IDLE })

        // 3. Real throw (high accel + high spin) -> DETECTED
        val realThrow = buildSyntheticRawThrow(
            sampleRateHz = rate,
            preRestSec = 0.4,
            windUpSec = 1.0,
            flightSec = 1.2,
            postRestSec = 0.4,
            spinHz = -9.0,
        )
        val realSession = SessionProcessor.process(realThrow, sampleRateHz = rate)
        assertEquals("Real throw with both high accel and high spin must be detected", 1, realSession.throwCount)
    }

    @Test
    fun `two throws separated by a 3s walking gap remain 2 separate throws`() {
        val g = RawTelemetrySample.GRAVITY_MPS2
        val rate = 300
        val throw1 = buildSyntheticRawThrow(
            sampleRateHz = rate,
            preRestSec = 0.5,
            windUpSec = 1.0,
            flightSec = 1.2,
            postRestSec = 0.2,
            spinHz = -9.0,
            startTimestampMs = 0L,
        )
        val walkStartMs = throw1.last().timestampMs + 3L
        val walkingSamples = List(900) { i -> // 3.0 s @ 300 Hz
            val t = i.toDouble() / rate.toDouble()
            RawTelemetrySample.fromPhysical(
                timestampMs = walkStartMs + (t * 1000.0).toLong(),
                axMps2 = 4.5 * sin(2.0 * PI * 2.0 * t),
                ayMps2 = 0.0,
                azMps2 = g,
                gzDps = 120.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val throw2StartMs = walkingSamples.last().timestampMs + 3L
        val throw2 = buildSyntheticRawThrow(
            sampleRateHz = rate,
            preRestSec = 0.2,
            windUpSec = 1.0,
            flightSec = 1.2,
            postRestSec = 0.5,
            spinHz = 10.0,
            lateralSweepMps2 = 8.0,
            startTimestampMs = throw2StartMs,
        )
        val combined = throw1 + walkingSamples + throw2
        val session = SessionProcessor.process(combined, sampleRateHz = rate)

        assertEquals("Walking gap must not merge adjacent throws", 2, session.throws.size)
        assertTrue(session.throws[0].landingIndex < session.throws[1].windUpStartIndex)
    }

    @Test
    fun `magnetometer FFT rejects stationary drift step glitches and broadband noise while preserving 20 uT throw spin`() {
        val rate = 300

        // 1. Real 20 uT throw sinusoid (+/- 15 Hz = 900 RPM) with +120 / -85 uT hard-iron DC offsets
        val realThrowMag = (0 until 300).map { i ->
            val t = i.toDouble() / rate.toDouble()
            val phase = 2.0 * PI * 15.0 * t
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                mxUt = 20.0 * cos(phase) + 120.0,
                myUt = 20.0 * sin(phase) - 85.0,
                mzUt = 18.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val throwRpm = MagnetometerRpmEstimator.estimateRpmSeries(realThrowMag, rate)
        assertEquals(900.0, throwRpm[150], 6.0)

        // 2. Stationary 1.0 uT slow drift + 2.0 uT single-sample step glitch -> 0.0 RPM across entire series
        val driftAndGlitch = (0 until 400).map { i ->
            val t = i.toDouble() / rate.toDouble()
            val glitch = if (i >= 200) 2.0 else 0.0
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                mxUt = 40.0 + 1.0 * (i.toDouble() / 400.0) + glitch,
                myUt = -15.0 + 0.8 * (i.toDouble() / 400.0) - glitch,
                mzUt = 22.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val driftRpm = MagnetometerRpmEstimator.estimateRpmSeries(driftAndGlitch, rate)
        assertTrue("Stationary drift + step glitch must produce 0.0 RPM", driftRpm.all { it == 0.0 })

        // 3a. Broadband 1.0 uT white noise -> 0.0 RPM
        val rng = java.util.Random(42L)
        val noiseSamples = (0 until 400).map { i ->
            val t = i.toDouble() / rate.toDouble()
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                mxUt = 30.0 + rng.nextGaussian() * 1.0,
                myUt = -10.0 + rng.nextGaussian() * 1.0,
                mzUt = 20.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val noiseRpm = MagnetometerRpmEstimator.estimateRpmSeries(noiseSamples, rate)
        assertTrue("Broadband 1.0 uT noise must be rejected as 0.0 RPM", noiseRpm.all { it == 0.0 })

        // 3b. Constant-amplitude zero-autocorrelation (Zadoff-Chu) broadband signal (> 4.5 uT RMS) rejected by 3.0x SNR gate
        val broadbandInterference = (0 until 400).map { i ->
            val t = i.toDouble() / rate.toDouble()
            val m = i % 128
            val phase = PI * m.toDouble() * m.toDouble() / 128.0
            RawTelemetrySample.fromPhysical(
                timestampMs = (t * 1000.0).toLong(),
                mxUt = 25.0 + 8.0 * cos(phase),
                myUt = -12.0 + 8.0 * sin(phase),
                mzUt = 20.0,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        val broadbandRpm = MagnetometerRpmEstimator.estimateRpmSeries(broadbandInterference, rate)
        assertTrue("Flat-spectrum CAZAC broadband signal above 4.5 uT must be rejected by SNR gate", broadbandRpm.all { it == 0.0 })
    }
}
