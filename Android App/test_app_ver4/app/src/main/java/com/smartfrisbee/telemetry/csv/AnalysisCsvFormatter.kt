package com.smartfrisbee.telemetry.csv

import com.smartfrisbee.telemetry.analysis.DetectedThrow
import com.smartfrisbee.telemetry.analysis.ProcessedSample
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.SpatialTrajectoryPoint
import com.smartfrisbee.telemetry.analysis.ThrowAnalysisResult
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Formatter
import java.util.Locale

object AnalysisCsvFormatter {

    const val PROCESSED_CSV_HEADER: String =
        "sample_idx,timestamp_ms,time_sec,accel_mag_mps2,accel_mag_g,a_lin_x_mps2,a_lin_y_mps2,a_lin_z_mps2,speed_mps,roll_deg,pitch_deg,yaw_deg,gyro_rpm,mag_rpm,throw_index,phase"

    const val ANALYSIS_CSV_HEADER: String =
        "t_rel_sec,pos_x_fwd_m,pos_y_left_m,pos_z_up_m,vel_x_fwd_mps,vel_y_left_mps,vel_z_up_mps,speed_mps,roll_deg,pitch_deg,spin_dps"

    private const val PROCESSED_ROW_FORMAT: String =
        "%d,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%.2f,%.2f,%.2f,%.2f,%d,%s"

    private const val SPATIAL_ROW_FORMAT: String =
        "%.3f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%.3f,%.2f,%.2f,%.1f"

    private val FILENAME_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    fun writeSessionProcessedCsv(analysis: SessionAnalysisResult, writer: Appendable) {
        writer.append("# sample_rate_hz,").append(analysis.sampleRateHz.toString()).append('\n')
        writer.append("# throw_count,").append(analysis.throwCount.toString()).append('\n')
        writer.append(String.format(Locale.US, "# avg_flight_speed_mps,%.3f\n", analysis.avgFlightSpeedMps))
        writer.append(String.format(Locale.US, "# peak_speed_mps,%.3f\n", analysis.peakSpeedMps))
        writer.append(String.format(Locale.US, "# avg_mag_rpm,%.2f\n", analysis.avgMagRpm))
        writer.append(String.format(Locale.US, "# peak_mag_rpm,%.2f\n", analysis.peakMagRpm))
        writer.append(String.format(Locale.US, "# peak_gyro_rpm,%.2f\n", analysis.peakGyroRpm))
        writeProcessedCsv(analysis.processedSamples, writer)
    }

    fun formatSessionProcessedCsv(analysis: SessionAnalysisResult): String {
        val sb = StringBuilder(512 + analysis.processedSamples.size * 128)
        writeSessionProcessedCsv(analysis, sb)
        return sb.toString()
    }

    fun writeThrowProcessedCsv(
        analysis: SessionAnalysisResult,
        throwIndex: Int,
        writer: Appendable,
    ) {
        val detected = analysis.throws.firstOrNull { it.throwIndex == throwIndex }
            ?: throw IllegalArgumentException("Throw index $throwIndex not found (throwCount=${analysis.throwCount})")
        writeThrowMetadataComments(detected, writer)
        val slice = analysis.processedSamplesForThrow(throwIndex)
        writeProcessedCsv(slice, writer)
    }

    fun formatThrowProcessedCsv(analysis: SessionAnalysisResult, throwIndex: Int): String {
        val slice = analysis.processedSamplesForThrow(throwIndex)
        val sb = StringBuilder(512 + slice.size * 128)
        writeThrowProcessedCsv(analysis, throwIndex, sb)
        return sb.toString()
    }

    fun writeProcessedCsv(samples: List<ProcessedSample>, writer: Appendable) {
        writer.append(PROCESSED_CSV_HEADER).append('\n')
        if (samples.isEmpty()) return

        val rowBuffer = StringBuilder(160)
        val formatter = Formatter(rowBuffer, Locale.US)
        for (sample in samples) {
            rowBuffer.setLength(0)
            formatProcessedRowInto(formatter, sample)
            writer.append(rowBuffer).append('\n')
        }
    }

    fun formatProcessedCsv(samples: List<ProcessedSample>): String {
        val sb = StringBuilder(PROCESSED_CSV_HEADER.length + 1 + samples.size * 128)
        writeProcessedCsv(samples, sb)
        return sb.toString()
    }

