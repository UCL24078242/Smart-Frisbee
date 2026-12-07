# M4 Iteration 1 Blueprint: ViewModel, Theme, Navigation, MainActivity & Unit Tests

**Summary:** Investigated all M1–M3 source files, Gradle dependencies, and specifications; designed a pure-JVM-testable `MainViewModel` (with lazy `ViewModelProvider.Factory`, `onCleared()` BLE release, safe pause+autoSync handling, and non-trapping `lastSavedFlightMeta` navigation), an outdoor high-contrast Material 3 `Theme.kt`, 3-tab `AppNavigation.kt` + `flight/{id}` routing, `MainActivity.kt` permission/resume wiring, and a 7-test `MainViewModelTest.kt` suite.

---

## 1. Observation

1. **Dependencies & Build Config (`app/build.gradle.kts:43-76`)**:
   - Compose BOM `androidx.compose:compose-bom:2026.06.01`, `androidx.activity:activity-compose:1.13.0`, `androidx.lifecycle:lifecycle-runtime-compose:2.10.0`, `androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0`, `androidx.navigation:navigation-compose:2.9.8`, `androidx.compose.material3:material3`, `androidx.compose.material:material-icons-extended`.
   - Unit test config: `testOptions.unitTests.isReturnDefaultValues = true` (`line 44`), `junit:junit:4.13.2` (`line 74`), `org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0` (`line 75`).
   - `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, `jvmTarget = JVM_17`.

2. **Transport, Storage & Export Contracts (`model/Contracts.kt:6-57`)**:
   - `BleTransport` (`lines 6-22`) exposes `connectionState`, `discoveredDevices`, `mtu`, `rssi`, `statusPackets`, `dataPackets`, `startScan()`, `stopScan()`, `connect(address, autoConnect)`, `disconnect()`, `setAutoReconnect(enabled)`, `readStatus()`, `writeControl(payload)`. It does **not** declare `release()`.
   - `AndroidBleGattClient.release()` (`ble/AndroidBleGattClient.kt:306-310`) calls `disconnect()`, `dataOutbox.close()`, and `scope.cancel()`.
   - `FlightRepository` (`model/Contracts.kt:24-46`) exposes `flights: StateFlow<List<SavedFlightMeta>>`, `saveFlight`, `loadFlight`, `deleteFlight`, and partial-buffer methods. `FileFlightRepository` (`storage/FileFlightRepository.kt:37-42`) takes `(storageRootDir: File, clockEpochMs, summaryCalculator, ioDispatcher)`.
   - `CsvExportPort` (`model/Contracts.kt:54-57`) exposes `exportToDownloads(flight: SavedFlight): Result<CsvExportResult>` and `shareCsv(flight: SavedFlight): Result<CsvExportResult>`. `AndroidCsvExporter` (`csv/AndroidCsvExporter.kt:23-28`) takes `(context: Context, ioDispatcher, mainDispatcher, shareLauncher)`.

3. **Transfer State Machine Behavior (`transfer/TelemetryTransferManager.kt`)**:
   - `TransferUiState` (`lines 23-38`) exposes `connectionState`, `mtu`, `rssi`, `currentStatus`, `autoSyncEnabled`, `autoReconnectEnabled`, `transferProgress`, `partialBufferedCount`, `staticWaitProgressFraction`, `isStaticControlAllowed`, `isManualSyncAllowed`, `lastSavedFlightMeta`, `lastError`, `statusMessage`.
   - `TelemetryTransferManager` (`lines 40-46`) takes `(bleTransport, flightRepository, scope, staticThresholdMs = DEFAULT_STATIC_THRESHOLD_MS, clockMs)`.
   - `handlePauseTransfer()` (`lines 540-557`) sets `isTransferActive = false`, persists partial snapshot, writes `ControlCommand.PauseTransfer` (`0x03`), and sets `statusMessage = "Transfer paused"`. It does **not** alter `autoSyncEnabled`.
   - `handleStatusPacket()` (`lines 311-338`) calls `handleAutoSyncCheck(status)` on `DiscState.TRANSFER_READY`, which automatically sends `START_TRANSFER` whenever `autoSyncEnabled == true` (`lines 362-374`). Note `TelemetryTransferManagerTest.kt:647` explicitly called `manager.setAutoSync(false)` before testing pause.
   - `commitCompletedBuffer()` (`lines 520-537`) sets `lastSavedFlightMeta = savedMeta` after `flightRepository.saveFlight(...)` succeeds and sends `ACK_FLIGHT`.

4. **Permissions, Manifest & Existing MainActivity**:
   - `BlePermissionHelper` (`ble/BlePermissionHelper.kt:14-70`) provides `requiredPermissions(sdkInt)`, `missingPermissions(context, sdkInt)`, and `hasRequiredPermissions(context, sdkInt)`.
   - `AndroidManifest.xml` (`lines 6-32`) already declares `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (`maxSdkVersion="30"`), `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />`, and `FileProvider` (`lines 49-57`). It does not yet include `<uses-feature android:name="android.hardware.location" android:required="false" />`.
   - `MainActivity.kt` (`lines 17-36`) is currently the M1 placeholder displaying `R.string.app_name` inside `MaterialTheme`.
   - `res/values/strings.xml` (`lines 3-6`) already defines `app_name`, `ble_permission_rationale`, `location_permission_rationale`, `csv_share_chooser_title`.

