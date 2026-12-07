# Handoff Report — `android_challenger_m2_2` (M2 Iteration 1 Challenger)

**Verdict**: **APPROVE** (`CONFIRMED`)  
**Overall Risk Assessment**: **LOW**

---

## 1. Observation

### 1.1 Build, Lint & Unit Test Execution
1. Ran the requested Gradle command:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && \
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && \
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug lintDebug :app:testDebugUnitTest \
     --tests "com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest" --rerun --no-daemon --console=plain
   ```
   - **Result**: `Command exited with code 0.` (`BUILD SUCCESSFUL in 12s`, `53 actionable tasks: 2 executed, 51 up-to-date`).
2. Ran the full JVM unit test suite:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && \
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && \
   flock /tmp/test_app_ver1_gradle.lock ./gradlew :app:testDebugUnitTest --rerun --no-daemon --console=plain
   ```
   - **Result**: `Command exited with code 0.` (`BUILD SUCCESSFUL in 12s`, `24 actionable tasks: 1 executed, 23 up-to-date`).
3. Inspected `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml`:
   - `tests="9" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:51:39.760Z" time="0.256"`
   - All 9 tests passed: `persistsAndSortsNewestFirstAcrossFreshRepositoryInstance`, `loadFlightGuardsAgainstCorruptTruncatedAndOverflowFiles`, `saveAndLoadRoundTripPreservesAllSampleFieldsAndFileSize`, `emptyDirectoryStartsEmptyAndReturnsNullPartial`, `saveFlightAtomicFailureLeavesIndexAndStateClean`, `deleteFlightRemovesFromIndexStateFlowAndDisk`, `concurrentSavesAndPartialUpdatesAreThreadSafe`, `partialBufferSaveReloadWithGapsAndClear`, `partialBufferRejectsMismatchedMaskAndSurvivesCorruptFile`.
4. Inspected the other 4 XML test reports in `app/build/test-results/testDebugUnitTest/`:
   - `TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`: `tests="10" skipped="0" failures="0" errors="0"`
   - `TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml`: `tests="10" skipped="0" failures="0" errors="0"`
   - `TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml`: `tests="5" skipped="0" failures="0" errors="0"`
   - `TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml`: `tests="7" skipped="0" failures="0" errors="0"`
   - **Total**: **41 / 41** tests passing, 0 skipped, 0 failures, 0 errors.
5. Inspected `app/build/reports/lint-results-debug.xml` (`by="lint 8.13.2"`):
   - **0** `Error` or `Fatal` issues.
   - **10** `Warning` issues, all pre-existing M1 project/Gradle/manifest/resource items: `OldTargetApi` (`app/build.gradle.kts:17`), `AndroidGradlePluginVersion` (`gradle-wrapper.properties:3`), 4× `GradleDependency` (`app/build.gradle.kts:59,61,62,63`), `NewerVersionAvailable` (`app/build.gradle.kts:72`), 2× `UnusedResources` (`strings.xml:4,5` for `ble_permission_rationale` & `location_permission_rationale`), `MissingApplicationIcon` (`AndroidManifest.xml:33`).
   - **0** warnings on `FileFlightRepository.kt`, `AndroidCsvExporter.kt`, `CsvFormatter.kt`, `BinaryCodec.kt`, or `FlightSummaryCalculator.kt`.

