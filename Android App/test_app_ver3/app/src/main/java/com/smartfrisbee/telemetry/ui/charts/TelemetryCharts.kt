package com.smartfrisbee.telemetry.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.ProcessedSample
import com.smartfrisbee.telemetry.analysis.ThrowPhase
import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.ui.theme.SmartFrisbeeTheme
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class TelemetryPlotTab(val label: String, val unitLabel: String) {
    ACCELERATION("Acceleration", "g"),
    RPM("RPM Comparison", "RPM"),
    ANGLE("Disc Angle", "°"),
}

enum class AccelPlotUnit(val label: String) {
    G("g"),
    MPS2("m/s²"),
}

enum class ChartInteractionMode {
    SCRUB,
    PAN,
}

enum class ThrowEventKind {
    RELEASE,
    LANDING,
}

data class WindUpWindowMarker(
    val throwNumber: Int,
    val startSec: Double,
    val endSec: Double,
    val label: String,
)

data class ThrowEventMarker(
    val throwNumber: Int,
    val timeSec: Double,
    val label: String,
    val kind: ThrowEventKind,
)

data class ChartSeriesSpec(
    val id: String,
    val label: String,
    val unit: String,
    val colorArgb: Long,
    val values: DoubleArray,
)

data class ChartPoint(
    val sampleIndex: Int,
    val xSec: Double,
    val yValue: Double,
)

data class PhaseInterval(
    val startIdx: Int,
    val endIdx: Int,
    val startSec: Double,
    val endSec: Double,
)

data class TimeDomain(
    val minSec: Double,
    val maxSec: Double,
    val actualDurationSec: Double,
    val isSinglePoint: Boolean,
)

data class PlotViewport(
    val startSec: Double,
    val endSec: Double,
    val domainMinSec: Double,
    val domainMaxSec: Double,
) {
    val totalSpanSec: Double get() = (domainMaxSec - domainMinSec).coerceAtLeast(0.0)
    val visibleSpanSec: Double get() = (endSec - startSec).coerceAtLeast(0.0)
    val isZoomed: Boolean get() = totalSpanSec > 0.0 && visibleSpanSec < totalSpanSec - 1e-6
    val zoomFactor: Double
        get() = if (visibleSpanSec > 1e-9 && totalSpanSec > 0.0) totalSpanSec / visibleSpanSec else 1.0
}

data class YAxisRange(
    val min: Double,
    val max: Double,
    val ticks: List<Double>,
)

object TelemetryChartMath {

    private val WIND_UP_FILL = Color(0x282563EB)
    private val WIND_UP_BORDER = Color(0x992563EB)
    private val RELEASE_COLOR = Color(0xFFEA580C)
    private val LANDING_COLOR = Color(0xFF16A34A)

    internal fun windUpFillColor(): Color = WIND_UP_FILL
    internal fun windUpBorderColor(): Color = WIND_UP_BORDER
    internal fun releaseColor(): Color = RELEASE_COLOR
    internal fun landingColor(): Color = LANDING_COLOR

    fun extractTimesSec(samples: List<ProcessedSample>): DoubleArray =
        DoubleArray(samples.size) { samples[it].timeSec }

    fun computeTimeDomain(timesSec: DoubleArray): TimeDomain {
        if (timesSec.isEmpty()) {
            return TimeDomain(minSec = 0.0, maxSec = 1.0, actualDurationSec = 0.0, isSinglePoint = false)
        }
        if (timesSec.size == 1) {
            val t0 = if (timesSec[0].isFinite()) timesSec[0] else 0.0
            return TimeDomain(minSec = t0 - 0.5, maxSec = t0 + 0.5, actualDurationSec = 0.0, isSinglePoint = true)
        }
        var minT = Double.POSITIVE_INFINITY
        var maxT = Double.NEGATIVE_INFINITY
        for (t in timesSec) {
            if (t.isFinite()) {
                if (t < minT) minT = t
                if (t > maxT) maxT = t
            }
        }
        if (!minT.isFinite() || !maxT.isFinite()) {
            return TimeDomain(minSec = -0.5, maxSec = 0.5, actualDurationSec = 0.0, isSinglePoint = false)
        }
        return if (maxT - minT <= 1e-9) {
            TimeDomain(minSec = minT - 0.5, maxSec = minT + 0.5, actualDurationSec = 0.0, isSinglePoint = false)
        } else {
            TimeDomain(minSec = minT, maxSec = maxT, actualDurationSec = maxT - minT, isSinglePoint = false)
        }
    }

    fun fullViewport(domain: TimeDomain): PlotViewport = PlotViewport(
        startSec = domain.minSec,
        endSec = domain.maxSec,
        domainMinSec = domain.minSec,
        domainMaxSec = domain.maxSec,
    )

    fun zoomViewport(
        viewport: PlotViewport,
        zoomScaleFactor: Double,
        focusFraction: Double = 0.5,
    ): PlotViewport {
        if (!zoomScaleFactor.isFinite() || zoomScaleFactor <= 0.0 || viewport.totalSpanSec <= 1e-9) {
            return viewport
        }
        val clampedFocus = focusFraction.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5
        val minSpan = min(viewport.totalSpanSec, max(1e-3, viewport.totalSpanSec / 50.0))
        val oldSpan = viewport.visibleSpanSec.coerceAtLeast(minSpan)
        val newSpan = (oldSpan / zoomScaleFactor).coerceIn(minSpan, viewport.totalSpanSec)
        val focusTime = viewport.startSec + clampedFocus * oldSpan
        val maxStart = (viewport.domainMaxSec - newSpan).coerceAtLeast(viewport.domainMinSec)
        val newStart = (focusTime - clampedFocus * newSpan).coerceIn(viewport.domainMinSec, maxStart)
        val newEnd = (newStart + newSpan).coerceAtMost(viewport.domainMaxSec)
        return viewport.copy(startSec = newStart, endSec = newEnd)
    }

