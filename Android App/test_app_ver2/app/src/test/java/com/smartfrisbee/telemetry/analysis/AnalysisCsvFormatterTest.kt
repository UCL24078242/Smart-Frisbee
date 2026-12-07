package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.csv.AnalysisCsvFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisCsvFormatterTest {

    @Test
    fun `formatAnalysisCsv writes metadata summary and 11-column pre-release spatial path`() {
        val samples = DemoThrowGenerator.generateBackhandDemo()
        val analysis = ThrowAnalyzer.analyze(samples, sampleRateHz = 100, handedness = ThrowerHandedness.RIGHT)

        val csv = AnalysisCsvFormatter.formatAnalysisCsv(analysis)
        val lines = csv.trimEnd('\n').split('\n')

        assertTrue(lines.any { it == "# throw_type,Backhand" })
        assertTrue(lines.any { it == "# release_shape,Flat" })
        assertTrue(lines.any { it == "# handedness,Right-Handed" })
        val headerIdx = lines.indexOf(AnalysisCsvFormatter.ANALYSIS_CSV_HEADER)
        assertTrue("Expected header line in CSV", headerIdx >= 0)

        val dataRows = lines.subList(headerIdx + 1, lines.size)
        assertEquals(analysis.preReleasePath.size, dataRows.size)
        assertEquals(11, dataRows.first().split(',').size)
    }

    @Test
    fun `defaultFileName produces padded flight id and utc timestamp`() {
        val name = AnalysisCsvFormatter.defaultFileName(flightId = 7, savedAtEpochMs = 1_700_000_000_000L)
        assertTrue(name.startsWith("smart_frisbee_analysis_07_"))
        assertTrue(name.endsWith(".csv"))
    }
}
