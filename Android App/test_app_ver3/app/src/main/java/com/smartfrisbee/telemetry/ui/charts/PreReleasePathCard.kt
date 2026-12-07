package com.smartfrisbee.telemetry.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.ui.theme.SmartFrisbeeTheme
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class EqualAspectBounds(
    val minX: Double,
    val maxX: Double,
    val minY: Double,
    val maxY: Double,
)

private fun computeEqualAspectBounds(
    xs: DoubleArray,
    ys: DoubleArray,
): EqualAspectBounds {
    if (xs.isEmpty() || ys.isEmpty()) {
        return EqualAspectBounds(-0.5, 0.5, -0.5, 0.5)
    }
    var minX = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (i in xs.indices) {
        val x = xs[i]
        val y = ys[i]
        if (x.isFinite()) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
        }
        if (y.isFinite()) {
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
    }
    if (!minX.isFinite() || !minY.isFinite()) {
        return EqualAspectBounds(-0.5, 0.5, -0.5, 0.5)
    }
    // Include origin (0, 0) so the starting crosshair is always visible
    minX = min(minX, 0.0)
    maxX = max(maxX, 0.0)
    minY = min(minY, 0.0)
    maxY = max(maxY, 0.0)

    val spanX = (maxX - minX).coerceAtLeast(0.25)
    val spanY = (maxY - minY).coerceAtLeast(0.25)
    val maxSpan = max(spanX, spanY) * 1.25
    val cx = 0.5 * (minX + maxX)
    val cy = 0.5 * (minY + maxY)
    return EqualAspectBounds(
        minX = cx - 0.5 * maxSpan,
        maxX = cx + 0.5 * maxSpan,
        minY = cy - 0.5 * maxSpan,
        maxY = cy + 0.5 * maxSpan,
    )
}

@Composable
fun PreReleasePathCard(
    detectedThrow: DetectedThrow,
    modifier: Modifier = Modifier,
) {
    PreReleasePathCard(
        analysis = detectedThrow.toLegacyThrowAnalysisResult(),
        modifier = modifier,
        title = "Throw #${detectedThrow.throwNumber} Wind-Up Spatial Path",
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreReleasePathCard(
    analysis: ThrowAnalysisResult,
    modifier: Modifier = Modifier,
    title: String = "Wind-Up Spatial Path (1 s Pre-Release)",
) {
    val path = analysis.preReleasePath
    val metrics = analysis.spatialMetrics

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Double-integrated world trajectory [%.2f s -> 0.00 s]",
                            -metrics.windowDurationSec,
                        ),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (metrics.isWindowTruncated) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = "Partial <1s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (path.size < 2) {
                Text(
                    text = "Not enough wind-up samples to reconstruct spatial motion.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                var scrubIdx by remember(path) { mutableIntStateOf(path.lastIndex) }
                val safeIdx = scrubIdx.coerceIn(0, path.lastIndex)
                val activePoint = path[safeIdx]

                val xs = remember(path) { DoubleArray(path.size) { path[it].xForwardM } }
                val ys = remember(path) { DoubleArray(path.size) { path[it].yLeftM } }
                val zs = remember(path) { DoubleArray(path.size) { path[it].zUpM } }

                // Legend row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LegendDotLabel(color = Color(0xFF2563EB), label = "Start (${String.format(Locale.US, "%.2fs", path.first().timeBeforeReleaseSec)})")
                    LegendDotLabel(color = Color(0xFF0D9488), label = "Pull-Through")
                    LegendDotLabel(color = Color(0xFFEA580C), label = "Release (0.00s)")
                }

                // Dual views: Top-Down (X-Y) & Side Profile (X-Z)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TrajectoryProjectionCanvas(
                        title = "Top-Down (X-Y)",
                        xAxisLabel = "Fwd ->",
                        yAxisLabel = "Left +Y",
                        xs = xs,
                        ys = ys,
                        selectedIdx = safeIdx,
                        modifier = Modifier.weight(1f),
                    )
                    TrajectoryProjectionCanvas(
                        title = "Side View (X-Z)",
                        xAxisLabel = "Fwd ->",
                        yAxisLabel = "Up +Z",
                        xs = xs,
                        ys = zs,
                        selectedIdx = safeIdx,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Interactive Scrub Slider & Live Readout
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "t = %+.2f s  •  Speed %.1f m/s",
                                activePoint.timeBeforeReleaseSec,
                                activePoint.speedMps,
                            ),
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "(%.2f, %.2f, %.2f) m",
                                activePoint.xForwardM,
                                activePoint.yLeftM,
                                activePoint.zUpM,
                            ),
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Slider(
                        value = safeIdx.toFloat(),
                        onValueChange = { scrubIdx = it.roundToInt().coerceIn(0, path.lastIndex) },
                        valueRange = 0f..path.lastIndex.toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                HorizontalDivider()

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SpatialStatChip("Path Length", String.format(Locale.US, "%.2f m", metrics.pathLengthM))
                    SpatialStatChip("Net Fwd", String.format(Locale.US, "%+.2f m", metrics.netForwardM))
                    SpatialStatChip("Net Lateral", String.format(Locale.US, "%+.2f m", metrics.netLateralM))
                    SpatialStatChip("Vert Lift", String.format(Locale.US, "%.2f m", metrics.verticalLiftM))
                }
            }
        }
    }
}

