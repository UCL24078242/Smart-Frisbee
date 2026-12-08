package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BinaryCodecTest {

    private fun buildStatusBytes(
        state: Int,
        flags: Int,
        flightId: Int,
        sampleCount: Long,
        sampleRateHz: Int,
        staticMs: Int,
        trailingBytes: Int = 0,
    ): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.STATUS_PAYLOAD_BYTES + trailingBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.put(state.toByte())
        buf.put(flags.toByte())
        buf.putShort(flightId.toShort())
        buf.putInt(sampleCount.toInt())
        buf.putShort(sampleRateHz.toShort())
        buf.putShort(staticMs.toShort())
        repeat(trailingBytes) { buf.put(0xAA.toByte()) }
        return buf.array()
    }

    private fun buildRawSampleBytes(
        timestampMs: Long = 0L,
        axRaw: Short = 0,
        ayRaw: Short = 0,
        azRaw: Short = 2048,
        gxRaw: Short = 0,
        gyRaw: Short = 0,
        gzRaw: Short = 0,
        mxRaw: Short = 0,
        myRaw: Short = 0,
        mzRaw: Short = 0,
        flags: Int = 0,
    ): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(timestampMs.toInt())
        buf.putShort(axRaw)
        buf.putShort(ayRaw)
        buf.putShort(azRaw)
        buf.putShort(gxRaw)
        buf.putShort(gyRaw)
        buf.putShort(gzRaw)
        buf.putShort(mxRaw)
        buf.putShort(myRaw)
        buf.putShort(mzRaw)
        buf.putShort(flags.toShort())
        return buf.array()
    }

    private fun buildDataChunkBytes(
        flightId: Int,
        firstIdx: Long,
        samplePayloads: List<ByteArray>,
    ): ByteArray {
        val buf = ByteBuffer.allocate(
            BleUuids.DATA_HEADER_BYTES + samplePayloads.sumOf { it.size }
        ).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(flightId.toShort())
        buf.putInt(firstIdx.toInt())
        for (sample in samplePayloads) {
            buf.put(sample)
        }
        return buf.array()
    }

    @Test
    fun decodeStatusParsesV3SpecFixtureAndDerivedDuration() {
        val payload = buildStatusBytes(
            state = 3,
            flags = 0x06,
            flightId = 4,
            sampleCount = 900L,
            sampleRateHz = 300,
            staticMs = 4000,
        )

        val status = BinaryCodec.decodeStatus(payload).getOrThrow()

        assertEquals(DiscState.TRANSFER_READY, status.state)
        assertFalse(status.flags.psramFull)
        assertTrue(status.flags.magOk)
        assertTrue(status.flags.imuOk)
        assertEquals(0x06, status.flags.raw)
        assertEquals(4, status.flightId)
        assertEquals(900L, status.sampleCount)
        assertEquals(300, status.sampleRateHz)
        assertEquals(4000, status.staticMs)
        assertEquals(3.0, status.estimatedDurationSec, 1e-9)
        assertEquals(900L * 24L, status.payloadBytes)
    }

    @Test
    fun decodeStatusMapsAllDiscStatesAndUnknownCodes() {
        val expected = mapOf(
            0 to DiscState.IDLE,
            1 to DiscState.IN_FLIGHT,
            2 to DiscState.STATIC_WAIT,
            3 to DiscState.TRANSFER_READY,
            4 to DiscState.TRANSFERRING,
            5 to DiscState.CALIBRATING_IMU,
            6 to DiscState.CALIBRATING_MAG,
            7 to DiscState.UNKNOWN,
            255 to DiscState.UNKNOWN,
        )
        for ((code, state) in expected) {
            val payload = buildStatusBytes(
                state = code,
                flags = 0,
                flightId = 0,
                sampleCount = 0L,
                sampleRateHz = 0,
                staticMs = 0,
            )
            assertEquals(state, BinaryCodec.decodeStatus(payload).getOrThrow().state)
        }
    }

    @Test
    fun decodeStatusExtractsAllStatusFlagBitmasks() {
        val masks = listOf(0x00, 0x01, 0x02, 0x04, 0x07, 0x08, 0x10, 0x1F, 0xFF)
        for (mask in masks) {
            val payload = buildStatusBytes(
                state = 0,
                flags = mask,
                flightId = 1,
                sampleCount = 10L,
                sampleRateHz = 300,
                staticMs = 0,
            )
            val flags = BinaryCodec.decodeStatus(payload).getOrThrow().flags
            assertEquals(mask, flags.raw)
            assertEquals((mask and 0x01) != 0, flags.psramFull)
            assertEquals((mask and 0x02) != 0, flags.magOk)
            assertEquals((mask and 0x04) != 0, flags.imuOk)
            assertEquals((mask and 0x08) != 0, flags.imuCalibrated)
            assertEquals((mask and 0x10) != 0, flags.magCalibrated)
        }
    }

    @Test
    fun decodeStatusHandlesUnsignedExtremesWithoutSignExtension() {
        val highBit = buildStatusBytes(
            state = 4,
            flags = 0x80,
            flightId = 0x8001,
            sampleCount = 0x80000001L,
            sampleRateHz = 0x8002,
            staticMs = 0x8003,
        )
        val decodedHighBit = BinaryCodec.decodeStatus(highBit).getOrThrow()
        assertEquals(0x8001, decodedHighBit.flightId)
        assertEquals(0x80000001L, decodedHighBit.sampleCount)
        assertEquals(0x8002, decodedHighBit.sampleRateHz)
        assertEquals(0x8003, decodedHighBit.staticMs)

        val maxValues = buildStatusBytes(
            state = 4,
            flags = 0xFF,
            flightId = 0xFFFF,
            sampleCount = 0xFFFFFFFFL,
            sampleRateHz = 0xFFFF,
            staticMs = 0xFFFF,
        )
        val decodedMax = BinaryCodec.decodeStatus(maxValues).getOrThrow()
        assertEquals(65535, decodedMax.flightId)
        assertEquals(4294967295L, decodedMax.sampleCount)
        assertEquals(65535, decodedMax.sampleRateHz)
        assertEquals(65535, decodedMax.staticMs)
    }

    @Test
    fun decodeStatusRejectsShortPayloadsAndAllowsTrailingBytes() {
        for (len in listOf(0, 1, 11)) {
            assertTrue(
                "Expected failure for $len-byte STATUS payload",
                BinaryCodec.decodeStatus(ByteArray(len)).isFailure,
            )
        }
        val extended = buildStatusBytes(
            state = 1,
            flags = 0x02,
            flightId = 12,
            sampleCount = 500L,
            sampleRateHz = 300,
            staticMs = 1500,
            trailingBytes = 1,
        )
        val decoded = BinaryCodec.decodeStatus(extended).getOrThrow()
        assertEquals(DiscState.IN_FLIGHT, decoded.state)
        assertEquals(12, decoded.flightId)
        assertEquals(500L, decoded.sampleCount)
    }

    @Test
    fun decodeDataChunkSupports24ByteRawSamplesZeroToTen() {
        for (count in listOf(0, 1, 9, 10)) {
            val samplePayloads = (0 until count).map { i ->
                buildRawSampleBytes(
                    timestampMs = (i * 3).toLong(),
                    axRaw = (2048 * (i + 1)).toShort(),
                    gzRaw = (8192).toShort(),
                    mxRaw = (4096).toShort(),
                    flags = SampleFlags.BIT_MAG_VALID,
                )
            }
            val packet = buildDataChunkBytes(
                flightId = 9,
                firstIdx = 42L,
                samplePayloads = samplePayloads,
            )
            assertEquals(6 + count * 24, packet.size)

            val chunk = BinaryCodec.decodeDataChunk(packet).getOrThrow()
            assertEquals(9, chunk.flightId)
            assertEquals(42L, chunk.firstIdx)
            assertEquals(count, chunk.samples.size)
            for (i in 0 until count) {
                assertEquals((i * 3).toLong(), chunk.samples[i].timestampMs)
                assertEquals((i + 1).toDouble(), chunk.samples[i].axG, 1e-9)
                assertEquals(1000.0, chunk.samples[i].gzDps, 1e-9)
                assertEquals(100.0, chunk.samples[i].mxUt, 1e-9)
                assertTrue(chunk.samples[i].isMagValid)
            }
        }
    }

    @Test
    fun decodeDataChunkAppliesExactRawScalingAndUnsignedFields() {
        val sampleBytes = buildRawSampleBytes(
            timestampMs = 0x80000001L,
            axRaw = Short.MIN_VALUE,
            ayRaw = -2048,
            azRaw = Short.MAX_VALUE,
            gxRaw = -8192,
            gyRaw = 4096,
            gzRaw = Short.MIN_VALUE,
            mxRaw = -4096,
            myRaw = 2048,
            mzRaw = Short.MAX_VALUE,
            flags = 0x8007,
        )
        val packet = buildDataChunkBytes(
            flightId = 0xFFFF,
            firstIdx = 0xFFFFFFFFL,
            samplePayloads = listOf(sampleBytes),
        )

        val chunk = BinaryCodec.decodeDataChunk(packet).getOrThrow()
        assertEquals(65535, chunk.flightId)
        assertEquals(4294967295L, chunk.firstIdx)
        val s = chunk.samples.single()

        assertEquals(0x80000001L, s.timestampMs)
        assertEquals(Short.MIN_VALUE.toInt(), s.axRaw)
        assertEquals(-1.0, s.ayG, 1e-9)
        assertEquals(-RawTelemetrySample.GRAVITY_MPS2, s.ayMps2, 1e-9)
        assertEquals(-1000.0, s.gxDps, 1e-9)
        assertEquals(500.0, s.gyDps, 1e-9)
        assertEquals(Short.MIN_VALUE / 8.192, s.gzDps, 1e-9)
        assertEquals(-100.0, s.mxUt, 1e-9)
        assertEquals(50.0, s.myUt, 1e-9)
        assertEquals(Short.MAX_VALUE / 40.96, s.mzUt, 1e-9)
        assertEquals(0x8007, s.flags)
        assertTrue(s.isMagValid)
        assertTrue(s.isPreTrigger)
        assertTrue(s.isStationary)
    }

    @Test
    fun decodeDataChunkRejectsMalformedOrMisalignedPayloads() {
        for (len in listOf(0, 1, 5, 7, 29, 31, 221)) {
            assertTrue(
                "Expected failure for $len-byte DATA chunk",
                BinaryCodec.decodeDataChunk(ByteArray(len)).isFailure,
            )
        }
    }

    @Test
    fun encodeControlProducesExactLittleEndianCommandPayloads() {
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0x00, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0L)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x78, 0x56, 0x34, 0x12),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0x12345678L)),
        )
        assertArrayEquals(
            byteArrayOf(0x01, -1, -1, -1, -1),
            BinaryCodec.encodeControl(ControlCommand.StartTransfer(0xFFFFFFFFL)),
        )

        assertArrayEquals(
            byteArrayOf(0x02, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(0)),
        )
        assertArrayEquals(
            byteArrayOf(0x02, 0x34, 0x12),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(0x1234)),
        )
        assertArrayEquals(
            byteArrayOf(0x02, -1, -1),
            BinaryCodec.encodeControl(ControlCommand.AckFlight(65535)),
        )

        assertArrayEquals(byteArrayOf(0x03), BinaryCodec.encodeControl(ControlCommand.PauseTransfer))
        assertArrayEquals(byteArrayOf(0x04), BinaryCodec.encodeControl(ControlCommand.CalibrateImu))
        assertArrayEquals(byteArrayOf(0x05), BinaryCodec.encodeControl(ControlCommand.StartMagCal))
        assertArrayEquals(byteArrayOf(0x06), BinaryCodec.encodeControl(ControlCommand.StopMagCal))
        assertArrayEquals(byteArrayOf(0x08), BinaryCodec.encodeControl(ControlCommand.ClearBuffer))
        assertArrayEquals(
            byteArrayOf(0x09, 0x00, 0x00, 0x00, 0x00),
            BinaryCodec.encodeControl(ControlCommand.ForceTransfer(0L)),
        )
        assertArrayEquals(
            byteArrayOf(0x09, 0x78, 0x56, 0x34, 0x12),
            BinaryCodec.encodeControl(ControlCommand.ForceTransfer(0x12345678L)),
        )
        assertArrayEquals(
            byteArrayOf(0x09, -1, -1, -1, -1),
            BinaryCodec.encodeControl(ControlCommand.ForceTransfer(0xFFFFFFFFL)),
        )

        val b = doubleArrayOf(14.25, -22.5, 9.75)
        val a = doubleArrayOf(
            1.04, 0.03, -0.02,
            0.03, 0.96, 0.01,
            -0.02, 0.01, 1.02,
        )
        val fieldUt = 47.5
        val setMagBytes = BinaryCodec.encodeControl(
            ControlCommand.SetMagCal(
                hardIronUt = b,
                softIronMatrix = a,
                fieldStrengthUt = fieldUt,
            )
        )
        assertEquals(53, setMagBytes.size)
        assertEquals(0x07.toByte(), setMagBytes[0])
        val le = java.nio.ByteBuffer.wrap(setMagBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 3) {
            assertEquals(b[i].toFloat(), le.getFloat(1 + i * 4), 1e-6f)
        }
        for (i in 0 until 9) {
            assertEquals(a[i].toFloat(), le.getFloat(13 + i * 4), 1e-6f)
        }
        assertEquals(fieldUt.toFloat(), le.getFloat(49), 1e-6f)
    }

    @Test
    fun decodeDataChunkDecodesLiveMagCalStreamWithMagCalRawFlag() {
        val rawSampleBytes = buildRawSampleBytes(
            timestampMs = 1234L,
            mxRaw = (55.0 * RawTelemetrySample.MAG_LSB_PER_UT).toInt().toShort(),
            myRaw = (-32.0 * RawTelemetrySample.MAG_LSB_PER_UT).toInt().toShort(),
            mzRaw = (19.0 * RawTelemetrySample.MAG_LSB_PER_UT).toInt().toShort(),
            flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_MAG_CAL_RAW,
        )
        val chunkBytes = buildDataChunkBytes(
            flightId = BleUuids.MAG_CAL_FLIGHT_ID,
            firstIdx = 42L,
            samplePayloads = listOf(rawSampleBytes),
        )
        assertEquals(30, chunkBytes.size)
        val decoded = BinaryCodec.decodeDataChunk(chunkBytes).getOrThrow()
        assertEquals(0xFFFF, decoded.flightId)
        assertEquals(42L, decoded.firstIdx)
        val sample = decoded.samples.single()
        assertTrue(sample.isMagValid)
        assertTrue(sample.isMagCalRaw)
        assertEquals(55.0, sample.mxUt, 0.05)
        assertEquals(-32.0, sample.myUt, 0.05)
        assertEquals(19.0, sample.mzUt, 0.05)
    }

    @Test
    fun encodeAndDecodeSampleRoundTripIsBitExact() {
        val fixtures = listOf(
            RawTelemetrySample(0L, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            RawTelemetrySample(
                timestampMs = 0xFFFFFFFFL,
                axRaw = -12345,
                ayRaw = 23456,
                azRaw = Short.MIN_VALUE.toInt(),
                gxRaw = Short.MAX_VALUE.toInt(),
                gyRaw = -8192,
                gzRaw = 16384,
                mxRaw = -4096,
                myRaw = 2048,
                mzRaw = -512,
                flags = 0xFFFF,
            ),
        )

        for (fixture in fixtures) {
            val encoded = BinaryCodec.encodeSample(fixture)
            assertEquals(24, encoded.size)
            val decoded = BinaryCodec.decodeSample(encoded).getOrThrow()
            assertEquals(fixture, decoded)
        }

        assertTrue(BinaryCodec.decodeSample(ByteArray(23)).isFailure)
        assertTrue(BinaryCodec.decodeSample(ByteArray(30), offset = 7).isFailure)
        assertTrue(BinaryCodec.decodeSample(ByteArray(24), offset = -1).isFailure)
    }
}
