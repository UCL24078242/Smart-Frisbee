# M2 Iteration 1 Blueprint Handoff: Binary Protocol Codec & Flight Summary Calculator

**Summary:** Designed the pure-Kotlin (zero `android.*` imports) implementation blueprint and JVM unit test suite for `BinaryCodec.kt` (Features F4–F6, plus optional 32-byte sample serialization helpers for `storage/`) and `FlightSummaryCalculator.kt` (Feature F7), strictly aligned with `ANDROID_BLE_APP_SPEC.md`, `PROJECT.md`, and existing M1 `model/` domain contracts.

---

## 1. Observation

### 1.1 Existing M1 Domain Contracts (`app/src/main/java/com/smartfrisbee/telemetry/model/`)
1. **`BleUuids.kt:15-24`**:
   - Constants already defined: `STATUS_PAYLOAD_BYTES = 12`, `DATA_HEADER_BYTES = 6`, `TELEMETRY_SAMPLE_BYTES = 32`, `MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU = 7`.
   - Opcodes already defined as `Byte`: `OPCODE_START_TRANSFER = 0x01`, `OPCODE_ACK_FLIGHT = 0x02`, `OPCODE_PAUSE_TRANSFER = 0x03`, `OPCODE_CALIBRATE = 0x04`, `OPCODE_ZERO_YAW_VEL = 0x05`.
2. **`DiscState.kt:3-18`**:
   - Enum codes: `IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)`.
   - `DiscState.fromCode(code: Int)` returns `UNKNOWN` for any code outside `0..4`.
3. **`TelemetryModels.kt:3-175`**:
   - `StatusFlags.fromRaw(rawByte: Byte)` (`line 32`) masks `rawByte.toInt() and 0xFF` and extracts bits `0x01` (`psramFull`), `0x02` (`magOk`), `0x04` (`calibrated`).
   - `DiscStatus` (`lines 36-64`) enforces `flightId in 0..0xFFFF`, `sampleCount in 0L..0xFFFFFFFFL`, `sampleRateHz in 0..0xFFFF`, `staticMs in 0..0xFFFF`, and defines `estimatedDurationSec = if (sampleRateHz > 0) sampleCount.toDouble() / sampleRateHz.toDouble() else 0.0` (`lines 62-63`).
   - `TelemetrySample` (`lines 93-135`) enforces `timestampMs in 0L..0xFFFFFFFFL`, `speedMps >= 0.0`, `flags in 0..0xFFFF`, `reserved in 0..0xFFFF`. Crucially, `magSpinRpm: Double = magSpinDps / 6.0` (`line 106`) and `magSpinHz: Double = magSpinDps / 360.0` (`line 107`) are constructor default arguments — NOT computed getters — so `sample.copy(magSpinDps = newVal)` silently retains the old `magSpinRpm` and `magSpinHz` (also flagged in `android_challenger_m1_1/handoff.md:85`).
   - `TelemetryChunk` (`lines 137-150`) enforces `flightId in 0..0xFFFF` and `firstIdx in 0L..0xFFFFFFFFL`.
   - `FlightSummary` (`lines 152-175`) enforces `flightId in 0..0xFFFF`, `sampleCount >= 0`, `sampleRateHz in 0..0xFFFF`, and contains `durationSec`, `peakSpeedMps`, `peakSpeedKmh`, `peakSpinRpm`, `peakSpinDps`, `maxAbsRollDeg`, `maxAbsPitchDeg`.
4. **`ControlCommand.kt:3-43`**:
   - `StartTransfer(startIdx: Long)` validates `0L..0xFFFFFFFFL`, `opcode = 0x01`, `payloadSizeBytes = 5`.
   - `AckFlight(flightId: Int)` validates `0..0xFFFF`, `opcode = 0x02`, `payloadSizeBytes = 3`.
   - `PauseTransfer` (`0x03`, 1B), `Calibrate` (`0x04`, 1B), `ZeroYawVel` (`0x05`, 1B).

