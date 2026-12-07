package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class MagSamplePoint(
    val mxUt: Double,
    val myUt: Double,
    val mzUt: Double,
) {
    init {
        require(mxUt.isFinite() && myUt.isFinite() && mzUt.isFinite()) {
            "MagSamplePoint coordinates must be finite, got ($mxUt, $myUt, $mzUt)"
        }
    }
}

data class MagCalibrationResult(
    val hardIronUt: DoubleArray,
    val softIronMatrix: DoubleArray,
    val fieldStrengthUt: Double,
    val rmsErrorUt: Double,
    val usedFallback: Boolean,
) {
    init {
        require(hardIronUt.size == 3 && hardIronUt.all { it.isFinite() }) {
            "hardIronUt must have 3 finite elements"
        }
        require(softIronMatrix.size == 9 && softIronMatrix.all { it.isFinite() }) {
            "softIronMatrix must have 9 finite elements (row-major 3x3)"
        }
        require(fieldStrengthUt.isFinite() && fieldStrengthUt > 0.0) {
            "fieldStrengthUt must be > 0, got $fieldStrengthUt"
        }
        require(rmsErrorUt.isFinite() && rmsErrorUt >= 0.0) {
            "rmsErrorUt must be >= 0, got $rmsErrorUt"
        }
    }

    fun apply(mxUt: Double, myUt: Double, mzUt: Double): DoubleArray {
        val dx = mxUt - hardIronUt[0]
        val dy = myUt - hardIronUt[1]
        val dz = mzUt - hardIronUt[2]
        return doubleArrayOf(
            softIronMatrix[0] * dx + softIronMatrix[1] * dy + softIronMatrix[2] * dz,
            softIronMatrix[3] * dx + softIronMatrix[4] * dy + softIronMatrix[5] * dz,
            softIronMatrix[6] * dx + softIronMatrix[7] * dy + softIronMatrix[8] * dz,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MagCalibrationResult) return false
        return hardIronUt.contentEquals(other.hardIronUt) &&
            softIronMatrix.contentEquals(other.softIronMatrix) &&
            fieldStrengthUt == other.fieldStrengthUt &&
            rmsErrorUt == other.rmsErrorUt &&
            usedFallback == other.usedFallback
    }

    override fun hashCode(): Int {
        var result = hardIronUt.contentHashCode()
        result = 31 * result + softIronMatrix.contentHashCode()
        result = 31 * result + fieldStrengthUt.hashCode()
        result = 31 * result + rmsErrorUt.hashCode()
        result = 31 * result + usedFallback.hashCode()
        return result
    }
}

/**
 * Tracks incoming uncalibrated magnetometer samples during figure-8 calibration,
 * estimating live ellipsoid center and 3D spherical sector coverage (3 elevation
 * bands x 6 azimuth sectors = 18 total sectors).
 */
class MagCalibrationTracker {
    companion object {
        const val ELEVATION_BANDS: Int = 3
        const val AZIMUTH_SECTORS: Int = 6
        const val TOTAL_BINS: Int = ELEVATION_BANDS * AZIMUTH_SECTORS // 18
        const val MIN_SAMPLES_FOR_AUTO_FINISH: Int = 250
        const val MIN_COVERAGE_FRACTION: Float = 0.75f
        const val MIN_SAMPLES_FOR_MANUAL_FINISH: Int = 100
        private const val TWO_PI: Double = 2.0 * PI
    }

    private val points = ArrayList<MagSamplePoint>(512)
    private val sectorMask = BooleanArray(TOTAL_BINS)

    private var minX = Double.POSITIVE_INFINITY
    private var maxX = Double.NEGATIVE_INFINITY
    private var minY = Double.POSITIVE_INFINITY
    private var maxY = Double.NEGATIVE_INFINITY
    private var minZ = Double.POSITIVE_INFINITY
    private var maxZ = Double.NEGATIVE_INFINITY

    private var latestX = 0.0
    private var latestY = 0.0
    private var latestZ = 0.0

    val sampleCount: Int
        get() = points.size

    var coveredBins: Int = 0
        private set

    val totalBins: Int
        get() = TOTAL_BINS

    val coverageFraction: Float
        get() = (coveredBins.toFloat() / TOTAL_BINS.toFloat()).coerceIn(0f, 1f)

