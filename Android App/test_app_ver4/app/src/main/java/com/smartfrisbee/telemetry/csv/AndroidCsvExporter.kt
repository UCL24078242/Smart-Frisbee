package com.smartfrisbee.telemetry.csv

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import com.smartfrisbee.telemetry.R
import com.smartfrisbee.telemetry.analysis.SessionAnalysisResult
import com.smartfrisbee.telemetry.analysis.SessionProcessor
import com.smartfrisbee.telemetry.model.CsvExportPort
import com.smartfrisbee.telemetry.model.CsvExportResult
import com.smartfrisbee.telemetry.model.SavedFlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class AndroidCsvExporter(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val shareLauncher: ((Intent) -> Unit)? = null,
) : CsvExportPort {

    private val appContext: Context = context.applicationContext

    private val authority: String
        get() = "${appContext.packageName}.fileprovider"

    override suspend fun exportRawToDownloads(
        flight: SavedFlight,
        throwIndex: Int?,
        analysis: SessionAnalysisResult?,
    ): Result<CsvExportResult> {
        val (fileName, samples) = resolveRawExportPayload(flight, throwIndex, analysis)
        return exportCsvToDownloadsInternal(
            fileName = fileName,
            writerBlock = { writer -> CsvFormatter.writeCsv(samples, writer) },
        )
    }

    override suspend fun shareRawCsv(
        flight: SavedFlight,
        throwIndex: Int?,
        analysis: SessionAnalysisResult?,
    ): Result<CsvExportResult> {
        val (fileName, samples) = resolveRawExportPayload(flight, throwIndex, analysis)
        return shareCsvInternal(
            fileName = fileName,
            chooserTitleRes = R.string.csv_share_chooser_title,
            writerBlock = { writer -> CsvFormatter.writeCsv(samples, writer) },
        )
    }

    override suspend fun exportProcessedToDownloads(
        flight: SavedFlight,
        analysis: SessionAnalysisResult,
        throwIndex: Int?,
    ): Result<CsvExportResult> {
        val fileName = resolveProcessedFileName(flight, throwIndex)
        return exportCsvToDownloadsInternal(
            fileName = fileName,
            writerBlock = { writer ->
                if (throwIndex == null) {
                    AnalysisCsvFormatter.writeSessionProcessedCsv(analysis, writer)
                } else {
                    AnalysisCsvFormatter.writeThrowProcessedCsv(analysis, throwIndex, writer)
                }
            },
        )
    }

    override suspend fun shareProcessedCsv(
        flight: SavedFlight,
        analysis: SessionAnalysisResult,
        throwIndex: Int?,
    ): Result<CsvExportResult> {
        val fileName = resolveProcessedFileName(flight, throwIndex)
        return shareCsvInternal(
            fileName = fileName,
            chooserTitleRes = R.string.processed_csv_share_chooser_title,
            writerBlock = { writer ->
                if (throwIndex == null) {
                    AnalysisCsvFormatter.writeSessionProcessedCsv(analysis, writer)
                } else {
                    AnalysisCsvFormatter.writeThrowProcessedCsv(analysis, throwIndex, writer)
                }
            },
        )
    }

    private fun resolveRawExportPayload(
        flight: SavedFlight,
        throwIndex: Int?,
        analysis: SessionAnalysisResult?,
    ): Pair<String, List<com.smartfrisbee.telemetry.model.RawTelemetrySample>> {
        if (throwIndex == null) {
            return CsvFormatter.defaultRawFileName(flight) to flight.samples
        }
        val resolvedAnalysis = analysis ?: SessionProcessor.process(
            samples = flight.samples,
            sampleRateHz = flight.meta.sampleRateHz,
        )
        val slice = resolvedAnalysis.rawSamplesForThrow(flight.samples, throwIndex)
        return CsvFormatter.defaultRawFileName(flight, throwNumber = throwIndex + 1) to slice
    }

    private fun resolveProcessedFileName(flight: SavedFlight, throwIndex: Int?): String =
        if (throwIndex == null) {
            AnalysisCsvFormatter.defaultProcessedFileName(flight)
        } else {
            AnalysisCsvFormatter.defaultProcessedFileName(flight, throwNumber = throwIndex + 1)
        }

    private suspend fun exportCsvToDownloadsInternal(
        fileName: String,
        writerBlock: (Appendable) -> Unit,
    ): Result<CsvExportResult> =
        try {
            val result = withContext(ioDispatcher) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportViaMediaStoreDownloads(fileName, writerBlock)
                } else {
                    exportViaLegacyAppDownloads(fileName, writerBlock)
                }
            }
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    private suspend fun shareCsvInternal(
        fileName: String,
        chooserTitleRes: Int,
        writerBlock: (Appendable) -> Unit,
    ): Result<CsvExportResult> =
        try {
            val contentUri = withContext(ioDispatcher) {
                val exportsDir = File(appContext.cacheDir, EXPORTS_SUBDIR)
                ensureDirectory(exportsDir)
                val exportFile = File(exportsDir, fileName)
                writeCsvAtomically(exportFile, writerBlock)
                FileProvider.getUriForFile(appContext, authority, exportFile)
            }

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = CSV_MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                clipData = ClipData.newRawUri(fileName, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooserTitle = appContext.getString(chooserTitleRes)
            val chooserIntent = Intent.createChooser(sendIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (shareLauncher == null) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            withContext(mainDispatcher) {
                if (shareLauncher != null) {
                    shareLauncher.invoke(chooserIntent)
                } else {
                    appContext.startActivity(chooserIntent)
                }
            }

            Result.success(
                CsvExportResult(
                    fileName = fileName,
                    destinationLabel = "Share Sheet",
                    uriString = contentUri.toString(),
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportViaMediaStoreDownloads(
        fileName: String,
        writerBlock: (Appendable) -> Unit,
    ): CsvExportResult {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, CSV_MIME_TYPE)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore Downloads entry for $fileName")

        try {
            val outputStream = resolver.openOutputStream(uri)
                ?: throw IOException("Failed to open output stream for $uri")
            outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writerBlock(writer)
                writer.flush()
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, publishValues, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }

        return CsvExportResult(
            fileName = fileName,
            destinationLabel = "Downloads",
            uriString = uri.toString(),
        )
    }

    private fun exportViaLegacyAppDownloads(
        fileName: String,
        writerBlock: (Appendable) -> Unit,
    ): CsvExportResult {
        val targetDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, EXPORTS_SUBDIR)
        ensureDirectory(targetDir)

        val targetFile = File(targetDir, fileName)
        writeCsvAtomically(targetFile, writerBlock)

        val uriString = runCatching {
            FileProvider.getUriForFile(appContext, authority, targetFile).toString()
        }.getOrElse {
            targetFile.toURI().toString()
        }

        return CsvExportResult(
            fileName = fileName,
            destinationLabel = "App Downloads",
            uriString = uriString,
        )
    }

    private fun writeCsvAtomically(targetFile: File, writerBlock: (Appendable) -> Unit) {
        val parentDir = targetFile.parentFile
            ?: throw IOException("Target file has no parent directory: ${targetFile.absolutePath}")
        ensureDirectory(parentDir)
        val safePrefix = targetFile.nameWithoutExtension.takeIf { it.length >= 3 } ?: "csv_export"
        val tempFile = File.createTempFile("${safePrefix}_", ".tmp", parentDir)
        try {
            tempFile.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                writerBlock(writer)
                writer.flush()
            }
            if (targetFile.exists() && !targetFile.delete()) {
                throw IOException("Failed to replace existing file: ${targetFile.absolutePath}")
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }
    }

    private fun ensureDirectory(dir: File) {
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            throw IOException("Failed to create export directory: ${dir.absolutePath}")
        }
    }

    private companion object {
        const val EXPORTS_SUBDIR = "exports"
        const val CSV_MIME_TYPE = "text/csv"
    }
}
