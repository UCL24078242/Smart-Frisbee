package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lee et al. (2018) sliding-window Complex FFT magnetometer spin rate estimator.
 *
 * Forms the complex horizontal magnetic field vector:
 *   z[n] = (Bx[n] - mean(Bx)) + j * (By[n] - mean(By))
 * applies a Hann window, zero-pads to a radix-2 FFT size (default 512), finds the
 * dominant non-DC peak bin across both positive and negative frequencies, and refines
 * the frequency estimate via parabolic peak interpolation.
 */
object MagnetometerRpmEstimator {

    const val DEFAULT_WINDOW_SIZE: Int = 128
    const val DEFAULT_FFT_SIZE: Int = 512
    const val DEFAULT_STEP_SIZE: Int = 16
    const val MIN_SPIN_HZ: Double = 0.5 // 30 RPM
    const val MIN_AC_FIELD_UT: Double = 4.5
    const val MIN_PEAK_TO_MEDIAN_SNR: Double = 3.0

    fun estimateRpmSeries(
        samples: List<RawTelemetrySample>,
        sampleRateHz: Int,
        windowSize: Int = DEFAULT_WINDOW_SIZE,
        fftSize: Int = DEFAULT_FFT_SIZE,
        stepSize: Int = DEFAULT_STEP_SIZE,
    ): DoubleArray {
        val n = samples.size
        if (n == 0 || sampleRateHz <= 0) return DoubleArray(n)
        require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) {
            "fftSize must be a positive power of 2, got $fftSize"
        }
        require(windowSize in 2..fftSize) {
            "windowSize must be in 2..fftSize ($fftSize), got $windowSize"
        }
        require(stepSize >= 1) { "stepSize must be >= 1, got $stepSize" }

        if (n < 4) return DoubleArray(n)

        val bxAll = DoubleArray(n) { samples[it].mxUt }
        val byAll = DoubleArray(n) { samples[it].myUt }

        val centers = ArrayList<Int>((n / stepSize) + 2)
        var c = 0
        while (c < n) {
            centers.add(c)
            c += stepSize
        }
        if (centers.last() != n - 1) {
            centers.add(n - 1)
        }

