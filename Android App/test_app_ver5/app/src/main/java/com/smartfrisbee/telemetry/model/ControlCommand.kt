package com.smartfrisbee.telemetry.model

sealed class ControlCommand {
    abstract val opcode: Byte
    abstract val payloadSizeBytes: Int

    data class StartTransfer(val startIdx: Long) : ControlCommand() {
        init {
            require(startIdx in 0L..0xFFFFFFFFL) {
                "StartTransfer.startIdx must be uint32 (0..4294967295), got $startIdx"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_START_TRANSFER
        override val payloadSizeBytes: Int = 5
    }

    data class AckFlight(val flightId: Int) : ControlCommand() {
        init {
            require(flightId in 0..0xFFFF) {
                "AckFlight.flightId must be uint16 (0..65535), got $flightId"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_ACK_FLIGHT
        override val payloadSizeBytes: Int = 3
    }

    data object PauseTransfer : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_PAUSE_TRANSFER
        override val payloadSizeBytes: Int = 1
    }

    data object CalibrateImu : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_CALIBRATE_IMU
        override val payloadSizeBytes: Int = 1
    }

    data object StartMagCal : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_START_MAG_CAL
        override val payloadSizeBytes: Int = 1
    }

    data object StopMagCal : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_STOP_MAG_CAL
        override val payloadSizeBytes: Int = 1
    }

    data object ClearBuffer : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_CLEAR_BUFFER
        override val payloadSizeBytes: Int = 1
    }

    data class ForceTransfer(val startIdx: Long) : ControlCommand() {
        init {
            require(startIdx in 0L..0xFFFFFFFFL) {
                "ForceTransfer.startIdx must be uint32 (0..4294967295), got $startIdx"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_FORCE_TRANSFER
        override val payloadSizeBytes: Int = 5
    }

    data class SetMagCal(
        val hardIronUt: DoubleArray,
        val softIronMatrix: DoubleArray,
        val fieldStrengthUt: Double,
    ) : ControlCommand() {
        init {
            require(hardIronUt.size == 3 && hardIronUt.all { it.isFinite() }) {
                "SetMagCal.hardIronUt must have 3 finite entries"
            }
            require(softIronMatrix.size == 9 && softIronMatrix.all { it.isFinite() }) {
                "SetMagCal.softIronMatrix must have 9 finite entries (row-major 3x3)"
            }
            require(fieldStrengthUt.isFinite() && fieldStrengthUt > 0.0) {
                "SetMagCal.fieldStrengthUt must be finite and > 0, got $fieldStrengthUt"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_SET_MAG_CAL
        override val payloadSizeBytes: Int = BleUuids.SET_MAG_CAL_PAYLOAD_BYTES

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SetMagCal) return false
            return hardIronUt.contentEquals(other.hardIronUt) &&
                softIronMatrix.contentEquals(other.softIronMatrix) &&
                fieldStrengthUt == other.fieldStrengthUt
        }

        override fun hashCode(): Int {
            var result = hardIronUt.contentHashCode()
            result = 31 * result + softIronMatrix.contentHashCode()
            result = 31 * result + fieldStrengthUt.hashCode()
            return result
        }
    }
}
