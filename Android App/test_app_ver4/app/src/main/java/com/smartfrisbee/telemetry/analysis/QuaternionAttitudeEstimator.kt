package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D unit quaternion attitude estimator and body-to-world linear acceleration projector.
 */
object QuaternionAttitudeEstimator {

    data class Quaternion(
        val w: Double,
        val x: Double,
        val y: Double,
        val z: Double,
    ) {
        fun normalized(): Quaternion {
            val n = sqrt(w * w + x * x + y * y + z * z)
            if (n < 1e-12) return IDENTITY
            return Quaternion(w / n, x / n, y / n, z / n)
        }

        operator fun times(other: Quaternion): Quaternion = Quaternion(
            w = w * other.w - x * other.x - y * other.y - z * other.z,
            x = w * other.x + x * other.w + y * other.z - z * other.y,
            y = w * other.y - x * other.z + y * other.w + z * other.x,
            z = w * other.z + x * other.y - y * other.x + z * other.w,
        )

        fun rotateVector(vx: Double, vy: Double, vz: Double): DoubleArray {
            // p' = q * [0, v] * q^*
            val qw = w
            val qx = x
            val qy = y
            val qz = z

            val tx = 2.0 * (qy * vz - qz * vy)
            val ty = 2.0 * (qz * vx - qx * vz)
            val tz = 2.0 * (qx * vy - qy * vx)

            val rx = vx + qw * tx + (qy * tz - qz * ty)
            val ry = vy + qw * ty + (qz * tx - qx * tz)
            val rz = vz + qw * tz + (qx * ty - qy * tx)
            return doubleArrayOf(rx, ry, rz)
        }

        fun toEulerDeg(): DoubleArray {
            val q = normalized()
            val sinrCosp = 2.0 * (q.w * q.x + q.y * q.z)
            val cosrCosp = 1.0 - 2.0 * (q.x * q.x + q.y * q.y)
            val roll = atan2(sinrCosp, cosrCosp) * 180.0 / PI

            val sinp = (2.0 * (q.w * q.y - q.z * q.x)).coerceIn(-1.0, 1.0)
            val pitch = asin(sinp) * 180.0 / PI

            val sinyCosp = 2.0 * (q.w * q.z + q.x * q.y)
            val cosyCosp = 1.0 - 2.0 * (q.y * q.y + q.z * q.z)
            val yaw = atan2(sinyCosp, cosyCosp) * 180.0 / PI

            return doubleArrayOf(roll, pitch, yaw)
        }

        companion object {
            val IDENTITY = Quaternion(1.0, 0.0, 0.0, 0.0)

            fun fromEulerRad(rollRad: Double, pitchRad: Double, yawRad: Double): Quaternion {
                val cr = cos(rollRad * 0.5)
                val sr = sin(rollRad * 0.5)
                val cp = cos(pitchRad * 0.5)
                val sp = sin(pitchRad * 0.5)
                val cy = cos(yawRad * 0.5)
                val sy = sin(yawRad * 0.5)

                return Quaternion(
                    w = cy * cp * cr + sy * sp * sr,
                    x = cy * cp * sr - sy * sp * cr,
                    y = cy * sp * cr + sy * cp * sr,
                    z = sy * cp * cr - cy * sp * sr,
                ).normalized()
            }

            fun fromGravityVector(ax: Double, ay: Double, az: Double, yawRad: Double = 0.0): Quaternion {
                val mag = sqrt(ax * ax + ay * ay + az * az)
                if (mag < 1e-3) return IDENTITY
                val roll = atan2(ay, az)
                val pitch = atan2(-ax, sqrt(ay * ay + az * az))
                return fromEulerRad(roll, pitch, yawRad)
            }
        }
    }