    fun panViewport(
        viewport: PlotViewport,
        deltaXFraction: Double,
    ): PlotViewport {
        if (!deltaXFraction.isFinite() || viewport.totalSpanSec <= 1e-9) {
            return viewport
        }
        val span = viewport.visibleSpanSec
        val shiftSec = -deltaXFraction * span
        val maxStart = (viewport.domainMaxSec - span).coerceAtLeast(viewport.domainMinSec)
        val newStart = (viewport.startSec + shiftSec).coerceIn(viewport.domainMinSec, maxStart)
        val newEnd = (newStart + span).coerceAtMost(viewport.domainMaxSec)
        return viewport.copy(startSec = newStart, endSec = newEnd)
    }

    fun pinchAndPanViewport(
        viewport: PlotViewport,
        prevCentroidX: Float,
        currCentroidX: Float,
        prevSpan: Float,
        currSpan: Float,
        plotLeftPx: Float,
        plotWidthPx: Float,
    ): PlotViewport {
        if (prevSpan <= 1f || currSpan <= 1f || plotWidthPx <= 0f) {
            return viewport
        }
        if (!prevCentroidX.isFinite() || !currCentroidX.isFinite() ||
            !prevSpan.isFinite() || !currSpan.isFinite() ||
            !plotLeftPx.isFinite() || !plotWidthPx.isFinite()
        ) {
            return viewport
        }
        val panDx = currCentroidX - prevCentroidX
        val zoomFactor = (currSpan / prevSpan).toDouble()
        val focusFrac = ((currCentroidX - plotLeftPx) / plotWidthPx).toDouble().coerceIn(0.0, 1.0)
        val panned = panViewport(viewport, (panDx / plotWidthPx).toDouble())
        return zoomViewport(panned, zoomFactor, focusFrac)
    }

    fun visibleIndexRange(
        timesSec: DoubleArray,
        startSec: Double,
        endSec: Double,
        includeNeighborMargin: Boolean = true,
    ): IntRange {
        if (timesSec.isEmpty() || !startSec.isFinite() || !endSec.isFinite()) {
            return IntRange.EMPTY
        }
        val loBound = min(startSec, endSec)
        val hiBound = max(startSec, endSec)

        val isMonotonic = isMonotonicNonDecreasing(timesSec)
        if (!isMonotonic) {
            return 0..timesSec.lastIndex
        }

        val rawLo = lowerBound(timesSec, loBound)
        val rawHi = upperBound(timesSec, hiBound)
        if (!includeNeighborMargin) {
            if (rawLo > rawHi || rawLo > timesSec.lastIndex || rawHi < 0) {
                return IntRange.EMPTY
            }
            return rawLo..rawHi
        }
        if (rawHi < 0) {
            return 0..0
        }
        if (rawLo > timesSec.lastIndex) {
            return timesSec.lastIndex..timesSec.lastIndex
        }
        val loIdx = (min(rawLo, rawHi + 1) - 1).coerceIn(0, timesSec.lastIndex)
        val hiIdx = (max(rawHi, rawLo - 1) + 1).coerceIn(loIdx, timesSec.lastIndex)
        return loIdx..hiIdx
    }

    fun computeYAxisRange(
        seriesList: List<ChartSeriesSpec>,
        indexRange: IntRange,
        tickCount: Int = 5,
    ): YAxisRange {
        var rawMin = Double.POSITIVE_INFINITY
        var rawMax = Double.NEGATIVE_INFINITY

        if (!indexRange.isEmpty()) {
            for (series in seriesList) {
                val values = series.values
                if (values.isEmpty()) continue
                val start = indexRange.first.coerceAtLeast(0)
                val end = indexRange.last.coerceAtMost(values.lastIndex)
                for (i in start..end) {
                    val v = values[i]
                    if (v.isFinite()) {
                        if (v < rawMin) rawMin = v
                        if (v > rawMax) rawMax = v
                    }
                }
            }
        }

        val paddedMin: Double
        val paddedMax: Double
        if (!rawMin.isFinite() || !rawMax.isFinite()) {
            paddedMin = -1.0
            paddedMax = 1.0
        } else {
            val rawSpan = rawMax - rawMin
            if (rawSpan == 0.0) {
                val pad = max(1.0, abs(rawMin) * 0.1)
                val candMin = rawMin - pad
                val candMax = rawMax + pad
                paddedMin = if (candMin.isFinite()) candMin else -Double.MAX_VALUE
                paddedMax = if (candMax.isFinite()) candMax else Double.MAX_VALUE
            } else {
                val halfSpan = rawMax * 0.5 - rawMin * 0.5
                val pad = if (rawSpan.isFinite()) rawSpan * 0.12 else halfSpan * 0.24
                val candMin = rawMin - pad
                val candMax = rawMax + pad
                paddedMin = if (candMin.isFinite()) candMin else -Double.MAX_VALUE
                paddedMax = if (candMax.isFinite()) candMax else Double.MAX_VALUE
            }
        }

        val count = tickCount.coerceAtLeast(2)
        val halfPaddedMin = paddedMin * 0.5
        val halfPaddedMax = paddedMax * 0.5
        val halfStep = (halfPaddedMax - halfPaddedMin) / (count - 1).toDouble()
        val ticks = List(count) { idx ->
            when (idx) {
                0 -> paddedMin
                count - 1 -> paddedMax
                else -> 2.0 * (halfPaddedMin + idx * halfStep)
            }
        }
        return YAxisRange(min = paddedMin, max = paddedMax, ticks = ticks)
    }

