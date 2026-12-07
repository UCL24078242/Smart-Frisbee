package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Full Android-side telemetry processing pipeline:
 * 1. Lee et al. (2018) sliding-window Complex FFT magnetometer RPM(t)
 * 2. 3D unit quaternion attitude integration -> pitch, yaw, roll (deg) & gyro RPM(t)
 * 3. Multi-throw segmentation (1.0 s wind-up + release peak + catch/landing peak)
 * 4. Per-throw linear acceleration integration -> speed(t), average flight speed,
 *    and double-integrated wind-up spatial path (PreReleaseSpatialMetrics)
 */
object SessionProcessor {

    const val DEFAULT_SAMPLE_RATE_HZ: Int = 300
    private const val PRE_RELEASE_WINDOW_SEC: Double = ThrowSegmenter.WIND_UP_WINDOW_SEC
    private const val ACCEL_NOISE_DEADBAND_MPS2: Double = 0.08

    fun process(
        samples: List<RawTelemetrySample>,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    ): SessionAnalysisResult {
        val effectiveRate = if (sampleRateHz > 0) sampleRateHz else DEFAULT_SAMPLE_RATE_HZ
        if (samples.isEmpty()) {
            return SessionAnalysisResult(
                sampleRateHz = effectiveRate,
                processedSamples = emptyList(),
                throws = emptyList(),
                sessionDurationSec = 0.0,
                avgFlightSpeedMps = 0.0,
                peakSpeedMps = 0.0,
                avgMagRpm = 0.0,
                peakMagRpm = 0.0,
                peakGyroRpm = 0.0,
                peakAccelG = 0.0,
            )
        }

        val n = samples.size
        val timesSec = computeTimesSec(samples, effectiveRate)
        val gyroBias = QuaternionAttitudeEstimator.estimateGyroBias(samples)
        val sessionAttitude = QuaternionAttitudeEstimator.estimate(
            samples = samples,
            timesSec = timesSec,
            gyroBiasOverride = gyroBias,
            stationaryRealign = true,
        )
        val magRpmSeries = MagnetometerRpmEstimator.estimateRpmSeries(samples, effectiveRate)
        val windows = ThrowSegmenter.segment(samples, timesSec, effectiveRate)

        val sessionALinX = sessionAttitude.aLinXMps2.copyOf()
        val sessionALinY = sessionAttitude.aLinYMps2.copyOf()
        val sessionALinZ = sessionAttitude.aLinZMps2.copyOf()
        val sessionSpeed = DoubleArray(n)
        val sessionRoll = sessionAttitude.rollDeg.copyOf()
        val sessionPitch = sessionAttitude.pitchDeg.copyOf()
        val sessionYaw = sessionAttitude.yawDeg.copyOf()
        val throwIndexPerSample = IntArray(n) { -1 }
        val phasePerSample = Array(n) { ThrowPhase.IDLE }

        val detectedThrows = ArrayList<DetectedThrow>(windows.size)
        for (win in windows) {
            val throwSlice = samples.subList(win.windUpStartIdx, win.landingIdx + 1)
            val sliceTimes = DoubleArray(throwSlice.size) { k -> timesSec[win.windUpStartIdx + k] }

            val throwInitQ = selectThrowInitialQuaternion(
                sessionAttitude = sessionAttitude,
                windUpStartIdx = win.windUpStartIdx,
            )
            val throwAttitude = QuaternionAttitudeEstimator.estimate(
                samples = throwSlice,
                timesSec = sliceTimes,
                initialQuaternion = throwInitQ,
                gyroBiasOverride = gyroBias,
                stationaryRealign = false,
            )

            val throwDynamics = integrateThrowSpeedAndWindUpPath(
                throwSlice = throwSlice,
                sliceTimes = sliceTimes,
                attitude = throwAttitude,
                globalOffset = win.windUpStartIdx,
                releaseLocalIdx = win.releaseIdx - win.windUpStartIdx,
                releasePeakLocalIdx = win.releasePeakIdx - win.windUpStartIdx,
            )

            // Populate processed sample arrays inside this throw slice
            for (k in throwSlice.indices) {
                val gi = win.windUpStartIdx + k
                sessionALinX[gi] = throwDynamics.aLinX[k]
                sessionALinY[gi] = throwDynamics.aLinY[k]
                sessionALinZ[gi] = throwDynamics.aLinZ[k]
                sessionSpeed[gi] = throwDynamics.speedMps[k]
                sessionRoll[gi] = throwAttitude.rollDeg[k]
                sessionPitch[gi] = throwAttitude.pitchDeg[k]
                sessionYaw[gi] = throwAttitude.yawDeg[k]
                throwIndexPerSample[gi] = win.throwIndex
                phasePerSample[gi] = when {
                    gi < win.releaseIdx -> ThrowPhase.WIND_UP
                    gi < win.landingIdx -> ThrowPhase.FLIGHT
                    else -> ThrowPhase.LANDING
                }
            }

            val releaseLocalIdx = (win.releaseIdx - win.windUpStartIdx).coerceIn(0, throwSlice.lastIndex)
            val landingLocalIdx = (win.landingIdx - win.windUpStartIdx).coerceIn(releaseLocalIdx, throwSlice.lastIndex)

            val flightSpeeds = (releaseLocalIdx..landingLocalIdx).map { throwDynamics.speedMps[it] }
            val avgFlightSpeedMps = computeTimeWeightedMean(
                values = throwDynamics.speedMps,
                timesSec = sliceTimes,
                startIdx = releaseLocalIdx,
                endIdx = landingLocalIdx,
            )
            val peakFlightSpeedMps = throwDynamics.speedMps.maxOrNull() ?: 0.0

            val flightMagRpms = (win.releaseIdx..win.landingIdx).map { magRpmSeries[it] }
            val avgMagRpm = computeTimeWeightedMean(
                values = magRpmSeries,
                timesSec = timesSec,
                startIdx = win.releaseIdx,
                endIdx = win.landingIdx,
            )
            val peakMagRpm = flightMagRpms.maxOrNull() ?: 0.0

            val flightGyroRpms = (win.releaseIdx..win.landingIdx).map { abs(samples[it].gzDps - gyroBias[2]) / 6.0 }
            val avgGyroRpm = if (flightGyroRpms.isNotEmpty()) flightGyroRpms.average() else 0.0
            val peakGyroRpm = flightGyroRpms.maxOrNull() ?: 0.0
            val peakAccelG = (win.windUpStartIdx..win.landingIdx).maxOfOrNull { samples[it].accelMagG } ?: 0.0

            val quality = scoreQuality(
                throwSlice = throwSlice,
                sliceTimes = sliceTimes,
                attitude = throwAttitude,
                magRpmSlice = DoubleArray(throwSlice.size) { magRpmSeries[win.windUpStartIdx + it] },
                speedSlice = throwDynamics.speedMps,
                releaseLocalIdx = releaseLocalIdx,
                landingLocalIdx = landingLocalIdx,
                spatialMetrics = throwDynamics.spatialMetrics,
                normalizedJerk = throwDynamics.normalizedJerk,
                gyroZBias = gyroBias[2],
            )

            val diagnostics = buildDiagnostics(
                quality = quality,
                metrics = throwDynamics.spatialMetrics,
            )

            detectedThrows.add(
                DetectedThrow(
                    throwIndex = win.throwIndex,
                    windUpStartIndex = win.windUpStartIdx,
                    releasePeakIndex = win.releasePeakIdx,
                    releaseIndex = win.releaseIdx,
                    landingIndex = win.landingIdx,
                    windUpStartTimeSec = timesSec[win.windUpStartIdx],
                    releaseTimeSec = timesSec[win.releaseIdx],
                    landingTimeSec = timesSec[win.landingIdx],
                    flightDurationSec = (timesSec[win.landingIdx] - timesSec[win.releaseIdx]).coerceAtLeast(0.0),
                    avgFlightSpeedMps = avgFlightSpeedMps,
                    peakFlightSpeedMps = peakFlightSpeedMps,
                    avgMagRpm = avgMagRpm,
                    peakMagRpm = peakMagRpm,
                    avgGyroRpm = avgGyroRpm,
                    peakGyroRpm = peakGyroRpm,
                    peakAccelG = peakAccelG,
                    quality = quality,
                    spatialMetrics = throwDynamics.spatialMetrics,
                    preReleasePath = throwDynamics.preReleasePath,
                    diagnostics = diagnostics,
                )
            )
        }

        val processedSamples = ArrayList<ProcessedSample>(n)
        for (i in 0 until n) {
            val s = samples[i]
            val gzCorr = s.gzDps - gyroBias[2]
            processedSamples.add(
                ProcessedSample(
                    sampleIndex = i,
                    timestampMs = s.timestampMs,
                    timeSec = timesSec[i],
                    accelMagMps2 = s.accelMagMps2,
                    accelMagG = s.accelMagG,
                    aLinXMps2 = sessionALinX[i],
                    aLinYMps2 = sessionALinY[i],
                    aLinZMps2 = sessionALinZ[i],
                    speedMps = sessionSpeed[i],
                    rollDeg = sessionRoll[i],
                    pitchDeg = sessionPitch[i],
                    yawDeg = sessionYaw[i],
                    gyroRpm = abs(gzCorr) / 6.0,
                    signedGyroRpm = gzCorr / 6.0,
                    magRpm = magRpmSeries[i],
                    throwIndex = throwIndexPerSample[i],
                    phase = phasePerSample[i],
                )
            )
        }

        val sessionDurationSec = if (n >= 2) {
            (timesSec.last() - timesSec.first()).coerceAtLeast(0.0)
        } else {
            1.0 / effectiveRate.toDouble()
        }

        val avgFlightSpeedMps = if (detectedThrows.isNotEmpty()) {
            detectedThrows.map { it.avgFlightSpeedMps }.average()
        } else {
            0.0
        }
        val peakSpeedMps = processedSamples.maxOfOrNull { it.speedMps } ?: 0.0
        val avgMagRpm = if (detectedThrows.isNotEmpty()) {
            detectedThrows.map { it.avgMagRpm }.average()
        } else {
            val nonZero = processedSamples.filter { it.magRpm > 0.0 }.map { it.magRpm }
            if (nonZero.isNotEmpty()) nonZero.average() else 0.0
        }
        val peakMagRpm = processedSamples.maxOfOrNull { it.magRpm } ?: 0.0
        val peakGyroRpm = processedSamples.maxOfOrNull { it.gyroRpm } ?: 0.0
        val peakAccelG = processedSamples.maxOfOrNull { it.accelMagG } ?: 0.0

        return SessionAnalysisResult(
            sampleRateHz = effectiveRate,
            processedSamples = processedSamples,
            throws = detectedThrows,
            sessionDurationSec = sessionDurationSec,
            avgFlightSpeedMps = avgFlightSpeedMps,
            peakSpeedMps = peakSpeedMps,
            avgMagRpm = avgMagRpm,
            peakMagRpm = peakMagRpm,
            peakGyroRpm = peakGyroRpm,
            peakAccelG = peakAccelG,
        )
    }