@Composable
private fun TrajectoryProjectionCanvas(
    title: String,
    xAxisLabel: String,
    yAxisLabel: String,
    xs: DoubleArray,
    ys: DoubleArray,
    selectedIdx: Int,
    modifier: Modifier = Modifier,
) {
    val bounds = remember(xs, ys) { computeEqualAspectBounds(xs, ys) }
    val telemetryColors = SmartFrisbeeTheme.telemetryColors
    val surfaceBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val borderCol = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textMeasurer = rememberTextMeasurer()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(surfaceBg)
                .border(1.dp, borderCol, RoundedCornerShape(10.dp)),
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val padLeft = 10.dp.toPx()
                val padRight = 10.dp.toPx()
                val padTop = 16.dp.toPx()
                val padBottom = 18.dp.toPx()
                val w = (size.width - padLeft - padRight).coerceAtLeast(10f)
                val h = (size.height - padTop - padBottom).coerceAtLeast(10f)

                val spanX = (bounds.maxX - bounds.minX).coerceAtLeast(1e-6)
                val spanY = (bounds.maxY - bounds.minY).coerceAtLeast(1e-6)
                // Fit equal-aspect metric square inside canvas box
                val scale = min(w / spanX.toFloat(), h / spanY.toFloat())
                val drawnW = spanX.toFloat() * scale
                val drawnH = spanY.toFloat() * scale
                val originLeft = padLeft + 0.5f * (w - drawnW)
                val originBottom = padTop + h - 0.5f * (h - drawnH)

                fun mapX(xVal: Double): Float = originLeft + ((xVal - bounds.minX).toFloat() * scale)
                fun mapY(yVal: Double): Float = originBottom - ((yVal - bounds.minY).toFloat() * scale)

                // Grid crosshair at (0, 0)
                val ox = mapX(0.0)
                val oy = mapY(0.0)
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                drawLine(
                    color = telemetryColors.chartGrid,
                    start = Offset(originLeft, oy),
                    end = Offset(originLeft + drawnW, oy),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dash,
                )
                drawLine(
                    color = telemetryColors.chartGrid,
                    start = Offset(ox, originBottom - drawnH),
                    end = Offset(ox, originBottom),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dash,
                )

                // Gradient trajectory segments: Blue -> Teal -> Orange
                val startColor = Color(0xFF2563EB)
                val midColor = Color(0xFF0D9488)
                val endColor = Color(0xFFEA580C)
                val n = xs.size
                for (i in 1 until n) {
                    val frac = i.toFloat() / (n - 1).coerceAtLeast(1).toFloat()
                    val segColor = if (frac < 0.5f) {
                        lerp(startColor, midColor, frac * 2f)
                    } else {
                        lerp(midColor, endColor, (frac - 0.5f) * 2f)
                    }
                    drawLine(
                        color = segColor,
                        start = Offset(mapX(xs[i - 1]), mapY(ys[i - 1])),
                        end = Offset(mapX(xs[i]), mapY(ys[i])),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Start dot
                val sx = mapX(xs[0])
                val sy = mapY(ys[0])
                drawCircle(color = startColor, radius = 4.dp.toPx(), center = Offset(sx, sy))

                // Release dot + directional arrowhead
                val ex = mapX(xs[n - 1])
                val ey = mapY(ys[n - 1])
                if (n >= 2) {
                    val prevIdx = (n - 3).coerceAtLeast(0)
                    val dx = ex - mapX(xs[prevIdx])
                    val dy = ey - mapY(ys[prevIdx])
                    if (abs(dx) + abs(dy) > 1f) {
                        val angle = atan2(dy.toDouble(), dx.toDouble())
                        val arrowLen = 7.dp.toPx()
                        val spread = 0.55
                        val arrowPath = Path().apply {
                            moveTo(ex, ey)
                            lineTo(
                                ex - arrowLen * cos(angle - spread).toFloat(),
                                ey - arrowLen * sin(angle - spread).toFloat(),
                            )
                            moveTo(ex, ey)
                            lineTo(
                                ex - arrowLen * cos(angle + spread).toFloat(),
                                ey - arrowLen * sin(angle + spread).toFloat(),
                            )
                        }
                        drawPath(
                            path = arrowPath,
                            color = endColor,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
                drawCircle(color = endColor, radius = 4.dp.toPx(), center = Offset(ex, ey))

                // Active scrubbed marker
                val ax = mapX(xs[selectedIdx])
                val ay = mapY(ys[selectedIdx])
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(ax, ay))
                drawCircle(color = Color(0xFF0F172A), radius = 3.5.dp.toPx(), center = Offset(ax, ay))

                // Axis corner hints
                val labelStyle = TextStyle(fontSize = 9.sp, color = labelColor, fontWeight = FontWeight.Medium)
                val yRes = textMeasurer.measure(yAxisLabel, labelStyle)
                drawText(yRes, topLeft = Offset(6.dp.toPx(), 3.dp.toPx()))
                val xRes = textMeasurer.measure(xAxisLabel, labelStyle)
                drawText(xRes, topLeft = Offset(size.width - xRes.size.width - 6.dp.toPx(), size.height - xRes.size.height - 3.dp.toPx()))
            }
        }
    }
}

@Composable
private fun LegendDotLabel(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SpatialStatChip(label: String, value: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
