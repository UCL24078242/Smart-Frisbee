package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample

enum class QualityTier(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    NEEDS_WORK("Needs Work"),
}

enum class ThrowPhase(val label: String) {
    IDLE("Idle"),
    WIND_UP("Wind-Up"),
    FLIGHT("Flight"),
    LANDING("Catch/Landing"),
}

data class ProcessedSample(
    val sampleIndex: Int,
    val timestampMs: Long,
    val timeSec: Double,
    val accelMagMps2: Double,
    val accelMagG: Double,
    val aLinXMps2: Double,
    val aLinYMps2: Double,
    val aLinZMps2: Double,
    val speedMps: Double,
    val rollDeg: Double,
    val pitchDeg: Double,
    val yawDeg: Double,
    val gyroRpm: Double,
    val signedGyroRpm: Double,
    val magRpm: Double,
    val throwIndex: Int,
    val phase: ThrowPhase,
)

data class SpatialTrajectoryPoint(
    val sampleIndex: Int,
    val timeSec: Double,
    val timeBeforeReleaseSec: Double,
    val xForwardM: Double,
    val yLeftM: Double,
    val zUpM: Double,
    val vxForwardMps: Double,
    val vyLeftMps: Double,
    val vzUpMps: Double,
    val speedMps: Double,
    val rollDeg: Double,
    val pitchDeg: Double,
    val spinDps: Double,
)

data class ThrowQualityBreakdown(
    val overallScore: Int,
    val tier: QualityTier,
    val stabilityScore: Int,
    val spinScore: Int,
    val speedScore: Int,
    val smoothnessScore: Int,
    val wobbleRmsDeg: Double,
    val releaseSpinRpm: Double,
    val releaseSpeedMps: Double,
    val normalizedJerk: Double,
)

data class PreReleaseSpatialMetrics(
    val windowDurationSec: Double,
    val isWindowTruncated: Boolean,
    val pathLengthM: Double,
    val netForwardM: Double,
    val netLateralM: Double,
    val verticalLiftM: Double,
    val releaseHeightDeltaM: Double,
    val releaseBankAngleDeg: Double,
    val releaseNoseAngleDeg: Double,
    val releaseUpDot: Double,
    val releaseSpinDps: Double,
)

data class DetectedThrow(
    val throwIndex: Int,
    val windUpStartIndex: Int,
    val releasePeakIndex: Int,
    val releaseIndex: Int,
    val landingIndex: Int,
    val windUpStartTimeSec: Double,
    val releaseTimeSec: Double,
    val landingTimeSec: Double,
    val flightDurationSec: Double,
    val avgFlightSpeedMps: Double,
    val peakFlightSpeedMps: Double,
    val avgMagRpm: Double,
    val peakMagRpm: Double,
    val avgGyroRpm: Double,
    val peakGyroRpm: Double,
    val peakAccelG: Double,
    val quality: ThrowQualityBreakdown,
    val spatialMetrics: PreReleaseSpatialMetrics,
    val preReleasePath: List<SpatialTrajectoryPoint>,
    val diagnostics: List<String>,
) {
    val throwNumber: Int get() = throwIndex + 1

    fun toLegacyThrowAnalysisResult(): ThrowAnalysisResult = ThrowAnalysisResult(
        releaseSampleIndex = releaseIndex,
        releaseTimeSec = releaseTimeSec,
        preReleaseStartIndex = windUpStartIndex,
        landingSampleIndex = landingIndex,
        quality = quality,
        spatialMetrics = spatialMetrics,
        preReleasePath = preReleasePath,
        diagnostics = diagnostics,
    )
}

data class SessionAnalysisResult(
    val sampleRateHz: Int,
    val processedSamples: List<ProcessedSample>,
    val throws: List<DetectedThrow>,
    val sessionDurationSec: Double,
    val avgFlightSpeedMps: Double,
    val peakSpeedMps: Double,
    val avgMagRpm: Double,
    val peakMagRpm: Double,
    val peakGyroRpm: Double,
    val peakAccelG: Double,
) {
    val throwCount: Int get() = throws.size

    fun rawSamplesForThrow(
        rawSamples: List<RawTelemetrySample>,
        throwIndex: Int,
    ): List<RawTelemetrySample> {
        val detected = throws.firstOrNull { it.throwIndex == throwIndex } ?: return emptyList()
        if (rawSamples.isEmpty()) return emptyList()
        val start = detected.windUpStartIndex.coerceIn(0, rawSamples.lastIndex)
        val end = detected.landingIndex.coerceIn(start, rawSamples.lastIndex)
        return rawSamples.subList(start, end + 1)
    }

    fun processedSamplesForThrow(throwIndex: Int): List<ProcessedSample> {
        val detected = throws.firstOrNull { it.throwIndex == throwIndex } ?: return emptyList()
        if (processedSamples.isEmpty()) return emptyList()
        val start = detected.windUpStartIndex.coerceIn(0, processedSamples.lastIndex)
        val end = detected.landingIndex.coerceIn(start, processedSamples.lastIndex)
        return processedSamples.subList(start, end + 1)
    }

    fun primaryThrowOrNull(): DetectedThrow? =
        throws.maxByOrNull { it.quality.overallScore * 1000.0 + it.flightDurationSec }
}

data class ThrowAnalysisResult(
    val releaseSampleIndex: Int,
    val releaseTimeSec: Double,
    val preReleaseStartIndex: Int,
    val landingSampleIndex: Int,
    val quality: ThrowQualityBreakdown,
    val spatialMetrics: PreReleaseSpatialMetrics,
    val preReleasePath: List<SpatialTrajectoryPoint>,
    val diagnostics: List<String>,
)