    internal fun computeTimesSec(samples: List<RawTelemetrySample>, sampleRateHz: Int): DoubleArray {
        val n = samples.size
        if (n == 0) return DoubleArray(0)
        if (n == 1) return doubleArrayOf(0.0)
        val fallbackDt = 1.0 / (if (sampleRateHz > 0) sampleRateHz else DEFAULT_SAMPLE_RATE_HZ).toDouble()

        val times = DoubleArray(n)
        times[0] = 0.0
        for (i in 1 until n) {
            val rawDtMs = (samples[i].timestampMs - samples[i - 1].timestampMs) and 0xFFFFFFFFL
            val dt = if (rawDtMs in 1L..200L) rawDtMs.toDouble() / 1000.0 else fallbackDt
            times[i] = times[i - 1] + dt
        }
        return times
    }

    private fun selectThrowInitialQuaternion(
        sessionAttitude: QuaternionAttitudeEstimator.AttitudeResult,
        windUpStartIdx: Int,
    ): QuaternionAttitudeEstimator.Quaternion {
        val euler = sessionAttitude.quaternions[windUpStartIdx].toEulerDeg()
        return QuaternionAttitudeEstimator.Quaternion.fromEulerRad(
            rollRad = euler[0] * PI / 180.0,
            pitchRad = euler[1] * PI / 180.0,
            yawRad = 0.0,
        )
    }

