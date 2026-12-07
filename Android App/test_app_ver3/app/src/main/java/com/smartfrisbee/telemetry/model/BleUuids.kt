package com.smartfrisbee.telemetry.model

import java.util.UUID

object BleUuids {
    val SERVICE_UUID: UUID = UUID.fromString("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val STATUS_CHAR_UUID: UUID = UUID.fromString("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val DATA_CHAR_UUID: UUID = UUID.fromString("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val CONTROL_CHAR_UUID: UUID = UUID.fromString("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val TARGET_MTU: Int = 247
    const val ATT_HEADER_OVERHEAD_BYTES: Int = 3

    const val STATUS_PAYLOAD_BYTES: Int = 12
    const val DATA_HEADER_BYTES: Int = 6
    const val TELEMETRY_SAMPLE_BYTES: Int = 24
    const val MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU: Int = 9

    const val OPCODE_START_TRANSFER: Byte = 0x01
    const val OPCODE_ACK_FLIGHT: Byte = 0x02
    const val OPCODE_PAUSE_TRANSFER: Byte = 0x03
}
