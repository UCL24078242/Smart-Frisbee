package com.smartfrisbee.telemetry.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.ui.charts.PreReleasePathCard
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartCard
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle
import java.util.Locale
import kotlin.math.abs

object FlightDetailFormatter {

    fun formatTopBarTitle(flightId: Int, durationSec: Double): String {
        val paddedId = flightId.coerceAtLeast(0).toString().padStart(2, '0')
        val safeDur = if (durationSec.isFinite() && durationSec >= 0.0) durationSec else 0.0
        return String.format(Locale.US, "Flight #%s (%.1f s)", paddedId, safeDur)
    }

    fun formatPeakSpeed(peakSpeedMps: Double, peakSpeedKmh: Double): String {
        val safeMps = if (peakSpeedMps.isFinite() && peakSpeedMps >= 0.0) peakSpeedMps else 0.0
        val safeKmh = if (peakSpeedKmh.isFinite() && peakSpeedKmh >= 0.0) peakSpeedKmh else 0.0
        return String.format(Locale.US, "%.1f m/s (%.1f km/h)", safeMps, safeKmh)
    }

    fun formatAvgSpeed(avgSpeedMps: Double): String {
        val safeMps = if (avgSpeedMps.isFinite() && avgSpeedMps >= 0.0) avgSpeedMps else 0.0
        return String.format(Locale.US, "%.1f m/s (%.1f km/h)", safeMps, safeMps * 3.6)
    }

    fun formatRpm(rpm: Double): String {
        val safeRpm = if (rpm.isFinite()) abs(rpm) else 0.0
        return String.format(Locale.US, "%,.0f RPM", safeRpm)
    }

    fun formatPeakAndAvgRpm(peakRpm: Double, avgRpm: Double): String =
        "${formatRpm(peakRpm)} peak  •  ${formatRpm(avgRpm)} avg"