    private data class ThrowDynamicsResult(
        val aLinX: DoubleArray,
        val aLinY: DoubleArray,
        val aLinZ: DoubleArray,
        val speedMps: DoubleArray,
        val preReleasePath: List<SpatialTrajectoryPoint>,
        val spatialMetrics: PreReleaseSpatialMetrics,
        val normalizedJerk: Double,
    )

    private fun integrateThrowSpeedAndWindUpPath(
        throwSlice: List<RawTelemetrySample>,
        sliceTimes: DoubleArray,
        attitude: QuaternionAttitudeEstimator.AttitudeResult,
        globalOffset: Int,
        releaseLocalIdx: Int,
        releasePeakLocalIdx: Int,
    ): ThrowDynamicsResult {
        val count = throwSlice.size
        val axW = attitude.aLinXMps2.copyOf()
        val ayW = attitude.aLinYMps2.copyOf()
        val azW = attitude.aLinZMps2.copyOf()

        // Remove tiny stationary bias if initial samples in wind-up window are near rest.
        val restProbeCount = min(5, count)
        val initialRest = (0 until restProbeCount).all { k ->
            hypot3(axW[k], ayW[k], azW[k]) < 0.70
        }
        val biasX = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { axW[it] } / restProbeCount else 0.0
        val biasY = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { ayW[it] } / restProbeCount else 0.0
        val biasZ = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { azW[it] } / restProbeCount else 0.0

        for (k in 0 until count) {
            axW[k] = applyDeadband(axW[k] - biasX, ACCEL_NOISE_DEADBAND_MPS2)
            ayW[k] = applyDeadband(ayW[k] - biasY, ACCEL_NOISE_DEADBAND_MPS2)
            azW[k] = applyDeadband(azW[k] - biasZ, ACCEL_NOISE_DEADBAND_MPS2)
        }

        // Integrate velocity across the entire throw slice [windUpStart..landing]
        val vxW = DoubleArray(count)
        val vyW = DoubleArray(count)
        val vzW = DoubleArray(count)
        val speed = DoubleArray(count)

        for (k in 1 until count) {
            val dt = (sliceTimes[k] - sliceTimes[k - 1]).coerceAtLeast(1e-4)
            vxW[k] = vxW[k - 1] + 0.5 * (axW[k - 1] + axW[k]) * dt
            vyW[k] = vyW[k - 1] + 0.5 * (ayW[k - 1] + ayW[k]) * dt
            vzW[k] = vzW[k - 1] + 0.5 * (azW[k - 1] + azW[k]) * dt
            speed[k] = hypot3(vxW[k], vyW[k], vzW[k])
        }

        // Double integration over the wind-up window [0 .. releaseLocalIdx] for spatial path
        val preCount = (releaseLocalIdx + 1).coerceIn(1, count)
        val pxW = DoubleArray(preCount)
        val pyW = DoubleArray(preCount)
        val pzW = DoubleArray(preCount)

        var jerkSqSum = 0.0
        var jerkSamples = 0
        var maxAccelW = 0.0
        for (k in 0 until preCount) {
            val mag = hypot3(axW[k], ayW[k], azW[k])
            if (mag > maxAccelW) maxAccelW = mag
        }

        val jerkLimitIdx = if (releasePeakLocalIdx in 1 until preCount) releasePeakLocalIdx else preCount - 1
        for (k in 1 until preCount) {
            val dt = (sliceTimes[k] - sliceTimes[k - 1]).coerceAtLeast(1e-4)
            pxW[k] = pxW[k - 1] + 0.5 * (vxW[k - 1] + vxW[k]) * dt
            pyW[k] = pyW[k - 1] + 0.5 * (vyW[k - 1] + vyW[k]) * dt
            pzW[k] = pzW[k - 1] + 0.5 * (vzW[k - 1] + vzW[k]) * dt

            if (k <= jerkLimitIdx) {
                val jx = (axW[k] - axW[k - 1]) / dt
                val jy = (ayW[k] - ayW[k - 1]) / dt
                val jz = (azW[k] - azW[k - 1]) / dt
                jerkSqSum += jx * jx + jy * jy + jz * jz
                jerkSamples++
            }
        }

        val lastPre = preCount - 1
        val horizSpeedEnd = hypot(vxW[lastPre], vyW[lastPre])
        val horizDispEnd = hypot(pxW[lastPre], pyW[lastPre])
        val throwHeadingRad = when {
            horizSpeedEnd >= 0.50 -> atan2(vyW[lastPre], vxW[lastPre])
            horizDispEnd >= 0.05 -> atan2(pyW[lastPre], pxW[lastPre])
            else -> 0.0
        }

        val cosH = cos(-throwHeadingRad)
        val sinH = sin(-throwHeadingRad)

        val points = ArrayList<SpatialTrajectoryPoint>(preCount)
        val releaseTimeSec = sliceTimes[lastPre]
        var pathLengthM = 0.0
        var minZ = Double.POSITIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY

        for (k in 0 until preCount) {
            val xf = cosH * pxW[k] - sinH * pyW[k]
            val yl = sinH * pxW[k] + cosH * pyW[k]
            val zu = pzW[k]

            val vxf = cosH * vxW[k] - sinH * vyW[k]
            val vyl = sinH * vxW[k] + cosH * vyW[k]
            val vzu = vzW[k]
            val spd = hypot3(vxf, vyl, vzu)

            if (k > 0) {
                val prev = points[k - 1]
                pathLengthM += hypot3(xf - prev.xForwardM, yl - prev.yLeftM, zu - prev.zUpM)
            }
            if (zu < minZ) minZ = zu
            if (zu > maxZ) maxZ = zu

            points.add(
                SpatialTrajectoryPoint(
                    sampleIndex = globalOffset + k,
                    timeSec = sliceTimes[k],
                    timeBeforeReleaseSec = sliceTimes[k] - releaseTimeSec,
                    xForwardM = xf,
                    yLeftM = yl,
                    zUpM = zu,
                    vxForwardMps = vxf,
                    vyLeftMps = vyl,
                    vzUpMps = vzu,
                    speedMps = spd,
                    rollDeg = attitude.rollDeg[k],
                    pitchDeg = attitude.pitchDeg[k],
                    spinDps = throwSlice[k].gzDps - attitude.gyroBiasDps[2],
                )
            )
        }

        val windowDurationSec = (sliceTimes[lastPre] - sliceTimes[0]).coerceAtLeast(0.0)
        val isWindowTruncated = windowDurationSec < PRE_RELEASE_WINDOW_SEC - 0.05

        val releasePoint = points.last()

        // Disc normal in canonical throw frame at release via quaternion
        val qRel = attitude.quaternions[lastPre]
        val normalW = qRel.rotateVector(0.0, 0.0, 1.0)
        val nForward = cosH * normalW[0] - sinH * normalW[1]
        val nLeft = sinH * normalW[0] + cosH * normalW[1]
        val nUp = normalW[2]

        val absNUp = abs(nUp).coerceAtLeast(1e-3)
        val releaseBankAngleDeg = atan2(nLeft, absNUp) * 180.0 / PI
        val releaseNoseAngleDeg = atan2(-nForward, absNUp) * 180.0 / PI

        val rmsJerk = if (jerkSamples > 0) sqrt(jerkSqSum / jerkSamples.toDouble()) else 0.0
        val denomScale = (maxAccelW / max(windowDurationSec, 0.25)).coerceAtLeast(1.0)
        val normalizedJerk = (rmsJerk / denomScale).coerceAtLeast(0.0)

        val metrics = PreReleaseSpatialMetrics(
            windowDurationSec = windowDurationSec,
            isWindowTruncated = isWindowTruncated,
            pathLengthM = pathLengthM,
            netForwardM = releasePoint.xForwardM - points.first().xForwardM,
            netLateralM = releasePoint.yLeftM - points.first().yLeftM,
            verticalLiftM = if (minZ.isFinite() && maxZ.isFinite()) (maxZ - minZ) else 0.0,
            releaseHeightDeltaM = releasePoint.zUpM - points.first().zUpM,
            releaseBankAngleDeg = releaseBankAngleDeg,
            releaseNoseAngleDeg = releaseNoseAngleDeg,
            releaseUpDot = nUp,
            releaseSpinDps = throwSlice[lastPre].gzDps - attitude.gyroBiasDps[2],
        )

        return ThrowDynamicsResult(
            aLinX = axW,
            aLinY = ayW,
            aLinZ = azW,
            speedMps = speed,
            preReleasePath = points,
            spatialMetrics = metrics,
            normalizedJerk = normalizedJerk,
        )
    }

