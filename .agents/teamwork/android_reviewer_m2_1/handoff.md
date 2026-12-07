# Hard Handoff Report — `android_reviewer_m2_1` (Milestone M2 Iteration 1: Protocol & Flight Summary Review)

## Review Summary

**Verdict**: **APPROVE**

All reviewed protocol and flight-summary components (`BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `BinaryCodecTest.kt`, `FlightSummaryCalculatorTest.kt`) strictly conform to `ANDROID_BLE_APP_SPEC.md`, `PROJECT.md`, and `model/*.kt`. Zero `android.*` imports, zero `.copy(magSpinDps=...)` calls, and zero integrity violations were found. Fresh serialized Gradle test execution (`--rerun-tasks` under `flock`) passed 41/41 tests (`10` in `BinaryCodecTest`, `5` in `FlightSummaryCalculatorTest`, `26` in sibling suites).

---

## 1. Observation

### 1.1 Files Directly Inspected
Inside `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
- `app/src/main/java/com/smartfrisbee/telemetry/protocol/BinaryCodec.kt` (lines 1–210)
- `app/src/main/java/com/smartfrisbee/telemetry/protocol/FlightSummaryCalculator.kt` (lines 1–95)
- `app/src/test/java/com/smartfrisbee/telemetry/protocol/BinaryCodecTest.kt` (lines 1–416)
- `app/src/test/java/com/smartfrisbee/telemetry/protocol/FlightSummaryCalculatorTest.kt` (lines 1–169)
- Cross-checked against:
  - `app/src/main/java/com/smartfrisbee/telemetry/model/{BleUuids.kt,ControlCommand.kt,DiscState.kt,TelemetryModels.kt,Contracts.kt}`
  - `app/src/main/java/com/smartfrisbee/telemetry/storage/FileFlightRepository.kt` (direct caller of `BinaryCodec.writeSample`, `BinaryCodec.readSample`, and `FlightSummaryCalculator::calculate`)
  - `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
  - `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/orchestrator_1/PROJECT.md`

### 1.2 Protocol Byte-Layout & Conversion Observations (`BinaryCodec.kt`)
1. **`STATUS` Payload (`decodeStatus`, `BinaryCodec.kt:16-42`)**:
   - Guard: `bytes.size < BleUuids.STATUS_PAYLOAD_BYTES` (12) returns `Result.failure(IllegalArgumentException(...))`.
   - `ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)`
   - Offset `0` (`uint8` `state`): `bytes[0].toInt() and 0xFF` -> `DiscState.fromCode(stateCode)` (`0..4`, else `UNKNOWN`).
   - Offset `1` (`uint8` `flags`): `StatusFlags.fromRaw(bytes[1])` -> `TelemetryModels.kt:32` masks `rawByte.toInt() and 0xFF` and extracts bits `0x01` (`psramFull`), `0x02` (`magOk`), `0x04` (`calibrated`).
   - Offset `2` (`uint16` `flight_id`): `buf.getShort(2).toInt() and 0xFFFF`.
   - Offset `4` (`uint32` `sample_count`): `buf.getInt(4).toLong() and 0xFFFFFFFFL`.
   - Offset `8` (`uint16` `sample_rate_hz`): `buf.getShort(8).toInt() and 0xFFFF`.
   - Offset `10` (`uint16` `static_ms`): `buf.getShort(10).toInt() and 0xFFFF`.
2. **`DATA` Chunk (`decodeDataChunk`, `BinaryCodec.kt:44-79` & `readSampleFromBuffer`, `157-193`)**:
   - Guards: `bytes.size < 6` -> `Result.failure`; `(bytes.size - 6) % 32 != 0` -> `Result.failure`.
   - Header: `flightId = buf.getShort(0).toInt() and 0xFFFF` (offset 0), `firstIdx = buf.getInt(2).toLong() and 0xFFFFFFFFL` (offset 2).
   - Dynamic count: `count = payloadBytes / 32`, iterating `0 until count` at `base = 6 + i * 32`.
   - Per 32-byte `TelemetrySample`:
     - `base + 0` (`uint32`): `buf.getInt(base + 0).toLong() and 0xFFFFFFFFL` (`timestampMs`)
     - `base + 4` (`int16`): `buf.getShort(base + 4).toDouble() / 100.0` (`rollDeg`)
     - `base + 6` (`int16`): `buf.getShort(base + 6).toDouble() / 100.0` (`pitchDeg`)
     - `base + 8` (`int16`): `buf.getShort(base + 8).toDouble() / 100.0` (`yawDeg`)
     - `base + 10..14` (`int16`): `buf.getShort(...).toDouble() / 100.0` (`aLinXMps2`, `aLinYMps2`, `aLinZMps2`)
     - `base + 16..20` (`int16`): `buf.getShort(...).toDouble() / 100.0` (`velXMps`, `velYMps`, `velZMps`)
     - `base + 22` (`uint16`): `(buf.getShort(base + 22).toInt() and 0xFFFF).toDouble() / 100.0` (`speedMps`)
     - `base + 24` (`int16`): `buf.getShort(base + 24).toDouble()` (`magSpinDps`), with `magSpinRpm = magSpinDps / 6.0` and `magSpinHz = magSpinDps / 360.0`
     - `base + 26` (`int16`): `buf.getShort(base + 26).toDouble()` (`gyroSpinDps`)
     - `base + 28` (`uint16`): `buf.getShort(base + 28).toInt() and 0xFFFF` (`flags`)
     - `base + 30` (`uint16`): `buf.getShort(base + 30).toInt() and 0xFFFF` (`reserved`)
   - Storage round-trip helpers (`encodeSample`, `decodeSample`, `writeSample`, `readSample`, lines `99-155`, `195-208`) use identical LE offsets/scales, validate `ByteOrder.LITTLE_ENDIAN` and remaining buffer bounds, and enforce finite/non-negative bounds before `roundToLong().coerceIn(...)`.
3. **`CONTROL` Commands (`encodeControl`, `BinaryCodec.kt:81-97`)**:
   - `StartTransfer(startIdx)`: 5 bytes LE (`0x01`, `startIdx.toInt()`).
   - `AckFlight(flightId)`: 3 bytes LE (`0x02`, `flightId.toShort()`).
   - `PauseTransfer`: 1 byte (`0x03`).
   - `Calibrate`: 1 byte (`0x04`).
   - `ZeroYawVel`: 1 byte (`0x05`).

### 1.3 Flight Summary Observations (`FlightSummaryCalculator.kt`)
- Empty `samples` (`lines 14-27`): returns zeroed `FlightSummary` with `sampleCount = 0`, `durationSec = 0.0`, and `0.0` for all peak metrics.
- Duration (`computeDurationSec`, `lines 73-84`):
  - `sampleRateHz > 0`: `samples.size.toDouble() / sampleRateHz.toDouble()`
  - `sampleRateHz == 0`: if `samples.size >= 2` and `isMonotonicNonDecreasing(samples)` and `spanMs > 0L`, returns `spanMs / 1000.0`; else `0.0`.
- Peaks (`lines 37-58`, `65-69`):
  - `peakSpeedMps = max(sample.speedMps)`, `peakSpeedKmh = peakSpeedMps * 3.6`
  - `peakSpinRpm = max(abs(sample.magSpinRpm))`, `peakSpinDps = max(abs(sample.magSpinDps))`
  - `maxAbsRollDeg = max(abs(sample.rollDeg))`, `maxAbsPitchDeg = max(abs(sample.pitchDeg))`

### 1.4 Grep & Test Command Results
1. **Grep for `android.` in `protocol/`**:
   `grep_search(Query="android.", SearchPath=".../app/src/main/java/com/smartfrisbee/telemetry/protocol")` -> `No results found`.
2. **Grep for `.copy(` across `app/src`**:
   `grep_search(Query=".copy(", SearchPath=".../app/src")` -> only 9 matches in `ModelContractsTest.kt`; 0 matches in production code, 0 `.copy(magSpinDps=...)` anywhere.
3. **Serialized Gradle Unit Test Execution (`--rerun-tasks`)**:
   Command:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   ```
   Output:
   ```text
   BUILD SUCCESSFUL in 31s
   24 actionable tasks: 24 executed
   ```
   Test XML results (`app/build/test-results/testDebugUnitTest/TEST-*.xml`):
   ```text
   TEST-com.smartfrisbee.telemetry.csv.CsvFormatterTest.xml: tests="7" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:11.159Z"
   TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml: tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:11.229Z"
   TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml: tests="10" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:11.360Z"
   TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml: tests="5" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:11.373Z"
   TEST-com.smartfrisbee.telemetry.storage.FileFlightRepositoryTest.xml: tests="9" skipped="0" failures="0" errors="0" timestamp="2026-11-23T08:52:11.381Z"
   ```
4. **Firmware Integrity Check**:
   `sha256sum .../esp32_pico_imu_telemetry.ino` -> `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` (unchanged).

---

## 2. Logic Chain

1. Observation 1.2(1) confirms every `STATUS` field offset (`0, 1, 2, 4, 8, 10`) and unsigned mask (`0xFF`, `0xFFFF`, `0xFFFFFFFFL`) matches `ANDROID_BLE_APP_SPEC.md:104-111`, preventing JVM sign-extension on `flight_id >= 0x8000`, `sample_count >= 0x80000000`, `sample_rate_hz >= 0x8000`, and `static_ms >= 0x8000`.
2. Observation 1.2(2) confirms `DATA` chunk decoding handles arbitrary `N = (len - 6) / 32` dynamically, rejects `< 6` or misaligned lengths (`% 32 != 0`), applies exact LE offsets `0..30`, keeps `int16` fields signed and `timestamp_ms`/`speed_cms`/`flags`/`reserved` unsigned, and constructs `TelemetrySample` directly with `magSpinRpm = magSpinDps / 6.0` and `magSpinHz = magSpinDps / 360.0` (avoiding `.copy(magSpinDps=...)` stale-derived-field bugs).
3. Observation 1.2(3) confirms all 5 `CONTROL` opcodes (`0x01`–`0x05`) and LE payload widths (`5`, `3`, `1`, `1`, `1` bytes) match `ANDROID_BLE_APP_SPEC.md:138-145` and `ControlCommand.kt`.
4. Observation 1.3 confirms `FlightSummaryCalculator` avoids division-by-zero on empty lists and `sampleRateHz == 0`, computes duration monotonically when `sampleRateHz == 0`, and uses `abs(...)` for spin, roll, and pitch peaks so negative excursions dominate properly.
5. Observation 1.4 confirms zero `android.*` dependencies in `protocol/`, zero `.copy(magSpinDps=...)` calls, untouched firmware, and fresh execution of all 15 protocol/summary tests (plus 26 sibling tests) with 0 failures.

---

## Findings

No Critical, Major, or Minor defects found in `BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `BinaryCodecTest.kt`, or `FlightSummaryCalculatorTest.kt`.

## Verified Claims

- `STATUS` 12-byte LE layout & unsigned masking (`0xFF`, `0xFFFF`, `0xFFFFFFFFL`) → verified via code inspection (`BinaryCodec.kt:16-42`) + `BinaryCodecTest` (`decodeStatus*`, 5 tests) → **PASS**
- `DATA` 6-byte header + dynamic `N x 32`-byte `TelemetrySample` LE decoding & unit conversions (`cdeg/100`, `cms2/100`, `cms/100`, `speed_cms/100`, `mag_spin_dps`, `rpm=dps/6.0`, `hz=dps/360.0`, `gyro_spin_dps`) → verified via code inspection (`BinaryCodec.kt:44-79,157-193`) + `BinaryCodecTest` (`decodeDataChunk*`, `encodeAndDecodeSample*`, 4 tests) → **PASS**
- All 5 `CONTROL` command encodings (`0x01`–`0x05`) → verified via code inspection (`BinaryCodec.kt:81-97`) + `BinaryCodecTest.encodeControlProducesExactLittleEndianCommandPayloads` → **PASS**
- Zero `android.*` imports in `protocol/` and zero `.copy(magSpinDps=...)` calls → verified via `grep_search` across `protocol/` and `app/src` → **PASS**
- `FlightSummaryCalculator` edge cases (`emptyList()`, `sampleRateHz == 0`, negative spin/roll/pitch) → verified via code inspection (`FlightSummaryCalculator.kt:9-94`) + `FlightSummaryCalculatorTest` (5 tests) → **PASS**
- Serialized Gradle `testDebugUnitTest` passing → verified via `flock ... ./gradlew testDebugUnitTest --rerun-tasks` (41/41 passed, 0 failures/errors/skipped) → **PASS**

## Coverage Gaps

- `BinaryCodec.writeSample` validation errors for `NaN`/`Infinity`/`speedMps < 0.0` and `ByteOrder.BIG_ENDIAN` are verified by code inspection (`BinaryCodec.kt:121-126,145-150,196,203`) rather than explicit negative-path unit tests — risk level: **low** (accept risk; `TelemetrySample.init` already rejects `speedMps < 0.0` and `NaN` for `speedMps`, and `FileFlightRepository` always allocates `LITTLE_ENDIAN` buffers).

## Unverified Items

- None within the M2 Protocol & Flight Summary review scope (`csv/` and `storage/` are outside this assignment's primary review scope, though `FileFlightRepository.kt` call sites into `protocol/` were inspected and all 41 unit tests ran and passed).

---

## Challenge Summary (Adversarial Review)

**Overall risk assessment**: **LOW**

### Stress-Test Analysis
- **Signed/unsigned boundary challenge**: Tested `0x80` flags, `0x8001`/`0xFFFF` `uint16` fields, `0x80000001L`/`0xFFFFFFFFL` `uint32` fields (`sample_count`, `timestamp_ms`, `first_idx`, `StartTransfer.startIdx`), and `Short.MIN_VALUE` (`-32768` -> `-327.68`) signed fields. Masking (`and 0xFF`, `and 0xFFFF`, `and 0xFFFFFFFFL`) prevents sign-extension everywhere.
- **Buffer boundary & offset challenge**: `decodeSample(bytes, offset)` checks `offset < 0 || bytes.size - offset < 32` (short-circuit prevents signed overflow). `readSample(buf)` reads from `buf.position()` and advances position by 32, safe on sliced/non-zero-position `ByteBuffer`s.
- **Empty `DATA` chunk (`N = 0`, 6 bytes)**: `BinaryCodec.decodeDataChunk` returns `TelemetryChunk(flightId, firstIdx, emptyList())`. Safe at codec layer; M3 `TelemetryTransferManager` must guard against infinite resume loops if firmware ever emits an empty `DATA` chunk.
- **Timestamp wraparound / non-monotonic timestamps at `sampleRateHz == 0`**: `FlightSummaryCalculator.isMonotonicNonDecreasing` detects decreasing timestamps and returns `0.0` duration rather than negative or wrapped duration.
- **Non-finite `Double` in `TelemetrySample` passed to `FlightSummaryCalculator`**: `if (absRoll > maxAbsRollDeg)` evaluates `NaN > max` as `false` (does not poison summary with `NaN`).

### Stress Test Results
- `STATUS` short payloads (`0`, `1`, `11` bytes) & trailing byte (`13` bytes) → `Result.failure` / decodes bytes `0..11` → **PASS** (`BinaryCodecTest`)
- `DATA` short/misaligned payloads (`0`, `1`, `5`, `7`, `37`, `39`, `229` bytes) & `N = 0, 1, 7, 10` chunks → `Result.failure` / exact `N` samples → **PASS** (`BinaryCodecTest`)
- `CONTROL` `0xFFFFFFFFL` `StartTransfer` & `0xFFFF` `AckFlight` → exact LE bytes without sign/truncation error → **PASS** (`BinaryCodecTest`)
- `FlightSummaryCalculator` empty list, single sample at `sampleRateHz = 0`, monotonic/non-monotonic timestamps at `0 Hz`, negative roll/pitch/spin dominance, `65535` uint16 bounds → **PASS** (`FlightSummaryCalculatorTest`)

### Unchallenged Areas
- M2 `csv/` and `storage/` internals beyond `FileFlightRepository`'s call contract into `protocol/`.

---

## 3. Caveats

- `BinaryCodec.decodeStatus` accepts payloads `>= 12` bytes (ignoring trailing bytes beyond byte 11) for forward compatibility, matching `BinaryCodecTest.decodeStatusRejectsShortPayloadsAndAllowsTrailingBytes` and `android_worker_m2_1/handoff.md`.
- `BinaryCodec` includes `encodeSample`, `decodeSample`, `writeSample`, and `readSample` helpers in addition to the 3 `BinaryCodecPort` methods listed in `PROJECT.md`; `FileFlightRepository.kt` consumes `writeSample` and `readSample` directly using the exact same 32-byte LE layout.

---

## 4. Conclusion

**APPROVE.** `BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `BinaryCodecTest.kt`, and `FlightSummaryCalculatorTest.kt` are accurate, pure-Kotlin, thoroughly tested, and fully compliant with `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md`. Ready for M2 completion / M3 progression.

---

## 5. Verification Method

Run serialized Gradle unit tests and static checks from `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
```bash
export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
grep -rn "android\." app/src/main/java/com/smartfrisbee/telemetry/protocol/
grep -rn "\.copy(" app/src/main/
```
Invalidation conditions: any failure in `testDebugUnitTest`, any `android.*` import inside `protocol/`, any `.copy(magSpinDps=...)` usage, or any mismatch with `ANDROID_BLE_APP_SPEC.md` Section 3 binary layouts.
