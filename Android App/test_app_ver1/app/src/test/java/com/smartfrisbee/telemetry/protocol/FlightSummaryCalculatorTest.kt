package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Test

class FlightSummaryCalculatorTest {

    private fun sample(
        timestampMs: Long = 0L,
        rollDeg: Double = 0.0,
        pitchDeg: Double = 0.0,
        speedMps: Double = 0.0,
        magSpinDps: Double = 0.0,
    ): TelemetrySample = TelemetrySample(
        timestampMs = timestampMs,
        rollDeg = rollDeg,
        pitchDeg = pitchDeg,
        yawDeg = 0.0,
        aLinXMps2 = 0.0,
        aLinYMps2 = 0.0,
        aLinZMps2 = 0.0,
        velXMps = 0.0,
        velYMps = 0.0,
        velZMps = 0.0,
        speedMps = speedMps,
        magSpinDps = magSpinDps,
        magSpinRpm = magSpinDps / 6.0,
        magSpinHz = magSpinDps / 360.0,
        gyroSpinDps = magSpinDps,
    )

    @Test
    fun emptySampleListReturnsZeroedSummaryForPositiveAndZeroRate() {
        for (rate in listOf(100, 0)) {
            val summary = FlightSummaryCalculator.calculate(
                flightId = 3,
                sampleRateHz = rate,
                samples = emptyList(),
            )
            assertEquals(3, summary.flightId)
            assertEquals(0, summary.sampleCount)
            assertEquals(rate, summary.sampleRateHz)
            assertEquals(0.0, summary.durationSec, 1e-9)
            assertEquals(0.0, summary.peakSpeedMps, 1e-9)
            assertEquals(0.0, summary.peakSpeedKmh, 1e-9)
            assertEquals(0.0, summary.peakSpinRpm, 1e-9)
            assertEquals(0.0, summary.peakSpinDps, 1e-9)
            assertEquals(0.0, summary.maxAbsRollDeg, 1e-9)
            assertEquals(0.0, summary.maxAbsPitchDeg, 1e-9)
        }
    }

    @Test
    fun singleSampleComputesExactDurationAndMetrics() {
        val summary = FlightSummaryCalculator.calculate(
            flightId = 7,
            sampleRateHz = 50,
            samples = listOf(
                sample(
                    timestampMs = 100L,
                    rollDeg = -14.25,
                    pitchDeg = 6.75,
                    speedMps = 15.0,
                    magSpinDps = 3600.0,
                )
            ),
        )
        assertEquals(1, summary.sampleCount)
        assertEquals(0.02, summary.durationSec, 1e-9)
        assertEquals(15.0, summary.peakSpeedMps, 1e-9)
        assertEquals(54.0, summary.peakSpeedKmh, 1e-9)
        assertEquals(600.0, summary.peakSpinRpm, 1e-9)
        assertEquals(3600.0, summary.peakSpinDps, 1e-9)
        assertEquals(14.25, summary.maxAbsRollDeg, 1e-9)
        assertEquals(6.75, summary.maxAbsPitchDeg, 1e-9)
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
    fun specFlight04FixtureMatchesReferenceSummaryMetrics() {
        val samples = (0 until 1240).map { i ->
            when (i) {
                500 -> sample(
                    timestampMs = i * 10L,
                    rollDeg = -18.4,
                    pitchDeg = 9.2,
                    speedMps = 21.4,
                    magSpinDps = 7920.0,
                )
                else -> sample(
                    timestampMs = i * 10L,
                    rollDeg = 5.0,
                    pitchDeg = -3.0,
                    speedMps = 10.0,
                    magSpinDps = 3600.0,
                )
            }
        }

        val summary = FlightSummaryCalculator.calculate(
            flightId = 4,
            sampleRateHz = 100,
            samples = samples,
        )

        assertEquals(4, summary.flightId)
        assertEquals(1240, summary.sampleCount)
        assertEquals(100, summary.sampleRateHz)
        assertEquals(12.4, summary.durationSec, 1e-9)
        assertEquals(21.4, summary.peakSpeedMps, 1e-9)
        assertEquals(77.04, summary.peakSpeedKmh, 1e-9)
        assertEquals(1320.0, summary.peakSpinRpm, 1e-9)
        assertEquals(7920.0, summary.peakSpinDps, 1e-9)
        assertEquals(18.4, summary.maxAbsRollDeg, 1e-9)
        assertEquals(9.2, summary.maxAbsPitchDeg, 1e-9)
    }

    @Test
    fun negativeMagnitudesDominatePositivePeaksAndUnsignedBoundsAreAccepted() {
        val summary = FlightSummaryCalculator.calculate(
            flightId = 65535,
            sampleRateHz = 65535,
            samples = listOf(
                sample(timestampMs = 0L, rollDeg = 30.0, pitchDeg = 10.0, speedMps = 12.0, magSpinDps = 3600.0),
                sample(timestampMs = 10L, rollDeg = -45.5, pitchDeg = -22.25, speedMps = 8.0, magSpinDps = -7920.0),
            ),
        )

        assertEquals(65535, summary.flightId)
        assertEquals(65535, summary.sampleRateHz)
        assertEquals(1320.0, summary.peakSpinRpm, 1e-9)
        assertEquals(7920.0, summary.peakSpinDps, 1e-9)
        assertEquals(45.5, summary.maxAbsRollDeg, 1e-9)
        assertEquals(22.25, summary.maxAbsPitchDeg, 1e-9)
        assertEquals(12.0, summary.peakSpeedMps, 1e-9)
    }
}