    private fun scoreQuality(
        throwSlice: List<RawTelemetrySample>,
        sliceTimes: DoubleArray,
        attitude: QuaternionAttitudeEstimator.AttitudeResult,
        magRpmSlice: DoubleArray,
        speedSlice: DoubleArray,
        releaseLocalIdx: Int,
        landingLocalIdx: Int,
        spatialMetrics: PreReleaseSpatialMetrics,
        normalizedJerk: Double,
        gyroZBias: Double,
    ): ThrowQualityBreakdown {
        val postStart = (releaseLocalIdx + 5).coerceAtMost(landingLocalIdx)
        val postEndTargetSec = sliceTimes[releaseLocalIdx] + 1.5
        var postEnd = postStart
        while (postEnd < landingLocalIdx && sliceTimes[postEnd + 1] <= postEndTargetSec) {
            postEnd++
        }
        val wobbleRmsDeg = computePostReleaseWobbleRms(attitude, postStart, postEnd)
        val stabilityScore = linearScore(wobbleRmsDeg, bestVal = 2.0, worstVal = 22.0)

        val spinWindowEndSec = sliceTimes[releaseLocalIdx] + 0.50
        val spinSamples = ArrayList<Double>()
        for (i in releaseLocalIdx..landingLocalIdx) {
            if (sliceTimes[i] > spinWindowEndSec) break
            val gyroRpm = abs(throwSlice[i].gzDps - gyroZBias) / 6.0
            val effectiveRpm = if (magRpmSlice[i] > 30.0) magRpmSlice[i] else gyroRpm
            spinSamples.add(effectiveRpm)
        }
        val releaseSpinRpm = if (spinSamples.isNotEmpty()) {
            spinSamples.sorted()[spinSamples.size / 2]
        } else {
            abs(spatialMetrics.releaseSpinDps) / 6.0
        }
        val spinScore = piecewiseScore(
            value = releaseSpinRpm,
            anchors = doubleArrayOf(60.0, 200.0, 350.0, 500.0, 620.0),
            scores = doubleArrayOf(0.0, 35.0, 68.0, 88.0, 100.0),
        )

        val releaseSpeedMps = speedSlice.slice(0..min(landingLocalIdx, releaseLocalIdx + 10))
            .maxOrNull()?.coerceIn(0.0, 45.0) ?: 0.0
        val speedScore = piecewiseScore(
            value = releaseSpeedMps,
            anchors = doubleArrayOf(2.0, 6.0, 11.0, 16.0, 22.0),
            scores = doubleArrayOf(0.0, 35.0, 68.0, 88.0, 100.0),
        )

        val smoothnessScore = linearScore(normalizedJerk, bestVal = 4.0, worstVal = 24.0)

        val overall = (
            0.35 * stabilityScore +
                0.25 * spinScore +
                0.20 * speedScore +
                0.20 * smoothnessScore
            ).roundToInt().coerceIn(0, 100)

        val tier = when {
            overall >= 85 -> QualityTier.EXCELLENT
            overall >= 70 -> QualityTier.GOOD
            overall >= 50 -> QualityTier.FAIR
            else -> QualityTier.NEEDS_WORK
        }

        return ThrowQualityBreakdown(
            overallScore = overall,
            tier = tier,
            stabilityScore = stabilityScore,
            spinScore = spinScore,
            speedScore = speedScore,
            smoothnessScore = smoothnessScore,
            wobbleRmsDeg = wobbleRmsDeg,
            releaseSpinRpm = releaseSpinRpm,
            releaseSpeedMps = releaseSpeedMps,
            normalizedJerk = normalizedJerk,
        )
    }

