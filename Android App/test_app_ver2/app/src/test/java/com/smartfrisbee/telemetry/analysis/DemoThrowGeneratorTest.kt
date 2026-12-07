package com.smartfrisbee.telemetry.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoThrowGeneratorTest {

    @Test
    fun `all three demo throws classify to their intended types and shapes`() {
        val demos = DemoThrowGenerator.generateAllDemoThrows()
        assertEquals(3, demos.size)

        val backhand = ThrowAnalyzer.analyze(demos[0].samples, demos[0].sampleRateHz, ThrowerHandedness.RIGHT)
        assertEquals(ThrowType.BACKHAND, backhand.throwType)
        assertEquals(ReleaseShape.FLAT, backhand.releaseShape)
        assertTrue(backhand.quality.overallScore >= 85)
        assertFalse(backhand.spatialMetrics.isWindowTruncated)

        val forehand = ThrowAnalyzer.analyze(demos[1].samples, demos[1].sampleRateHz, ThrowerHandedness.RIGHT)
        assertEquals(ThrowType.FOREHAND, forehand.throwType)
        assertEquals(ReleaseShape.INSIDE_OUT, forehand.releaseShape)
        assertTrue(forehand.quality.overallScore >= 70)
        assertFalse(forehand.spatialMetrics.isWindowTruncated)

        val hammer = ThrowAnalyzer.analyze(demos[2].samples, demos[2].sampleRateHz, ThrowerHandedness.RIGHT)
        assertEquals(ThrowType.HAMMER, hammer.throwType)
        assertEquals(ReleaseShape.INVERTED, hammer.releaseShape)
        assertTrue(hammer.spatialMetrics.verticalLiftM >= 0.40)
        assertFalse(hammer.spatialMetrics.isWindowTruncated)
    }
}
