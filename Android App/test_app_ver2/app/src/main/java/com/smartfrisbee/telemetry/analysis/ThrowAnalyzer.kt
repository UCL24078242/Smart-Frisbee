package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.TelemetrySample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object ThrowAnalyzer {

    private const val PRE_RELEASE_WINDOW_SEC = 1.0
    private const val DEFAULT_SAMPLE_RATE_HZ = 100
    private const val ACCEL_NOISE_DEADBAND_MPS2 = 0.08
    private const val MIN_THROW_ACCEL_MPS2 = 2.2
    private const val MIN_THROW_SPIN_DPS = 60.0
    private const val MIN_THROW_SPEED_MPS = 1.5

    private data class FlightEvents(
        val landingIdx: Int,
        val peakAccelIdx: Int,
        val releaseIdx: Int,
        val preReleaseStartIdx: Int,
    )

    private data class IntegratedPathResult(
        val points: List<SpatialTrajectoryPoint>,
        val metrics: PreReleaseSpatialMetrics,
        val pullLateralSweepM: Double,
        val integratedReleaseSpeedMps: Double,
        val normalizedJerk: Double,
    )

    private data class ClassificationOutcome(
        val throwType: ThrowType,
        val releaseShape: ReleaseShape,
        val confidence: Double,
    )

    fun analyze(
        samples: List<TelemetrySample>,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        handedness: ThrowerHandedness = ThrowerHandedness.RIGHT,
    ): ThrowAnalysisResult {
        if (samples.isEmpty()) {
            return emptyAnalysisResult(handedness)
        }

        val timesSec = computeTimesSec(samples, sampleRateHz)
        val events = detectFlightEvents(samples, timesSec)
        val integrated = integratePreReleasePath(samples, timesSec, events)

        val peakAccel = (0..events.landingIdx).maxOfOrNull { idx ->
            accelMagnitude(samples[idx])
        } ?: 0.0
        val peakSpin = (0..events.landingIdx).maxOfOrNull { idx ->
            abs(effectiveSpinDps(samples[idx]))
        } ?: 0.0
        val peakSpeed = (0..events.landingIdx).maxOfOrNull { idx ->
            samples[idx].speedMps
        } ?: 0.0

        val isRealThrow = samples.size >= 8 && (
            peakAccel >= MIN_THROW_ACCEL_MPS2 ||
                peakSpin >= MIN_THROW_SPIN_DPS ||
                peakSpeed >= MIN_THROW_SPEED_MPS
            )

        val classification = if (!isRealThrow) {
            ClassificationOutcome(
                throwType = ThrowType.UNKNOWN,
                releaseShape = ReleaseShape.FLAT,
                confidence = 0.25,
            )
        } else {
            classifyThrow(
                metrics = integrated.metrics,
                pullLateralSweepM = integrated.pullLateralSweepM,
                handedness = handedness,
            )
        }

        val quality = scoreQuality(
            samples = samples,
            timesSec = timesSec,
            events = events,
            integrated = integrated,
            isRealThrow = isRealThrow,
        )

        val diagnostics = buildDiagnostics(
            classification = classification,
            quality = quality,
            metrics = integrated.metrics,
            isRealThrow = isRealThrow,
        )

        return ThrowAnalysisResult(
            throwType = classification.throwType,
            releaseShape = classification.releaseShape,
            handedness = handedness,
            confidence = classification.confidence,
            releaseSampleIndex = events.releaseIdx,
            releaseTimeSec = timesSec[events.releaseIdx],
            preReleaseStartIndex = events.preReleaseStartIdx,
            landingSampleIndex = events.landingIdx,
            quality = quality,
            spatialMetrics = integrated.metrics,
            preReleasePath = integrated.points,
            diagnostics = diagnostics,
        )
    }

    private fun computeTimesSec(samples: List<TelemetrySample>, sampleRateHz: Int): DoubleArray {
        val n = samples.size
        if (n == 1) return doubleArrayOf(0.0)
        val fallbackDt = 1.0 / (if (sampleRateHz > 0) sampleRateHz else DEFAULT_SAMPLE_RATE_HZ).toDouble()

        val times = DoubleArray(n)
        times[0] = 0.0
        for (i in 1 until n) {
            val rawDtMs = samples[i].timestampMs - samples[i - 1].timestampMs
            val dt = if (rawDtMs in 1L..200L) rawDtMs / 1000.0 else fallbackDt
            times[i] = times[i - 1] + dt
        }
        return times
    }

    private fun detectFlightEvents(
        samples: List<TelemetrySample>,
        timesSec: DoubleArray,
    ): FlightEvents {
        val n = samples.size
        if (n == 1) {
            return FlightEvents(landingIdx = 0, peakAccelIdx = 0, releaseIdx = 0, preReleaseStartIdx = 0)
        }

        // 1. Strip trailing stationary/ZUPT samples so landing impact or ground rest is excluded.
        var landingIdx = n - 1
        while (landingIdx > 0) {
            val s = samples[landingIdx]
            val staticSample = s.isZuptActive || (
                s.speedMps < 0.30 &&
                    abs(effectiveSpinDps(s)) < 30.0 &&
                    accelMagnitude(s) < 0.60
                )
            if (!staticSample) break
            landingIdx--
        }
        if (landingIdx < 1) {
            landingIdx = n - 1
        }

        val aMag = DoubleArray(n) { accelMagnitude(samples[it]) }
        val spinMag = DoubleArray(n) { abs(effectiveSpinDps(samples[it])) }
        val aSmooth = smooth3(aMag)
        val spinSmooth = smooth3(spinMag)

        // 2. Anchor search around the earliest sustained high-spin free-flight entry so neither early wind-up
        //    nor late ground-impact spikes hijack peakAccelIdx / releaseIdx.
        val maxSpin = (0..landingIdx).maxOfOrNull { spinSmooth[it] } ?: 0.0
        var spinFlightIdx = -1
        if (maxSpin >= 150.0) {
            val highThresh = max(150.0, 0.70 * maxSpin)
            val holdThresh = max(120.0, 0.55 * maxSpin)
            for (i in 0..landingIdx) {
                if (spinSmooth[i] >= highThresh) {
                    var j = i
                    while (j < landingIdx && (timesSec[j] - timesSec[i]) < 0.08 && spinSmooth[j] >= holdThresh) {
                        j++
                    }
                    if ((timesSec[j] - timesSec[i]) >= 0.08 && spinSmooth[j] >= holdThresh) {
                        spinFlightIdx = i
                        break
                    }
                }
            }
        }

        val searchStartIdx: Int
        val searchEndIdx: Int
        if (spinFlightIdx >= 0) {
            val startLimitSec = timesSec[spinFlightIdx] - 0.35
            var sIdx = spinFlightIdx
            while (sIdx > 0 && timesSec[sIdx - 1] >= startLimitSec) {
                sIdx--
            }
            val endLimitSec = timesSec[spinFlightIdx] + 0.10
            var eIdx = spinFlightIdx
            while (eIdx < landingIdx && timesSec[eIdx + 1] <= endLimitSec) {
                eIdx++
            }
            searchStartIdx = sIdx.coerceIn(0, landingIdx)
            searchEndIdx = eIdx.coerceIn(searchStartIdx, landingIdx)
        } else {
            searchStartIdx = 0
            searchEndIdx = ((landingIdx * 7) / 10).coerceIn(0, landingIdx)
        }

        var peakAccelIdx = searchStartIdx
        var peakAccelVal = -1.0
        for (i in searchStartIdx..searchEndIdx) {
            if (aSmooth[i] > peakAccelVal) {
                peakAccelVal = aSmooth[i]
                peakAccelIdx = i
            }
        }

        // 3. Walk forward from peak acceleration up to +0.20 s to locate release (end of throwing impulse).
        val dropThreshold = max(4.0, 0.45 * peakAccelVal)
        val releaseSearchLimitSec = timesSec[peakAccelIdx] + 0.20
        var releaseIdx = -1
        for (i in peakAccelIdx..landingIdx) {
            if (timesSec[i] > releaseSearchLimitSec) break
            if (i > peakAccelIdx && aSmooth[i] <= dropThreshold) {
                releaseIdx = i
                break
            }
        }

        if (releaseIdx < 0) {
            releaseIdx = if (spinFlightIdx >= 0) spinFlightIdx else peakAccelIdx
        }
        releaseIdx = releaseIdx.coerceIn(0, landingIdx)

        // 4. Pre-release 1-second window [max(t_0, t_release - 1.0 s), t_release].
        val windowStartTargetSec = max(timesSec[0], timesSec[releaseIdx] - PRE_RELEASE_WINDOW_SEC)
        var preReleaseStartIdx = 0
        while (preReleaseStartIdx < releaseIdx && timesSec[preReleaseStartIdx] < windowStartTargetSec - 1e-9) {
            preReleaseStartIdx++
        }

        return FlightEvents(
            landingIdx = landingIdx,
            peakAccelIdx = peakAccelIdx,
            releaseIdx = releaseIdx,
            preReleaseStartIdx = preReleaseStartIdx,
        )
    }

    private fun integratePreReleasePath(
        samples: List<TelemetrySample>,
        timesSec: DoubleArray,
        events: FlightEvents,
    ): IntegratedPathResult {
        val startIdx = events.preReleaseStartIdx
        val endIdx = events.releaseIdx
        val count = (endIdx - startIdx + 1).coerceAtLeast(1)

        // Unwrap yaw continuously across the pre-release window.
        val yawUnwrapped = DoubleArray(count)
        yawUnwrapped[0] = samples[startIdx].yawDeg
        for (k in 1 until count) {
            val prevRaw = samples[startIdx + k - 1].yawDeg
            val currRaw = samples[startIdx + k].yawDeg
            yawUnwrapped[k] = yawUnwrapped[k - 1] + wrapAngle180(currRaw - prevRaw)
        }
        val yawZero = yawUnwrapped[0]

        // Rotate body-frame linear acceleration into world frame: R_z(yaw_rel) * R_y(pitch) * R_x(roll) * a_body.
        val axW = DoubleArray(count)
        val ayW = DoubleArray(count)
        val azW = DoubleArray(count)
        for (k in 0 until count) {
            val s = samples[startIdx + k]
            val worldVec = bodyToWorld(
                vx = s.aLinXMps2,
                vy = s.aLinYMps2,
                vz = s.aLinZMps2,
                rollDeg = s.rollDeg,
                pitchDeg = s.pitchDeg,
                yawDeg = yawUnwrapped[k] - yawZero,
            )
            axW[k] = worldVec[0]
            ayW[k] = worldVec[1]
            azW[k] = worldVec[2]
        }

        // Remove tiny stationary bias if initial samples in window are at rest.
        val restProbeCount = min(3, count)
        val initialRest = (0 until restProbeCount).all { k ->
            hypot3(axW[k], ayW[k], azW[k]) < 0.50
        }
        val biasX = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { axW[it] } / restProbeCount else 0.0
        val biasY = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { ayW[it] } / restProbeCount else 0.0
        val biasZ = if (initialRest && restProbeCount > 0) (0 until restProbeCount).sumOf { azW[it] } / restProbeCount else 0.0

        for (k in 0 until count) {
            axW[k] = applyDeadband(axW[k] - biasX, ACCEL_NOISE_DEADBAND_MPS2)
            ayW[k] = applyDeadband(ayW[k] - biasY, ACCEL_NOISE_DEADBAND_MPS2)
            azW[k] = applyDeadband(azW[k] - biasZ, ACCEL_NOISE_DEADBAND_MPS2)
        }

        // Double trapezoidal integration: a_w -> v_w -> p_w.
        val vxW = DoubleArray(count)
        val vyW = DoubleArray(count)
        val vzW = DoubleArray(count)
        val pxW = DoubleArray(count)
        val pyW = DoubleArray(count)
        val pzW = DoubleArray(count)

        var jerkSqSum = 0.0
        var jerkSamples = 0
        var maxAccelW = 0.0
        for (k in 0 until count) {
            val mag = hypot3(axW[k], ayW[k], azW[k])
            if (mag > maxAccelW) maxAccelW = mag
        }

        val jerkLimitIdx = if (events.peakAccelIdx > startIdx) events.peakAccelIdx else endIdx
        for (k in 1 until count) {
            val dt = (timesSec[startIdx + k] - timesSec[startIdx + k - 1]).coerceAtLeast(1e-4)
            vxW[k] = vxW[k - 1] + 0.5 * (axW[k - 1] + axW[k]) * dt
            vyW[k] = vyW[k - 1] + 0.5 * (ayW[k - 1] + ayW[k]) * dt
            vzW[k] = vzW[k - 1] + 0.5 * (azW[k - 1] + azW[k]) * dt

            pxW[k] = pxW[k - 1] + 0.5 * (vxW[k - 1] + vxW[k]) * dt
            pyW[k] = pyW[k - 1] + 0.5 * (vyW[k - 1] + vyW[k]) * dt
            pzW[k] = pzW[k - 1] + 0.5 * (vzW[k - 1] + vzW[k]) * dt

            if (startIdx + k <= jerkLimitIdx) {
                val jx = (axW[k] - axW[k - 1]) / dt
                val jy = (ayW[k] - ayW[k - 1]) / dt
                val jz = (azW[k] - azW[k - 1]) / dt
                jerkSqSum += jx * jx + jy * jy + jz * jz
                jerkSamples++
            }
        }

        val last = count - 1
        val horizSpeedEnd = hypot(vxW[last], vyW[last])
        val horizDispEnd = hypot(pxW[last], pyW[last])
        val throwHeadingRad = when {
            horizSpeedEnd >= 0.50 -> atan2(vyW[last], vxW[last])
            horizDispEnd >= 0.05 -> atan2(pyW[last], pxW[last])
            else -> 0.0
        }

        val cosH = cos(-throwHeadingRad)
        val sinH = sin(-throwHeadingRad)

        val points = ArrayList<SpatialTrajectoryPoint>(count)
        val releaseTimeSec = timesSec[endIdx]
        var pathLengthM = 0.0
        var minZ = Double.POSITIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY

        for (k in 0 until count) {
            val idx = startIdx + k
            val s = samples[idx]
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
                    sampleIndex = idx,
                    timeSec = timesSec[idx],
                    timeBeforeReleaseSec = timesSec[idx] - releaseTimeSec,
                    xForwardM = xf,
                    yLeftM = yl,
                    zUpM = zu,
                    vxForwardMps = vxf,
                    vyLeftMps = vyl,
                    vzUpMps = vzu,
                    speedMps = spd,
                    rollDeg = s.rollDeg,
                    pitchDeg = s.pitchDeg,
                    spinDps = effectiveSpinDps(s),
                )
            )
        }

        val windowDurationSec = (timesSec[endIdx] - timesSec[startIdx]).coerceAtLeast(0.0)
        val isWindowTruncated = timesSec[endIdx] - timesSec[0] < PRE_RELEASE_WINDOW_SEC - 0.05

        // Measure signed lateral sweep over the final acceleration phase ([-0.45 s, 0.0 s]).
        val pullTargetTime = -min(0.45, 0.55 * windowDurationSec)
        val pullStartPoint = points.firstOrNull { it.timeBeforeReleaseSec >= pullTargetTime } ?: points.first()
        val releasePoint = points.last()
        val pullLateralSweepM = releasePoint.yLeftM - pullStartPoint.yLeftM

        // Disc normal in canonical throw frame at release: R_heading(-H) * R_z(yaw_rel) * R_y(pitch) * R_x(roll) * [0, 0, 1]^T
        val relSample = samples[endIdx]
        val normalW = bodyToWorld(
            vx = 0.0,
            vy = 0.0,
            vz = 1.0,
            rollDeg = relSample.rollDeg,
            pitchDeg = relSample.pitchDeg,
            yawDeg = yawUnwrapped[last] - yawZero,
        )
        val nForward = cosH * normalW[0] - sinH * normalW[1]
        val nLeft = sinH * normalW[0] + cosH * normalW[1]
        val nUp = normalW[2]

        val absNUp = abs(nUp).coerceAtLeast(1e-3)
        // +bank = left edge down (normal tilts left +Y), -bank = right edge down.
        val releaseBankAngleDeg = atan2(nLeft, absNUp) * 180.0 / PI
        // +nose = nose up (normal tilts backward -X).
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
            releaseSpinDps = effectiveSpinDps(relSample),
        )

        return IntegratedPathResult(
            points = points,
            metrics = metrics,
            pullLateralSweepM = pullLateralSweepM,
            integratedReleaseSpeedMps = releasePoint.speedMps,
            normalizedJerk = normalizedJerk,
        )
    }

    private fun classifyThrow(
        metrics: PreReleaseSpatialMetrics,
        pullLateralSweepM: Double,
        handedness: ThrowerHandedness,
    ): ClassificationOutcome {
        val handSign = if (handedness == ThrowerHandedness.RIGHT) 1.0 else -1.0

        // 1. Hammer (Overhead): disc inverted or nearly vertical with upward lift at release.
        val isHammer = metrics.releaseUpDot < 0.15 ||
            (metrics.verticalLiftM > 0.30 && metrics.releaseUpDot < 0.45) ||
            (metrics.releaseHeightDeltaM > 0.35 && metrics.releaseUpDot < 0.55)

        if (isHammer) {
            val invStrength = ((0.45 - metrics.releaseUpDot) / 0.90).coerceIn(0.1, 1.0)
            val liftBonus = (metrics.verticalLiftM / 0.60).coerceIn(0.0, 0.25)
            val confidence = (0.58 + 0.30 * invStrength + 0.10 * liftBonus).coerceIn(0.45, 0.98)
            return ClassificationOutcome(
                throwType = ThrowType.HAMMER,
                releaseShape = ReleaseShape.INVERTED,
                confidence = confidence,
            )
        }

        // 2. Backhand vs Forehand using spin direction + 1-second spatial sweep geometry.
        // For Right-Handed (+1):
        //   Backhand: CW spin (releaseSpinDps < 0) and cross-body left-to-right pull (sweep < 0).
        //   Forehand: CCW spin (releaseSpinDps > 0) and right-side cock-back to release (sweep > 0).
        val spinSigned = (metrics.releaseSpinDps * handSign) / 350.0
        val spinSignal = spinSigned.coerceIn(-1.0, 1.0) // <0 favors Backhand, >0 favors Forehand

        val combinedSweep = 0.65 * pullLateralSweepM + 0.35 * metrics.netLateralM
        val sweepSignal = ((combinedSweep * handSign) / 0.22).coerceIn(-1.0, 1.0)

        // Longer horizontal reach-back / pull path mildly supports Backhand when spin & sweep are ambiguous.
        val reachPrior = if (metrics.pathLengthM > 1.15) -0.25 else 0.10

        val forehandScore = 0.50 * spinSignal + 0.40 * sweepSignal + 0.10 * reachPrior
        val backhandScore = -forehandScore

        val throwType = if (backhandScore >= forehandScore) ThrowType.BACKHAND else ThrowType.FOREHAND
        val margin = abs(forehandScore - backhandScore)
        val confidence = (1.0 / (1.0 + exp(-2.4 * margin))).coerceIn(0.50, 0.99)

        // 3. Release Shape (IO / OI / Flat) from grip-invariant bank angle.
        // Backhand outside edge = +Y for RH, -Y for LH -> outsideEdgeDownDeg = +releaseBankAngleDeg * handSign.
        // Forehand outside edge = -Y for RH, +Y for LH -> outsideEdgeDownDeg = -releaseBankAngleDeg * handSign.
        val outsideEdgeDownDeg = when (throwType) {
            ThrowType.BACKHAND -> metrics.releaseBankAngleDeg * handSign
            ThrowType.FOREHAND -> -metrics.releaseBankAngleDeg * handSign
            ThrowType.HAMMER, ThrowType.UNKNOWN -> 0.0
        }

        val releaseShape = when {
            outsideEdgeDownDeg > 8.0 -> ReleaseShape.INSIDE_OUT
            outsideEdgeDownDeg < -8.0 -> ReleaseShape.OUTSIDE_IN
            else -> ReleaseShape.FLAT
        }

        return ClassificationOutcome(
            throwType = throwType,
            releaseShape = releaseShape,
            confidence = confidence,
        )
    }

    private fun scoreQuality(
        samples: List<TelemetrySample>,
        timesSec: DoubleArray,
        events: FlightEvents,
        integrated: IntegratedPathResult,
        isRealThrow: Boolean,
    ): ThrowQualityBreakdown {
        if (!isRealThrow) {
            return ThrowQualityBreakdown(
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
        }

        // 1. Post-release Stability / Low Wobble (35%).
        val postStart = (events.releaseIdx + 5).coerceAtMost(events.landingIdx)
        val postEndTargetSec = timesSec[events.releaseIdx] + 1.5
        var postEnd = postStart
        while (postEnd < events.landingIdx && timesSec[postEnd + 1] <= postEndTargetSec) {
            postEnd++
        }
        val wobbleRmsDeg = computePostReleaseWobbleRms(samples, postStart, postEnd)
        val stabilityScore = linearScore(wobbleRmsDeg, bestVal = 2.0, worstVal = 22.0)

        // 2. Spin Rate (25%) — calibrated for ICM-42686-P +/-4000 dps (666.7 RPM ceiling).
        val spinWindowEndSec = timesSec[events.releaseIdx] + 0.50
        val spinSamples = ArrayList<Double>()
        for (i in events.releaseIdx..events.landingIdx) {
            if (timesSec[i] > spinWindowEndSec) break
            spinSamples.add(abs(effectiveSpinDps(samples[i])) / 6.0)
        }
        val releaseSpinRpm = if (spinSamples.isNotEmpty()) {
            spinSamples.sorted()[spinSamples.size / 2]
        } else {
            abs(integrated.metrics.releaseSpinDps) / 6.0
        }
        val spinScore = piecewiseScore(
            value = releaseSpinRpm,
            anchors = doubleArrayOf(60.0, 200.0, 350.0, 500.0, 620.0),
            scores = doubleArrayOf(0.0, 35.0, 68.0, 88.0, 100.0),
        )

        // 3. Release Speed (20%) — use integrated speed and telemetry speed around release.
        val telemetryPeakNearRelease = (events.preReleaseStartIdx..min(events.landingIdx, events.releaseIdx + 10))
            .maxOfOrNull { samples[it].speedMps } ?: 0.0
        val releaseSpeedMps = max(integrated.integratedReleaseSpeedMps, telemetryPeakNearRelease)
            .coerceIn(0.0, 45.0)
        val speedScore = piecewiseScore(
            value = releaseSpeedMps,
            anchors = doubleArrayOf(2.0, 6.0, 11.0, 16.0, 22.0),
            scores = doubleArrayOf(0.0, 35.0, 68.0, 88.0, 100.0),
        )

        // 4. Pre-release Stroke Smoothness (20%) from normalized world-frame jerk.
        val smoothnessScore = linearScore(integrated.normalizedJerk, bestVal = 4.0, worstVal = 24.0)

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
            normalizedJerk = integrated.normalizedJerk,
        )
    }

    private fun computePostReleaseWobbleRms(
        samples: List<TelemetrySample>,
        startIdx: Int,
        endIdx: Int,
    ): Double {
        if (endIdx - startIdx < 4) return 0.0
        val count = endIdx - startIdx + 1

        // 1. Body-frame detrended roll/pitch RMS (accurate for decoupled complementary-filter firmware).
        val roll0 = samples[startIdx].rollDeg
        val roll1 = samples[endIdx].rollDeg
        val pitch0 = samples[startIdx].pitchDeg
        val pitch1 = samples[endIdx].pitchDeg

        var sumSqRoll = 0.0
        var sumSqPitch = 0.0
        for (k in 0 until count) {
            val frac = k.toDouble() / (count - 1).toDouble()
            val s = samples[startIdx + k]
            val rRes = wrapAngle180(s.rollDeg - (roll0 + frac * wrapAngle180(roll1 - roll0)))
            val pRes = wrapAngle180(s.pitchDeg - (pitch0 + frac * wrapAngle180(pitch1 - pitch0)))
            sumSqRoll += rRes * rRes
            sumSqPitch += pRes * pRes
        }
        val bodyWobbleRms = hypot(sqrt(sumSqRoll / count), sqrt(sumSqPitch / count))

        // 2. World-frame normal deviation RMS (accurate for SO(3)-coupled kinematics during banked spin).
        val yawUnwrapped = DoubleArray(count)
        yawUnwrapped[0] = samples[startIdx].yawDeg
        for (k in 1 until count) {
            yawUnwrapped[k] = yawUnwrapped[k - 1] + wrapAngle180(samples[startIdx + k].yawDeg - samples[startIdx + k - 1].yawDeg)
        }
        val nx = DoubleArray(count)
        val ny = DoubleArray(count)
        val nz = DoubleArray(count)
        var meanX = 0.0
        var meanY = 0.0
        var meanZ = 0.0
        for (k in 0 until count) {
            val s = samples[startIdx + k]
            val nw = bodyToWorld(0.0, 0.0, 1.0, s.rollDeg, s.pitchDeg, yawUnwrapped[k] - yawUnwrapped[0])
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
            val angleDeg = kotlin.math.acos(dot) * 180.0 / PI
            sumSqAngleDeg += angleDeg * angleDeg
        }
        val worldNormalWobbleRms = sqrt(sumSqAngleDeg / count)

        return min(bodyWobbleRms, worldNormalWobbleRms)
    }

    private fun buildDiagnostics(
        classification: ClassificationOutcome,
        quality: ThrowQualityBreakdown,
        metrics: PreReleaseSpatialMetrics,
        isRealThrow: Boolean,
    ): List<String> {
        if (!isRealThrow) {
            return listOf("Motion too small or too short to classify as a full throw.")
        }

        val tips = ArrayList<String>(4)
        if (metrics.isWindowTruncated) {
            tips.add(
                String.format(
                    java.util.Locale.US,
                    "Pre-release capture was %.2f s (< 1.00 s before release); spatial path starts at motion trigger.",
                    metrics.windowDurationSec,
                )
            )
        }

        if (quality.wobbleRmsDeg > 9.0) {
            tips.add("High post-release wobble (±%.1f° RMS) — tighten rim grip and follow through cleanly on one plane.".format(java.util.Locale.US, quality.wobbleRmsDeg))
        } else if (quality.stabilityScore >= 85) {
            tips.add("Very clean flight plane with minimal flutter (±%.1f° RMS wobble).".format(java.util.Locale.US, quality.wobbleRmsDeg))
        }

        if (quality.spinScore < 65) {
            tips.add("Low spin rate (%.0f RPM) — add more wrist snap at release for gyroscopic stability.".format(java.util.Locale.US, quality.releaseSpinRpm))
        }
        if (quality.smoothnessScore < 65) {
            tips.add("Abrupt or jerky pull-through before release — focus on a smooth, continuous acceleration curve.")
        }
        if (classification.throwType != ThrowType.HAMMER && abs(metrics.releaseNoseAngleDeg) > 12.0) {
            val dir = if (metrics.releaseNoseAngleDeg > 0) "nose-up" else "nose-down"
            tips.add("Released %.1f° %s — level the leading edge at release for flatter carry.".format(java.util.Locale.US, abs(metrics.releaseNoseAngleDeg), dir))
        }

        if (tips.isEmpty()) {
            tips.add("Balanced release speed, strong spin, and smooth pre-release mechanics.")
        }
        return tips.take(3)
    }

    private fun emptyAnalysisResult(handedness: ThrowerHandedness): ThrowAnalysisResult {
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
            throwType = ThrowType.UNKNOWN,
            releaseShape = ReleaseShape.FLAT,
            handedness = handedness,
            confidence = 0.0,
            releaseSampleIndex = 0,
            releaseTimeSec = 0.0,
            preReleaseStartIndex = 0,
            landingSampleIndex = 0,
            quality = zeroQuality,
            spatialMetrics = zeroMetrics,
            preReleasePath = emptyList(),
            diagnostics = listOf("No telemetry samples available."),
        )
    }

    /**
     * Rotates a vector from body frame to world frame using ZYX intrinsic Euler angles
     * matching prototype_thomas_code.ino's gravity projection:
     * R = R_z(yaw) * R_y(pitch) * R_x(roll).
     */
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

        // R_x(roll)
        val x1 = vx
        val y1 = cPhi * vy - sPhi * vz
        val z1 = sPhi * vy + cPhi * vz

        // R_y(pitch)
        val x2 = cTheta * x1 + sTheta * z1
        val y2 = y1
        val z2 = -sTheta * x1 + cTheta * z1

        // R_z(yaw)
        val xw = cPsi * x2 - sPsi * y2
        val yw = sPsi * x2 + cPsi * y2
        val zw = z2

        return doubleArrayOf(xw, yw, zw)
    }

    /**
     * Inverse rotation: world frame -> body frame: R_x(-roll) * R_y(-pitch) * R_z(-yaw).
     */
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

        // R_z(-yaw)
        val x1 = cPsi * xw + sPsi * yw
        val y1 = -sPsi * xw + cPsi * yw
        val z1 = zw

        // R_y(-pitch)
        val x2 = cTheta * x1 - sTheta * z1
        val y2 = y1
        val z2 = sTheta * x1 + cTheta * z1

        // R_x(-roll)
        val xb = x2
        val yb = cPhi * y2 + sPhi * z2
        val zb = -sPhi * y2 + cPhi * z2

        return doubleArrayOf(xb, yb, zb)
    }

    private fun effectiveSpinDps(sample: TelemetrySample): Double =
        if (sample.isMagHandoverActive) sample.magSpinDps else sample.gyroSpinDps

    private fun accelMagnitude(sample: TelemetrySample): Double =
        hypot3(sample.aLinXMps2, sample.aLinYMps2, sample.aLinZMps2)

    private fun hypot3(x: Double, y: Double, z: Double): Double =
        sqrt(x * x + y * y + z * z)

    private fun applyDeadband(value: Double, deadband: Double): Double =
        if (abs(value) < deadband) 0.0 else value

    private fun wrapAngle180(angleDeg: Double): Double {
        var a = angleDeg
        while (a > 180.0) a -= 360.0
        while (a < -180.0) a += 360.0
        return a
    }

    private fun smooth3(arr: DoubleArray): DoubleArray {
        if (arr.size < 3) return arr.copyOf()
        return DoubleArray(arr.size) { i ->
            when (i) {
                0 -> 0.5 * (arr[0] + arr[1])
                arr.lastIndex -> 0.5 * (arr[arr.lastIndex - 1] + arr[arr.lastIndex])
                else -> (arr[i - 1] + arr[i] + arr[i + 1]) / 3.0
            }
        }
    }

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
