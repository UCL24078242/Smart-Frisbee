package com.smartfrisbee.telemetry.model

import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface BleTransport {
    val connectionState: StateFlow<BleConnectionState>
    val discoveredDevices: StateFlow<List<DiscoveredBleDevice>>
    val mtu: StateFlow<Int>
    val rssi: StateFlow<Int?>
    val statusPackets: Flow<ByteArray>
    val dataPackets: Flow<ByteArray>

    fun startScan()
    fun stopScan()
    fun connect(address: String, autoConnect: Boolean = true)
    fun disconnect()
    fun setAutoReconnect(enabled: Boolean)

    suspend fun readStatus(): Result<ByteArray>
    suspend fun writeControl(payload: ByteArray): Result<Unit>
}

interface FlightRepository {
    val flights: StateFlow<List<SavedFlightMeta>>

    suspend fun saveFlight(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<RawTelemetrySample>,
    ): Result<SavedFlightMeta>

    suspend fun loadFlight(id: String): Result<SavedFlight>
    suspend fun deleteFlight(id: String): Result<Unit>

    suspend fun savePartialBuffer(
        flightId: Int,
        sampleCount: Int,
        sampleRateHz: Int,
        samples: Array<RawTelemetrySample?>,
        receivedMask: BooleanArray,
    )

    suspend fun loadPartialBuffer(): PartialTransferState?
    suspend fun clearPartialBuffer()
}

data class CsvExportResult(
    val fileName: String,
    val destinationLabel: String,
    val uriString: String? = null,
)

interface CsvExportPort {
    suspend fun exportRawToDownloads(
        flight: SavedFlight,
        throwIndex: Int? = null,
        analysis: SessionAnalysisResult? = null,
    ): Result<CsvExportResult>

    suspend fun shareRawCsv(
        flight: SavedFlight,
        throwIndex: Int? = null,
        analysis: SessionAnalysisResult? = null,
    ): Result<CsvExportResult>

    suspend fun exportProcessedToDownloads(
        flight: SavedFlight,
        analysis: SessionAnalysisResult,
        throwIndex: Int? = null,
    ): Result<CsvExportResult>

    suspend fun shareProcessedCsv(
        flight: SavedFlight,
        analysis: SessionAnalysisResult,
        throwIndex: Int? = null,
    ): Result<CsvExportResult>

    suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> =
        exportRawToDownloads(flight, throwIndex = null, analysis = null)

    suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> =
        shareRawCsv(flight, throwIndex = null, analysis = null)
}
