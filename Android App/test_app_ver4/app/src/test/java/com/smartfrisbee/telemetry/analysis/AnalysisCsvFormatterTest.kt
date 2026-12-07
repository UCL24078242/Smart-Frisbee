package com.smartfrisbee.telemetry.analysis

import com.smartfrisbee.telemetry.csv.AnalysisCsvFormatter
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SampleFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class AnalysisCsvFormatterTest {

    private fun createSyntheticSession(): SessionAnalysisResult {
        val rate = 300
        val samples = (0 until 900).map { i ->
            val t = i.toDouble() / rate.toDouble()
            val ts = (t * 1000.0).toLong()
            val ax = when {
                i in 220..300 -> 18.0
                i in 740..755 -> 36.0
                else -> 0.0
            }
            val gz = if (i in 290..745) -3600.0 else 0.0
            val phase = -2.0 * PI * 10.0 * t
            RawTelemetrySample.fromPhysical(
                timestampMs = ts,
                axMps2 = ax,
                ayMps2 = 0.0,
                azMps2 = RawTelemetrySample.GRAVITY_MPS2,
                gzDps = gz,
                mxUt = 35.0 * cos(phase),
                myUt = 35.0 * sin(phase),
                flags = SampleFlags.BIT_MAG_VALID,
            )
        }
        return SessionProcessor.process(samples, sampleRateHz = rate)
    }

    @Test
    fun `formatSessionProcessedCsv and formatThrowProcessedCsv write 16-column processed telemetry`() {
        val session = createSyntheticSession()
        assertTrue(session.throwCount >= 1)

        val sessionCsv = AnalysisCsvFormatter.formatSessionProcessedCsv(session)
        val sessionLines = sessionCsv.trimEnd('\n').split('\n')
        assertTrue(sessionLines.any { it == "# sample_rate_hz,300" })
        assertTrue(sessionLines.any { it == "# throw_count,${session.throwCount}" })
        assertTrue(sessionLines.none { it.startsWith("# handedness,") })
        val headerIdx = sessionLines.indexOf(AnalysisCsvFormatter.PROCESSED_CSV_HEADER)
        assertTrue("Expected processed CSV header", headerIdx >= 0)
        assertEquals(16, AnalysisCsvFormatter.PROCESSED_CSV_HEADER.split(',').size)
        val sessionRows = sessionLines.subList(headerIdx + 1, sessionLines.size)
        assertEquals(session.processedSamples.size, sessionRows.size)
        assertEquals(16, sessionRows.first().split(',').size)

        val throwCsv = AnalysisCsvFormatter.formatThrowProcessedCsv(session, throwIndex = 0)
        val throwLines = throwCsv.trimEnd('\n').split('\n')
        assertTrue(throwLines.any { it == "# throw_number,1" })
        assertTrue(throwLines.none { it.startsWith("# throw_type,") || it.startsWith("# release_shape,") || it.startsWith("# handedness,") })
        val throwHeaderIdx = throwLines.indexOf(AnalysisCsvFormatter.PROCESSED_CSV_HEADER)
        assertTrue(throwHeaderIdx >= 0)
        val throwRows = throwLines.subList(throwHeaderIdx + 1, throwLines.size)
        assertEquals(session.processedSamplesForThrow(0).size, throwRows.size)
    }

    @Test
    fun `defaultProcessedFileName produces padded flight id throw number and utc timestamp`() {
        val sessionName = AnalysisCsvFormatter.defaultProcessedFileName(flightId = 7, savedAtEpochMs = 1_700_000_000_000L)
        assertTrue(sessionName.startsWith("smart_frisbee_processed_flight_07_"))
        assertTrue(sessionName.endsWith(".csv"))

        val throwName = AnalysisCsvFormatter.defaultProcessedFileName(
            flightId = 7,
            savedAtEpochMs = 1_700_000_000_000L,
            throwNumber = 1,
        )
        assertTrue(throwName.startsWith("smart_frisbee_processed_flight_07_throw_1_"))
        assertTrue(throwName.endsWith(".csv"))
    }
}
