# Handoff Report — Feature F9 Blueprint (`FileFlightRepository.kt` & `FileFlightRepositoryTest.kt`)

**Core Finding:** `FileFlightRepository` can be implemented in pure Kotlin/JVM with zero `android.*` imports by taking `storageRootDir: File`, persisting committed flights via atomic `.tmp` + `fsync` + rename of `<id>.bin` (exact 32-byte little-endian `TelemetrySample` records) prior to atomic `flights_index.json` updates via `kotlinx-serialization-json` (`1.11.0`), and persisting partial transfers via a single atomic `partial_transfer.bin` sparse-indexed binary file under a `Mutex` on `Dispatchers.IO`.

---

## 1. Observation

1. **`FlightRepository` Contract** (`Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/Contracts.kt:24-46`):
   - `val flights: StateFlow<List<SavedFlightMeta>>`
   - `suspend fun saveFlight(flightId: Int, sampleRateHz: Int, samples: List<TelemetrySample>): Result<SavedFlightMeta>`
   - `suspend fun loadFlight(id: String): Result<SavedFlight>`
   - `suspend fun deleteFlight(id: String): Result<Unit>`
   - `suspend fun savePartialBuffer(flightId: Int, sampleCount: Int, sampleRateHz: Int, samples: Array<TelemetrySample?>, receivedMask: BooleanArray)`
   - `suspend fun loadPartialBuffer(): PartialTransferState?`
   - `suspend fun clearPartialBuffer()`
2. **Domain Models & Bounds** (`TelemetryModels.kt:93-243`, `BleUuids.kt:17`):
   - `BleUuids.TELEMETRY_SAMPLE_BYTES = 32`.
   - `TelemetrySample` enforces: `timestampMs in 0L..0xFFFFFFFFL`, `speedMps >= 0.0`, `flags in 0..0xFFFF`, `reserved in 0..0xFFFF`.
   - `TelemetrySample` has default parameters `magSpinRpm: Double = magSpinDps / 6.0` and `magSpinHz: Double = magSpinDps / 360.0` (`TelemetryModels.kt:106-107`). Calling `.copy(magSpinDps = ...)` does not recompute those defaults; constructing `TelemetrySample(...)` directly does.
   - `SavedFlightMeta` requires `id.isNotBlank()`, `flightId in 0..0xFFFF`, `sampleCount >= 0`, `sampleRateHz in 0..0xFFFF`. `model/` classes do not carry `@Serializable` annotations.
   - `PartialTransferState` requires `flightId in 0..0xFFFF`, `sampleCount >= 0`, `sampleRateHz in 0..0xFFFF`, `samples.size == sampleCount`, `receivedMask.size == sampleCount`, and provides `receivedCount`, `nextMissingIdx`, `isComplete`.
3. **Wire / Record Binary Layout** (`Android App/ANDROID_BLE_APP_SPEC.md:117-135`):
   - `0..3`: `uint32 timestamp_ms` (ms)
   - `4..5`: `int16 roll_cdeg` (`deg * 100`)
   - `6..7`: `int16 pitch_cdeg` (`deg * 100`)
   - `8..9`: `int16 yaw_cdeg` (`deg * 100`)
   - `10..11`: `int16 a_lin_x_cms2` (`m/s^2 * 100`)
   - `12..13`: `int16 a_lin_y_cms2` (`m/s^2 * 100`)
   - `14..15`: `int16 a_lin_z_cms2` (`m/s^2 * 100`)
   - `16..17`: `int16 vel_x_cms` (`m/s * 100`)
   - `18..19`: `int16 vel_y_cms` (`m/s * 100`)
   - `20..21`: `int16 vel_z_cms` (`m/s * 100`)
   - `22..23`: `uint16 speed_cms` (`m/s * 100`, unsigned `0..65535`)
   - `24..25`: `int16 mag_spin_dps` (`deg/s * 1`)
   - `26..27`: `int16 gyro_spin_dps` (`deg/s * 1`)
   - `28..29`: `uint16 flags` (`0..65535`)
   - `30..31`: `uint16 reserved` (`0..65535`)
