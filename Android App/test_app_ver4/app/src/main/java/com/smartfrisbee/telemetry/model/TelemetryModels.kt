package com.smartfrisbee.telemetry.model

import kotlin.math.roundToInt
import kotlin.math.sqrt

data class StatusFlags(
    val psramFull: Boolean = false,
    val magOk: Boolean = false,
    val imuOk: Boolean = false,
    val imuCalibrated: Boolean = false,
    val magCalibrated: Boolean = false,
    val raw: Int = (if (psramFull) BIT_PSRAM_FULL else 0) or
        (if (magOk) BIT_MAG_OK else 0) or
        (if (imuOk) BIT_IMU_OK else 0) or
        (if (imuCalibrated) BIT_IMU_CALIBRATED else 0) or
        (if (magCalibrated) BIT_MAG_CALIBRATED else 0),
) {
    init {
        require(raw in 0..0xFF) {
            "StatusFlags.raw must be uint8 (0..255), got $raw"
        }
    }

    companion object {
        const val BIT_PSRAM_FULL: Int = 0x01
        const val BIT_MAG_OK: Int = 0x02
        const val BIT_IMU_OK: Int = 0x04
        const val BIT_IMU_CALIBRATED: Int = 0x08
        const val BIT_MAG_CALIBRATED: Int = 0x10

        fun fromRaw(rawByte: Int): StatusFlags {
            val masked = rawByte and 0xFF
            return StatusFlags(
                psramFull = (masked and BIT_PSRAM_FULL) != 0,
                magOk = (masked and BIT_MAG_OK) != 0,
                imuOk = (masked and BIT_IMU_OK) != 0,
                imuCalibrated = (masked and BIT_IMU_CALIBRATED) != 0,
                magCalibrated = (masked and BIT_MAG_CALIBRATED) != 0,
                raw = masked,
            )
        }

        fun fromRaw(rawByte: Byte): StatusFlags = fromRaw(rawByte.toInt() and 0xFF)
    }
}

data class DiscStatus(
    val state: DiscState,
    val flags: StatusFlags,
    val flightId: Int,
    val sampleCount: Long,
    val sampleRateHz: Int,
    val staticMs: Int,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "DiscStatus.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount in 0L..0xFFFFFFFFL) {
            "DiscStatus.sampleCount must be uint32 (0..4294967295), got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "DiscStatus.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(staticMs in 0..0xFFFF) {
            "DiscStatus.staticMs must be uint16 (0..65535), got $staticMs"
        }
    }

    val payloadBytes: Long
        get() = sampleCount * BleUuids.TELEMETRY_SAMPLE_BYTES.toLong()

    val estimatedDurationSec: Double
        get() = if (sampleRateHz > 0) sampleCount.toDouble() / sampleRateHz.toDouble() else 0.0
}

data class SampleFlags(
    val magValid: Boolean = false,
    val preTrigger: Boolean = false,
    val stationary: Boolean = false,
    val magCalRaw: Boolean = false,
    val raw: Int = (if (magValid) BIT_MAG_VALID else 0) or
        (if (preTrigger) BIT_PRE_TRIGGER else 0) or
        (if (stationary) BIT_STATIONARY else 0) or
        (if (magCalRaw) BIT_MAG_CAL_RAW else 0),
) {
    init {
        require(raw in 0..0xFFFF) {
            "SampleFlags.raw must be uint16 (0..65535), got $raw"
        }
    }

    companion object {
        const val BIT_MAG_VALID: Int = 0x0001
        const val BIT_PRE_TRIGGER: Int = 0x0002
        const val BIT_STATIONARY: Int = 0x0004
        const val BIT_MAG_CAL_RAW: Int = 0x0008

        fun fromRaw(rawWord: Int): SampleFlags {
            val masked = rawWord and 0xFFFF
            return SampleFlags(
                magValid = (masked and BIT_MAG_VALID) != 0,
                preTrigger = (masked and BIT_PRE_TRIGGER) != 0,
                stationary = (masked and BIT_STATIONARY) != 0,
                magCalRaw = (masked and BIT_MAG_CAL_RAW) != 0,
                raw = masked,
            )
        }
    }
}