    fun formatPeakSpin(peakSpinRpm: Double, peakSpinDps: Double): String {
        val safeRpm = if (peakSpinRpm.isFinite()) abs(peakSpinRpm) else 0.0
        val safeDps = if (peakSpinDps.isFinite()) abs(peakSpinDps) else 0.0
        return String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)
    }

    fun formatMaxRollPitch(maxAbsRollDeg: Double, maxAbsPitchDeg: Double): String {
        val safeRoll = if (maxAbsRollDeg.isFinite()) abs(maxAbsRollDeg) else 0.0
        val safePitch = if (maxAbsPitchDeg.isFinite()) abs(maxAbsPitchDeg) else 0.0
        return String.format(Locale.US, "±%.1f° / ±%.1f°", safeRoll, safePitch)
    }

    fun formatSampleMeta(sampleCount: Int, sampleRateHz: Int): String {
        val countStr = String.format(Locale.US, "%,d", sampleCount.coerceAtLeast(0))
        return if (sampleRateHz > 0) "$countStr samples @ $sampleRateHz Hz" else "$countStr samples"
    }

    fun formatDurationAndSamples(durationSec: Double, sampleCount: Int, sampleRateHz: Int): String {
        val safeDur = if (durationSec.isFinite() && durationSec >= 0.0) durationSec else 0.0
        return String.format(Locale.US, "%.1f s", safeDur) + "  •  " + formatSampleMeta(sampleCount, sampleRateHz)
    }

    fun formatScrubTimestamp(tSec: Double): String {
        val safe = if (tSec.isFinite()) tSec else 0.0
        return String.format(Locale.US, "%.2f s", safe)
    }

    fun formatSeriesValue(value: Double, unit: String): String {
        if (!value.isFinite()) return "—"
        return if (unit == "deg/s" || unit == "RPM") {
            String.format(Locale.US, "%,.0f %s", value, unit)
        } else {
            String.format(Locale.US, "%.2f %s", value, unit)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FlightDetailScreen(
    flight: SavedFlight?,
    isLoading: Boolean,
    errorMessage: String?,
    isExporting: Boolean,
    exportMessage: String?,
    onBack: () -> Unit,
    onShareRawCsv: (SavedFlight, Int?) -> Unit,
    onExportRawDownloads: (SavedFlight, Int?) -> Unit,
    onShareProcessedCsv: (SavedFlight, Int?) -> Unit,
    onExportProcessedDownloads: (SavedFlight, Int?) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onDismissExportMessage: () -> Unit = {},
    sessionAnalysis: SessionAnalysisResult? = null,
    selectedThrowIndex: Int? = null,
    onSelectThrow: (Int?) -> Unit = {},
) {
    var exportMenuExpanded by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(exportMessage) {
        if (!exportMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(exportMessage)
            onDismissExportMessage()
        }
    }

    val activeThrowScopeLabel = selectedThrowIndex?.let { "Throw #${it + 1}" } ?: "Full Session"

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Flights",
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Flights")
                    }
                },
                title = {
                    val title = flight?.let {
                        FlightDetailFormatter.formatTopBarTitle(
                            flightId = it.meta.flightId,
                            durationSec = it.meta.summary.durationSec,
                        )
                    } ?: "Flight Details"
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    Box {
                        FilledTonalButton(
                            onClick = { exportMenuExpanded = true },
                            enabled = flight != null && !isExporting,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            if (isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text("CSV", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        DropdownMenu(
                            expanded = exportMenuExpanded,
                            onDismissRequest = { exportMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Download Raw CSV ($activeThrowScopeLabel)") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Download, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let { onExportRawDownloads(it, selectedThrowIndex) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Share Raw CSV ($activeThrowScopeLabel)") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Share, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let { onShareRawCsv(it, selectedThrowIndex) }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Download Processed CSV ($activeThrowScopeLabel)") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Download, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let { onExportProcessedDownloads(it, selectedThrowIndex) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Share Processed CSV ($activeThrowScopeLabel)") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Share, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let { onShareProcessedCsv(it, selectedThrowIndex) }
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Loading flight data...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            errorMessage != null || flight == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = errorMessage ?: "Flight could not be loaded.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onBack) {
                                    Text("Back to Flights")
                                }
                                if (onRetry != null) {
                                    Button(onClick = onRetry) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val resolvedSession = sessionAnalysis ?: remember(flight) {
                    SessionProcessor.process(
                        samples = flight.samples,
                        sampleRateHz = flight.meta.sampleRateHz,
                    )
                }
                val selectedThrow: DetectedThrow? = selectedThrowIndex?.let { idx ->
                    resolvedSession.throws.firstOrNull { it.throwIndex == idx }
                }
                val highlightedThrow: DetectedThrow? = selectedThrow ?: resolvedSession.primaryThrowOrNull()
                val visibleSamples = if (selectedThrow != null) {
                    resolvedSession.processedSamplesForThrow(selectedThrow.throwIndex)
                } else {
                    resolvedSession.processedSamples
                }
                val visibleThrows = if (selectedThrow != null) {
                    listOf(selectedThrow)
                } else {
                    resolvedSession.throws
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Throw Selector Card
                    ThrowSelectorCard(
                        throws = resolvedSession.throws,
                        selectedThrowIndex = selectedThrow?.throwIndex,
                        onSelectThrow = onSelectThrow,
                    )

                    // Summary Metrics Card (Full Session or Selected Throw)
                    SessionOrThrowSummaryCard(
                        flight = flight,
                        session = resolvedSession,
                        selectedThrow = selectedThrow,
                    )

                    // Throw Quality & Metrics + Wind-Up Spatial Path Card
                    if (highlightedThrow != null) {
                        ThrowAnalysisCard(detectedThrow = highlightedThrow)
                        PreReleasePathCard(detectedThrow = highlightedThrow)
                    } else {
                        NoThrowsDetectedCard()
                    }

                    // 3 Framework Visualizations
                    key(flight.meta.id, selectedThrow?.throwIndex) {
                        TelemetryChartCard(
                            tab = TelemetryPlotTab.ACCELERATION,
                            samples = visibleSamples,
                            throws = visibleThrows,
                        )
                        TelemetryChartCard(
                            tab = TelemetryPlotTab.RPM,
                            samples = visibleSamples,
                            throws = visibleThrows,
                        )
                        TelemetryChartCard(
                            tab = TelemetryPlotTab.ANGLE,
                            samples = visibleSamples,
                            throws = visibleThrows,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThrowSelectorCard(
    throws: List<DetectedThrow>,
    selectedThrowIndex: Int?,
    onSelectThrow: (Int?) -> Unit,
) {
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
                    text = "Throw View",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (throws.size == 1) "1 throw detected" else "${throws.size} throws detected",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedThrowIndex == null,
                    onClick = { onSelectThrow(null) },
                    label = { Text("Full Session") },
                )
                throws.forEach { detected ->
                    FilterChip(
                        selected = selectedThrowIndex == detected.throwIndex,
                        onClick = { onSelectThrow(detected.throwIndex) },
                        label = {
                            Text("Throw #${detected.throwNumber}")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionOrThrowSummaryCard(
    flight: SavedFlight,
    session: SessionAnalysisResult,
    selectedThrow: DetectedThrow?,
) {
    val summary = flight.meta.summary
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
                    text = if (selectedThrow != null) {
                        "Throw #${selectedThrow.throwNumber} Summary"
                    } else {
                        "Flight #${flight.meta.flightId.coerceAtLeast(0).toString().padStart(2, '0')} Session Summary"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (selectedThrow != null) {
                        String.format(
                            Locale.US,
                            "Flight %.2f s  •  %s",
                            selectedThrow.flightDurationSec,
                            FlightDetailFormatter.formatSampleMeta(
                                session.processedSamplesForThrow(selectedThrow.throwIndex).size,
                                session.sampleRateHz,
                            ),
                        )
                    } else {
                        FlightDetailFormatter.formatDurationAndSamples(
                            durationSec = session.sessionDurationSec,
                            sampleCount = flight.meta.sampleCount,
                            sampleRateHz = flight.meta.sampleRateHz,
                        )
                    },
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            if (selectedThrow != null) {
                SummaryMetricRow(
                    label = "Avg Flight Speed:",
                    value = FlightDetailFormatter.formatAvgSpeed(selectedThrow.avgFlightSpeedMps),
                )
                SummaryMetricRow(
                    label = "Peak Flight Speed:",
                    value = FlightDetailFormatter.formatPeakSpeed(
                        peakSpeedMps = selectedThrow.peakFlightSpeedMps,
                        peakSpeedKmh = selectedThrow.peakFlightSpeedMps * 3.6,
                    ),
                )
                SummaryMetricRow(
                    label = "Mag RPM (Peak / Avg):",
                    value = FlightDetailFormatter.formatPeakAndAvgRpm(
                        peakRpm = selectedThrow.peakMagRpm,
                        avgRpm = selectedThrow.avgMagRpm,
                    ),
                )
                SummaryMetricRow(
                    label = "Gyro RPM (Peak / Avg):",
                    value = FlightDetailFormatter.formatPeakAndAvgRpm(
                        peakRpm = selectedThrow.peakGyroRpm,
                        avgRpm = selectedThrow.avgGyroRpm,
                    ),
                )
                SummaryMetricRow(
                    label = "Peak Accel:",
                    value = String.format(Locale.US, "%.1f g", selectedThrow.peakAccelG),
                )
            } else {
                SummaryMetricRow(
                    label = "Avg Flight Speed:",
                    value = FlightDetailFormatter.formatAvgSpeed(session.avgFlightSpeedMps),
                )
                SummaryMetricRow(
                    label = "Peak Speed:",
                    value = FlightDetailFormatter.formatPeakSpeed(
                        peakSpeedMps = session.peakSpeedMps,
                        peakSpeedKmh = session.peakSpeedMps * 3.6,
                    ),
                )
                SummaryMetricRow(
                    label = "Mag RPM (Peak / Avg):",
                    value = FlightDetailFormatter.formatPeakAndAvgRpm(
                        peakRpm = session.peakMagRpm,
                        avgRpm = session.avgMagRpm,
                    ),
                )
                SummaryMetricRow(
                    label = "Peak Gyro RPM:",
                    value = FlightDetailFormatter.formatRpm(session.peakGyroRpm),
                )
                SummaryMetricRow(
                    label = "Peak Accel:",
                    value = String.format(Locale.US, "%.1f g", session.peakAccelG),
                )
                SummaryMetricRow(
                    label = "Max Roll / Pitch:",
                    value = FlightDetailFormatter.formatMaxRollPitch(
                        maxAbsRollDeg = summary.maxAbsRollDeg,
                        maxAbsPitchDeg = summary.maxAbsPitchDeg,
                    ),
                )
            }
        }
    }
}

@Composable
private fun NoThrowsDetectedCard() {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Throw Segmentation",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "No distinct release and catch peaks were detected in this recording. Full-session telemetry graphs are shown below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SummaryMetricRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
            fontWeight = FontWeight.SemiBold,
        )
    }
}