    val coveredSectorMask: BooleanArray
        get() = sectorMask.copyOf()

    val latestSampleUt: DoubleArray
        get() = doubleArrayOf(latestX, latestY, latestZ)

    val isSufficient: Boolean
        get() = sampleCount >= MIN_SAMPLES_FOR_AUTO_FINISH && coverageFraction >= MIN_COVERAGE_FRACTION

    val canManualFinish: Boolean
        get() = sampleCount >= MIN_SAMPLES_FOR_MANUAL_FINISH

    fun reset() {
        points.clear()
        sectorMask.fill(false)
        coveredBins = 0
        minX = Double.POSITIVE_INFINITY
        maxX = Double.NEGATIVE_INFINITY
        minY = Double.POSITIVE_INFINITY
        maxY = Double.NEGATIVE_INFINITY
        minZ = Double.POSITIVE_INFINITY
        maxZ = Double.NEGATIVE_INFINITY
        latestX = 0.0
        latestY = 0.0
        latestZ = 0.0
    }

    fun addSample(sample: RawTelemetrySample) {
        addSample(sample.mxUt, sample.myUt, sample.mzUt)
    }

    fun addSample(mxUt: Double, myUt: Double, mzUt: Double) {
        if (!mxUt.isFinite() || !myUt.isFinite() || !mzUt.isFinite()) return

        points.add(MagSamplePoint(mxUt, myUt, mzUt))
        latestX = mxUt
        latestY = myUt
        latestZ = mzUt

        if (mxUt < minX) minX = mxUt
        if (mxUt > maxX) maxX = mxUt
        if (myUt < minY) minY = myUt
        if (myUt > maxY) maxY = myUt
        if (mzUt < minZ) minZ = mzUt
        if (mzUt > maxZ) maxZ = mzUt

        recomputeSectorCoverage()
    }

    fun samplesSnapshot(): List<MagSamplePoint> = points.toList()

    private fun recomputeSectorCoverage() {
        sectorMask.fill(false)
        coveredBins = 0
        if (points.size < 2) return

        val cx = 0.5 * (minX + maxX)
        val cy = 0.5 * (minY + maxY)
        val cz = 0.5 * (minZ + maxZ)

        for (pt in points) {
            val dx = pt.mxUt - cx
            val dy = pt.myUt - cy
            val dz = pt.mzUt - cz
            val norm = sqrt(dx * dx + dy * dy + dz * dz)
            if (norm < 1e-3) continue

            val sinElev = (dz / norm).coerceIn(-1.0, 1.0)
            // Equal solid-angle elevation bands: [-1, -1/3), [-1/3, +1/3], (+1/3, +1]
            val elevIdx = when {
                sinElev < -1.0 / 3.0 -> 0
                sinElev <= 1.0 / 3.0 -> 1
                else -> 2
            }

            var az = atan2(dy, dx)
            if (az < 0.0) az += TWO_PI
            val azIdx = ((az / TWO_PI) * AZIMUTH_SECTORS).toInt().coerceIn(0, AZIMUTH_SECTORS - 1)

            val binIdx = elevIdx * AZIMUTH_SECTORS + azIdx
            if (!sectorMask[binIdx]) {
                sectorMask[binIdx] = true
                coveredBins++
            }
        }
    }
}

/**
 * Pure Kotlin MATLAB-`magcal`-equivalent 3D ellipsoid magnetometer calibrator.
 *
 * Uses a 10-parameter Li & Griffiths algebraic ellipsoid fit (`M = D^T D` + symmetric
 * Jacobi eigendecomposition) to solve for hard-iron offset vector `b` and symmetric
 * soft-iron correction matrix `A` (`m_cal = A * (m_raw - b)`, normalized to `det(A) = 1`).
 * Automatically falls back to hard-iron centering + diagonal axis scaling if the input
 * point cloud is singular or ill-conditioned.
 */
object MagCalibrator {

    private const val MAX_CONDITION_RATIO: Double = 100.0 // sqrt(100) = 10x max semi-axis ratio
    private const val DEFAULT_FIELD_UT: Double = 45.0

