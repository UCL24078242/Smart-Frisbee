package com.smartfrisbee.telemetry.csv

import com.smartfrisbee.telemetry.model.RawTelemetrySample
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Formatter
import java.util.Locale

object CsvFormatter {

    const val RAW_CSV_HEADER: String =
        "timestamp_ms,ax_raw,ay_raw,az_raw,gx_raw,gy_raw,gz_raw,mx_raw,my_raw,mz_raw,ax_g,ay_g,az_g,ax_mps2,ay_mps2,az_mps2,gx_dps,gy_dps,gz_dps,mx_ut,my_ut,mz_ut,flags"

    const val CSV_HEADER: String = RAW_CSV_HEADER

    private const val ROW_FORMAT: String =
        "%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%d"

    private val FILENAME_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    fun formatRow(sample: RawTelemetrySample): String =
        String.format(
            Locale.US,
            ROW_FORMAT,
            sample.timestampMs,
            sample.axRaw,
            sample.ayRaw,
            sample.azRaw,
            sample.gxRaw,
            sample.gyRaw,
            sample.gzRaw,
            sample.mxRaw,
            sample.myRaw,
            sample.mzRaw,
            sample.axG,
            sample.ayG,
            sample.azG,
            sample.axMps2,
            sample.ayMps2,
            sample.azMps2,
            sample.gxDps,
            sample.gyDps,
            sample.gzDps,
            sample.mxUt,
            sample.myUt,
            sample.mzUt,
            sample.flags,
        )

    fun writeCsv(samples: List<RawTelemetrySample>, writer: Appendable) {
        writer.append(RAW_CSV_HEADER).append('\n')
        if (samples.isEmpty()) return

        val rowBuffer = StringBuilder(192)
        val formatter = Formatter(rowBuffer, Locale.US)
        for (sample in samples) {
            rowBuffer.setLength(0)
            formatter.format(
                Locale.US,
                ROW_FORMAT,
                sample.timestampMs,
                sample.axRaw,
                sample.ayRaw,
                sample.azRaw,
                sample.gxRaw,
                sample.gyRaw,
                sample.gzRaw,
                sample.mxRaw,
                sample.myRaw,
                sample.mzRaw,
                sample.axG,
                sample.ayG,
                sample.azG,
                sample.axMps2,
                sample.ayMps2,
                sample.azMps2,
                sample.gxDps,
                sample.gyDps,
                sample.gzDps,
                sample.mxUt,
                sample.myUt,
                sample.mzUt,
                sample.flags,
            )
            writer.append(rowBuffer).append('\n')
        }
    }

    fun formatCsv(samples: List<RawTelemetrySample>): String {
        val estimatedCapacity = RAW_CSV_HEADER.length + 1 + samples.size * 160
        val sb = StringBuilder(estimatedCapacity)
        writeCsv(samples, sb)
        return sb.toString()
    }

    fun defaultRawFileName(
        flightId: Int,
        savedAtEpochMs: Long,
        throwNumber: Int? = null,
    ): String {
        require(flightId in 0..0xFFFF) {
            "flightId must be uint16 (0..65535), got $flightId"
        }
        val paddedFlightId = flightId.toString().padStart(2, '0')
        val formattedTimestamp = FILENAME_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(savedAtEpochMs))
        return if (throwNumber != null) {
            require(throwNumber >= 1) { "throwNumber must be >= 1, got $throwNumber" }
            "smart_frisbee_raw_flight_${paddedFlightId}_throw_${throwNumber}_${formattedTimestamp}.csv"
        } else {
            "smart_frisbee_raw_flight_${paddedFlightId}_${formattedTimestamp}.csv"
        }
    }

    fun defaultRawFileName(meta: SavedFlightMeta, throwNumber: Int? = null): String =
        defaultRawFileName(flightId = meta.flightId, savedAtEpochMs = meta.savedAtEpochMs, throwNumber = throwNumber)

    fun defaultRawFileName(flight: SavedFlight, throwNumber: Int? = null): String =
        defaultRawFileName(meta = flight.meta, throwNumber = throwNumber)

    fun defaultFileName(flightId: Int, savedAtEpochMs: Long): String =
        defaultRawFileName(flightId, savedAtEpochMs, throwNumber = null)

    fun defaultFileName(meta: SavedFlightMeta): String =
        defaultRawFileName(meta, throwNumber = null)

    fun defaultFileName(flight: SavedFlight): String =
        defaultRawFileName(flight, throwNumber = null)
}