5. **Spec Requirements (`ANDROID_BLE_APP_SPEC.md`)**:
   - Screen 1 (`lines 16-52`): Top bar with `BLE: ●` pill + Auto-Reconnect; Device/RSSI/MTU/Mag/Cal/PSRAM banner; Disc State badge (`IDLE` grey, `IN_FLIGHT` amber, `STATIC_WAIT` blue, `TRANSFER_READY` green, `TRANSFERRING` teal); countdown / progress bar; `[ Sync Flight Now ]` + `(Auto-Sync)`; static-only `Calibrate IMU` & `Zero Yaw / Vel`.
   - Screen 2 (`lines 56-84`): `< Flights   Flight #XX (duration)   [CSV]`, Summary cards, 4 tabbed plots, CSV export.
   - Bottom nav (`line 40`): `[ Home ] [ Flights ] [ Export ]`.

---

## 2. Logic Chain

1. **Pure-JVM Testability & Lifecycle Safety (`MainViewModel.kt`)**:
   - From Observation 2 & 3, `TelemetryTransferManager` and `MainViewModel` can remain 100% free of `android.*` imports (except `androidx.lifecycle.*` and `android.content.Context` only inside the companion `androidFactory` helper or a separate factory function) by accepting `BleTransport`, `FlightRepository`, `CsvExportPort`, `onRelease: () -> Unit = {}`, `clockMs: () -> Long = { System.currentTimeMillis() }`, and `staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS`.
   - Because `AndroidBleGattClient.release()` (Observation 2) cancels `AndroidBleGattClient`'s internal `CoroutineScope` and closes `BluetoothGatt`, calling `onRelease()` inside `MainViewModel.onCleared()` guarantees clean teardown when the Activity finishes.
   - Furthermore, instantiating `AndroidBleGattClient`, `FileFlightRepository`, and `AndroidCsvExporter` **inside** `ViewModelProvider.Factory.create(modelClass)` (rather than eagerly before `ViewModelProvider` checks `ViewModelStore`) prevents leaking an unused `AndroidBleGattClient` `CoroutineScope` during configuration changes.

2. **Pause + Auto-Sync Interaction**:
   - From Observation 3, when the user taps Pause while `autoSyncEnabled == true`, sending `PAUSE_TRANSFER (0x03)` causes the ESP32 to stop streaming and emit `STATUS(state = TRANSFER_READY)`. Because `TelemetryTransferManager.handlePauseTransfer()` leaves `autoSyncEnabled` untouched, `handleAutoSyncCheck()` would immediately restart `START_TRANSFER` unless `autoSyncEnabled` is disabled.
   - Therefore, `MainViewModel.pauseTransfer()` MUST check `if (transferManager.uiState.value.autoSyncEnabled) transferManager.setAutoSync(false)` before calling `transferManager.pauseTransfer()`. Because `TelemetryTransferManager` processes events serially via its `Channel`, `SetAutoSync(false)` is guaranteed to execute before `PauseTransfer`, and the user can resume manually via `syncNow()` or by re-enabling `setAutoSync(true)`.

3. **Non-Trapping Handling of Newly Completed `lastSavedFlightMeta`**:
   - From Observation 3 & 5, when `transferState.lastSavedFlightMeta` changes to a new unseen flight `id`, `MainViewModel` sets `newlySavedFlight: SavedFlightMeta?` in `AppUiState` (tracking `lastNotifiedSavedFlightId` internally).
   - `AppNavigation` observes `uiState.newlySavedFlight?.id` in a `LaunchedEffect`, **immediately** calls `viewModel.consumeNewlySavedFlight()` (clearing `newlySavedFlight` to `null` while leaving `transferState.lastSavedFlightMeta` intact for Screen 1 display), calls `viewModel.selectFlight(id)`, and navigates to `flight/{id}` with `launchSingleTop = true`.
   - Because `newlySavedFlight` is consumed before/during navigation, pressing `< Flights` or system Back never re-triggers navigation (no user trap).