data class RawTelemetrySample(
    val timestampMs: Long,
    val axRaw: Int,
    val ayRaw: Int,
    val azRaw: Int,
    val gxRaw: Int,
    val gyRaw: Int,
    val gzRaw: Int,
    val mxRaw: Int,
    val myRaw: Int,
    val mzRaw: Int,
    val flags: Int = 0,
) {
    init {
        require(timestampMs in 0L..0xFFFFFFFFL) {
            "RawTelemetrySample.timestampMs must be uint32 (0..4294967295), got $timestampMs"
        }
        require(axRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "axRaw out of int16 range: $axRaw" }
        require(ayRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "ayRaw out of int16 range: $ayRaw" }
        require(azRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "azRaw out of int16 range: $azRaw" }
        require(gxRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "gxRaw out of int16 range: $gxRaw" }
        require(gyRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "gyRaw out of int16 range: $gyRaw" }
        require(gzRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "gzRaw out of int16 range: $gzRaw" }
        require(mxRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "mxRaw out of int16 range: $mxRaw" }
        require(myRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "myRaw out of int16 range: $myRaw" }
        require(mzRaw in Short.MIN_VALUE..Short.MAX_VALUE) { "mzRaw out of int16 range: $mzRaw" }
        require(flags in 0..0xFFFF) {
            "RawTelemetrySample.flags must be uint16 (0..65535), got $flags"
        }
    }

    val axG: Double get() = axRaw.toDouble() / ACCEL_LSB_PER_G
    val ayG: Double get() = ayRaw.toDouble() / ACCEL_LSB_PER_G
    val azG: Double get() = azRaw.toDouble() / ACCEL_LSB_PER_G

    val axMps2: Double get() = axG * GRAVITY_MPS2
    val ayMps2: Double get() = ayG * GRAVITY_MPS2
    val azMps2: Double get() = azG * GRAVITY_MPS2

    val accelMagG: Double get() = sqrt(axG * axG + ayG * ayG + azG * azG)
    val accelMagMps2: Double get() = sqrt(axMps2 * axMps2 + ayMps2 * ayMps2 + azMps2 * azMps2)

    val gxDps: Double get() = gxRaw.toDouble() / GYRO_LSB_PER_DPS
    val gyDps: Double get() = gyRaw.toDouble() / GYRO_LSB_PER_DPS
    val gzDps: Double get() = gzRaw.toDouble() / GYRO_LSB_PER_DPS

    val gyroMagDps: Double get() = sqrt(gxDps * gxDps + gyDps * gyDps + gzDps * gzDps)

    val mxUt: Double get() = mxRaw.toDouble() / MAG_LSB_PER_UT
    val myUt: Double get() = myRaw.toDouble() / MAG_LSB_PER_UT
    val mzUt: Double get() = mzRaw.toDouble() / MAG_LSB_PER_UT

    val magMagUt: Double get() = sqrt(mxUt * mxUt + myUt * myUt + mzUt * mzUt)

    val sampleFlags: SampleFlags
        get() = SampleFlags.fromRaw(flags)

    val isMagValid: Boolean
        get() = (flags and SampleFlags.BIT_MAG_VALID) != 0

    val isPreTrigger: Boolean
        get() = (flags and SampleFlags.BIT_PRE_TRIGGER) != 0

    val isStationary: Boolean
        get() = (flags and SampleFlags.BIT_STATIONARY) != 0

    val isMagCalRaw: Boolean
        get() = (flags and SampleFlags.BIT_MAG_CAL_RAW) != 0

    companion object {
        const val ACCEL_LSB_PER_G: Double = 2048.0
        const val GRAVITY_MPS2: Double = 9.80665
        const val GYRO_LSB_PER_DPS: Double = 8.192
        const val MAG_LSB_PER_UT: Double = 40.96

        fun fromPhysical(
            timestampMs: Long,
            axMps2: Double = 0.0,
            ayMps2: Double = 0.0,
            azMps2: Double = GRAVITY_MPS2,
            gxDps: Double = 0.0,
            gyDps: Double = 0.0,
            gzDps: Double = 0.0,
            mxUt: Double = 0.0,
            myUt: Double = 0.0,
            mzUt: Double = 0.0,
            flags: Int = SampleFlags.BIT_MAG_VALID,
        ): RawTelemetrySample = RawTelemetrySample(
            timestampMs = timestampMs,
            axRaw = clampInt16((axMps2 / GRAVITY_MPS2) * ACCEL_LSB_PER_G),
            ayRaw = clampInt16((ayMps2 / GRAVITY_MPS2) * ACCEL_LSB_PER_G),
            azRaw = clampInt16((azMps2 / GRAVITY_MPS2) * ACCEL_LSB_PER_G),
            gxRaw = clampInt16(gxDps * GYRO_LSB_PER_DPS),
            gyRaw = clampInt16(gyDps * GYRO_LSB_PER_DPS),
            gzRaw = clampInt16(gzDps * GYRO_LSB_PER_DPS),
            mxRaw = clampInt16(mxUt * MAG_LSB_PER_UT),
            myRaw = clampInt16(myUt * MAG_LSB_PER_UT),
            mzRaw = clampInt16(mzUt * MAG_LSB_PER_UT),
            flags = flags,
        )

        private fun clampInt16(value: Double): Int {
            require(value.isFinite()) { "Physical sensor value must be finite, got $value" }
            return value.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        }
    }
}

