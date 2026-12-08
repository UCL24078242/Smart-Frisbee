package com.smartfrisbee.telemetry.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartfrisbee.telemetry.analysis.MagCalibrationResult
import com.smartfrisbee.telemetry.transfer.MagCalUiState
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MagCalibrationSheet(
    magCalState: MagCalUiState,
    onApplyNow: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = {
            if (magCalState.isCompleted) {
                onDone()
            } else if (!magCalState.isSaving) {
                onCancel()
            }
        },
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Explore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Magnetometer Calibration",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Move and rotate the frisbee through a 3D figure-8 (∞) pattern to map all orientations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (magCalState.errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = magCalState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Visual Guide + 3D Coverage Progress Ring
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Figure8GuideCanvas(
                    isAnimating = magCalState.isActive && !magCalState.isCompleted,
                    modifier = Modifier
                        .weight(1.3f)
                        .height(148.dp),
                )
                CoverageProgressRing(
                    coverageFraction = magCalState.coverageFraction,
                    coveredSectorMask = magCalState.coveredSectorMask,
                    coveredBins = magCalState.coveredBins,
                    totalBins = magCalState.totalBins,
                    modifier = Modifier
                        .weight(1f)
                        .height(148.dp),
                )
            }

            // Live Counters & Field Readout
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Orientations: ${magCalState.coveredBins} / ${magCalState.totalBins} sectors",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Samples: ${magCalState.sampleCount} / ${magCalState.targetSamples}",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    val sampleFraction = if (magCalState.targetSamples > 0) {
                        (magCalState.sampleCount.toFloat() / magCalState.targetSamples.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { sampleFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp)),
                    )

                    Text(
                        text = HomeFormatters.formatMagCalVectorUt(
                            mxUt = magCalState.latestMxUt,
                            myUt = magCalState.latestMyUt,
                            mzUt = magCalState.latestMzUt,
                        ),
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (magCalState.isSaving) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = "Fitting 3D ellipsoid and saving calibration to disc EEPROM...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            val result = magCalState.result
            if (magCalState.isCompleted && result != null) {
                MagCalibrationResultSummaryCard(result = result)
            }

            // Action Buttons
            if (magCalState.isCompleted) {
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Done")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !magCalState.isSaving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onApplyNow,
                        enabled = magCalState.canManualFinish && !magCalState.isSaving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Apply Now")
                    }
                }
                if (!magCalState.canManualFinish) {
                    Text(
                        text = "Collect at least 100 samples to apply manually, or reach 75% (14/18 orientations) & 250 samples for automatic completion.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Figure8GuideCanvas(
    isAnimating: Boolean,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "figure8Guide")
    val animPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "figure8Phase",
    )
    val t = if (isAnimating) animPhase else 0.4f

    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val accentColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(8.dp),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.52f
            val rx = size.width * 0.38f
            val ry = size.height * 0.28f

            // Figure-8 infinity curve (Lemniscate / Lissajous x = sin(t), y = sin(2t)/2)
            val steps = 96
            val path = Path()
            for (i in 0..steps) {
                val theta = (i.toDouble() / steps) * 2.0 * PI
                val x = cx + rx * sin(theta).toFloat()
                val y = cy + ry * sin(2.0 * theta).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()

            drawPath(
                path = path,
                color = trackColor,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )

            // Trail dots behind moving disc
            for (trail in 5 downTo 1) {
                val tt = t - trail * 0.14f
                val tx = cx + rx * sin(tt.toDouble()).toFloat()
                val ty = cy + ry * sin(2.0 * tt.toDouble()).toFloat()
                drawCircle(
                    color = accentColor.copy(alpha = 0.12f * (6 - trail)),
                    radius = (4.5f - trail * 0.4f).dp.toPx(),
                    center = Offset(tx, ty),
                )
            }

            // Moving Frisbee disc icon along the Figure-8 path
            val discX = cx + rx * sin(t.toDouble()).toFloat()
            val discY = cy + ry * sin(2.0 * t.toDouble()).toFloat()
            val tiltDeg = (22.0 * cos(t.toDouble())).toFloat()

            rotate(degrees = tiltDeg, pivot = Offset(discX, discY)) {
                drawOval(
                    color = accentColor,
                    topLeft = Offset(discX - 15.dp.toPx(), discY - 7.dp.toPx()),
                    size = Size(30.dp.toPx(), 14.dp.toPx()),
                )
                drawOval(
                    color = Color.White.copy(alpha = 0.8f),
                    topLeft = Offset(discX - 10.dp.toPx(), discY - 4.dp.toPx()),
                    size = Size(20.dp.toPx(), 8.dp.toPx()),
                    style = Stroke(width = 1.4.dp.toPx()),
                )
            }

            // Center cross marker
            drawCircle(
                color = secondaryColor.copy(alpha = 0.45f),
                radius = 3.dp.toPx(),
                center = Offset(cx, cy),
            )
        }
        Text(
            text = "Figure-8 Guide",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopStart),
        )
    }
}

@Composable
private fun CoverageProgressRing(
    coverageFraction: Float,
    coveredSectorMask: BooleanArray,
    coveredBins: Int,
    totalBins: Int,
    modifier: Modifier = Modifier,
) {
    val pct = ((if (coverageFraction.isFinite()) coverageFraction else 0f).coerceIn(0f, 1f) * 100f).roundToInt()
    val coveredColor = Color(0xFF16A34A)
    val uncoveredColor = MaterialTheme.colorScheme.surfaceVariant
    val ringBorderColor = MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
            .border(1.dp, ringBorderColor, RoundedCornerShape(12.dp))
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(104.dp)) {
            val sectors = totalBins.coerceAtLeast(1)
            val sweepPerSector = 360f / sectors.toFloat()
            val gapDeg = 3.5f
            val strokePx = 11.dp.toPx()
            val inset = strokePx * 0.5f + 2.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)

            for (i in 0 until sectors) {
                val isCovered = i < coveredSectorMask.size && coveredSectorMask[i]
                drawArc(
                    color = if (isCovered) coveredColor else uncoveredColor,
                    startAngle = -90f + i * sweepPerSector + gapDeg * 0.5f,
                    sweepAngle = (sweepPerSector - gapDeg).coerceAtLeast(1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$pct%",
                style = MaterialTheme.typography.titleLarge.merge(TabularNumeralStyle),
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                text = "$coveredBins/$totalBins",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MagCalibrationResultSummaryCard(result: MagCalibrationResult) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF16A34A),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Calibration Complete & Saved to EEPROM",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            HorizontalDivider()

            Text(
                text = String.format(
                    Locale.US,
                    "Hard-Iron Offset (µT): [%.2f, %.2f, %.2f]",
                    result.hardIronUt[0],
                    result.hardIronUt[1],
                    result.hardIronUt[2],
                ),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Soft-Iron 3×3 Matrix:\n  [%.3f, %.3f, %.3f]\n  [%.3f, %.3f, %.3f]\n  [%.3f, %.3f, %.3f]",
                    result.softIronMatrix[0], result.softIronMatrix[1], result.softIronMatrix[2],
                    result.softIronMatrix[3], result.softIronMatrix[4], result.softIronMatrix[5],
                    result.softIronMatrix[6], result.softIronMatrix[7], result.softIronMatrix[8],
                ),
                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Expected Field: %.1f µT  •  RMS Fit Error: %.2f µT",
                    result.fieldStrengthUt,
                    result.rmsErrorUt,
                ),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                fontWeight = FontWeight.SemiBold,
            )
            if (result.usedFallback) {
                Text(
                    text = "Note: Diagonal fallback fit used due to limited spatial spread.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