4. **Screen Compilation Across Iterations**:
   - M4 is split across iterations (Iteration 1: ViewModel/Theme/Navigation/MainActivity; Iteration 2: Home/Detail/Charts; Iteration 3: Flights/Export). To ensure Iteration 1 compiles and passes `./gradlew assembleDebug testDebugUnitTest` immediately, Iteration 1 should create minimal placeholder composables in `ui/screens/{HomeScreen,FlightDetailScreen,FlightsScreen,ExportScreen}.kt` with the exact final parameter signatures wired from `AppNavigation.kt`.

5. **Pure-JVM `MainViewModelTest` Determinism**:
   - From Observation 1, `viewModelScope` uses `Dispatchers.Main.immediate`. Installing `MainDispatcherRule(StandardTestDispatcher())` and passing that exact `testDispatcher` to both `runTest(mainDispatcherRule.testDispatcher)` and `FileFlightRepository(..., ioDispatcher = mainDispatcherRule.testDispatcher)` ensures a single shared `TestCoroutineScheduler` so `advanceUntilIdle()` drives ViewModel, `TelemetryTransferManager`, and disk I/O deterministically.
   - Using `ViewModelStore` + `ViewModelProvider(store, factory)[MainViewModel::class.java]` and `store.clear()` tests both the `Factory` and `protected onCleared()` without needing `open` classes or Android runtime.

---

## 3. Caveats

- **Screen Stubs in Iteration 1**: Creating minimal compilable stubs in `ui/screens/*.kt` touches paths reserved for M4 Iterations 2/3 (`HomeScreen.kt`, `FlightDetailScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt`); those stubs are intended to be overwritten completely in Iterations 2 and 3 while preserving the agreed signatures.
- **Auto-Open vs Banner on `newlySavedFlight`**: Auto-navigating to `flight/{id}` on transfer completion assumes the user wants immediate visualization after a throw (`ANDROID_BLE_APP_SPEC.md:57`: *"Once a flight is transferred and committed, it opens in (or is saved to) the Flights tab"*). If the user is actively inspecting another screen and prefers not to jump, `HomeScreen` also retains a quick `View Flight` action via `transferState.lastSavedFlightMeta` when they return.
- **No Device/Emulator Execution**: Blueprint is designed for JVM unit tests and `assembleDebug` compilation; on-device BLE scanning/GATT and MediaStore visual verification remain physical-device checks.

---

## 4. Conclusion — Exact Implementation Blueprint

### 4.1 `app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`

#### State Model (`AppUiState`)
```kotlin
package com.smartfrisbee.telemetry.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartfrisbee.telemetry.ble.AndroidBleGattClient
import com.smartfrisbee.telemetry.csv.AndroidCsvExporter
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.storage.FileFlightRepository
import com.smartfrisbee.telemetry.transfer.TelemetryTransferManager
import com.smartfrisbee.telemetry.transfer.TransferUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class AppUiState(
    val transferState: TransferUiState = TransferUiState(),
    val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    val discoveredDevices: List<DiscoveredBleDevice> = emptyList(),
    val flights: List<SavedFlightMeta> = emptyList(),
    val selectedFlight: SavedFlight? = null,
    val isSelectedFlightLoading: Boolean = false,
    val selectedFlightError: String? = null,
    val exportStatusMessage: String? = null,
    val isExportError: Boolean = false,
    val isExporting: Boolean = false,
    val permissionsGranted: Boolean = false,
    val permissionMissingList: List<String> = emptyList(),
    val newlySavedFlight: SavedFlightMeta? = null,
)
```

