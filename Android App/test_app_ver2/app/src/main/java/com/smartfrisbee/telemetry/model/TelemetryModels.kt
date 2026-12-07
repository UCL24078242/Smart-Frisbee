package com.smartfrisbee.telemetry.model

import com.smartfrisbee.telemetry.analysis.ThrowSummaryBadge

data class StatusFlags(
    val psramFull: Boolean = false,
    val magOk: Boolean = false,
    val calibrated: Boolean = false,
    val raw: Int = (if (psramFull) BIT_PSRAM_FULL else 0) or
        (if (magOk) BIT_MAG_OK else 0) or
        (if (calibrated) BIT_CALIBRATED else 0),
) {
    init {
        require(raw in 0..0xFF) {
            "StatusFlags.raw must be uint8 (0..255), got $raw"
        }
    }

    companion object {
        const val BIT_PSRAM_FULL: Int = 0x01
        const val BIT_MAG_OK: Int = 0x02
        const val BIT_CALIBRATED: Int = 0x04

        fun fromRaw(rawByte: Int): StatusFlags {
            val masked = rawByte and 0xFF
            return StatusFlags(
                psramFull = (masked and BIT_PSRAM_FULL) != 0,
                magOk = (masked and BIT_MAG_OK) != 0,
                calibrated = (masked and BIT_CALIBRATED) != 0,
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
    val zuptActive: Boolean = false,
    val magHandoverActive: Boolean = false,
    val raw: Int = (if (zuptActive) BIT_ZUPT else 0) or
        (if (magHandoverActive) BIT_MAG_HANDOVER else 0),
) {
    init {
        require(raw in 0..0xFFFF) {
            "SampleFlags.raw must be uint16 (0..65535), got $raw"
        }
    }

    companion object {
        const val BIT_ZUPT: Int = 0x0001
        const val BIT_MAG_HANDOVER: Int = 0x0002

        fun fromRaw(rawWord: Int): SampleFlags {
            val masked = rawWord and 0xFFFF
            return SampleFlags(
                zuptActive = (masked and BIT_ZUPT) != 0,
                magHandoverActive = (masked and BIT_MAG_HANDOVER) != 0,
                raw = masked,
            )
        }
    }
}

data class TelemetrySample(
    val timestampMs: Long,
    val rollDeg: Double,
    val pitchDeg: Double,
    val yawDeg: Double,
    val aLinXMps2: Double,
    val aLinYMps2: Double,
    val aLinZMps2: Double,
    val velXMps: Double,
    val velYMps: Double,
    val velZMps: Double,
    val speedMps: Double,
    val magSpinDps: Double,
    val magSpinRpm: Double = magSpinDps / 6.0,
    val magSpinHz: Double = magSpinDps / 360.0,
    val gyroSpinDps: Double,
    val flags: Int = 0,
    val reserved: Int = 0,
) {
    init {
        require(timestampMs in 0L..0xFFFFFFFFL) {
            "TelemetrySample.timestampMs must be uint32 (0..4294967295), got $timestampMs"
        }
        require(speedMps >= 0.0) {
            "TelemetrySample.speedMps decoded from uint16 must be >= 0.0, got $speedMps"
        }
        require(flags in 0..0xFFFF) {
            "TelemetrySample.flags must be uint16 (0..65535), got $flags"
        }
        require(reserved in 0..0xFFFF) {
            "TelemetrySample.reserved must be uint16 (0..65535), got $reserved"
        }
    }

    val sampleFlags: SampleFlags
        get() = SampleFlags.fromRaw(flags)

    val isZuptActive: Boolean
        get() = (flags and SampleFlags.BIT_ZUPT) != 0

    val isMagHandoverActive: Boolean
        get() = (flags and SampleFlags.BIT_MAG_HANDOVER) != 0
}

data class TelemetryChunk(
    val flightId: Int,
    val firstIdx: Long,
    val samples: List<TelemetrySample>,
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
    val peakSpeedMps: Double,
    val peakSpeedKmh: Double,
    val peakSpinRpm: Double,
    val peakSpinDps: Double,
    val maxAbsRollDeg: Double,
    val maxAbsPitchDeg: Double,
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
    val throwBadge: ThrowSummaryBadge? = null,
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
    val samples: List<TelemetrySample>,
)

data class PartialTransferState(
    val flightId: Int,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val samples: List<TelemetrySample?>,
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
