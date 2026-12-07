# Handoff Report — `android_explorer_m4_2` (Milestone M4 Iteration 1: Home Screen, Flights Tab, Export Tab & Formatters)

**Handoff Type:** Hard (Read-only investigation & exact Compose implementation blueprint complete)

---

## 1. Observation

Direct inspection of the repository and specs established the following verified facts:

1. **Dependencies & Build Config** (`app/build.gradle.kts:10-79`):
   - `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, JVM target `17`.
   - `androidx.compose:compose-bom:2026.06.01`, `androidx.compose.material3:material3`, `androidx.compose.material:material-icons-extended`, `androidx.activity:activity-compose:1.13.0`, `androidx.lifecycle:lifecycle-runtime-compose:2.10.0`, `androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0`, `androidx.navigation:navigation-compose:2.9.8`.
   - `testOptions.unitTests.isReturnDefaultValues = true` with `junit:4.13.2` and `kotlinx-coroutines-test:1.11.0`.
2. **Existing String & Manifest Resources**:
   - `app/src/main/res/values/strings.xml:3-7` already defines:
     - `R.string.app_name` (`"Smart Frisbee Telemetry"`)
     - `R.string.ble_permission_rationale` (`"Bluetooth permissions are required to scan for and connect to the Smart Frisbee telemetry sensor."`)
     - `R.string.location_permission_rationale` (`"Location permission is required on Android 11 and below to scan for nearby Bluetooth Low Energy devices."`)
     - `R.string.csv_share_chooser_title` (`"Export Flight Telemetry CSV"`)
   - `app/src/main/AndroidManifest.xml:5-27` declares `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` (`maxSdkVersion="30"`), `BLUETOOTH_SCAN` (`usesPermissionFlags="neverForLocation"`), and `BLUETOOTH_CONNECT`.
3. **Existing Domain & Transfer State Contracts**:
   - `BleUuids.TELEMETRY_SAMPLE_BYTES = 32` (`model/BleUuids.kt:17`).
   - `DiscState` (`model/DiscState.kt:3-18`): `IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)` with `isStaticControlAllowed`.
   - `BleConnectionState` (`model/TelemetryModels.kt:245-271`): `Disconnected`, `Scanning`, `Connecting(deviceName, address)`, `Connected(deviceName, address)`, `label`, `isConnected`.
   - `DiscoveredBleDevice(name, address, rssi)` (`model/TelemetryModels.kt:273-277`).
   - `DiscStatus(state, flags, flightId, sampleCount, sampleRateHz, staticMs)` (`model/TelemetryModels.kt:36-64`) with `StatusFlags(psramFull, magOk, calibrated, raw)` (`TelemetryModels.kt:3-34`).
   - `TransferProgress(flightId, receivedSamples, totalSamples, elapsedMs, bytesPerSecond)` (`model/TelemetryModels.kt:279-310`) with `fraction: Float` and `throughputKbPerSec: Double` (`bytesPerSecond / 1000.0`).
   - `SavedFlightMeta(id, flightId, savedAtEpochMs, sampleCount, sampleRateHz, durationSec, summary)` & `FlightSummary` (`TelemetryModels.kt:152-198`).
   - `TransferUiState` (`transfer/TelemetryTransferManager.kt:23-38`) exposes `connectionState`, `mtu`, `rssi`, `currentStatus`, `autoSyncEnabled`, `autoReconnectEnabled`, `transferProgress`, `partialBufferedCount`, `staticWaitProgressFraction`, `isStaticControlAllowed`, `isManualSyncAllowed`, `lastSavedFlightMeta`, `lastError`, `statusMessage`.
   - `TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS = 4_000` (`TelemetryTransferManager.kt:48`).
4. **Existing CSV & Permission Helpers**:
   - `CsvFormatter.CSV_HEADER` (`csv/CsvFormatter.kt:14-15`) holds the exact 15-column header `"millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`.
   - `CsvFormatter.defaultFileName(meta: SavedFlightMeta)` (`CsvFormatter.kt:91-92`) generates `"smart_frisbee_flight_<id>_<yyyyMMdd_HHmmss>.csv"` in UTC.
   - `CsvExportPort` (`model/Contracts.kt:48-57`) returns `Result<CsvExportResult>` with `(fileName, destinationLabel, uriString)` for `exportToDownloads(flight)` and `shareCsv(flight)`.
   - `BlePermissionHelper` (`ble/BlePermissionHelper.kt:10-71`) provides `requiredPermissions(sdkInt)` and `hasRequiredPermissions(context, sdkInt)`.
5. **Spec UI Requirements** (`Android App/ANDROID_BLE_APP_SPEC.md:16-52`):
   - Screen 1 header: `Smart Frisbee Telemetry`, `[BLE: ●]` pill (`Disconnected` / `Scanning` / `Connecting` / `Connected` + RSSI) + Auto-Reconnect toggle + Scan/Connect/Disconnect & device selector.
   - Device info banner: `Device: <name>  (RSSI <rssi>)`, `MTU: <mtu> bytes | Mag: OK/FAIL | Cal: OK/Needed` (+ `PSRAM Full` chip when `status.flags.psramFull`).
   - Disc State badge colors: `IDLE` (Grey), `IN_FLIGHT` (Amber/Pulse), `STATIC_WAIT` (Blue), `TRANSFER_READY` (Green), `TRANSFERRING` (Teal), plus `DISCONNECTED` (Muted Grey).
   - `STATIC_WAIT` live countdown bar (`staticMs / 4000 ms`); `TRANSFER_READY` `100% Static`; `TRANSFERRING` progress (`receivedSamples / sampleCount`, elapsed sec, `KB/s`).
   - Metadata: `Buffered Flight: #04`, `Samples: 1,240  (12.4 s @ 100 Hz)`, `Payload: 39.7 KB` (`1240 * 32 / 1000.0 = 39.68 -> 39.7 KB`).
   - `[ Sync Flight Now ]` (strictly `isManualSyncAllowed`) + `(Auto-Sync: ON/OFF)`, `[ Calibrate IMU ]` & `[ Zero Yaw / Vel ]` (strictly `isStaticControlAllowed`).

