# Handoff Report — M2 Iteration 1: 15-Column CSV Formatter & Android CSV Exporter (`CsvFormatter`, `AndroidCsvExporter`, `CsvFormatterTest`)

**Core Findings:** Verified all firmware, Python logger, Gradle, manifest, FileProvider, and domain contract requirements for Feature F8. Produced an exact, lint-safe, pure-Kotlin blueprint for `CsvFormatter.kt` (matching the firmware's 15 columns and decimal precisions with `Locale.US` and UTC deterministic filenames), `AndroidCsvExporter.kt` (API 29+ `MediaStore.Downloads` with `IS_PENDING` + API 26–28 `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` fallback + leak-free `FileProvider` `ACTION_SEND` share sheet), and `CsvFormatterTest.kt` JVM unit tests.

---

## 1. Observation

1. **Authoritative 15-Column Header & Precision (`python_telemetry_logger.py` & `esp32_pico_imu_telemetry.ino`)**:
   - `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py:76-81`:
     ```python
     fieldnames = [
         "millis", "roll", "pitch", "yaw",
         "a_lin_x", "a_lin_y", "a_lin_z",
         "vel_x", "vel_y", "vel_z", "speed",
         "mag_spin_dps", "mag_spin_rpm", "mag_spin_hz", "gyro_spin_dps"
     ]
     ```
   - `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino:797-812` and `1320`:
     - Header: `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`
     - Precision per column:
       - `millis`: integer (`Serial.print(millis())`)
       - `roll`, `pitch`, `yaw`: 2 decimals (`Serial.print(..., 2)`)
       - `a_lin_x`, `a_lin_y`, `a_lin_z`: 3 decimals (`Serial.print(..., 3)`)
       - `vel_x`, `vel_y`, `vel_z`, `speed`: 3 decimals (`Serial.print(..., 3)`)
       - `mag_spin_dps`, `mag_spin_rpm`: 2 decimals (`Serial.print(..., 2)`)
       - `mag_spin_hz`: 3 decimals (`Serial.print(..., 3)`)
       - `gyro_spin_dps`: 2 decimals (`Serial.println(gyro_spin_dps, 2)`)

2. **Domain Models & Port Contracts (`Contracts.kt` & `TelemetryModels.kt`)**:
   - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/Contracts.kt:48-57`:
     ```kotlin
     data class CsvExportResult(
         val fileName: String,
         val destinationLabel: String,
         val uriString: String? = null,
     )

     interface CsvExportPort {
         suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult>
         suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult>
     }
     ```
   - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/TelemetryModels.kt:93-111`:
     - `TelemetrySample` fields: `timestampMs: Long` (`0L..0xFFFFFFFFL`), `rollDeg`, `pitchDeg`, `yawDeg`, `aLinXMps2`, `aLinYMps2`, `aLinZMps2`, `velXMps`, `velYMps`, `velZMps`, `speedMps`, `magSpinDps`, `magSpinRpm = magSpinDps / 6.0`, `magSpinHz = magSpinDps / 360.0`, `gyroSpinDps`, `flags: Int`, `reserved: Int`.
     - Note: `ModelContractsTest.kt:168-174` confirms signed `magSpinRpm` and `magSpinHz` when `magSpinDps = -7920.0` (`-1320.0` RPM, `-22.0` Hz), matching `ANDROID_BLE_APP_SPEC.md:132`.
   - `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/TelemetryModels.kt:177-203`:
     - `SavedFlightMeta(id, flightId, savedAtEpochMs, sampleCount, sampleRateHz, durationSec, summary)`
     - `SavedFlight(meta: SavedFlightMeta, samples: List<TelemetrySample>)`
   - `.agents/teamwork/orchestrator_1/PROJECT.md:165-166`:
     - `CsvFormatter.CSV_HEADER = "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`
     - `CsvFormatter.formatCsv(samples: List<TelemetrySample>): String`

3. **Android Manifest, FileProvider Paths, Strings & Gradle Config**:
   - `Android App/test_app_ver1/app/build.gradle.kts:10-46`:
     - `applicationId = "com.smartfrisbee.telemetry"`, `minSdk = 26`, `targetSdk = 35`, `compileSdk = 36`, `JavaVersion.VERSION_17`.
     - `buildFeatures { compose = true }` (`buildConfig` is NOT enabled — `BuildConfig` class is not generated).
     - `testOptions { unitTests.isReturnDefaultValues = true }`.
   - `Android App/test_app_ver1/app/src/main/AndroidManifest.xml:49-57`:
     - `androidx.core.content.FileProvider` with `android:authorities="${applicationId}.fileprovider"`, `android:exported="false"`, `android:grantUriPermissions="true"`, resource `@xml/file_paths`.
     - No `WRITE_EXTERNAL_STORAGE` permission is declared (nor needed with `minSdk = 26`).
   - `Android App/test_app_ver1/app/src/main/res/xml/file_paths.xml:1-18`:
     - `<cache-path name="exports_cache" path="exports/" />` -> `File(context.cacheDir, "exports")`
     - `<files-path name="exports_files" path="exports/" />` -> `File(context.filesDir, "exports")`
     - `<external-files-path name="exports_external_downloads" path="Download/" />` -> `context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` (since `Environment.DIRECTORY_DOWNLOADS == "Download"`).
   - `Android App/test_app_ver1/app/src/main/res/values/strings.xml:6`:
     - `<string name="csv_share_chooser_title">Export Flight Telemetry CSV</string>`

4. **UTC Epoch Verification**:
   - Command: `python3 -c "from datetime import datetime, timezone; print(datetime.fromtimestamp(1700000000, tz=timezone.utc).strftime('%Y%m%d_%H%M%S'))"`
   - Output: `20231114_221320`

---

## 2. Logic Chain

1. **Exact 15-Column Formatting & Locale Safety**:
   - From Observation #1 and #2, `CsvFormatter` must emit `CSV_HEADER` verbatim and format each `TelemetrySample` with the exact 15 columns, omitting `flags` and `reserved`, and using `Locale.US` so decimal points are always `.` even if the device or JVM default locale is e.g. `Locale.FRANCE`.
   - Using `java.util.Formatter(rowBuffer, Locale.US)` inside `writeCsv(samples, writer)` avoids allocating per-sample strings/formatters on large flights (up to ~60k samples in 2 MB PSRAM) while guaranteeing identical output to `formatRow(sample)` via the shared `ROW_FORMAT` constant `"%d,%.2f,%.2f,%.2f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.2f,%.2f,%.3f,%.2f"`.
   - Using `'\n'` line terminators in `writeCsv` and `formatCsv` avoids platform-dependent `System.lineSeparator()` differences across JVM tests and Android devices. Empty sample lists produce `"$CSV_HEADER\n"` (header-only valid CSV).

2. **Pure Kotlin Isolation**:
   - Because `minSdk = 26` and `compileSdk = 36` / `JavaVersion.VERSION_17`, `java.time.Instant`, `java.time.ZoneOffset`, and `java.time.format.DateTimeFormatter` are natively available in both Android runtime (API 26+) and JVM 17 unit tests without any `android.*` imports or desugaring.
   - Formatting `savedAtEpochMs` in `ZoneOffset.UTC` with pattern `"yyyyMMdd_HHmmss"` (`Locale.US`) and zero-padding `flightId` (`padStart(2, '0')` / `"%02d"`) makes `defaultFileName` 100% deterministic across host timezones and locales.

3. **Android Downloads Export (`minSdk = 26`, `targetSdk = 35`)**:
   - From Observation #3, `WRITE_EXTERNAL_STORAGE` is absent from `AndroidManifest.xml`.
   - On API 29+ (`Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q`), `MediaStore.Downloads.EXTERNAL_CONTENT_URI` requires no storage permissions. Setting `IS_PENDING = 1` during write and updating `IS_PENDING = 0` afterward prevents partial-file visibility, and deleting the inserted URI on exception prevents 0-byte orphan entries. Guarding with `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)` satisfies Android Lint (`NewApi`).
   - On API 26–28 (`Build.VERSION.SDK_INT < Build.VERSION_CODES.Q`), `appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` writes to app-external `Download/` without any storage permission, matching `file_paths.xml`'s `exports_external_downloads` path (with `File(appContext.filesDir, "exports")` as secondary fallback if external storage is unmounted, matching `exports_files`). Atomic write via `.tmp` + rename prevents truncated files on failure.

4. **Android Share Sheet & Clean Context Interaction**:
   - From Observation #3, `BuildConfig` is disabled, so the `FileProvider` authority must be `"${appContext.packageName}.fileprovider"` (matching `${applicationId}.fileprovider` in `AndroidManifest.xml:51`).
   - Writing to `File(File(appContext.cacheDir, "exports"), fileName)` matches `file_paths.xml:4-6` (`exports_cache`).
   - Because `CsvExportPort` will be injected into `MainViewModel` (M4), `AndroidCsvExporter` must store `context.applicationContext` (never retaining an `Activity` reference) to prevent memory leaks.
   - Calling `startActivity(chooserIntent)` from an `Application` context requires `Intent.FLAG_ACTIVITY_NEW_TASK` on `chooserIntent`. Setting `sendIntent.clipData = ClipData.newRawUri(fileName, contentUri)` and `Intent.FLAG_GRANT_READ_URI_PERMISSION` on both `sendIntent` and `chooserIntent` ensures receiving apps can read the `FileProvider` URI across all API levels (26–35).
   - Providing optional injectable `ioDispatcher`, `mainDispatcher`, and `shareLauncher: ((Intent) -> Unit)? = null` preserves the clean single-arg `AndroidCsvExporter(context)` call site while enabling deterministic testing and custom Activity-based launching if needed.
   - Rethrowing `CancellationException` before wrapping failures in `Result.failure` preserves structured coroutine cancellation.

---

## 3. Caveats

- **App-side `mag_spin_rpm` / `mag_spin_hz` sign**: In `esp32_pico_imu_telemetry.ino:590-591`, the firmware computes `fabsf(mag_spin_dps) / 6.0f`, whereas `ANDROID_BLE_APP_SPEC.md:132`, `TelemetryModels.kt:106-107`, and `ModelContractsTest.kt:173-174` derive signed `magSpinRpm = magSpinDps / 6.0` and `magSpinHz = magSpinDps / 360.0` from the BLE `int16 mag_spin_dps` field. `CsvFormatter` formats the `TelemetrySample` fields directly (`magSpinRpm`, `magSpinHz`), preserving negative spin values consistently with `TelemetryModels.kt` and `ModelContractsTest.kt`.
- **Single-file line ending**: `CsvFormatter` uses LF (`'\n'`) consistently; Windows tools expecting CRLF are not targeted here because Android/Linux/Python CSV parsers handle LF cleanly and `formatCsv` tests are deterministic across OSes.
- **No source files modified**: Per read-only explorer instructions, no Kotlin files were created or modified in `test_app_ver1`.

---

## 4. Conclusion — Exact Implementation Blueprint

### 4.1 `app/src/main/java/com/smartfrisbee/telemetry/csv/CsvFormatter.kt`

```kotlin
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
```

**Design Checks for `CsvFormatter.kt`:**
- Zero `android.*` imports (pure Kotlin + `java.time`/`java.util`).
- Exact 15-column `CSV_HEADER` matching `python_telemetry_logger.py` and `PROJECT.md`.
- `formatRow`, `writeCsv`, `formatCsv` all force `Locale.US`.
- `timestampMs` formatted as integer `%d` supporting full `uint32` range (`0..4294967295`).
- `flags` and `reserved` omitted.
- `defaultFileName(4, ...)` yields `smart_frisbee_flight_04_<yyyyMMdd_HHmmss>.csv` deterministically in UTC.

---

### 4.2 `app/src/main/java/com/smartfrisbee/telemetry/csv/AndroidCsvExporter.kt`

```kotlin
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

    override suspend fun exportToDownloads(flight: SavedFlight): Result<CsvExportResult> =
        try {
            val result = withContext(ioDispatcher) {
                val fileName = CsvFormatter.defaultFileName(flight)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportViaMediaStoreDownloads(flight, fileName)
                } else {
                    exportViaLegacyAppDownloads(flight, fileName)
                }
            }
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    override suspend fun shareCsv(flight: SavedFlight): Result<CsvExportResult> =
        try {
            val fileName = CsvFormatter.defaultFileName(flight)
            val contentUri = withContext(ioDispatcher) {
                val exportsDir = File(appContext.cacheDir, EXPORTS_SUBDIR)
                ensureDirectory(exportsDir)
                val exportFile = File(exportsDir, fileName)
                writeFlightCsvAtomically(flight, exportFile)
                FileProvider.getUriForFile(appContext, authority, exportFile)
            }

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = CSV_MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                clipData = ClipData.newRawUri(fileName, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooserTitle = appContext.getString(R.string.csv_share_chooser_title)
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
        flight: SavedFlight,
        fileName: String,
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
                CsvFormatter.writeCsv(flight.samples, writer)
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
        flight: SavedFlight,
        fileName: String,
    ): CsvExportResult {
        val targetDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, EXPORTS_SUBDIR)
        ensureDirectory(targetDir)

        val targetFile = File(targetDir, fileName)
        writeFlightCsvAtomically(flight, targetFile)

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

    private fun writeFlightCsvAtomically(flight: SavedFlight, targetFile: File) {
        val parentDir = targetFile.parentFile
            ?: throw IOException("Target file has no parent directory: ${targetFile.absolutePath}")
        val tempFile = File(parentDir, "${targetFile.name}.tmp")
        try {
            tempFile.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                CsvFormatter.writeCsv(flight.samples, writer)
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
```

**Note on `androidx.annotation.RequiresApi`**: `androidx.core:core-ktx:1.18.0` transitively brings `androidx.annotation:annotation`. If desired, `@RequiresApi(Build.VERSION_CODES.Q)` can also be omitted if `Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q` is checked directly (or keep `@RequiresApi(Build.VERSION_CODES.Q)` — Android Lint recognizes both, and `@RequiresApi` guarantees compile-time lint safety for `exportViaMediaStoreDownloads`).

---

### 4.3 `app/src/test/java/com/smartfrisbee/telemetry/csv/CsvFormatterTest.kt`

Test cases to include in `CsvFormatterTest`:
1. `headerMatchesExact15ColumnsFromPythonLogger`:
   - Assert `CsvFormatter.CSV_HEADER == "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`.
   - Assert `CsvFormatter.CSV_HEADER.split(",").size == 15`.
2. `formatRowMatchesEngineeringPrecisionAndOmitsFlagsAndReserved`:
   - Fixture: `timestampMs = 1234L`, `rollDeg = -18.456`, `pitchDeg = 9.204`, `yawDeg = 179.991`, `aLinXMps2 = 1.2344`, `aLinYMps2 = -0.5`, `aLinZMps2 = 9.8066`, `velXMps = 12.3456`, `velYMps = -3.21`, `velZMps = 0.0049`, `speedMps = 12.756`, `magSpinDps = 7920.0` (so `magSpinRpm = 1320.0`, `magSpinHz = 22.0`), `gyroSpinDps = 7910.126`, `flags = 0x0003`, `reserved = 0xBEEF`.
   - Assert exact 15 comma-separated tokens and exact formatted row string:
     `"1234,-18.46,9.20,179.99,1.234,-0.500,9.807,12.346,-3.210,0.005,12.756,7920.00,1320.00,22.000,7910.13"`
   - Assert `flags`/`reserved` values (`3`, `48879`, `BEEF`) do not appear.
3. `formatRowAndFormatCsvUseLocaleUsEvenUnderLocaleFrance`:
   - Save `Locale.getDefault()`, set `Locale.setDefault(Locale.FRANCE)` in `try { ... } finally { Locale.setDefault(original) }`.
   - Format fixture via both `CsvFormatter.formatRow(sample)` and `CsvFormatter.formatCsv(listOf(sample))`.
   - Verify row splits into exactly 15 tokens (no decimal comma!), every float token contains `.` and no `,` inside tokens, matching `Locale.US` output identically.
4. `formatRowHandlesNegativeSpinAndMaxUint32Timestamp`:
   - Fixture: `timestampMs = 0xFFFFFFFFL` (`4294967295L`), `magSpinDps = -7920.0` (`magSpinRpm = -1320.0`, `magSpinHz = -22.0`), `gyroSpinDps = -7915.5`, negative angles/accels/velocities.
   - Assert token `0` is `"4294967295"` (not `"-1"`), token `11` is `"-7920.00"`, token `12` is `"-1320.00"`, token `13` is `"-22.000"`, token `14` is `"-7915.50"`.
5. `formatCsvAndWriteCsvHandleEmptySampleList`:
   - Assert `CsvFormatter.formatCsv(emptyList()) == "${CsvFormatter.CSV_HEADER}\n"`.
   - Assert `val sb = StringBuilder(); CsvFormatter.writeCsv(emptyList(), sb); sb.toString() == "${CsvFormatter.CSV_HEADER}\n"`.
6. `writeCsvMatchesFormatCsvForMultipleSamples`:
   - Format 3 samples via `formatCsv(samples)` and `writeCsv(samples, sb)`.
   - Assert `sb.toString() == csv`.
   - Assert non-empty lines count == 4 (1 header + 3 rows), line 0 equals `CSV_HEADER`, and each data line has 15 columns.
7. `defaultFileNameIsDeterministicAndTimezoneIndependent`:
   - Test `CsvFormatter.defaultFileName(flightId = 4, savedAtEpochMs = 1_700_000_000_000L)` equals `"smart_frisbee_flight_04_20231114_221320.csv"`.
   - Test `TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))` vs `"UTC"` in `try/finally` produces the exact same filename.
   - Test `flightId = 0` -> `smart_frisbee_flight_00_...`, `flightId = 123` -> `smart_frisbee_flight_123_...`, and invalid `flightId = -1` / `65536` throws `IllegalArgumentException`.

---

## 5. Verification Method

Once the M2 worker implements `CsvFormatter.kt`, `AndroidCsvExporter.kt`, and `CsvFormatterTest.kt` inside `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:

1. **Pure-Kotlin Import Check**:
   - Inspect `app/src/main/java/com/smartfrisbee/telemetry/csv/CsvFormatter.kt` and confirm zero `import android.` statements.
2. **Unit Tests (`CsvFormatterTest`)**:
   - Run in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
     `./gradlew testDebugUnitTest --tests "com.smartfrisbee.telemetry.csv.CsvFormatterTest"` (and full `./gradlew testDebugUnitTest`).
   - Expected: exit code `0`, all `CsvFormatterTest` cases pass.
3. **Android Build & Lint Verification (`AndroidCsvExporter`)**:
   - Run in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
     `./gradlew assembleDebug lintDebug`
   - Expected: exit code `0`, zero `NewApi` or `FileProvider` lint errors.
4. **Firmware Untouched Invariant**:
   - Confirm `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` has zero modifications (`git status` / `git diff`).
5. **Invalidation Conditions**:
   - Blueprint becomes invalid if `Contracts.kt` (`CsvExportPort`/`CsvExportResult`), `file_paths.xml` (`exports_cache`), or `AndroidManifest.xml` (`FileProvider` authority) is changed.
