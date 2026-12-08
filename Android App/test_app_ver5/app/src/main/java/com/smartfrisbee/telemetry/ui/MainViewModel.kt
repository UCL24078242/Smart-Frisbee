package com.smartfrisbee.telemetry.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.SessionProcessor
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
import com.smartfrisbee.telemetry.transfer.MagCalUiState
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
    val magCalState: MagCalUiState = MagCalUiState(),
    val staticThresholdMs: Int = TelemetryTransferManager.DEFAULT_STATIC_THRESHOLD_MS,
    val discoveredDevices: List<DiscoveredBleDevice> = emptyList(),
    val flights: List<SavedFlightMeta> = emptyList(),
    val selectedFlight: SavedFlight? = null,
    val isSelectedFlightLoading: Boolean = false,
    val selectedFlightError: String? = null,
    val selectedFlightAnalysis: SessionAnalysisResult? = null,
    val selectedThrowIndex: Int? = null,
    val exportSelectedFlightId: String? = null,
    val exportSelectedFlight: SavedFlight? = null,
    val exportSelectedAnalysis: SessionAnalysisResult? = null,
    val isExportFlightLoading: Boolean = false,
    val exportFlightError: String? = null,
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
)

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
        val selectedFlightAnalysis: SessionAnalysisResult? = null,
        val selectedThrowIndex: Int? = null,
        val exportSelectedFlightId: String? = null,
        val exportSelectedFlight: SavedFlight? = null,
        val exportSelectedAnalysis: SessionAnalysisResult? = null,
        val isExportFlightLoading: Boolean = false,
        val exportFlightError: String? = null,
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
    private var loadingFlightId: String? = null
    private var loadExportFlightJob: Job? = null
    private var loadingExportFlightId: String? = null
    private val exportMutex = Mutex()
    private var pendingExportCount: Int = 0

    val uiState: StateFlow<AppUiState> = combine(
        combine(transferManager.uiState, transferManager.magCalUiState) { transfer, magCal ->
            transfer to magCal
        },
        bleTransport.discoveredDevices,
        flightRepository.flights,
        localState,
    ) { (transfer, magCal), devices, flights, local ->
        AppUiState(
            transferState = transfer,
            magCalState = magCal,
            staticThresholdMs = staticThresholdMs,
            discoveredDevices = devices,
            flights = flights,
            selectedFlight = local.selectedFlight,
            isSelectedFlightLoading = local.isSelectedFlightLoading,
            selectedFlightError = local.selectedFlightError,
            selectedFlightAnalysis = local.selectedFlightAnalysis,
            selectedThrowIndex = local.selectedThrowIndex,
            exportSelectedFlightId = local.exportSelectedFlightId,
            exportSelectedFlight = local.exportSelectedFlight,
            exportSelectedAnalysis = local.exportSelectedAnalysis,
            isExportFlightLoading = local.isExportFlightLoading,
            exportFlightError = local.exportFlightError,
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
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppUiState(
            transferState = transferManager.uiState.value,
            magCalState = transferManager.magCalUiState.value,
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
        viewModelScope.launch {
            flightRepository.flights.collect { flights ->
                if (flights.isEmpty()) {
                    loadExportFlightJob?.cancel()
                    loadExportFlightJob = null
                    loadingExportFlightId = null
                    localState.update {
                        it.copy(
                            exportSelectedFlightId = null,
                            exportSelectedFlight = null,
                            exportSelectedAnalysis = null,
                            isExportFlightLoading = false,
                            exportFlightError = null,
                        )
                    }
                } else {
                    val currentId = localState.value.exportSelectedFlightId
                    val activeMeta = flights.firstOrNull { it.id == currentId } ?: flights.first()
                    val alreadyLoaded = localState.value.exportSelectedFlight?.meta?.id == activeMeta.id
                    val currentlyLoading = loadingExportFlightId == activeMeta.id
                    if (!alreadyLoaded && !currentlyLoading) {
                        loadExportFlightAnalysis(activeMeta.id, updateSelectedId = (currentId == null || flights.none { it.id == currentId }))
                    }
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

    fun setAutoSync(enabled: Boolean) = transferManager.setAutoSync(enabled)
    fun setAutoReconnect(enabled: Boolean) = transferManager.setAutoReconnect(enabled)
    fun refreshStatus() = transferManager.refreshStatus()
    fun forceTransfer() = transferManager.forceTransfer()
    fun clearPsram() = transferManager.clearPsram()

    // --- Sensor Calibration Actions ---
    fun calibrateImu() = transferManager.calibrateImu()
    fun startMagCalibration() = transferManager.startMagCalibration()
    fun stopMagCalibration() = transferManager.stopMagCalibration()
    fun finishAndApplyMagCalibration() = transferManager.finishAndApplyMagCalibration()
    fun resetMagCalibrationUiState() = transferManager.resetMagCalibrationUiState()

    // --- Flight History & Selection Actions ---
    fun selectFlight(id: String) {
        loadFlightJob?.cancel()
        loadingFlightId = id
        loadFlightJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    selectedFlight = if (it.selectedFlight?.meta?.id == id) it.selectedFlight else null,
                    selectedThrowIndex = if (it.selectedFlight?.meta?.id == id) it.selectedThrowIndex else null,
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
                    val analysis = SessionProcessor.process(
                        samples = loaded.samples,
                        sampleRateHz = loaded.meta.sampleRateHz,
                    )
                    val preservedThrow = state.selectedThrowIndex
                        ?.takeIf { idx -> analysis.throws.any { it.throwIndex == idx } }
                    state.copy(
                        selectedFlight = loaded,
                        selectedFlightAnalysis = analysis,
                        selectedThrowIndex = if (state.selectedFlight?.meta?.id == id) preservedThrow else null,
                        isSelectedFlightLoading = false,
                        selectedFlightError = null,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        selectedFlight = null,
                        selectedFlightAnalysis = null,
                        selectedThrowIndex = null,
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
                selectedThrowIndex = null,
                isSelectedFlightLoading = false,
                selectedFlightError = null,
            )
        }
    }

    fun selectThrow(throwIndex: Int?) {
        localState.update { state ->
            val valid = throwIndex?.takeIf { idx ->
                state.selectedFlightAnalysis?.throws?.any { it.throwIndex == idx } == true
            }
            state.copy(selectedThrowIndex = valid)
        }
    }

    fun selectExportFlight(id: String) {
        localState.update { it.copy(exportSelectedFlightId = id) }
        loadExportFlightAnalysis(id, updateSelectedId = false)
    }

    private fun loadExportFlightAnalysis(id: String, updateSelectedId: Boolean) {
        loadExportFlightJob?.cancel()
        loadingExportFlightId = id
        loadExportFlightJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    exportSelectedFlightId = if (updateSelectedId) id else it.exportSelectedFlightId,
                    isExportFlightLoading = true,
                    exportFlightError = null,
                )
            }
            val cachedSelected = localState.value.selectedFlight?.takeIf { it.meta.id == id }
            if (cachedSelected != null) {
                if (loadingExportFlightId == id) loadingExportFlightId = null
                localState.update { state ->
                    val analysis = state.selectedFlightAnalysis
                        ?.takeIf { state.selectedFlight?.meta?.id == id }
                        ?: SessionProcessor.process(
                            samples = cachedSelected.samples,
                            sampleRateHz = cachedSelected.meta.sampleRateHz,
                        )
                    state.copy(
                        exportSelectedFlight = cachedSelected,
                        exportSelectedAnalysis = analysis,
                        isExportFlightLoading = false,
                        exportFlightError = null,
                    )
                }
                return@launch
            }

            val result = flightRepository.loadFlight(id)
            if (loadingExportFlightId == id) {
                loadingExportFlightId = null
            }
            result.onSuccess { loaded ->
                localState.update { state ->
                    val analysis = SessionProcessor.process(
                        samples = loaded.samples,
                        sampleRateHz = loaded.meta.sampleRateHz,
                    )
                    state.copy(
                        exportSelectedFlight = loaded,
                        exportSelectedAnalysis = analysis,
                        isExportFlightLoading = false,
                        exportFlightError = null,
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        exportSelectedFlight = null,
                        exportSelectedAnalysis = null,
                        isExportFlightLoading = false,
                        exportFlightError = err.message ?: "Failed to load flight throws",
                    )
                }
            }
        }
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
                val wasLoadingExportDeleted = loadingExportFlightId == id
                if (wasLoadingExportDeleted) {
                    loadExportFlightJob?.cancel()
                    loadExportFlightJob = null
                    loadingExportFlightId = null
                }
                localState.update { state ->
                    val isSelectedDeleted = state.selectedFlight?.meta?.id == id || wasLoadingDeleted
                    val isExportDeleted = state.exportSelectedFlightId == id || state.exportSelectedFlight?.meta?.id == id
                    state.copy(
                        selectedFlight = if (isSelectedDeleted) null else state.selectedFlight,
                        selectedFlightAnalysis = if (isSelectedDeleted) null else state.selectedFlightAnalysis,
                        selectedThrowIndex = if (isSelectedDeleted) null else state.selectedThrowIndex,
                        isSelectedFlightLoading = if (wasLoadingDeleted) false else state.isSelectedFlightLoading,
                        selectedFlightError = if (isSelectedDeleted) null else state.selectedFlightError,
                        newlySavedFlight = if (state.newlySavedFlight?.id == id) null else state.newlySavedFlight,
                        exportSelectedFlightId = if (state.exportSelectedFlightId == id) null else state.exportSelectedFlightId,
                        exportSelectedFlight = if (isExportDeleted) null else state.exportSelectedFlight,
                        exportSelectedAnalysis = if (isExportDeleted) null else state.exportSelectedAnalysis,
                        isExportFlightLoading = if (wasLoadingExportDeleted) false else state.isExportFlightLoading,
                        exportFlightError = if (isExportDeleted) null else state.exportFlightError,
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
    fun exportRawToDownloads(flight: SavedFlight, throwIndex: Int? = null) {
        val analysis = if (throwIndex != null) resolveAnalysisFor(flight) else null
        runCsvExport(flight) { csvExportPort.exportRawToDownloads(it, throwIndex = throwIndex, analysis = analysis) }
    }

    fun exportRawToDownloadsById(id: String, throwIndex: Int? = null) {
        runCsvExportById(id) { loaded ->
            val analysis = if (throwIndex != null) resolveAnalysisFor(loaded) else null
            csvExportPort.exportRawToDownloads(loaded, throwIndex = throwIndex, analysis = analysis)
        }
    }

    fun shareRawCsv(flight: SavedFlight, throwIndex: Int? = null) {
        val analysis = if (throwIndex != null) resolveAnalysisFor(flight) else null
        runCsvExport(flight) { csvExportPort.shareRawCsv(it, throwIndex = throwIndex, analysis = analysis) }
    }

    fun shareRawCsvById(id: String, throwIndex: Int? = null) {
        runCsvExportById(id) { loaded ->
            val analysis = if (throwIndex != null) resolveAnalysisFor(loaded) else null
            csvExportPort.shareRawCsv(loaded, throwIndex = throwIndex, analysis = analysis)
        }
    }

    fun exportProcessedToDownloads(flight: SavedFlight, throwIndex: Int? = null) {
        val analysis = resolveAnalysisFor(flight)
        runCsvExport(flight) { csvExportPort.exportProcessedToDownloads(it, analysis = analysis, throwIndex = throwIndex) }
    }

    fun exportProcessedToDownloadsById(id: String, throwIndex: Int? = null) {
        runCsvExportById(id) { loaded ->
            val analysis = resolveAnalysisFor(loaded)
            csvExportPort.exportProcessedToDownloads(loaded, analysis = analysis, throwIndex = throwIndex)
        }
    }

    fun shareProcessedCsv(flight: SavedFlight, throwIndex: Int? = null) {
        val analysis = resolveAnalysisFor(flight)
        runCsvExport(flight) { csvExportPort.shareProcessedCsv(it, analysis = analysis, throwIndex = throwIndex) }
    }

    fun shareProcessedCsvById(id: String, throwIndex: Int? = null) {
        runCsvExportById(id) { loaded ->
            val analysis = resolveAnalysisFor(loaded)
            csvExportPort.shareProcessedCsv(loaded, analysis = analysis, throwIndex = throwIndex)
        }
    }

    fun exportCsvToDownloads(flight: SavedFlight) = exportRawToDownloads(flight, throwIndex = null)
    fun exportCsvToDownloadsById(id: String) = exportRawToDownloadsById(id, throwIndex = null)
    fun shareCsv(flight: SavedFlight) = shareRawCsv(flight, throwIndex = null)
    fun shareCsvById(id: String) = shareRawCsvById(id, throwIndex = null)

    private fun resolveAnalysisFor(flight: SavedFlight): SessionAnalysisResult {
        val state = localState.value
        state.selectedFlightAnalysis
            ?.takeIf { state.selectedFlight?.meta?.id == flight.meta.id }
            ?.let { return it }
        state.exportSelectedAnalysis
            ?.takeIf { state.exportSelectedFlight?.meta?.id == flight.meta.id }
            ?.let { return it }
        return SessionProcessor.process(
            samples = flight.samples,
            sampleRateHz = flight.meta.sampleRateHz,
        )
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
                        ?: localState.value.exportSelectedFlight?.takeIf { it.meta.id == id }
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