4. **Build Dependencies** (`Android App/test_app_ver1/app/build.gradle.kts:7, 71-75`):
   - `org.jetbrains.kotlin.plugin.serialization` (`2.3.21`) is applied.
   - `kotlinx-serialization-json:1.11.0`, `kotlinx-coroutines-android:1.11.0`, `junit:junit:4.13.2`, and `kotlinx-coroutines-test:1.11.0` are already declared.
5. **Summary Reference Formula** (`ModelContractsTest.kt:420-432`, `ANDROID_BLE_APP_SPEC.md:60-65, 77`):
   - `durationSec = if (sampleRateHz > 0) samples.size.toDouble() / sampleRateHz.toDouble() else 0.0`
   - `peakSpeedMps = samples.maxOfOrNull { it.speedMps } ?: 0.0`
   - `peakSpeedKmh = peakSpeedMps * 3.6`
   - `peakSpinRpm = samples.maxOfOrNull { abs(it.magSpinRpm) } ?: 0.0`
   - `peakSpinDps = samples.maxOfOrNull { abs(it.magSpinDps) } ?: 0.0`
   - `maxAbsRollDeg = samples.maxOfOrNull { abs(it.rollDeg) } ?: 0.0`
   - `maxAbsPitchDeg = samples.maxOfOrNull { abs(it.pitchDeg) } ?: 0.0`

---

## 2. Logic Chain

1. **Pure-JVM Boundary & Dependency Injection**:
   - Accepting `storageRootDir: File` (plus optional `clockEpochMs: () -> Long = { System.currentTimeMillis() }`, `summaryCalculator: (Int, Int, List<TelemetrySample>) -> FlightSummary = ::computeDefaultFlightSummary`, `ioDispatcher: CoroutineDispatcher = Dispatchers.IO`) keeps `FileFlightRepository` completely free of `android.*` dependencies, avoids compile-time coupling while `FlightSummaryCalculator` is built in parallel, and enables deterministic unit tests for newest-first sorting and concurrent I/O.