    data class AttitudeResult(
        val quaternions: List<Quaternion>,
        val rollDeg: DoubleArray,
        val pitchDeg: DoubleArray,
        val yawDeg: DoubleArray,
        val aLinXMps2: DoubleArray,
        val aLinYMps2: DoubleArray,
        val aLinZMps2: DoubleArray,
        val gyroBiasDps: DoubleArray,
    )

    fun estimate(
        samples: List<RawTelemetrySample>,
        timesSec: DoubleArray,
        initialQuaternion: Quaternion? = null,
        gyroBiasOverride: DoubleArray? = null,
        stationaryRealign: Boolean = true,
    ): AttitudeResult {
        val n = samples.size
        if (n == 0) {
            return AttitudeResult(
                quaternions = emptyList(),
                rollDeg = DoubleArray(0),
                pitchDeg = DoubleArray(0),
                yawDeg = DoubleArray(0),
                aLinXMps2 = DoubleArray(0),
                aLinYMps2 = DoubleArray(0),
                aLinZMps2 = DoubleArray(0),
                gyroBiasDps = doubleArrayOf(0.0, 0.0, 0.0),
            )
        }

        val bias = gyroBiasOverride ?: estimateGyroBias(samples)
        val q0 = initialQuaternion ?: initializeQuaternionFromPreReleaseGravity(samples)

        val quats = ArrayList<Quaternion>(n)
        val rollDeg = DoubleArray(n)
        val pitchDeg = DoubleArray(n)
        val yawDeg = DoubleArray(n)
        val aLinX = DoubleArray(n)
        val aLinY = DoubleArray(n)
        val aLinZ = DoubleArray(n)

        var q = q0.normalized()
        for (i in 0 until n) {
            val s = samples[i]
            if (i > 0) {
                val dt = (timesSec[i] - timesSec[i - 1]).coerceIn(1e-4, 0.25)
                val gxRad = (s.gxDps - bias[0]) * PI / 180.0
                val gyRad = (s.gyDps - bias[1]) * PI / 180.0
                val gzRad = (s.gzDps - bias[2]) * PI / 180.0

                q = integrateStep(q, gxRad, gyRad, gzRad, dt)

                if (stationaryRealign && isQuietGravitySample(s)) {
                    val currEuler = q.toEulerDeg()
                    val qGrav = Quaternion.fromGravityVector(
                        s.axMps2,
                        s.ayMps2,
                        s.azMps2,
                        yawRad = currEuler[2] * PI / 180.0,
                    )
                    q = slerpShort(q, qGrav, 0.03)
                }
            }

            quats.add(q)
            val euler = q.toEulerDeg()
            rollDeg[i] = euler[0]
            pitchDeg[i] = euler[1]
            yawDeg[i] = euler[2]

            val aWorld = q.rotateVector(s.axMps2, s.ayMps2, s.azMps2)
            aLinX[i] = aWorld[0]
            aLinY[i] = aWorld[1]
            aLinZ[i] = aWorld[2] - RawTelemetrySample.GRAVITY_MPS2
        }

        return AttitudeResult(
            quaternions = quats,
            rollDeg = rollDeg,
            pitchDeg = pitchDeg,
            yawDeg = yawDeg,
            aLinXMps2 = aLinX,
            aLinYMps2 = aLinY,
            aLinZMps2 = aLinZ,
            gyroBiasDps = bias,
        )
    }

    fun integrateStep(
        q: Quaternion,
        gxRadPerSec: Double,
        gyRadPerSec: Double,
        gzRadPerSec: Double,
        dtSec: Double,
    ): Quaternion {
        val omegaNorm = sqrt(gxRadPerSec * gxRadPerSec + gyRadPerSec * gyRadPerSec + gzRadPerSec * gzRadPerSec)
        val theta = omegaNorm * dtSec
        if (theta < 1e-9) {
            return q
        }
        val halfTheta = 0.5 * theta
        val sinHalfOverNorm = sin(halfTheta) / omegaNorm
        val dq = Quaternion(
            w = cos(halfTheta),
            x = gxRadPerSec * sinHalfOverNorm,
            y = gyRadPerSec * sinHalfOverNorm,
            z = gzRadPerSec * sinHalfOverNorm,
        )
        return (q * dq).normalized()
    }

