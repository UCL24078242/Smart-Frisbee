package com.smartfrisbee.telemetry.analysis

enum class ThrowerHandedness(val label: String, val shortLabel: String) {
    RIGHT("Right-Handed", "RH"),
    LEFT("Left-Handed", "LH"),
}

enum class ThrowType(val label: String, val shortLabel: String) {
    BACKHAND("Backhand", "Backhand"),
    FOREHAND("Forehand (Flick)", "Forehand"),
    HAMMER("Hammer (Overhead)", "Hammer"),
    UNKNOWN("Unclassified", "Unknown"),
}

enum class ReleaseShape(val label: String, val shortLabel: String) {
    FLAT("Flat", "Flat"),
    INSIDE_OUT("Inside-Out (IO)", "IO"),
    OUTSIDE_IN("Outside-In (OI)", "OI"),
    INVERTED("Inverted", "Inverted"),
}

enum class QualityTier(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    NEEDS_WORK("Needs Work"),
}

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

data class ThrowAnalysisResult(
    val throwType: ThrowType,
    val releaseShape: ReleaseShape,
    val handedness: ThrowerHandedness,
    val confidence: Double,
    val releaseSampleIndex: Int,
    val releaseTimeSec: Double,
    val preReleaseStartIndex: Int,
    val landingSampleIndex: Int,
    val quality: ThrowQualityBreakdown,
    val spatialMetrics: PreReleaseSpatialMetrics,
    val preReleasePath: List<SpatialTrajectoryPoint>,
    val diagnostics: List<String>,
) {
    fun toSummaryBadge(): ThrowSummaryBadge = ThrowSummaryBadge(
        throwType = throwType,
        releaseShape = releaseShape,
        qualityScore = quality.overallScore,
        qualityTier = quality.tier,
        confidence = confidence,
    )
}

data class ThrowSummaryBadge(
    val throwType: ThrowType,
    val releaseShape: ReleaseShape,
    val qualityScore: Int,
    val qualityTier: QualityTier,
    val confidence: Double,
)
