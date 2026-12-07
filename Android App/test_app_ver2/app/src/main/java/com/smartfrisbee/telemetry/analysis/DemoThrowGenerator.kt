package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

data class DemoThrowSpec(
    val flightId: Int,
    val label: String,
    val sampleRateHz: Int,
    val samples: List<TelemetrySample>,
)

object DemoThrowGenerator {

    private const val SAMPLE_RATE_HZ = 100
    private const val DT = 0.01

    fun generateAllDemoThrows(): List<DemoThrowSpec> = listOf(
        DemoThrowSpec(
            flightId = 91,
            label = "Demo Flat Backhand",
            sampleRateHz = SAMPLE_RATE_HZ,
            samples = generateBackhandDemo(),
        ),
        DemoThrowSpec(
            flightId = 92,
            label = "Demo IO Forehand",
            sampleRateHz = SAMPLE_RATE_HZ,
            samples = generateForehandIoDemo(),
        ),
        DemoThrowSpec(
            flightId = 93,
            label = "Demo Overhead Hammer",
            sampleRateHz = SAMPLE_RATE_HZ,
            samples = generateHammerDemo(),
        ),
    )

    /**
     * Generates a 3.6 s Right-Handed Flat Backhand:
     * - [0.00 s .. 1.10 s]: 1.1 s pre-release cross-body reach-back (+Y left) and pull-through (-Y across to release along +X).
     * - [1.10 s .. 2.90 s]: Clean high-spin CW flight (-3300 deg/s = 550 RPM) with minimal wobble (+/- 1.6 deg).
     * - [2.90 s .. 3.60 s]: Landing deceleration and ZUPT static rest.
     */
    fun generateBackhandDemo(): List<TelemetrySample> {
        val totalSamples = 360
        val releaseIdx = 110 // 1.10 s
        val landIdx = 290    // 2.90 s
        val baseTimeMs = 10_000L

        // Smooth pre-release trajectory in world frame (+X forward, +Y left, +Z up)
        // Reach back left (+0.38 m) then whip forward (+1.35 m) and right (-0.36 m) to release at ~18.5 m/s.
        val posX = DoubleArray(releaseIdx + 1)
        val posY = DoubleArray(releaseIdx + 1)
        val posZ = DoubleArray(releaseIdx + 1)

        for (i in 0..releaseIdx) {
            val u = i.toDouble() / releaseIdx.toDouble() // 0..1 over 1.10 s
            // C2-smooth reach-back and late whip so v(0)=0, a(0)=0 and reach is ~1.5-2.5 m.
            val back = sin(PI * (u / 0.45).coerceAtMost(1.0))
            val lat = sin(PI * u)
            posX[i] = -0.22 * back * back + 1.65 * smoothPower(u, 7.5)
            posY[i] = 0.42 * lat * lat * (1.0 - 0.6 * u) - 0.36 * smoothPower(u, 3.0)
            posZ[i] = 0.06 * lat * lat + 0.04 * smoothPower(u, 2.0)
        }

        return buildSamplesFromPreReleasePath(
            totalSamples = totalSamples,
            releaseIdx = releaseIdx,
            landIdx = landIdx,
            baseTimeMs = baseTimeMs,
            posX = posX,
            posY = posY,
            posZ = posZ,
            releaseSpeedTargetMps = 18.5,
            spinTargetDps = -3300.0, // RH Backhand = CW (-) = 550 RPM
            targetWorldRollDeg = 2.0,
            targetWorldPitchDeg = -1.5,
            wobbleAmpDeg = 1.6,
            landingImpactMps2 = 24.0,
        )
    }