    fun estimateGyroBias(samples: List<RawTelemetrySample>): DoubleArray {
        var sumX = 0.0
        var sumY = 0.0
        var sumZ = 0.0
        var count = 0
        for (s in samples) {
            val isStatic = s.isStationary ||
                (abs(s.accelMagMps2 - RawTelemetrySample.GRAVITY_MPS2) < 0.60 && s.gyroMagDps < 6.0)
            if (isStatic) {
                sumX += s.gxDps
                sumY += s.gyDps
                sumZ += s.gzDps
                count++
            }
        }
        if (count < 5) {
            return doubleArrayOf(0.0, 0.0, 0.0)
        }
        return doubleArrayOf(
            (sumX / count).coerceIn(-5.0, 5.0),
            (sumY / count).coerceIn(-5.0, 5.0),
            (sumZ / count).coerceIn(-5.0, 5.0),
        )
    }

    fun initializeQuaternionFromPreReleaseGravity(samples: List<RawTelemetrySample>): Quaternion {
        if (samples.isEmpty()) return Quaternion.IDENTITY
        val probeLimit = minOf(samples.size, 45)
        var sumAx = 0.0
        var sumAy = 0.0
        var sumAz = 0.0
        var stationaryCount = 0
        for (i in 0 until probeLimit) {
            val s = samples[i]
            if (s.isStationary && abs(s.accelMagMps2 - RawTelemetrySample.GRAVITY_MPS2) < 2.0) {
                sumAx += s.axMps2
                sumAy += s.ayMps2
                sumAz += s.azMps2
                stationaryCount++
            }
        }
        if (stationaryCount > 0) {
            return Quaternion.fromGravityVector(
                sumAx / stationaryCount,
                sumAy / stationaryCount,
                sumAz / stationaryCount,
            )
        }

        sumAx = 0.0
        sumAy = 0.0
        sumAz = 0.0
        var quietCount = 0
        for (i in 0 until probeLimit) {
            val s = samples[i]
            if (isQuietGravitySample(s)) {
                sumAx += s.axMps2
                sumAy += s.ayMps2
                sumAz += s.azMps2
                quietCount++
            } else if (quietCount >= 5) {
                break
            }
        }
        if (quietCount > 0) {
            return Quaternion.fromGravityVector(sumAx / quietCount, sumAy / quietCount, sumAz / quietCount)
        }
        val first = samples.first()
        return if (first.accelMagMps2 > 2.0) {
            Quaternion.fromGravityVector(first.axMps2, first.ayMps2, first.azMps2)
        } else {
            Quaternion.IDENTITY
        }
    }

    private fun isQuietGravitySample(s: RawTelemetrySample): Boolean =
        (s.isStationary && abs(s.accelMagMps2 - RawTelemetrySample.GRAVITY_MPS2) < 1.5 && s.gyroMagDps < 25.0) ||
            (abs(s.accelMagMps2 - RawTelemetrySample.GRAVITY_MPS2) < 0.65 && s.gyroMagDps < 12.0)

    private fun slerpShort(a: Quaternion, bInput: Quaternion, t: Double): Quaternion {
        var dot = a.w * bInput.w + a.x * bInput.x + a.y * bInput.y + a.z * bInput.z
        val b = if (dot < 0.0) {
            dot = -dot
            Quaternion(-bInput.w, -bInput.x, -bInput.y, -bInput.z)
        } else {
            bInput
        }
        return Quaternion(
            w = a.w + t * (b.w - a.w),
            x = a.x + t * (b.x - a.x),
            y = a.y + t * (b.y - a.y),
            z = a.z + t * (b.z - a.z),
        ).normalized()
    }
}