### 1.2 Protocol Specification & Project Contracts
1. **`ANDROID_BLE_APP_SPEC.md:103-145`**:
   - `STATUS` (12B LE): `state` u8@0, `flags` u8@1, `flight_id` u16@2, `sample_count` u32@4, `sample_rate_hz` u16@8, `static_ms` u16@10.
   - `DATA` chunk: 6B LE header (`flight_id` u16@0, `first_idx` u32@2) + $N \times 32$-byte LE `TelemetrySample` (`timestamp_ms` u32@0, `roll/pitch/yaw_cdeg` i16@4,6,8 `/ 100.0`, `a_lin_x/y/z_cms2` i16@10,12,14 `/ 100.0`, `vel_x/y/z_cms` i16@16,18,20 `/ 100.0`, `speed_cms` u16@22 `/ 100.0`, `mag_spin_dps` i16@24 `* 1.0`, `gyro_spin_dps` i16@26 `* 1.0`, `flags` u16@28, `reserved` u16@30; `rpm = dps / 6.0`, `hz = dps / 360.0`).
   - `CONTROL` commands: `0x01` + u32 `start_idx` (5B), `0x02` + u16 `flight_id` (3B), `0x03` (1B), `0x04` (1B), `0x05` (1B).
2. **`ANDROID_BLE_APP_SPEC.md:31, 61-65, 77`**:
   - Screen 1 & Screen 2 both show `Samples: 1,240 (12.4 s @ 100 Hz)` and `Flight #04 (12.4 s)`.
   - Screen 2 cards: `Peak Speed: 21.4 m/s (77.0 km/h)`, `Peak Spin: 1,320 RPM (7,920 deg/s)`, `Max Roll/Pitch: ±18.4° / ±9.2°`, computed from `max(speed)`, `max(|mag_spin_rpm|)`, flight duration.
3. **`ModelContractsTest.kt:145-146, 173-174, 420`**:
   - Verifies signed `magSpinDps = -7920.0 -> magSpinRpm = -1320.0, magSpinHz = -22.0` (`lines 173-174`).
   - Reference fake uses `duration = if (sampleRateHz > 0) samples.size.toDouble() / sampleRateHz else 0.0` (`line 420`).
   - Note on firmware `esp32_pico_imu_telemetry.ino:590-591`: firmware serial text computes unsigned `fabsf(mag_spin_dps)/6.0`, whereas `ANDROID_BLE_APP_SPEC.md:132` and `TelemetryModels.kt:106-107` preserve signed `dps / 6.0` and `dps / 360.0` on `TelemetrySample` and apply `abs()` in `FlightSummaryCalculator` (`ANDROID_BLE_APP_SPEC.md:77`: `max(|mag_spin_rpm|)`).
4. **`PROJECT.md:89, 161-164` & `app/build.gradle.kts:48-52, 74-75`**:
   - `BinaryCodec` static-style methods (`BinaryCodec.decodeStatus`, `decodeDataChunk`, `encodeControl`).
   - Feature F7 explicitly notes: `duration (guarded for sample_rate_hz == 0)`.
   - Build uses Kotlin `2.3.21`, JVM 17 target, JUnit `4.13.2`, `kotlinx-coroutines-test:1.11.0`.

---

## 2. Logic Chain & Implementation Blueprint