    private fun computePostReleaseWobbleRms(
        attitude: QuaternionAttitudeEstimator.AttitudeResult,
        startIdx: Int,
        endIdx: Int,
    ): Double {
        if (endIdx - startIdx < 4) return 0.0
        val count = endIdx - startIdx + 1

        val nx = DoubleArray(count)
        val ny = DoubleArray(count)
        val nz = DoubleArray(count)
        var meanX = 0.0
        var meanY = 0.0
        var meanZ = 0.0
        for (k in 0 until count) {
            val nw = attitude.quaternions[startIdx + k].rotateVector(0.0, 0.0, 1.0)
            nx[k] = nw[0]
            ny[k] = nw[1]
            nz[k] = nw[2]
            meanX += nw[0]
            meanY += nw[1]
            meanZ += nw[2]
        }
        meanX /= count
        meanY /= count
        meanZ /= count
        val meanNorm = hypot3(meanX, meanY, meanZ).coerceAtLeast(1e-6)
        meanX /= meanNorm
        meanY /= meanNorm
        meanZ /= meanNorm

        var sumSqAngleDeg = 0.0
        for (k in 0 until count) {
            val dot = (nx[k] * meanX + ny[k] * meanY + nz[k] * meanZ).coerceIn(-1.0, 1.0)
            val angleDeg = acos(dot) * 180.0 / PI
            sumSqAngleDeg += angleDeg * angleDeg
        }
        return sqrt(sumSqAngleDeg / count)
    }

