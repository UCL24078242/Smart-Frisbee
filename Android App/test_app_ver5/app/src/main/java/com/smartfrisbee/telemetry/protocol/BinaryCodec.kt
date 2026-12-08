package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetryChunk
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

            val samples = ArrayList<RawTelemetrySample>(count)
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

        is ControlCommand.ForceTransfer -> ByteBuffer.allocate(command.payloadSizeBytes)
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
        ControlCommand.CalibrateImu,
        ControlCommand.StartMagCal,
        ControlCommand.StopMagCal,
        ControlCommand.ClearBuffer -> byteArrayOf(command.opcode)

        is ControlCommand.SetMagCal -> ByteBuffer.allocate(command.payloadSizeBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                put(command.opcode)
                for (i in 0 until 3) {
                    putFloat(command.hardIronUt[i].toFloat())
                }
                for (i in 0 until 9) {
                    putFloat(command.softIronMatrix[i].toFloat())
                }
                putFloat(command.fieldStrengthUt.toFloat())
            }
            .array()
    }

    fun decodeSample(bytes: ByteArray, offset: Int = 0): Result<RawTelemetrySample> {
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

    fun encodeSample(sample: RawTelemetrySample): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        writeSample(sample, buf)
        return buf.array()
    }

    fun writeSample(sample: RawTelemetrySample, out: ByteBuffer) {
        require(out.order() == ByteOrder.LITTLE_ENDIAN) {
            "Output ByteBuffer must use LITTLE_ENDIAN byte order"
        }
        require(out.remaining() >= BleUuids.TELEMETRY_SAMPLE_BYTES) {
            "Output ByteBuffer needs at least ${BleUuids.TELEMETRY_SAMPLE_BYTES} remaining bytes, got ${out.remaining()}"
        }
        out.putInt(sample.timestampMs.toInt())
        out.putShort(sample.axRaw.toShort())
        out.putShort(sample.ayRaw.toShort())
        out.putShort(sample.azRaw.toShort())
        out.putShort(sample.gxRaw.toShort())
        out.putShort(sample.gyRaw.toShort())
        out.putShort(sample.gzRaw.toShort())
        out.putShort(sample.mxRaw.toShort())
        out.putShort(sample.myRaw.toShort())
        out.putShort(sample.mzRaw.toShort())
        out.putShort((sample.flags and 0xFFFF).toShort())
    }

    fun readSample(buf: ByteBuffer): RawTelemetrySample {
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

    private fun readSampleFromBuffer(buf: ByteBuffer, base: Int): RawTelemetrySample {
        val timestampMs = buf.getInt(base + 0).toLong() and 0xFFFFFFFFL
        val axRaw = buf.getShort(base + 4).toInt()
        val ayRaw = buf.getShort(base + 6).toInt()
        val azRaw = buf.getShort(base + 8).toInt()
        val gxRaw = buf.getShort(base + 10).toInt()
        val gyRaw = buf.getShort(base + 12).toInt()
        val gzRaw = buf.getShort(base + 14).toInt()
        val mxRaw = buf.getShort(base + 16).toInt()
        val myRaw = buf.getShort(base + 18).toInt()
        val mzRaw = buf.getShort(base + 20).toInt()
        val flags = buf.getShort(base + 22).toInt() and 0xFFFF

        return RawTelemetrySample(
            timestampMs = timestampMs,
            axRaw = axRaw,
            ayRaw = ayRaw,
            azRaw = azRaw,
            gxRaw = gxRaw,
            gyRaw = gyRaw,
            gzRaw = gzRaw,
            mxRaw = mxRaw,
            myRaw = myRaw,
            mzRaw = mzRaw,
            flags = flags,
        )
    }
}
