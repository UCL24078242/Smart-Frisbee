package com.smartfrisbee.telemetry.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.csv.AnalysisCsvFormatter
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale

@Composable
fun ExportScreen(
    flights: List<SavedFlightMeta>,
    selectedFlightId: String?,
    selectedAnalysis: SessionAnalysisResult?,
    isSelectedAnalysisLoading: Boolean,
    selectedAnalysisError: String?,
    onSelectFlight: (String) -> Unit,
    onExportFullRawToDownloads: (String) -> Unit,
    onShareFullRawCsv: (String) -> Unit,
    onExportFullProcessedToDownloads: (String) -> Unit,
    onShareFullProcessedCsv: (String) -> Unit,
    onExportThrowRawToDownloads: (flightId: String, throwIndex: Int) -> Unit,
    onShareThrowRawCsv: (flightId: String, throwIndex: Int) -> Unit,
    onExportThrowProcessedToDownloads: (flightId: String, throwIndex: Int) -> Unit,
    onShareThrowProcessedCsv: (flightId: String, throwIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    isExporting: Boolean = false,
    lastExportResult: CsvExportResult? = null,
    exportError: String? = null,
    onDismissFeedback: () -> Unit = {},
) {
    if (flights.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    text = "No Flights Available to Export",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Sync a recorded session from your Smart Frisbee first, then return here to download Raw or Processed CSVs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    val selectedMeta = flights.firstOrNull { it.id == selectedFlightId } ?: flights.first()
    val rawFullFileName = CsvFormatter.defaultRawFileName(selectedMeta)
    val processedFullFileName = AnalysisCsvFormatter.defaultProcessedFileName(selectedMeta)
    val detectedThrows = selectedAnalysis?.throws.orEmpty()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "export_feedback") {
            AnimatedVisibility(visible = exportError != null || lastExportResult != null) {
                ExportFeedbackBanner(
                    result = lastExportResult,
                    error = exportError,
                    onDismiss = onDismissFeedback,
                )
            }
        }

        item(key = "session_selector_header") {
            Text(
                text = "Select Recorded Session",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        items(flights, key = { it.id }) { meta ->
            val isSelected = meta.id == selectedMeta.id
            OutlinedCard(
                onClick = { onSelectFlight(meta.id) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSelectFlight(meta.id) },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Flight ${HomeFormatters.formatFlightNumber(meta.flightId)}  •  ${
                                HomeFormatters.formatSavedTimestamp(meta.savedAtEpochMs)
                            }",
                            style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${HomeFormatters.formatSavedFlightMetaLine(meta)}  •  ${
                                HomeFormatters.formatThrowCount(meta.throwCount)
                            }",
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Section 1: Full Session Export
        item(key = "section_full_session") {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Section 1: Full Session Export",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Download Raw Sensor CSV and Processed Telemetry CSV independently for the entire session (${
                            HomeFormatters.formatSampleCount(selectedMeta.sampleCount)
                        } samples).",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider()

                    // Full Session Raw Data CSV
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Raw Data CSV (23 columns: raw + scaled IMU & Magnetometer)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = rawFullFileName,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onExportFullRawToDownloads(selectedMeta.id) },
                                enabled = !isExporting,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (isExporting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Raw CSV")
                            }
                            FilledTonalButton(
                                onClick = { onShareFullRawCsv(selectedMeta.id) },
                                enabled = !isExporting,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = "Share Raw CSV",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share")
                            }
                        }
                    }

                    HorizontalDivider()

                    // Full Session Processed Data CSV
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Processed Data CSV (Speed, Pitch/Yaw/Roll, Mag & Gyro RPM, Phases)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = processedFullFileName,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onExportFullProcessedToDownloads(selectedMeta.id) },
                                enabled = !isExporting,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Processed CSV")
                            }
                            FilledTonalButton(
                                onClick = { onShareFullProcessedCsv(selectedMeta.id) },
                                enabled = !isExporting,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = "Share Processed CSV",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            }
        }

        // Section 2: Individual Throws Export
        item(key = "section_individual_throws_header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Section 2: Individual Throws Export",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Export Raw or Processed CSV slices (including 1 s pre-release wind-up) for each detected throw.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when {
            isSelectedAnalysisLoading && selectedAnalysis == null -> {
                item(key = "throws_loading") {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Segmenting throws in Flight ${HomeFormatters.formatFlightNumber(selectedMeta.flightId)}...",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            selectedAnalysisError != null -> {
                item(key = "throws_error") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Text(
                            text = selectedAnalysisError,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            detectedThrows.isEmpty() -> {
                item(key = "throws_empty") {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No individual throws were detected in this session. Use Section 1 above to export the full session Raw or Processed CSV.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            else -> {
                items(detectedThrows, key = { "${selectedMeta.id}_throw_${it.throwIndex}" }) { detected ->
                    IndividualThrowExportCard(
                        meta = selectedMeta,
                        detectedThrow = detected,
                        isExporting = isExporting,
                        onDownloadRaw = { onExportThrowRawToDownloads(selectedMeta.id, detected.throwIndex) },
                        onShareRaw = { onShareThrowRawCsv(selectedMeta.id, detected.throwIndex) },
                        onDownloadProcessed = { onExportThrowProcessedToDownloads(selectedMeta.id, detected.throwIndex) },
                        onShareProcessed = { onShareThrowProcessedCsv(selectedMeta.id, detected.throwIndex) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IndividualThrowExportCard(
    meta: SavedFlightMeta,
    detectedThrow: DetectedThrow,
    isExporting: Boolean,
    onDownloadRaw: () -> Unit,
    onShareRaw: () -> Unit,
    onDownloadProcessed: () -> Unit,
    onShareProcessed: () -> Unit,
) {
    val rawThrowFile = CsvFormatter.defaultRawFileName(meta, throwNumber = detectedThrow.throwNumber)
    val processedThrowFile = AnalysisCsvFormatter.defaultProcessedFileName(meta, throwNumber = detectedThrow.throwNumber)

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Throw #${detectedThrow.throwNumber}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "%.2f s -> %.2f s",
                        detectedThrow.windUpStartTimeSec,
                        detectedThrow.landingTimeSec,
                    ),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = String.format(
                    Locale.US,
                    "Avg Speed %.1f m/s  •  Mag %.0f RPM  •  Gyro %.0f RPM  •  Score %d/100",
                    detectedThrow.avgFlightSpeedMps,
                    detectedThrow.avgMagRpm,
                    detectedThrow.avgGyroRpm,
                    detectedThrow.quality.overallScore,
                ),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "Raw: $rawThrowFile\nProcessed: $processedThrowFile",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDownloadRaw,
                    enabled = !isExporting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Raw CSV", style = MaterialTheme.typography.labelMedium)
                }
                IconButton(
                    onClick = onShareRaw,
                    enabled = !isExporting,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "Share Throw #${detectedThrow.throwNumber} Raw CSV",
                    )
                }
                Button(
                    onClick = onDownloadProcessed,
                    enabled = !isExporting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Processed CSV", style = MaterialTheme.typography.labelMedium)
                }
                IconButton(
                    onClick = onShareProcessed,
                    enabled = !isExporting,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "Share Throw #${detectedThrow.throwNumber} Processed CSV",
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportFeedbackBanner(
    result: CsvExportResult?,
    error: String?,
    onDismiss: () -> Unit,
) {
    val isError = error != null
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
            contentColor = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isError) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (isError) {
                    Text(
                        text = "Export Failed",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (result != null) {
                    Text(
                        text = "Exported to ${result.destinationLabel}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = result.fileName,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    result.uriString?.let { uri ->
                        Text(
                            text = "URI: $uri",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Dismiss",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
