package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-throw segmenter following Android App Framework.md with a two-stage AND throw confirmation gate:
 * Stage 1 (per-sample OR mask + gap bridging): connect active wind-up, free-flight, and catch segments.
 * Stage 2 (per-episode AND gate): confirm each candidate episode only when BOTH peak accel deviation
 * (>= MIN_THROW_ACCEL_DEV_MPS2) AND peak angular rate (>= MIN_THROW_GYRO_DPS) are reached.
 * For confirmed throws:
 * 1. First prominent accelerometer peak = release, highest peak after release = catch / landing.
 * 2. Slice each throw to include 1.0 s wind-up window before release through catch / landing.
 */
object ThrowSegmenter {

    const val WIND_UP_WINDOW_SEC: Double = 1.0
    const val MIN_THROW_ACCEL_DEV_MPS2: Double = 4.0
    const val MIN_THROW_GYRO_DPS: Double = 250.0
    private const val GAP_BRIDGE_SEC: Double = 0.45
    private const val MIN_EPISODE_DURATION_SEC: Double = 0.20
    private const val MIN_FLIGHT_AFTER_RELEASE_SEC: Double = 0.20
    private const val ACTIVE_ACCEL_DEV_MPS2: Double = 12.0
    private const val ACTIVE_GYRO_DPS: Double = 300.0

    data class ThrowWindow(
        val throwIndex: Int,
        val windUpStartIdx: Int,
        val releasePeakIdx: Int,
        val releaseIdx: Int,
        val landingIdx: Int,
    )

    fun segment(
        samples: List<RawTelemetrySample>,
        timesSec: DoubleArray,
        sampleRateHz: Int,
    ): List<ThrowWindow> {
        val n = samples.size
        if (n < 8) return emptyList()

        val aMag = DoubleArray(n) { samples[it].accelMagMps2 }
        val aDev = DoubleArray(n) { abs(aMag[it] - RawTelemetrySample.GRAVITY_MPS2) }
        val gyroMag = DoubleArray(n) { samples[it].gyroMagDps }

        val aMagS = smooth3(aMag)
        val aDevS = smooth3(aDev)
        val gyroS = smooth3(gyroMag)

        // 1. Identify active motion flags, bridging short intra-throw lulls (< GAP_BRIDGE_SEC).
        val active = BooleanArray(n) { i ->
            !samples[i].isStationary && (aDevS[i] > ACTIVE_ACCEL_DEV_MPS2 || gyroS[i] > ACTIVE_GYRO_DPS)
        }
        bridgeShortInactiveGaps(active, timesSec, GAP_BRIDGE_SEC)

        // 2. Extract contiguous active episodes.
        val episodes = ArrayList<IntRange>()
        var idx = 0
        while (idx < n) {
            if (!active[idx]) {
                idx++
                continue
            }
            val start = idx
            while (idx < n && active[idx]) {
                idx++
            }
            val end = idx - 1
            episodes.add(start..end)
        }

        if (episodes.isEmpty()) return emptyList()

        val minFlightSamples = max(4, (MIN_FLIGHT_AFTER_RELEASE_SEC * sampleRateHz).toInt())
        val windows = ArrayList<ThrowWindow>()
        var prevLandingIdx = -1

        for (ep in episodes) {
            var epStart = ep.first
            var epEnd = ep.last

            // Trim trailing rest samples
            while (epEnd > epStart && (samples[epEnd].isStationary || (aDevS[epEnd] < 1.2 && gyroS[epEnd] < 35.0))) {
                epEnd--
            }
            if (epEnd - epStart < 6) continue
            if ((timesSec[epEnd] - timesSec[epStart]) < MIN_EPISODE_DURATION_SEC) continue

            // Sub-split an episode if it contains multiple throws back-to-back without a full rest gap
            var cursor = epStart
            while (cursor <= epEnd - 6) {
                val detected = detectThrowInRange(
                    samples = samples,
                    timesSec = timesSec,
                    aMagS = aMagS,
                    aDevS = aDevS,
                    gyroS = gyroS,
                    rangeStart = cursor,
                    rangeEnd = epEnd,
                    minFlightSamples = minFlightSamples,
                    minWindUpBoundary = prevLandingIdx + 1,
                ) ?: break

                windows.add(
                    detected.copy(throwIndex = windows.size)
                )
                prevLandingIdx = detected.landingIdx

                // Advance past landing + any immediate settling to see if another throw exists in this episode
                var nextStart = detected.landingIdx + 1
                while (nextStart <= epEnd &&
                    (timesSec[nextStart] - timesSec[detected.landingIdx]) < 0.25 &&
                    aDevS[nextStart] > 2.5
                ) {
                    nextStart++
                }
                if (epEnd - nextStart < max(8, minFlightSamples) ||
                    (timesSec[epEnd] - timesSec[nextStart]) < 0.45
                ) {
                    break
                }
                val tailMaxDev = (nextStart..epEnd).maxOf { aDevS[it] }
                val tailMaxGyro = (nextStart..epEnd).maxOf { gyroS[it] }
                if (tailMaxDev < MIN_THROW_ACCEL_DEV_MPS2 || tailMaxGyro < MIN_THROW_GYRO_DPS) {
                    break
                }
                cursor = nextStart
            }
        }

        return windows
    }

