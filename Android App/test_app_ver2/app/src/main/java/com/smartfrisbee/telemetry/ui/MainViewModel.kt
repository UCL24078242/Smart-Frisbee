package com.smartfrisbee.telemetry.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartfrisbee.telemetry.analysis.DemoThrowGenerator
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.analysis.ThrowAnalyzer
import com.smartfrisbee.telemetry.analysis.ThrowerHandedness
import com.smartfrisbee.telemetry.ble.AndroidBleGattClient
import com.smartfrisbee.telemetry.csv.AndroidCsvExporter
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class AppUiState(
    val transferState: TransferUiState = TransferUiState(),
    val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    val discoveredDevices: List<DiscoveredBleDevice> = emptyList(),
    val flights: List<SavedFlightMeta> = emptyList(),
    val selectedFlight: SavedFlight? = null,
    val isSelectedFlightLoading: Boolean = false,
    val selectedFlightError: String? = null,
    val exportSelectedFlightId: String? = null,
    val exportingFlightId: String? = null,
    val isExporting: Boolean = false,
    val lastExportResult: CsvExportResult? = null,
    val exportStatusMessage: String? = null,
    val exportError: String? = null,
    val isExportError: Boolean = false,
    val flightActionMessage: String? = null,
    val flightActionError: String? = null,
    val permissionsGranted: Boolean = false,
    val permissionMissingList: List<String> = emptyList(),
    val newlySavedFlight: SavedFlightMeta? = null,
    val handedness: ThrowerHandedness = ThrowerHandedness.RIGHT,
    val selectedFlightAnalysis: ThrowAnalysisResult? = null,
    val isLoadingDemoThrows: Boolean = false,
)