### 1.2 Source Inspection (`FileFlightRepository.kt`, `FileFlightRepositoryTest.kt`, `AndroidCsvExporter.kt`)
- **`FileFlightRepository.kt`**:
  - **Atomic writes & rollback**:
    - `writeSamplesAtomically` (lines 363–387) and `writeIndexAtomically` (lines 389–410) write to `*.tmp`, call `fos.flush()` + `fos.fd.sync()`, and replace via `atomicReplace` (`Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)` with `AtomicMoveNotSupportedException` fallback, lines 456–471), deleting `tmpFile` on any `Throwable`.
    - `saveFlight` (lines 98–107) writes `<id>.bin` first, then updates `flights_index.json`; on exception during `writeIndexAtomically`, `runCatching { binFile.delete() }` deletes the newly written `.bin` file before rethrowing, leaving `_flights.value` and existing files untouched.
    - `deleteFlight` (lines 176–188) updates `flights_index.json` and `_flights.value` before deleting `<id>.bin` so an index write failure cannot leave a dangling index entry.
  - **`Int`-overflow guards (`Long` byte math)**:
    - `MAX_SAMPLE_COUNT = 5_000_000` (line 52) enforced in `saveFlight` (line 79), `loadFlight` (line 128), `savePartialBuffer` (line 207), and `loadPartialBuffer` (line 296).
    - `loadFlight` computes `val expectedSize = meta.sampleCount.toLong() * SAMPLE_BYTES.toLong()` (line 142) and checks `fileSize % SAMPLE_BYTES.toLong() != 0L || fileSize != expectedSize` (line 143) in `Long`.
    - `loadPartialBuffer` checks `receivedCount !in 0..sampleCount` (line 298) and computes `expectedSize = PARTIAL_HEADER_BYTES.toLong() + receivedCount.toLong() * PARTIAL_ENTRY_BYTES.toLong()` (lines 300–301) in `Long`.
  - **Path-traversal guards**:
    - `isSafeId(id)` (lines 453–454): `id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")`, enforced in `loadFlight` (line 122) and `deleteFlight` (line 170).
  - **Partial buffer consistency**:
    - `savePartialBuffer` (lines 204–223) validates `flightId`, `sampleCount`, `sampleRateHz`, array sizes, and `(samples[i] != null) == receivedMask[i]` for every index prior to `withContext(ioDispatcher)` / `mutex.withLock` and before any disk mutation.
    - `loadPartialBuffer` (lines 270–338) validates `PARTIAL_MAGIC = 0x53465054_30303031L`, uint16/range bounds, exact `Long` file length, strictly increasing sample index (`idx <= lastIdx || idx >= sampleCount`, line 315), rethrows `CancellationException`, and returns `null` on corrupt/truncated files.
- **`FileFlightRepositoryTest.kt`**:
  - Exercises empty directory, full sample field round-trip + 32B/sample file sizing, newest-first stable sorting across instances, delete consistency, corrupt/truncated/wrong-multiple/missing/tampered-`Int.MAX_VALUE` index, path traversal (`"../evil"`, `"a/b"`), atomic rollback (regular-file root + non-empty directory blocking `flights_index.json.tmp`), partial buffer gaps/resume/clear, mask mismatch rejection with prior buffer preservation + corrupt partial file recovery, and concurrent coroutine saves + partial updates (`16` saves + `8` partial updates under `Dispatchers.Default`).
- **`AndroidCsvExporter.kt` & `res/xml/file_paths.xml` & `strings.xml`**:
  - API 29+ (`Build.VERSION_CODES.Q`) writes via `MediaStore.Downloads.EXTERNAL_CONTENT_URI` with `IS_PENDING = 1` -> `CsvFormatter.writeCsv` -> `IS_PENDING = 0`, deleting the pending URI on failure (lines 100–135).
  - Pre-Q fallback writes atomically to `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` (or `filesDir/exports`), matching `res/xml/file_paths.xml` (`exports_external_downloads` path `Download/`, `exports_files` path `exports/`).
  - `shareCsv` writes atomically to `cacheDir/exports/<fileName>` (matching `exports_cache` path `exports/` in `file_paths.xml`), resolves `FileProvider.getUriForFile` with `${appContext.packageName}.fileprovider` (matching `AndroidManifest.xml:51`), sets `ClipData.newRawUri` and `FLAG_GRANT_READ_URI_PERMISSION`, and uses `@string/csv_share_chooser_title` (present in `strings.xml:6`).

### 1.3 Pure-Kotlin Isolation
Ran `grep_search` for `android\.` and `androidx\.` across:
- `app/src/main/java/com/smartfrisbee/telemetry/protocol/` (`BinaryCodec.kt`, `FlightSummaryCalculator.kt`) — **0 matches**
- `app/src/main/java/com/smartfrisbee/telemetry/storage/` (`FileFlightRepository.kt`) — **0 matches**
- `app/src/main/java/com/smartfrisbee/telemetry/csv/CsvFormatter.kt` — **0 matches**
- `app/src/main/java/com/smartfrisbee/telemetry/model/` — **0 matches**

