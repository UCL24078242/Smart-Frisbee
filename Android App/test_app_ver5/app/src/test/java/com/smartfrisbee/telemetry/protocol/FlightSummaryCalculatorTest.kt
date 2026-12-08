package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class FlightSummaryCalculatorTest {

    private fun sample(
        timestampMs: Long = 0L,
        axMps2: Double = 0.0,
        ayMps2: Double = 0.0,
        azMps2: Double = RawTelemetrySample.GRAVITY_MPS2,
        gzDps: Double = 0.0,
        mxUt: Double = 25.0,
        myUt: Double = 0.0,
        flags: Int = SampleFlags.BIT_MAG_VALID,
    ): RawTelemetrySample = RawTelemetrySample.fromPhysical(
        timestampMs = timestampMs,
        axMps2 = axMps2,
        ayMps2 = ayMps2,
        azMps2 = azMps2,
        gzDps = gzDps,
        mxUt = mxUt,
        myUt = myUt,
        flags = flags,
    )

    @Test
    fun emptySampleListReturnsZeroedSummaryForPositiveAndZeroRate() {
        for (rate in listOf(300, 0)) {
            val summary = FlightSummaryCalculator.calculate(
                flightId = 3,
                sampleRateHz = rate,
                samples = emptyList(),
            )
            assertEquals(3, summary.flightId)
            assertEquals(0, summary.sampleCount)
            assertEquals(rate, summary.sampleRateHz)
            assertEquals(0.0, summary.durationSec, 1e-9)
            assertEquals(0, summary.throwCount)
            assertEquals(0.0, summary.avgFlightSpeedMps, 1e-9)
            assertEquals(0.0, summary.peakSpeedMps, 1e-9)
            assertEquals(0.0, summary.peakSpeedKmh, 1e-9)
            assertEquals(0.0, summary.peakMagRpm, 1e-9)
            assertEquals(0.0, summary.peakGyroRpm, 1e-9)
            assertEquals(0.0, summary.peakAccelG, 1e-9)
        }
    }

    @Test
    fun zeroSampleRateFallsBackSafelyAcrossSingleMonotonicAndNonMonotonicTimestamps() {
        val singleZeroRate = FlightSummaryCalculator.calculate(
            flightId = 1,
            sampleRateHz = 0,
            samples = listOf(sample(timestampMs = 500L)),
        )
        assertEquals(0.0, singleZeroRate.durationSec, 1e-9)

        val monotonicZeroRate = FlightSummaryCalculator.calculate(
            flightId = 1,
            sampleRateHz = 0,
            samples = listOf(
                sample(timestampMs = 100L),
                sample(timestampMs = 1100L),
                sample(timestampMs = 2600L),
            ),
        )
        assertEquals(2.5, monotonicZeroRate.durationSec, 1e-9)

        val nonMonotonicZeroRate = FlightSummaryCalculator.calculate(
            flightId = 1,
            sampleRateHz = 0,
            samples = listOf(
                sample(timestampMs = 2000L),
                sample(timestampMs = 1000L),
            ),
        )
        assertEquals(0.0, nonMonotonicZeroRate.durationSec, 1e-9)
    }

    @Test
    fun synthetic300HzThrowComputesDurationThrowsSpeedAndRpmMetrics() {
        val rate = 300
        val spinHz = 10.0 // 600 RPM
        val spinDps = 3600.0
        val samples = (0 until 900).map { i ->
            val t = i.toDouble() / rate.toDouble()
            val ts = (t * 1000.0).toLong()
            val ax = when {
                i in 200..300 -> 15.0 // wind-up + release impulse
                i in 745..760 -> 35.0 // catch peak
                else -> 0.0
            }
            val az = if (i in 301..744) 9.80665 else RawTelemetrySample.GRAVITY_MPS2
            val gz = if (i in 280..750) spinDps else 0.0
            val phase = 2.0 * PI * spinHz * t
            val mx = if (i in 280..750) 35.0 * cos(phase) else 35.0
            val my = if (i in 280..750) 35.0 * sin(phase) else 0.0
            sample(
                timestampMs = ts,
                axMps2 = ax,
                azMps2 = az,
                gzDps = gz,
                mxUt = mx,
                myUt = my,
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }

        val summary = FlightSummaryCalculator.calculate(
            flightId = 4,
            sampleRateHz = rate,
            samples = samples,
        )

        assertEquals(4, summary.flightId)
        assertEquals(900, summary.sampleCount)
        assertEquals(300, summary.sampleRateHz)
        assertEquals(3.0, summary.durationSec, 1e-9)
        assertEquals(1, summary.throwCount)
        assertTrue(summary.peakSpeedMps > 2.0)
        assertEquals(summary.peakSpeedMps * 3.6, summary.peakSpeedKmh, 1e-6)
        assertEquals(600.0, summary.peakGyroRpm, 5.0)
        assertEquals(600.0, summary.peakMagRpm, 15.0)
        assertTrue(summary.peakAccelG > 3.0)
    }
}