#### `MainViewModel` Class & Actions
```kotlin
class MainViewModel(
    private val bleTransport: BleTransport,
    private val flightRepository: FlightRepository,
    private val csvExportPort: CsvExportPort,
    private val onRelease: () -> Unit = {},
    clockMs: () -> Long = { System.currentTimeMillis() },
    private val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
) : ViewModel() {

    private data class LocalUiState(
        val selectedFlight: SavedFlight? = null,
        val isSelectedFlightLoading: Boolean = false,
        val selectedFlightError: String? = null,
        val exportStatusMessage: String? = null,
        val isExportError: Boolean = false,
        val isExporting: Boolean = false,
        val permissionsGranted: Boolean = false,
        val permissionMissingList: List<String> = emptyList(),
        val newlySavedFlight: SavedFlightMeta? = null,
    )

    private val transferManager = TelemetryTransferManager(
        bleTransport = bleTransport,
        flightRepository = flightRepository,
        scope = viewModelScope,
        staticThresholdMs = staticThresholdMs,
        clockMs = clockMs,
    )

    private val localState = MutableStateFlow(LocalUiState())
    private var lastHandledSavedFlightId: String? = null
    private var loadFlightJob: Job? = null

    val uiState: StateFlow<AppUiState> = combine(
        transferManager.uiState,
        bleTransport.discoveredDevices,
        flightRepository.flights,
        localState,
    ) { transfer, devices, flights, local ->
        AppUiState(
            transferState = transfer,
            staticThresholdMs = staticThresholdMs,
            discoveredDevices = devices,
            flights = flights,
            selectedFlight = local.selectedFlight,
            isSelectedFlightLoading = local.isSelectedFlightLoading,
            selectedFlightError = local.selectedFlightError,
            exportStatusMessage = local.exportStatusMessage,
            isExportError = local.isExportError,
            isExporting = local.isExporting,
            permissionsGranted = local.permissionsGranted,
            permissionMissingList = local.permissionMissingList,
            newlySavedFlight = local.newlySavedFlight,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppUiState(
            transferState = transferManager.uiState.value,
            staticThresholdMs = staticThresholdMs,
            discoveredDevices = bleTransport.discoveredDevices.value,
            flights = flightRepository.flights.value,
        ),
    )

    init {
        viewModelScope.launch {
            transferManager.uiState.collect { transfer ->
                val saved = transfer.lastSavedFlightMeta
                if (saved != null && saved.id != lastHandledSavedFlightId) {
                    lastHandledSavedFlightId = saved.id
                    localState.update { it.copy(newlySavedFlight = saved) }
                }
            }
        }
    }

    // --- BLE & Transfer Actions ---
    fun startScan() = bleTransport.startScan()
    fun stopScan() = bleTransport.stopScan()

    fun connectToDevice(address: String) {
        val autoReconnect = transferManager.uiState.value.autoReconnectEnabled
        bleTransport.connect(address, autoConnect = autoReconnect)
    }

    fun disconnect() = bleTransport.disconnect()
    fun syncNow() = transferManager.syncNow()

    fun pauseTransfer() {
        if (transferManager.uiState.value.autoSyncEnabled) {
            transferManager.setAutoSync(false)
        }
        transferManager.pauseTransfer()
    }

    fun calibrateImu() = transferManager.calibrateImu()
    fun zeroYawVel() = transferManager.zeroYawVel()
    fun setAutoSync(enabled: Boolean) = transferManager.setAutoSync(enabled)
    fun setAutoReconnect(enabled: Boolean) = transferManager.setAutoReconnect(enabled)
    fun refreshStatus() = transferManager.refreshStatus()

    // --- Flight History & Selection Actions ---
    fun selectFlight(id: String) {
        loadFlightJob?.cancel()
        loadFlightJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    selectedFlight = if (it.selectedFlight?.meta?.id == id) it.selectedFlight else null,
                    isSelectedFlightLoading = true,
                    selectedFlightError = null,
                )
            }
            val result = flightRepository.loadFlight(id)
            result.onSuccess { loaded ->
                localState.update {
                    it.copy(
                        selectedFlight = loaded,
                        isSelectedFlightLoading = false,
                        selectedFlightError = null,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        selectedFlight = null,
                        isSelectedFlightLoading = false,
                        selectedFlightError = err.message ?: "Failed to load flight",
                    )
                }
            }
        }
    }

    fun clearSelectedFlight() {
        loadFlightJob?.cancel()
        localState.update {
            it.copy(
                selectedFlight = null,
                isSelectedFlightLoading = false,
                selectedFlightError = null,
            )
        }
    }

    fun deleteFlight(id: String) {
        viewModelScope.launch {
            val result = flightRepository.deleteFlight(id)
            result.onSuccess {
                localState.update { state ->
                    state.copy(
                        selectedFlight = if (state.selectedFlight?.meta?.id == id) null else state.selectedFlight,
                        newlySavedFlight = if (state.newlySavedFlight?.id == id) null else state.newlySavedFlight,
                        exportStatusMessage = "Deleted flight",
                        isExportError = false,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        exportStatusMessage = "Failed to delete flight: ${err.message ?: "unknown error"}",
                        isExportError = true,
                    )
                }
            }
        }
    }

    // --- CSV Export & Share Actions ---
    fun exportCsvToDownloads(flight: SavedFlight) {
        runCsvExport(flight) { csvExportPort.exportToDownloads(it) }
    }

    fun exportCsvToDownloadsById(id: String) {
        runCsvExportById(id) { csvExportPort.exportToDownloads(it) }
    }

    fun shareCsv(flight: SavedFlight) {
        runCsvExport(flight) { csvExportPort.shareCsv(it) }
    }

    fun shareCsvById(id: String) {
        runCsvExportById(id) { csvExportPort.shareCsv(it) }
    }

    private fun runCsvExport(
        flight: SavedFlight,
        action: suspend (SavedFlight) -> Result<com.smartfrisbee.telemetry.model.CsvExportResult>,
    ) {
        viewModelScope.launch {
            localState.update { it.copy(isExporting = true, exportStatusMessage = null, isExportError = false) }
            val result = action(flight)
            result.onSuccess { res ->
                localState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusMessage = "Exported ${res.fileName} (${res.destinationLabel})",
                        isExportError = false,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusMessage = "CSV export failed: ${err.message ?: "unknown error"}",
                        isExportError = true,
                    )
                }
            }
        }
    }

    private fun runCsvExportById(
        id: String,
        action: suspend (SavedFlight) -> Result<com.smartfrisbee.telemetry.model.CsvExportResult>,
    ) {
        viewModelScope.launch {
            localState.update { it.copy(isExporting = true, exportStatusMessage = null, isExportError = false) }
            val loaded = localState.value.selectedFlight?.takeIf { it.meta.id == id }
                ?: flightRepository.loadFlight(id).getOrElse { err ->
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportStatusMessage = "Failed to load flight for export: ${err.message ?: "unknown error"}",
                            isExportError = true,
                        )
                    }
                    return@launch
                }
            val result = action(loaded)
            result.onSuccess { res ->
                localState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusMessage = "Exported ${res.fileName} (${res.destinationLabel})",
                        isExportError = false,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusMessage = "CSV export failed: ${err.message ?: "unknown error"}",
                        isExportError = true,
                    )
                }
            }
        }
    }

    // --- UI Feedback & Permission Sync ---
    fun refreshPermissions(
        granted: Boolean,
        missingPermissions: List<String> = emptyList(),
    ) {
        localState.update {
            it.copy(
                permissionsGranted = granted,
                permissionMissingList = if (granted) emptyList() else missingPermissions,
            )
        }
    }

    fun consumeNewlySavedFlight() {
        localState.update { it.copy(newlySavedFlight = null) }
    }

    fun clearExportStatusMessage() {
        localState.update { it.copy(exportStatusMessage = null, isExportError = false) }
    }

    fun clearTransferError() = transferManager.clearError()
    fun clearTransferStatusMessage() = transferManager.clearStatusMessage()

    override fun onCleared() {
        super.onCleared()
        onRelease()
    }

    class Factory(
        private val bleTransport: BleTransport,
        private val flightRepository: FlightRepository,
        private val csvExportPort: CsvExportPort,
        private val onRelease: () -> Unit = {},
        private val clockMs: () -> Long = { System.currentTimeMillis() },
        private val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return MainViewModel(
                bleTransport = bleTransport,
                flightRepository = flightRepository,
                csvExportPort = csvExportPort,
                onRelease = onRelease,
                clockMs = clockMs,
                staticThresholdMs = staticThresholdMs,
            ) as T
        }
    }

    companion object {
        fun androidFactory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    val bleClient = AndroidBleGattClient(appContext)
                    val repository = FileFlightRepository(File(appContext.filesDir, "flights"))
                    val csvExporter = AndroidCsvExporter(appContext)
                    return MainViewModel(
                        bleTransport = bleClient,
                        flightRepository = repository,
                        csvExportPort = csvExporter,
                        onRelease = { bleClient.release() },
                    ) as T
                }
            }
        }
    }
}
```