    private fun buildDiagnostics(
        quality: ThrowQualityBreakdown,
        metrics: PreReleaseSpatialMetrics,
    ): List<String> {
        val tips = ArrayList<String>(4)
        if (metrics.isWindowTruncated) {
            tips.add(
                String.format(
                    Locale.US,
                    "Pre-release capture was %.2f s (< 1.00 s before release); spatial path starts at trigger.",
                    metrics.windowDurationSec,
                )
            )
        }
        if (quality.wobbleRmsDeg > 9.0) {
            tips.add(
                String.format(
                    Locale.US,
                    "High post-release wobble (±%.1f° RMS) — tighten rim grip and follow through cleanly on one plane.",
                    quality.wobbleRmsDeg,
                )
            )
        } else if (quality.stabilityScore >= 85) {
            tips.add(
                String.format(
                    Locale.US,
                    "Very clean flight plane with minimal flutter (±%.1f° RMS wobble).",
                    quality.wobbleRmsDeg,
                )
            )
        }
        if (quality.spinScore < 65) {
            tips.add(
                String.format(
                    Locale.US,
                    "Low spin rate (%.0f RPM) — add more wrist snap at release for gyroscopic stability.",
                    quality.releaseSpinRpm,
                )
            )
        }
        if (quality.smoothnessScore < 65) {
            tips.add("Abrupt or jerky pull-through before release — focus on a smooth, continuous acceleration curve.")
        }
        if (metrics.releaseUpDot >= 0.45 && abs(metrics.releaseNoseAngleDeg) > 12.0) {
            val dir = if (metrics.releaseNoseAngleDeg > 0) "nose-up" else "nose-down"
            tips.add(
                String.format(
                    Locale.US,
                    "Released %.1f° %s — level the leading edge at release for flatter carry.",
                    abs(metrics.releaseNoseAngleDeg),
                    dir,
                )
            )
        }
        if (tips.isEmpty()) {
            tips.add("Balanced release speed, strong spin, and smooth pre-release mechanics.")
        }
        return tips.take(3)
    }

