package com.smartfrisbee.telemetry.ui.screens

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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.QualityTier
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale

@Composable
fun ThrowAnalysisCard(
    detectedThrow: DetectedThrow,
    modifier: Modifier = Modifier,
) {
    ThrowAnalysisCard(
        analysis = detectedThrow.toLegacyThrowAnalysisResult(),
        modifier = modifier,
        detectedThrow = detectedThrow,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThrowAnalysisCard(
    analysis: ThrowAnalysisResult,
    modifier: Modifier = Modifier,
    detectedThrow: DetectedThrow? = null,
) {
    val tierColors = tierBadgeColors(analysis.quality.tier)
    val headerTitle = if (detectedThrow != null) {
        "Throw #${detectedThrow.throwNumber} Quality & Metrics"
    } else {
        "Throw Quality & Metrics"
    }

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header + Overall Score Badge Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (detectedThrow != null) {
                            String.format(
                                Locale.US,
                                "Release %.2f s  •  Catch %.2f s (%.2f s flight)",
                                detectedThrow.releaseTimeSec,
                                detectedThrow.landingTimeSec,
                                detectedThrow.flightDurationSec,
                            )
                        } else {
                            String.format(
                                Locale.US,
                                "Release @ %.2f s",
                                analysis.releaseTimeSec,
                            )
                        },
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Bank %+.1f°  •  Nose %+.1f°  •  Release Spin %.0f RPM",
                            analysis.spatialMetrics.releaseBankAngleDeg,
                            analysis.spatialMetrics.releaseNoseAngleDeg,
                            analysis.quality.releaseSpinRpm,
                        ),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = tierColors.first,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${analysis.quality.overallScore}",
                                style = MaterialTheme.typography.titleLarge.merge(TabularNumeralStyle),
                                fontWeight = FontWeight.ExtraBold,
                                color = tierColors.second,
                            )
                            Text(
                                text = analysis.quality.tier.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = tierColors.second,
                            )
                        }
                    }
                }
            }

            if (detectedThrow != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThrowMetricChip(
                        label = "Avg Speed",
                        value = String.format(Locale.US, "%.1f m/s", detectedThrow.avgFlightSpeedMps),
                    )
                    ThrowMetricChip(
                        label = "Peak Speed",
                        value = String.format(Locale.US, "%.1f m/s", detectedThrow.peakFlightSpeedMps),
                    )
                    ThrowMetricChip(
                        label = "Mag RPM (Avg / Peak)",
                        value = String.format(Locale.US, "%,.0f / %,.0f", detectedThrow.avgMagRpm, detectedThrow.peakMagRpm),
                    )
                    ThrowMetricChip(
                        label = "Gyro RPM (Avg / Peak)",
                        value = String.format(Locale.US, "%,.0f / %,.0f", detectedThrow.avgGyroRpm, detectedThrow.peakGyroRpm),
                    )
                    ThrowMetricChip(
                        label = "Peak Accel",
                        value = String.format(Locale.US, "%.1f g", detectedThrow.peakAccelG),
                    )
                }
            }

            HorizontalDivider()

            // 4 Sub-Score Progress Bars
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QualitySubScoreBar(
                    label = "Flight Stability",
                    detail = String.format(Locale.US, "±%.1f° wobble", analysis.quality.wobbleRmsDeg),
                    score = analysis.quality.stabilityScore,
                )
                QualitySubScoreBar(
                    label = "Spin Rate",
                    detail = String.format(Locale.US, "%,.0f RPM", analysis.quality.releaseSpinRpm),
                    score = analysis.quality.spinScore,
                )
                QualitySubScoreBar(
                    label = "Release Speed",
                    detail = String.format(Locale.US, "%.1f m/s", analysis.quality.releaseSpeedMps),
                    score = analysis.quality.speedScore,
                )
                QualitySubScoreBar(
                    label = "Stroke Smoothness",
                    detail = String.format(Locale.US, "Jerk %.1f", analysis.quality.normalizedJerk),
                    score = analysis.quality.smoothnessScore,
                )
            }

            // Diagnostic Feedback
            if (analysis.diagnostics.isNotEmpty()) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Diagnostics",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    analysis.diagnostics.forEach { tip ->
                        Text(
                            text = "• $tip",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThrowMetricChip(label: String, value: String) {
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

@Composable
private fun QualitySubScoreBar(
    label: String,
    detail: String,
    score: Int,
) {
    val clamped = score.coerceIn(0, 100)
    val barColor = when {
        clamped >= 85 -> Color(0xFF16A34A)
        clamped >= 70 -> Color(0xFF0D9488)
        clamped >= 50 -> Color(0xFFD97706)
        else -> Color(0xFFDC2626)
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "$detail  •  $clamped/100",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { clamped / 100f },
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
        )
    }
}

private fun tierBadgeColors(tier: QualityTier): Pair<Color, Color> = when (tier) {
    QualityTier.EXCELLENT -> Color(0xFFDCFCE7) to Color(0xFF166534)
    QualityTier.GOOD -> Color(0xFFCCFBF1) to Color(0xFF115E59)
    QualityTier.FAIR -> Color(0xFFFEF3C7) to Color(0xFF92400E)
    QualityTier.NEEDS_WORK -> Color(0xFFFEE2E2) to Color(0xFF991B1B)
}