    fun decimateMinMax(
        timesSec: DoubleArray,
        values: DoubleArray,
        indexRange: IntRange,
        maxBuckets: Int,
    ): List<ChartPoint> {
        if (timesSec.isEmpty() || values.isEmpty() || indexRange.isEmpty() || maxBuckets <= 0) {
            return emptyList()
        }
        val maxIdx = min(timesSec.lastIndex, values.lastIndex)
        if (indexRange.last < 0 || indexRange.first > maxIdx) {
            return emptyList()
        }
        val start = indexRange.first.coerceAtLeast(0)
        val end = indexRange.last.coerceAtMost(maxIdx)
        if (start > end) {
            return emptyList()
        }
        val count = end - start + 1
        val maxPassThrough = maxBuckets.toLong() * 2L

        if (count.toLong() <= maxPassThrough) {
            val out = ArrayList<ChartPoint>(count)
            for (i in start..end) {
                val t = timesSec[i]
                val v = values[i]
                if (t.isFinite() && v.isFinite()) {
                    out.add(ChartPoint(sampleIndex = i, xSec = t, yValue = v))
                }
            }
            return out
        }

        val out = ArrayList<ChartPoint>(maxPassThrough.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        for (b in 0 until maxBuckets) {
            val bStart = start + ((b.toLong() * count.toLong()) / maxBuckets.toLong()).toInt()
            val bEnd = (start + (((b + 1).toLong() * count.toLong()) / maxBuckets.toLong()).toInt() - 1)
                .coerceIn(bStart, end)

            var minSampleIdx = -1
            var maxSampleIdx = -1
            var minVal = Double.POSITIVE_INFINITY
            var maxVal = Double.NEGATIVE_INFINITY

            for (i in bStart..bEnd) {
                val t = timesSec[i]
                val v = values[i]
                if (!t.isFinite() || !v.isFinite()) continue
                if (v < minVal) {
                    minVal = v
                    minSampleIdx = i
                }
                if (v > maxVal) {
                    maxVal = v
                    maxSampleIdx = i
                }
            }

            if (minSampleIdx < 0 || maxSampleIdx < 0) continue

            if (minSampleIdx == maxSampleIdx) {
                out.add(ChartPoint(minSampleIdx, timesSec[minSampleIdx], values[minSampleIdx]))
            } else if (minSampleIdx < maxSampleIdx) {
                out.add(ChartPoint(minSampleIdx, timesSec[minSampleIdx], values[minSampleIdx]))
                out.add(ChartPoint(maxSampleIdx, timesSec[maxSampleIdx], values[maxSampleIdx]))
            } else {
                out.add(ChartPoint(maxSampleIdx, timesSec[maxSampleIdx], values[maxSampleIdx]))
                out.add(ChartPoint(minSampleIdx, timesSec[minSampleIdx], values[minSampleIdx]))
            }
        }
        return out
    }

    fun detectIdleIntervals(
        samples: List<ProcessedSample>,
        timesSec: DoubleArray,
    ): List<PhaseInterval> {
        val n = min(samples.size, timesSec.size)
        if (n == 0) return emptyList()
        return collectContiguousIntervals(n, timesSec) { idx ->
            samples[idx].phase == ThrowPhase.IDLE
        }
    }

    fun buildEventMarkers(
        throws: List<DetectedThrow>,
    ): Pair<List<WindUpWindowMarker>, List<ThrowEventMarker>> {
        if (throws.isEmpty()) return emptyList<WindUpWindowMarker>() to emptyList()
        val multiThrow = throws.size > 1
        val windUpWindows = throws.map { t ->
            WindUpWindowMarker(
                throwNumber = t.throwNumber,
                startSec = t.windUpStartTimeSec,
                endSec = t.releaseTimeSec,
                label = if (multiThrow) "Wind-Up #${t.throwNumber}" else "Wind-Up",
            )
        }
        val eventMarkers = buildList {
            for (t in throws) {
                add(
                    ThrowEventMarker(
                        throwNumber = t.throwNumber,
                        timeSec = t.releaseTimeSec,
                        label = if (multiThrow) "Release #${t.throwNumber}" else "Release",
                        kind = ThrowEventKind.RELEASE,
                    )
                )
                add(
                    ThrowEventMarker(
                        throwNumber = t.throwNumber,
                        timeSec = t.landingTimeSec,
                        label = if (multiThrow) "Catch #${t.throwNumber}" else "Catch/Landing",
                        kind = ThrowEventKind.LANDING,
                    )
                )
            }
        }
        return windUpWindows to eventMarkers
    }

    private inline fun collectContiguousIntervals(
        count: Int,
        timesSec: DoubleArray,
        predicate: (Int) -> Boolean,
    ): List<PhaseInterval> {
        val intervals = mutableListOf<PhaseInterval>()
        var runStart = -1
        for (i in 0 until count) {
            if (predicate(i)) {
                if (runStart < 0) runStart = i
            } else if (runStart >= 0) {
                intervals.add(
                    PhaseInterval(
                        startIdx = runStart,
                        endIdx = i - 1,
                        startSec = timesSec[runStart],
                        endSec = timesSec[i - 1],
                    )
                )
                runStart = -1
            }
        }
        if (runStart >= 0) {
            intervals.add(
                PhaseInterval(
                    startIdx = runStart,
                    endIdx = count - 1,
                    startSec = timesSec[runStart],
                    endSec = timesSec[count - 1],
                )
            )
        }
        return intervals
    }

    fun findNearestSampleIndex(
        timesSec: DoubleArray,
        targetSec: Double,
    ): Int? {
        if (timesSec.isEmpty() || !targetSec.isFinite()) return null
        if (timesSec.size == 1) return if (timesSec[0].isFinite()) 0 else null

        if (!isMonotonicNonDecreasing(timesSec)) {
            var bestIdx = -1
            var bestDist = Double.POSITIVE_INFINITY
            for (i in timesSec.indices) {
                val t = timesSec[i]
                if (!t.isFinite()) continue
                val d = abs(t - targetSec)
                if (bestIdx < 0 || d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            return bestIdx.takeIf { it >= 0 }
        }

        if (targetSec <= timesSec.first()) return 0
        if (targetSec >= timesSec.last()) return timesSec.lastIndex

        var lo = 0
        var hi = timesSec.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (timesSec[mid] <= targetSec) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return if (abs(timesSec[lo] - targetSec) <= abs(timesSec[hi] - targetSec)) lo else hi
    }

    fun buildSeriesForTab(
        tab: TelemetryPlotTab,
        samples: List<ProcessedSample>,
        accelUnit: AccelPlotUnit = AccelPlotUnit.G,
        includeAccelComponents: Boolean = false,
    ): List<ChartSeriesSpec> {
        val n = samples.size
        return when (tab) {
            TelemetryPlotTab.ACCELERATION -> buildList {
                when (accelUnit) {
                    AccelPlotUnit.G -> {
                        add(ChartSeriesSpec("accel_mag_g", "Accel Mag", "g", 0xFF1E88E5L, DoubleArray(n) { samples[it].accelMagG }))
                        if (includeAccelComponents) {
                            val g = RawTelemetrySample.GRAVITY_MPS2
                            add(ChartSeriesSpec("a_lin_x", "Lin X", "g", 0xFFE53935L, DoubleArray(n) { samples[it].aLinXMps2 / g }))
                            add(ChartSeriesSpec("a_lin_y", "Lin Y", "g", 0xFF43A047L, DoubleArray(n) { samples[it].aLinYMps2 / g }))
                            add(ChartSeriesSpec("a_lin_z", "Lin Z", "g", 0xFF8E24AAL, DoubleArray(n) { samples[it].aLinZMps2 / g }))
                        }
                    }

                    AccelPlotUnit.MPS2 -> {
                        add(ChartSeriesSpec("accel_mag_mps2", "Accel Mag", "m/s²", 0xFF1E88E5L, DoubleArray(n) { samples[it].accelMagMps2 }))
                        if (includeAccelComponents) {
                            add(ChartSeriesSpec("a_lin_x", "Lin X", "m/s²", 0xFFE53935L, DoubleArray(n) { samples[it].aLinXMps2 }))
                            add(ChartSeriesSpec("a_lin_y", "Lin Y", "m/s²", 0xFF43A047L, DoubleArray(n) { samples[it].aLinYMps2 }))
                            add(ChartSeriesSpec("a_lin_z", "Lin Z", "m/s²", 0xFF8E24AAL, DoubleArray(n) { samples[it].aLinZMps2 }))
                        }
                    }
                }
            }

            TelemetryPlotTab.RPM -> listOf(
                ChartSeriesSpec("mag_rpm", "Mag RPM", "RPM", 0xFF1E88E5L, DoubleArray(n) { samples[it].magRpm }),
                ChartSeriesSpec("gyro_rpm", "Gyro RPM", "RPM", 0xFFE53935L, DoubleArray(n) { samples[it].gyroRpm }),
            )

            TelemetryPlotTab.ANGLE -> listOf(
                ChartSeriesSpec("pitch", "Pitch", "°", 0xFFFB8C00L, DoubleArray(n) { samples[it].pitchDeg }),
                ChartSeriesSpec("yaw", "Yaw", "°", 0xFF43A047L, DoubleArray(n) { samples[it].yawDeg }),
                ChartSeriesSpec("roll", "Roll", "°", 0xFF1E88E5L, DoubleArray(n) { samples[it].rollDeg }),
            )
        }
    }

    fun mapTimeToX(
        timeSec: Double,
        viewport: PlotViewport,
        plotLeftPx: Float,
        plotWidthPx: Float,
    ): Float {
        val span = viewport.visibleSpanSec
        if (span <= 1e-9 || plotWidthPx <= 0f) return plotLeftPx + plotWidthPx * 0.5f
        val fraction = ((timeSec - viewport.startSec) / span).toFloat()
        return plotLeftPx + fraction * plotWidthPx
    }

    fun mapXToTime(
        xPx: Float,
        viewport: PlotViewport,
        plotLeftPx: Float,
        plotWidthPx: Float,
    ): Double {
        if (plotWidthPx <= 0f) return viewport.startSec
        val fraction = ((xPx - plotLeftPx) / plotWidthPx).toDouble().coerceIn(0.0, 1.0)
        return viewport.startSec + fraction * viewport.visibleSpanSec
    }

    fun mapValueToY(
        value: Double,
        yRange: YAxisRange,
        plotTopPx: Float,
        plotHeightPx: Float,
    ): Float {
        val halfMin = yRange.min * 0.5
        val halfMax = yRange.max * 0.5
        val halfSpan = halfMax - halfMin
        if (!halfSpan.isFinite() || halfSpan <= 0.5e-9 || plotHeightPx <= 0f) {
            return plotTopPx + plotHeightPx * 0.5f
        }
        val fraction = (((value * 0.5) - halfMin) / halfSpan).toFloat()
        return plotTopPx + (1f - fraction) * plotHeightPx
    }

    fun computeTimeTicks(
        viewport: PlotViewport,
        tickCount: Int = 5,
    ): List<Double> {
        val count = tickCount.coerceAtLeast(2)
        val span = viewport.visibleSpanSec
        if (span <= 1e-9) return listOf(viewport.startSec)
        val step = span / (count - 1).toDouble()
        return List(count) { idx ->
            if (idx == count - 1) viewport.endSec else viewport.startSec + idx * step
        }
    }

    private fun isMonotonicNonDecreasing(arr: DoubleArray): Boolean {
        for (i in 1 until arr.size) {
            if (!arr[i].isFinite() || !arr[i - 1].isFinite() || arr[i] < arr[i - 1]) {
                return false
            }
        }
        return true
    }

    private fun lowerBound(arr: DoubleArray, target: Double): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBound(arr: DoubleArray, target: Double): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] <= target) lo = mid + 1 else hi = mid
        }
        return lo - 1
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TelemetryChartCard(
    tab: TelemetryPlotTab,
    samples: List<ProcessedSample>,
    throws: List<DetectedThrow>,
    modifier: Modifier = Modifier,
) {
    var accelUnit by remember { mutableStateOf(AccelPlotUnit.G) }
    var includeAccelComponents by remember { mutableStateOf(false) }

    val timesSec = remember(samples) {
        TelemetryChartMath.extractTimesSec(samples)
    }
    val domain = remember(timesSec) {
        TelemetryChartMath.computeTimeDomain(timesSec)
    }
    var viewport by remember(timesSec) {
        mutableStateOf(TelemetryChartMath.fullViewport(domain))
    }
    var interactionMode by remember(timesSec) {
        mutableStateOf(ChartInteractionMode.SCRUB)
    }
    var scrubbedIndex by remember(timesSec) { mutableStateOf<Int?>(null) }

    LaunchedEffect(viewport.isZoomed) {
        if (!viewport.isZoomed && interactionMode == ChartInteractionMode.PAN) {
            interactionMode = ChartInteractionMode.SCRUB
        }
    }

    val seriesList = remember(tab, samples, accelUnit, includeAccelComponents) {
        TelemetryChartMath.buildSeriesForTab(
            tab = tab,
            samples = samples,
            accelUnit = accelUnit,
            includeAccelComponents = includeAccelComponents,
        )
    }
    val (windUpWindows, eventMarkers) = remember(throws) {
        TelemetryChartMath.buildEventMarkers(throws)
    }
    val idleIntervals = remember(samples, timesSec) {
        TelemetryChartMath.detectIdleIntervals(samples, timesSec)
    }
    val telemetryColors = SmartFrisbeeTheme.telemetryColors

    val chartTitle = when (tab) {
        TelemetryPlotTab.ACCELERATION -> "1. Acceleration (${accelUnit.label})"
        TelemetryPlotTab.RPM -> "2. RPM Comparison (Magnetometer vs Gyroscope)"
        TelemetryPlotTab.ANGLE -> "3. Disc Angle (Pitch / Yaw / Roll)"
    }

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Toolbar Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = chartTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (viewport.isZoomed) {
                        FilterChip(
                            selected = interactionMode == ChartInteractionMode.PAN,
                            onClick = {
                                interactionMode = if (interactionMode == ChartInteractionMode.PAN) {
                                    ChartInteractionMode.SCRUB
                                } else {
                                    ChartInteractionMode.PAN
                                }
                            },
                            label = {
                                Text(
                                    text = if (interactionMode == ChartInteractionMode.PAN) "Pan" else "Scrub",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (interactionMode == ChartInteractionMode.PAN) {
                                        Icons.Filled.PanTool
                                    } else {
                                        Icons.Filled.TouchApp
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                        )
                        IconButton(
                            onClick = { viewport = TelemetryChartMath.fullViewport(domain) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Reset zoom",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = { viewport = TelemetryChartMath.zoomViewport(viewport, 1.0 / 1.5, 0.5) },
                        enabled = viewport.isZoomed,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ZoomOut,
                            contentDescription = "Zoom out",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    val canZoomIn = samples.size > 1 && TelemetryChartMath.zoomViewport(viewport, 1.5, 0.5).let {
                        it.isZoomed && it.visibleSpanSec < viewport.visibleSpanSec - 1e-9
                    }
                    IconButton(
                        onClick = { viewport = TelemetryChartMath.zoomViewport(viewport, 1.5, 0.5) },
                        enabled = canZoomIn,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ZoomIn,
                            contentDescription = "Zoom in",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Tab-specific controls for Acceleration
            if (tab == TelemetryPlotTab.ACCELERATION) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = includeAccelComponents,
                        onClick = { includeAccelComponents = !includeAccelComponents },
                        label = {
                            Text(
                                text = "Show Lin X / Y / Z",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                    SingleChoiceSegmentedButtonRow {
                        AccelPlotUnit.entries.forEachIndexed { index, unit ->
                            SegmentedButton(
                                selected = accelUnit == unit,
                                onClick = { accelUnit = unit },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = AccelPlotUnit.entries.size,
                                ),
                            ) {
                                Text(unit.label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // 2. Legend Row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                seriesList.forEach { series ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(series.colorArgb)),
                        )
                        Text(
                            text = series.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (windUpWindows.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(TelemetryChartMath.windUpFillColor())
                                .border(1.dp, TelemetryChartMath.windUpBorderColor(), RoundedCornerShape(2.dp)),
                        )
                        Text(
                            text = "Wind-Up Window",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (eventMarkers.isNotEmpty()) {
                    LegendMarkerChip(
                        color = TelemetryChartMath.releaseColor(),
                        label = "Release",
                    )
                    LegendMarkerChip(
                        color = TelemetryChartMath.landingColor(),
                        label = "Catch/Landing",
                    )
                }
                if (idleIntervals.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(telemetryColors.staticRegionFill),
                        )
                        Text(
                            text = "Idle / Static",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 3. Scrub Readout Strip
            ScrubReadoutStrip(
                samples = samples,
                timesSec = timesSec,
                seriesList = seriesList,
                scrubbedIndex = scrubbedIndex,
                onClearScrub = { scrubbedIndex = null },
            )

            // 4. Interactive Canvas
            TelemetryCanvas(
                tab = tab,
                samples = samples,
                timesSec = timesSec,
                seriesList = seriesList,
                windUpWindows = windUpWindows,
                eventMarkers = eventMarkers,
                idleIntervals = idleIntervals,
                viewport = viewport,
                interactionMode = interactionMode,
                scrubbedIndex = scrubbedIndex,
                onTransformViewport = { transform -> viewport = transform(viewport) },
                onScrubIndexChange = { scrubbedIndex = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp),
            )
        }
    }
}

@Composable
private fun LegendMarkerChip(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .border(2.dp, color, CircleShape)
                .background(color.copy(alpha = 0.2f)),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScrubReadoutStrip(
    samples: List<ProcessedSample>,
    timesSec: DoubleArray,
    seriesList: List<ChartSeriesSpec>,
    scrubbedIndex: Int?,
    onClearScrub: () -> Unit,
) {
    val idx = scrubbedIndex?.takeIf { it in samples.indices && it in timesSec.indices }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (idx == null) {
            Text(
                text = "Tap or drag on plot to inspect sample • Pinch or + / - to zoom",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        } else {
            val sample = samples[idx]
            val tSec = timesSec[idx]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = String.format(Locale.US, "t = %.2f s", if (tSec.isFinite()) tSec else 0.0),
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                            fontWeight = FontWeight.Bold,
                        )
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = sample.phase.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                        if (sample.throwIndex >= 0) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "Throw #${sample.throwIndex + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        seriesList.forEach { s ->
                            val value = s.values.getOrNull(idx) ?: Double.NaN
                            Text(
                                text = "${s.label}: ${formatScrubValue(value, s.unit)}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = Color(s.colorArgb),
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onClearScrub,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Clear sample selection",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private fun formatScrubValue(value: Double, unit: String): String {
    if (!value.isFinite()) return "—"
    return if (unit == "RPM") {
        String.format(Locale.US, "%,.0f %s", value, unit)
    } else {
        String.format(Locale.US, "%.2f %s", value, unit)
    }
}

@Composable
private fun TelemetryCanvas(
    tab: TelemetryPlotTab,
    samples: List<ProcessedSample>,
    timesSec: DoubleArray,
    seriesList: List<ChartSeriesSpec>,
    windUpWindows: List<WindUpWindowMarker>,
    eventMarkers: List<ThrowEventMarker>,
    idleIntervals: List<PhaseInterval>,
    viewport: PlotViewport,
    interactionMode: ChartInteractionMode,
    scrubbedIndex: Int?,
    onTransformViewport: ((PlotViewport) -> PlotViewport) -> Unit,
    onScrubIndexChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceColor = MaterialTheme.colorScheme.surface
    val telemetryColors = SmartFrisbeeTheme.telemetryColors
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val leftPadPx = with(density) { 52.dp.toPx() }
    val topPadPx = with(density) { 12.dp.toPx() }
    val rightPadPx = with(density) { 12.dp.toPx() }
    val bottomPadPx = with(density) { 24.dp.toPx() }

    if (samples.isEmpty()) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, outlineColor, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No samples recorded for this view.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    var canvasWidthPx by remember { mutableFloatStateOf(0f) }
    val plotWidthPx = (canvasWidthPx - leftPadPx - rightPadPx).coerceAtLeast(1f)

    val axisLabelStyle = TextStyle(
        color = telemetryColors.chartAxis,
        fontSize = 10.sp,
        fontFeatureSettings = "tnum",
    )
    val markerBadgeStyle = TextStyle(
        color = Color.White,
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold,
    )
    val windUpBadgeStyle = TextStyle(
        color = Color(0xFF1E40AF),
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold,
    )

    val currentTimesSec by rememberUpdatedState(timesSec)
    val currentViewport by rememberUpdatedState(viewport)
    val currentInteractionMode by rememberUpdatedState(interactionMode)
    val currentLeftPadPx by rememberUpdatedState(leftPadPx)
    val currentPlotWidthPx by rememberUpdatedState(plotWidthPx)
    val currentOnTransformViewport by rememberUpdatedState(onTransformViewport)
    val currentOnScrubIndexChange by rememberUpdatedState(onScrubIndexChange)

    val gestureModifier = Modifier
        .onSizeChanged { canvasWidthPx = it.width.toFloat() }
        .pointerInput(samples) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startX = down.position.x
                val startY = down.position.y
                var isMultiTouch = false
                var lockedHorizontal = false
                var lockedVertical = false
                var prevCentroidX = startX
                var prevSpan = 0f
                var prevMultiTouchCount = 0
                var lastObservedStateViewport = currentViewport
                var activeViewport = lastObservedStateViewport

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = event.changes.filter { it.pressed }

                    val observedViewport = currentViewport
                    if (observedViewport != lastObservedStateViewport) {
                        lastObservedStateViewport = observedViewport
                        activeViewport = observedViewport
                    }

                    if (pressed.isEmpty()) {
                        if (!isMultiTouch && !lockedHorizontal && !lockedVertical) {
                            val targetTime = TelemetryChartMath.mapXToTime(
                                xPx = startX,
                                viewport = activeViewport,
                                plotLeftPx = currentLeftPadPx,
                                plotWidthPx = currentPlotWidthPx,
                            )
                            currentOnScrubIndexChange(
                                TelemetryChartMath.findNearestSampleIndex(currentTimesSec, targetTime)
                            )
                        }
                        break
                    }

                    if (pressed.size >= 2) {
                        isMultiTouch = true
                        val p0 = pressed[0].position
                        val p1 = pressed[1].position
                        val centroidX = (p0.x + p1.x) * 0.5f
                        val span = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()

                        if (prevMultiTouchCount == pressed.size && prevSpan > 1f && span > 1f) {
                            currentOnTransformViewport { current ->
                                val updated = TelemetryChartMath.pinchAndPanViewport(
                                    viewport = current,
                                    prevCentroidX = prevCentroidX,
                                    currCentroidX = centroidX,
                                    prevSpan = prevSpan,
                                    currSpan = span,
                                    plotLeftPx = currentLeftPadPx,
                                    plotWidthPx = currentPlotWidthPx,
                                )
                                activeViewport = updated
                                updated
                            }
                        }
                        prevCentroidX = centroidX
                        prevSpan = span
                        prevMultiTouchCount = pressed.size
                        pressed.forEach { if (it.positionChanged()) it.consume() }
                    } else {
                        prevMultiTouchCount = pressed.size
                        prevSpan = 0f
                        if (!isMultiTouch) {
                            val curr = pressed.first()
                            val totalDx = curr.position.x - startX
                            val totalDy = curr.position.y - startY

                            if (!lockedHorizontal && !lockedVertical) {
                                if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                    if (abs(totalDx) >= abs(totalDy)) {
                                        lockedHorizontal = true
                                    } else {
                                        lockedVertical = true
                                    }
                                }
                            }

                            if (lockedVertical) {
                                break
                            }

                            if (lockedHorizontal) {
                                val stepDx = curr.position.x - prevCentroidX
                                if (currentInteractionMode == ChartInteractionMode.PAN && activeViewport.isZoomed) {
                                    currentOnTransformViewport { current ->
                                        val panned = TelemetryChartMath.panViewport(
                                            viewport = current,
                                            deltaXFraction = (stepDx / currentPlotWidthPx).toDouble(),
                                        )
                                        activeViewport = panned
                                        panned
                                    }
                                } else {
                                    val targetTime = TelemetryChartMath.mapXToTime(
                                        xPx = curr.position.x,
                                        viewport = activeViewport,
                                        plotLeftPx = currentLeftPadPx,
                                        plotWidthPx = currentPlotWidthPx,
                                    )
                                    currentOnScrubIndexChange(
                                        TelemetryChartMath.findNearestSampleIndex(currentTimesSec, targetTime)
                                    )
                                }
                                if (curr.positionChanged()) curr.consume()
                            }
                            prevCentroidX = curr.position.x
                        }
                    }
                }
            }
        }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(surfaceColor)
            .then(gestureModifier),
    ) {
        val plotLeft = leftPadPx
        val plotTop = topPadPx
        val plotRight = (size.width - rightPadPx).coerceAtLeast(plotLeft + 1f)
        val plotBottom = (size.height - bottomPadPx).coerceAtLeast(plotTop + 1f)
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        val visRange = TelemetryChartMath.visibleIndexRange(
            timesSec = timesSec,
            startSec = viewport.startSec,
            endSec = viewport.endSec,
            includeNeighborMargin = true,
        )
        val yRange = TelemetryChartMath.computeYAxisRange(seriesList, visRange, tickCount = 5)
        val ySpan = yRange.max - yRange.min

        // Horizontal gridlines & Y-axis labels
        yRange.ticks.forEach { tick ->
            val y = TelemetryChartMath.mapValueToY(tick, yRange, plotTop, plotH)
            drawLine(
                color = telemetryColors.chartGrid.copy(alpha = 0.6f),
                start = Offset(plotLeft, y),
                end = Offset(plotRight, y),
                strokeWidth = 1.dp.toPx(),
            )
            val label = formatAxisY(tick, ySpan)
            val measured = textMeasurer.measure(label, axisLabelStyle)
            val textX = (plotLeft - measured.size.width - 6.dp.toPx()).coerceAtLeast(2f)
            val maxTextY = (size.height - measured.size.height).coerceAtLeast(0f)
            val textY = (y - measured.size.height * 0.5f).coerceIn(0f, maxTextY)
            drawText(
                textLayoutResult = measured,
                topLeft = Offset(textX, textY),
            )
        }

        // Zero reference line if 0 is strictly inside Y range
        if (yRange.min < 0.0 && yRange.max > 0.0) {
            val zeroY = TelemetryChartMath.mapValueToY(0.0, yRange, plotTop, plotH)
            drawLine(
                color = telemetryColors.chartAxis.copy(alpha = 0.45f),
                start = Offset(plotLeft, zeroY),
                end = Offset(plotRight, zeroY),
                strokeWidth = 1.2.dp.toPx(),
            )
        }

        // Vertical gridlines & X-axis labels
        val timeTicks = TelemetryChartMath.computeTimeTicks(viewport, tickCount = 5)
        timeTicks.forEachIndexed { index, t ->
            val x = TelemetryChartMath.mapTimeToX(t, viewport, plotLeft, plotW)
            drawLine(
                color = telemetryColors.chartGrid.copy(alpha = 0.5f),
                start = Offset(x, plotTop),
                end = Offset(x, plotBottom),
                strokeWidth = 1.dp.toPx(),
            )
            val label = formatAxisX(t, viewport.visibleSpanSec)
            val measured = textMeasurer.measure(label, axisLabelStyle)
            val maxTextX = (size.width - measured.size.width).coerceAtLeast(plotLeft)
            val textX = when (index) {
                0 -> plotLeft
                timeTicks.lastIndex -> (x - measured.size.width).coerceAtLeast(plotLeft)
                else -> (x - measured.size.width * 0.5f).coerceIn(plotLeft, maxTextX)
            }
            val textY = plotBottom + 4.dp.toPx()
            drawText(
                textLayoutResult = measured,
                topLeft = Offset(textX, textY),
            )
        }

        // Plot content clipped inside plot box
        clipRect(left = plotLeft, top = plotTop, right = plotRight, bottom = plotBottom) {
            // Idle / Static region shading
            idleIntervals.forEach { interval ->
                val rawX1 = TelemetryChartMath.mapTimeToX(interval.startSec, viewport, plotLeft, plotW)
                val rawX2 = TelemetryChartMath.mapTimeToX(interval.endSec, viewport, plotLeft, plotW)
                val x1 = min(rawX1, rawX2)
                val x2 = max(rawX1, rawX2)
                val bandW = max(x2 - x1, 2.dp.toPx())
                drawRect(
                    color = telemetryColors.staticRegionFill,
                    topLeft = Offset(x1, plotTop),
                    size = Size(bandW, plotH),
                )
            }

            // Wind-Up Window shaded regions (prominent on Acceleration, subtle on others)
            val windUpFill = if (tab == TelemetryPlotTab.ACCELERATION) {
                TelemetryChartMath.windUpFillColor()
            } else {
                TelemetryChartMath.windUpFillColor().copy(alpha = 0.12f)
            }
            val windUpBorder = if (tab == TelemetryPlotTab.ACCELERATION) {
                TelemetryChartMath.windUpBorderColor()
            } else {
                TelemetryChartMath.windUpBorderColor().copy(alpha = 0.45f)
            }
            windUpWindows.forEach { win ->
                val rawX1 = TelemetryChartMath.mapTimeToX(win.startSec, viewport, plotLeft, plotW)
                val rawX2 = TelemetryChartMath.mapTimeToX(win.endSec, viewport, plotLeft, plotW)
                val x1 = min(rawX1, rawX2)
                val x2 = max(rawX1, rawX2)
                val bandW = max(x2 - x1, 3.dp.toPx())
                drawRect(
                    color = windUpFill,
                    topLeft = Offset(x1, plotTop),
                    size = Size(bandW, plotH),
                )
                drawLine(
                    color = windUpBorder,
                    start = Offset(x1, plotTop),
                    end = Offset(x1, plotBottom),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = windUpBorder,
                    start = Offset(x1 + bandW, plotTop),
                    end = Offset(x1 + bandW, plotBottom),
                    strokeWidth = 1.dp.toPx(),
                )
                if (tab == TelemetryPlotTab.ACCELERATION && x2 >= plotLeft && x1 <= plotRight) {
                    val badge = textMeasurer.measure(win.label, windUpBadgeStyle)
                    val padH = 4.dp.toPx()
                    val padV = 2.dp.toPx()
                    val badgeW = badge.size.width + padH * 2
                    val badgeH = badge.size.height + padV * 2
                    if (bandW >= 24.dp.toPx()) {
                        val bx = (x1 + (bandW - badgeW) * 0.5f).coerceIn(plotLeft + 2f, plotRight - badgeW - 2f)
                        val by = plotBottom - badgeH - 4.dp.toPx()
                        drawRoundRect(
                            color = Color(0xCCDBEAFE),
                            topLeft = Offset(bx, by),
                            size = Size(badgeW, badgeH),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                        )
                        drawText(
                            textLayoutResult = badge,
                            topLeft = Offset(bx + padH, by + padV),
                        )
                    }
                }
            }

            // Series paths with min-max bucket decimation
            val maxBuckets = plotW.toInt().coerceIn(80, 400)
            val strokePx = 2.dp.toPx()
            val dotRadius = 4.5.dp.toPx()

            seriesList.forEach { series ->
                val points = TelemetryChartMath.decimateMinMax(
                    timesSec = timesSec,
                    values = series.values,
                    indexRange = visRange,
                    maxBuckets = maxBuckets,
                )
                val seriesColor = Color(series.colorArgb)
                if (points.size == 1) {
                    val pt = points[0]
                    val x = TelemetryChartMath.mapTimeToX(pt.xSec, viewport, plotLeft, plotW)
                    val y = TelemetryChartMath.mapValueToY(pt.yValue, yRange, plotTop, plotH)
                    drawCircle(color = seriesColor, radius = dotRadius, center = Offset(x, y))
                } else if (points.size > 1) {
                    val path = Path()
                    var hasPrev = false
                    var prevSampleIdx = -1
                    for (pt in points) {
                        val x = TelemetryChartMath.mapTimeToX(pt.xSec, viewport, plotLeft, plotW)
                        val y = TelemetryChartMath.mapValueToY(pt.yValue, yRange, plotTop, plotH)
                        val gapDetected = hasPrev &&
                            pt.sampleIndex - prevSampleIdx > 1 &&
                            (prevSampleIdx + 1 until pt.sampleIndex).any { idx ->
                                !series.values[idx].isFinite()
                            }
                        if (!hasPrev || gapDetected) {
                            path.moveTo(x, y)
                        } else {
                            path.lineTo(x, y)
                        }
                        hasPrev = true
                        prevSampleIdx = pt.sampleIndex
                    }
                    drawPath(
                        path = path,
                        color = seriesColor,
                        style = Stroke(
                            width = strokePx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }

            // Release & Catch/Landing markers
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
            val primarySeries = seriesList.firstOrNull()
            eventMarkers.forEach { marker ->
                val x = TelemetryChartMath.mapTimeToX(marker.timeSec, viewport, plotLeft, plotW)
                if (x < plotLeft - 20f || x > plotRight + 20f) return@forEach

                val color = when (marker.kind) {
                    ThrowEventKind.RELEASE -> TelemetryChartMath.releaseColor()
                    ThrowEventKind.LANDING -> TelemetryChartMath.landingColor()
                }
                val lineAlpha = if (tab == TelemetryPlotTab.ACCELERATION) 0.9f else 0.5f
                drawLine(
                    color = color.copy(alpha = lineAlpha),
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = if (tab == TelemetryPlotTab.ACCELERATION) 1.8.dp.toPx() else 1.2.dp.toPx(),
                    pathEffect = dashEffect,
                )

                // Draw point marker on primary series curve (especially on Acceleration graph)
                if (primarySeries != null) {
                    val nearestIdx = TelemetryChartMath.findNearestSampleIndex(timesSec, marker.timeSec)
                    val v = nearestIdx?.let { primarySeries.values.getOrNull(it) } ?: Double.NaN
                    if (v.isFinite()) {
                        val y = TelemetryChartMath.mapValueToY(v, yRange, plotTop, plotH)
                        drawCircle(color = surfaceColor, radius = 5.5.dp.toPx(), center = Offset(x, y))
                        drawCircle(color = color, radius = 4.dp.toPx(), center = Offset(x, y))
                    }
                }

                // Draw crisp label pill on Acceleration graph
                if (tab == TelemetryPlotTab.ACCELERATION) {
                    val measured = textMeasurer.measure(marker.label, markerBadgeStyle)
                    val padH = 5.dp.toPx()
                    val padV = 2.dp.toPx()
                    val pillW = measured.size.width + padH * 2
                    val pillH = measured.size.height + padV * 2
                    val pillX = (x - pillW * 0.5f).coerceIn(plotLeft + 2f, (plotRight - pillW - 2f).coerceAtLeast(plotLeft + 2f))
                    val rowOffset = if (marker.kind == ThrowEventKind.RELEASE) 4.dp.toPx() else 22.dp.toPx()
                    val pillY = (plotTop + rowOffset).coerceAtMost(plotBottom - pillH - 2f)
                    drawRoundRect(
                        color = color.copy(alpha = 0.92f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(pillX + padH, pillY + padV),
                    )
                }
            }

            // Scrubbing crosshair & sample markers
            val idx = scrubbedIndex?.takeIf { it in timesSec.indices && timesSec[it].isFinite() }
            if (idx != null) {
                val scrubX = TelemetryChartMath.mapTimeToX(timesSec[idx], viewport, plotLeft, plotW)
                drawLine(
                    color = onSurface.copy(alpha = 0.7f),
                    start = Offset(scrubX, plotTop),
                    end = Offset(scrubX, plotBottom),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                )
                seriesList.forEach { series ->
                    val v = series.values.getOrNull(idx) ?: Double.NaN
                    if (v.isFinite()) {
                        val scrubY = TelemetryChartMath.mapValueToY(v, yRange, plotTop, plotH)
                        drawCircle(
                            color = surfaceColor,
                            radius = 5.5.dp.toPx(),
                            center = Offset(scrubX, scrubY),
                        )
                        drawCircle(
                            color = Color(series.colorArgb),
                            radius = 4.dp.toPx(),
                            center = Offset(scrubX, scrubY),
                        )
                    }
                }
            }
        }

        // Subtle plot border
        drawRect(
            color = outlineColor,
            topLeft = Offset(plotLeft, plotTop),
            size = Size(plotW, plotH),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

private fun formatAxisY(value: Double, span: Double): String {
    if (!value.isFinite()) return "0"
    val clean = if (abs(value) < 1e-6) 0.0 else value
    return when {
        span >= 100.0 -> String.format(Locale.US, "%.0f", clean)
        span >= 10.0 -> String.format(Locale.US, "%.1f", clean)
        else -> String.format(Locale.US, "%.2f", clean)
    }
}

private fun formatAxisX(timeSec: Double, visibleSpanSec: Double): String {
    if (!timeSec.isFinite()) return "0s"
    val clean = if (abs(timeSec) < 1e-6) 0.0 else timeSec
    return when {
        visibleSpanSec < 2.0 -> String.format(Locale.US, "%.2fs", clean)
        abs(clean - clean.toInt()) < 0.05 -> String.format(Locale.US, "%.0fs", clean)
        else -> String.format(Locale.US, "%.1fs", clean)
    }
}