    private fun detectThrowInRange(
        samples: List<RawTelemetrySample>,
        timesSec: DoubleArray,
        aMagS: DoubleArray,
        aDevS: DoubleArray,
        gyroS: DoubleArray,
        rangeStart: Int,
        rangeEnd: Int,
        minFlightSamples: Int,
        minWindUpBoundary: Int,
    ): ThrowWindow? {
        val maxAccel = (rangeStart..rangeEnd).maxOf { aMagS[it] }
        val maxDev = (rangeStart..rangeEnd).maxOf { aDevS[it] }
        val maxGyro = (rangeStart..rangeEnd).maxOf { gyroS[it] }
        // Stage 2: require BOTH meaningful linear acceleration AND meaningful spin to confirm a throw.
        if (maxDev < MIN_THROW_ACCEL_DEV_MPS2 || maxGyro < MIN_THROW_GYRO_DPS) {
            return null
        }

        // Locate earliest sustained high-spin free-flight onset if spin is present.
        var spinFlightIdx = -1
        if (maxGyro >= 120.0) {
            val highThresh = max(120.0, 0.55 * maxGyro)
            val holdThresh = max(90.0, 0.40 * maxGyro)
            for (i in rangeStart..rangeEnd) {
                if (gyroS[i] >= highThresh) {
                    var j = i
                    while (j < rangeEnd && (timesSec[j] - timesSec[i]) < 0.08 && gyroS[j] >= holdThresh) {
                        j++
                    }
                    if ((timesSec[j] - timesSec[i]) >= 0.08 && gyroS[j] >= holdThresh) {
                        spinFlightIdx = i
                        break
                    }
                }
            }
        }

        // Release search upper bound: if we have a spin flight anchor, release peak is at or just before spinFlightIdx + 0.15s
        // Otherwise search the first 75% of the episode so a catch spike at the end isn't mistaken for release.
        val releaseSearchEnd = if (spinFlightIdx >= 0) {
            val limitTime = timesSec[spinFlightIdx] + 0.15
            var e = spinFlightIdx
            while (e < rangeEnd && timesSec[e + 1] <= limitTime) e++
            e
        } else {
            (rangeStart + ((rangeEnd - rangeStart) * 3) / 4).coerceIn(rangeStart, rangeEnd)
        }

        // Adaptive threshold for first prominent peak (release peak), capped so massive impact spikes don't mask release.
        val peakThreshold = max(12.2, min(20.0, 0.30 * maxAccel))
        var releasePeakIdx = -1
        for (i in (rangeStart + 1) until releaseSearchEnd) {
            if (aMagS[i] >= aMagS[i - 1] && aMagS[i] >= aMagS[i + 1] && aMagS[i] >= peakThreshold) {
                releasePeakIdx = i
                break
            }
        }

        // If no local maximum hit peakThreshold, pick the highest accel in [searchStart..releaseSearchEnd]
        if (releasePeakIdx < 0) {
            val searchStart = if (spinFlightIdx >= 0) {
                val startLimit = timesSec[spinFlightIdx] - 0.50
                var s = spinFlightIdx
                while (s > rangeStart && timesSec[s - 1] >= startLimit) s--
                s
            } else {
                rangeStart
            }
            var bestVal = -1.0
            var bestIdx = searchStart
            for (i in searchStart..releaseSearchEnd) {
                if (aMagS[i] > bestVal) {
                    bestVal = aMagS[i]
                    bestIdx = i
                }
            }
            releasePeakIdx = bestIdx
        }

        // Walk forward up to +0.15 s from releasePeakIdx to find end of throwing impulse (release point).
        val dropThresh = max(10.5, 0.55 * aMagS[releasePeakIdx])
        val releaseSearchLimitSec = timesSec[releasePeakIdx] + 0.15
        var releaseIdx = -1
        for (i in (releasePeakIdx + 1)..rangeEnd) {
            if (timesSec[i] > releaseSearchLimitSec) break
            if (aMagS[i] <= dropThresh) {
                releaseIdx = i
                break
            }
        }
        if (releaseIdx < 0) {
            releaseIdx = if (spinFlightIdx >= 0 && spinFlightIdx >= releasePeakIdx) {
                min(spinFlightIdx, rangeEnd)
            } else {
                releasePeakIdx
            }
        }
        releaseIdx = releaseIdx.coerceIn(rangeStart, rangeEnd)

        // Highest accelerometer peak after release = catch / landing point.
        // Look at least MIN_FLIGHT_AFTER_RELEASE_SEC after release, before the end of the episode.
        var landingSearchStart = releaseIdx + 1
        while (landingSearchStart < rangeEnd &&
            (timesSec[landingSearchStart] - timesSec[releaseIdx]) < MIN_FLIGHT_AFTER_RELEASE_SEC &&
            (landingSearchStart - releaseIdx) < minFlightSamples
        ) {
            landingSearchStart++
        }

        var landingIdx = rangeEnd
        if (landingSearchStart <= rangeEnd) {
            var bestPostVal = -1.0
            var bestPostIdx = landingSearchStart
            for (i in landingSearchStart..rangeEnd) {
                if (aMagS[i] > bestPostVal) {
                    bestPostVal = aMagS[i]
                    bestPostIdx = i
                }
            }
            // Only lock to the post-release peak if there is an actual impact/catch peak or flight end
            landingIdx = if (bestPostVal >= 12.0 || (bestPostVal - RawTelemetrySample.GRAVITY_MPS2) >= 2.0) {
                bestPostIdx
            } else {
                rangeEnd
            }
        }

        if (landingIdx <= releaseIdx) {
            landingIdx = rangeEnd
        }

        // Slice wind-up window: 1.0 s before release (clamped to minWindUpBoundary).
        val windUpTargetSec = timesSec[releaseIdx] - WIND_UP_WINDOW_SEC
        var windUpStartIdx = minWindUpBoundary.coerceIn(0, releaseIdx)
        while (windUpStartIdx < releaseIdx && timesSec[windUpStartIdx] < windUpTargetSec - 1e-9) {
            windUpStartIdx++
        }

        return ThrowWindow(
            throwIndex = 0,
            windUpStartIdx = windUpStartIdx,
            releasePeakIdx = releasePeakIdx,
            releaseIdx = releaseIdx,
            landingIdx = landingIdx,
        )
    }

    private fun bridgeShortInactiveGaps(
        active: BooleanArray,
        timesSec: DoubleArray,
        maxGapSec: Double,
    ) {
        val n = active.size
        var i = 0
        while (i < n) {
            if (active[i]) {
                i++
                continue
            }
            val gapStart = i
            while (i < n && !active[i]) {
                i++
            }
            val gapEnd = i - 1
            if (gapStart > 0 && i < n) {
                val gapDuration = timesSec[i] - timesSec[gapStart - 1]
                if (gapDuration <= maxGapSec) {
                    for (k in gapStart..gapEnd) {
                        active[k] = true
                    }
                }
            }
        }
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
}