---

### 4.2 `app/src/main/java/com/smartfrisbee/telemetry/ui/theme/Theme.kt`

High-contrast outdoor/field Material 3 color scheme + `TelemetryColors` (`CompositionLocal` `LocalTelemetryColors`) for disc status badges, BLE pill states, and chart series:

- **Light Color Scheme (Default for outdoor sunlight contrast)**:
  - `primary = Color(0xFF0B57D0)`, `onPrimary = Color.White`, `primaryContainer = Color(0xFFD3E3FD)`, `onPrimaryContainer = Color(0xFF041E49)`
  - `secondary = Color(0xFF006A60)`, `onSecondary = Color.White`, `secondaryContainer = Color(0xFFCCFBF1)`, `onSecondaryContainer = Color(0xFF00201C)`
  - `tertiary = Color(0xFFB45309)`, `onTertiary = Color.White`, `tertiaryContainer = Color(0xFFFEF3C7)`, `onTertiaryContainer = Color(0xFF451A03)`
  - `background = Color(0xFFF4F6F9)`, `onBackground = Color(0xFF0F172A)`
  - `surface = Color(0xFFFFFFFF)`, `onSurface = Color(0xFF0F172A)`
  - `surfaceVariant = Color(0xFFE2E8F0)`, `onSurfaceVariant = Color(0xFF334155)`
  - `outline = Color(0xFF94A3B8)`, `outlineVariant = Color(0xFFCBD5E1)`
  - `error = Color(0xFFB91C1C)`, `onError = Color.White`