---

## 2. Logic Chain

1. **Decoupled Screen Contracts**: Because `MainViewModel.kt`, `AppNavigation.kt`, and `Theme.kt` are designed in parallel (`android_explorer_m4_1`), all three screens (`HomeScreen`, `FlightsScreen`, `ExportScreen`) should be stateless composables taking existing domain types (`TransferUiState`, `DiscoveredBleDevice`, `SavedFlightMeta`, `CsvExportResult`) and action callbacks. This guarantees zero coupling conflicts with `MainViewModel` while remaining 100% `@Preview`-able.
2. **Pure-Kotlin Formatting & Presentation Mapping (`HomeFormatters`)**: Extracting number/unit/timestamp formatting (`#04`, `1,240`, `39.7 KB`, `12.4 s @ 100 Hz`), `Locale.US` isolation, `sampleRateHz == 0` defensive guards, and `resolveDiscBadge(...)` into a pure-Kotlin object in `ui/HomeFormatters.kt` allows full deterministic JVM unit testing in `ui/HomeFormattersTest.kt` without Robolectric or Compose UI test overhead.
3. **Material 3 BOM `2026.06.01` API Compatibility**: Use the lambda progress overload `LinearProgressIndicator(progress = { fraction })` (the float overload is deprecated in modern Material 3) and `Icons.AutoMirrored.Filled.KeyboardArrowRight` instead of deprecated `Icons.Filled.ChevronRight`.
4. **Runtime BLE Permission Handling**: Keep `HomeScreen` stateless via `hasBlePermissions: Boolean` and `onRequestBlePermissions: () -> Unit`, and provide a reusable `rememberBlePermissionRequester` composable helper (using `rememberLauncherForActivityResult(RequestMultiplePermissions())` + `LifecycleEventEffect(Lifecycle.Event.ON_RESUME)` so returning from Android Settings updates state immediately). Select `R.string.ble_permission_rationale` on API 31+ (`Build.VERSION_CODES.S`) and `R.string.location_permission_rationale` on API 26–30, matching `BlePermissionHelper.requiredPermissions()`.
5. **Spec-Accurate Colors & `IN_FLIGHT` Pulse**: Define self-contained semantic badge colors in `HomeScreen.kt` (matching Spec Grey/Amber/Blue/Green/Teal, optionally overridable or moved to `Theme.kt`) and animate dot alpha (`0.4f..1f`) with `rememberInfiniteTransition` only when `DiscState.IN_FLIGHT` is active.
6. **Gating Integrity**: Never recompute transfer/control enablement ad-hoc in the UI — bind `enabled` directly to `transferState.isManualSyncAllowed` and `transferState.isStaticControlAllowed` computed by `TelemetryTransferManager`. Gate `[ Scan for Disc ]` on `hasBlePermissions` (prompting permission grant if missing).

---

## 3. Caveats