data class TelemetryChunk(
    val flightId: Int,
    val firstIdx: Long,
    val samples: List<RawTelemetrySample>,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "TelemetryChunk.flightId must be uint16 (0..65535), got $flightId"
        }
        require(firstIdx in 0L..0xFFFFFFFFL) {
            "TelemetryChunk.firstIdx must be uint32 (0..4294967295), got $firstIdx"
        }
    }
}

data class FlightSummary(
    val flightId: Int,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val durationSec: Double,
    val throwCount: Int = 0,
    val avgFlightSpeedMps: Double = 0.0,
    val peakSpeedMps: Double = 0.0,
    val peakSpeedKmh: Double = 0.0,
    val peakMagRpm: Double = 0.0,
    val avgMagRpm: Double = 0.0,
    val peakGyroRpm: Double = 0.0,
    val peakAccelG: Double = 0.0,
    val maxAbsRollDeg: Double = 0.0,
    val maxAbsPitchDeg: Double = 0.0,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "FlightSummary.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "FlightSummary.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "FlightSummary.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(throwCount >= 0) {
            "FlightSummary.throwCount must be >= 0, got $throwCount"
        }
    }
}

data class SavedFlightMeta(
    val id: String,
    val flightId: Int,
    val savedAtEpochMs: Long,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val durationSec: Double,
    val summary: FlightSummary,
    val throwCount: Int = summary.throwCount,
) {
    init {
        require(id.isNotBlank()) { "SavedFlightMeta.id must not be blank" }
        require(flightId in 0..0xFFFF) {
            "SavedFlightMeta.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "SavedFlightMeta.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "SavedFlightMeta.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
    }
}

data class SavedFlight(
    val meta: SavedFlightMeta,
    val samples: List<RawTelemetrySample>,
)

data class PartialTransferState(
    val flightId: Int,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val samples: List<RawTelemetrySample?>,
    val receivedMask: List<Boolean>,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "PartialTransferState.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "PartialTransferState.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "PartialTransferState.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(samples.size == sampleCount) {
            "PartialTransferState.samples.size (${samples.size}) must equal sampleCount ($sampleCount)"
        }
        require(receivedMask.size == sampleCount) {
            "PartialTransferState.receivedMask.size (${receivedMask.size}) must equal sampleCount ($sampleCount)"
        }
    }

    val receivedCount: Int
        get() = receivedMask.count { it }

    val nextMissingIdx: Int
        get() {
            val firstFalse = receivedMask.indexOfFirst { !it }
            return if (firstFalse >= 0) firstFalse else sampleCount
        }

    val isComplete: Boolean
        get() = sampleCount > 0 &&
            receivedMask.all { it } &&
            samples.all { it != null }
}

sealed class BleConnectionState {
    abstract val label: String
    val isConnected: Boolean
        get() = this is Connected

    data object Disconnected : BleConnectionState() {
        override val label: String = "Disconnected"
    }

    data object Scanning : BleConnectionState() {
        override val label: String = "Scanning"
    }

    data class Connecting(
        val deviceName: String? = null,
        val address: String? = null,
    ) : BleConnectionState() {
        override val label: String = "Connecting"
    }

    data class Connected(
        val deviceName: String? = null,
        val address: String = "",
    ) : BleConnectionState() {
        override val label: String = "Connected"
    }
}

data class DiscoveredBleDevice(
    val name: String?,
    val address: String,
    val rssi: Int,
)

data class TransferProgress(
    val flightId: Int,
    val receivedSamples: Int,
    val totalSamples: Int,
    val elapsedMs: Long,
    val bytesPerSecond: Double,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "TransferProgress.flightId must be uint16 (0..65535), got $flightId"
        }
        require(receivedSamples >= 0) {
            "TransferProgress.receivedSamples must be >= 0, got $receivedSamples"
        }
        require(totalSamples >= 0) {
            "TransferProgress.totalSamples must be >= 0, got $totalSamples"
        }
        require(elapsedMs >= 0L) {
            "TransferProgress.elapsedMs must be >= 0, got $elapsedMs"
        }
    }

    val fraction: Float
        get() = if (totalSamples > 0) {
            (receivedSamples.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val throughputKbPerSec: Double
        get() = bytesPerSecond / 1000.0
}
