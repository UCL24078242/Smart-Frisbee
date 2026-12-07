package com.smartfrisbee.telemetry.ui.screens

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.unit.sp
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.analysis.ThrowAnalyzer
import com.smartfrisbee.telemetry.analysis.ThrowerHandedness
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.ui.charts.PreReleasePathCard
import com.smartfrisbee.telemetry.ui.charts.SpinPlotUnit
import com.smartfrisbee.telemetry.ui.charts.TelemetryChartCard
import com.smartfrisbee.telemetry.ui.charts.TelemetryPlotTab
import com.smartfrisbee.telemetry.ui.theme.SmartFrisbeeTheme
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlightDetailScreen(
    flight: SavedFlight?,
    isLoading: Boolean,
    errorMessage: String?,
    isExporting: Boolean,
    exportMessage: String?,
    onBack: () -> Unit,
    onShareCsv: (SavedFlight) -> Unit,
    onExportDownloads: (SavedFlight) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onDismissExportMessage: () -> Unit = {},
    handedness: ThrowerHandedness = ThrowerHandedness.RIGHT,
    throwAnalysis: ThrowAnalysisResult? = null,
    onHandednessChange: (ThrowerHandedness) -> Unit = {},
    onShareAnalysisCsv: ((SavedFlight) -> Unit)? = null,
    onExportAnalysisDownloads: ((SavedFlight) -> Unit)? = null,
) {
    var selectedTab by remember { mutableStateOf(TelemetryPlotTab.ORIENTATION) }
    var spinUnit by remember { mutableStateOf(SpinPlotUnit.RPM) }
    var exportMenuExpanded by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(exportMessage) {
        if (!exportMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(exportMessage)
            onDismissExportMessage()
        }
    }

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
                                text = { Text("Share CSV (Share Sheet)") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Share, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let(onShareCsv)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Save to Downloads") },
                                leadingIcon = {
                                    Icon(imageVector = Icons.Filled.Download, contentDescription = null)
                                },
                                onClick = {
                                    exportMenuExpanded = false
                                    flight?.let(onExportDownloads)
                                },
                            )
                            if (onShareAnalysisCsv != null) {
                                DropdownMenuItem(
                                    text = { Text("Share Analysis + Path CSV") },
                                    leadingIcon = {
                                        Icon(imageVector = Icons.Filled.Share, contentDescription = null)
                                    },
                                    onClick = {
                                        exportMenuExpanded = false
                                        flight?.let(onShareAnalysisCsv)
                                    },
                                )
                            }
                            if (onExportAnalysisDownloads != null) {
                                DropdownMenuItem(
                                    text = { Text("Save Analysis + Path CSV") },
                                    leadingIcon = {
                                        Icon(imageVector = Icons.Filled.Download, contentDescription = null)
                                    },
                                    onClick = {
                                        exportMenuExpanded = false
                                        flight?.let(onExportAnalysisDownloads)
                                    },
                                )
                            }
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
                val summary = flight.meta.summary
                val resolvedAnalysis = throwAnalysis ?: remember(flight, handedness) {
                    ThrowAnalyzer.analyze(
                        samples = flight.samples,
                        sampleRateHz = flight.meta.sampleRateHz,
                        handedness = handedness,
                    )
                }
                val handoverCount = remember(flight.samples) {
                    flight.samples.count { it.isMagHandoverActive || (it.flags and 0x0040) != 0 }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThrowAnalysisCard(
                        analysis = resolvedAnalysis,
                        handedness = handedness,
                        onHandednessChange = onHandednessChange,
                    )

                    PreReleasePathCard(analysis = resolvedAnalysis)

                    // Summary Cards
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
                                    text = "Flight #${flight.meta.flightId.coerceAtLeast(0).toString().padStart(2, '0')}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = FlightDetailFormatter.formatDurationAndSamples(
                                        durationSec = summary.durationSec,
                                        sampleCount = flight.meta.sampleCount,
                                        sampleRateHz = flight.meta.sampleRateHz,
                                    ),
                                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            HorizontalDivider()

                            SummaryMetricRow(
                                label = "Peak Speed:",
                                value = FlightDetailFormatter.formatPeakSpeed(
                                    peakSpeedMps = summary.peakSpeedMps,
                                    peakSpeedKmh = summary.peakSpeedKmh,
                                ),
                            )
                            SummaryMetricRow(
                                label = "Peak Spin:",
                                value = FlightDetailFormatter.formatPeakSpin(
                                    peakSpinRpm = summary.peakSpinRpm,
                                    peakSpinDps = summary.peakSpinDps,
                                ),
                            )
                            SummaryMetricRow(
                                label = "Max Roll/Pitch:",
                                value = FlightDetailFormatter.formatMaxRollPitch(
                                    maxAbsRollDeg = summary.maxAbsRollDeg,
                                    maxAbsPitchDeg = summary.maxAbsPitchDeg,
                                ),
                            )

                            if (handoverCount > 0) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = SmartFrisbeeTheme.telemetryColors.handoverFill,
                                ) {
                                    Text(
                                        text = "Mag handover active on $handoverCount samples",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 4-Tab Plot Switcher
                    PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
                        TelemetryPlotTab.entries.forEach { tab ->
                            Tab(
                                selected = selectedTab == tab,
                                onClick = { selectedTab = tab },
                                text = {
                                    Text(
                                        text = tab.label,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }

                    // Interactive Telemetry Canvas Plot
                    key(flight.meta.id) {
                        TelemetryChartCard(
                            tab = selectedTab,
                            samples = flight.samples,
                            sampleRateHz = flight.meta.sampleRateHz,
                            spinUnit = spinUnit,
                            onSpinUnitChange = { spinUnit = it },
                        )
                    }
                }
            }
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