### 2.1 `BinaryCodec.kt` (`app/src/main/java/com/smartfrisbee/telemetry/protocol/BinaryCodec.kt`)
- **Pure-JVM imports only**: `java.nio.ByteBuffer`, `java.nio.ByteOrder`, `kotlin.math.roundToInt`, and `com.smartfrisbee.telemetry.model.*` (zero `android.*` imports).
- **Packet Framing & Validation Choices**:
  1. **`decodeStatus(bytes: ByteArray): Result<DiscStatus>`**:
     - Reject `bytes.size < BleUuids.STATUS_PAYLOAD_BYTES` (`12`) cleanly with `Result.failure(IllegalArgumentException(...))`.
     - Accept `bytes.size >= 12` and read offsets `0..11` in `ByteOrder.LITTLE_ENDIAN`. Rationale: prevents `BufferUnderflowException` on short packets while remaining forward-compatible if future firmware appends trailing status bytes (if strict `!= 12` rejection is ever desired, it is a 1-line check; see Caveats).
     - Unsigned masking: `stateCode = bytes[0].toInt() and 0xFF`, `flags = StatusFlags.fromRaw(bytes[1])`, `flightId = buf.getShort(2).toInt() and 0xFFFF`, `sampleCount = buf.getInt(4).toLong() and 0xFFFFFFFFL`, `sampleRateHz = buf.getShort(8).toInt() and 0xFFFF`, `staticMs = buf.getShort(10).toInt() and 0xFFFF`.
  2. **`decodeDataChunk(bytes: ByteArray): Result<TelemetryChunk>`**:
     - **Strict framing check**: require BOTH `bytes.size >= BleUuids.DATA_HEADER_BYTES` (`6`) AND `(bytes.size - BleUuids.DATA_HEADER_BYTES) % BleUuids.TELEMETRY_SAMPLE_BYTES == 0` (`% 32 == 0`).
     - Rationale: Unlike trailing status bytes, a `DATA` payload whose sample region is not an exact multiple of 32 bytes indicates ATT truncation mid-record or corrupt framing; silently dropping trailing bytes would cause silent sample loss or misaligned indices during transfer resume. Returning `Result.failure(IllegalArgumentException(...))` surfaces framing corruption cleanly.
     - **`N = 0` (`bytes.size == 6`)**: `(6 - 6) % 32 == 0` -> valid empty chunk `TelemetryChunk(flightId, firstIdx, emptyList())` (supports header-only / end-of-stream notifications without failing).
     - **Dynamic `N`**: `sampleCount = (bytes.size - 6) / 32` supports `N = 0, 1, 7` (MTU 247 = 230B) and any larger negotiated MTU dynamically.
     - **Critical `TelemetrySample` construction rule**: Construct `TelemetrySample(...)` directly with explicit `magSpinRpm = magSpinDps / 6.0` and `magSpinHz = magSpinDps / 360.0`. **Never** call `.copy(magSpinDps = ...)`.
     - **Critical unsigned `speed_cms` masking**: `val speedCms = buf.getShort(base + 22).toInt() and 0xFFFF; val speedMps = speedCms / 100.0`. Without `& 0xFFFF`, values `>= 32768` (`>= 327.68 m/s`) sign-extend negative and trip `TelemetrySample.init`'s `require(speedMps >= 0.0)`.
  3. **`encodeControl(command: ControlCommand): ByteArray`**:
     - `StartTransfer`: `ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(command.opcode).putInt(command.startIdx.toInt()).array()`.
     - `AckFlight`: `ByteBuffer.allocate(3).order(ByteOrder.LITTLE_ENDIAN).put(command.opcode).putShort(command.flightId.toShort()).array()`.
     - `PauseTransfer` / `Calibrate` / `ZeroYawVel`: `byteArrayOf(command.opcode)`.
  4. **Optional 32-byte `TelemetrySample` binary helpers (`encodeSample` / `decodeSample` / `decodeSamples`)**:
     - Including `encodeSample(sample: TelemetrySample): ByteArray` (32B LE) and `decodeSample(bytes: ByteArray, offset: Int = 0): Result<TelemetrySample>` in `BinaryCodec` lets `storage/FileFlightRepository.kt` share the single canonical 32-byte LE wire layout without duplicating byte offsets.
     - Uses `.roundToInt()` before narrowing centi-units (`* 100.0`) to `Short` / `uint16` to avoid IEEE-754 truncation drift (e.g., `-12.34 * 100.0 = -1233.9999999999998` -> `-1234`, not `-1233`).

