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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle

@Composable
fun FlightsScreen(
    flights: List<SavedFlightMeta>,
    onFlightClick: (flightRecordId: String) -> Unit,
    onShareCsvClick: (flightRecordId: String) -> Unit,
    onDeleteFlight: (flightRecordId: String) -> Unit,
    modifier: Modifier = Modifier,
    exportingFlightId: String? = null,
    feedbackMessage: String? = null,
    errorMessage: String? = null,
    onDismissFeedback: () -> Unit = {},
) {
    var pendingDelete by remember { mutableStateOf<SavedFlightMeta?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(visible = errorMessage != null || feedbackMessage != null) {
            val isError = errorMessage != null
            val text = errorMessage ?: feedbackMessage.orEmpty()
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissFeedback) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        if (flights.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FlightTakeoff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(56.dp),
                    )
                    Text(
                        text = "No Saved Flights Yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Connect to your Smart Frisbee on the Home tab and let it settle after a throw to sync recorded raw telemetry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "saved_flights_header") {
                    Text(
                        text = "Saved Flights (${flights.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(flights, key = { it.id }) { meta ->
                    FlightHistoryCard(
                        meta = meta,
                        isExportingThisFlight = exportingFlightId == meta.id,
                        isAnyExportInFlight = exportingFlightId != null,
                        onOpen = { onFlightClick(meta.id) },
                        onShareCsv = { onShareCsvClick(meta.id) },
                        onRequestDelete = { pendingDelete = meta },
                    )
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = {
                Text("Delete Flight ${HomeFormatters.formatFlightNumber(target.flightId)}?")
            },
            text = {
                Text(
                    "This permanently removes ${HomeFormatters.formatSampleCount(target.sampleCount)} saved samples recorded on ${HomeFormatters.formatSavedTimestamp(target.savedAtEpochMs)}.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteFlight(target.id)
                    },
                ) {
                    Text(
                        text = "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun FlightHistoryCard(
    meta: SavedFlightMeta,
    isExportingThisFlight: Boolean,
    isAnyExportInFlight: Boolean,
    onOpen: () -> Unit,
    onShareCsv: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    ElevatedCard(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
    ) {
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Flight ${HomeFormatters.formatFlightNumber(meta.flightId)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = HomeFormatters.formatSavedTimestamp(meta.savedAtEpochMs),
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalButton(
                        onClick = onShareCsv,
                        enabled = !isAnyExportInFlight,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        if (isExportingThisFlight) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("CSV", style = MaterialTheme.typography.labelMedium)
                    }

                    IconButton(onClick = onRequestDelete) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Delete flight",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Text(
                text = HomeFormatters.formatSavedFlightMetaLine(meta),
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
            )

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = HomeFormatters.formatThrowCount(meta.throwCount),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Avg Speed: ${HomeFormatters.formatAvgFlightSpeed(meta.summary.avgFlightSpeedMps)}  •  Peak: ${
                            HomeFormatters.formatPeakSpeed(
                                meta.summary.peakSpeedMps,
                                meta.summary.peakSpeedKmh,
                            )
                        }",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                    )
                    Text(
                        text = "Mag: ${HomeFormatters.formatRpm(meta.summary.peakMagRpm)} peak / ${
                            HomeFormatters.formatRpm(meta.summary.avgMagRpm)
                        } avg  •  Gyro: ${HomeFormatters.formatRpm(meta.summary.peakGyroRpm)}",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open flight details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
