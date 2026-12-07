package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.SampleFlags
import com.smartfrisbee.telemetry.model.TelemetrySample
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

    private fun buildSampleBytes(
        timestampMs: Long = 0L,
        rollCdeg: Short = 0,
        pitchCdeg: Short = 0,
        yawCdeg: Short = 0,
        aLinXCms2: Short = 0,
        aLinYCms2: Short = 0,
        aLinZCms2: Short = 0,
        velXCms: Short = 0,
        velYCms: Short = 0,
        velZCms: Short = 0,
        speedCms: Int = 0,
        magSpinDps: Short = 0,
        gyroSpinDps: Short = 0,
        flags: Int = 0,
        reserved: Int = 0,
    ): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(timestampMs.toInt())
        buf.putShort(rollCdeg)
        buf.putShort(pitchCdeg)
        buf.putShort(yawCdeg)
        buf.putShort(aLinXCms2)
        buf.putShort(aLinYCms2)
        buf.putShort(aLinZCms2)
        buf.putShort(velXCms)
        buf.putShort(velYCms)
        buf.putShort(velZCms)
        buf.putShort(speedCms.toShort())
        buf.putShort(magSpinDps)
        buf.putShort(gyroSpinDps)
        buf.putShort(flags.toShort())
        buf.putShort(reserved.toShort())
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
    fun decodeStatusParsesSpecFixtureAndDerivedDuration() {
        val payload = buildStatusBytes(
            state = 3,
            flags = 0x06,
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )

        val status = BinaryCodec.decodeStatus(payload).getOrThrow()

        assertEquals(DiscState.TRANSFER_READY, status.state)
        assertFalse(status.flags.psramFull)
        assertTrue(status.flags.magOk)
        assertTrue(status.flags.calibrated)
        assertEquals(0x06, status.flags.raw)
        assertEquals(4, status.flightId)
        assertEquals(1240L, status.sampleCount)
        assertEquals(100, status.sampleRateHz)
        assertEquals(4000, status.staticMs)
        assertEquals(12.4, status.estimatedDurationSec, 1e-9)
    }

    @Test
    fun decodeStatusMapsAllDiscStatesAndUnknownCodes() {
        val expected = mapOf(
            0 to DiscState.IDLE,
            1 to DiscState.IN_FLIGHT,
            2 to DiscState.STATIC_WAIT,
            3 to DiscState.TRANSFER_READY,
            4 to DiscState.TRANSFERRING,
            5 to DiscState.UNKNOWN,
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
        val masks = listOf(0x00, 0x01, 0x02, 0x04, 0x07, 0xFF)
        for (mask in masks) {
            val payload = buildStatusBytes(
                state = 0,
                flags = mask,
                flightId = 1,
                sampleCount = 10L,
                sampleRateHz = 100,
                staticMs = 0,
            )
            val flags = BinaryCodec.decodeStatus(payload).getOrThrow().flags
            assertEquals(mask, flags.raw)
            assertEquals((mask and 0x01) != 0, flags.psramFull)
            assertEquals((mask and 0x02) != 0, flags.magOk)
            assertEquals((mask and 0x04) != 0, flags.calibrated)
        }
    }

    @Test
    fun decodeStatusHandlesUnsignedExtremesWithoutSignExtension() {
        val zeros = buildStatusBytes(0, 0, 0, 0L, 0, 0)
        val decodedZeros = BinaryCodec.decodeStatus(zeros).getOrThrow()
        assertEquals(0, decodedZeros.flightId)
        assertEquals(0L, decodedZeros.sampleCount)
        assertEquals(0, decodedZeros.sampleRateHz)
        assertEquals(0, decodedZeros.staticMs)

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
            sampleRateHz = 200,
            staticMs = 1500,
            trailingBytes = 1,
        )
        val decoded = BinaryCodec.decodeStatus(extended).getOrThrow()
        assertEquals(DiscState.IN_FLIGHT, decoded.state)
        assertEquals(12, decoded.flightId)
        assertEquals(500L, decoded.sampleCount)
    }

    @Test
    fun decodeDataChunkSupportsDynamicSampleCountsZeroToTen() {
        for (count in listOf(0, 1, 7, 10)) {
            val samplePayloads = (0 until count).map { i ->
                buildSampleBytes(
                    timestampMs = (i * 10).toLong(),
                    rollCdeg = (i * 100).toShort(),
                    speedCms = 1500 + i,
                    magSpinDps = (360 * (i + 1)).toShort(),
                )
            }
            val packet = buildDataChunkBytes(
                flightId = 9,
                firstIdx = 42L,
                samplePayloads = samplePayloads,
            )
            assertEquals(6 + count * 32, packet.size)

            val chunk = BinaryCodec.decodeDataChunk(packet).getOrThrow()
            assertEquals(9, chunk.flightId)
            assertEquals(42L, chunk.firstIdx)
            assertEquals(count, chunk.samples.size)
            for (i in 0 until count) {
                assertEquals((i * 10).toLong(), chunk.samples[i].timestampMs)
                assertEquals(i.toDouble(), chunk.samples[i].rollDeg, 1e-9)
                assertEquals((1500 + i) / 100.0, chunk.samples[i].speedMps, 1e-9)
                assertEquals(60.0 * (i + 1), chunk.samples[i].magSpinRpm, 1e-9)
                assertEquals((i + 1).toDouble(), chunk.samples[i].magSpinHz, 1e-9)
            }
        }
    }

    @Test
    fun decodeDataChunkAppliesExactScalingNegativeInt16AndUnsignedFields() {
        val sampleBytes = buildSampleBytes(
            timestampMs = 0x80000001L,
            rollCdeg = -1840,
            pitchCdeg = -920,
            yawCdeg = -18000,
            aLinXCms2 = Short.MIN_VALUE,
            aLinYCms2 = -981,
            aLinZCms2 = Short.MAX_VALUE,
            velXCms = Short.MIN_VALUE,
            velYCms = -250,
            velZCms = Short.MAX_VALUE,
            speedCms = 32768,
            magSpinDps = -7920,
            gyroSpinDps = Short.MIN_VALUE,
            flags = 0x8003,
            reserved = 0xFFFF,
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
        assertEquals(-18.4, s.rollDeg, 1e-9)
        assertEquals(-9.2, s.pitchDeg, 1e-9)
        assertEquals(-180.0, s.yawDeg, 1e-9)
        assertEquals(-327.68, s.aLinXMps2, 1e-9)
        assertEquals(-9.81, s.aLinYMps2, 1e-9)
        assertEquals(327.67, s.aLinZMps2, 1e-9)
        assertEquals(-327.68, s.velXMps, 1e-9)
        assertEquals(-2.50, s.velYMps, 1e-9)
        assertEquals(327.67, s.velZMps, 1e-9)
        assertEquals(327.68, s.speedMps, 1e-9)
        assertEquals(-7920.0, s.magSpinDps, 1e-9)
        assertEquals(-1320.0, s.magSpinRpm, 1e-9)
        assertEquals(-22.0, s.magSpinHz, 1e-9)
        assertEquals(-32768.0, s.gyroSpinDps, 1e-9)
        assertEquals(0x8003, s.flags)
        assertTrue(s.isZuptActive)
        assertTrue(s.isMagHandoverActive)
        assertEquals(0xFFFF, s.reserved)

        val maxSpeedPacket = buildDataChunkBytes(
            flightId = 1,
            firstIdx = 0L,
            samplePayloads = listOf(
                buildSampleBytes(
                    timestampMs = 0xFFFFFFFFL,
                    speedCms = 0xFFFF,
                    flags = SampleFlags.BIT_ZUPT,
                )
            ),
        )
        val maxSample = BinaryCodec.decodeDataChunk(maxSpeedPacket).getOrThrow().samples.single()
        assertEquals(0xFFFFFFFFL, maxSample.timestampMs)
        assertEquals(655.35, maxSample.speedMps, 1e-9)
        assertTrue(maxSample.isZuptActive)
        assertFalse(maxSample.isMagHandoverActive)
    }

    @Test
    fun decodeDataChunkRejectsMalformedOrMisalignedPayloads() {
        for (len in listOf(0, 1, 5, 7, 37, 39, 229)) {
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
        assertArrayEquals(byteArrayOf(0x04), BinaryCodec.encodeControl(ControlCommand.Calibrate))
        assertArrayEquals(byteArrayOf(0x05), BinaryCodec.encodeControl(ControlCommand.ZeroYawVel))
    }

    @Test
    fun encodeAndDecodeSampleRoundTripHandlesExtremesAndInvalidBuffers() {
        val fixtures = listOf(
            TelemetrySample(
                timestampMs = 0L,
                rollDeg = 0.0,
                pitchDeg = 0.0,
                yawDeg = 0.0,
                aLinXMps2 = 0.0,
                aLinYMps2 = 0.0,
                aLinZMps2 = 0.0,
                velXMps = 0.0,
                velYMps = 0.0,
                velZMps = 0.0,
                speedMps = 0.0,
                magSpinDps = 0.0,
                gyroSpinDps = 0.0,
                flags = 0,
                reserved = 0,
            ),
            TelemetrySample(
                timestampMs = 0xFFFFFFFFL,
                rollDeg = -12.34,
                pitchDeg = 9.21,
                yawDeg = -179.99,
                aLinXMps2 = -15.67,
                aLinYMps2 = 22.34,
                aLinZMps2 = -9.81,
                velXMps = -18.45,
                velYMps = 12.34,
                velZMps = -0.12,
                speedMps = 655.35,
                magSpinDps = -7920.0,
                gyroSpinDps = 32767.0,
                flags = 0xFFFF,
                reserved = 0xABCD,
            ),
        )

        for (fixture in fixtures) {
            val encoded = BinaryCodec.encodeSample(fixture)
            assertEquals(32, encoded.size)
            val decoded = BinaryCodec.decodeSample(encoded).getOrThrow()
            assertEquals(fixture, decoded)
        }

        assertTrue(BinaryCodec.decodeSample(ByteArray(31)).isFailure)
        assertTrue(BinaryCodec.decodeSample(ByteArray(40), offset = 9).isFailure)
        assertTrue(BinaryCodec.decodeSample(ByteArray(32), offset = -1).isFailure)
    }
}
