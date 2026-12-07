package com.smartfrisbee.telemetry.storage

import com.smartfrisbee.telemetry.model.TelemetrySample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileFlightRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSample(
        timestampMs: Long = 100L,
        rollDeg: Double = 1.5,
        pitchDeg: Double = -2.5,
        yawDeg: Double = 45.0,
        aLinXMps2: Double = 0.5,
        aLinYMps2: Double = -0.5,
        aLinZMps2: Double = 9.81,
        velXMps: Double = 3.0,
        velYMps: Double = -1.5,
        velZMps: Double = 0.25,
        speedMps: Double = 3.36,
        magSpinDps: Double = 3600.0,
        gyroSpinDps: Double = 3590.0,
        flags: Int = 0,
        reserved: Int = 0,
    ): TelemetrySample = TelemetrySample(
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
        magSpinRpm = magSpinDps / 6.0,
        magSpinHz = magSpinDps / 360.0,
        gyroSpinDps = gyroSpinDps,
        flags = flags,
        reserved = reserved,
    )

    @Test
    fun emptyDirectoryStartsEmptyAndReturnsNullPartial() = runTest {
        val repo = FileFlightRepository(tempFolder.newFolder("repo_empty"))
        assertTrue(repo.flights.value.isEmpty())
        assertNull(repo.loadPartialBuffer())
        assertTrue(repo.loadFlight("missing_id").isFailure)
        assertTrue(repo.deleteFlight("missing_id").isFailure)
    }

    @Test
    fun saveAndLoadRoundTripPreservesAllSampleFieldsAndFileSize() = runTest {
        val dir = tempFolder.newFolder("repo_roundtrip")
        val repo = FileFlightRepository(dir, clockEpochMs = { 1_700_000_000_000L })
        val samples = listOf(
            createSample(
                timestampMs = 0xFFFFFFFFL,
                rollDeg = -18.4,
                pitchDeg = 9.2,
                yawDeg = -179.5,
                aLinXMps2 = -12.34,
                aLinYMps2 = 5.67,
                aLinZMps2 = -9.81,
                velXMps = -15.25,
                velYMps = 8.5,
                velZMps = -1.2,
                speedMps = 400.0,
                magSpinDps = -7920.0,
                gyroSpinDps = 32767.0,
                flags = 0x8003,
                reserved = 0xABCD,
            ),
            createSample(
                timestampMs = 10L,
                rollDeg = 0.0,
                pitchDeg = 0.0,
                yawDeg = 0.0,
                speedMps = 0.0,
                magSpinDps = 0.0,
                gyroSpinDps = 0.0,
                flags = 0,
                reserved = 0,
            ),
        )

        val meta = repo.saveFlight(flightId = 4, sampleRateHz = 100, samples = samples).getOrThrow()
        assertEquals(1, repo.flights.value.size)
        assertEquals(meta, repo.flights.value.single())

        val binFile = File(dir, "${meta.id}.bin")
        assertTrue(binFile.isFile)
        assertEquals(samples.size * 32L, binFile.length())

        val loaded = repo.loadFlight(meta.id).getOrThrow()
        assertEquals(meta, loaded.meta)
        assertEquals(samples, loaded.samples)
        assertEquals(-1320.0, loaded.samples[0].magSpinRpm, 1e-9)
        assertEquals(-22.0, loaded.samples[0].magSpinHz, 1e-9)
        assertTrue(loaded.samples[0].isZuptActive)
        assertTrue(loaded.samples[0].isMagHandoverActive)
        assertEquals(0xABCD, loaded.samples[0].reserved)
    }

    @Test
    fun persistsAndSortsNewestFirstAcrossFreshRepositoryInstance() = runTest {
        val dir = tempFolder.newFolder("repo_sort")
        val timestamps = ArrayDeque(listOf(1000L, 3000L, 2000L, 3000L))
        val repo1 = FileFlightRepository(dir, clockEpochMs = { timestamps.removeFirst() })

        val m1000 = repo1.saveFlight(1, 100, listOf(createSample(timestampMs = 1L))).getOrThrow()
        val m3000First = repo1.saveFlight(2, 100, listOf(createSample(timestampMs = 2L))).getOrThrow()
        val m2000 = repo1.saveFlight(3, 100, listOf(createSample(timestampMs = 3L))).getOrThrow()
        val m3000Tie = repo1.saveFlight(4, 100, listOf(createSample(timestampMs = 4L))).getOrThrow()

        val expectedOrder = listOf(m3000Tie.id, m3000First.id, m2000.id, m1000.id)
        assertEquals(expectedOrder, repo1.flights.value.map { it.id })

        val repo2 = FileFlightRepository(dir)
        assertEquals(expectedOrder, repo2.flights.value.map { it.id })
        for (id in expectedOrder) {
            assertTrue(repo2.loadFlight(id).isSuccess)
        }
    }

    @Test
    fun deleteFlightRemovesFromIndexStateFlowAndDisk() = runTest {
        val dir = tempFolder.newFolder("repo_delete")
        val repo = FileFlightRepository(dir)
        val first = repo.saveFlight(1, 100, listOf(createSample(timestampMs = 10L))).getOrThrow()
        val second = repo.saveFlight(2, 100, listOf(createSample(timestampMs = 20L))).getOrThrow()

        assertTrue(repo.deleteFlight(first.id).isSuccess)
        assertEquals(listOf(second.id), repo.flights.value.map { it.id })
        assertFalse(File(dir, "${first.id}.bin").exists())
        assertTrue(repo.loadFlight(first.id).isFailure)

        val reloaded = FileFlightRepository(dir)
        assertEquals(listOf(second.id), reloaded.flights.value.map { it.id })
        assertTrue(reloaded.loadFlight(second.id).isSuccess)
    }

    @Test
    fun loadFlightGuardsAgainstCorruptTruncatedAndOverflowFiles() = runTest {
        val dir = tempFolder.newFolder("repo_corrupt")
        val repo = FileFlightRepository(dir)
        val meta = repo.saveFlight(5, 100, listOf(createSample(), createSample())).getOrThrow()
        val binFile = File(dir, "${meta.id}.bin")

        // (a) Truncated .bin not multiple of 32 bytes
        binFile.writeBytes(ByteArray(33))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        // (b) Wrong multiple of 32 bytes (shorter than sampleCount * 32)
        binFile.writeBytes(ByteArray(32))
        assertTrue(repo.loadFlight(meta.id).isFailure)

        // (c) Missing .bin file
        assertTrue(binFile.delete())
        assertTrue(repo.loadFlight(meta.id).isFailure)

        // (d) Tampered index with Int.MAX_VALUE sampleCount
        val indexFile = File(dir, FileFlightRepository.INDEX_FILE_NAME)
        val tamperedJson = indexFile.readText().replace("\"sampleCount\":2", "\"sampleCount\":${Int.MAX_VALUE}")
        indexFile.writeText(tamperedJson)
        val freshRepo = FileFlightRepository(dir)
        assertTrue(freshRepo.loadFlight(meta.id).isFailure)

        // (e) Path traversal rejection
        assertTrue(freshRepo.loadFlight("../evil").isFailure)
        assertTrue(freshRepo.loadFlight("a/b").isFailure)
        assertTrue(freshRepo.deleteFlight("../evil").isFailure)
    }

    @Test
    fun saveFlightAtomicFailureLeavesIndexAndStateClean() = runTest {
        // (a) storageRootDir is a regular file
        val regularFile = tempFolder.newFile("not_a_dir")
        val badRepo = FileFlightRepository(regularFile)
        assertTrue(badRepo.saveFlight(1, 100, listOf(createSample())).isFailure)
        assertTrue(badRepo.flights.value.isEmpty())

        // (b) Block flights_index.json.tmp with a non-empty directory so index write fails
        val dir = tempFolder.newFolder("repo_atomic_rollback")
        val repo = FileFlightRepository(dir)
        val preExisting = repo.saveFlight(1, 100, listOf(createSample(timestampMs = 1L))).getOrThrow()

        val blockingDir = File(dir, "${FileFlightRepository.INDEX_FILE_NAME}.tmp")
        assertTrue(blockingDir.mkdirs())
        File(blockingDir, "lock_marker").writeText("keep_non_empty")

        val failedSave = repo.saveFlight(2, 100, listOf(createSample(timestampMs = 2L)))
        assertTrue(failedSave.isFailure)
        assertEquals(listOf(preExisting.id), repo.flights.value.map { it.id })

        val binFiles = dir.listFiles { _, name -> name.endsWith(".bin") }?.toList().orEmpty()
        assertEquals(listOf("${preExisting.id}.bin"), binFiles.map { it.name })
    }

    @Test
    fun partialBufferSaveReloadWithGapsAndClear() = runTest {
        val dir = tempFolder.newFolder("repo_partial")
        val repo = FileFlightRepository(dir)

        val samples = arrayOf<TelemetrySample?>(
            createSample(timestampMs = 10L, speedMps = 400.0, flags = 0x8001, reserved = 0x1111),
            createSample(timestampMs = 20L, magSpinDps = -3600.0, flags = 0x0002, reserved = 0x2222),
            null,
            createSample(timestampMs = 40L, rollDeg = -18.4, pitchDeg = 9.2),
            null,
            createSample(timestampMs = 60L, speedMps = 21.4, flags = 0x0003, reserved = 0x5555),
        )
        val mask = booleanArrayOf(true, true, false, true, false, true)

        repo.savePartialBuffer(
            flightId = 7,
            sampleCount = 6,
            sampleRateHz = 100,
            samples = samples,
            receivedMask = mask,
        )

        val freshRepo = FileFlightRepository(dir)
        val loaded = freshRepo.loadPartialBuffer()
        assertNotNull(loaded)
        loaded!!
        assertEquals(7, loaded.flightId)
        assertEquals(6, loaded.sampleCount)
        assertEquals(100, loaded.sampleRateHz)
        assertEquals(4, loaded.receivedCount)
        assertEquals(2, loaded.nextMissingIdx)
        assertFalse(loaded.isComplete)

        assertEquals(samples[0], loaded.samples[0])
        assertEquals(samples[1], loaded.samples[1])
        assertNull(loaded.samples[2])
        assertEquals(samples[3], loaded.samples[3])
        assertNull(loaded.samples[4])
        assertEquals(samples[5], loaded.samples[5])
        assertEquals(mask.toList(), loaded.receivedMask)

        freshRepo.clearPartialBuffer()
        assertNull(FileFlightRepository(dir).loadPartialBuffer())
    }

    @Test
    fun partialBufferRejectsMismatchedMaskAndSurvivesCorruptFile() = runTest {
        val dir = tempFolder.newFolder("repo_partial_guard")
        val repo = FileFlightRepository(dir)

        val validSamples = arrayOf<TelemetrySample?>(createSample(timestampMs = 5L), null)
        val validMask = booleanArrayOf(true, false)
        repo.savePartialBuffer(1, 2, 100, validSamples, validMask)

        // Mismatch: sample non-null with mask false
        var threwNonNullWithFalse = false
        try {
            repo.savePartialBuffer(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 100,
                samples = arrayOf(createSample(), null),
                receivedMask = booleanArrayOf(false, false),
            )
        } catch (_: IllegalArgumentException) {
            threwNonNullWithFalse = true
        }
        assertTrue(threwNonNullWithFalse)

        // Mismatch: sample null with mask true
        var threwNullWithTrue = false
        try {
            repo.savePartialBuffer(
                flightId = 1,
                sampleCount = 2,
                sampleRateHz = 100,
                samples = arrayOf(null, null),
                receivedMask = booleanArrayOf(true, false),
            )
        } catch (_: IllegalArgumentException) {
            threwNullWithTrue = true
        }
        assertTrue(threwNullWithTrue)

        // Prior valid partial buffer must remain intact
        assertEquals(1, repo.loadPartialBuffer()?.receivedCount)

        // Corrupt partial file returns null cleanly
        File(dir, FileFlightRepository.PARTIAL_FILE_NAME).writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
        assertNull(repo.loadPartialBuffer())
    }

    @Test
    fun concurrentSavesAndPartialUpdatesAreThreadSafe() = runTest {
        val dir = tempFolder.newFolder("repo_concurrent")
        val repo = FileFlightRepository(dir)

        val saveDeferreds = (1..16).map { i ->
            async(Dispatchers.Default) {
                repo.saveFlight(
                    flightId = i,
                    sampleRateHz = 100,
                    samples = listOf(createSample(timestampMs = i.toLong() * 10L)),
                )
            }
        }
        val partialDeferreds = (1..8).map { i ->
            async(Dispatchers.Default) {
                repo.savePartialBuffer(
                    flightId = i,
                    sampleCount = 2,
                    sampleRateHz = 100,
                    samples = arrayOf(createSample(timestampMs = i.toLong()), null),
                    receivedMask = booleanArrayOf(true, false),
                )
            }
        }

        val saveResults = saveDeferreds.awaitAll()
        partialDeferreds.awaitAll()

        assertTrue(saveResults.all { it.isSuccess })
        assertEquals(16, repo.flights.value.size)
        for (meta in repo.flights.value) {
            assertTrue(repo.loadFlight(meta.id).isSuccess)
        }
        assertNotNull(repo.loadPartialBuffer())
    }
}
