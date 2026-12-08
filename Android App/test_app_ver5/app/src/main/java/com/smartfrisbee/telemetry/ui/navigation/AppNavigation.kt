package com.smartfrisbee.telemetry.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.ui.MainViewModel
import com.smartfrisbee.telemetry.ui.screens.ExportScreen
import com.smartfrisbee.telemetry.ui.screens.FlightDetailScreen
import com.smartfrisbee.telemetry.ui.screens.FlightsScreen
import com.smartfrisbee.telemetry.ui.screens.HomeScreen
import com.smartfrisbee.telemetry.ui.screens.rememberBlePermissionRequester
import java.net.URLEncoder

object AppRoutes {
    const val HOME = "home"
    const val FLIGHTS = "flights"
    const val EXPORT = "export"
    const val FLIGHT_DETAIL = "flight/{id}"

    fun flightDetail(id: String): String {
        require(id.isNotBlank()) { "Flight id must not be blank" }
        val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        return "flight/$encoded"
    }
}

enum class BottomNavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME(AppRoutes.HOME, "Home", Icons.Rounded.BluetoothConnected),
    FLIGHTS(AppRoutes.FLIGHTS, "Flights", Icons.AutoMirrored.Rounded.List),
    EXPORT(AppRoutes.EXPORT, "Export", Icons.Rounded.Share),
}

private val TopLevelRoutes = setOf(
    AppRoutes.HOME,
    AppRoutes.FLIGHTS,
    AppRoutes.EXPORT,
)