### 1.4 Firmware & Reference File Immutability
Verified via `stat` and `sha256sum`:
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`
  - Size: `55423` bytes | Modify: `2026-11-05 11:40:01.000000000 +0000`
  - SHA-256: `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`
  - Size: `4969` bytes | Modify: `2026-11-05 11:40:01.000000000 +0000`
  - SHA-256: `fccdc9552fd2b09b512110cc7bd74e4be364e611951ea4da636644bcb5def57d`
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
  - Size: `10533` bytes | Modify: `2026-11-23 08:04:41.356283763 +0000` (initial spec creation prior to app milestones)
  - SHA-256: `0f35a3c31a7bfd06e2b12befa5d68e16983fa467b787e623a511f589af1dd3f6`

---

## 2. Logic Chain
1. `assembleDebug`, `lintDebug`, and `:app:testDebugUnitTest` all exited 0 with `9/9` passing in `FileFlightRepositoryTest`, `41/41` passing overall, and `0` lint errors or M2 warnings (`1.1`), confirming the M2 storage, protocol, and Android CSV exporter code compiles cleanly and meets Android SDK/API lint rules (`@RequiresApi(Q)`, `FileProvider`, `strings.xml` resource references).
2. Inspection + test results confirm `FileFlightRepository` enforces atomic `.tmp` + `fsync` + `Files.move` replacement with `.bin` rollback on index failure, `Long` byte-size validation against `MAX_SAMPLE_COUNT = 5_000_000`, `isSafeId` traversal filtering, and strict partial-buffer invariant checks (`1.2`).
3. Regex search across `protocol/`, `storage/`, `csv/CsvFormatter.kt`, and `model/` returned zero `android.*` or `androidx.*` imports (`1.3`), confirming pure-Kotlin JVM isolation.
4. `stat` modification timestamps (`2026-11-05` for `.ino` and `.py`; `2026-11-23 08:04:41` pre-milestone for `ANDROID_BLE_APP_SPEC.md`) and SHA-256 digests (`1.4`) confirm zero post-creation modifications to firmware, Python reference logger, and app specification.

---

## 3. Caveats (Non-Blocking Hardening Notes)
1. **Mutable array TOCTOU in `savePartialBuffer` (`FileFlightRepository.kt:219-254`)**: `samples` and `receivedMask` are validated prior to entering `withContext(ioDispatcher) { mutex.withLock { ... } }` and are not defensively copied (`copyOf()`). If an M3 caller concurrently mutates the passed arrays before `savePartialBuffer` completes, `receivedCount` vs. written entries could mismatch or `samples[i]!!` could NPE. *Mitigation for M3*: `TelemetryTransferManager` must await `savePartialBuffer` or pass snapshots (or `FileFlightRepository` can defensively copy under future hardening).
2. **Untested Android-framework runtime path (`AndroidCsvExporter.kt`)**: `AndroidCsvExporter` is verified by Kotlin compilation and `lintDebug` (0 warnings/errors), plus `CsvFormatter` unit tests (`7/7`), but `MediaStore.Downloads` and `FileProvider` share-sheet invocation require an Android runtime / instrumented test (out of scope for M2 JVM unit tests).
3. **`AndroidCsvExporter.writeFlightCsvAtomically` (`AndroidCsvExporter.kt:170-176`)**: Deletes `targetFile` before `renameTo` rather than using `Files.move(..., REPLACE_EXISTING)`. Low blast radius (export-only path, not telemetry persistence).

---

## 4. Conclusion
**APPROVE (`CONFIRMED`)**: M2's `FileFlightRepository`, `AndroidCsvExporter`, `CsvFormatter`, `BinaryCodec`, and `FlightSummaryCalculator` pass all empirical build, lint, unit-test (`9/9` storage, `41/41` total), atomic-rollback, `Long`-overflow, path-traversal, partial-buffer consistency, pure-Kotlin isolation, and firmware/spec immutability checks. No blocking defects were found.

---

## 5. Verification Method
Re-run the commands below to independently verify:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug lintDebug :app:testDebugUnitTest --rerun --no-daemon --console=plain
```
Inspect:
- `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml` (expect `tests="9" failures="0" errors="0" skipped="0"`)
- `app/build/reports/lint-results-debug.xml` (expect 0 `Error`/`Fatal` issues and 0 issues in `storage/`, `protocol/`, `csv/`)
- `sha256sum` of `esp32_pico_imu_telemetry.ino`, `python_telemetry_logger.py`, and `ANDROID_BLE_APP_SPEC.md` matching Section 1.4.

**Invalidation conditions**: Any `severity="Error"` in `lint-results-debug.xml`, any failure in `FileFlightRepositoryTest`, any `android.*` import in `protocol/`, `CsvFormatter.kt`, or `storage/`, or any SHA-256 drift in the three immutable files.
