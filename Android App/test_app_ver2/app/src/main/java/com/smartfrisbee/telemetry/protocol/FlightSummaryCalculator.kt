package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.TelemetrySample
import kotlin.math.abs

object FlightSummaryCalculator {

    fun calculate(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<TelemetrySample>,
    ): FlightSummary {
        if (samples.isEmpty()) {
            return FlightSummary(
                flightId = flightId,
                sampleCount = 0,
                sampleRateHz = sampleRateHz,
                durationSec = 0.0,
                peakSpeedMps = 0.0,
                peakSpeedKmh = 0.0,
                peakSpinRpm = 0.0,
                peakSpinDps = 0.0,
                maxAbsRollDeg = 0.0,
                maxAbsPitchDeg = 0.0,
            )
        }

        val durationSec = computeDurationSec(sampleRateHz, samples)

        var peakSpeedMps = 0.0
        var peakSpinRpm = 0.0
        var peakSpinDps = 0.0
        var maxAbsRollDeg = 0.0
        var maxAbsPitchDeg = 0.0

        for (sample in samples) {
            if (sample.speedMps > peakSpeedMps) {
                peakSpeedMps = sample.speedMps
            }
            val absRpm = abs(sample.magSpinRpm)
            if (absRpm > peakSpinRpm) {
                peakSpinRpm = absRpm
            }
            val absDps = abs(sample.magSpinDps)
            if (absDps > peakSpinDps) {
                peakSpinDps = absDps
            }
            val absRoll = abs(sample.rollDeg)
            if (absRoll > maxAbsRollDeg) {
                maxAbsRollDeg = absRoll
            }
            val absPitch = abs(sample.pitchDeg)
            if (absPitch > maxAbsPitchDeg) {
                maxAbsPitchDeg = absPitch
            }
        }

        return FlightSummary(
            flightId = flightId,
            sampleCount = samples.size,
            sampleRateHz = sampleRateHz,
            durationSec = durationSec,
            peakSpeedMps = peakSpeedMps,
            peakSpeedKmh = peakSpeedMps * 3.6,
            peakSpinRpm = peakSpinRpm,
            peakSpinDps = peakSpinDps,
            maxAbsRollDeg = maxAbsRollDeg,
            maxAbsPitchDeg = maxAbsPitchDeg,
        )
    }

    private fun computeDurationSec(sampleRateHz: Int, samples: List<TelemetrySample>): Double {
        if (sampleRateHz > 0) {
            return samples.size.toDouble() / sampleRateHz.toDouble()
        }
        if (samples.size >= 2 && isMonotonicNonDecreasing(samples)) {
            val spanMs = samples.last().timestampMs - samples.first().timestampMs
            if (spanMs > 0L) {
                return spanMs.toDouble() / 1000.0
            }
        }
        return 0.0
    }

    private fun isMonotonicNonDecreasing(samples: List<TelemetrySample>): Boolean {
        for (i in 1 until samples.size) {
            if (samples[i].timestampMs < samples[i - 1].timestampMs) {
                return false
            }
        }
        return true
    }
}