#### Exact Blueprint: `BinaryCodec.kt`
```kotlin
package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.ControlCommand
import com.smartfrisbee.telemetry.model.DiscState
import com.smartfrisbee.telemetry.model.DiscStatus
import com.smartfrisbee.telemetry.model.StatusFlags
import com.smartfrisbee.telemetry.model.TelemetryChunk
import com.smartfrisbee.telemetry.model.TelemetrySample
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

object BinaryCodec {

    fun decodeStatus(bytes: ByteArray): Result<DiscStatus> {
        if (bytes.size < BleUuids.STATUS_PAYLOAD_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "STATUS payload must be at least ${BleUuids.STATUS_PAYLOAD_BYTES} bytes, got ${bytes.size}"
                )
            )
        }
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val stateCode = bytes[0].toInt() and 0xFF
            val flags = StatusFlags.fromRaw(bytes[1])
            val flightId = buf.getShort(2).toInt() and 0xFFFF
            val sampleCount = buf.getInt(4).toLong() and 0xFFFFFFFFL
            val sampleRateHz = buf.getShort(8).toInt() and 0xFFFF
            val staticMs = buf.getShort(10).toInt() and 0xFFFF

            DiscStatus(
                state = DiscState.fromCode(stateCode),
                flags = flags,
                flightId = flightId,
                sampleCount = sampleCount,
                sampleRateHz = sampleRateHz,
                staticMs = staticMs,
            )
        }
    }

    fun decodeDataChunk(bytes: ByteArray): Result<TelemetryChunk> {
        if (bytes.size < BleUuids.DATA_HEADER_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "DATA chunk must be at least ${BleUuids.DATA_HEADER_BYTES} bytes, got ${bytes.size}"
                )
            )
        }
        val payloadBytes = bytes.size - BleUuids.DATA_HEADER_BYTES
        if (payloadBytes % BleUuids.TELEMETRY_SAMPLE_BYTES != 0) {
            return Result.failure(
                IllegalArgumentException(
                    "DATA chunk sample payload ($payloadBytes bytes) is not a multiple of ${BleUuids.TELEMETRY_SAMPLE_BYTES}"
                )
            )
        }

        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val flightId = buf.getShort(0).toInt() and 0xFFFF
            val firstIdx = buf.getInt(2).toLong() and 0xFFFFFFFFL
            val count = payloadBytes / BleUuids.TELEMETRY_SAMPLE_BYTES

            val samples = ArrayList<TelemetrySample>(count)
            for (i in 0 until count) {
                val base = BleUuids.DATA_HEADER_BYTES + i * BleUuids.TELEMETRY_SAMPLE_BYTES
                samples.add(readSampleFromBuffer(buf, base))
            }

            TelemetryChunk(
                flightId = flightId,
                firstIdx = firstIdx,
                samples = samples,
            )
        }
    }

    fun encodeControl(command: ControlCommand): ByteArray = when (command) {
        is ControlCommand.StartTransfer -> ByteBuffer.allocate(command.payloadSizeBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(command.opcode)
            .putInt(command.startIdx.toInt())
            .array()

        is ControlCommand.AckFlight -> ByteBuffer.allocate(command.payloadSizeBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(command.opcode)
            .putShort(command.flightId.toShort())
            .array()

        ControlCommand.PauseTransfer,
        ControlCommand.Calibrate,
        ControlCommand.ZeroYawVel -> byteArrayOf(command.opcode)
    }

    fun decodeSample(bytes: ByteArray, offset: Int = 0): Result<TelemetrySample> {
        if (offset < 0 || bytes.size - offset < BleUuids.TELEMETRY_SAMPLE_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Need ${BleUuids.TELEMETRY_SAMPLE_BYTES} bytes from offset $offset, buffer size ${bytes.size}"
                )
            )
        }
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            readSampleFromBuffer(buf, offset)
        }
    }

    fun encodeSample(sample: TelemetrySample): ByteArray {
        val buf = ByteBuffer.allocate(BleUuids.TELEMETRY_SAMPLE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sample.timestampMs.toInt())
        buf.putShort(scaleToInt16(sample.rollDeg, 100.0))
        buf.putShort(scaleToInt16(sample.pitchDeg, 100.0))
        buf.putShort(scaleToInt16(sample.yawDeg, 100.0))
        buf.putShort(scaleToInt16(sample.aLinXMps2, 100.0))
        buf.putShort(scaleToInt16(sample.aLinYMps2, 100.0))
        buf.putShort(scaleToInt16(sample.aLinZMps2, 100.0))
        buf.putShort(scaleToInt16(sample.velXMps, 100.0))
        buf.putShort(scaleToInt16(sample.velYMps, 100.0))
        buf.putShort(scaleToInt16(sample.velZMps, 100.0))
        buf.putShort(scaleToUint16(sample.speedMps, 100.0))
        buf.putShort(scaleToInt16(sample.magSpinDps, 1.0))
        buf.putShort(scaleToInt16(sample.gyroSpinDps, 1.0))
        buf.putShort((sample.flags and 0xFFFF).toShort())
        buf.putShort((sample.reserved and 0xFFFF).toShort())
        return buf.array()
    }

    private fun readSampleFromBuffer(buf: ByteBuffer, base: Int): TelemetrySample {
        val timestampMs = buf.getInt(base + 0).toLong() and 0xFFFFFFFFL
        val rollDeg = buf.getShort(base + 4).toDouble() / 100.0
        val pitchDeg = buf.getShort(base + 6).toDouble() / 100.0
        val yawDeg = buf.getShort(base + 8).toDouble() / 100.0
        val aLinXMps2 = buf.getShort(base + 10).toDouble() / 100.0
        val aLinYMps2 = buf.getShort(base + 12).toDouble() / 100.0
        val aLinZMps2 = buf.getShort(base + 14).toDouble() / 100.0
        val velXMps = buf.getShort(base + 16).toDouble() / 100.0
        val velYMps = buf.getShort(base + 18).toDouble() / 100.0
        val velZMps = buf.getShort(base + 20).toDouble() / 100.0
        val speedMps = (buf.getShort(base + 22).toInt() and 0xFFFF).toDouble() / 100.0
        val magSpinDps = buf.getShort(base + 24).toDouble()
        val gyroSpinDps = buf.getShort(base + 26).toDouble()
        val flags = buf.getShort(base + 28).toInt() and 0xFFFF
        val reserved = buf.getShort(base + 30).toInt() and 0xFFFF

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
            magSpinRpm = magSpinDps / 6.0,
            magSpinHz = magSpinDps / 360.0,
            gyroSpinDps = gyroSpinDps,
            flags = flags,
            reserved = reserved,
        )
    }

    private fun scaleToInt16(value: Double, scale: Double): Short =
        (value * scale).roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()

    private fun scaleToUint16(value: Double, scale: Double): Short =
        (value * scale).roundToInt()
            .coerceIn(0, 0xFFFF)
            .toShort()
}
```