class MainViewModel(
    private val bleTransport: BleTransport,
    private val flightRepository: FlightRepository,
    private val csvExportPort: CsvExportPort,
    private val onRelease: () -> Unit = {},
    clockMs: () -> Long = { System.currentTimeMillis() },
    private val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    private val loadInitialHandedness: () -> ThrowerHandedness = { ThrowerHandedness.RIGHT },
    private val saveHandedness: (ThrowerHandedness) -> Unit = {},
) : ViewModel() {

    private data class LocalUiState(
        val selectedFlight: SavedFlight? = null,
        val isSelectedFlightLoading: Boolean = false,
        val selectedFlightError: String? = null,
        val exportSelectedFlightId: String? = null,
        val exportingFlightId: String? = null,
        val isExporting: Boolean = false,
        val lastExportResult: CsvExportResult? = null,
        val exportStatusMessage: String? = null,
        val exportError: String? = null,
        val isExportError: Boolean = false,
        val flightActionMessage: String? = null,
        val flightActionError: String? = null,
        val permissionsGranted: Boolean = false,
        val permissionMissingList: List<String> = emptyList(),
        val newlySavedFlight: SavedFlightMeta? = null,
        val handedness: ThrowerHandedness = ThrowerHandedness.RIGHT,
        val selectedFlightAnalysis: ThrowAnalysisResult? = null,
        val isLoadingDemoThrows: Boolean = false,
    )

    private val transferManager = TelemetryTransferManager(
        bleTransport = bleTransport,
        flightRepository = flightRepository,
        scope = viewModelScope,
        staticThresholdMs = staticThresholdMs,
        clockMs = clockMs,
    )

    private val localState = MutableStateFlow(
        LocalUiState(handedness = loadInitialHandedness())
    )
    private var lastHandledSavedFlightId: String? = null
    private var loadFlightJob: Job? = null
    private var loadingFlightId: String? = null
    private val exportMutex = Mutex()
    private var pendingExportCount: Int = 0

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
            exportSelectedFlightId = local.exportSelectedFlightId,
            exportingFlightId = local.exportingFlightId,
            isExporting = local.isExporting,
            lastExportResult = local.lastExportResult,
            exportStatusMessage = local.exportStatusMessage,
            exportError = local.exportError,
            isExportError = local.isExportError,
            flightActionMessage = local.flightActionMessage,
            flightActionError = local.flightActionError,
            permissionsGranted = local.permissionsGranted,
            permissionMissingList = local.permissionMissingList,
            newlySavedFlight = local.newlySavedFlight,
            handedness = local.handedness,
            selectedFlightAnalysis = local.selectedFlightAnalysis,
            isLoadingDemoThrows = local.isLoadingDemoThrows,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppUiState(
            transferState = transferManager.uiState.value,
            staticThresholdMs = staticThresholdMs,
            discoveredDevices = bleTransport.discoveredDevices.value,
            flights = flightRepository.flights.value,
            handedness = localState.value.handedness,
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
        // Disable auto-sync BEFORE pausing so an immediate STATUS(TRANSFER_READY)
        // from the ESP32 does not auto-restart START_TRANSFER.
        transferManager.setAutoSync(false)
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
        loadingFlightId = id
        loadFlightJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    selectedFlight = if (it.selectedFlight?.meta?.id == id) it.selectedFlight else null,
                    isSelectedFlightLoading = true,
                    selectedFlightError = null,
                )
            }
            val result = flightRepository.loadFlight(id)
            if (loadingFlightId == id) {
                loadingFlightId = null
            }
            result.onSuccess { loaded ->
                localState.update { state ->
                    val analysis = ThrowAnalyzer.analyze(
                        samples = loaded.samples,
                        sampleRateHz = loaded.meta.sampleRateHz,
                        handedness = state.handedness,
                    )
                    state.copy(
                        selectedFlight = loaded,
                        selectedFlightAnalysis = analysis,
                        isSelectedFlightLoading = false,
                        selectedFlightError = null,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        selectedFlight = null,
                        selectedFlightAnalysis = null,
                        isSelectedFlightLoading = false,
                        selectedFlightError = err.message ?: "Failed to load flight",
                    )
                }
            }
        }
    }

    fun clearSelectedFlight() {
        loadFlightJob?.cancel()
        loadFlightJob = null
        loadingFlightId = null
        localState.update {
            it.copy(
                selectedFlight = null,
                selectedFlightAnalysis = null,
                isSelectedFlightLoading = false,
                selectedFlightError = null,
            )
        }
    }

    fun setHandedness(handedness: ThrowerHandedness) {
        saveHandedness(handedness)
        localState.update { state ->
            val updatedAnalysis = state.selectedFlight?.let { flight ->
                ThrowAnalyzer.analyze(
                    samples = flight.samples,
                    sampleRateHz = flight.meta.sampleRateHz,
                    handedness = handedness,
                )
            }
            state.copy(
                handedness = handedness,
                selectedFlightAnalysis = updatedAnalysis,
            )
        }
    }

    fun loadDemoThrows() {
        if (localState.value.isLoadingDemoThrows) return
        localState.update {
            it.copy(
                isLoadingDemoThrows = true,
                flightActionMessage = null,
                flightActionError = null,
            )
        }
        viewModelScope.launch {
            var savedCount = 0
            var failureMessage: String? = null
            for (demo in DemoThrowGenerator.generateAllDemoThrows()) {
                val res = flightRepository.saveFlight(
                    flightId = demo.flightId,
                    sampleRateHz = demo.sampleRateHz,
                    samples = demo.samples,
                )
                if (res.isSuccess) {
                    savedCount++
                } else {
                    failureMessage = res.exceptionOrNull()?.message ?: "Failed to save demo flight"
                }
            }
            localState.update {
                it.copy(
                    isLoadingDemoThrows = false,
                    flightActionMessage = if (savedCount > 0) {
                        "Loaded $savedCount demo throws (Backhand, Forehand, Hammer)"
                    } else {
                        null
                    },
                    flightActionError = if (savedCount == 0) failureMessage else null,
                )
            }
        }
    }

    fun selectExportFlight(id: String) {
        localState.update { it.copy(exportSelectedFlightId = id) }
    }

    fun deleteFlight(id: String) {
        viewModelScope.launch {
            val result = flightRepository.deleteFlight(id)
            result.onSuccess {
                val wasLoadingDeleted = loadingFlightId == id
                if (wasLoadingDeleted) {
                    loadFlightJob?.cancel()
                    loadFlightJob = null
                    loadingFlightId = null
                }
                localState.update { state ->
                    val isSelectedDeleted = state.selectedFlight?.meta?.id == id || wasLoadingDeleted
                    state.copy(
                        selectedFlight = if (isSelectedDeleted) null else state.selectedFlight,
                        selectedFlightAnalysis = if (isSelectedDeleted) null else state.selectedFlightAnalysis,
                        isSelectedFlightLoading = if (wasLoadingDeleted) false else state.isSelectedFlightLoading,
                        selectedFlightError = if (isSelectedDeleted) null else state.selectedFlightError,
                        newlySavedFlight = if (state.newlySavedFlight?.id == id) null else state.newlySavedFlight,
                        exportSelectedFlightId = if (state.exportSelectedFlightId == id) null else state.exportSelectedFlightId,
                        flightActionMessage = "Deleted flight",
                        flightActionError = null,
                        exportError = null,
                        isExportError = false,
                    )
                }
            }.onFailure { err ->
                val message = "Failed to delete flight: ${err.message ?: "unknown error"}"
                localState.update {
                    it.copy(
                        flightActionMessage = null,
                        flightActionError = message,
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

    fun exportAnalysisCsvToDownloads(flight: SavedFlight) {
        val analysis = localState.value.selectedFlightAnalysis
            ?.takeIf { localState.value.selectedFlight?.meta?.id == flight.meta.id }
            ?: ThrowAnalyzer.analyze(
                samples = flight.samples,
                sampleRateHz = flight.meta.sampleRateHz,
                handedness = localState.value.handedness,
            )
        runCsvExport(flight) { csvExportPort.exportAnalysisToDownloads(it, analysis) }
    }

    fun exportAnalysisCsvToDownloadsById(id: String) {
        runCsvExportById(id) { loaded ->
            val analysis = ThrowAnalyzer.analyze(
                samples = loaded.samples,
                sampleRateHz = loaded.meta.sampleRateHz,
                handedness = localState.value.handedness,
            )
            csvExportPort.exportAnalysisToDownloads(loaded, analysis)
        }
    }

    fun shareAnalysisCsv(flight: SavedFlight) {
        val analysis = localState.value.selectedFlightAnalysis
            ?.takeIf { localState.value.selectedFlight?.meta?.id == flight.meta.id }
            ?: ThrowAnalyzer.analyze(
                samples = flight.samples,
                sampleRateHz = flight.meta.sampleRateHz,
                handedness = localState.value.handedness,
            )
        runCsvExport(flight) { csvExportPort.shareAnalysisCsv(it, analysis) }
    }

    fun shareAnalysisCsvById(id: String) {
        runCsvExportById(id) { loaded ->
            val analysis = ThrowAnalyzer.analyze(
                samples = loaded.samples,
                sampleRateHz = loaded.meta.sampleRateHz,
                handedness = localState.value.handedness,
            )
            csvExportPort.shareAnalysisCsv(loaded, analysis)
        }
    }

    private fun runCsvExport(
        flight: SavedFlight,
        action: suspend (SavedFlight) -> Result<CsvExportResult>,
    ) {
        pendingExportCount++
        localState.update {
            it.copy(
                isExporting = true,
                exportingFlightId = it.exportingFlightId ?: flight.meta.id,
            )
        }
        viewModelScope.launch {
            try {
                exportMutex.withLock {
                    localState.update {
                        it.copy(
                            isExporting = true,
                            exportingFlightId = flight.meta.id,
                            lastExportResult = null,
                            exportStatusMessage = null,
                            exportError = null,
                            isExportError = false,
                            flightActionMessage = null,
                            flightActionError = null,
                        )
                    }
                    val result = action(flight)
                    result.onSuccess { res ->
                        localState.update {
                            it.copy(
                                lastExportResult = res,
                                exportStatusMessage = "Exported ${res.fileName} (${res.destinationLabel})",
                                exportError = null,
                                isExportError = false,
                            )
                        }
                    }.onFailure { err ->
                        val message = "CSV export failed: ${err.message ?: "unknown error"}"
                        localState.update {
                            it.copy(
                                lastExportResult = null,
                                exportStatusMessage = message,
                                exportError = message,
                                isExportError = true,
                            )
                        }
                    }
                }
            } finally {
                pendingExportCount = (pendingExportCount - 1).coerceAtLeast(0)
                if (pendingExportCount == 0) {
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportingFlightId = null,
                        )
                    }
                }
            }
        }
    }

    private fun runCsvExportById(
        id: String,
        action: suspend (SavedFlight) -> Result<CsvExportResult>,
    ) {
        pendingExportCount++
        localState.update {
            it.copy(
                isExporting = true,
                exportingFlightId = it.exportingFlightId ?: id,
            )
        }
        viewModelScope.launch {
            try {
                exportMutex.withLock {
                    localState.update {
                        it.copy(
                            isExporting = true,
                            exportingFlightId = id,
                            lastExportResult = null,
                            exportStatusMessage = null,
                            exportError = null,
                            isExportError = false,
                            flightActionMessage = null,
                            flightActionError = null,
                        )
                    }
                    val loaded = localState.value.selectedFlight?.takeIf { it.meta.id == id }
                        ?: flightRepository.loadFlight(id).getOrElse { err ->
                            val message = "Failed to load flight for export: ${err.message ?: "unknown error"}"
                            localState.update {
                                it.copy(
                                    lastExportResult = null,
                                    exportStatusMessage = message,
                                    exportError = message,
                                    isExportError = true,
                                )
                            }
                            return@withLock
                        }
                    val result = action(loaded)
                    result.onSuccess { res ->
                        localState.update {
                            it.copy(
                                lastExportResult = res,
                                exportStatusMessage = "Exported ${res.fileName} (${res.destinationLabel})",
                                exportError = null,
                                isExportError = false,
                            )
                        }
                    }.onFailure { err ->
                        val message = "CSV export failed: ${err.message ?: "unknown error"}"
                        localState.update {
                            it.copy(
                                lastExportResult = null,
                                exportStatusMessage = message,
                                exportError = message,
                                isExportError = true,
                            )
                        }
                    }
                }
            } finally {
                pendingExportCount = (pendingExportCount - 1).coerceAtLeast(0)
                if (pendingExportCount == 0) {
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportingFlightId = null,
                        )
                    }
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
        localState.update {
            it.copy(
                lastExportResult = null,
                exportStatusMessage = null,
                exportError = null,
                isExportError = false,
            )
        }
    }

    fun clearFlightActionFeedback() {
        localState.update {
            it.copy(
                flightActionMessage = null,
                flightActionError = null,
            )
        }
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
        private val loadInitialHandedness: () -> ThrowerHandedness = { ThrowerHandedness.RIGHT },
        private val saveHandedness: (ThrowerHandedness) -> Unit = {},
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
                loadInitialHandedness = loadInitialHandedness,
                saveHandedness = saveHandedness,
            ) as T
        }
    }

    companion object {
        private const val PREFS_NAME = "smart_frisbee_v2_prefs"
        private const val KEY_HANDEDNESS = "thrower_handedness"

        fun androidFactory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val bleClient = AndroidBleGattClient(appContext)
                    val repository = FileFlightRepository(File(appContext.filesDir, "flights"))
                    val csvExporter = AndroidCsvExporter(appContext)
                    return MainViewModel(
                        bleTransport = bleClient,
                        flightRepository = repository,
                        csvExportPort = csvExporter,
                        onRelease = { bleClient.release() },
                        loadInitialHandedness = {
                            val raw = prefs.getString(KEY_HANDEDNESS, ThrowerHandedness.RIGHT.name)
                            runCatching { ThrowerHandedness.valueOf(raw ?: ThrowerHandedness.RIGHT.name) }
                                .getOrDefault(ThrowerHandedness.RIGHT)
                        },
                        saveHandedness = { handedness ->
                            prefs.edit().putString(KEY_HANDEDNESS, handedness.name).apply()
                        },
                    ) as T
                }
            }
        }
    }
}