    /**
     * Generates a 3.4 s Right-Handed Inside-Out (IO) Forehand (Flick):
     * - [0.00 s .. 1.05 s]: Cock back on thrower's right side (-Y) then whip forward and slightly inward (+Y).
     * - [1.05 s .. 2.75 s]: CCW spin (+3120 deg/s = 520 RPM), IO bank (right/outside edge down ~16 deg), mild wobble (+/- 4.2 deg).
     * - [2.75 s .. 3.40 s]: Landing impact + ZUPT rest.
     */
    fun generateForehandIoDemo(): List<TelemetrySample> {
        val totalSamples = 340
        val releaseIdx = 105 // 1.05 s
        val landIdx = 275
        val baseTimeMs = 25_000L

        val posX = DoubleArray(releaseIdx + 1)
        val posY = DoubleArray(releaseIdx + 1)
        val posZ = DoubleArray(releaseIdx + 1)

        for (i in 0..releaseIdx) {
            val u = i.toDouble() / releaseIdx.toDouble()
            val back = sin(PI * (u / 0.40).coerceAtMost(1.0))
            val lat = sin(PI * u)
            posX[i] = -0.12 * back * back + 1.25 * smoothPower(u, 7.5)
            // Cock out to right (-Y) then snap inward (+Y) into forward release
            posY[i] = -0.34 * lat * lat * (1.0 - 0.5 * u) + 0.32 * smoothPower(u, 3.0)
            posZ[i] = -0.04 * lat * lat + 0.03 * smoothPower(u, 2.0)
        }

        // For RH Forehand IO: outside edge is right (-Y). Right edge down => R_x(+16) tilts normal toward -Y.
        return buildSamplesFromPreReleasePath(
            totalSamples = totalSamples,
            releaseIdx = releaseIdx,
            landIdx = landIdx,
            baseTimeMs = baseTimeMs,
            posX = posX,
            posY = posY,
            posZ = posZ,
            releaseSpeedTargetMps = 15.2,
            spinTargetDps = 3120.0, // RH Forehand = CCW (+) = 520 RPM
            targetWorldRollDeg = 16.0,
            targetWorldPitchDeg = 2.5,
            wobbleAmpDeg = 4.2,
            landingImpactMps2 = 22.0,
        )
    }

    /**
     * Generates a 3.2 s Right-Handed Overhead Hammer:
     * - [0.00 s .. 1.05 s]: High upward lift (+0.72 m in Z) while rotating disc past vertical to inverted (~155 deg roll).
     * - [1.05 s .. 2.60 s]: Inverted flight with CCW spin (+2580 deg/s = 430 RPM) and moderate wobble (+/- 6.0 deg).
     * - [2.60 s .. 3.20 s]: Landing + ZUPT rest.
     */
    fun generateHammerDemo(): List<TelemetrySample> {
        val totalSamples = 320
        val releaseIdx = 105
        val landIdx = 260
        val baseTimeMs = 40_000L

        val posX = DoubleArray(releaseIdx + 1)
        val posY = DoubleArray(releaseIdx + 1)
        val posZ = DoubleArray(releaseIdx + 1)

        for (i in 0..releaseIdx) {
            val u = i.toDouble() / releaseIdx.toDouble()
            val lat = sin(PI * u)
            posX[i] = 1.05 * smoothPower(u, 6.5)
            posY[i] = -0.16 * lat * lat + 0.14 * smoothPower(u, 2.5)
            // Strong upward overhead arc (+0.72 m lift)
            posZ[i] = 0.72 * smoothPower(u, 2.2)
        }

        return buildSamplesFromPreReleasePath(
            totalSamples = totalSamples,
            releaseIdx = releaseIdx,
            landIdx = landIdx,
            baseTimeMs = baseTimeMs,
            posX = posX,
            posY = posY,
            posZ = posZ,
            releaseSpeedTargetMps = 14.0,
            spinTargetDps = 2580.0, // 430 RPM
            targetWorldRollDeg = 155.0,
            targetWorldPitchDeg = -8.0,
            wobbleAmpDeg = 6.0,
            landingImpactMps2 = 25.0,
            rollStartsNearZero = true,
        )
    }

