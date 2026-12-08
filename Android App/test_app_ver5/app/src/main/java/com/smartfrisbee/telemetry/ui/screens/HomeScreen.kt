package com.smartfrisbee.telemetry.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.smartfrisbee.telemetry.R
import com.smartfrisbee.telemetry.ble.BlePermissionHelper
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.transfer.MagCalUiState
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.transfer.TransferUiState
import com.smartfrisbee.telemetry.ui.DiscBadgeInfo
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters
import com.smartfrisbee.telemetry.ui.theme.SmartFrisbeeTheme
import com.smartfrisbee.telemetry.ui.theme.TabularNumeralStyle

data class BlePermissionRequesterState(
    val permissionsGranted: Boolean,
    val requestPermissions: () -> Unit,
)

@Composable
fun rememberBlePermissionRequester(
    onPermissionsChanged: (Boolean) -> Unit = {},
): BlePermissionRequesterState {
    val context = LocalContext.current
    val required = remember { BlePermissionHelper.requiredPermissions() }
    var granted by remember {
        mutableStateOf(BlePermissionHelper.hasRequiredPermissions(context))
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val nowGranted = BlePermissionHelper.hasRequiredPermissions(context)
        granted = nowGranted
        onPermissionsChanged(nowGranted)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val nowGranted = BlePermissionHelper.hasRequiredPermissions(context)
        if (nowGranted != granted) {
            granted = nowGranted
            onPermissionsChanged(nowGranted)
        }
    }

    return remember(granted, required, launcher) {
        BlePermissionRequesterState(
            permissionsGranted = granted,
            requestPermissions = { launcher.launch(required.toTypedArray()) },
        )
    }
}

