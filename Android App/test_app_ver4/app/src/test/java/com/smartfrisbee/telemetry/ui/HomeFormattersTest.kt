package com.smartfrisbee.telemetry.ui

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TransferProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class HomeFormattersTest {

    @Test
    fun formatFlightNumberZeroPadsTwoDigitsAndHandlesLargerIds() {
        assertEquals("#00", HomeFormatters.formatFlightNumber(0))
        assertEquals("#04", HomeFormatters.formatFlightNumber(4))
        assertEquals("#12", HomeFormatters.formatFlightNumber(12))
        assertEquals("#123", HomeFormatters.formatFlightNumber(123))
    }

    @Test
    fun formatSampleCountAndPayloadDecimalKbMatch24ByteSpecUnderLocaleFrance() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("1,240", HomeFormatters.formatSampleCount(1240))
            // 1240 * 24 / 1000.0 = 29.76 -> "29.8 KB"
            assertEquals("29.8 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("1,240  (4.1 s @ 300 Hz)", HomeFormatters.formatSamplesWithRate(1240L, 300))
            assertEquals("0.0 KB", HomeFormatters.formatPayloadDecimalKb(0L))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatSamplesWithRateHandlesZeroRateSafely() {
        assertEquals("500  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(500L, 0))
    }

    @Test
    fun formatDeviceAndCapabilitiesBannerMatchV3Spec() {
        val connected = BleConnectionState.Connected(
            deviceName = "SmartFrisbee-ESP32",
            address = "AA:BB:CC:DD:EE:FF",
        )
        assertEquals(
            "Device: SmartFrisbee-ESP32  (RSSI -58)",
            HomeFormatters.formatDeviceBannerLine(connected, rssi = -58),
        )
        assertEquals(
            "Device: Not Connected  (RSSI --)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Disconnected, rssi = null),
        )

        val status = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags(psramFull = true, magOk = true, imuOk = true),
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 300,
            staticMs = 4000,
        )
        assertEquals(
            "MTU: 247 bytes | IMU: OK | Mag: OK",
            HomeFormatters.formatCapabilitiesBannerLine(247, status),
        )
        val failImuStatus = status.copy(flags = StatusFlags(psramFull = false, magOk = false, imuOk = false))
        assertEquals(
            "MTU: 247 bytes | IMU: FAIL | Mag: FAIL",
            HomeFormatters.formatCapabilitiesBannerLine(247, failImuStatus),
        )
        assertEquals(
            "MTU: 23 bytes | IMU: -- | Mag: --",
            HomeFormatters.formatCapabilitiesBannerLine(23, null),
        )
        assertEquals(
            "IMU Cal: --  |  Mag Cal: --",
            HomeFormatters.formatCalibrationStatusLine(null),
        )
        assertEquals(
            "IMU Cal: Needed  |  Mag Cal: Needed",
            HomeFormatters.formatCalibrationStatusLine(status),
        )
        val calibratedStatus = status.copy(
            flags = StatusFlags(psramFull = false, magOk = true, imuOk = true, imuCalibrated = true, magCalibrated = true),
        )
        assertEquals(
            "IMU Cal: Calibrated  |  Mag Cal: Calibrated",
            HomeFormatters.formatCalibrationStatusLine(calibratedStatus),
        )
    }

    @Test
    fun formatMagCalHelpersAreDeterministicAndLocaleSafe() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("75% (14 / 18 orientations)", HomeFormatters.formatMagCalCoverage(14, 18, 0.75f))
            assertEquals("0% (0 / 18 orientations)", HomeFormatters.formatMagCalCoverage(0, 18, Float.NaN))
            assertEquals("100% (18 / 18 orientations)", HomeFormatters.formatMagCalCoverage(18, 18, 1.5f))
            assertEquals("Bx +42.5  •  By -18.3  •  Bz +31.0 µT", HomeFormatters.formatMagCalVectorUt(42.5, -18.3, 31.0))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatStaticWaitAndTransferProgressFormatCorrectly() {
        assertEquals(
            "2,400 / 4,000 ms (60%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = 0.6f, thresholdMs = 4000),
        )
        val progress = TransferProgress(
            flightId = 4,
            receivedSamples = 620,
            totalSamples = 1240,
            elapsedMs = 2500L,
            bytesPerSecond = 5_952.0,
        )
        assertEquals(
            "620 / 1,240 samples  •  2.5 s  •  6.0 KB/s",
            HomeFormatters.formatTransferProgressLine(progress),
        )
    }

    @Test
    fun formatStaticWaitDetailGuardsNonFiniteAndOutOfRangeFractions() {
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.NaN, thresholdMs = 4000),
        )
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.POSITIVE_INFINITY, thresholdMs = 4000),
        )
        assertEquals(
            "2,400 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = Float.NEGATIVE_INFINITY, thresholdMs = 4000),
        )
        assertEquals(
            "0 / 4,000 ms (0%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = -50, fraction = -0.25f, thresholdMs = 4000),
        )
        assertEquals(
            "4,500 / 4,000 ms (100%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 4500, fraction = 1.5f, thresholdMs = 4000),
        )
    }

    @Test
    fun resolveDiscBadgeMapsAllStatesAndPulseFlag() {
        assertEquals(
            DiscBadgeInfo("DISCONNECTED", DiscBadgeTone.DISCONNECTED, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = false, status = null),
        )

        fun statusFor(state: DiscState) = DiscStatus(
            state = state,
            flags = StatusFlags(),
            flightId = 1,
            sampleCount = 10L,
            sampleRateHz = 300,
            staticMs = 0,
        )

        val inFlight = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.IN_FLIGHT))
        assertEquals("IN_FLIGHT", inFlight.stateLabel)
        assertEquals(DiscBadgeTone.IN_FLIGHT, inFlight.tone)
        assertTrue(inFlight.shouldPulse)

        val ready = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.TRANSFER_READY))
        assertEquals("TRANSFER_READY", ready.stateLabel)
        assertEquals(DiscBadgeTone.TRANSFER_READY, ready.tone)
        assertFalse(ready.shouldPulse)

        assertEquals(
            DiscBadgeTone.STATIC_WAIT,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.STATIC_WAIT)).tone,
        )
        assertEquals(
            DiscBadgeTone.TRANSFERRING,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.TRANSFERRING)).tone,
        )
        assertEquals(
            DiscBadgeTone.IDLE,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.IDLE)).tone,
        )

        val calImu = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.CALIBRATING_IMU))
        assertEquals("CALIBRATING_IMU", calImu.stateLabel)
        assertEquals(DiscBadgeTone.CALIBRATING_IMU, calImu.tone)
        assertTrue(calImu.shouldPulse)

        val calMag = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.CALIBRATING_MAG))
        assertEquals("CALIBRATING_MAG", calMag.stateLabel)
        assertEquals(DiscBadgeTone.CALIBRATING_MAG, calMag.tone)
        assertTrue(calMag.shouldPulse)
    }

    @Test
    fun formatSavedTimestampPeakMetricsAndThrowCountAreDeterministic() {
        assertEquals(
            "2023-11-14 22:13:20",
            HomeFormatters.formatSavedTimestamp(1_700_000_000_000L, ZoneOffset.UTC),
        )
        assertEquals("21.4 m/s (77.0 km/h)", HomeFormatters.formatPeakSpeed(21.4, 77.0))
        assertEquals("16.5 m/s (59.4 km/h)", HomeFormatters.formatAvgFlightSpeed(16.5))
        assertEquals("1,320 RPM", HomeFormatters.formatRpm(1320.0))
        assertEquals("0 throws", HomeFormatters.formatThrowCount(0))
        assertEquals("1 throw", HomeFormatters.formatThrowCount(1))
        assertEquals("3 throws", HomeFormatters.formatThrowCount(3))

        val meta = SavedFlightMeta(
            id = "flight_4",
            flightId = 4,
            savedAtEpochMs = 1_700_000_000_000L,
            sampleCount = 3720,
            sampleRateHz = 300,
            durationSec = 12.4,
            summary = FlightSummary(
                flightId = 4,
                sampleCount = 3720,
                sampleRateHz = 300,
                durationSec = 12.4,
                throwCount = 2,
                avgFlightSpeedMps = 16.5,
                peakSpeedMps = 21.4,
                peakSpeedKmh = 77.0,
                peakMagRpm = 1320.0,
                avgMagRpm = 1100.0,
                peakGyroRpm = 1310.0,
                peakAccelG = 14.2,
                maxAbsRollDeg = 18.4,
                maxAbsPitchDeg = 9.2,
            ),
        )
        assertEquals("12.4 s  •  3,720 samples @ 300 Hz", HomeFormatters.formatSavedFlightMetaLine(meta))
    }
}
