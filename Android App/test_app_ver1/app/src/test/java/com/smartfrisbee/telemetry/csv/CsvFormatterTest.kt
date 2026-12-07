package com.smartfrisbee.telemetry.csv

import com.smartfrisbee.telemetry.model.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class CsvFormatterTest {

    private fun createSpecFixtureSample(): TelemetrySample = TelemetrySample(
        timestampMs = 1234L,
        rollDeg = -18.456,
        pitchDeg = 9.204,
        yawDeg = 179.991,
        aLinXMps2 = 1.2344,
        aLinYMps2 = -0.5,
        aLinZMps2 = 9.8066,
        velXMps = 12.3456,
        velYMps = -3.21,
        velZMps = 0.0049,
        speedMps = 12.756,
        magSpinDps = 7920.0,
        magSpinRpm = 1320.0,
        magSpinHz = 22.0,
        gyroSpinDps = 7910.126,
        flags = 0x0003,
        reserved = 0xBEEF,
    )

    @Test
    fun headerMatchesExact15ColumnsFromPythonLogger() {
        val expectedHeader =
            "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"
        assertEquals(expectedHeader, CsvFormatter.CSV_HEADER)
        assertEquals(15, CsvFormatter.CSV_HEADER.split(",").size)
    }

    @Test
    fun formatRowMatchesEngineeringPrecisionAndOmitsFlagsAndReserved() {
        val row = CsvFormatter.formatRow(createSpecFixtureSample())
        val expected =
            "1234,-18.46,9.20,179.99,1.234,-0.500,9.807,12.346,-3.210,0.005,12.756,7920.00,1320.00,22.000,7910.13"

        assertEquals(expected, row)
        assertEquals(15, row.split(",").size)
        assertFalse(row.contains("48879"))
        assertFalse(row.contains("BEEF", ignoreCase = true))
    }

    @Test
    fun formatRowAndFormatCsvUseLocaleUsEvenUnderLocaleFrance() {
        val sample = createSpecFixtureSample()
        val expectedRow = CsvFormatter.formatRow(sample)
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val rowUnderFrance = CsvFormatter.formatRow(sample)
            val csvUnderFrance = CsvFormatter.formatCsv(listOf(sample))

            assertEquals(expectedRow, rowUnderFrance)
            val lines = csvUnderFrance.trimEnd('\n').split('\n')
            assertEquals(2, lines.size)
            assertEquals(CsvFormatter.CSV_HEADER, lines[0])
            assertEquals(expectedRow, lines[1])

            val tokens = lines[1].split(',')
            assertEquals(15, tokens.size)
            for (token in tokens.drop(1)) {
                assertTrue("Expected decimal dot in token '$token'", token.contains('.'))
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatRowHandlesNegativeSpinAndMaxUint32Timestamp() {
        val sample = TelemetrySample(
            timestampMs = 0xFFFFFFFFL,
            rollDeg = -1.25,
            pitchDeg = -2.5,
            yawDeg = -3.75,
            aLinXMps2 = -0.1,
            aLinYMps2 = -0.2,
            aLinZMps2 = -9.81,
            velXMps = -4.5,
            velYMps = -5.5,
            velZMps = -6.5,
            speedMps = 9.0,
            magSpinDps = -7920.0,
            magSpinRpm = -1320.0,
            magSpinHz = -22.0,
            gyroSpinDps = -7915.5,
            flags = 0xFFFF,
            reserved = 0xFFFF,
        )

        val tokens = CsvFormatter.formatRow(sample).split(',')
        assertEquals(15, tokens.size)
        assertEquals("4294967295", tokens[0])
        assertEquals("-7920.00", tokens[11])
        assertEquals("-1320.00", tokens[12])
        assertEquals("-22.000", tokens[13])
        assertEquals("-7915.50", tokens[14])
    }

    @Test
    fun formatCsvAndWriteCsvHandleEmptySampleList() {
        val expected = "${CsvFormatter.CSV_HEADER}\n"
        assertEquals(expected, CsvFormatter.formatCsv(emptyList()))

        val sb = StringBuilder()
        CsvFormatter.writeCsv(emptyList(), sb)
        assertEquals(expected, sb.toString())
    }

    @Test
    fun writeCsvMatchesFormatCsvForMultipleSamples() {
        val base = createSpecFixtureSample()
        val samples = listOf(
            base,
            TelemetrySample(
                timestampMs = 1244L,
                rollDeg = 1.0,
                pitchDeg = 2.0,
                yawDeg = 3.0,
                aLinXMps2 = 0.1,
                aLinYMps2 = 0.2,
                aLinZMps2 = 0.3,
                velXMps = 1.1,
                velYMps = 2.2,
                velZMps = 3.3,
                speedMps = 4.0,
                magSpinDps = 720.0,
                magSpinRpm = 120.0,
                magSpinHz = 2.0,
                gyroSpinDps = 725.0,
            ),
            TelemetrySample(
                timestampMs = 1254L,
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
                magSpinRpm = 0.0,
                magSpinHz = 0.0,
                gyroSpinDps = 0.0,
            ),
        )

        val csv = CsvFormatter.formatCsv(samples)
        val sb = StringBuilder()
        CsvFormatter.writeCsv(samples, sb)
        assertEquals(csv, sb.toString())

        val lines = csv.trimEnd('\n').split('\n')
        assertEquals(4, lines.size)
        assertEquals(CsvFormatter.CSV_HEADER, lines[0])
        for (i in 1..3) {
            assertEquals(15, lines[i].split(',').size)
        }
    }

    @Test
    fun defaultFileNameIsDeterministicAndTimezoneIndependent() {
        val epochMs = 1_700_000_000_000L
        val expected = "smart_frisbee_flight_04_20231114_221320.csv"
        assertEquals(expected, CsvFormatter.defaultFileName(flightId = 4, savedAtEpochMs = epochMs))
        assertEquals(
            "smart_frisbee_flight_00_20231114_221320.csv",
            CsvFormatter.defaultFileName(flightId = 0, savedAtEpochMs = epochMs),
        )
        assertEquals(
            "smart_frisbee_flight_123_20231114_221320.csv",
            CsvFormatter.defaultFileName(flightId = 123, savedAtEpochMs = epochMs),
        )

        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val laName = CsvFormatter.defaultFileName(flightId = 4, savedAtEpochMs = epochMs)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val utcName = CsvFormatter.defaultFileName(flightId = 4, savedAtEpochMs = epochMs)
            assertEquals(expected, laName)
            assertEquals(expected, utcName)
        } finally {
            TimeZone.setDefault(originalTz)
        }

        assertThrowsIllegalArgument { CsvFormatter.defaultFileName(flightId = -1, savedAtEpochMs = epochMs) }
        assertThrowsIllegalArgument { CsvFormatter.defaultFileName(flightId = 65536, savedAtEpochMs = epochMs) }
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