    fun writeAnalysisCsv(analysis: ThrowAnalysisResult, writer: Appendable) {
        writer.append(String.format(Locale.US, "# quality_score,%d\n", analysis.quality.overallScore))
        writer.append("# quality_tier,").append(analysis.quality.tier.label).append('\n')
        writer.append(String.format(Locale.US, "# stability_score,%d\n", analysis.quality.stabilityScore))
        writer.append(String.format(Locale.US, "# spin_score,%d\n", analysis.quality.spinScore))
        writer.append(String.format(Locale.US, "# speed_score,%d\n", analysis.quality.speedScore))
        writer.append(String.format(Locale.US, "# smoothness_score,%d\n", analysis.quality.smoothnessScore))
        writer.append(String.format(Locale.US, "# release_time_sec,%.3f\n", analysis.releaseTimeSec))
        writer.append(String.format(Locale.US, "# pre_release_window_sec,%.3f\n", analysis.spatialMetrics.windowDurationSec))
        writer.append(ANALYSIS_CSV_HEADER).append('\n')

        if (analysis.preReleasePath.isEmpty()) return

        val rowBuffer = StringBuilder(128)
        val formatter = Formatter(rowBuffer, Locale.US)
        for (pt in analysis.preReleasePath) {
            rowBuffer.setLength(0)
            formatSpatialRowInto(formatter, pt)
            writer.append(rowBuffer).append('\n')
        }
    }

    fun formatAnalysisCsv(analysis: ThrowAnalysisResult): String {
        val sb = StringBuilder(512 + analysis.preReleasePath.size * 96)
        writeAnalysisCsv(analysis, sb)
        return sb.toString()
    }

    fun defaultProcessedFileName(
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
            "smart_frisbee_processed_flight_${paddedFlightId}_throw_${throwNumber}_${formattedTimestamp}.csv"
        } else {
            "smart_frisbee_processed_flight_${paddedFlightId}_${formattedTimestamp}.csv"
        }
    }

    fun defaultProcessedFileName(meta: SavedFlightMeta, throwNumber: Int? = null): String =
        defaultProcessedFileName(flightId = meta.flightId, savedAtEpochMs = meta.savedAtEpochMs, throwNumber = throwNumber)

    fun defaultProcessedFileName(flight: SavedFlight, throwNumber: Int? = null): String =
        defaultProcessedFileName(meta = flight.meta, throwNumber = throwNumber)

    fun defaultFileName(flightId: Int, savedAtEpochMs: Long): String =
        defaultProcessedFileName(flightId, savedAtEpochMs, throwNumber = null)

    fun defaultFileName(meta: SavedFlightMeta): String =
        defaultProcessedFileName(meta, throwNumber = null)

    fun defaultFileName(flight: SavedFlight): String =
        defaultProcessedFileName(flight, throwNumber = null)

    private fun writeThrowMetadataComments(detected: DetectedThrow, writer: Appendable) {
        writer.append("# throw_number,").append(detected.throwNumber.toString()).append('\n')
        writer.append(String.format(Locale.US, "# release_time_sec,%.3f\n", detected.releaseTimeSec))
        writer.append(String.format(Locale.US, "# landing_time_sec,%.3f\n", detected.landingTimeSec))
        writer.append(String.format(Locale.US, "# avg_flight_speed_mps,%.3f\n", detected.avgFlightSpeedMps))
        writer.append(String.format(Locale.US, "# peak_flight_speed_mps,%.3f\n", detected.peakFlightSpeedMps))
        writer.append(String.format(Locale.US, "# avg_mag_rpm,%.2f\n", detected.avgMagRpm))
        writer.append(String.format(Locale.US, "# peak_mag_rpm,%.2f\n", detected.peakMagRpm))
        writer.append(String.format(Locale.US, "# avg_gyro_rpm,%.2f\n", detected.avgGyroRpm))
        writer.append(String.format(Locale.US, "# peak_gyro_rpm,%.2f\n", detected.peakGyroRpm))
    }

    private fun formatProcessedRowInto(formatter: Formatter, s: ProcessedSample) {
        formatter.format(
            Locale.US,
            PROCESSED_ROW_FORMAT,
            s.sampleIndex,
            s.timestampMs,
            s.timeSec,
            s.accelMagMps2,
            s.accelMagG,
            s.aLinXMps2,
            s.aLinYMps2,
            s.aLinZMps2,
            s.speedMps,
            s.rollDeg,
            s.pitchDeg,
            s.yawDeg,
            s.gyroRpm,
            s.magRpm,
            s.throwIndex,
            s.phase.name,
        )
    }

    private fun formatSpatialRowInto(formatter: Formatter, pt: SpatialTrajectoryPoint) {
        formatter.format(
            Locale.US,
            SPATIAL_ROW_FORMAT,
            pt.timeBeforeReleaseSec,
            pt.xForwardM,
            pt.yLeftM,
            pt.zUpM,
            pt.vxForwardMps,
            pt.vyLeftMps,
            pt.vzUpMps,
            pt.speedMps,
            pt.rollDeg,
            pt.pitchDeg,
            pt.spinDps,
        )
    }
}