---

### 2.2 `FlightSummaryCalculator.kt` (`app/src/main/java/com/smartfrisbee/telemetry/protocol/FlightSummaryCalculator.kt`)

#### Duration Design & Spec Alignment Analysis (`12.4 s` vs `12.39 s`)
For `Flight #04` with `1,240` samples logged at `100 Hz` (`10 ms` period, timestamps `0, 10, 20, ..., 12390` ms):
- **Sample-count formula (`samples.size / sampleRateHz.toDouble()`)**: `1240 / 100.0 = 12.4 s`.
  - Matches `ANDROID_BLE_APP_SPEC.md:31` (`Samples: 1,240 (12.4 s @ 100 Hz)`), `ANDROID_BLE_APP_SPEC.md:61` (`Flight #04 (12.4 s)`), `DiscStatus.estimatedDurationSec` (`TelemetryModels.kt:63`), `ModelContractsTest.kt:146, 420`, and `PROJECT.md:89` (`duration (guarded for sample_rate_hz == 0)`).
  - Represents the full $N \cdot \Delta t$ sampled window and returns `0.01 s` for a 1-sample capture @ 100 Hz, as well as remaining immune to synthetic test fixtures with identical timestamps (`timestampMs = 0L`).
- **Timestamp-span formula (`(last.timestampMs - first.timestampMs) / 1000.0`)**: `(12390 - 0) / 1000.0 = 12.39 s`.
  - Differs by one fencepost sample interval (`1 / sampleRateHz = 0.01 s`), though `"%.1f"` UI formatting still renders `"12.4 s"`.
  - Valuable when `sampleRateHz == 0` (rate unknown) or when actual hardware loop intervals drift from nominal `sampleRateHz`.

**Recommended Design (Sample-Rate-First with Monotonic Timestamp-Span Fallback)**:
1. `samples.isEmpty()` -> `0.0`.
2. `sampleRateHz > 0` -> `samples.size.toDouble() / sampleRateHz.toDouble()` (exact `12.4` for 1,240 samples @ 100 Hz; consistent with `DiscStatus.estimatedDurationSec`).
3. Else (`sampleRateHz == 0`): if `samples.size >= 2` and timestamps are monotonically non-decreasing (`isMonotonicNonDecreasing(samples)`) with `last.timestampMs > first.timestampMs`, return `(last.timestampMs - first.timestampMs) / 1000.0`.
4. Else -> `0.0` (never divides by zero, never returns `NaN`/`Infinity` or negative duration).