@Composable
fun HomeScreen(
    transferState: TransferUiState,
    discoveredDevices: List<DiscoveredBleDevice>,
    hasBlePermissions: Boolean,
    onRequestBlePermissions: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectDevice: (address: String) -> Unit,
    onDisconnect: () -> Unit,
    onSetAutoReconnect: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onPauseTransfer: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
    onDismissError: () -> Unit,
    onDismissStatusMessage: () -> Unit,
    modifier: Modifier = Modifier,
    onForceTransfer: () -> Unit = {},
    onClearPsram: () -> Unit = {},
    magCalState: MagCalUiState = MagCalUiState(),
    onCalibrateImu: () -> Unit = {},
    onStartMagCalibration: () -> Unit = {},
    onStopMagCalibration: () -> Unit = {},
    onFinishMagCalibration: () -> Unit = {},
    onResetMagCalibrationUi: () -> Unit = {},
    staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    onViewLastSavedFlight: ((String) -> Unit)? = null,
) {
    var showDeviceSelector by remember { mutableStateOf(false) }
    var showImuCalPrompt by remember { mutableStateOf(false) }
    var showMagCalSheet by remember { mutableStateOf(false) }
    var showClearPsramConfirm by remember { mutableStateOf(false) }
    val isCalibrationControlAllowed = transferState.connectionState.isConnected &&
        (transferState.currentStatus?.state?.isStaticControlAllowed == true)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Header: App title + [BLE: ●] Status Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            BleStatusPill(
                connectionState = transferState.connectionState,
                rssi = transferState.rssi,
                onClick = {
                    if (!hasBlePermissions) {
                        onRequestBlePermissions()
                    } else if (!transferState.connectionState.isConnected) {
                        if (transferState.connectionState is BleConnectionState.Disconnected) {
                            onStartScan()
                        }
                        showDeviceSelector = true
                    }
                },
            )
        }

        // 2. Runtime BLE Permission Banner
        AnimatedVisibility(visible = !hasBlePermissions) {
            BlePermissionBanner(onGrantPermissions = onRequestBlePermissions)
        }

        // 3. Inline Dismissible Error / Status Banners
        AnimatedVisibility(visible = transferState.lastError != null) {
            transferState.lastError?.let { errorMsg ->
                InlineFeedbackBanner(
                    message = errorMsg,
                    isError = true,
                    onDismiss = onDismissError,
                )
            }
        }

        AnimatedVisibility(visible = transferState.statusMessage != null) {
            transferState.statusMessage?.let { infoMsg ->
                InlineFeedbackBanner(
                    message = infoMsg,
                    isError = false,
                    onDismiss = onDismissStatusMessage,
                )
            }
        }

        // 4. Device Info Banner & Connection Controls
        DeviceInfoAndConnectionCard(
            transferState = transferState,
            discoveredCount = discoveredDevices.size,
            hasBlePermissions = hasBlePermissions,
            onRequestBlePermissions = onRequestBlePermissions,
            onScanClick = {
                onStartScan()
                showDeviceSelector = true
            },
            onStopScanClick = onStopScan,
            onOpenDevicesClick = { showDeviceSelector = true },
            onDisconnectClick = onDisconnect,
            onSetAutoReconnect = onSetAutoReconnect,
        )

        // 5. Disc Status & Sync Card
        DiscStatusAndSyncCard(
            transferState = transferState,
            staticThresholdMs = staticThresholdMs,
            onSyncNow = onSyncNow,
            onPauseTransfer = onPauseTransfer,
            onForceTransfer = onForceTransfer,
            onClearPsram = { showClearPsramConfirm = true },
            onSetAutoSync = onSetAutoSync,
            onViewLastSavedFlight = onViewLastSavedFlight,
        )

        // 6. Sensor Calibration Card (IMU & Magnetometer)
        SensorCalibrationCard(
            isConnected = transferState.connectionState.isConnected,
            status = transferState.currentStatus,
            isCalibrationControlAllowed = isCalibrationControlAllowed,
            onCalibrateImuClick = { showImuCalPrompt = true },
            onCalibrateMagClick = {
                onStartMagCalibration()
                showMagCalSheet = true
            },
        )
    }

    if (showClearPsramConfirm) {
        AlertDialog(
            onDismissRequest = { showClearPsramConfirm = false },
            title = { Text("Clear ESP32 PSRAM?") },
            text = {
                Text(
                    "All unsynced telemetry samples in the ESP32 PSRAM buffer (and any local partial transfer buffer) will be permanently discarded and the disc reset to IDLE.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearPsramConfirm = false
                        onClearPsram()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Clear PSRAM")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearPsramConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showImuCalPrompt) {
        AlertDialog(
            onDismissRequest = { showImuCalPrompt = false },
            title = { Text("Calibrate IMU") },
            text = {
                Text(
                    "Place the Smart Frisbee flat on a level surface and keep it completely still (~1.5 s) while gyroscope biases are sampled and saved.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showImuCalPrompt = false
                        onCalibrateImu()
                    },
                ) {
                    Text("Start Calibration")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImuCalPrompt = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showMagCalSheet || magCalState.isActive || magCalState.isSaving || magCalState.isCompleted) {
        MagCalibrationSheet(
            magCalState = magCalState,
            onApplyNow = onFinishMagCalibration,
            onCancel = {
                showMagCalSheet = false
                onStopMagCalibration()
            },
            onDone = {
                showMagCalSheet = false
                onResetMagCalibrationUi()
            },
        )
    }

    if (showDeviceSelector) {
        DeviceSelectorDialog(
            connectionState = transferState.connectionState,
            devices = discoveredDevices,
            onSelectDevice = { address ->
                showDeviceSelector = false
                onConnectDevice(address)
            },
            onRescan = {
                if (hasBlePermissions) {
                    onStartScan()
                } else {
                    onRequestBlePermissions()
                }
            },
            onStopScan = onStopScan,
            onDismiss = { showDeviceSelector = false },
        )
    }
}

@Composable
private fun BleStatusPill(
    connectionState: BleConnectionState,
    rssi: Int?,
    onClick: () -> Unit,
) {
    val dotColor = when (connectionState) {
        is BleConnectionState.Connected -> Color(0xFF16A34A)
        is BleConnectionState.Connecting -> Color(0xFFD97706)
        BleConnectionState.Scanning -> Color(0xFF2563EB)
        BleConnectionState.Disconnected -> Color(0xFF6B7280)
    }
    val containerColor = dotColor.copy(alpha = 0.14f)
    val icon = when (connectionState) {
        is BleConnectionState.Connected -> Icons.Filled.BluetoothConnected
        is BleConnectionState.Connecting -> Icons.Filled.Bluetooth
        BleConnectionState.Scanning -> Icons.AutoMirrored.Filled.BluetoothSearching
        BleConnectionState.Disconnected -> Icons.Filled.BluetoothDisabled
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = dotColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = HomeFormatters.formatBlePillText(connectionState, rssi),
                style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun BlePermissionBanner(
    onGrantPermissions: () -> Unit,
) {
    val rationaleRes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        R.string.ble_permission_rationale
    } else {
        R.string.location_permission_rationale
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(imageVector = Icons.Filled.BluetoothDisabled, contentDescription = null)
                Text(
                    text = "BLE Permissions Required",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(rationaleRes),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onGrantPermissions) {
                Text("Grant Permissions")
            }
        }
    }
}

@Composable
private fun InlineFeedbackBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit,
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isError) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceInfoAndConnectionCard(
    transferState: TransferUiState,
    discoveredCount: Int,
    hasBlePermissions: Boolean,
    onRequestBlePermissions: () -> Unit,
    onScanClick: () -> Unit,
    onStopScanClick: () -> Unit,
    onOpenDevicesClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onSetAutoReconnect: (Boolean) -> Unit,
) {
    val status = transferState.currentStatus
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = HomeFormatters.formatDeviceBannerLine(
                    connectionState = transferState.connectionState,
                    rssi = transferState.rssi,
                ),
                style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = HomeFormatters.formatCapabilitiesBannerLine(
                    mtu = transferState.mtu,
                    status = status,
                ),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = HomeFormatters.formatCalibrationStatusLine(status),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (status?.flags?.psramFull == true) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "PSRAM Full",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Auto-Reconnect",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = transferState.autoReconnectEnabled,
                        onCheckedChange = onSetAutoReconnect,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (transferState.connectionState) {
                        is BleConnectionState.Disconnected -> {
                            if (discoveredCount > 0) {
                                OutlinedButton(onClick = onOpenDevicesClick) {
                                    Text("Devices ($discoveredCount)")
                                }
                            }
                            Button(
                                onClick = {
                                    if (hasBlePermissions) onScanClick() else onRequestBlePermissions()
                                },
                            ) {
                                Text("Scan")
                            }
                        }

                        is BleConnectionState.Scanning -> {
                            OutlinedButton(onClick = onStopScanClick) {
                                Text("Stop")
                            }
                            Button(onClick = onOpenDevicesClick) {
                                Text("Select ($discoveredCount)")
                            }
                        }

                        is BleConnectionState.Connecting,
                        is BleConnectionState.Connected -> {
                            OutlinedButton(onClick = onDisconnectClick) {
                                Text("Disconnect")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscStatusAndSyncCard(
    transferState: TransferUiState,
    staticThresholdMs: Int,
    onSyncNow: () -> Unit,
    onPauseTransfer: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
    onViewLastSavedFlight: ((String) -> Unit)?,
    onForceTransfer: () -> Unit = {},
    onClearPsram: () -> Unit = {},
) {
    val status = transferState.currentStatus
    val badge = HomeFormatters.resolveDiscBadge(
        isConnected = transferState.connectionState.isConnected,
        status = status,
    )
    val badgeColors = SmartFrisbeeTheme.telemetryColors.badgeFor(
        isConnected = transferState.connectionState.isConnected,
        state = status?.state,
    )

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiscStateBadge(
                badge = badge,
                containerColor = badgeColors.container,
                contentColor = badgeColors.content,
                accentColor = badgeColors.accent,
            )

            when (status?.state) {
                DiscState.STATIC_WAIT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { transferState.staticWaitProgressFraction },
                            color = badgeColors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "Static settle: ${
                                HomeFormatters.formatStaticWaitDetail(
                                    staticMs = status.staticMs,
                                    fraction = transferState.staticWaitProgressFraction,
                                    thresholdMs = staticThresholdMs,
                                )
                            }",
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DiscState.TRANSFER_READY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { 1f },
                            color = badgeColors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "100% Static",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColors.accent,
                        )
                    }
                }

                DiscState.TRANSFERRING -> {
                    val progress = transferState.transferProgress
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                color = badgeColors.accent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                            Text(
                                text = HomeFormatters.formatTransferProgressLine(progress),
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(
                                color = badgeColors.accent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                            Text(
                                text = "Transferring flight samples...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                DiscState.IN_FLIGHT -> {
                    Text(
                        text = "Throw detected — actively logging to PSRAM. Transfer unlocks after landing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = badgeColors.accent,
                    )
                }

                DiscState.CALIBRATING_IMU -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            color = badgeColors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "Calibrating IMU — keep the disc flat and still (~1.5 s)...",
                            style = MaterialTheme.typography.bodySmall,
                            color = badgeColors.accent,
                        )
                    }
                }

                DiscState.CALIBRATING_MAG -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            color = badgeColors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "Streaming live magnetometer samples for Figure-8 calibration...",
                            style = MaterialTheme.typography.bodySmall,
                            color = badgeColors.accent,
                        )
                    }
                }

                else -> Unit
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Buffered Flight: ${
                        status?.let { HomeFormatters.formatFlightNumber(it.flightId) } ?: "--"
                    }",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Samples: ${
                        status?.let {
                            HomeFormatters.formatSamplesWithRate(it.sampleCount, it.sampleRateHz)
                        } ?: "0  (-- s @ -- Hz)"
                    }",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                )
                Text(
                    text = "Payload: ${
                        status?.let { HomeFormatters.formatPayloadDecimalKb(it.sampleCount) } ?: "0.0 KB"
                    }",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (transferState.partialBufferedCount > 0) {
                    Text(
                        text = "Partial local buffer: ${
                            HomeFormatters.formatSampleCount(transferState.partialBufferedCount)
                        } samples ready to resume",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onSyncNow,
                        enabled = transferState.isManualSyncAllowed,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync Flight Now")
                    }

                    if (status?.state == DiscState.TRANSFERRING || transferState.transferProgress != null) {
                        OutlinedButton(onClick = onPauseTransfer) {
                            Icon(
                                imageVector = Icons.Filled.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pause")
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Auto-Sync: ${if (transferState.autoSyncEnabled) "ON" else "OFF"}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Switch(
                        checked = transferState.autoSyncEnabled,
                        onCheckedChange = onSetAutoSync,
                    )
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Buffer Override",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onForceTransfer,
                        enabled = transferState.isForceTransferAllowed,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Force Transfer", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onClearPsram,
                        enabled = transferState.isClearPsramAllowed,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear PSRAM", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            val lastSaved = transferState.lastSavedFlightMeta
            if (lastSaved != null && onViewLastSavedFlight != null) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Last synced: Flight ${HomeFormatters.formatFlightNumber(lastSaved.flightId)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { onViewLastSavedFlight(lastSaved.id) }) {
                        Text("View Flight")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscStateBadge(
    badge: DiscBadgeInfo,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color,
) {
    val dotAlpha = if (badge.shouldPulse) {
        val transition = rememberInfiniteTransition(label = "inFlightPulse")
        val animated by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "inFlightDotAlpha",
        )
        animated
    } else {
        1.0f
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Text(
                text = "DISC STATE:  ${badge.stateLabel}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = contentColor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SensorCalibrationCard(
    isConnected: Boolean,
    status: DiscStatus?,
    isCalibrationControlAllowed: Boolean,
    onCalibrateImuClick: () -> Unit,
    onCalibrateMagClick: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Sensor Calibration",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CalibrationStatusBadge(
                    label = "IMU",
                    isConnected = isConnected,
                    isCalibrated = status?.flags?.imuCalibrated,
                )
                CalibrationStatusBadge(
                    label = "Magnetometer",
                    isConnected = isConnected,
                    isCalibrated = status?.flags?.magCalibrated,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCalibrateImuClick,
                    enabled = isCalibrationControlAllowed,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Calibrate IMU", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onCalibrateMagClick,
                    enabled = isCalibrationControlAllowed,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Explore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Calibrate Magnetometer", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (!isCalibrationControlAllowed) {
                Text(
                    text = "Available when connected and disc is IDLE or TRANSFER_READY.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CalibrationStatusBadge(
    label: String,
    isConnected: Boolean,
    isCalibrated: Boolean?,
) {
    val (bg, fg, statusText) = when {
        !isConnected || isCalibrated == null -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "$label: --",
        )
        isCalibrated -> Triple(
            Color(0xFFDCFCE7),
            Color(0xFF166534),
            "$label: Calibrated",
        )
        else -> Triple(
            Color(0xFFFEF3C7),
            Color(0xFF92400E),
            "$label: Needed",
        )
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
    ) {
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun DeviceSelectorDialog(
    connectionState: BleConnectionState,
    devices: List<DiscoveredBleDevice>,
    onSelectDevice: (String) -> Unit,
    onRescan: () -> Unit,
    onStopScan: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isScanning = connectionState is BleConnectionState.Scanning

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Discovered Frisbees")
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
        },
        text = {
            if (devices.isEmpty()) {
                Text(
                    text = if (isScanning) {
                        "Scanning for Smart Frisbee telemetry peripherals..."
                    } else {
                        "No Smart Frisbee peripherals found yet. Tap Rescan to search."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(devices, key = { it.address }) { device ->
                        OutlinedCard(
                            onClick = { onSelectDevice(device.address) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name?.takeIf { it.isNotBlank() }
                                            ?: "SmartFrisbee Peripheral",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = device.address,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = "${device.rssi} dBm",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isScanning) {
                TextButton(onClick = onStopScan) {
                    Text("Stop Scan")
                }
            } else {
                TextButton(onClick = onRescan) {
                    Text("Rescan")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}
