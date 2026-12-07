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
    fun formatSampleCountAndPayloadDecimalKbMatchSpecUnderLocaleFrance() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("1,240", HomeFormatters.formatSampleCount(1240))
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("1,240  (12.4 s @ 100 Hz)", HomeFormatters.formatSamplesWithRate(1240L, 100))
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
    fun formatDeviceAndCapabilitiesBannerMatchSpec() {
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
            flags = StatusFlags(psramFull = true, magOk = true, calibrated = false),
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )
        assertEquals(
            "MTU: 247 bytes | Mag: OK | Cal: Needed",
            HomeFormatters.formatCapabilitiesBannerLine(247, status),
        )
        assertEquals(
            "MTU: 23 bytes | Mag: -- | Cal: --",
            HomeFormatters.formatCapabilitiesBannerLine(23, null),
        )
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
            bytesPerSecond = 7_936.0,
        )
        assertEquals(
            "620 / 1,240 samples  •  2.5 s  •  7.9 KB/s",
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
            sampleRateHz = 100,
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
    }

    @Test
    fun formatSavedTimestampAndPeakMetricsAreDeterministic() {
        assertEquals(
            "2023-11-14 22:13:20",
            HomeFormatters.formatSavedTimestamp(1_700_000_000_000L, ZoneOffset.UTC),
        )
        assertEquals("21.4 m/s (77.0 km/h)", HomeFormatters.formatPeakSpeed(21.4, 77.0))
        assertEquals("1,320 RPM (7,920 deg/s)", HomeFormatters.formatPeakSpin(1320.0, 7920.0))

        val meta = SavedFlightMeta(
            id = "flight_4",
            flightId = 4,
            savedAtEpochMs = 1_700_000_000_000L,
            sampleCount = 1240,
            sampleRateHz = 100,
            durationSec = 12.4,
            summary = FlightSummary(
                flightId = 4,
                sampleCount = 1240,
                sampleRateHz = 100,
                durationSec = 12.4,
                peakSpeedMps = 21.4,
                peakSpeedKmh = 77.0,
                peakSpinRpm = 1320.0,
                peakSpinDps = 7920.0,
                maxAbsRollDeg = 18.4,
                maxAbsPitchDeg = 9.2,
            ),
        )
        assertEquals("12.4 s  •  1,240 samples @ 100 Hz", HomeFormatters.formatSavedFlightMetaLine(meta))
    }
}
