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
import kotlin.math.abs
import kotlin.math.roundToInt

enum class DiscBadgeTone {
    DISCONNECTED,
    IDLE,
    IN_FLIGHT,
    STATIC_WAIT,
    TRANSFER_READY,
    TRANSFERRING,
    CALIBRATING_IMU,
    CALIBRATING_MAG,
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
     * Decimal KB: sampleCount * 24 / 1000.0 (e.g. 1240 * 24 / 1000.0 = 29.8 KB).
     */
    fun formatPayloadDecimalKb(sampleCount: Long): String {
        val kb = sampleCount.coerceAtLeast(0L).toDouble() *
            BleUuids.TELEMETRY_SAMPLE_BYTES.toDouble() / 1_000.0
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
        val imu = status?.let { if (it.flags.imuOk) "OK" else "FAIL" } ?: "--"
        val mag = status?.let { if (it.flags.magOk) "OK" else "FAIL" } ?: "--"
        return "MTU: $mtu bytes | IMU: $imu | Mag: $mag"
    }

    fun formatCalibrationStatusLine(status: DiscStatus?): String {
        val imuCal = status?.let { if (it.flags.imuCalibrated) "Calibrated" else "Needed" } ?: "--"
        val magCal = status?.let { if (it.flags.magCalibrated) "Calibrated" else "Needed" } ?: "--"
        return "IMU Cal: $imuCal  |  Mag Cal: $magCal"
    }

    fun formatMagCalCoverage(coveredBins: Int, totalBins: Int, coverageFraction: Float): String {
        val safeFraction = (if (coverageFraction.isFinite()) coverageFraction else 0f).coerceIn(0f, 1f)
        val pct = (safeFraction * 100f).roundToInt()
        return "$pct% ($coveredBins / $totalBins orientations)"
    }

    fun formatMagCalVectorUt(mxUt: Double, myUt: Double, mzUt: Double): String {
        val x = if (mxUt.isFinite()) mxUt else 0.0
        val y = if (myUt.isFinite()) myUt else 0.0
        val z = if (mzUt.isFinite()) mzUt else 0.0
        return String.format(Locale.US, "Bx %+.1f  •  By %+.1f  •  Bz %+.1f µT", x, y, z)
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
        val safeFraction = (if (fraction.isFinite()) fraction else 0f).coerceIn(0f, 1f)
        val pct = (safeFraction * 100f).roundToInt()
        return "${formatSampleCount(clampedMs)} / ${formatSampleCount(thresholdMs)} ms ($pct%)"
    }

    fun formatTransferProgressLine(progress: TransferProgress): String {
        val received = formatSampleCount(progress.receivedSamples)
        val total = formatSampleCount(progress.totalSamples)
        val elapsedSec = String.format(Locale.US, "%.1f s", progress.elapsedMs.coerceAtLeast(0L) / 1000.0)
        val safeKbps = progress.throughputKbPerSec.let { if (it.isFinite() && it >= 0.0) it else 0.0 }
        val kbps = String.format(Locale.US, "%.1f KB/s", safeKbps)
        return "$received / $total samples  •  $elapsedSec  •  $kbps"
    }

    fun formatPeakSpeed(speedMps: Double, speedKmh: Double): String {
        val mps = if (speedMps.isFinite() && speedMps >= 0.0) speedMps else 0.0
        val kmh = if (speedKmh.isFinite() && speedKmh >= 0.0) speedKmh else 0.0
        return String.format(Locale.US, "%.1f m/s (%.1f km/h)", mps, kmh)
    }

    fun formatPeakSpin(spinRpm: Double, spinDps: Double): String {
        val safeRpm = if (spinRpm.isFinite()) abs(spinRpm) else 0.0
        val safeDps = if (spinDps.isFinite()) abs(spinDps) else 0.0
        return String.format(Locale.US, "%,.0f RPM (%,.0f deg/s)", safeRpm, safeDps)
    }

    fun formatRpm(rpm: Double): String {
        val safeRpm = if (rpm.isFinite() && rpm >= 0.0) rpm else 0.0
        return String.format(Locale.US, "%,.0f RPM", safeRpm)
    }

    fun formatAvgFlightSpeed(speedMps: Double): String {
        val safeMps = if (speedMps.isFinite() && speedMps >= 0.0) speedMps else 0.0
        return String.format(Locale.US, "%.1f m/s (%.1f km/h)", safeMps, safeMps * 3.6)
    }

    fun formatThrowCount(count: Int): String {
        val safe = count.coerceAtLeast(0)
        return if (safe == 1) "1 throw" else "$safe throws"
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
            DiscState.CALIBRATING_IMU -> DiscBadgeInfo("CALIBRATING_IMU", DiscBadgeTone.CALIBRATING_IMU, shouldPulse = true)
            DiscState.CALIBRATING_MAG -> DiscBadgeInfo("CALIBRATING_MAG", DiscBadgeTone.CALIBRATING_MAG, shouldPulse = true)
            DiscState.UNKNOWN -> DiscBadgeInfo("UNKNOWN", DiscBadgeTone.UNKNOWN, shouldPulse = false)
            null -> DiscBadgeInfo("IDLE", DiscBadgeTone.IDLE, shouldPulse = false)
        }
    }
}