- **Dark Color Scheme**:
  - `background = Color(0xFF0B1120)`, `surface = Color(0xFF111827)`, `onSurface = Color(0xFFF8FAFC)`, `primary = Color(0xFF93C5FD)`, `secondary = Color(0xFF5EEAD4)`
- **Disc State Badge Palette (`StatusBadgeColors(container, content, accent)`)**:
  - `IDLE` (Grey): Light `(#E2E8F0, #334155, #64748B)` / Dark `(#334155, #E2E8F0, #94A3B8)`
  - `IN_FLIGHT` (Amber): Light `(#FEF3C7, #92400E, #D97706)` / Dark `(#78350F, #FDE68A, #FBBF24)`
  - `STATIC_WAIT` (Blue): Light `(#DBEAFE, #1E40AF, #2563EB)` / Dark `(#1E3A8A, #BFDBFE, #60A5FA)`
  - `TRANSFER_READY` (Green): Light `(#DCFCE7, #166534, #16A34A)` / Dark `(#14532D, #BBF7D0, #4ADE80)`
  - `TRANSFERRING` (Teal): Light `(#CCFBF1, #115E59, #0D9488)` / Dark `(#134E4A, #99F6E4, #2DD4BF)`
  - `UNKNOWN`: Light `(#F1F5F9, #475569, #94A3B8)` / Dark `(#1E293B, #CBD5E1, #64748B)`
- **Typography**:
  - Strong readable weights (`titleLarge` 20sp SemiBold, `titleMedium` 16sp SemiBold, `headlineSmall` 22sp Bold, `labelMedium` 12sp SemiBold) plus `TabularNumeralStyle` (`fontFeatureSettings = "tnum"`) for telemetry numbers.
- **Composable Entry Point**:
  ```kotlin
  @Composable
  fun SmartFrisbeeTheme(
      darkTheme: Boolean = isSystemInDarkTheme(),
      content: @Composable () -> Unit,
  )
  ```
  Exposes `object SmartFrisbeeTheme { val telemetryColors: TelemetryColors @Composable get() = LocalTelemetryColors.current }`.

---

### 4.3 `app/src/main/java/com/smartfrisbee/telemetry/ui/AppNavigation.kt` & `MainActivity.kt`

#### Routes & Bottom Tabs (`AppNavigation.kt`)
- Routes:
  - `AppRoutes.HOME = "home"`
  - `AppRoutes.FLIGHTS = "flights"`
  - `AppRoutes.EXPORT = "export"`
  - `AppRoutes.FLIGHT_DETAIL = "flight/{id}"`
  - `AppRoutes.flightDetail(id: String): String = "flight/${Uri.encode(id)}"`
- Enum `BottomNavTab(val route: String, val label: String, val icon: ImageVector)`:
  - `HOME(AppRoutes.HOME, "Home", Icons.Rounded.BluetoothConnected)` (or `Sensors` / `Home`)
  - `FLIGHTS(AppRoutes.FLIGHTS, "Flights", Icons.AutoMirrored.Rounded.List)` (or `History` / `FlightTakeoff`)
  - `EXPORT(AppRoutes.EXPORT, "Export", Icons.Rounded.Share)` (or `FileDownload`)