1. **Parallel Blueprint Coordination (`android_explorer_m4_1`)**: Parameter names/wrappers in `AppNavigation.kt` (owned by `android_explorer_m4_1`) should wire the stateless parameters specified below to `MainViewModel` flows/methods. Any minor naming adaptation in `AppNavigation.kt` is trivial (~10 lines per tab).
2. **Configurable `staticThresholdMs`**: `TelemetryTransferManager` defaults `staticThresholdMs` to `DEFAULT_STATIC_THRESHOLD_MS` (`4_000`). `HomeScreen` defaults `staticThresholdMs` parameter to `TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS` (`4_000`) for display of `staticMs / 4,000 ms`; if settings ever make it user-configurable, pass that value into `HomeScreen`.
3. **Device Name Fallback**: If `BleConnectionState.Connected.deviceName` is null/blank (e.g., cached address reconnect without name in advertisement), `HomeFormatters.formatDeviceBannerLine` falls back cleanly to `address`, then `"SmartFrisbee-ESP32"` / `"Not Connected"`.
4. **CSV Share vs Save on Flights Tab**: On `FlightsScreen`, the quick `[CSV]` button triggers `onShareCsvClick(meta.id)` (fast 1-tap Share Sheet, mirroring Screen 2's `[CSV]` action), while `ExportScreen` gives explicit choice between `[ Save to Downloads ]` and `[ Share CSV ]` with URI feedback.
5. **Read-Only Exploration**: No files under `Android App/test_app_ver1` were modified; code snippets below are complete blueprints ready for the M4 worker to implement and verify with `./gradlew assembleDebug testDebugUnitTest`.

---

## 4. Conclusion — Complete Implementation Blueprint

### File 1: `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt`

```kotlin
package com.smartfrisbee.telemetry.ui

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TransferProgress
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class DiscBadgeTone {
    DISCONNECTED,
    IDLE,
    IN_FLIGHT,
    STATIC_WAIT,
    TRANSFER_READY,
    TRANSFERRING,
    UNKNOWN,
}

data class DiscBadgeInfo(
    val stateLabel: String,
    val tone: DiscBadgeTone,
    val shouldPulse: Boolean,
)

object HomeFormatters {

    private val SAVED_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun formatFlightNumber(flightId: Int): String =
        "#${flightId.coerceAtLeast(0).toString().padStart(2, '0')}"

    fun formatSampleCount(count: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(count.coerceAtLeast(0L))

    fun formatSampleCount(count: Int): String =
        formatSampleCount(count.toLong())

    fun formatDurationSec(durationSec: Double): String {
        val safe = if (durationSec.isFinite() && durationSec >= 0.0) durationSec else 0.0
        return String.format(Locale.US, "%.1f s", safe)
    }

    fun formatSamplesWithRate(sampleCount: Long, sampleRateHz: Int): String {
        val countText = formatSampleCount(sampleCount)
        return if (sampleRateHz > 0) {
            val durationSec = sampleCount.coerceAtLeast(0L).toDouble() / sampleRateHz.toDouble()
            "$countText  (${formatDurationSec(durationSec)} @ $sampleRateHz Hz)"
        } else {
            "$countText  (-- s @ -- Hz)"
        }
    }

    fun formatSavedFlightMetaLine(meta: SavedFlightMeta): String {
        val durationText = formatDurationSec(meta.durationSec)
        val countText = formatSampleCount(meta.sampleCount)
        return if (meta.sampleRateHz > 0) {
            "$durationText  •  $countText samples @ ${meta.sampleRateHz} Hz"
        } else {
            "$durationText  •  $countText samples"
        }
    }

    /**
     * Decimal KB per spec: sampleCount * 32 / 1000.0 (e.g. 1240 * 32 / 1000.0 = 39.68 -> "39.7 KB").
     */
    fun formatPayloadDecimalKb(sampleCount: Long): String {
        val bytes = sampleCount.coerceAtLeast(0L) * BleUuids.TELEMETRY_SAMPLE_BYTES.toLong()
        val kb = bytes.toDouble() / 1_000.0
        return String.format(Locale.US, "%.1f KB", kb)
    }

    fun formatDeviceBannerLine(connectionState: BleConnectionState, rssi: Int?): String {
        val deviceName = when (connectionState) {
            is BleConnectionState.Connected ->
                connectionState.deviceName?.takeIf { it.isNotBlank() }
                    ?: connectionState.address.takeIf { it.isNotBlank() }
                    ?: "SmartFrisbee-ESP32"
            is BleConnectionState.Connecting ->
                connectionState.deviceName?.takeIf { it.isNotBlank() }
                    ?: connectionState.address?.takeIf { it.isNotBlank() }
                    ?: "Connecting..."
            BleConnectionState.Scanning -> "Scanning..."
            BleConnectionState.Disconnected -> "Not Connected"
        }
        val rssiText = rssi?.toString() ?: "--"
        return "Device: $deviceName  (RSSI $rssiText)"
    }

    fun formatCapabilitiesBannerLine(mtu: Int, status: DiscStatus?): String {
        val mag = status?.let { if (it.flags.magOk) "OK" else "FAIL" } ?: "--"
        val cal = status?.let { if (it.flags.calibrated) "OK" else "Needed" } ?: "--"
        return "MTU: $mtu bytes | Mag: $mag | Cal: $cal"
    }

    fun formatBlePillText(connectionState: BleConnectionState, rssi: Int?): String =
        when (connectionState) {
            is BleConnectionState.Connected ->
                if (rssi != null) "BLE: Connected ($rssi)" else "BLE: Connected"
            is BleConnectionState.Connecting -> "BLE: Connecting"
            BleConnectionState.Scanning -> "BLE: Scanning"
            BleConnectionState.Disconnected -> "BLE: Disconnected"
        }

    fun formatStaticWaitDetail(
        staticMs: Int,
        fraction: Float,
        thresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    ): String {
        val clampedMs = staticMs.coerceAtLeast(0)
        val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
        return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"
    }

    fun formatTransferProgressLine(progress: TransferProgress): String {
        val received = formatSampleCount(progress.receivedSamples)
        val total = formatSampleCount(progress.totalSamples)
        val elapsedSec = String.format(Locale.US, "%.1f s", progress.elapsedMs.coerceAtLeast(0L) / 1000.0)
        val kbps = String.format(Locale.US, "%.1f KB/s", progress.throughputKbPerSec.coerceAtLeast(0.0))
        return "$received / $total samples  •  $elapsedSec  •  $kbps"
    }

    fun formatPeakSpeed(speedMps: Double, speedKmh: Double): String {
        val mps = if (speedMps.isFinite()) speedMps else 0.0
        val kmh = if (speedKmh.isFinite()) speedKmh else 0.0
        return String.format(Locale.US, "%.1f m/s (%.1f km/h)", mps, kmh)
    }

    fun formatPeakSpin(spinRpm: Double, spinDps: Double): String {
        val rpm = if (spinRpm.isFinite()) spinRpm.roundToInt() else 0
        val dps = if (spinDps.isFinite()) spinDps.roundToInt() else 0
        return "${formatSampleCount(rpm)} RPM (${formatSampleCount(dps)} deg/s)"
    }

    fun formatSavedTimestamp(
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = SAVED_TIMESTAMP_FORMATTER.withZone(zoneId).format(Instant.ofEpochMilli(epochMs))

    fun resolveDiscBadge(
        isConnected: Boolean,
        status: DiscStatus?,
    ): DiscBadgeInfo {
        if (!isConnected) {
            return DiscBadgeInfo(
                stateLabel = "DISCONNECTED",
                tone = DiscBadgeTone.DISCONNECTED,
                shouldPulse = false,
            )
        }
        return when (status?.state) {
            DiscState.IDLE -> DiscBadgeInfo("IDLE", DiscBadgeTone.IDLE, shouldPulse = false)
            DiscState.IN_FLIGHT -> DiscBadgeInfo("IN_FLIGHT", DiscBadgeTone.IN_FLIGHT, shouldPulse = true)
            DiscState.STATIC_WAIT -> DiscBadgeInfo("STATIC_WAIT", DiscBadgeTone.STATIC_WAIT, shouldPulse = false)
            DiscState.TRANSFER_READY -> DiscBadgeInfo("TRANSFER_READY", DiscBadgeTone.TRANSFER_READY, shouldPulse = false)
            DiscState.TRANSFERRING -> DiscBadgeInfo("TRANSFERRING", DiscBadgeTone.TRANSFERRING, shouldPulse = false)
            DiscState.UNKNOWN -> DiscBadgeInfo("UNKNOWN", DiscBadgeTone.UNKNOWN, shouldPulse = false)
            null -> DiscBadgeInfo("IDLE", DiscBadgeTone.IDLE, shouldPulse = false)
        }
    }
}
```

---

### File 2: `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/HomeScreen.kt`

#### Blueprint Summary & Component Hierarchy
- **`rememberBlePermissionRequester(onPermissionsResult: (Boolean) -> Unit)`**:
  - Uses `BlePermissionHelper.requiredPermissions()` + `rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions())`.
  - Uses `LifecycleEventEffect(Lifecycle.Event.ON_RESUME)` to re-sync `BlePermissionHelper.hasRequiredPermissions(context)` when returning from Android OS Settings.
- **`HomeScreen(...)` Signature** (stateless, ViewModel-agnostic):
  ```kotlin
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
      onCalibrateImu: () -> Unit,
      onZeroYawVel: () -> Unit,
      onDismissError: () -> Unit,
      onDismissStatusMessage: () -> Unit,
      modifier: Modifier = Modifier,
      staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
  )
  ```
- **Visual Sections (top-to-bottom in vertically scrollable `Column`)**:
  1. **Header Row**:
     - Left: Title `"Smart Frisbee Telemetry"` (`R.string.app_name`, `titleLarge`, `FontWeight.SemiBold`).
     - Right: **`BleStatusPill`** (`Surface` with `RoundedCornerShape(50)`, colored `8.dp` indicator dot + `HomeFormatters.formatBlePillText(connectionState, rssi)`). Tapping opens the device selector / connection controls when disconnected/scanning.
  2. **Runtime BLE Permission Banner** (`AnimatedVisibility(visible = !hasBlePermissions)`):
     - Error/warning `ElevatedCard` with `Icons.Filled.BluetoothDisabled`.
     - Rationale text: `stringResource(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.ble_permission_rationale else R.string.location_permission_rationale)`.
     - `[ Grant Permissions ]` `Button` calling `onRequestBlePermissions`.
  3. **Inline Dismissible Feedback Banners**:
     - `lastError != null`: `Card` (`errorContainer` / `onErrorContainer`) with `Icons.Filled.Warning`, error message, and `IconButton` (`Icons.Filled.Close`) calling `onDismissError`.
     - `statusMessage != null`: `Card` (`secondaryContainer` / `onSecondaryContainer`) with `Icons.Filled.CheckCircle`, status text, and close button calling `onDismissStatusMessage`.
  4. **Device Info & Connection Control Card** (`OutlinedCard`):
     - Line 1: `HomeFormatters.formatDeviceBannerLine(transferState.connectionState, transferState.rssi)` (`Device: SmartFrisbee-ESP32  (RSSI -58)`).
     - Line 2: `HomeFormatters.formatCapabilitiesBannerLine(transferState.mtu, transferState.currentStatus)` (`MTU: 247 bytes | Mag: OK | Cal: OK`).
     - If `transferState.currentStatus?.flags?.psramFull == true`: visible **`PSRAM Full` warning chip** (`Surface` in `errorContainer` with `Icons.Filled.Warning` + `"PSRAM Full"`).
     - `HorizontalDivider()`.
     - **Connection Controls Row**:
       - Left: `Auto-Reconnect` label + `Switch(checked = transferState.autoReconnectEnabled, onCheckedChange = onSetAutoReconnect)`.
       - Right:
         - When `Disconnected`: `[ Scan / Connect ]` `Button` (if `!hasBlePermissions`, triggers `onRequestBlePermissions`; otherwise calls `onStartScan()` and opens `DeviceSelectorDialog`). If `discoveredDevices.isNotEmpty()`, also shows `[ Devices (${discoveredDevices.size}) ]` `OutlinedButton` to reopen the selector.
         - When `Scanning`: `[ Stop Scan ]` `OutlinedButton` + `[ Devices (${discoveredDevices.size}) ]` `Button` to open/view `DeviceSelectorDialog`.
         - When `Connecting`: `[ Cancel ]` `OutlinedButton` calling `onDisconnect`.
         - When `Connected`: `[ Disconnect ]` `OutlinedButton` calling `onDisconnect`.
  5. **Disc Status & Sync Card** (`ElevatedCard`):
     - **Disc State Badge** (`Surface` pill + `DISC STATE: <STATE>`):
       - Spec Colors:
         - `DISCONNECTED` -> `#64748B` (Slate Grey)
         - `IDLE` -> `#6B7280` (Grey)
         - `IN_FLIGHT` -> `#D97706` / `#F59E0B` (Amber) + `rememberInfiniteTransition` alpha pulse (`0.35f..1f`, `700ms` reverse) on indicator dot
         - `STATIC_WAIT` -> `#2563EB` (Blue)
         - `TRANSFER_READY` -> `#16A34A` (Green)
         - `TRANSFERRING` -> `#0D9488` (Teal)
         - `UNKNOWN` -> `#6B7280` (Grey)
     - **Countdown / Progress Section** (conditional on `currentStatus?.state`):
       - `STATIC_WAIT`: `LinearProgressIndicator(progress = { transferState.staticWaitProgressFraction })` (blue) + label `"Settling: ${HomeFormatters.formatStaticWaitDetail(status.staticMs, transferState.staticWaitProgressFraction, staticThresholdMs)}"`.
       - `TRANSFER_READY`: `LinearProgressIndicator(progress = { 1f })` (green) + `"100% Static — Ready to transfer"`.
       - `TRANSFERRING`:
         - If `transferState.transferProgress != null`: `LinearProgressIndicator(progress = { progress.fraction })` (teal) + `"${(progress.fraction * 100).toInt()}%  •  ${HomeFormatters.formatTransferProgressLine(progress)}"`.
         - Else: indeterminate `LinearProgressIndicator()` (teal) + `"Transferring telemetry..."`.
       - `IN_FLIGHT`: `"Throw in progress — logging to PSRAM. Transfer unlocks after landing."`.
     - **Buffered Flight Metadata Block**:
       - `Buffered Flight: ${status?.let { HomeFormatters.formatFlightNumber(it.flightId) } ?: "--"}`
       - `Samples: ${status?.let { HomeFormatters.formatSamplesWithRate(it.sampleCount, it.sampleRateHz) } ?: "0  (-- s @ -- Hz)"}`
       - `Payload: ${status?.let { HomeFormatters.formatPayloadDecimalKb(it.sampleCount) } ?: "0.0 KB"}`
       - If `transferState.partialBufferedCount > 0`: info chip `"Resumable partial buffer: ${HomeFormatters.formatSampleCount(transferState.partialBufferedCount)} samples saved locally"`.
     - **Sync Action Row**:
       - `[ Sync Flight Now ]` `Button` (`enabled = transferState.isManualSyncAllowed`, `onClick = onSyncNow`). Label switches to `"Resume Sync"` if `partialBufferedCount > 0 && currentStatus?.state == DiscState.TRANSFER_READY` (or stays `"Sync Flight Now"` — keep `"Sync Flight Now"` for strict spec text parity and show resume hint above!).
       - Optional `[ Pause ]` `OutlinedButton` visible only when `currentStatus?.state == DiscState.TRANSFERRING || transferState.transferProgress != null` (`onClick = onPauseTransfer`).
       - `(Auto-Sync: ON/OFF)` toggle: `Row` with `"Auto-Sync: ${if (transferState.autoSyncEnabled) "ON" else "OFF"}"` + `Switch(checked = transferState.autoSyncEnabled, onCheckedChange = onSetAutoSync)`.
  6. **Static-Only Controls Card** (`OutlinedCard`):
     - Header: `"Controls (Static Only):"`
     - Helper caption when disabled: `"Enabled only when connected and disc is IDLE or TRANSFER_READY."`
     - Two equal-width `OutlinedButton`s in a `Row(horizontalArrangement = Arrangement.spacedBy(12.dp))`:
       - `[ Calibrate IMU ]` (`enabled = transferState.isStaticControlAllowed`, `onClick = onCalibrateImu`)
       - `[ Zero Yaw / Vel ]` (`enabled = transferState.isStaticControlAllowed`, `onClick = onZeroYawVel`)
  7. **`DeviceSelectorDialog`** (`AlertDialog` shown when `showDeviceDialog == true`):
     - Title: `"Select Smart Frisbee"` + scanning indicator (`CircularProgressIndicator` 18.dp when `connectionState is BleConnectionState.Scanning`).
     - Body:
       - If `discoveredDevices.isEmpty()`: `"Scanning for devices advertising service 7c8a0000-..."` (or `"No devices found. Tap Rescan to search again."`).
       - Else: `LazyColumn` of device cards showing `device.name ?: "Unnamed SmartFrisbee"`, `device.address` (monospace), `"RSSI ${device.rssi} dBm"`. Tapping a row calls `onConnectDevice(device.address)` and closes dialog.
     - Actions: `[ Rescan ]` / `[ Stop Scan ]` + `[ Close ]`.

#### Full Reference Code for `HomeScreen.kt`
```kotlin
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
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.transfer.TransferUiState
import com.smartfrisbee.telemetry.ui.DiscBadgeInfo
import com.smartfrisbee.telemetry.ui.DiscBadgeTone
import com.smartfrisbee.telemetry.ui.HomeFormatters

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
    onCalibrateImu: () -> Unit,
    onZeroYawVel: () -> Unit,
    onDismissError: () -> Unit,
    onDismissStatusMessage: () -> Unit,
    modifier: Modifier = Modifier,
    staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
) {
    var showDeviceSelector by remember { mutableStateOf(false) }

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
            onSetAutoSync = onSetAutoSync,
        )

        // 6. Static-Only Controls Card
        StaticControlsCard(
            isStaticControlAllowed = transferState.isStaticControlAllowed,
            onCalibrateImu = onCalibrateImu,
            onZeroYawVel = onZeroYawVel,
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
            onRescan = onStartScan,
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
        BleConnectionState.Scanning -> Icons.Filled.BluetoothSearching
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
                style = MaterialTheme.typography.labelMedium,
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
                style = MaterialTheme.typography.titleSmall,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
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

@Composable
private fun DiscStatusAndSyncCard(
    transferState: TransferUiState,
    staticThresholdMs: Int,
    onSyncNow: () -> Unit,
    onPauseTransfer: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
) {
    val status = transferState.currentStatus
    val badge = HomeFormatters.resolveDiscBadge(
        isConnected = transferState.connectionState.isConnected,
        status = status,
    )
    val badgeColor = discBadgeColor(badge.tone)

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiscStateBadge(badge = badge, badgeColor = badgeColor)

            when (status?.state) {
                DiscState.STATIC_WAIT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { transferState.staticWaitProgressFraction },
                            color = badgeColor,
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
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DiscState.TRANSFER_READY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { 1f },
                            color = badgeColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "100% Static",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                        )
                    }
                }

                DiscState.TRANSFERRING -> {
                    val progress = transferState.transferProgress
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                color = badgeColor,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                            Text(
                                text = HomeFormatters.formatTransferProgressLine(progress),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(
                                color = badgeColor,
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
                        color = badgeColor,
                    )
                }

                else -> Unit
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Buffered Flight: ${
                        status?.let { HomeFormatters.formatFlightNumber(it.flightId) } ?: "--"
                    }",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Samples: ${
                        status?.let {
                            HomeFormatters.formatSamplesWithRate(it.sampleCount, it.sampleRateHz)
                        } ?: "0  (-- s @ -- Hz)"
                    }",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Payload: ${
                        status?.let { HomeFormatters.formatPayloadDecimalKb(it.sampleCount) } ?: "0.0 KB"
                    }",
                    style = MaterialTheme.typography.bodyMedium,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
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
        }
    }
}

@Composable
private fun DiscStateBadge(
    badge: DiscBadgeInfo,
    badgeColor: Color,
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
        color = badgeColor.copy(alpha = 0.14f),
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
                    .background(badgeColor),
            )
            Text(
                text = "DISC STATE:  ${badge.stateLabel}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = badgeColor,
            )
        }
    }
}

private fun discBadgeColor(tone: DiscBadgeTone): Color = when (tone) {
    DiscBadgeTone.DISCONNECTED -> Color(0xFF64748B)
    DiscBadgeTone.IDLE -> Color(0xFF6B7280)
    DiscBadgeTone.IN_FLIGHT -> Color(0xFFD97706)
    DiscBadgeTone.STATIC_WAIT -> Color(0xFF2563EB)
    DiscBadgeTone.TRANSFER_READY -> Color(0xFF16A34A)
    DiscBadgeTone.TRANSFERRING -> Color(0xFF0D9488)
    DiscBadgeTone.UNKNOWN -> Color(0xFF6B7280)
}

@Composable
private fun StaticControlsCard(
    isStaticControlAllowed: Boolean,
    onCalibrateImu: () -> Unit,
    onZeroYawVel: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Controls (Static Only):",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCalibrateImu,
                    enabled = isStaticControlAllowed,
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
                OutlinedButton(
                    onClick = onZeroYawVel,
                    enabled = isStaticControlAllowed,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Explore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Zero Yaw / Vel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!isStaticControlAllowed) {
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
```

---

### File 3: `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightsScreen.kt`

#### Blueprint Summary
- Empty state centered icon + explanation when `flights.isEmpty()`.
- `LazyColumn` (`key = { it.id }`) of `SavedFlightMeta` cards showing:
  - `Flight #XX`, saved timestamp (`HomeFormatters.formatSavedTimestamp`)
  - Duration, sample count & sample rate (`HomeFormatters.formatSavedFlightMetaLine`)
  - Peak Speed (`HomeFormatters.formatPeakSpeed`), Peak Spin (`HomeFormatters.formatPeakSpin`)
  - Quick `[CSV]` button (`onShareCsvClick(meta.id)`) + Delete icon button (opens confirmation `AlertDialog` before calling `onDeleteFlight(meta.id)`).
  - Card tap calls `onFlightClick(meta.id)` to navigate to Screen 2 (`FlightDetailScreen`).

#### Full Reference Code for `FlightsScreen.kt`
```kotlin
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
import androidx.compose.foundation.layout.height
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
                        text = "Connect to your Smart Frisbee on the Home tab and let it settle after a throw. Synced flights will appear here.",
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
                items(flights, key = { it.id }) { meta ->
                    FlightHistoryCard(
                        meta = meta,
                        isExporting = exportingFlightId == meta.id,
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
    isExporting: Boolean,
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
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalButton(
                        onClick = onShareCsv,
                        enabled = !isExporting,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        if (isExporting) {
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
                style = MaterialTheme.typography.bodyMedium,
            )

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
                        text = "Peak Speed: ${
                            HomeFormatters.formatPeakSpeed(
                                meta.summary.peakSpeedMps,
                                meta.summary.peakSpeedKmh,
                            )
                        }",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Peak Spin: ${
                            HomeFormatters.formatPeakSpin(
                                meta.summary.peakSpinRpm,
                                meta.summary.peakSpinDps,
                            )
                        }",
                        style = MaterialTheme.typography.bodySmall,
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
```

---

### File 4: `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/ExportScreen.kt`

#### Blueprint Summary
- Empty state when `flights.isEmpty()`.
- Auto-resolves active selection to `selectedFlightId` (or `flights.first()` if null/removed).
- Scrollable `LazyColumn` containing:
  1. Saved Flight Selector (`RadioButton` rows inside `OutlinedCard`s showing `Flight #XX`, timestamp, sample count & duration).
  2. Generated Filename Preview (`CsvFormatter.defaultFileName(selectedMeta)`) + 15-Column CSV Schema Summary (`CsvFormatter.CSV_HEADER`).
  3. `[ Save to Downloads ]` (`onExportToDownloads(selectedMeta.id)`) & `[ Share CSV ]` (`onShareCsv(selectedMeta.id)`) buttons with `isExporting` progress indicator.
  4. Export Result / URI / Error Feedback Banner displaying `destinationLabel`, `fileName`, and `uriString`.

#### Full Reference Code for `ExportScreen.kt`
```kotlin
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
import com.smartfrisbee.telemetry.csv.CsvFormatter
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.ui.HomeFormatters

@Composable
fun ExportScreen(
    flights: List<SavedFlightMeta>,
    selectedFlightId: String?,
    onSelectFlight: (String) -> Unit,
    onExportToDownloads: (String) -> Unit,
    onShareCsv: (String) -> Unit,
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
                    text = "Sync a flight from your Smart Frisbee first, then return here to save or share its 15-column CSV telemetry.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    val selectedMeta = flights.firstOrNull { it.id == selectedFlightId } ?: flights.first()
    val previewFileName = CsvFormatter.defaultFileName(selectedMeta)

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

        item(key = "selector_header") {
            Text(
                text = "1. Select Flight to Export",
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
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = HomeFormatters.formatSavedFlightMetaLine(meta),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item(key = "schema_and_preview") {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "2. Output File & CSV Schema",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Filename Preview:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = previewFileName,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    )

                    HorizontalDivider()

                    Text(
                        text = "15-Column Engineering Format (Locale.US):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = CsvFormatter.CSV_HEADER,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = "Rows: ${HomeFormatters.formatSampleCount(selectedMeta.sampleCount)}  •  Units: deg, m/s², m/s, deg/s, RPM, Hz",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "export_actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { onExportToDownloads(selectedMeta.id) },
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
                    Text("Save to Downloads")
                }

                FilledTonalButton(
                    onClick = { onShareCsv(selectedMeta.id) },
                    enabled = !isExporting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share CSV")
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
```

---

### File 5: `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt`

```kotlin
package com.smartfrisbee.telemetry.ui

import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TransferProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class HomeFormattersTest {

    @Test
    fun formatFlightNumberZeroPadsTwoDigitsAndHandlesLargerIds() {
        assertEquals("#00", HomeFormatters.formatFlightNumber(0))
        assertEquals("#04", HomeFormatters.formatFlightNumber(4))
        assertEquals("#12", HomeFormatters.formatFlightNumber(12))
        assertEquals("#123", HomeFormatters.formatFlightNumber(123))
    }

    @Test
    fun formatSampleCountAndPayloadDecimalKbMatchSpecUnderLocaleFrance() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("1,240", HomeFormatters.formatSampleCount(1240))
            assertEquals("39.7 KB", HomeFormatters.formatPayloadDecimalKb(1240L))
            assertEquals("1,240  (12.4 s @ 100 Hz)", HomeFormatters.formatSamplesWithRate(1240L, 100))
            assertEquals("0.0 KB", HomeFormatters.formatPayloadDecimalKb(0L))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatSamplesWithRateHandlesZeroRateSafely() {
        assertEquals("500  (-- s @ -- Hz)", HomeFormatters.formatSamplesWithRate(500L, 0))
    }

    @Test
    fun formatDeviceAndCapabilitiesBannerMatchSpec() {
        val connected = BleConnectionState.Connected(
            deviceName = "SmartFrisbee-ESP32",
            address = "AA:BB:CC:DD:EE:FF",
        )
        assertEquals(
            "Device: SmartFrisbee-ESP32  (RSSI -58)",
            HomeFormatters.formatDeviceBannerLine(connected, rssi = -58),
        )
        assertEquals(
            "Device: Not Connected  (RSSI --)",
            HomeFormatters.formatDeviceBannerLine(BleConnectionState.Disconnected, rssi = null),
        )

        val status = DiscStatus(
            state = DiscState.TRANSFER_READY,
            flags = StatusFlags(psramFull = true, magOk = true, calibrated = false),
            flightId = 4,
            sampleCount = 1240L,
            sampleRateHz = 100,
            staticMs = 4000,
        )
        assertEquals(
            "MTU: 247 bytes | Mag: OK | Cal: Needed",
            HomeFormatters.formatCapabilitiesBannerLine(247, status),
        )
        assertEquals(
            "MTU: 23 bytes | Mag: -- | Cal: --",
            HomeFormatters.formatCapabilitiesBannerLine(23, null),
        )
    }

    @Test
    fun formatStaticWaitAndTransferProgressFormatCorrectly() {
        assertEquals(
            "2,400 / 4,000 ms (60%)",
            HomeFormatters.formatStaticWaitDetail(staticMs = 2400, fraction = 0.6f, thresholdMs = 4000),
        )
        val progress = TransferProgress(
            flightId = 4,
            receivedSamples = 620,
            totalSamples = 1240,
            elapsedMs = 2500L,
            bytesPerSecond = 7_936.0,
        )
        assertEquals(
            "620 / 1,240 samples  •  2.5 s  •  7.9 KB/s",
            HomeFormatters.formatTransferProgressLine(progress),
        )
    }

    @Test
    fun resolveDiscBadgeMapsAllStatesAndPulseFlag() {
        assertEquals(
            DiscBadgeInfo("DISCONNECTED", DiscBadgeTone.DISCONNECTED, shouldPulse = false),
            HomeFormatters.resolveDiscBadge(isConnected = false, status = null),
        )

        fun statusFor(state: DiscState) = DiscStatus(
            state = state,
            flags = StatusFlags(),
            flightId = 1,
            sampleCount = 10L,
            sampleRateHz = 100,
            staticMs = 0,
        )

        val inFlight = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.IN_FLIGHT))
        assertEquals("IN_FLIGHT", inFlight.stateLabel)
        assertEquals(DiscBadgeTone.IN_FLIGHT, inFlight.tone)
        assertTrue(inFlight.shouldPulse)

        val ready = HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.TRANSFER_READY))
        assertEquals("TRANSFER_READY", ready.stateLabel)
        assertEquals(DiscBadgeTone.TRANSFER_READY, ready.tone)
        assertFalse(ready.shouldPulse)

        assertEquals(
            DiscBadgeTone.STATIC_WAIT,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.STATIC_WAIT)).tone,
        )
        assertEquals(
            DiscBadgeTone.TRANSFERRING,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.TRANSFERRING)).tone,
        )
        assertEquals(
            DiscBadgeTone.IDLE,
            HomeFormatters.resolveDiscBadge(isConnected = true, status = statusFor(DiscState.IDLE)).tone,
        )
    }

    @Test
    fun formatSavedTimestampAndPeakMetricsAreDeterministic() {
        assertEquals(
            "2023-11-14 22:13:20",
            HomeFormatters.formatSavedTimestamp(1_700_000_000_000L, ZoneOffset.UTC),
        )
        assertEquals("21.4 m/s (77.0 km/h)", HomeFormatters.formatPeakSpeed(21.4, 77.0))
        assertEquals("1,320 RPM (7,920 deg/s)", HomeFormatters.formatPeakSpin(1320.0, 7920.0))

        val meta = SavedFlightMeta(
            id = "flight_4",
            flightId = 4,
            savedAtEpochMs = 1_700_000_000_000L,
            sampleCount = 1240,
            sampleRateHz = 100,
            durationSec = 12.4,
            summary = FlightSummary(
                flightId = 4,
                sampleCount = 1240,
                sampleRateHz = 100,
                durationSec = 12.4,
                peakSpeedMps = 21.4,
                peakSpeedKmh = 77.0,
                peakSpinRpm = 1320.0,
                peakSpinDps = 7920.0,
                maxAbsRollDeg = 18.4,
                maxAbsPitchDeg = 9.2,
            ),
        )
        assertEquals("12.4 s  •  1,240 samples @ 100 Hz", HomeFormatters.formatSavedFlightMetaLine(meta))
    }
}
```

---

## 5. Verification Method

Once the M4 implementation worker creates these files in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:

1. **Build & Unit Test Command**:
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   ./gradlew assembleDebug testDebugUnitTest
   ```
   - Expected: Exit code `0`, `HomeFormattersTest` passes all tests (including under `Locale.FRANCE`), and APK compiles with zero unresolved Compose/Material3 references.
2. **Code Inspection Checklist**:
   - Verify `HomeScreen.kt` gates `[ Sync Flight Now ]` strictly on `transferState.isManualSyncAllowed` and `[ Calibrate IMU ]` / `[ Zero Yaw / Vel ]` strictly on `transferState.isStaticControlAllowed`.
   - Verify `HomeScreen.kt` renders `PSRAM Full` chip when `status.flags.psramFull == true` and runtime BLE permission banner when `!hasBlePermissions`.
   - Verify `FlightsScreen.kt` requires delete confirmation before calling `onDeleteFlight` and navigates to Screen 2 on card tap.
   - Verify `ExportScreen.kt` displays `CsvFormatter.CSV_HEADER` and `CsvFormatter.defaultFileName` and wires both `exportToDownloads` and `shareCsv`.
   - Verify `esp32_pico_imu_telemetry.ino` remains unmodified (`git status` / checksum unchanged).
3. **Invalidation Conditions**:
   - Any change to `TransferUiState`, `SavedFlightMeta`, `CsvExportResult`, or `BlePermissionHelper` signatures requires updating the matching composable parameters in `HomeScreen.kt`, `FlightsScreen.kt`, or `ExportScreen.kt`.
