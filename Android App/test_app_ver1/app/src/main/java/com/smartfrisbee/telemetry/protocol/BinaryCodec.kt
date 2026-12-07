package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetryChunk
import com.smartfrisbee.telemetry.model.TelemetrySample
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

object BinaryCodec {

    fun decodeStatus(bytes: ByteArray): Result<DiscStatus> {
        if (bytes.size < BleUuids.STATUS_PAYLOAD_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "STATUS payload must be at least ${BleUuids.STATUS_PAYLOAD_BYTES} bytes, got ${bytes.size}"
                )
            )
        }
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val stateCode = bytes[0].toInt() and 0xFF
            val flags = StatusFlags.fromRaw(bytes[1])
            val flightId = buf.getShort(2).toInt() and 0xFFFF
            val sampleCount = buf.getInt(4).toLong() and 0xFFFFFFFFL
            val sampleRateHz = buf.getShort(8).toInt() and 0xFFFF
            val staticMs = buf.getShort(10).toInt() and 0xFFFF

            DiscStatus(
                state = DiscState.fromCode(stateCode),
                flags = flags,
                flightId = flightId,
                sampleCount = sampleCount,
                sampleRateHz = sampleRateHz,
                staticMs = staticMs,
            )
        }
    }

    fun decodeDataChunk(bytes: ByteArray): Result<TelemetryChunk> {
        if (bytes.size < BleUuids.DATA_HEADER_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "DATA chunk must be at least ${BleUuids.DATA_HEADER_BYTES} bytes, got ${bytes.size}"
                )
            )
        }
        val payloadBytes = bytes.size - BleUuids.DATA_HEADER_BYTES
        if (payloadBytes % BleUuids.TELEMETRY_SAMPLE_BYTES != 0) {
            return Result.failure(
                IllegalArgumentException(
                    "DATA chunk sample payload ($payloadBytes bytes) is not a multiple of ${BleUuids.TELEMETRY_SAMPLE_BYTES}"
                )
            )
        }

        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val flightId = buf.getShort(0).toInt() and 0xFFFF
            val firstIdx = buf.getInt(2).toLong() and 0xFFFFFFFFL
            val count = payloadBytes / BleUuids.TELEMETRY_SAMPLE_BYTES

            val samples = ArrayList<TelemetrySample>(count)
            for (i in 0 until count) {
                val base = BleUuids.DATA_HEADER_BYTES + i * BleUuids.TELEMETRY_SAMPLE_BYTES
                samples.add(readSampleFromBuffer(buf, base))
            }

            TelemetryChunk(
                flightId = flightId,
                firstIdx = firstIdx,
                samples = samples,
            )
        }
    }

    fun encodeControl(command: ControlCommand): ByteArray = when (command) {
        is ControlCommand.StartTransfer -> ByteBuffer.allocate(command.payloadSizeBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(command.opcode)
            .putInt(command.startIdx.toInt())
            .array()

        is ControlCommand.AckFlight -> ByteBuffer.allocate(command.payloadSizeBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(command.opcode)
            .putShort(command.flightId.toShort())
            .array()

        ControlCommand.PauseTransfer,
        ControlCommand.Calibrate,
        ControlCommand.ZeroYawVel -> byteArrayOf(command.opcode)
    }

    fun decodeSample(bytes: ByteArray, offset: Int = 0): Result<TelemetrySample> {
        if (offset < 0 || bytes.size - offset < BleUuids.TELEMETRY_SAMPLE_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Need ${BleUuids.TELEMETRY_SAMPLE_BYTES} bytes from offset $offset, buffer size ${bytes.size}"
                )
            )
        }
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            readSampleFromBuffer(buf, offset)
        }
    }

    fun encodeSample(sample: TelemetrySample): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        writeSample(sample, buf)
        return buf.array()
    }

    fun writeSample(sample: TelemetrySample, out: ByteBuffer) {
        require(out.order() == ByteOrder.LITTLE_ENDIAN) {
            "Output ByteBuffer must use LITTLE_ENDIAN byte order"
        }
        require(out.remaining() >= BleUuids.TELEMETRY_SAMPLE_BYTES) {
            "Output ByteBuffer needs at least ${BleUuids.TELEMETRY_SAMPLE_BYTES} remaining bytes, got ${out.remaining()}"
        }
        out.putInt(sample.timestampMs.toInt())
        out.putShort(scaleToInt16(sample.rollDeg, 100.0, "rollDeg"))
        out.putShort(scaleToInt16(sample.pitchDeg, 100.0, "pitchDeg"))
        out.putShort(scaleToInt16(sample.yawDeg, 100.0, "yawDeg"))
        out.putShort(scaleToInt16(sample.aLinXMps2, 100.0, "aLinXMps2"))
        out.putShort(scaleToInt16(sample.aLinYMps2, 100.0, "aLinYMps2"))
        out.putShort(scaleToInt16(sample.aLinZMps2, 100.0, "aLinZMps2"))
        out.putShort(scaleToInt16(sample.velXMps, 100.0, "velXMps"))
        out.putShort(scaleToInt16(sample.velYMps, 100.0, "velYMps"))
        out.putShort(scaleToInt16(sample.velZMps, 100.0, "velZMps"))
        out.putShort(scaleToUInt16(sample.speedMps, 100.0, "speedMps"))
        out.putShort(scaleToInt16(sample.magSpinDps, 1.0, "magSpinDps"))
        out.putShort(scaleToInt16(sample.gyroSpinDps, 1.0, "gyroSpinDps"))
        out.putShort((sample.flags and 0xFFFF).toShort())
        out.putShort((sample.reserved and 0xFFFF).toShort())
    }

    fun readSample(buf: ByteBuffer): TelemetrySample {
        require(buf.order() == ByteOrder.LITTLE_ENDIAN) {
            "Input ByteBuffer must use LITTLE_ENDIAN byte order"
        }
        require(buf.remaining() >= BleUuids.TELEMETRY_SAMPLE_BYTES) {
            "Input ByteBuffer needs at least ${BleUuids.TELEMETRY_SAMPLE_BYTES} remaining bytes, got ${buf.remaining()}"
        }
        val pos = buf.position()
        val sample = readSampleFromBuffer(buf, pos)
        buf.position(pos + BleUuids.TELEMETRY_SAMPLE_BYTES)
        return sample
    }

    private fun readSampleFromBuffer(buf: ByteBuffer, base: Int): TelemetrySample {
        val timestampMs = buf.getInt(base + 0).toLong() and 0xFFFFFFFFL
        val rollDeg = buf.getShort(base + 4).toDouble() / 100.0
        val pitchDeg = buf.getShort(base + 6).toDouble() / 100.0
        val yawDeg = buf.getShort(base + 8).toDouble() / 100.0
        val aLinXMps2 = buf.getShort(base + 10).toDouble() / 100.0
        val aLinYMps2 = buf.getShort(base + 12).toDouble() / 100.0
        val aLinZMps2 = buf.getShort(base + 14).toDouble() / 100.0
        val velXMps = buf.getShort(base + 16).toDouble() / 100.0
        val velYMps = buf.getShort(base + 18).toDouble() / 100.0
        val velZMps = buf.getShort(base + 20).toDouble() / 100.0
        val speedMps = (buf.getShort(base + 22).toInt() and 0xFFFF).toDouble() / 100.0
        val magSpinDps = buf.getShort(base + 24).toDouble()
        val gyroSpinDps = buf.getShort(base + 26).toDouble()
        val flags = buf.getShort(base + 28).toInt() and 0xFFFF
        val reserved = buf.getShort(base + 30).toInt() and 0xFFFF

        return TelemetrySample(
            timestampMs = timestampMs,
            rollDeg = rollDeg,
            pitchDeg = pitchDeg,
            yawDeg = yawDeg,
            aLinXMps2 = aLinXMps2,
            aLinYMps2 = aLinYMps2,
            aLinZMps2 = aLinZMps2,
            velXMps = velXMps,
            velYMps = velYMps,
            velZMps = velZMps,
            speedMps = speedMps,
            magSpinDps = magSpinDps,
            magSpinRpm = magSpinDps / 6.0,
            magSpinHz = magSpinDps / 360.0,
            gyroSpinDps = gyroSpinDps,
            flags = flags,
            reserved = reserved,
        )
    }

    private fun scaleToInt16(value: Double, scale: Double, name: String): Short {
        require(value.isFinite()) { "$name must be finite, got $value" }
        return (value * scale).roundToLong()
            .coerceIn(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong())
            .toShort()
    }

    private fun scaleToUInt16(value: Double, scale: Double, name: String): Short {
        require(value.isFinite() && value >= 0.0) { "$name must be finite and >= 0, got $value" }
        return (value * scale).roundToLong()
            .coerceIn(0L, 0xFFFFL)
            .toInt()
            .toShort()
    }
}
