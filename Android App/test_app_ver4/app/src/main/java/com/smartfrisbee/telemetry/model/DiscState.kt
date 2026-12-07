package com.smartfrisbee.telemetry.model

enum class DiscState(val code: Int) {
    IDLE(0),
    IN_FLIGHT(1),
    STATIC_WAIT(2),
    TRANSFER_READY(3),
    TRANSFERRING(4),
    CALIBRATING_IMU(5),
    CALIBRATING_MAG(6),
    UNKNOWN(-1);

    val isStaticControlAllowed: Boolean
        get() = this == IDLE || this == TRANSFER_READY

    companion object {
        fun fromCode(code: Int): DiscState =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
