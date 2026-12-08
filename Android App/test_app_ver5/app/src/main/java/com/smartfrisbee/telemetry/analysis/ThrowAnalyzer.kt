package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object ThrowAnalyzer {

    fun analyze(
        samples: List<RawTelemetrySample>,
        sampleRateHz: Int = SessionProcessor.DEFAULT_SAMPLE_RATE_HZ,
    ): ThrowAnalysisResult {
        if (samples.isEmpty()) {
            return emptyAnalysisResult()
        }
        val session = SessionProcessor.process(
            samples = samples,
            sampleRateHz = sampleRateHz,
        )
        return session.primaryThrowOrNull()?.toLegacyThrowAnalysisResult()
            ?: emptyAnalysisResult()
    }

    fun analyzeSession(
        samples: List<RawTelemetrySample>,
        sampleRateHz: Int = SessionProcessor.DEFAULT_SAMPLE_RATE_HZ,
    ): SessionAnalysisResult = SessionProcessor.process(
        samples = samples,
        sampleRateHz = sampleRateHz,
    )

    internal fun bodyToWorld(
        vx: Double,
        vy: Double,
        vz: Double,
        rollDeg: Double,
        pitchDeg: Double,
        yawDeg: Double,
    ): DoubleArray {
        val phi = rollDeg * PI / 180.0
        val theta = pitchDeg * PI / 180.0
        val psi = yawDeg * PI / 180.0

        val cPhi = cos(phi)
        val sPhi = sin(phi)
        val cTheta = cos(theta)
        val sTheta = sin(theta)
        val cPsi = cos(psi)
        val sPsi = sin(psi)

        val x1 = vx
        val y1 = cPhi * vy - sPhi * vz
        val z1 = sPhi * vy + cPhi * vz

        val x2 = cTheta * x1 + sTheta * z1
        val y2 = y1
        val z2 = -sTheta * x1 + cTheta * z1

        val xw = cPsi * x2 - sPsi * y2
        val yw = sPsi * x2 + cPsi * y2
        val zw = z2

        return doubleArrayOf(xw, yw, zw)
    }

    internal fun worldToBody(
        xw: Double,
        yw: Double,
        zw: Double,
        rollDeg: Double,
        pitchDeg: Double,
        yawDeg: Double,
    ): DoubleArray {
        val phi = rollDeg * PI / 180.0
        val theta = pitchDeg * PI / 180.0
        val psi = yawDeg * PI / 180.0

        val cPhi = cos(phi)
        val sPhi = sin(phi)
        val cTheta = cos(theta)
        val sTheta = sin(theta)
        val cPsi = cos(psi)
        val sPsi = sin(psi)

        val x1 = cPsi * xw + sPsi * yw
        val y1 = -sPsi * xw + cPsi * yw
        val z1 = zw

        val x2 = cTheta * x1 - sTheta * z1
        val y2 = y1
        val z2 = sTheta * x1 + cTheta * z1

        val xb = x2
        val yb = cPhi * y2 + sPhi * z2
        val zb = -sPhi * y2 + cPhi * z2

        return doubleArrayOf(xb, yb, zb)
    }

    private fun emptyAnalysisResult(): ThrowAnalysisResult {
        val zeroQuality = ThrowQualityBreakdown(
            overallScore = 0,
            tier = QualityTier.NEEDS_WORK,
            stabilityScore = 0,
            spinScore = 0,
            speedScore = 0,
            smoothnessScore = 0,
            wobbleRmsDeg = 0.0,
            releaseSpinRpm = 0.0,
            releaseSpeedMps = 0.0,
            normalizedJerk = 0.0,
        )
        val zeroMetrics = PreReleaseSpatialMetrics(
            windowDurationSec = 0.0,
            isWindowTruncated = true,
            pathLengthM = 0.0,
            netForwardM = 0.0,
            netLateralM = 0.0,
            verticalLiftM = 0.0,
            releaseHeightDeltaM = 0.0,
            releaseBankAngleDeg = 0.0,
            releaseNoseAngleDeg = 0.0,
            releaseUpDot = 1.0,
            releaseSpinDps = 0.0,
        )
        return ThrowAnalysisResult(
            releaseSampleIndex = 0,
            releaseTimeSec = 0.0,
            preReleaseStartIndex = 0,
            landingSampleIndex = 0,
            quality = zeroQuality,
            spatialMetrics = zeroMetrics,
            preReleasePath = emptyList(),
            diagnostics = listOf("No throw detected in telemetry samples."),
        )
    }
}