@Composable
fun SmartFrisbeeApp(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
    onRequestPermissions: (() -> Unit)? = null,
) {
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val currentRoute = currentDestination?.route
    val showBottomBar = currentRoute in TopLevelRoutes

    val context = LocalContext.current
    val permissionRequester = rememberBlePermissionRequester { granted ->
        viewModel.refreshPermissions(
            granted = granted,
            missingPermissions = BlePermissionHelper.missingPermissions(context),
        )
    }

    LaunchedEffect(permissionRequester.permissionsGranted) {
        viewModel.refreshPermissions(
            granted = permissionRequester.permissionsGranted,
            missingPermissions = BlePermissionHelper.missingPermissions(context),
        )
    }

    val requestPermissionsAction = onRequestPermissions ?: permissionRequester.requestPermissions

    LaunchedEffect(uiState.newlySavedFlight?.id) {
        val saved = uiState.newlySavedFlight ?: return@LaunchedEffect
        viewModel.consumeNewlySavedFlight()
        if (saved.id.isNotBlank()) {
            viewModel.clearFlightActionFeedback()
            viewModel.clearExportStatusMessage()
            navController.navigate(AppRoutes.flightDetail(saved.id)) {
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    BottomNavTab.entries.forEach { tab ->
                        val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                )
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppRoutes.HOME,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            composable(AppRoutes.HOME) {
                HomeScreen(
                    transferState = uiState.transferState,
                    magCalState = uiState.magCalState,
                    discoveredDevices = uiState.discoveredDevices,
                    hasBlePermissions = uiState.permissionsGranted,
                    onRequestBlePermissions = requestPermissionsAction,
                    onStartScan = viewModel::startScan,
                    onStopScan = viewModel::stopScan,
                    onConnectDevice = viewModel::connectToDevice,
                    onDisconnect = viewModel::disconnect,
                    onSetAutoReconnect = viewModel::setAutoReconnect,
                    onSyncNow = viewModel::syncNow,
                    onPauseTransfer = viewModel::pauseTransfer,
                    onForceTransfer = viewModel::forceTransfer,
                    onClearPsram = viewModel::clearPsram,
                    onSetAutoSync = viewModel::setAutoSync,
                    onCalibrateImu = viewModel::calibrateImu,
                    onStartMagCalibration = viewModel::startMagCalibration,
                    onStopMagCalibration = viewModel::stopMagCalibration,
                    onFinishMagCalibration = viewModel::finishAndApplyMagCalibration,
                    onResetMagCalibrationUi = viewModel::resetMagCalibrationUiState,
                    onDismissError = viewModel::clearTransferError,
                    onDismissStatusMessage = viewModel::clearTransferStatusMessage,
                    staticThresholdMs = uiState.staticThresholdMs,
                    onViewLastSavedFlight = { id ->
                        if (id.isNotBlank()) {
                            viewModel.clearFlightActionFeedback()
                            viewModel.clearExportStatusMessage()
                            navController.navigate(AppRoutes.flightDetail(id)) {
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }

            composable(AppRoutes.FLIGHTS) {
                FlightsScreen(
                    flights = uiState.flights,
                    onFlightClick = { id ->
                        if (id.isNotBlank()) {
                            viewModel.clearFlightActionFeedback()
                            viewModel.clearExportStatusMessage()
                            navController.navigate(AppRoutes.flightDetail(id)) {
                                launchSingleTop = true
                            }
                        }
                    },
                    onShareCsvClick = { id -> viewModel.shareRawCsvById(id) },
                    onDeleteFlight = viewModel::deleteFlight,
                    exportingFlightId = uiState.exportingFlightId,
                    feedbackMessage = uiState.flightActionMessage
                        ?: if (!uiState.isExportError) uiState.exportStatusMessage else null,
                    errorMessage = uiState.flightActionError ?: uiState.exportError,
                    onDismissFeedback = {
                        viewModel.clearFlightActionFeedback()
                        viewModel.clearExportStatusMessage()
                    },
                )
            }

            composable(AppRoutes.EXPORT) {
                ExportScreen(
                    flights = uiState.flights,
                    selectedFlightId = uiState.exportSelectedFlightId,
                    selectedAnalysis = uiState.exportSelectedAnalysis,
                    isSelectedAnalysisLoading = uiState.isExportFlightLoading,
                    selectedAnalysisError = uiState.exportFlightError,
                    onSelectFlight = viewModel::selectExportFlight,
                    onExportFullRawToDownloads = { id -> viewModel.exportRawToDownloadsById(id, throwIndex = null) },
                    onShareFullRawCsv = { id -> viewModel.shareRawCsvById(id, throwIndex = null) },
                    onExportFullProcessedToDownloads = { id -> viewModel.exportProcessedToDownloadsById(id, throwIndex = null) },
                    onShareFullProcessedCsv = { id -> viewModel.shareProcessedCsvById(id, throwIndex = null) },
                    onExportThrowRawToDownloads = { id, throwIdx -> viewModel.exportRawToDownloadsById(id, throwIndex = throwIdx) },
                    onShareThrowRawCsv = { id, throwIdx -> viewModel.shareRawCsvById(id, throwIndex = throwIdx) },
                    onExportThrowProcessedToDownloads = { id, throwIdx -> viewModel.exportProcessedToDownloadsById(id, throwIndex = throwIdx) },
                    onShareThrowProcessedCsv = { id, throwIdx -> viewModel.shareProcessedCsvById(id, throwIndex = throwIdx) },
                    isExporting = uiState.isExporting,
                    lastExportResult = uiState.lastExportResult,
                    exportError = uiState.exportError,
                    onDismissFeedback = viewModel::clearExportStatusMessage,
                )
            }

            composable(
                route = AppRoutes.FLIGHT_DETAIL,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { backStackEntry ->
                val flightId = backStackEntry.arguments?.getString("id").orEmpty()
                val matchingFlight = uiState.selectedFlight?.takeIf { it.meta.id == flightId }
                val awaitingInitialLoad = flightId.isNotBlank() &&
                    matchingFlight == null &&
                    uiState.selectedFlightError == null
                val navigateBackFromDetail: () -> Unit = {
                    viewModel.clearSelectedFlight()
                    if (!navController.popBackStack()) {
                        navController.navigate(AppRoutes.FLIGHTS) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
                BackHandler(onBack = navigateBackFromDetail)
                LaunchedEffect(flightId) {
                    if (flightId.isNotBlank()) {
                        viewModel.selectFlight(flightId)
                    }
                }
                FlightDetailScreen(
                    flight = matchingFlight,
                    isLoading = uiState.isSelectedFlightLoading || awaitingInitialLoad,
                    errorMessage = uiState.selectedFlightError,
                    isExporting = uiState.isExporting,
                    exportMessage = uiState.exportStatusMessage,
                    onBack = navigateBackFromDetail,
                    onShareRawCsv = { flight, throwIdx -> viewModel.shareRawCsv(flight, throwIdx) },
                    onExportRawDownloads = { flight, throwIdx -> viewModel.exportRawToDownloads(flight, throwIdx) },
                    onShareProcessedCsv = { flight, throwIdx -> viewModel.shareProcessedCsv(flight, throwIdx) },
                    onExportProcessedDownloads = { flight, throwIdx -> viewModel.exportProcessedToDownloads(flight, throwIdx) },
                    onRetry = {
                        if (flightId.isNotBlank()) {
                            viewModel.selectFlight(flightId)
                        }
                    },
                    onDismissExportMessage = viewModel::clearExportStatusMessage,
                    sessionAnalysis = uiState.selectedFlightAnalysis,
                    selectedThrowIndex = uiState.selectedThrowIndex,
                    onSelectThrow = viewModel::selectThrow,
                )
            }
        }
    }
}
