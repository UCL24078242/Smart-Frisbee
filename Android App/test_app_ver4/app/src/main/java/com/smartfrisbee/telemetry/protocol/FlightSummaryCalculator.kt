package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.abs

object FlightSummaryCalculator {

    fun calculate(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<RawTelemetrySample>,
        sessionAnalysis: SessionAnalysisResult? = null,
    ): FlightSummary {
        if (samples.isEmpty()) {
            return FlightSummary(
                flightId = flightId,
                sampleCount = 0,
                sampleRateHz = sampleRateHz,
                durationSec = 0.0,
            )
        }

        val durationSec = computeDurationSec(sampleRateHz, samples)
        val analysis = sessionAnalysis ?: SessionProcessor.process(
            samples = samples,
            sampleRateHz = sampleRateHz,
        )

        var maxAbsRollDeg = 0.0
        var maxAbsPitchDeg = 0.0
        for (p in analysis.processedSamples) {
            val absRoll = abs(p.rollDeg)
            if (absRoll > maxAbsRollDeg) maxAbsRollDeg = absRoll
            val absPitch = abs(p.pitchDeg)
            if (absPitch > maxAbsPitchDeg) maxAbsPitchDeg = absPitch
        }

        return FlightSummary(
            flightId = flightId,
            sampleCount = samples.size,
            sampleRateHz = sampleRateHz,
            durationSec = durationSec,
            throwCount = analysis.throwCount,
            avgFlightSpeedMps = analysis.avgFlightSpeedMps,
            peakSpeedMps = analysis.peakSpeedMps,
            peakSpeedKmh = analysis.peakSpeedMps * 3.6,
            peakMagRpm = analysis.peakMagRpm,
            avgMagRpm = analysis.avgMagRpm,
            peakGyroRpm = analysis.peakGyroRpm,
            peakAccelG = analysis.peakAccelG,
            maxAbsRollDeg = maxAbsRollDeg,
            maxAbsPitchDeg = maxAbsPitchDeg,
        )
    }

    private fun computeDurationSec(sampleRateHz: Int, samples: List<RawTelemetrySample>): Double {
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

    private fun isMonotonicNonDecreasing(samples: List<RawTelemetrySample>): Boolean {
        for (i in 1 until samples.size) {
            if (samples[i].timestampMs < samples[i - 1].timestampMs) {
                return false
            }
        }
        return true
    }
}