2. **Flight ID Uniqueness & Newest-First Ordering**:
   - Generating `id = "flight_${flightId}_${savedAtEpochMs}_${UUID.randomUUID().toString().take(8)}"` guarantees filename-safe, collision-free IDs even when multiple flights with the same `flightId` are saved within the same millisecond in tests.
   - Prepending the new `SavedFlightMeta` to the existing list and calling `.sortedByDescending { it.savedAtEpochMs }` preserves newest-first ordering even on identical millisecond timestamps (Kotlin's `sortedByDescending` is stable).
3. **32-Byte Record Fidelity & Unsigned Handling**:
   - Encoding scales floating-point fields with `kotlin.math.round(...)` before converting to `Short` (preventing IEEE-754 truncation like `12.3399999` -> `1233`) and clamps finite values to `Short.MIN_VALUE..Short.MAX_VALUE` (signed) or `0..0xFFFF` (unsigned `speed_cms`, `flags`, `reserved`). Non-finite values (`NaN`/`Infinity`) throw `IllegalArgumentException` so `saveFlight` returns `Result.failure`.
   - Decoding reads `timestamp_ms` with `buffer.int.toLong() and 0xFFFFFFFFL` and `speed_cms`, `flags`, `reserved` with `buffer.short.toInt() and 0xFFFF`, preventing sign-extension bugs on values >= `32768` (`speedMps >= 327.68 m/s`, `flags`/`reserved` bit 15).
4. **Atomic Persistence & `ACK_FLIGHT` Safety**:
   - `saveFlight` writes `<id>.bin.tmp`, flushes and `fd.sync()`s, and atomically moves to `<id>.bin` (`ATOMIC_MOVE` + `REPLACE_EXISTING`, falling back to `REPLACE_EXISTING` only if `AtomicMoveNotSupportedException` is thrown by the host filesystem).
   - Only after `<id>.bin` succeeds does it write `flights_index.json.tmp`, `fd.sync()`, and atomically move to `flights_index.json`.
   - If `flights_index.json` write fails, `<id>.bin` is deleted as rollback, `_flights` is untouched, and `Result.failure` is returned. Thus `Result.success` is impossible unless both files are durably persisted.
5. **Overflow & Corrupt File Protection in `loadFlight`**:
   - Rejects blank IDs or path traversal characters (`/`, `\`, `..`).
   - Validates `meta.sampleCount in 0..MAX_SAMPLE_COUNT` (e.g., `5_000_000`, well above ESP32's 2 MB PSRAM capacity of ~65,536 samples).
   - Computes `expectedBytes = meta.sampleCount.toLong() * 32L` in `Long` arithmetic (preventing `Int` overflow when `sampleCount > 67_108_863`), checks `binFile.length() % 32L == 0L` and `binFile.length() == expectedBytes`, and reads in bounded streaming buffers (e.g., 8 KB = 256 samples).
6. **Single-File Atomic Partial Buffer (`partial_transfer.bin`)**:
   - Storing partial transfers in two separate files (`partial_transfer.json` + `partial_samples.bin`) creates a crash window between the two renames where old metadata could point to new sample bytes.
   - Using a single atomic binary file `partial_transfer.bin` (written to `partial_transfer.bin.tmp` -> `fd.sync()` -> atomic rename) with magic header `"SFPT0001"` + `(flightId, sampleCount, sampleRateHz, receivedCount)` + sorted `(int32 index, 32-byte sample)` entries eliminates cross-file tear, keeps unreceived slots compact on disk, and enforces `(samples[i] != null) == receivedMask[i]` both on write (strict `require`) and on load (reconstructed directly from stored `(index, sample)` pairs).
7. **Thread Safety**:
   - All public suspend methods (`saveFlight`, `loadFlight`, `deleteFlight`, `savePartialBuffer`, `loadPartialBuffer`, `clearPartialBuffer`) acquire `mutex.withLock` and run I/O inside `withContext(ioDispatcher)`.

---

## 3. Blueprint: `FileFlightRepository.kt`

Target path: `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/storage/FileFlightRepository.kt`

### 3.1 Class Signature & Files Layout

```kotlin
package com.smartfrisbee.telemetry.storage

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class FileFlightRepository(
    private val storageRootDir: File,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val summaryCalculator: (Int, Int, List<TelemetrySample>) -> FlightSummary = ::computeDefaultFlightSummary,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FlightRepository {

    companion object {
        const val INDEX_FILE_NAME: String = "flights_index.json"
        const val PARTIAL_FILE_NAME: String = "partial_transfer.bin"
        private const val SCHEMA_VERSION: Int = 1
        private const val SAMPLE_BYTES: Int = BleUuids.TELEMETRY_SAMPLE_BYTES // 32
        private const val PARTIAL_MAGIC: Long = 0x53465054_30303031L // "SFPT0001"
        private const val PARTIAL_HEADER_BYTES: Int = 24 // 8B magic + 4x4B ints
        private const val PARTIAL_ENTRY_BYTES: Int = 4 + SAMPLE_BYTES // 36
        private const val MAX_SAMPLE_COUNT: Int = 5_000_000 // ~160 MB safety cap
        private const val STREAM_BUFFER_SAMPLES: Int = 256 // 8 KB
    }
    ...
}
```

Files inside `storageRootDir`:
- `flights_index.json` (and transient `flights_index.json.tmp`)
- `<id>.bin` (and transient `<id>.bin.tmp`)
- `partial_transfer.bin` (and transient `partial_transfer.bin.tmp`)

### 3.2 `@Serializable` Private DTOs

```kotlin
@Serializable
private data class FlightsIndexDto(
    val schemaVersion: Int = SCHEMA_VERSION,
    val flights: List<SavedFlightMetaDto> = emptyList(),
)

@Serializable
private data class SavedFlightMetaDto(
    val id: String,
    val flightId: Int,
    val savedAtEpochMs: Long,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val durationSec: Double,
    val summary: FlightSummaryDto,
)

@Serializable
private data class FlightSummaryDto(
    val flightId: Int,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val durationSec: Double,
    val peakSpeedMps: Double,
    val peakSpeedKmh: Double,
    val peakSpinRpm: Double,
    val peakSpinDps: Double,
    val maxAbsRollDeg: Double,
    val maxAbsPitchDeg: Double,
)
```

`Json` instance:
```kotlin
private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = false
}
```

### 3.3 Startup Initialization

- `private val mutex = Mutex()`
- `private val _flights = MutableStateFlow(loadInitialIndex())`
- `override val flights: StateFlow<List<SavedFlightMeta>> = _flights.asStateFlow()`
- `loadInitialIndex()`:
  - If `!indexFile.isFile`, return `emptyList()`.
  - Otherwise read UTF-8 text, decode `FlightsIndexDto`, map to `SavedFlightMeta` (validating each DTO via `SavedFlightMeta`'s `init` checks), sort `sortedByDescending { it.savedAtEpochMs }`.
  - Wrap in `try { ... } catch (_: Exception) { emptyList() }` so a corrupted index on startup never crashes instantiation.

### 3.4 Method Specifications

#### `saveFlight(flightId: Int, sampleRateHz: Int, samples: List<TelemetrySample>): Result<SavedFlightMeta>`
Under `withContext(ioDispatcher)` + `mutex.withLock`:
1. Validate `flightId in 0..0xFFFF`, `sampleRateHz in 0..0xFFFF`, `samples.size <= MAX_SAMPLE_COUNT`.
2. Ensure `ensureStorageDirExists()` (calls `storageRootDir.mkdirs()` if absent; throws `IOException` if `!storageRootDir.isDirectory`).
3. Compute `savedAt = clockEpochMs()`, `id = "flight_${flightId}_${savedAt}_${UUID.randomUUID().toString().take(8)}"`.
4. Compute `summary = summaryCalculator(flightId, sampleRateHz, samples)` and `meta = SavedFlightMeta(id, flightId, savedAt, samples.size, sampleRateHz, summary.durationSec, summary)`.
5. Write `samples` to `File(storageRootDir, "$id.bin.tmp")` in 8 KB little-endian `ByteBuffer` batches -> `flush()` -> `fd.sync()` -> close -> atomic move to `File(storageRootDir, "$id.bin")`. Clean up `.tmp` on failure.
6. Compute `updated = (listOf(meta) + _flights.value).sortedByDescending { it.savedAtEpochMs }`.
7. Write `FlightsIndexDto(SCHEMA_VERSION, updated.map { it.toDto() })` to `flights_index.json.tmp` -> `flush()` -> `fd.sync()` -> close -> atomic move to `flights_index.json`.
   - If step 7 fails: best-effort `binFile.delete()` and `tmpIndexFile.delete()`, leave `_flights.value` unchanged, rethrow to outer `Result.failure`.
8. Set `_flights.value = updated` and return `Result.success(meta)`.
9. Rethrow `CancellationException`; catch `Exception` and return `Result.failure(e)`.

#### `loadFlight(id: String): Result<SavedFlight>`
Under `withContext(ioDispatcher)` + `mutex.withLock`:
1. Validate `isSafeId(id)` (`id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")`). If invalid -> `Result.failure(IllegalArgumentException(...))`.
2. Lookup `meta = _flights.value.firstOrNull { it.id == id }` -> if null, return `Result.failure(NoSuchElementException("Flight not found: $id"))`.
3. Check `meta.sampleCount in 0..MAX_SAMPLE_COUNT` -> if not, return `Result.failure(IOException("Invalid sampleCount: ${meta.sampleCount}"))`.
4. Check `binFile = File(storageRootDir, "$id.bin")`: if `!binFile.isFile` -> `Result.failure(FileNotFoundException(...))`.
5. Validate file size:
   - `val fileSize = binFile.length()`
   - `val expectedSize = meta.sampleCount.toLong() * SAMPLE_BYTES.toLong()`
   - If `fileSize % SAMPLE_BYTES != 0L || fileSize != expectedSize` -> `Result.failure(IOException(...))`.
6. Stream `binFile` in 32-byte-aligned chunks (`readFully`-style loop checking EOF/short reads) and decode each 32-byte record with `ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)` into `TelemetrySample`.
7. Verify `samples.size == meta.sampleCount`; return `Result.success(SavedFlight(meta, samples))`.

#### `deleteFlight(id: String): Result<Unit>`
Under `withContext(ioDispatcher)` + `mutex.withLock`:
1. Validate `isSafeId(id)` -> `Result.failure(IllegalArgumentException(...))`.
2. Check `meta` exists in `_flights.value` -> if not, return `Result.failure(NoSuchElementException("Flight not found: $id"))`.
3. Compute `updated = _flights.value.filterNot { it.id == id }`.
4. Atomically update `flights_index.json` FIRST (`tmp` -> `fd.sync()` -> atomic move) so index never points to a deleted binary if write fails.
5. Update `_flights.value = updated`.
6. Delete `File(storageRootDir, "$id.bin")` (and any stale `.bin.tmp`). If `binFile.exists() && !binFile.delete()` return `Result.failure(IOException(...))`; otherwise return `Result.success(Unit)`.

#### `savePartialBuffer(flightId: Int, sampleCount: Int, sampleRateHz: Int, samples: Array<TelemetrySample?>, receivedMask: BooleanArray)`
1. Validate arguments BEFORE touching disk (throws `IllegalArgumentException` on contract violation):
   - `require(flightId in 0..0xFFFF)`
   - `require(sampleCount in 0..MAX_SAMPLE_COUNT)`
   - `require(sampleRateHz in 0..0xFFFF)`
   - `require(samples.size == sampleCount)`
   - `require(receivedMask.size == sampleCount)`
   - `for (i in 0 until sampleCount) { require((samples[i] != null) == receivedMask[i]) { "Inconsistent partial buffer at index $i: sample=${samples[i] != null}, mask=${receivedMask[i]}" } }`
2. Under `withContext(ioDispatcher)` + `mutex.withLock`:
   - `ensureStorageDirExists()`
   - Count `receivedCount = receivedMask.count { it }`.
   - Write `partial_transfer.bin.tmp`:
     - Header (24 bytes, Big-Endian or Little-Endian consistently — use `ByteOrder.LITTLE_ENDIAN` everywhere):
       - `long`: `PARTIAL_MAGIC`
       - `int`: `flightId`
       - `int`: `sampleCount`
       - `int`: `sampleRateHz`
       - `int`: `receivedCount`
     - Entries (36 bytes each, for `i in 0 until sampleCount` where `receivedMask[i]`):
       - `int`: `i`
       - `32 bytes`: encoded `samples[i]!!`
     - `flush()`, `fd.sync()`, close, atomic move to `partial_transfer.bin`.

#### `loadPartialBuffer(): PartialTransferState?`
Under `withContext(ioDispatcher)` + `mutex.withLock`:
1. If `!partialFile.isFile`, return `null`.
2. Validate `fileSize >= PARTIAL_HEADER_BYTES.toLong()`.
3. Read 24-byte header (`LITTLE_ENDIAN`):
   - Check `magic == PARTIAL_MAGIC`
   - Check `flightId in 0..0xFFFF`
   - Check `sampleCount in 0..MAX_SAMPLE_COUNT`
   - Check `sampleRateHz in 0..0xFFFF`
   - Check `receivedCount in 0..sampleCount`
   - Check `fileSize == PARTIAL_HEADER_BYTES.toLong() + receivedCount.toLong() * PARTIAL_ENTRY_BYTES.toLong()`
4. Allocate `samples = arrayOfNulls<TelemetrySample>(sampleCount)` and `mask = BooleanArray(sampleCount)`.
5. Read `receivedCount` entries of 36 bytes:
   - Read `idx = entryBuf.int`
   - Validate `idx in (lastIdx + 1) until sampleCount` (strictly increasing, in bounds, no duplicates)
   - Decode 32-byte `TelemetrySample`
   - Set `samples[idx] = sample`, `mask[idx] = true`, `lastIdx = idx`
6. Return `PartialTransferState(flightId, sampleCount, sampleRateHz, samples.toList(), mask.toList())`.
7. If any validation/EOF/IO error indicates corruption, return `null` cleanly (do not crash).

#### `clearPartialBuffer()`
Under `withContext(ioDispatcher)` + `mutex.withLock`:
- Delete `partial_transfer.bin` and `partial_transfer.bin.tmp` if they exist.

### 3.5 Exact 32-Byte Codec Helpers (Inside `FileFlightRepository.kt`)

```kotlin
private fun encodeSample(sample: TelemetrySample, out: ByteBuffer) {
    out.putInt(sample.timestampMs.toInt())
    out.putShort(scaleToInt16(sample.rollDeg, 100.0, "rollDeg"))
    out.putShort(scaleToInt16(sample.pitchDeg, 100.0, "pitchDeg"))
    out.putShort(scaleToInt16(sample.yawDeg, 100.0, "yawDeg"))
    out.putShort(scaleToInt16(sample.aLinXMps2, 100.0, "aLinXMps2"))
    out.putShort(scaleToInt16(sample.aLinYMps2, 100.0, "aLinYMps2"))
    out.putShort(scaleToInt16(sample.aLinZMps2, 100.0, "aLinZMps2"))
    out.putShort(scaleToInt16(sample.velXMps, 100.0, "velXMps"))
    out.putShort(scaleToInt16(sample.velYMps, 100.0, "velYMps"))
    out.putShort(scaleToInt16(sample.velZMps, 100.0, "velZMps"))
    out.putShort(scaleToUInt16(sample.speedMps, 100.0, "speedMps"))
    out.putShort(scaleToInt16(sample.magSpinDps, 1.0, "magSpinDps"))
    out.putShort(scaleToInt16(sample.gyroSpinDps, 1.0, "gyroSpinDps"))
    out.putShort((sample.flags and 0xFFFF).toShort())
    out.putShort((sample.reserved and 0xFFFF).toShort())
}

private fun scaleToInt16(value: Double, scale: Double, name: String): Short {
    require(value.isFinite()) { "$name must be finite, got $value" }
    return (value * scale).roundToLong()
        .coerceIn(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong())
        .toShort()
}

private fun scaleToUInt16(value: Double, scale: Double, name: String): Short {
    require(value.isFinite() && value >= 0.0) { "$name must be finite and >= 0, got $value" }
    return (value * scale).roundToLong()
        .coerceIn(0L, 0xFFFFL)
        .toInt()
        .toShort()
}

private fun decodeSample(buf: ByteBuffer): TelemetrySample {
    val timestampMs = buf.int.toLong() and 0xFFFFFFFFL
    val rollDeg = buf.short.toDouble() / 100.0
    val pitchDeg = buf.short.toDouble() / 100.0
    val yawDeg = buf.short.toDouble() / 100.0
    val aLinXMps2 = buf.short.toDouble() / 100.0
    val aLinYMps2 = buf.short.toDouble() / 100.0
    val aLinZMps2 = buf.short.toDouble() / 100.0
    val velXMps = buf.short.toDouble() / 100.0
    val velYMps = buf.short.toDouble() / 100.0
    val velZMps = buf.short.toDouble() / 100.0
    val speedMps = (buf.short.toInt() and 0xFFFF).toDouble() / 100.0
    val magSpinDps = buf.short.toDouble()
    val gyroSpinDps = buf.short.toDouble()
    val flags = buf.short.toInt() and 0xFFFF
    val reserved = buf.short.toInt() and 0xFFFF
    return TelemetrySample(
        timestampMs = timestampMs,
        rollDeg = rollDeg,
        pitchDeg = pitchDeg,
        yawDeg = yawDeg,
        aLinXMps2 = aLinXMps2,
        aLinYMps2 = aLinYMps2,
        aLinZMps2 = aLinZMps2,
        velXMps = velXMps,
        velYMps = velYMps,
        velZMps = velZMps,
        speedMps = speedMps,
        magSpinDps = magSpinDps,
        gyroSpinDps = gyroSpinDps,
        flags = flags,
        reserved = reserved,
    )
}
```

### 3.6 Atomic File Move Helper

```kotlin
private fun atomicReplace(tmpFile: File, targetFile: File) {
    try {
        Files.move(
            tmpFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
            tmpFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }
}
```

---

## 4. Blueprint: `FileFlightRepositoryTest.kt`

Target path: `Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/storage/FileFlightRepositoryTest.kt`

Uses `org.junit.Rule` + `org.junit.rules.TemporaryFolder` and `kotlinx.coroutines.test.runTest`. Zero Android dependencies.

| Test Case | What It Verifies |
| :--- | :--- |
| `emptyDirectoryStartsEmptyAndReturnsNullPartial` | `flights.value` is empty, `loadPartialBuffer()` returns `null`, `loadFlight("missing")` & `deleteFlight("missing")` return `Result.failure`. |
| `saveAndLoadRoundTripPreservesAllSampleFieldsAndFileSize` | Saves a flight containing extreme/boundary values (`timestampMs = 0xFFFFFFFFL`, negative & positive `roll/pitch/yaw/accel/vel`, `speedMps = 400.0` > `Short.MAX_VALUE`, `magSpinDps = -7920.0`, `gyroSpinDps = 32767.0`, `flags = 0x8003`, `reserved = 0xABCD`). Asserts exact `<id>.bin` length `== samples.size * 32`, `flights.value` updated, and all 15+ fields (`magSpinRpm`, `magSpinHz`, `isZuptActive`, `isMagHandoverActive`, `reserved`) round-trip identically. |
| `persistsAndSortsNewestFirstAcrossFreshRepositoryInstance` | Saves 3 flights with timestamps `1000L`, `3000L`, `2000L` (plus a tie at `3000L`). Creates a brand-new `FileFlightRepository(dir)`, asserts `flights.value` is ordered `[tie@3000, first@3000, 2000, 1000]` and `loadFlight` succeeds on each. |
| `deleteFlightRemovesFromIndexStateFlowAndDisk` | Saves 2 flights, deletes 1, asserts `flights.value` has 1 remaining, deleted `<id>.bin` is removed from disk, `loadFlight(deletedId)` fails, and reload on fresh instance still shows only 1 flight. |
| `loadFlightGuardsAgainstCorruptTruncatedAndOverflowFiles` | (a) Truncated `.bin` (not a multiple of 32 bytes) -> `Result.failure`. (b) `.bin` shorter/longer than `sampleCount * 32` -> `Result.failure`. (c) Missing `.bin` -> `Result.failure`. (d) Tampered `flights_index.json` with `sampleCount = Int.MAX_VALUE` (overflow if multiplied in `Int`) -> `Result.failure` (no OOM/crash). (e) Path traversal `id = "../evil"` -> `Result.failure`. |
| `saveFlightAtomicFailureLeavesIndexAndStateClean` | (a) `storageRootDir` is a regular file -> `saveFlight` returns `Result.failure`, `flights.value` stays empty. (b) Pre-existing valid flight + non-empty directory placed at `flights_index.json` (or `flights_index.json.tmp` blocked as a non-empty dir so move/create fails even as root) -> `saveFlight` returns `Result.failure`, new `<id>.bin` is rolled back (not left orphaned), `_flights.value` unchanged! |
| `partialBufferSaveReloadWithGapsAndClear` | Saves partial buffer (`flightId = 7`, `sampleCount = 6`, `sampleRateHz = 100`, indices `0, 1, 3, 5` populated with distinct values including unsigned `speedMps`/`flags`/`reserved`, indices `2, 4` null). Creates fresh `FileFlightRepository(dir)`, calls `loadPartialBuffer()`, verifies `receivedCount == 4`, `nextMissingIdx == 2`, `!isComplete`, exact fields at `0, 1, 3, 5`, nulls at `2, 4`. Calls `clearPartialBuffer()`, verifies `loadPartialBuffer() == null` across fresh instance. |
| `partialBufferRejectsMismatchedMaskAndSurvivesCorruptFile` | (a) `samples[i] != null` with `receivedMask[i] == false` (and vice-versa) throws `IllegalArgumentException` without overwriting prior valid partial buffer. (b) Overwriting `partial_transfer.bin` with truncated/bad-magic bytes makes `loadPartialBuffer()` return `null` safely. |
| `concurrentSavesAndPartialUpdatesAreThreadSafe` | Launches 16 concurrent `async` `saveFlight` calls + `savePartialBuffer` calls on `Dispatchers.Default`; asserts all succeed, `flights.value.size == 16`, and every flight loads cleanly. |

---

## 5. Caveats

- `FileFlightRepository` uses a self-contained `computeDefaultFlightSummary` default lambda matching `ModelContractsTest.kt:420-432` and `ANDROID_BLE_APP_SPEC.md:60-65, 77` so it compiles and tests independently of `FlightSummaryCalculator.kt`; once `FlightSummaryCalculator` is implemented, callers may optionally pass `FlightSummaryCalculator::calculate` (or equivalent) into `summaryCalculator`, or keep the identical calculation.
- On filesystems without `ATOMIC_MOVE` support (e.g., some FUSE/cloud-mounted directories during local dev), `atomicReplace` falls back to `StandardCopyOption.REPLACE_EXISTING`. On Android internal storage (`/data/data/.../files`) and standard Linux ext4/tmpfs, `ATOMIC_MOVE` succeeds natively.
- Partial buffer uses a single `partial_transfer.bin` rather than `partial_transfer.json` + `partial_samples.bin` to eliminate two-file crash skew; this is an internal storage detail hidden behind `FlightRepository`.

---

## 6. Conclusion

Implementing `FileFlightRepository.kt` and `FileFlightRepositoryTest.kt` per Section 3 and Section 4 satisfies Feature F9 (`Contracts.kt` `FlightRepository`), guarantees atomic `.bin`-before-index persistence (protecting the `ACK_FLIGHT` precondition), maintains strict `samples[i] != null <-> receivedMask[i]` consistency in partial-transfer resume state, guards against overflow/corrupt files, and executes 100% on the JVM with zero Android dependencies.

---

## 7. Verification Method

Once implemented by the M2 worker:
1. Run Gradle unit tests in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
   ```bash
   ./gradlew :app:testDebugUnitTest --tests "com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest"
   ```
   Expected: exit code `0`, all 9 tests in `FileFlightRepositoryTest` pass.
2. Verify zero Android imports in `FileFlightRepository.kt` and `FileFlightRepositoryTest.kt`:
   ```bash
   grep -n "android\." app/src/main/java/com/smartfrisbee/telemetry/storage/FileFlightRepository.kt app/src/test/java/com/smartfrisbee/telemetry/storage/FileFlightRepositoryTest.kt
   ```
   Expected: no matches.
3. Verify `esp32_pico_imu_telemetry.ino` remains unmodified (`git status` / `git diff`).
4. Invalidation conditions: any change to `FlightRepository` signatures in `Contracts.kt`, `TelemetrySample` fields/bounds in `TelemetryModels.kt`, or the 32-byte sample layout in `ANDROID_BLE_APP_SPEC.md`.
