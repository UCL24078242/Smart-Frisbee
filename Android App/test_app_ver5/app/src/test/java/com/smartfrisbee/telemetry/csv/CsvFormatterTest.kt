package com.smartfrisbee.telemetry.csv

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class CsvFormatterTest {

    private fun createSpecFixtureSample(): RawTelemetrySample = RawTelemetrySample(
        timestampMs = 1234L,
        axRaw = 2048,
        ayRaw = -1024,
        azRaw = 4096,
        gxRaw = 8192,
        gyRaw = -4096,
        gzRaw = 16384,
        mxRaw = 4096,
        myRaw = -2048,
        mzRaw = 1024,
        flags = SampleFlags.BIT_MAG_VALID or SampleFlags.BIT_PRE_TRIGGER,
    )

    @Test
    fun headerMatchesExact23RawColumns() {
        val expectedHeader =
            "timestamp_ms,ax_raw,ay_raw,az_raw,gx_raw,gy_raw,gz_raw,mx_raw,my_raw,mz_raw,ax_g,ay_g,az_g,ax_mps2,ay_mps2,az_mps2,gx_dps,gy_dps,gz_dps,mx_ut,my_ut,mz_ut,flags"
        assertEquals(expectedHeader, CsvFormatter.RAW_CSV_HEADER)
        assertEquals(23, CsvFormatter.RAW_CSV_HEADER.split(",").size)
    }

    @Test
    fun formatRowMatchesPhysicalScalingAndFlags() {
        val row = CsvFormatter.formatRow(createSpecFixtureSample())
        val tokens = row.split(',')
        assertEquals(23, tokens.size)
        assertEquals("1234", tokens[0])
        assertEquals("2048", tokens[1])
        assertEquals("-1024", tokens[2])
        assertEquals("4096", tokens[3])
        assertEquals("8192", tokens[4])
        assertEquals("-4096", tokens[5])
        assertEquals("16384", tokens[6])
        assertEquals("4096", tokens[7])
        assertEquals("-2048", tokens[8])
        assertEquals("1024", tokens[9])
        assertEquals("1.0000", tokens[10])
        assertEquals("-0.5000", tokens[11])
        assertEquals("2.0000", tokens[12])
        assertEquals("9.8067", tokens[13])
        assertEquals("1000.000", tokens[16])
        assertEquals("100.000", tokens[19])
        assertEquals("3", tokens[22])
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
            assertEquals(CsvFormatter.RAW_CSV_HEADER, lines[0])
            assertEquals(expectedRow, lines[1])

            val tokens = lines[1].split(',')
            assertEquals(23, tokens.size)
            assertTrue(tokens[10].contains('.'))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatCsvAndWriteCsvHandleEmptyAndMultiSampleLists() {
        val expectedEmpty = "${CsvFormatter.RAW_CSV_HEADER}\n"
        assertEquals(expectedEmpty, CsvFormatter.formatCsv(emptyList()))

        val samples = listOf(
            createSpecFixtureSample(),
            RawTelemetrySample.fromPhysical(timestampMs = 1237L, azMps2 = 9.80665),
        )
        val csv = CsvFormatter.formatCsv(samples)
        val sb = StringBuilder()
        CsvFormatter.writeCsv(samples, sb)
        assertEquals(csv, sb.toString())

        val lines = csv.trimEnd('\n').split('\n')
        assertEquals(3, lines.size)
        assertEquals(23, lines[1].split(',').size)
        assertEquals(23, lines[2].split(',').size)
    }

    @Test
    fun defaultRawFileNameSupportsSessionAndIndividualThrowAndIsTimezoneIndependent() {
        val epochMs = 1_700_000_000_000L
        val expectedSession = "smart_frisbee_raw_flight_04_20231114_221320.csv"
        val expectedThrow = "smart_frisbee_raw_flight_04_throw_2_20231114_221320.csv"

        assertEquals(expectedSession, CsvFormatter.defaultRawFileName(flightId = 4, savedAtEpochMs = epochMs))
        assertEquals(expectedThrow, CsvFormatter.defaultRawFileName(flightId = 4, savedAtEpochMs = epochMs, throwNumber = 2))

        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val laName = CsvFormatter.defaultRawFileName(flightId = 4, savedAtEpochMs = epochMs)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val utcName = CsvFormatter.defaultRawFileName(flightId = 4, savedAtEpochMs = epochMs)
            assertEquals(expectedSession, laName)
            assertEquals(expectedSession, utcName)
        } finally {
            TimeZone.setDefault(originalTz)
        }

        assertThrowsIllegalArgument { CsvFormatter.defaultRawFileName(flightId = -1, savedAtEpochMs = epochMs) }
        assertThrowsIllegalArgument { CsvFormatter.defaultRawFileName(flightId = 65536, savedAtEpochMs = epochMs) }
        assertThrowsIllegalArgument { CsvFormatter.defaultRawFileName(flightId = 1, savedAtEpochMs = epochMs, throwNumber = 0) }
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