*(Alternative Option A — Timestamp-span-first when `samples.size >= 2` & monotonic & `last > first`, fallback to `samples.size / sampleRateHz` — is a trivial branch reorder if the team explicitly prefers elapsed timestamp span over nominal sample-rate duration; note that under Option A, exact `Double` assertions on `0..12390 ms` must expect `12.39`, not `12.4`.)*

#### Exact Blueprint: `FlightSummaryCalculator.kt`
```kotlin
package com.smartfrisbee.telemetry.protocol

import com.smartfrisbee.telemetry.model.FlightSummary
import com.smartfrisbee.telemetry.model.TelemetrySample
import kotlin.math.abs

object FlightSummaryCalculator {

    fun calculate(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<TelemetrySample>,
    ): FlightSummary {
        if (samples.isEmpty()) {
            return FlightSummary(
                flightId = flightId,
                sampleCount = 0,
                sampleRateHz = sampleRateHz,
                durationSec = 0.0,
                peakSpeedMps = 0.0,
                peakSpeedKmh = 0.0,
                peakSpinRpm = 0.0,
                peakSpinDps = 0.0,
                maxAbsRollDeg = 0.0,
                maxAbsPitchDeg = 0.0,
            )
        }

        val durationSec = computeDurationSec(sampleRateHz, samples)

        var peakSpeedMps = 0.0
        var peakSpinRpm = 0.0
        var peakSpinDps = 0.0
        var maxAbsRollDeg = 0.0
        var maxAbsPitchDeg = 0.0

        for (sample in samples) {
            if (sample.speedMps > peakSpeedMps) {
                peakSpeedMps = sample.speedMps
            }
            val absRpm = abs(sample.magSpinRpm)
            if (absRpm > peakSpinRpm) {
                peakSpinRpm = absRpm
            }
            val absDps = abs(sample.magSpinDps)
            if (absDps > peakSpinDps) {
                peakSpinDps = absDps
            }
            val absRoll = abs(sample.rollDeg)
            if (absRoll > maxAbsRollDeg) {
                maxAbsRollDeg = absRoll
            }
            val absPitch = abs(sample.pitchDeg)
            if (absPitch > maxAbsPitchDeg) {
                maxAbsPitchDeg = absPitch
            }
        }

        return FlightSummary(
            flightId = flightId,
            sampleCount = samples.size,
            sampleRateHz = sampleRateHz,
            durationSec = durationSec,
            peakSpeedMps = peakSpeedMps,
            peakSpeedKmh = peakSpeedMps * 3.6,
            peakSpinRpm = peakSpinRpm,
            peakSpinDps = peakSpinDps,
            maxAbsRollDeg = maxAbsRollDeg,
            maxAbsPitchDeg = maxAbsPitchDeg,
        )
    }

    private fun computeDurationSec(sampleRateHz: Int, samples: List<TelemetrySample>): Double {
        if (sampleRateHz > 0) {
            return samples.size.toDouble() / sampleRateHz.toDouble()
        }
        if (samples.size >= 2 && isMonotonicNonDecreasing(samples)) {
            val spanMs = samples.last().timestampMs - samples.first().timestampMs
            if (spanMs > 0L) {
                return spanMs.toDouble() / 1000.0
            }
        }
        return 0.0
    }

    private fun isMonotonicNonDecreasing(samples: List<TelemetrySample>): Boolean {
        for (i in 1 until samples.size) {
            if (samples[i].timestampMs < samples[i - 1].timestampMs) {
                return false
            }
        }
        return true
    }
}
```
*Note on `peakSpinDps`*: Tracking `abs(sample.magSpinDps)` directly (and `abs(sample.magSpinRpm)` directly) preserves exact degree-per-second magnitude without `dps / 6.0 * 6.0` floating-point drift on non-multiples of `6`, while matching `peakSpinRpm * 6.0` whenever `magSpinDps` is a multiple of `6` (e.g., `1320.0 * 6.0 == 7920.0`).

---

### 2.3 JVM Unit Test Blueprint (`app/src/test/java/com/smartfrisbee/telemetry/protocol/`)

