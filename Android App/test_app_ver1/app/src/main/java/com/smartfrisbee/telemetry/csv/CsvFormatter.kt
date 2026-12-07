package com.smartfrisbee.telemetry.csv

import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Formatter
import java.util.Locale

object CsvFormatter {

    const val CSV_HEADER: String =
        "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"

    private const val ROW_FORMAT: String =
        "%d,%.2f,%.2f,%.2f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.2f,%.2f,%.3f,%.2f"

    private val FILENAME_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    fun formatRow(sample: TelemetrySample): String =
        String.format(
            Locale.US,
            ROW_FORMAT,
            sample.timestampMs,
            sample.rollDeg,
            sample.pitchDeg,
            sample.yawDeg,
            sample.aLinXMps2,
            sample.aLinYMps2,
            sample.aLinZMps2,
            sample.velXMps,
            sample.velYMps,
            sample.velZMps,
            sample.speedMps,
            sample.magSpinDps,
            sample.magSpinRpm,
            sample.magSpinHz,
            sample.gyroSpinDps,
        )

    fun writeCsv(samples: List<TelemetrySample>, writer: Appendable) {
        writer.append(CSV_HEADER).append('\n')
        if (samples.isEmpty()) return

        val rowBuffer = StringBuilder(128)
        val formatter = Formatter(rowBuffer, Locale.US)
        for (sample in samples) {
            rowBuffer.setLength(0)
            formatter.format(
                Locale.US,
                ROW_FORMAT,
                sample.timestampMs,
                sample.rollDeg,
                sample.pitchDeg,
                sample.yawDeg,
                sample.aLinXMps2,
                sample.aLinYMps2,
                sample.aLinZMps2,
                sample.velXMps,
                sample.velYMps,
                sample.velZMps,
                sample.speedMps,
                sample.magSpinDps,
                sample.magSpinRpm,
                sample.magSpinHz,
                sample.gyroSpinDps,
            )
            writer.append(rowBuffer).append('\n')
        }
    }

    fun formatCsv(samples: List<TelemetrySample>): String {
        val estimatedCapacity = CSV_HEADER.length + 1 + samples.size * 112
        val sb = StringBuilder(estimatedCapacity)
        writeCsv(samples, sb)
        return sb.toString()
    }

    fun defaultFileName(flightId: Int, savedAtEpochMs: Long): String {
        require(flightId in 0..0xFFFF) {
            "flightId must be uint16 (0..65535), got $flightId"
        }
        val paddedFlightId = flightId.toString().padStart(2, '0')
        val formattedTimestamp = FILENAME_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(savedAtEpochMs))
        return "smart_frisbee_flight_${paddedFlightId}_${formattedTimestamp}.csv"
    }

    fun defaultFileName(meta: SavedFlightMeta): String =
        defaultFileName(flightId = meta.flightId, savedAtEpochMs = meta.savedAtEpochMs)

    fun defaultFileName(flight: SavedFlight): String =
        defaultFileName(meta = flight.meta)
}