- `Scaffold` in `SmartFrisbeeApp(viewModel: MainViewModel, onRequestPermissions: () -> Unit)`:
  - Collect `uiState by viewModel.uiState.collectAsStateWithLifecycle()`.
  - `LaunchedEffect(uiState.newlySavedFlight?.id)`:
    - If `newlySaved != null`: call `viewModel.consumeNewlySavedFlight()`, `viewModel.selectFlight(newlySaved.id)`, and `navController.navigate(AppRoutes.flightDetail(newlySaved.id)) { launchSingleTop = true }`.
  - Bottom `NavigationBar` shown ONLY when `currentRoute in setOf(AppRoutes.HOME, AppRoutes.FLIGHTS, AppRoutes.EXPORT)` (hidden on `flight/{id}`).
  - Tab switching uses `popUpTo(navController.graph.findStartDestination().id) { saveState = true }`, `launchSingleTop = true`, `restoreState = true`.
  - `NavHost(navController = navController, startDestination = AppRoutes.HOME, modifier = Modifier.padding(innerPadding))`:
    - `composable(AppRoutes.HOME)` -> `HomeScreen(...)` (`onViewFlight = { id -> viewModel.selectFlight(id); navController.navigate(AppRoutes.flightDetail(id)) { launchSingleTop = true } }`)
    - `composable(AppRoutes.FLIGHTS)` -> `FlightsScreen(...)` (`onSelectFlight = { id -> viewModel.selectFlight(id); navController.navigate(AppRoutes.flightDetail(id)) { launchSingleTop = true } }`)
    - `composable(AppRoutes.EXPORT)` -> `ExportScreen(...)` (`onOpenFlight = { id -> viewModel.selectFlight(id); navController.navigate(AppRoutes.flightDetail(id)) { launchSingleTop = true } }`)
    - `composable(route = AppRoutes.FLIGHT_DETAIL, arguments = listOf(navArgument("id") { type = NavType.StringType }))`:
      - Extract `val flightId = backStackEntry.arguments?.getString("id").orEmpty()`
      - `LaunchedEffect(flightId) { if (flightId.isNotBlank()) viewModel.selectFlight(flightId) }`
      - `FlightDetailScreen(flightId = flightId, flight = uiState.selectedFlight, ..., onNavigateBack = { if (!navController.popBackStack()) navController.navigate(AppRoutes.FLIGHTS) { launchSingleTop = true } })`

#### Screen Stubs for Iteration 1 Compilability
Create minimal compilable stubs in `ui/screens/HomeScreen.kt`, `FlightDetailScreen.kt`, `FlightsScreen.kt`, `ExportScreen.kt` with the exact signatures above so Iteration 1 builds cleanly (`assembleDebug` + `testDebugUnitTest`). Iterations 2 and 3 replace the file bodies without needing to change `AppNavigation.kt`.

#### `MainActivity.kt`
```kotlin
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.androidFactory(applicationContext)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        syncPermissionState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        syncPermissionState()
        setContent {
            SmartFrisbeeTheme {
                SmartFrisbeeApp(
                    viewModel = viewModel,
                    onRequestPermissions = ::requestBlePermissions,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncPermissionState()
    }

    private fun syncPermissionState() {
        val missing = BlePermissionHelper.missingPermissions(this)
        viewModel.refreshPermissions(
            granted = missing.isEmpty(),
            missingPermissions = missing,
        )
    }

    private fun requestBlePermissions() {
        val missing = BlePermissionHelper.missingPermissions(this)
        if (missing.isEmpty()) {
            syncPermissionState()
        } else {
            permissionLauncher.launch(BlePermissionHelper.requiredPermissions().toTypedArray())
        }
    }
}
```
- **Note on `AndroidManifest.xml` (Non-Blocking Advisory)**: Existing manifest already satisfies all M1/R1/E2E BLE permissions and `FileProvider`. Optionally add `<uses-feature android:name="android.hardware.location" android:required="false" />` if desired so legacy `ACCESS_FINE_LOCATION` (`maxSdkVersion="30"`) never implies GPS hardware requirement.

---

### 4.4 `app/src/test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt`

#### Test Infrastructure
- `MainDispatcherRule(testDispatcher = StandardTestDispatcher())` implementing JUnit `TestWatcher` (`Dispatchers.setMain` / `Dispatchers.resetMain`).
- `TemporaryFolder` JUnit rule for `FileFlightRepository(tempFolder.newFolder(...), ioDispatcher = mainDispatcherRule.testDispatcher)`.
- `FakeBleTransport : BleTransport` (mirrors pattern in `TelemetryTransferManagerTest.kt`, adding `scanStartCount`, `scanStopCount`, `connectRequests`, `disconnectCount`).
- `FakeCsvExportPort : CsvExportPort` (records `exportedFlights`, `sharedFlights`, configurable `exportResultOverride` / `shareResultOverride`).

#### Planned Unit Tests (7 Tests)
1. **`initialStateAndRefreshPermissionsUpdatesPermissionFields`**:
   - Assert initial `AppUiState` (`Disconnected`, empty `flights`, `selectedFlight == null`, `permissionsGranted == false`).
   - Call `refreshPermissions(false, listOf("android.permission.BLUETOOTH_SCAN"))` -> verify `permissionsGranted == false`, `permissionMissingList` matches.
   - Call `refreshPermissions(true)` -> verify `permissionsGranted == true`, `permissionMissingList.isEmpty()`.