#### 1. `BinaryCodecTest.kt`
Verify with exact LE `ByteBuffer` builders and hand-crafted raw byte arrays:
- **`decodeStatus` tests**:
  - Spec fixture (`state=3`, `flags=0x06`, `flightId=4`, `sampleCount=1240`, `sampleRateHz=100`, `staticMs=4000` -> `TRANSFER_READY`, `magOk=true`, `calibrated=true`, `psramFull=false`, `estimatedDurationSec=12.4`).
  - All `DiscState` codes (`0..4`) + unknown (`5`, `255` -> `DiscState.UNKNOWN`).
  - All `StatusFlags` masks (`0x00`, `0x01`, `0x02`, `0x04`, `0x07`, `0xFF`).
  - Unsigned extremes: all zeros, `uint16` high-bit (`0x8001` = `32769`) & max (`0xFFFF` = `65535`), `uint32` high-bit (`0x80000001` = `2147483649L`) & max (`0xFFFFFFFF` = `4294967295L`).
  - Malformed `< 12` bytes (`0`, `1`, `11` bytes -> `Result.isFailure`), and `13` bytes (`Result.isSuccess` reading bytes `0..11`).
- **`decodeDataChunk` tests**:
  - Dynamic chunk counts: `N = 0` (`6` bytes, empty `samples`), `N = 1` (`38` bytes), `N = 7` (`230` bytes, MTU 247 max chunk), `N = 10` (`326` bytes).
  - Exact scaling & negative `int16` values: `roll=-1840 (-18.4°)`, `pitch=-920 (-9.2°)`, `yaw=-18000 (-180.0°)`, `aLin=(-32768, -981, 32767)` -> `(-327.68, -9.81, 327.67)`, `vel=(-32768, -250, 32767)` -> `(-327.68, -2.50, 327.67)`, `magSpinDps=-7920` -> `magSpinRpm=-1320.0, magSpinHz=-22.0`, `gyroSpinDps=-32768.0`.
  - Unsigned extremes: `flightId=65535`, `firstIdx=0xFFFFFFFFL`, `timestampMs=0xFFFFFFFFL` and `0x80000001L`, `speed_cms=32768` (`327.68 m/s`) and `65535` (`655.35 m/s`), `flags=0x0001`, `0x0002`, `0x8003`, `0xFFFF`, `reserved=0xFFFF`.
  - Malformed packets: `0`, `1`, `5` bytes (`< 6`), `7`, `37`, `39`, `229` bytes (`(size - 6) % 32 != 0`) -> all return `Result.isFailure`.
- **`encodeControl` tests**:
  - `StartTransfer(0L)` -> `[0x01, 0, 0, 0, 0]` (5B).
  - `StartTransfer(0x12345678L)` -> `[0x01, 0x78, 0x56, 0x34, 0x12]` (verifies LE byte ordering).
  - `StartTransfer(0xFFFFFFFFL)` -> `[0x01, -1, -1, -1, -1]` (5B).
  - `AckFlight(0)` -> `[0x02, 0, 0]` (3B).
  - `AckFlight(0x1234)` -> `[0x02, 0x34, 0x12]` (verifies LE byte ordering).
  - `AckFlight(65535)` -> `[0x02, -1, -1]` (3B).
  - `PauseTransfer` -> `[0x03]` (1B), `Calibrate` -> `[0x04]` (1B), `ZeroYawVel` -> `[0x05]` (1B).
- **`encodeSample` / `decodeSample` tests**:
  - Round-trip positive, negative (e.g. `-12.34°`), zero, and unsigned extremes (`timestampMs = 0xFFFFFFFFL`, `speedMps = 655.35`, `flags = 0xFFFF`, `reserved = 0xFFFF`).
  - Short-buffer / negative-offset rejection in `decodeSample`.