    private fun computeTimeWeightedMean(
        values: DoubleArray,
        timesSec: DoubleArray,
        startIdx: Int,
        endIdx: Int,
    ): Double {
        if (endIdx < startIdx) return 0.0
        if (startIdx == endIdx) return values[startIdx]
        var integral = 0.0
        var totalDt = 0.0
        for (i in (startIdx + 1)..endIdx) {
            val dt = (timesSec[i] - timesSec[i - 1]).coerceAtLeast(1e-4)
            integral += 0.5 * (values[i - 1] + values[i]) * dt
            totalDt += dt
        }
        return if (totalDt > 0.0) integral / totalDt else values[startIdx]
    }

    private fun hypot3(x: Double, y: Double, z: Double): Double =
        sqrt(x * x + y * y + z * z)

    private fun applyDeadband(value: Double, deadband: Double): Double =
        if (abs(value) < deadband) 0.0 else value

    private fun linearScore(value: Double, bestVal: Double, worstVal: Double): Int {
        if (!value.isFinite()) return 0
        if (value <= bestVal) return 100
        if (value >= worstVal) return 0
        val frac = (worstVal - value) / (worstVal - bestVal)
        return (frac * 100.0).roundToInt().coerceIn(0, 100)
    }

    private fun piecewiseScore(
        value: Double,
        anchors: DoubleArray,
        scores: DoubleArray,
    ): Int {
        if (!value.isFinite()) return 0
        if (value <= anchors.first()) return scores.first().roundToInt()
        if (value >= anchors.last()) return scores.last().roundToInt()
        for (i in 0 until anchors.lastIndex) {
            if (value <= anchors[i + 1]) {
                val frac = (value - anchors[i]) / (anchors[i + 1] - anchors[i])
                return (scores[i] + frac * (scores[i + 1] - scores[i])).roundToInt().coerceIn(0, 100)
            }
        }
        return scores.last().roundToInt()
    }
}
