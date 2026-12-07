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

    data object Calibrate : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_CALIBRATE
        override val payloadSizeBytes: Int = 1
    }

    data object ZeroYawVel : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_ZERO_YAW_VEL
        override val payloadSizeBytes: Int = 1
    }
}