    private fun buildSamplesFromPreReleasePath(
        totalSamples: Int,
        releaseIdx: Int,
        landIdx: Int,
        baseTimeMs: Long,
        posX: DoubleArray,
        posY: DoubleArray,
        posZ: DoubleArray,
        releaseSpeedTargetMps: Double,
        spinTargetDps: Double,
        targetWorldRollDeg: Double,
        targetWorldPitchDeg: Double,
        wobbleAmpDeg: Double,
        landingImpactMps2: Double,
        rollStartsNearZero: Boolean = false,
    ): List<TelemetrySample> {
        val preCount = releaseIdx + 1
        // Compute velocities and accelerations from posX/Y/Z
        val vx = DoubleArray(preCount)
        val vy = DoubleArray(preCount)
        val vz = DoubleArray(preCount)
        for (i in 1 until preCount) {
            vx[i] = (posX[i] - posX[i - 1]) / DT
            vy[i] = (posY[i] - posY[i - 1]) / DT
            vz[i] = (posZ[i] - posZ[i - 1]) / DT
        }
        // Scale path forward/lateral slightly so end horizontal speed hits releaseSpeedTargetMps cleanly
        val rawEndSpeed = hypot(vx[releaseIdx], vy[releaseIdx]).coerceAtLeast(0.1)
        val scaleXY = (releaseSpeedTargetMps / rawEndSpeed).coerceIn(0.5, 4.0)
        for (i in 0 until preCount) {
            posX[i] *= scaleXY
            posY[i] *= scaleXY
            vx[i] *= scaleXY
            vy[i] *= scaleXY
        }

        val axW = DoubleArray(preCount)
        val ayW = DoubleArray(preCount)
        val azW = DoubleArray(preCount)
        for (i in 1 until preCount) {
            axW[i] = (vx[i] - vx[i - 1]) / DT
            ayW[i] = (vy[i] - vy[i - 1]) / DT
            azW[i] = (vz[i] - vz[i - 1]) / DT
        }

        // World-frame target disc normal from (targetWorldRollDeg, targetWorldPitchDeg) at yaw = 0
        val nWorldBase = ThrowAnalyzer.bodyToWorld(
            vx = 0.0,
            vy = 0.0,
            vz = 1.0,
            rollDeg = targetWorldRollDeg,
            pitchDeg = targetWorldPitchDeg,
            yawDeg = 0.0,
        )

        val samples = ArrayList<TelemetrySample>(totalSamples)
        var yawDeg = 0.0

        for (i in 0 until totalSamples) {
            val tMs = baseTimeMs + i * 10L
            val isZupt = i >= landIdx + 12

            val spinDps: Double
            val curAxW: Double
            val curAyW: Double
            val curAzW: Double
            val curVx: Double
            val curVy: Double
            val curVz: Double
            val worldRoll: Double
            val worldPitch: Double

            if (i <= releaseIdx) {
                val u = i.toDouble() / releaseIdx.toDouble()
                // Spin ramps smoothly in final 30% of pre-release stroke (wrist snap)
                val snapFrac = ((u - 0.70) / 0.30).coerceIn(0.0, 1.0)
                val snapS = snapFrac * snapFrac * (3.0 - 2.0 * snapFrac)
                spinDps = spinTargetDps * snapS

                val attFrac = if (rollStartsNearZero) (u * u * (3.0 - 2.0 * u)) else u.coerceAtLeast(0.2)
                worldRoll = targetWorldRollDeg * attFrac
                worldPitch = targetWorldPitchDeg * attFrac

                curAxW = axW[i]
                curAyW = ayW[i]
                curAzW = azW[i]
                curVx = vx[i]
                curVy = vy[i]
                curVz = vz[i]
            } else if (i < landIdx) {
                // Free flight: gradual spin & speed decay + wobble oscillation
                val flightSec = (i - releaseIdx) * DT
                spinDps = spinTargetDps * (1.0 - 0.08 * flightSec).coerceAtLeast(0.6)
                val drag = -1.6
                val speedNow = (releaseSpeedTargetMps + drag * flightSec).coerceAtLeast(3.0)
                curAxW = drag
                curAyW = 0.35 * sin(2.0 * PI * 0.8 * flightSec)
                curAzW = -0.5 + 0.25 * cos(2.0 * PI * 0.8 * flightSec)
                curVx = speedNow
                curVy = 0.0
                curVz = 0.2 - 0.4 * flightSec

                val wobblePhase = 2.0 * PI * 7.5 * flightSec
                worldRoll = targetWorldRollDeg + wobbleAmpDeg * sin(wobblePhase)
                worldPitch = targetWorldPitchDeg + 0.7 * wobbleAmpDeg * cos(wobblePhase)
            } else if (i < landIdx + 12) {
                // Ground impact spike (intentionally larger than launch spike to test impact rejection!)
                val impIdx = i - landIdx
                val spike = if (impIdx in 1..4) landingImpactMps2 else 1.2
                spinDps = if (impIdx < 3) spinTargetDps * 0.2 else 0.0
                curAxW = -spike * 0.8
                curAyW = spike * 0.45
                curAzW = spike * 0.9
                curVx = 0.4
                curVy = 0.1
                curVz = 0.0
                worldRoll = if (rollStartsNearZero) 175.0 else 1.0
                worldPitch = 0.5
            } else {
                // Static rest with ZUPT
                spinDps = 0.0
                curAxW = 0.0
                curAyW = 0.0
                curAzW = 0.0
                curVx = 0.0
                curVy = 0.0
                curVz = 0.0
                worldRoll = if (rollStartsNearZero) 178.0 else 0.5
                worldPitch = 0.2
            }

            if (i > 0) {
                yawDeg = wrapAngle180(yawDeg + spinDps * DT)
            }

            // Convert world tilt normal into rotating body frame (R_z(-yaw) * n_world) so
            // ThrowAnalyzer's bodyToWorld recovers the true world tilt at any spin phase.
            val nWorld = if (i == releaseIdx) {
                nWorldBase
            } else {
                ThrowAnalyzer.bodyToWorld(0.0, 0.0, 1.0, worldRoll, worldPitch, 0.0)
            }
            val nBody = ThrowAnalyzer.worldToBody(nWorld[0], nWorld[1], nWorld[2], 0.0, 0.0, yawDeg)
            val cosPhiSign = if (kotlin.math.abs(worldRoll) > 90.0) -1.0 else 1.0
            val xzNorm = hypot(nBody[0], nBody[2]).coerceAtLeast(1e-6)
            val pitchDeg = kotlin.math.atan2(cosPhiSign * nBody[0], cosPhiSign * nBody[2]) * 180.0 / PI
            val rollDeg = kotlin.math.atan2(-nBody[1], cosPhiSign * xzNorm) * 180.0 / PI

            // Convert world-frame a_w and v_w into body frame so ThrowAnalyzer's bodyToWorld recovers exact path!
            val aBody = ThrowAnalyzer.worldToBody(curAxW, curAyW, curAzW, rollDeg, pitchDeg, yawDeg)
            val vBody = ThrowAnalyzer.worldToBody(curVx, curVy, curVz, rollDeg, pitchDeg, yawDeg)
            val speed = sqrt(curVx * curVx + curVy * curVy + curVz * curVz)

            samples.add(
                TelemetrySample(
                    timestampMs = tMs,
                    rollDeg = rollDeg,
                    pitchDeg = pitchDeg,
                    yawDeg = yawDeg,
                    aLinXMps2 = aBody[0],
                    aLinYMps2 = aBody[1],
                    aLinZMps2 = aBody[2],
                    velXMps = vBody[0],
                    velYMps = vBody[1],
                    velZMps = vBody[2],
                    speedMps = speed,
                    magSpinDps = spinDps,
                    magSpinRpm = spinDps / 6.0,
                    magSpinHz = spinDps / 360.0,
                    gyroSpinDps = spinDps,
                    flags = if (isZupt) SampleFlags.BIT_ZUPT else 0,
                    reserved = 0,
                )
            )
        }
        return samples
    }

    private fun smoothPower(u: Double, p: Double): Double {
        val clamped = u.coerceIn(0.0, 1.0)
        return Math.pow(clamped, p)
    }

    private fun wrapAngle180(angleDeg: Double): Double {
        var a = angleDeg
        while (a > 180.0) a -= 360.0
        while (a < -180.0) a += 360.0
        return a
    }
}
