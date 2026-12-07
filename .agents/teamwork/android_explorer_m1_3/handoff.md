# M1 Iteration 1 Blueprint: Domain Models, Interface Contracts & Unit Tests

**Summary:** Designed the complete, pure-Kotlin (zero `android.*` imports) specification for `app/src/main/java/com/smartfrisbee/telemetry/model/` (`BleUuids.kt`, `DiscState.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, `Contracts.kt`) and `app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt`, enforcing strict unsigned `uint8`/`uint16`/`uint32` JVM widening and covering all M2/M3/M4/E2E contract needs.

---

## 1. Observation

Direct read-only inspection of the authoritative project documents established the following facts:

1. **Workspace Target State (`Android App/`):**
   - `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App` contains only `ANDROID_BLE_APP_SPEC.md` (`10533` bytes); `test_app_ver1` does not exist yet.
   - `ORIGINAL_REQUEST.md:5,24,33-34` mandates delivering the Android app inside `Android App/test_app_ver1`, leaving `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` untouched, and passing `assembleDebug` and `testDebugUnitTest`.

2. **GATT UUIDs, MTU & Opcodes (`ANDROID_BLE_APP_SPEC.md:90-98, 137-145, 152-153`; `PROJECT.md:116-122`):**
   - Service UUID: `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `STATUS` Char UUID (`Read`, `Notify`): `7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `DATA` Char UUID (`Notify`): `7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - `CONTROL` Char UUID (`Write` with response): `7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
   - Standard Bluetooth SIG CCCD UUID: `00002902-0000-1000-8000-00805f9b34fb`
   - Target MTU: `247` (yields `244` ATT payload bytes, fitting `6 + 7 * 32 = 230` bytes = 7 samples per `DATA` notification).
   - `CONTROL` opcodes: `0x01` `START_TRANSFER` (+ `uint32 start_idx` LE = 5 bytes), `0x02` `ACK_FLIGHT` (+ `uint16 flight_id` LE = 3 bytes), `0x03` `PAUSE_TRANSFER` (1 byte), `0x04` `CALIBRATE` (1 byte), `0x05` `ZERO_YAW_VEL` (1 byte).

3. **Disc States & Static-Control Gating (`ANDROID_BLE_APP_SPEC.md:46-52, 106`; `PROJECT.md:125`):**
   - `STATUS.state` codes: `0 = IDLE`, `1 = IN_FLIGHT`, `2 = STATIC_WAIT`, `3 = TRANSFER_READY`, `4 = TRANSFERRING`, fallback `UNKNOWN(-1)`.
   - `Calibrate IMU` (`0x04`) and `Zero Yaw / Vel` (`0x05`) are enabled ONLY when `state == IDLE || state == TRANSFER_READY` (`ANDROID_BLE_APP_SPEC.md:52`).

4. **Binary Packet Fields & Signedness (`ANDROID_BLE_APP_SPEC.md:103-135`; `ORIGINAL_REQUEST.md:37`; `survey_1/handoff.md:58-97`; `survey_2/handoff.md:28-58, 129-133`):**
   - `STATUS` (12 bytes LE): `state` (`uint8 @0`), `flags` (`uint8 @1`: bit 0 `psram_full`, bit 1 `mag_ok`, bit 2 `calibrated`), `flight_id` (`uint16 @2`), `sample_count` (`uint32 @4`), `sample_rate_hz` (`uint16 @8`), `static_ms` (`uint16 @10`).
   - `DATA` chunk header (6 bytes LE): `flight_id` (`uint16 @0`), `first_idx` (`uint32 @2`).
   - `TelemetrySample` (32 bytes LE): `timestamp_ms` (`uint32 @0`), `roll/pitch/yaw_cdeg` (`int16 @4,6,8` -> `/ 100.0`), `a_lin_x/y/z_cms2` (`int16 @10,12,14` -> `/ 100.0`), `vel_x/y/z_cms` (`int16 @16,18,20` -> `/ 100.0`), `speed_cms` (`uint16 @22` -> `/ 100.0`), `mag_spin_dps` (`int16 @24` -> `* 1.0`, `rpm = dps / 6.0`, `hz = dps / 360.0`), `gyro_spin_dps` (`int16 @26` -> `* 1.0`), `flags` (`uint16 @28`: bit 0 `ZUPT`, bit 1 `MAG_HANDOVER`), `reserved` (`uint16 @30`).
   - `ANDROID_BLE_APP_SPEC.md:31-32` renders `1,240` samples × `32` bytes (`39,680` bytes) as `Payload: 39.7 KB`, indicating decimal KB (`bytes / 1000.0`).
   - `ANDROID_BLE_APP_SPEC.md:132` and `ORIGINAL_REQUEST.md:37` specify `rpm = dps / 6.0` and `hz = dps / 360.0` (preserving sign on `TelemetrySample`), while `ANDROID_BLE_APP_SPEC.md:77` specifies `max(|mag_spin_rpm|)` for Flight Summary Peak Spin.

5. **Toolchain & Interface Architecture (`PROJECT.md:10-15, 38-43, 142-166`; `survey_3/handoff.md:118-133`):**
   - Kotlin `2.3.21`, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, `kotlinx-coroutines` `1.11.0`, `junit:junit:4.13.2`.
   - `model/` contracts (`BleTransport`, `FlightRepository`, `CsvExportPort`) must remain pure Kotlin/JVM without Android framework types (`BluetoothGatt`, `BluetoothDevice`, `Context`, `Uri`) so M2/M3/M4/E2E tests run on the JVM cleanly.

---

## 2. Unsigned Type Safety Verification (`uint8` / `uint16` / `uint32`)

JVM `Byte`, `Short`, and `Int` are signed two's-complement types. Every unsigned wire field in `model/` is widened to the next larger signed JVM primitive and validated in `init` blocks:

| Protocol Field | Wire Type | Max Unsigned Value | Kotlin Model Type | Validation Guard (`init`) | Overflow Risk Eliminated |
|---|---|---|---|---|---|
| `STATUS.state` | `uint8` | `255` | `DiscState` (decoded from `Int` `0..255`) | `fromCode(Int)` maps unknown to `UNKNOWN(-1)` | Negative `Byte` (`-128..-1`) cannot alias `0..4` |
| `STATUS.flags` | `uint8` | `255` (`0xFF`) | `StatusFlags.raw: Int` | `raw in 0..0xFF` | Signed `Byte` bit 7 (`0x80`) stays `+128`, not `-128` |
| `STATUS.flight_id`, `DATA.flight_id`, `AckFlight.flightId`, `SavedFlightMeta.flightId`, `FlightSummary.flightId`, `PartialTransferState.flightId`, `TransferProgress.flightId` | `uint16` | `65535` (`0xFFFF`) | `Int` | `in 0..0xFFFF` | Values `>= 32768` stay positive instead of wrapping to negative `Short` |
| `STATUS.sample_rate_hz`, `FlightSummary.sampleRateHz`, `SavedFlightMeta.sampleRateHz`, `PartialTransferState.sampleRateHz` | `uint16` | `65535` (`0xFFFF`) | `Int` | `in 0..0xFFFF` | Values `>= 32768` stay positive |
| `STATUS.static_ms` | `uint16` | `65535` (`0xFFFF`) | `Int` | `in 0..0xFFFF` | Values `>= 32768` stay positive |
| `STATUS.sample_count` | `uint32` | `4294967295L` (`0xFFFFFFFFL`) | `Long` | `in 0L..0xFFFFFFFFL` | Values `>= 2^31` stay positive; `payloadBytes = sampleCount * 32L` uses `Long` |
| `DATA.first_idx` | `uint32` | `4294967295L` (`0xFFFFFFFFL`) | `Long` | `in 0L..0xFFFFFFFFL` | Values `>= 2^31` stay positive |
| `TelemetrySample.timestamp_ms` | `uint32` | `4294967295L` (`0xFFFFFFFFL`) | `Long` | `in 0L..0xFFFFFFFFL` | Uptime > 24.85 days (`2^31 ms`) does not wrap negative |
| `TelemetrySample.speed_cms` | `uint16` | `65535` (`655.35 m/s`) | `Double` | `speedMps >= 0.0` (decoded via `(short and 0xFFFF) / 100.0`) | Speed `> 327.67 m/s` cannot become negative |
| `TelemetrySample.flags`, `SampleFlags.raw`, `TelemetrySample.reserved` | `uint16` | `65535` (`0xFFFF`) | `Int` | `in 0..0xFFFF` | Bit 15 (`0x8000`) stays positive |
| `StartTransfer.startIdx` | `uint32` | `4294967295L` (`0xFFFFFFFFL`) | `Long` | `in 0L..0xFFFFFFFFL` | High start indices cannot wrap negative |

Signed `int16` wire fields (`roll_cdeg`, `pitch_cdeg`, `yaw_cdeg`, `a_lin_*_cms2`, `vel_*_cms`, `mag_spin_dps`, `gyro_spin_dps`) represent signed physical quantities (`-32768..32767`) and convert directly to `Double` without unsigned masking.

---

## 3. Logic Chain

1. From Observation 2, GATT UUIDs (`7c8a0000`–`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`), `CCCD_UUID` (`00002902-...`), `TARGET_MTU = 247`, and `CONTROL` opcodes (`0x01`–`0x05`) are fixed protocol constants, so centralizing them in `BleUuids` ensures M2 (`BinaryCodec`), M3 (`AndroidBleGattClient`), M4, and tests reference one single source of truth.
2. From Observation 3, `DiscState` must distinguish codes `0..4` and map any unexpected byte/int to `UNKNOWN(-1)`, exposing `isStaticControlAllowed = (this == IDLE || this == TRANSFER_READY)` so both M3 transfer logic and M4 UI button enabling enforce the exact static-only rule.
3. From Observation 4 and Section 2, all unsigned wire fields (`uint8`, `uint16`, `uint32`) must widen to `Int`/`Long` with explicit `init` range checks. Additionally, `TelemetrySample` preserves `flags: Int` (`0..0xFFFF`) and `reserved: Int` (`0..0xFFFF`) per `PROJECT.md:128` while exposing `sampleFlags: SampleFlags`, `isZuptActive`, and `isMagHandoverActive` backed by the `SampleFlags` data class (`BIT_ZUPT = 0x0001`, `BIT_MAG_HANDOVER = 0x0002`).
4. From Observation 4, `DiscStatus.estimatedDurationSec` must guard `sampleRateHz == 0` -> `0.0`, and `TransferProgress.throughputKbPerSec` uses `bytesPerSecond / 1000.0` to match the spec's `39,680 B -> 39.7 KB` convention (`ANDROID_BLE_APP_SPEC.md:32`).
5. From Observation 5, `Contracts.kt` defines `BleTransport`, `FlightRepository`, and `CsvExportPort` (with `CsvExportResult`) using only Kotlin stdlib and `kotlinx.coroutines.flow` types, enabling deterministic JVM fakes in M1/M2/M3/M4/E2E tests.

---

## 4. Exact Kotlin File Specifications

All source files belong under:
`/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/`

### 4.1 `BleUuids.kt`

```kotlin
package com.smartfrisbee.telemetry.model

import java.util.UUID

object BleUuids {
    val SERVICE_UUID: UUID = UUID.fromString("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val STATUS_CHAR_UUID: UUID = UUID.fromString("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val DATA_CHAR_UUID: UUID = UUID.fromString("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val CONTROL_CHAR_UUID: UUID = UUID.fromString("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val TARGET_MTU: Int = 247
    const val ATT_HEADER_OVERHEAD_BYTES: Int = 3

    const val STATUS_PAYLOAD_BYTES: Int = 12
    const val DATA_HEADER_BYTES: Int = 6
    const val TELEMETRY_SAMPLE_BYTES: Int = 32
    const val MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU: Int = 7

    const val OPCODE_START_TRANSFER: Byte = 0x01
    const val OPCODE_ACK_FLIGHT: Byte = 0x02
    const val OPCODE_PAUSE_TRANSFER: Byte = 0x03
    const val OPCODE_CALIBRATE: Byte = 0x04
    const val OPCODE_ZERO_YAW_VEL: Byte = 0x05
}
```

### 4.2 `DiscState.kt`

```kotlin
package com.smartfrisbee.telemetry.model

enum class DiscState(val code: Int) {
    IDLE(0),
    IN_FLIGHT(1),
    STATIC_WAIT(2),
    TRANSFER_READY(3),
    TRANSFERRING(4),
    UNKNOWN(-1);

    val isStaticControlAllowed: Boolean
        get() = this == IDLE || this == TRANSFER_READY

    companion object {
        fun fromCode(code: Int): DiscState =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
```

### 4.3 `TelemetryModels.kt`

```kotlin
package com.smartfrisbee.telemetry.model

data class StatusFlags(
    val psramFull: Boolean = false,
    val magOk: Boolean = false,
    val calibrated: Boolean = false,
    val raw: Int = (if (psramFull) BIT_PSRAM_FULL else 0) or
        (if (magOk) BIT_MAG_OK else 0) or
        (if (calibrated) BIT_CALIBRATED else 0),
) {
    init {
        require(raw in 0..0xFF) {
            "StatusFlags.raw must be uint8 (0..255), got $raw"
        }
    }

    companion object {
        const val BIT_PSRAM_FULL: Int = 0x01
        const val BIT_MAG_OK: Int = 0x02
        const val BIT_CALIBRATED: Int = 0x04

        fun fromRaw(rawByte: Int): StatusFlags {
            val masked = rawByte and 0xFF
            return StatusFlags(
                psramFull = (masked and BIT_PSRAM_FULL) != 0,
                magOk = (masked and BIT_MAG_OK) != 0,
                calibrated = (masked and BIT_CALIBRATED) != 0,
                raw = masked,
            )
        }

        fun fromRaw(rawByte: Byte): StatusFlags = fromRaw(rawByte.toInt() and 0xFF)
    }
}

data class DiscStatus(
    val state: DiscState,
    val flags: StatusFlags,
    val flightId: Int,
    val sampleCount: Long,
    val sampleRateHz: Int,
    val staticMs: Int,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "DiscStatus.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount in 0L..0xFFFFFFFFL) {
            "DiscStatus.sampleCount must be uint32 (0..4294967295), got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "DiscStatus.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(staticMs in 0..0xFFFF) {
            "DiscStatus.staticMs must be uint16 (0..65535), got $staticMs"
        }
    }

    val payloadBytes: Long
        get() = sampleCount * BleUuids.TELEMETRY_SAMPLE_BYTES.toLong()

    val estimatedDurationSec: Double
        get() = if (sampleRateHz > 0) sampleCount.toDouble() / sampleRateHz.toDouble() else 0.0
}

data class SampleFlags(
    val zuptActive: Boolean = false,
    val magHandoverActive: Boolean = false,
    val raw: Int = (if (zuptActive) BIT_ZUPT else 0) or
        (if (magHandoverActive) BIT_MAG_HANDOVER else 0),
) {
    init {
        require(raw in 0..0xFFFF) {
            "SampleFlags.raw must be uint16 (0..65535), got $raw"
        }
    }

    companion object {
        const val BIT_ZUPT: Int = 0x0001
        const val BIT_MAG_HANDOVER: Int = 0x0002

        fun fromRaw(rawWord: Int): SampleFlags {
            val masked = rawWord and 0xFFFF
            return SampleFlags(
                zuptActive = (masked and BIT_ZUPT) != 0,
                magHandoverActive = (masked and BIT_MAG_HANDOVER) != 0,
                raw = masked,
            )
        }
    }
}

data class TelemetrySample(
    val timestampMs: Long,
    val rollDeg: Double,
    val pitchDeg: Double,
    val yawDeg: Double,
    val aLinXMps2: Double,
    val aLinYMps2: Double,
    val aLinZMps2: Double,
    val velXMps: Double,
    val velYMps: Double,
    val velZMps: Double,
    val speedMps: Double,
    val magSpinDps: Double,
    val magSpinRpm: Double = magSpinDps / 6.0,
    val magSpinHz: Double = magSpinDps / 360.0,
    val gyroSpinDps: Double,
    val flags: Int = 0,
    val reserved: Int = 0,
) {
    init {
        require(timestampMs in 0L..0xFFFFFFFFL) {
            "TelemetrySample.timestampMs must be uint32 (0..4294967295), got $timestampMs"
        }
        require(speedMps >= 0.0) {
            "TelemetrySample.speedMps decoded from uint16 must be >= 0.0, got $speedMps"
        }
        require(flags in 0..0xFFFF) {
            "TelemetrySample.flags must be uint16 (0..65535), got $flags"
        }
        require(reserved in 0..0xFFFF) {
            "TelemetrySample.reserved must be uint16 (0..65535), got $reserved"
        }
    }

    val sampleFlags: SampleFlags
        get() = SampleFlags.fromRaw(flags)

    val isZuptActive: Boolean
        get() = (flags and SampleFlags.BIT_ZUPT) != 0

    val isMagHandoverActive: Boolean
        get() = (flags and SampleFlags.BIT_MAG_HANDOVER) != 0
}

data class TelemetryChunk(
    val flightId: Int,
    val firstIdx: Long,
    val samples: List<TelemetrySample>,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "TelemetryChunk.flightId must be uint16 (0..65535), got $flightId"
        }
        require(firstIdx in 0L..0xFFFFFFFFL) {
            "TelemetryChunk.firstIdx must be uint32 (0..4294967295), got $firstIdx"
        }
    }
}

data class FlightSummary(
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
    init {
        require(flightId in 0..0xFFFF) {
            "FlightSummary.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "FlightSummary.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "FlightSummary.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
    }
}

data class SavedFlightMeta(
    val id: String,
    val flightId: Int,
    val savedAtEpochMs: Long,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val durationSec: Double,
    val summary: FlightSummary,
) {
    init {
        require(id.isNotBlank()) { "SavedFlightMeta.id must not be blank" }
        require(flightId in 0..0xFFFF) {
            "SavedFlightMeta.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "SavedFlightMeta.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "SavedFlightMeta.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
    }
}

data class SavedFlight(
    val meta: SavedFlightMeta,
    val samples: List<TelemetrySample>,
)

data class PartialTransferState(
    val flightId: Int,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val samples: List<TelemetrySample?>,
    val receivedMask: List<Boolean>,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "PartialTransferState.flightId must be uint16 (0..65535), got $flightId"
        }
        require(sampleCount >= 0) {
            "PartialTransferState.sampleCount must be >= 0, got $sampleCount"
        }
        require(sampleRateHz in 0..0xFFFF) {
            "PartialTransferState.sampleRateHz must be uint16 (0..65535), got $sampleRateHz"
        }
        require(samples.size == sampleCount) {
            "PartialTransferState.samples.size (${samples.size}) must equal sampleCount ($sampleCount)"
        }
        require(receivedMask.size == sampleCount) {
            "PartialTransferState.receivedMask.size (${receivedMask.size}) must equal sampleCount ($sampleCount)"
        }
    }

    val receivedCount: Int
        get() = receivedMask.count { it }

    val nextMissingIdx: Int
        get() {
            val firstFalse = receivedMask.indexOfFirst { !it }
            return if (firstFalse >= 0) firstFalse else sampleCount
        }

    val isComplete: Boolean
        get() = sampleCount > 0 &&
            receivedMask.all { it } &&
            samples.all { it != null }
}

sealed class BleConnectionState {
    abstract val label: String
    val isConnected: Boolean
        get() = this is Connected

    data object Disconnected : BleConnectionState() {
        override val label: String = "Disconnected"
    }

    data object Scanning : BleConnectionState() {
        override val label: String = "Scanning"
    }

    data class Connecting(
        val deviceName: String? = null,
        val address: String? = null,
    ) : BleConnectionState() {
        override val label: String = "Connecting"
    }

    data class Connected(
        val deviceName: String? = null,
        val address: String = "",
    ) : BleConnectionState() {
        override val label: String = "Connected"
    }
}

data class DiscoveredBleDevice(
    val name: String?,
    val address: String,
    val rssi: Int,
)

data class TransferProgress(
    val flightId: Int,
    val receivedSamples: Int,
    val totalSamples: Int,
    val elapsedMs: Long,
    val bytesPerSecond: Double,
) {
    init {
        require(flightId in 0..0xFFFF) {
            "TransferProgress.flightId must be uint16 (0..65535), got $flightId"
        }
        require(receivedSamples >= 0) {
            "TransferProgress.receivedSamples must be >= 0, got $receivedSamples"
        }
        require(totalSamples >= 0) {
            "TransferProgress.totalSamples must be >= 0, got $totalSamples"
        }
        require(elapsedMs >= 0L) {
            "TransferProgress.elapsedMs must be >= 0, got $elapsedMs"
        }
    }

    val fraction: Float
        get() = if (totalSamples > 0) {
            (receivedSamples.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val throughputKbPerSec: Double
        get() = bytesPerSecond / 1000.0
}
```

### 4.4 `ControlCommand.kt`

```kotlin
package com.smartfrisbee.telemetry.model

sealed class ControlCommand {
    abstract val opcode: Byte
    abstract val payloadSizeBytes: Int

    data class StartTransfer(val startIdx: Long) : ControlCommand() {
        init {
            require(startIdx in 0L..0xFFFFFFFFL) {
                "StartTransfer.startIdx must be uint32 (0..4294967295), got $startIdx"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_START_TRANSFER
        override val payloadSizeBytes: Int = 5
    }

    data class AckFlight(val flightId: Int) : ControlCommand() {
        init {
            require(flightId in 0..0xFFFF) {
                "AckFlight.flightId must be uint16 (0..65535), got $flightId"
            }
        }

        override val opcode: Byte = BleUuids.OPCODE_ACK_FLIGHT
        override val payloadSizeBytes: Int = 3
    }

    data object PauseTransfer : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_PAUSE_TRANSFER
        override val payloadSizeBytes: Int = 1
    }

    data object Calibrate : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_CALIBRATE
        override val payloadSizeBytes: Int = 1
    }

    data object ZeroYawVel : ControlCommand() {
        override val opcode: Byte = BleUuids.OPCODE_ZERO_YAW_VEL
        override val payloadSizeBytes: Int = 1
    }
}
```

### 4.5 `Contracts.kt`

Pure-Kotlin interfaces (only `kotlinx.coroutines.flow.*` + `model.*` — zero `android.*` imports):

```kotlin
package com.smartfrisbee.telemetry.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface BleTransport {
    val connectionState: StateFlow<BleConnectionState>
    val discoveredDevices: StateFlow<List<DiscoveredBleDevice>>
    val mtu: StateFlow<Int>
    val rssi: StateFlow<Int?>
    val statusPackets: Flow<ByteArray>
    val dataPackets: Flow<ByteArray>

    fun startScan()
    fun stopScan()
    fun connect(address: String, autoConnect: Boolean = true)
    fun disconnect()
    fun setAutoReconnect(enabled: Boolean)

    suspend fun readStatus(): Result<ByteArray>
    suspend fun writeControl(payload: ByteArray): Result<Unit>
}

interface FlightRepository {
    val flights: StateFlow<List<SavedFlightMeta>>

    suspend fun saveFlight(
        flightId: Int,
        sampleRateHz: Int,
        samples: List<TelemetrySample>,
    ): Result<SavedFlightMeta>

    suspend fun loadFlight(id: String): Result<SavedFlight>
    suspend fun deleteFlight(id: String): Result<Unit>

    suspend fun savePartialBuffer(
        flightId: Int,
        sampleCount: Int,
        sampleRateHz: Int,
        samples: Array<TelemetrySample?>,
        receivedMask: BooleanArray,
    )

    suspend fun loadPartialBuffer(): PartialTransferState?
    suspend fun clearPartialBuffer()
}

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

### 4.6 M1 Unit Test Specification: `ModelContractsTest.kt`

Target path:
`/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt`

Test cases to include (JUnit 4 `junit:junit:4.13.2` + `kotlinx-coroutines-test:1.11.0`):

1. **`bleUuidsAndOpcodesMatchSpec`**:
   - Verify exact lowercase string representation of `SERVICE_UUID`, `STATUS_CHAR_UUID`, `DATA_CHAR_UUID`, `CONTROL_CHAR_UUID`, `CCCD_UUID`.
   - Verify `TARGET_MTU == 247` and `DATA_HEADER_BYTES + MAX_SAMPLES_PER_CHUNK_AT_TARGET_MTU * TELEMETRY_SAMPLE_BYTES == 230 <= TARGET_MTU - ATT_HEADER_OVERHEAD_BYTES (244)`.
   - Verify `OPCODE_START_TRANSFER == 0x01.toByte()` .. `OPCODE_ZERO_YAW_VEL == 0x05.toByte()`.
2. **`discStateMappingAndStaticControlGating`**:
   - Verify `DiscState.fromCode(0..4)` returns `IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`.
   - Verify `fromCode(-1)`, `fromCode(5)`, `fromCode(255)` return `UNKNOWN`.
   - Verify `isStaticControlAllowed` is `true` ONLY for `IDLE` and `TRANSFER_READY`, and `false` for `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFERRING`, `UNKNOWN`.
3. **`statusFlagsBitmaskAndUnsignedByteHandling`**:
   - Verify `StatusFlags.fromRaw(0x00)` (all false), `0x01` (`psramFull`), `0x02` (`magOk`), `0x04` (`calibrated`), `0x07` (all true).
   - Verify `StatusFlags.fromRaw((-1).toByte())` (`0xFF`) sets all 3 flags and preserves `raw == 255` (no negative sign extension).
   - Verify `StatusFlags(..., raw = -1)` and `StatusFlags(..., raw = 256)` throw `IllegalArgumentException`.
4. **`sampleFlagsBitmaskAndUnsignedWordHandling`**:
   - Verify `SampleFlags.fromRaw(0x0000)`, `0x0001` (`zuptActive`), `0x0002` (`magHandoverActive`), `0x8003` (`raw == 32771`, both true, no `Short` sign overflow).
   - Verify `SampleFlags(..., raw = -1)` and `SampleFlags(..., raw = 65536)` throw `IllegalArgumentException`.
5. **`discStatusUnsignedBoundsAndZeroRateGuard`**:
   - Verify `DiscStatus` accepts max unsigned values `flightId = 65535`, `sampleCount = 0xFFFFFFFFL`, `sampleRateHz = 65535`, `staticMs = 65535`, and `payloadBytes == 0xFFFFFFFFL * 32L`.
   - Verify `estimatedDurationSec == 0.0` when `sampleRateHz == 0`, and `12.4` for `1240` samples `@ 100 Hz`.
   - Verify out-of-range values (`flightId = 65536`, `sampleCount = -1L`, `sampleCount = 0x1_0000_0000L`, `staticMs = -1`) throw `IllegalArgumentException`.
6. **`telemetrySampleDerivedSpinAndUnsignedBounds`**:
   - Verify default `magSpinRpm == -1320.0` and `magSpinHz == -22.0` when `magSpinDps == -7920.0` (preserves sign per `ANDROID_BLE_APP_SPEC.md:132`).
   - Verify `timestampMs = 0xFFFFFFFFL`, `flags = 0xFFFF`, `reserved = 0xFFFF` are accepted, and `isZuptActive`/`isMagHandoverActive`/`sampleFlags` reflect bit 0 and bit 1.
   - Verify negative `speedMps`, negative `timestampMs`, or `flags > 0xFFFF` throw `IllegalArgumentException`.
7. **`telemetryChunkAndPartialTransferHelpers`**:
   - Verify `TelemetryChunk` accepts `flightId = 65535`, `firstIdx = 0xFFFFFFFFL`.
   - Verify `PartialTransferState` calculates `receivedCount`, `nextMissingIdx` (first gap index, or `sampleCount` when complete), and `isComplete`, and rejects mismatched mask/sample list sizes.
8. **`transferProgressAndConnectionState`**:
   - Verify `TransferProgress.fraction` clamps to `[0f, 1f]`, returns `0f` when `totalSamples == 0`, and `throughputKbPerSec == bytesPerSecond / 1000.0`.
   - Verify `BleConnectionState` labels (`"Disconnected"`, `"Scanning"`, `"Connecting"`, `"Connected"`) and `isConnected`.
9. **`controlCommandOpcodesAndUnsignedPayloads`**:
   - Verify `StartTransfer(0L)` and `StartTransfer(0xFFFFFFFFL)` have `opcode == 0x01.toByte()`, `payloadSizeBytes == 5`, and reject `-1L` / `0x1_0000_0000L`.
   - Verify `AckFlight(0)` and `AckFlight(65535)` have `opcode == 0x02.toByte()`, `payloadSizeBytes == 3`, and reject `-1` / `65536`.
   - Verify `PauseTransfer` (`0x03`, `1`), `Calibrate` (`0x04`, `1`), `ZeroYawVel` (`0x05`, `1`).
10. **`contractsCanBeFakedOnPureJvm`**:
    - Instantiate minimal in-memory fake implementations of `BleTransport`, `FlightRepository`, and `CsvExportPort` inside the JVM test (`runTest`) to prove the interfaces compile and execute with zero Android framework classes.

---

## 5. Caveats

1. **`PartialTransferState` vs `FlightRepository.savePartialBuffer` signature:** `PROJECT.md:158` specifies `savePartialBuffer(..., samples: Array<TelemetrySample?>, receivedMask: BooleanArray)` while `PartialTransferState` in this blueprint uses immutable `List<TelemetrySample?>` and `List<Boolean>` so Kotlin `data class` `equals`/`hashCode` behave predictably. M2 (`FileFlightRepository`) and M3 (`TelemetryTransferManager`) convert via `.toList()` / `.toTypedArray()` and `.toBooleanArray()`.
2. **`CsvExportPort` addition:** Included alongside `BleTransport` and `FlightRepository` in `Contracts.kt` to match `PROJECT.md:43` (`# Interfaces: BleTransport, FlightRepository, CsvExportPort`).
3. **No build executed yet:** Per read-only exploration constraints, no app files were created and `./gradlew testDebugUnitTest` has not been run yet.

---

## 6. Conclusion

The `com.smartfrisbee.telemetry.model` specification and `ModelContractsTest.kt` blueprint are complete, self-contained, aligned with `ANDROID_BLE_APP_SPEC.md`, `ORIGINAL_REQUEST.md`, and `PROJECT.md`, strictly free of Android framework dependencies, and guarded against JVM signed integer wraparound for all `uint8`, `uint16`, and `uint32` fields. Ready for M1 implementation worker execution.

---

## 7. Verification Method

Once the M1 worker writes the files in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
1. Inspect `app/src/main/java/com/smartfrisbee/telemetry/model/*.kt` to confirm zero `android.*` imports and exact match to the schemas in Section 4.
2. Run from `Android App/test_app_ver1`:
   ```bash
   ./gradlew assembleDebug testDebugUnitTest --tests "com.smartfrisbee.telemetry.model.ModelContractsTest"
   ```
   Expected: exit code `0`, all 10 unit test methods in `ModelContractsTest` pass.
3. Verify `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` remains unmodified (`git status` / checksum unchanged).
4. **Invalidation conditions:** Any change to `PROJECT.md` interface signatures (e.g., `FlightRepository` method arguments or `TelemetrySample` constructor order) requires updating the corresponding data class or interface in Section 4 before M2/M3/M4 proceed.
