package com.smartfrisbee.telemetry.storage

import com.smartfrisbee.telemetry.analysis.QualityTier
import com.smartfrisbee.telemetry.analysis.ReleaseShape
import com.smartfrisbee.telemetry.analysis.ThrowAnalyzer
import com.smartfrisbee.telemetry.analysis.ThrowSummaryBadge
import com.smartfrisbee.telemetry.analysis.ThrowType
import com.smartfrisbee.telemetry.analysis.ThrowerHandedness
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.FlightRepository
import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.PartialTransferState
import com.smartfrisbee.telemetry.model.SavedFlight
import com.smartfrisbee.telemetry.model.SavedFlightMeta
import com.smartfrisbee.telemetry.model.TelemetrySample
import com.smartfrisbee.telemetry.protocol.BinaryCodec
import com.smartfrisbee.telemetry.protocol.FlightSummaryCalculator
import kotlinx.coroutines.CancellationException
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
import java.io.EOFException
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

class FileFlightRepository(
    private val storageRootDir: File,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val summaryCalculator: (Int, Int, List<TelemetrySample>) -> FlightSummary = FlightSummaryCalculator::calculate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FlightRepository {

    companion object {
        const val INDEX_FILE_NAME: String = "flights_index.json"
        const val PARTIAL_FILE_NAME: String = "partial_transfer.bin"
        private const val SCHEMA_VERSION: Int = 2
        private const val SAMPLE_BYTES: Int = BleUuids.TELEMETRY_SAMPLE_BYTES
        private const val PARTIAL_MAGIC: Long = 0x53465054_30303031L // "SFPT0001"
        private const val PARTIAL_HEADER_BYTES: Int = 24
        private const val PARTIAL_ENTRY_BYTES: Int = 4 + SAMPLE_BYTES
        private const val MAX_SAMPLE_COUNT: Int = 5_000_000
        private const val STREAM_BUFFER_SAMPLES: Int = 256
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val mutex = Mutex()
    private val _flights = MutableStateFlow(loadInitialIndex())
    override val flights: StateFlow<List<SavedFlightMeta>> = _flights.asStateFlow()

    override suspend fun saveFlight(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<TelemetrySample>,
    ): Result<SavedFlightMeta> = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                require(flightId in 0..0xFFFF) {
                    "flightId must be uint16 (0..65535), got $flightId"
                }
                require(sampleRateHz in 0..0xFFFF) {
                    "sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
                }
                require(samples.size <= MAX_SAMPLE_COUNT) {
                    "sampleCount (${samples.size}) exceeds MAX_SAMPLE_COUNT ($MAX_SAMPLE_COUNT)"
                }

                ensureStorageDirExists()

                val savedAt = clockEpochMs()
                val id = "flight_${flightId}_${savedAt}_${UUID.randomUUID().toString().take(8)}"
                val summary = summaryCalculator(flightId, sampleRateHz, samples)
                val throwBadge = ThrowAnalyzer.analyze(
                    samples = samples,
                    sampleRateHz = sampleRateHz,
                    handedness = ThrowerHandedness.RIGHT,
                ).toSummaryBadge()
                val meta = SavedFlightMeta(
                    id = id,
                    flightId = flightId,
                    savedAtEpochMs = savedAt,
                    sampleCount = samples.size,
                    sampleRateHz = sampleRateHz,
                    durationSec = summary.durationSec,
                    summary = summary,
                    throwBadge = throwBadge,
                )

                val binFile = File(storageRootDir, "$id.bin")
                writeSamplesAtomically(binFile, samples)

                val updated = (listOf(meta) + _flights.value).sortedByDescending { it.savedAtEpochMs }
                try {
                    writeIndexAtomically(updated)
                } catch (e: Exception) {
                    runCatching { binFile.delete() }
                    throw e
                }

                _flights.value = updated
                Result.success(meta)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    override suspend fun loadFlight(id: String): Result<SavedFlight> = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                if (!isSafeId(id)) {
                    return@withLock Result.failure(IllegalArgumentException("Invalid flight id: '$id'"))
                }
                val meta = _flights.value.firstOrNull { it.id == id }
                    ?: return@withLock Result.failure(NoSuchElementException("Flight not found: $id"))

                if (meta.sampleCount !in 0..MAX_SAMPLE_COUNT) {
                    return@withLock Result.failure(
                        IOException("Invalid sampleCount in index: ${meta.sampleCount}")
                    )
                }

                val binFile = File(storageRootDir, "$id.bin")
                if (!binFile.isFile) {
                    return@withLock Result.failure(
                        FileNotFoundException("Flight binary missing: ${binFile.absolutePath}")
                    )
                }

                val fileSize = binFile.length()
                val expectedSize = meta.sampleCount.toLong() * SAMPLE_BYTES.toLong()
                if (fileSize % SAMPLE_BYTES.toLong() != 0L || fileSize != expectedSize) {
                    return@withLock Result.failure(
                        IOException(
                            "Corrupt flight binary ${binFile.name}: expected $expectedSize bytes, found $fileSize"
                        )
                    )
                }

                val samples = readSamplesStreaming(binFile, meta.sampleCount)
                if (samples.size != meta.sampleCount) {
                    return@withLock Result.failure(
                        IOException("Sample count mismatch: expected ${meta.sampleCount}, read ${samples.size}")
                    )
                }

                Result.success(SavedFlight(meta = meta, samples = samples))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    override suspend fun deleteFlight(id: String): Result<Unit> = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                if (!isSafeId(id)) {
                    return@withLock Result.failure(IllegalArgumentException("Invalid flight id: '$id'"))
                }
                val existing = _flights.value.firstOrNull { it.id == id }
                    ?: return@withLock Result.failure(NoSuchElementException("Flight not found: $id"))

                val updated = _flights.value.filterNot { it.id == existing.id }
                writeIndexAtomically(updated)
                _flights.value = updated

                val binFile = File(storageRootDir, "$id.bin")
                val tmpBinFile = File(storageRootDir, "$id.bin.tmp")
                runCatching { tmpBinFile.delete() }
                if (binFile.exists() && !binFile.delete()) {
                    return@withLock Result.failure(
                        IOException("Failed to delete flight binary: ${binFile.absolutePath}")
                    )
                }
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    override suspend fun savePartialBuffer(
        flightId: Int,
        sampleCount: Int,
        sampleRateHz: Int,
        samples: Array<TelemetrySample?>,
        receivedMask: BooleanArray,
    ) {
        require(flightId in 0..0xFFFF) {
            "flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount in 0..MAX_SAMPLE_COUNT) {
            "sampleCount must be in 0..$MAX_SAMPLE_COUNT, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(samples.size == sampleCount) {
            "samples.size (${samples.size}) must equal sampleCount ($sampleCount)"
        }
        require(receivedMask.size == sampleCount) {
            "receivedMask.size (${receivedMask.size}) must equal sampleCount ($sampleCount)"
        }
        for (i in 0 until sampleCount) {
            require((samples[i] != null) == receivedMask[i]) {
                "Inconsistent partial buffer at index $i: sample=${samples[i] != null}, mask=${receivedMask[i]}"
            }
        }

        withContext(ioDispatcher) {
            mutex.withLock {
                ensureStorageDirExists()

                val receivedCount = receivedMask.count { it }
                val partialFile = File(storageRootDir, PARTIAL_FILE_NAME)
                val tmpFile = File(storageRootDir, "$PARTIAL_FILE_NAME.tmp")

                try {
                    FileOutputStream(tmpFile).use { fos ->
                        val header = ByteBuffer.allocate(PARTIAL_HEADER_BYTES)
                            .order(ByteOrder.LITTLE_ENDIAN)
                        header.putLong(PARTIAL_MAGIC)
                        header.putInt(flightId)
                        header.putInt(sampleCount)
                        header.putInt(sampleRateHz)
                        header.putInt(receivedCount)
                        fos.write(header.array())

                        val batchBytes = STREAM_BUFFER_SAMPLES * PARTIAL_ENTRY_BYTES
                        val entryBuf = ByteBuffer.allocate(batchBytes).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until sampleCount) {
                            if (!receivedMask[i]) continue
                            if (entryBuf.remaining() < PARTIAL_ENTRY_BYTES) {
                                fos.write(entryBuf.array(), 0, entryBuf.position())
                                entryBuf.clear()
                            }
                            entryBuf.putInt(i)
                            BinaryCodec.writeSample(samples[i]!!, entryBuf)
                        }
                        if (entryBuf.position() > 0) {
                            fos.write(entryBuf.array(), 0, entryBuf.position())
                        }
                        fos.flush()
                        fos.fd.sync()
                    }
                    atomicReplace(tmpFile, partialFile)
                } catch (t: Throwable) {
                    runCatching { tmpFile.delete() }
                    throw t
                }
            }
        }
    }

    override suspend fun loadPartialBuffer(): PartialTransferState? = withContext(ioDispatcher) {
        mutex.withLock {
            val partialFile = File(storageRootDir, PARTIAL_FILE_NAME)
            if (!partialFile.isFile) {
                return@withLock null
            }

            try {
                val fileSize = partialFile.length()
                if (fileSize < PARTIAL_HEADER_BYTES.toLong()) {
                    return@withLock null
                }

                FileInputStream(partialFile).use { fis ->
                    val headerBytes = ByteArray(PARTIAL_HEADER_BYTES)
                    readFully(fis, headerBytes, PARTIAL_HEADER_BYTES)
                    val headerBuf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

                    val magic = headerBuf.long
                    val flightId = headerBuf.int
                    val sampleCount = headerBuf.int
                    val sampleRateHz = headerBuf.int
                    val receivedCount = headerBuf.int

                    if (magic != PARTIAL_MAGIC) return@withLock null
                    if (flightId !in 0..0xFFFF) return@withLock null
                    if (sampleCount !in 0..MAX_SAMPLE_COUNT) return@withLock null
                    if (sampleRateHz !in 0..0xFFFF) return@withLock null
                    if (receivedCount !in 0..sampleCount) return@withLock null

                    val expectedSize =
                        PARTIAL_HEADER_BYTES.toLong() + receivedCount.toLong() * PARTIAL_ENTRY_BYTES.toLong()
                    if (fileSize != expectedSize) return@withLock null

                    val samples = arrayOfNulls<TelemetrySample>(sampleCount)
                    val mask = BooleanArray(sampleCount)

                    val entryBytes = ByteArray(PARTIAL_ENTRY_BYTES)
                    val entryBuf = ByteBuffer.wrap(entryBytes).order(ByteOrder.LITTLE_ENDIAN)
                    var lastIdx = -1

                    for (n in 0 until receivedCount) {
                        readFully(fis, entryBytes, PARTIAL_ENTRY_BYTES)
                        entryBuf.clear()
                        val idx = entryBuf.int
                        if (idx <= lastIdx || idx >= sampleCount) {
                            return@withLock null
                        }
                        val sample = BinaryCodec.readSample(entryBuf)
                        samples[idx] = sample
                        mask[idx] = true
                        lastIdx = idx
                    }

                    PartialTransferState(
                        flightId = flightId,
                        sampleCount = sampleCount,
                        sampleRateHz = sampleRateHz,
                        samples = samples.toList(),
                        receivedMask = mask.toList(),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun clearPartialBuffer() {
        withContext(ioDispatcher) {
            mutex.withLock {
                runCatching { File(storageRootDir, PARTIAL_FILE_NAME).delete() }
                runCatching { File(storageRootDir, "$PARTIAL_FILE_NAME.tmp").delete() }
            }
        }
    }

    private fun loadInitialIndex(): List<SavedFlightMeta> {
        val indexFile = File(storageRootDir, INDEX_FILE_NAME)
        if (!indexFile.isFile) return emptyList()
        return try {
            val raw = indexFile.readText(Charsets.UTF_8)
            val dto = json.decodeFromString<FlightsIndexDto>(raw)
            dto.flights
                .map { it.toModel() }
                .sortedByDescending { it.savedAtEpochMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeSamplesAtomically(targetFile: File, samples: List<TelemetrySample>) {
        val tmpFile = File(storageRootDir, "${targetFile.name}.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                val batchBuf = ByteBuffer.allocate(STREAM_BUFFER_SAMPLES * SAMPLE_BYTES)
                    .order(ByteOrder.LITTLE_ENDIAN)
                for (sample in samples) {
                    if (batchBuf.remaining() < SAMPLE_BYTES) {
                        fos.write(batchBuf.array(), 0, batchBuf.position())
                        batchBuf.clear()
                    }
                    BinaryCodec.writeSample(sample, batchBuf)
                }
                if (batchBuf.position() > 0) {
                    fos.write(batchBuf.array(), 0, batchBuf.position())
                }
                fos.flush()
                fos.fd.sync()
            }
            atomicReplace(tmpFile, targetFile)
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    private fun writeIndexAtomically(flightsList: List<SavedFlightMeta>) {
        val indexFile = File(storageRootDir, INDEX_FILE_NAME)
        val tmpFile = File(storageRootDir, "$INDEX_FILE_NAME.tmp")
        val payload = json.encodeToString(
            FlightsIndexDto(
                schemaVersion = SCHEMA_VERSION,
                flights = flightsList.map { it.toDto() },
            )
        ).toByteArray(Charsets.UTF_8)

        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(payload)
                fos.flush()
                fos.fd.sync()
            }
            atomicReplace(tmpFile, indexFile)
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    private fun readSamplesStreaming(binFile: File, sampleCount: Int): List<TelemetrySample> {
        val result = ArrayList<TelemetrySample>(sampleCount)
        if (sampleCount == 0) return result

        val chunkBuf = ByteArray(STREAM_BUFFER_SAMPLES * SAMPLE_BYTES)
        FileInputStream(binFile).use { fis ->
            var remaining = sampleCount
            while (remaining > 0) {
                val batchCount = minOf(remaining, STREAM_BUFFER_SAMPLES)
                val bytesToRead = batchCount * SAMPLE_BYTES
                readFully(fis, chunkBuf, bytesToRead)
                val bb = ByteBuffer.wrap(chunkBuf, 0, bytesToRead).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until batchCount) {
                    result.add(BinaryCodec.readSample(bb))
                }
                remaining -= batchCount
            }
        }
        return result
    }

    private fun readFully(fis: FileInputStream, dest: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val read = fis.read(dest, offset, length - offset)
            if (read < 0) {
                throw EOFException("Unexpected EOF after $offset of $length bytes")
            }
            offset += read
        }
    }

    private fun ensureStorageDirExists() {
        if (!storageRootDir.exists() && !storageRootDir.mkdirs() && !storageRootDir.exists()) {
            throw IOException("Failed to create storage directory: ${storageRootDir.absolutePath}")
        }
        if (!storageRootDir.isDirectory) {
            throw IOException("Storage root is not a directory: ${storageRootDir.absolutePath}")
        }
    }

    private fun isSafeId(id: String): Boolean =
        id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")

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
        val throwBadge: ThrowSummaryBadgeDto? = null,
    ) {
        fun toModel(): SavedFlightMeta = SavedFlightMeta(
            id = id,
            flightId = flightId,
            savedAtEpochMs = savedAtEpochMs,
            sampleCount = sampleCount,
            sampleRateHz = sampleRateHz,
            durationSec = durationSec,
            summary = summary.toModel(),
            throwBadge = throwBadge?.toModel(),
        )
    }

    @Serializable
    private data class ThrowSummaryBadgeDto(
        val throwType: String,
        val releaseShape: String,
        val qualityScore: Int,
        val qualityTier: String,
        val confidence: Double,
    ) {
        fun toModel(): ThrowSummaryBadge = ThrowSummaryBadge(
            throwType = runCatching { ThrowType.valueOf(throwType) }.getOrDefault(ThrowType.UNKNOWN),
            releaseShape = runCatching { ReleaseShape.valueOf(releaseShape) }.getOrDefault(ReleaseShape.FLAT),
            qualityScore = qualityScore,
            qualityTier = runCatching { QualityTier.valueOf(qualityTier) }.getOrDefault(QualityTier.FAIR),
            confidence = confidence,
        )
    }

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
    ) {
        fun toModel(): FlightSummary = FlightSummary(
            flightId = flightId,
            sampleCount = sampleCount,
            sampleRateHz = sampleRateHz,
            durationSec = durationSec,
            peakSpeedMps = peakSpeedMps,
            peakSpeedKmh = peakSpeedKmh,
            peakSpinRpm = peakSpinRpm,
            peakSpinDps = peakSpinDps,
            maxAbsRollDeg = maxAbsRollDeg,
            maxAbsPitchDeg = maxAbsPitchDeg,
        )
    }

    private fun SavedFlightMeta.toDto(): SavedFlightMetaDto = SavedFlightMetaDto(
        id = id,
        flightId = flightId,
        savedAtEpochMs = savedAtEpochMs,
        sampleCount = sampleCount,
        sampleRateHz = sampleRateHz,
        durationSec = durationSec,
        summary = summary.toDto(),
        throwBadge = throwBadge?.toDto(),
    )

    private fun ThrowSummaryBadge.toDto(): ThrowSummaryBadgeDto = ThrowSummaryBadgeDto(
        throwType = throwType.name,
        releaseShape = releaseShape.name,
        qualityScore = qualityScore,
        qualityTier = qualityTier.name,
        confidence = confidence,
    )

    private fun FlightSummary.toDto(): FlightSummaryDto = FlightSummaryDto(
        flightId = flightId,
        sampleCount = sampleCount,
        sampleRateHz = sampleRateHz,
        durationSec = durationSec,
        peakSpeedMps = peakSpeedMps,
        peakSpeedKmh = peakSpeedKmh,
        peakSpinRpm = peakSpinRpm,
        peakSpinDps = peakSpinDps,
        maxAbsRollDeg = maxAbsRollDeg,
        maxAbsPitchDeg = maxAbsPitchDeg,
    )
}