#### 2. `FlightSummaryCalculatorTest.kt`
Verify with direct `TelemetrySample(...)` construction (no `.copy(magSpinDps = ...)`):
- Empty `samples` with `sampleRateHz = 100` and `sampleRateHz = 0` -> all `0.0`, `sampleCount = 0`.
- Single sample (`size = 1`) with `sampleRateHz = 50` -> `durationSec = 0.02`, exact peak/abs values.
- `sampleRateHz = 0` with `1` sample -> `0.0`.
- `sampleRateHz = 0` with monotonic timestamps `[100L, 1100L, 2600L]` -> `durationSec = 2.5`.
- `sampleRateHz = 0` with non-monotonic timestamps `[2000L, 1000L]` -> `durationSec = 0.0` (never negative).
- Spec Flight #04 fixture (`flightId = 4`, `1240` samples @ `100 Hz`, peak speed `21.4 m/s`, spin `7920.0 deg/s`, roll `-18.4°`, pitch `9.2°`): `durationSec = 12.4`, `peakSpeedMps = 21.4`, `peakSpeedKmh = 77.04`, `peakSpinRpm = 1320.0`, `peakSpinDps = 7920.0`, `maxAbsRollDeg = 18.4`, `maxAbsPitchDeg = 9.2`.
- Negative dominance: `magSpinDps = -7920.0` beats `+3600.0` -> `peakSpinRpm = 1320.0`, `peakSpinDps = 7920.0`; `rollDeg = -45.5` beats `+30.0` -> `maxAbsRollDeg = 45.5`; `pitchDeg = -22.25` beats `+10.0` -> `maxAbsPitchDeg = 22.25`.
- Unsigned extremes: `flightId = 65535`, `sampleRateHz = 65535`.

---

## 3. Caveats
1. **`decodeStatus` length `> 12` bytes**: The blueprint rejects `< 12` bytes and allows `>= 12` bytes (ignoring trailing bytes for forward compatibility). If strict `bytes.size != 12` rejection is preferred by the M2 worker/challenger, change `<` to `!=` at the top of `decodeStatus` and adjust the 13-byte test accordingly.
2. **Duration calculation `12.4 s` vs `12.39 s`**: The blueprint prefers `samples.size / sampleRateHz.toDouble()` when `sampleRateHz > 0` (matching `1240 / 100.0 = 12.4` in `ANDROID_BLE_APP_SPEC.md:31,61`, `DiscStatus.estimatedDurationSec`, `ModelContractsTest.kt:420`, and `PROJECT.md:89`) and falls back to monotonic timestamp span when `sampleRateHz == 0`. If actual timestamp span were prioritized first whenever `samples.size >= 2`, `1,240` evenly spaced `100 Hz` samples `[0, 10, ..., 12390]` would yield `12.39 s` instead of `12.4 s`.
3. **Storage binary format**: `BinaryCodec.encodeSample` / `decodeSample` are proposed as additive helpers for `storage/FileFlightRepository.kt` to avoid duplicating the 32-byte LE layout; verify alignment with `android_explorer_m2_3`'s `storage/` blueprint during M2 implementation.
4. **Read-only constraint**: No files in `Android App/test_app_ver1/` were modified during this exploration.

---

## 4. Conclusion
Ready for M2 Worker implementation. All byte offsets, LE signed/unsigned masks, dynamic chunking (`N = 0..7+`), control command encodings (`0x01`–`0x05`), `TelemetrySample` construction (avoiding `.copy(magSpinDps = ...)`), and `FlightSummaryCalculator` edge-case guards are fully specified and verified against M1 `model/*.kt` and `ANDROID_BLE_APP_SPEC.md`.

---

## 5. Verification Method
Once M2 Worker implements `BinaryCodec.kt`, `FlightSummaryCalculator.kt`, `BinaryCodecTest.kt`, and `FlightSummaryCalculatorTest.kt` in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
1. **Verify zero `android.*` imports in `protocol/`**:
   ```bash
   grep -rn "android" "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/protocol"
   ```
   Expected: no matches (exit code 1).
2. **Verify no `.copy(magSpinDps` calls**:
   ```bash
   grep -rn "\.copy(" "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src" | grep "magSpin"
   ```
   Expected: no matches.
3. **Run JVM unit tests** (avoid concurrent Gradle invocations in `test_app_ver1`):
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   ./gradlew testDebugUnitTest --rerun-tasks --no-daemon --console=plain
   ```
   Inspect `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.protocol.BinaryCodecTest.xml` and `TEST-com.smartfrisbee.telemetry.protocol.FlightSummaryCalculatorTest.xml` (`failures="0"`, `errors="0"`, `skipped="0"`).
4. **Invalidation conditions**: Any failure/skip in protocol unit tests, any `android.*` import in `protocol/`, any sign-extension defect on `uint16`/`uint32` fields (`speed_cms >= 32768`, `sampleCount >= 0x80000000L`), or any `.copy(magSpinDps = ...)` usage on `TelemetrySample`.