    fun solveRaw(samples: List<RawTelemetrySample>): MagCalibrationResult =
        solve(samples.map { MagSamplePoint(it.mxUt, it.myUt, it.mzUt) })

    fun solve(samples: List<MagSamplePoint>): MagCalibrationResult {
        if (samples.isEmpty()) {
            return identityFallback(doubleArrayOf(0.0, 0.0, 0.0))
        }

        val ellipsoidFit = tryEllipsoidFit(samples)
        if (ellipsoidFit != null) {
            return ellipsoidFit
        }
        return solveDiagonalFallback(samples)
    }

    private fun tryEllipsoidFit(samples: List<MagSamplePoint>): MagCalibrationResult? {
        if (samples.size < 12) return null

        val n = samples.size
        var sumX = 0.0
        var sumY = 0.0
        var sumZ = 0.0
        for (p in samples) {
            sumX += p.mxUt
            sumY += p.myUt
            sumZ += p.mzUt
        }
        val muX = sumX / n.toDouble()
        val muY = sumY / n.toDouble()
        val muZ = sumZ / n.toDouble()

        var sqSum = 0.0
        for (p in samples) {
            val dx = p.mxUt - muX
            val dy = p.myUt - muY
            val dz = p.mzUt - muZ
            sqSum += dx * dx + dy * dy + dz * dz
        }
        val scale = sqrt(sqSum / n.toDouble())
        if (!scale.isFinite() || scale < 1e-3) return null

        // Build M = D^T * D (10 x 10 symmetric) in normalized coordinates p = (s - mu) / scale
        val m = Array(10) { DoubleArray(10) }
        val row = DoubleArray(10)
        for (s in samples) {
            val x = (s.mxUt - muX) / scale
            val y = (s.myUt - muY) / scale
            val z = (s.mzUt - muZ) / scale
            row[0] = x * x
            row[1] = y * y
            row[2] = z * z
            row[3] = 2.0 * y * z
            row[4] = 2.0 * x * z
            row[5] = 2.0 * x * y
            row[6] = 2.0 * x
            row[7] = 2.0 * y
            row[8] = 2.0 * z
            row[9] = 1.0

            for (r in 0 until 10) {
                val rv = row[r]
                for (c in r until 10) {
                    m[r][c] += rv * row[c]
                }
            }
        }
        for (r in 0 until 10) {
            for (c in 0 until r) {
                m[r][c] = m[c][r]
            }
        }

        val (evalsM, evecsM) = jacobiEigen(m, 10)
        var minIdx = 0
        for (i in 1 until 10) {
            if (evalsM[i] < evalsM[minIdx]) minIdx = i
        }
        val v = DoubleArray(10) { r -> evecsM[r][minIdx] }

        // Orient quadric so trace(Q) >= 0 (positive-definite ellipsoid)
        if (v[0] + v[1] + v[2] < 0.0) {
            for (i in v.indices) v[i] = -v[i]
        }

        val qMat = arrayOf(
            doubleArrayOf(v[0], v[5], v[4]),
            doubleArrayOf(v[5], v[1], v[3]),
            doubleArrayOf(v[4], v[3], v[2]),
        )
        val uVec = doubleArrayOf(v[6], v[7], v[8])
        val dCoeff = v[9]

        val (evalsQ, evecsQ) = jacobiEigen(qMat, 3)
        val minQ = min(evalsQ[0], min(evalsQ[1], evalsQ[2]))
        val maxQ = max(evalsQ[0], max(evalsQ[1], evalsQ[2]))
        if (!minQ.isFinite() || !maxQ.isFinite() || minQ <= 1e-9 || maxQ / minQ > MAX_CONDITION_RATIO) {
            return null
        }

        // Solve c = -Q^{-1} * u using Q = V * diag(e) * V^T
        val vtU = DoubleArray(3)
        for (k in 0 until 3) {
            vtU[k] = evecsQ[0][k] * uVec[0] + evecsQ[1][k] * uVec[1] + evecsQ[2][k] * uVec[2]
        }
        val cCenter = DoubleArray(3)
        for (r in 0 until 3) {
            var sum = 0.0
            for (k in 0 until 3) {
                sum += evecsQ[r][k] * (vtU[k] / evalsQ[k])
            }
            cCenter[r] = -sum
        }

        // rhs = c^T * Q * c - d = -u^T * c - d
        val cQc = -(uVec[0] * cCenter[0] + uVec[1] * cCenter[1] + uVec[2] * cCenter[2])
        val rhs = cQc - dCoeff
        if (!rhs.isFinite() || rhs <= 1e-10) {
            return null
        }

        val bUt = doubleArrayOf(
            muX + scale * cCenter[0],
            muY + scale * cCenter[1],
            muZ + scale * cCenter[2],
        )
        if (!bUt.all { it.isFinite() }) return null

        // Normalized ellipsoid matrix Q_norm = Q / rhs -> unit-sphere map W_ut = Q_norm^{1/2} / scale
        val sqrtEigs = DoubleArray(3) { k -> sqrt(evalsQ[k] / rhs) / scale }
        if (!sqrtEigs.all { it.isFinite() && it > 0.0 }) return null

        val detW = sqrtEigs[0] * sqrtEigs[1] * sqrtEigs[2]
        if (!detW.isFinite() || detW <= 1e-12) return null

        // Choose B_0 = det(W_ut)^(-1/3) so det(A) = 1.0 and A = B_0 * W_ut
        val fieldStrengthUt = 1.0 / cbrt(detW)
        if (!fieldStrengthUt.isFinite() || fieldStrengthUt !in 1.0..1000.0) return null

        val aMat = DoubleArray(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                var valRc = 0.0
                for (k in 0 until 3) {
                    valRc += evecsQ[r][k] * sqrtEigs[k] * evecsQ[c][k]
                }
                aMat[r * 3 + c] = valRc * fieldStrengthUt
            }
        }
        if (!aMat.all { it.isFinite() }) return null

