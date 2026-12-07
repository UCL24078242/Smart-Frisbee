package com.smartfrisbee.telemetry.csv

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

    const val ANALYSIS_CSV_HEADER: String =
        "t_rel_sec,pos_x_fwd_m,pos_y_left_m,pos_z_up_m,vel_x_fwd_mps,vel_y_left_mps,vel_z_up_mps,speed_mps,roll_deg,pitch_deg,spin_dps"

    private const val ROW_FORMAT: String =
        "%.3f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%.3f,%.2f,%.2f,%.1f"

    private val FILENAME_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    fun writeAnalysisCsv(analysis: ThrowAnalysisResult, writer: Appendable) {
        writer.append("# throw_type,").append(analysis.throwType.label).append('\n')
        writer.append("# release_shape,").append(analysis.releaseShape.label).append('\n')
        writer.append("# handedness,").append(analysis.handedness.label).append('\n')
        writer.append(String.format(Locale.US, "# confidence,%.2f\n", analysis.confidence))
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
            formatRowInto(formatter, pt)
            writer.append(rowBuffer).append('\n')
        }
    }

    fun formatAnalysisCsv(analysis: ThrowAnalysisResult): String {
        val sb = StringBuilder(512 + analysis.preReleasePath.size * 96)
        writeAnalysisCsv(analysis, sb)
        return sb.toString()
    }

    fun defaultFileName(flightId: Int, savedAtEpochMs: Long): String {
        require(flightId in 0..0xFFFF) {
            "flightId must be uint16 (0..65535), got $flightId"
        }
        val paddedFlightId = flightId.toString().padStart(2, '0')
        val formattedTimestamp = FILENAME_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(savedAtEpochMs))
        return "smart_frisbee_analysis_${paddedFlightId}_${formattedTimestamp}.csv"
    }

    fun defaultFileName(meta: SavedFlightMeta): String =
        defaultFileName(flightId = meta.flightId, savedAtEpochMs = meta.savedAtEpochMs)

    fun defaultFileName(flight: SavedFlight): String =
        defaultFileName(meta = flight.meta)

    private fun formatRowInto(formatter: Formatter, pt: SpatialTrajectoryPoint) {
        formatter.format(
            Locale.US,
            ROW_FORMAT,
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