        val centerRpms = DoubleArray(centers.size)
        val halfWin = windowSize / 2
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)

        for (k in centers.indices) {
            val center = centers[k]
            var start = center - halfWin
            var end = start + windowSize
            if (start < 0) {
                start = 0
                end = minOf(n, windowSize)
            } else if (end > n) {
                end = n
                start = maxOf(0, n - windowSize)
            }
            val len = end - start
            if (len < 4) {
                centerRpms[k] = 0.0
                continue
            }

            // Require at least one MAG_VALID sample if flags exist, or non-zero AC magnetic signal
            var validCount = 0
            for (i in start until end) {
                if (samples[i].isMagValid || samples[i].mxRaw != 0 || samples[i].myRaw != 0) {
                    validCount++
                }
            }
            if (validCount < 4) {
                centerRpms[k] = 0.0
                continue
            }

            centerRpms[k] = estimateWindowRpm(
                bx = bxAll,
                by = byAll,
                start = start,
                len = len,
                sampleRateHz = sampleRateHz,
                fftSize = fftSize,
                re = re,
                im = im,
            )
        }

        // Linearly interpolate between evaluated window centers for a smooth RPM(t) curve.
        val out = DoubleArray(n)
        for (idx in 0 until centers.lastIndex) {
            val c0 = centers[idx]
            val c1 = centers[idx + 1]
            val r0 = centerRpms[idx]
            val r1 = centerRpms[idx + 1]
            val span = (c1 - c0).coerceAtLeast(1)
            for (i in c0..c1) {
                val alpha = (i - c0).toDouble() / span.toDouble()
                out[i] = r0 + alpha * (r1 - r0)
            }
        }
        if (centers.size == 1) {
            out.fill(centerRpms[0])
        }
        return out
    }

    fun estimateWindowRpm(
        bx: DoubleArray,
        by: DoubleArray,
        start: Int = 0,
        len: Int = bx.size - start,
        sampleRateHz: Int,
        fftSize: Int = DEFAULT_FFT_SIZE,
        re: DoubleArray = DoubleArray(fftSize),
        im: DoubleArray = DoubleArray(fftSize),
    ): Double {
        if (len < 4 || sampleRateHz <= 0) return 0.0

        var sumX = 0.0
        var sumY = 0.0
        for (i in 0 until len) {
            sumX += bx[start + i]
            sumY += by[start + i]
        }
        val meanX = sumX / len.toDouble()
        val meanY = sumY / len.toDouble()

        var acEnergy = 0.0
        for (i in 0 until len) {
            val dx = bx[start + i] - meanX
            val dy = by[start + i] - meanY
            acEnergy += dx * dx + dy * dy
        }
        val acRms = sqrt(acEnergy / len.toDouble())
        if (acRms < MIN_AC_FIELD_UT) return 0.0

        re.fill(0.0)
        im.fill(0.0)

        val denomWin = (len - 1).toDouble()
        for (i in 0 until len) {
            val hann = 0.5 * (1.0 - cos(2.0 * PI * i.toDouble() / denomWin))
            re[i] = (bx[start + i] - meanX) * hann
            im[i] = (by[start + i] - meanY) * hann
        }

        fftInPlace(re, im)

        val mag = DoubleArray(fftSize) { idx -> hypot(re[idx], im[idx]) }
        val binHz = sampleRateHz.toDouble() / fftSize.toDouble()
        val minBinOffset = MIN_SPIN_HZ / binHz

        var bestBin = -1
        var bestMag = 0.0
        val candidateMags = DoubleArray(fftSize)
        var candCount = 0
        for (k in 1 until fftSize) {
            if (k == fftSize / 2) continue
            val signedBin = if (k < fftSize / 2) k else k - fftSize
            if (abs(signedBin.toDouble()) < minBinOffset) continue
            val m = mag[k]
            candidateMags[candCount++] = m
            if (m > bestMag) {
                bestMag = m
                bestBin = k
            }
        }

        if (bestBin < 0 || bestMag <= 1e-6 || candCount == 0) return 0.0

        candidateMags.sort(0, candCount)
        val medianMag = if (candCount % 2 == 1) {
            candidateMags[candCount / 2]
        } else {
            0.5 * (candidateMags[candCount / 2 - 1] + candidateMags[candCount / 2])
        }
        if (medianMag > 0.0 && bestMag < MIN_PEAK_TO_MEDIAN_SNR * medianMag) {
            return 0.0
        }

        val km1 = (bestBin - 1 + fftSize) % fftSize
        val kp1 = (bestBin + 1) % fftSize
        val yLeft = mag[km1]
        val yCenter = mag[bestBin]
        val yRight = mag[kp1]

        val parabolicDenom = yLeft - 2.0 * yCenter + yRight
        val delta = if (abs(parabolicDenom) > 1e-12) {
            (0.5 * (yLeft - yRight) / parabolicDenom).coerceIn(-0.5, 0.5)
        } else {
            0.0
        }

        val kSigned = if (bestBin < fftSize / 2) bestBin.toDouble() else (bestBin - fftSize).toDouble()
        val freqHz = abs(kSigned + delta) * binHz
        return (freqHz * 60.0).coerceAtLeast(0.0)
    }

    /**
     * In-place iterative Cooley-Tukey radix-2 Complex FFT.
     */
    internal fun fftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size && n > 0 && (n and (n - 1)) == 0) {
            "FFT arrays must have matching power-of-2 size, got ${re.size} and ${im.size}"
        }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tmpRe = re[i]
                re[i] = re[j]
                re[j] = tmpRe
                val tmpIm = im[i]
                im[i] = im[j]
                im[j] = tmpIm
            }
        }

        // Butterfly stages
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angleStep = -2.0 * PI / len.toDouble()
            val wStepRe = cos(angleStep)
            val wStepIm = sin(angleStep)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until halfLen) {
                    val evenIdx = i + k
                    val oddIdx = evenIdx + halfLen
                    val oddRe = re[oddIdx] * wRe - im[oddIdx] * wIm
                    val oddIm = re[oddIdx] * wIm + im[oddIdx] * wRe

                    re[oddIdx] = re[evenIdx] - oddRe
                    im[oddIdx] = im[evenIdx] - oddIm
                    re[evenIdx] += oddRe
                    im[evenIdx] += oddIm

                    val nextWRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