2. **`bleActionsAndStaticControlsWireThroughToTransportAndTransferManager`**:
   - Emit `DiscoveredBleDevice`, call `startScan()`, `stopScan()`, `setAutoReconnect(false)`, `connectToDevice("AA:BB:CC:DD:EE:FF")` -> verify `autoConnect = false` forwarded to `FakeBleTransport`.
   - Emit `DiscState.IDLE` -> verify `isStaticControlAllowed == true`; call `calibrateImu()` & `zeroYawVel()` -> verify `0x04` and `0x05` written; call `disconnect()` -> verify disconnected.
3. **`completedTransferPopulatesFlightsAndConsumesNewlySavedFlightOnce`**:
   - Connect, emit `TRANSFER_READY(flightId = 7, sampleCount = 3)` and all 3 samples, `advanceUntilIdle()`.
   - Verify `flights.size == 1`, `transferState.lastSavedFlightMeta?.flightId == 7`, `newlySavedFlight?.flightId == 7`.
   - Call `consumeNewlySavedFlight()` -> verify `newlySavedFlight == null` while `transferState.lastSavedFlightMeta` remains populated.
4. **`selectFlightLoadsFlightAndDeleteFlightClearsSelectedAndNewlySaved`**:
   - Save two flights via `repo.saveFlight(...)`, `advanceUntilIdle()`.
   - Call `selectFlight(f1.id)` -> verify `selectedFlight?.meta?.id == f1.id` and sample count matches.
   - Call `selectFlight("missing")` -> verify `selectedFlight == null` and `selectedFlightError != null`.
   - Re-select `f1.id`, call `deleteFlight(f1.id)` -> verify `flights` removes `f1.id` and `selectedFlight == null`.
5. **`csvExportAndShareReportSuccessAndFailureFeedback`**:
   - Save & select a flight; call `exportCsvToDownloads(flight)` and `shareCsv(flight)` -> verify `FakeCsvExportPort` calls and non-error `exportStatusMessage`.
   - Configure `FakeCsvExportPort` failure and call `exportCsvToDownloadsById(id)` -> verify `isExportError == true` and error message surfaced; call `clearExportStatusMessage()` -> verify cleared.
6. **`pauseTransferDisablesAutoSyncSoTransferReadyDoesNotImmediatelyRestart`**:
   - Default `autoSyncEnabled == true`; connect, emit `TRANSFER_READY(flightId = 9, sampleCount = 5)`, verify `START_TRANSFER(0)`, emit samples `0..1`.
   - Call `viewModel.pauseTransfer()`, `advanceUntilIdle()`.
   - Assert `autoSyncEnabled == false`, `OPCODE_PAUSE_TRANSFER` (`0x03`) sent, `partialBufferedCount == 2`.
   - Emit `STATUS(TRANSFER_READY, flightId = 9, sampleCount = 5)` -> assert NO extra `START_TRANSFER` sent.
   - Call `viewModel.syncNow()`, `advanceUntilIdle()` -> assert `START_TRANSFER(2)` sent to resume from `next_missing_idx`.
7. **`onClearedInvokesOnReleaseViaViewModelStore`**:
   - Construct `MainViewModel` using `ViewModelStore` + `ViewModelProvider(store, MainViewModel.Factory(..., onRelease = { releaseCalls++ }))`.
   - Call `store.clear()` -> assert `releaseCalls == 1`.

---

## 5. Verification Method

After implementing M4 Iteration 1 in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:

1. **Run Full Build & All JVM Unit Tests**:
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   ./gradlew assembleDebug testDebugUnitTest
   ```
   Expected: Exit code `0`, `app-debug.apk` built, all existing M1–M3 tests + 7 new `MainViewModelTest` cases pass.
2. **Inspect Files & Boundaries**:
   - Confirm `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` is untouched (`git status` / mtime check).
   - Confirm `MainViewModel.kt` calls `onRelease()` in `onCleared()` and `androidFactory` instantiates `AndroidBleGattClient` inside `Factory.create(...)`.
   - Confirm `MainActivity.kt` launches `BlePermissionHelper.requiredPermissions()` via `RequestMultiplePermissions` and syncs permission state in `onResume()`.
   - Confirm `AppNavigation.kt` defines 3 bottom tabs (`home`, `flights`, `export`) and `flight/{id}` detail route with back navigation and `consumeNewlySavedFlight()`.
3. **Invalidation Conditions**:
   - Failure of any test in `MainViewModelTest` (especially `pauseTransferDisablesAutoSync...` or `onClearedInvokesOnReleaseViaViewModelStore`).
   - Compilation failure in `assembleDebug` or missing `MainViewModel.Factory` / `androidFactory` signatures.