        val detA = determinant3x3(aMat)
        if (!detA.isFinite() || detA <= 0.05) return null

        val radii = DoubleArray(n)
        var meanR = 0.0
        for (i in 0 until n) {
            val s = samples[i]
            val dx = s.mxUt - bUt[0]
            val dy = s.myUt - bUt[1]
            val dz = s.mzUt - bUt[2]
            val cx = aMat[0] * dx + aMat[1] * dy + aMat[2] * dz
            val cy = aMat[3] * dx + aMat[4] * dy + aMat[5] * dz
            val cz = aMat[6] * dx + aMat[7] * dy + aMat[8] * dz
            val r = sqrt(cx * cx + cy * cy + cz * cz)
            radii[i] = r
            meanR += r
        }
        meanR /= n.toDouble()
        if (!meanR.isFinite() || meanR <= 1.0) return null

        var sqErr = 0.0
        for (r in radii) {
            val diff = r - meanR
            sqErr += diff * diff
        }
        val rmsErrorUt = sqrt(sqErr / n.toDouble())
        if (!rmsErrorUt.isFinite() || rmsErrorUt > 0.35 * meanR) {
            return null
        }

        return MagCalibrationResult(
            hardIronUt = bUt,
            softIronMatrix = aMat,
            fieldStrengthUt = meanR,
            rmsErrorUt = rmsErrorUt,
            usedFallback = false,
        )
    }

    private fun solveDiagonalFallback(samples: List<MagSamplePoint>): MagCalibrationResult {
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        for (s in samples) {
            if (s.mxUt < minX) minX = s.mxUt
            if (s.mxUt > maxX) maxX = s.mxUt
            if (s.myUt < minY) minY = s.myUt
            if (s.myUt > maxY) maxY = s.myUt
            if (s.mzUt < minZ) minZ = s.mzUt
            if (s.mzUt > maxZ) maxZ = s.mzUt
        }

        val b = doubleArrayOf(
            0.5 * (minX + maxX),
            0.5 * (minY + maxY),
            0.5 * (minZ + maxZ),
        )
        val half = doubleArrayOf(
            0.5 * (maxX - minX),
            0.5 * (maxY - minY),
            0.5 * (maxZ - minZ),
        )

        val validAxes = half.filter { it > 1.0 }
        if (validAxes.isEmpty()) {
            return identityFallback(b)
        }

        val geoMean = validAxes.reduce { acc, v -> acc * v }
            .let { prod -> Math.pow(prod, 1.0 / validAxes.size.toDouble()) }
            .coerceAtLeast(1.0)

        val diag = DoubleArray(3) { i ->
            if (half[i] > 1.0) (geoMean / half[i]).coerceIn(0.25, 4.0) else 1.0
        }
        val detNorm = cbrt((diag[0] * diag[1] * diag[2]).coerceAtLeast(1e-6))
        val sx = diag[0] / detNorm
        val sy = diag[1] / detNorm
        val sz = diag[2] / detNorm
        val a = doubleArrayOf(
            sx, 0.0, 0.0,
            0.0, sy, 0.0,
            0.0, 0.0, sz,
        )

        val radii = DoubleArray(samples.size)
        var meanR = 0.0
        for (i in samples.indices) {
            val s = samples[i]
            val cx = sx * (s.mxUt - b[0])
            val cy = sy * (s.myUt - b[1])
            val cz = sz * (s.mzUt - b[2])
            val r = sqrt(cx * cx + cy * cy + cz * cz)
            radii[i] = r
            meanR += r
        }
        meanR /= samples.size.toDouble()
        val effectiveField = if (meanR.isFinite() && meanR > 1.0) meanR else DEFAULT_FIELD_UT

        var sqErr = 0.0
        for (r in radii) {
            val d = r - effectiveField
            sqErr += d * d
        }
        val rmsError = sqrt(sqErr / samples.size.toDouble())

        return MagCalibrationResult(
            hardIronUt = b,
            softIronMatrix = a,
            fieldStrengthUt = effectiveField,
            rmsErrorUt = if (rmsError.isFinite()) rmsError else 0.0,
            usedFallback = true,
        )
    }

    private fun identityFallback(b: DoubleArray): MagCalibrationResult = MagCalibrationResult(
        hardIronUt = b,
        softIronMatrix = doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0,
        ),
        fieldStrengthUt = DEFAULT_FIELD_UT,
        rmsErrorUt = 0.0,
        usedFallback = true,
    )

    internal fun determinant3x3(a: DoubleArray): Double =
        a[0] * (a[4] * a[8] - a[5] * a[7]) -
            a[1] * (a[3] * a[8] - a[5] * a[6]) +
            a[2] * (a[3] * a[7] - a[4] * a[6])

    /**
     * Classical Jacobi symmetric eigensolver returning `(eigenvalues, eigenvectorsColumns)`.
     */
    internal fun jacobiEigen(input: Array<DoubleArray>, n: Int): Pair<DoubleArray, Array<DoubleArray>> {
        val a = Array(n) { r -> input[r].copyOf() }
        val v = Array(n) { r -> DoubleArray(n) { c -> if (r == c) 1.0 else 0.0 } }

        val maxSweeps = 100 * n * n
        for (iter in 0 until maxSweeps) {
            var p = 0
            var q = 1
            var maxOff = 0.0
            for (i in 0 until n) {
                for (j in (i + 1) until n) {
                    val vOff = abs(a[i][j])
                    if (vOff > maxOff) {
                        maxOff = vOff
                        p = i
                        q = j
                    }
                }
            }
            if (maxOff < 1e-13) break

            val app = a[p][p]
            val aqq = a[q][q]
            val apq = a[p][q]
            val tau = (aqq - app) / (2.0 * apq)
            val t = if (tau >= 0.0) {
                1.0 / (tau + sqrt(1.0 + tau * tau))
            } else {
                -1.0 / (-tau + sqrt(1.0 + tau * tau))
            }
            val c = 1.0 / sqrt(1.0 + t * t)
            val s = t * c

            a[p][p] = app - t * apq
            a[q][q] = aqq + t * apq
            a[p][q] = 0.0
            a[q][p] = 0.0

            for (r in 0 until n) {
                if (r == p || r == q) continue
                val arp = a[r][p]
                val arq = a[r][q]
                a[r][p] = c * arp - s * arq
                a[p][r] = a[r][p]
                a[r][q] = s * arp + c * arq
                a[q][r] = a[r][q]
            }

            for (r in 0 until n) {
                val vrp = v[r][p]
                val vrq = v[r][q]
                v[r][p] = c * vrp - s * vrq
                v[r][q] = s * vrp + c * vrq
            }
        }

        val evals = DoubleArray(n) { i -> a[i][i] }
        return evals to v
    }
}
