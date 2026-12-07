# Project: Smart Frisbee Android BLE Companion App (`test_app_ver1`)

## Overview
Proof-of-concept Android BLE companion app in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` strictly matching `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` and `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`.
`/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` MUST remain completely untouched.

## Toolchain & Technology Decisions (Resolved Open Choices)
- **JDK**: Temurin JDK 21 installed in user space (`~/Android/jdks/jdk-21`), configured via `org.gradle.java.home` in `gradle.properties` (avoids Java 25 / Gradle 8 incompatibility).
- **Android SDK**: User-space SDK in `~/Android/Sdk` (`cmdline-tools;latest`, `platform-tools`, `platforms;android-36`, `build-tools;36.0.0`), referenced in `local.properties` (`sdk.dir`).
- **Build System**: Gradle Wrapper `8.14.3`, AGP `8.13.2`, Kotlin `2.3.21` (`org.jetbrains.kotlin.android`, `org.jetbrains.kotlin.plugin.compose`), `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`.
- **UI & Charting**: Jetpack Compose (`androidx.compose:compose-bom:2026.06.01`, Material 3, `navigation-compose:2.9.8`, `lifecycle-viewmodel-compose:2.10.0`, `lifecycle-runtime-compose:2.10.0`, `activity-compose:1.13.0`, `core-ktx:1.18.0`) + **Custom Jetpack Compose `Canvas`** interactive time-series charts (pinch/zoom/pan/scrubbing, dual-series & mag-handover shading, zero JitPack risk).
- **BLE Stack**: Custom serialized `BluetoothGatt` command queue/actor implementing a pure-Kotlin `BleTransport` interface so all protocol, GATT queueing, and state machine logic is 100% unit-testable on the JVM.
- **Persistence**: Raw binary sample files (`flight_<id>_<timestamp>.bin` of 32-byte `TelemetrySample` records + partial resume cache) paired with JSON metadata index (`kotlinx-serialization-json:1.11.0`). Zero KSP/Room annotation overhead, fast atomic write before `ACK_FLIGHT`, and deterministic JVM testing.
- **CSV Export**: Android `MediaStore.Downloads` / app-external `Downloads` fallback + Android Share Sheet (`Intent.ACTION_SEND` via `FileProvider`), using `Locale.US` and exact 15-column header from `python_telemetry_logger.py`.
- **`STATIC_WAIT` Threshold**: Default `4000 ms` (`4.0 s`, within spec's `3–5 s`), configurable in settings/state, progress clamped to `[0f, 1f]`.

## Architecture & Code Layout
Target root: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`
Package root: `com.smartfrisbee.telemetry`

```
test_app_ver1/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── local.properties
├── gradlew / gradlew.bat
├── gradle/wrapper/
└── app/
    ├── build.gradle.kts
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/
        │   │   ├── values/strings.xml, themes.xml
        │   │   └── xml/file_paths.xml (FileProvider paths for CSV export)
        │   └── java/com/smartfrisbee/telemetry/
        │       ├── model/                  # M1: Immutable domain models, enums, UUIDs, interfaces
        │       │   ├── BleUuids.kt
        │       │   ├── DiscState.kt
        │       │   ├── TelemetryModels.kt
        │       │   ├── ControlCommand.kt
        │       │   └── Contracts.kt        # Interfaces: BleTransport, FlightRepository, CsvExportPort
        │       ├── protocol/               # M2: Little-endian binary codec & math
        │       │   ├── BinaryCodec.kt
        │       │   └── FlightSummaryCalculator.kt
        │       ├── csv/                    # M2: 15-col CSV serializer & Android Downloads/Share exporter
        │       │   ├── CsvFormatter.kt
        │       │   └── AndroidCsvExporter.kt
        │       ├── storage/                # M2: Local binary + JSON flight & partial-buffer persistence
        │       │   └── FileFlightRepository.kt
        │       ├── ble/                    # M3: Serialized GATT queue, permissions, Android BluetoothGatt client
        │       │   ├── GattOperationQueue.kt
        │       │   ├── BlePermissionHelper.kt
        │       │   └── AndroidBleGattClient.kt
        │       ├── transfer/               # M3: Static-gated sync, resume, ACK_FLIGHT state machine
        │       │   └── TelemetryTransferManager.kt
        │       ├── ui/                     # M4: ViewModels, NavHost, Screen 1, Screen 2, Charts, Flights, Export
        │       │   ├── MainViewModel.kt
        │       │   ├── AppNavigation.kt
        │       │   ├── theme/Theme.kt
        │       │   ├── components/TelemetryCharts.kt
        │       │   ├── screens/HomeScreen.kt
        │       │   ├── screens/FlightDetailScreen.kt
        │       │   ├── screens/FlightsScreen.kt
        │       │   └── screens/ExportScreen.kt
        │       └── MainActivity.kt         # M1 stub -> M4 full Compose entry point
        └── test/java/com/smartfrisbee/telemetry/
            ├── protocol/                   # M2 unit tests
            ├── csv/                        # M2 unit tests
            ├── storage/                    # M2 unit tests
            ├── ble/                        # M3 unit tests
            ├── transfer/                   # M3 unit tests
            ├── ui/                         # M4 ViewModel & formatting tests
            └── e2e/                        # E2E Testing Track (opaque-box requirement tests)
```

## Feature Inventory
Every feature from Survey (`survey_1` & `survey_2`) assigned to a milestone:

| # | Feature | Description | Milestone | Source |
|---|---------|-------------|-----------|--------|
| F1 | Toolchain & Gradle Android Project | User-space JDK 21 + Android SDK + Gradle 8.14.3 / AGP 8.13.2 skeleton in `test_app_ver1`, `assembleDebug` & `testDebugUnitTest` passing | M1 | survey_3 |
| F2 | AndroidManifest BLE Permissions & FileProvider | `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, legacy `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION` (`maxSdkVersion=30`), `bluetooth_le` feature, `FileProvider` | M1 | survey_1 #20 |
| F3 | Core Domain Models & Interface Contracts | `BleUuids`, `DiscState`, `StatusFlags`, `SampleFlags`, `DiscStatus`, `TelemetrySample`, `TelemetryChunk`, `ControlCommand`, `BleTransport`, `FlightRepository` | M1 | survey_1 #1–14 |
| F4 | `STATUS` 12-Byte Little-Endian Decoder | Parse `state`, `flags` (`psram_full`, `mag_ok`, `calibrated`), `flight_id` (`u16`), `sample_count` (`u32`), `sample_rate_hz` (`u16`), `static_ms` (`u16`) with unsigned masking | M2 | survey_1 #6 |
| F5 | `DATA` Notification Chunk Decoder & Unit Scaling | Parse 6-byte header (`flight_id`, `first_idx`) + dynamic `N=(len-6)/32` x 32B `TelemetrySample` (`cdeg/100`, `cms2/100`, `cms/100`, `speed_cms/100`, `mag_spin_dps*1`, `rpm=dps/6`, `hz=dps/360`, `gyro_spin_dps*1`, `flags` ZUPT & mag handover) | M2 | survey_1 #7, #8 |
| F6 | `CONTROL` Command Encoder (`0x01`–`0x05`) | Encode LE `START_TRANSFER(u32)` (5B), `ACK_FLIGHT(u16)` (3B), `PAUSE_TRANSFER` (1B), `CALIBRATE` (1B), `ZERO_YAW_VEL` (1B) | M2 | survey_1 #9 |
| F7 | Flight Summary Calculator | Compute `Peak Speed` (`m/s` & `km/h`), `Peak Spin` (`max(\|mag_spin_rpm\|)` & `deg/s`), `Max Roll/Pitch`, duration (guarded for `sample_rate_hz == 0`) | M2 | survey_1 #16 |
| F8 | 15-Column CSV Formatter & Exporter | Exact 15-col header (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`), `Locale.US`, `Downloads` + Share Sheet | M2 | survey_1 #19, survey_2 #9 |
| F9 | Local Flight & Partial-Buffer Persistence | Save/load/delete committed flights (`flight_id`, timestamp, samples) and preserve partial transfer state safely before `ACK_FLIGHT` | M2 | survey_1 #18, #13 |
| F10 | Serialized GATT Operation Queue | Single in-flight async GATT operation queue (`requestMtu`, `discoverServices`, `writeDescriptor`, `readCharacteristic`, `writeCharacteristic`) with timeout/disconnect cancellation | M3 | survey_1 #4 |
| F11 | Android BLE GATT Client & Auto-Reconnect | ScanFilter on `7c8a0000-...`, `autoConnect`/Auto-Reconnect toggle, `requestMtu(247)`, `discoverServices()`, sequential CCCD `0x2902` (`STATUS` then `DATA`), initial `STATUS` read, live RSSI polling, runtime permission check | M3 | survey_1 #1, #2, #3, #5 |
| F12 | Disc State Tracking (`0`–`4`) & Telemetry Metrics | Live `IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING` tracking + transfer rate (`KB/s`), elapsed time, received count | M3 | survey_1 #10 |
| F13 | Static-Gated Auto-Sync & Manual Sync | Trigger `START_TRANSFER` ONLY on `TRANSFER_READY && sample_count > 0` (auto when Auto-Sync ON, or manual `[ Sync Flight Now ]`) | M3 | survey_1 #11 |
| F14 | Interruption & `next_missing_idx` Resume | Preserve partial buffer on BLE disconnect or `IN_FLIGHT` interruption; resume via `START_TRANSFER(next_missing_idx)` on matching `flight_id`; discard on new `flight_id`; idempotent duplicate/OOB handling | M3 | survey_1 #12 |
| F15 | Verified Commit & `ACK_FLIGHT` Gating | Send `ACK_FLIGHT(flight_id)` ONLY after `0 .. sample_count - 1` all received AND local `saveFlight` succeeds | M3 | survey_1 #13 |
| F16 | Static-Only Control Gating | Enable `Calibrate IMU` (`0x04`) and `Zero Yaw / Vel` (`0x05`) ONLY when connected and `state in {IDLE, TRANSFER_READY}` | M3 | survey_1 #14 |
| F17 | Screen 1: Home / Connection & Disc Status UI | Top bar (`Smart Frisbee Telemetry`, `[BLE: ●]` pill + Auto-Reconnect), Device/MTU/Mag/Cal/PSRAM banner, Disc State badge, countdown/progress bar, flight metadata, `[ Sync Flight Now ]` + `(Auto-Sync)`, static-only controls, runtime BLE permission prompt | M4 | survey_1 #15, #20 |
| F18 | Screen 2: Flight Summary & 4 Tabbed Plots | `< Flights`, `Flight #XX (duration)`, `[CSV]`, Summary cards (`Peak Speed`, `Peak Spin`, `Max Roll/Pitch`), 4 interactive Canvas plots (`Orientation`, `Speed`, `Spin` w/ handover highlight, `Accel`) | M4 | survey_1 #16, #17 |
| F19 | `Flights` History Tab & Navigation | Bottom nav `[ Home ] [ Flights ] [ Export ]`, saved flights list, delete/select -> Screen 2, auto-navigate or open newly completed flight | M4 | survey_1 #18 |
| F20 | `Export` Tab & End-to-End Verification | `Export` tab (select flight(s), export to `Downloads` or Share Sheet), plus full E2E Tier 1–4 & Tier 5 coverage verification | M4, M5 | survey_1 #19, E2E |

## Milestones
| # | Name | Scope | Dependencies | Status |
|---|------|-------|--------------|--------|
| M1 | Toolchain Bootstrap & Project Skeleton | User-space JDK 21 + Android SDK, Gradle project in `test_app_ver1`, `AndroidManifest.xml`, `model/` domain & interface contracts | none | DONE (`app-debug.apk`, 10/10 tests, CLEAN audit) |
| M2 | Binary Protocol, CSV Exporter & Persistence | `protocol/`, `csv/`, `storage/` + comprehensive JVM unit tests | M1 | DONE (41/41 tests, CLEAN audit) |
| M3 | Serialized BLE GATT Client & State Machine | `ble/`, `transfer/` + comprehensive JVM unit tests | M1 | DONE (63/63 tests, CLEAN audit) |
| M4 | Companion App UI, Charts & Navigation | `ui/`, `MainActivity.kt`, `MainViewModel.kt`, ViewModel tests, full `assembleDebug` + `testDebugUnitTest` | M1, M2, M3 | DONE (`app-debug.apk`, 90/90 tests, 0 lint errors, Iter 2 CLEAN audit) |
| M5 | Final Milestone (E2E Tiers 1–4 + Tier 5 Hardening) | Pass 100% E2E test suite (`TEST_READY.md`) + Tier 5 Challenger adversarial hardening | M4, E2E Track | DONE (`app-debug.apk`, 357/357 passing `--rerun-tasks` across 17 suites: 90 unit + 236 E2E Tiers 1–4 + 31 Tier 5, 0 lint errors, CLEAN audit, NO_REMAINING_GAPS) |
| E2E | E2E Testing Track | Independent opaque-box E2E test infra + Tiers 1–4 tests (`app/src/test/java/com/smartfrisbee/telemetry/e2e/`) + `TEST_READY.md` | M1 (for compile/run; infra design starts immediately) | DONE (`236` E2E tests, CLEAN re-audit, `TEST_READY.md` published) |

## Interface Contracts

### `model/BleUuids.kt`
- `SERVICE_UUID = UUID.fromString("7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f")`
- `STATUS_CHAR_UUID = UUID.fromString("7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f")`
- `DATA_CHAR_UUID = UUID.fromString("7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f")`
- `CONTROL_CHAR_UUID = UUID.fromString("7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f")`
- `CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")`
- `TARGET_MTU = 247`

### `model/DiscState.kt` & `model/TelemetryModels.kt`
- `enum class DiscState(val code: Int)` -> `IDLE(0)`, `IN_FLIGHT(1)`, `STATIC_WAIT(2)`, `TRANSFER_READY(3)`, `TRANSFERRING(4)`, `UNKNOWN(-1)`
- `data class StatusFlags(val psramFull: Boolean, val magOk: Boolean, val calibrated: Boolean, val raw: Int)`
- `data class DiscStatus(val state: DiscState, val flags: StatusFlags, val flightId: Int, val sampleCount: Long, val sampleRateHz: Int, val staticMs: Int)`
- `data class TelemetrySample(val timestampMs: Long, val rollDeg: Double, val pitchDeg: Double, val yawDeg: Double, val aLinXMps2: Double, val aLinYMps2: Double, val aLinZMps2: Double, val velXMps: Double, val velYMps: Double, val velZMps: Double, val speedMps: Double, val magSpinDps: Double, val magSpinRpm: Double, val magSpinHz: Double, val gyroSpinDps: Double, val flags: Int, val reserved: Int)` (with helper `isZuptActive: Boolean`, `isMagHandoverActive: Boolean`)
- `data class TelemetryChunk(val flightId: Int, val firstIdx: Long, val samples: List<TelemetrySample>)`
- `data class FlightSummary(val flightId: Int, val sampleCount: Int, val sampleRateHz: Int, val durationSec: Double, val peakSpeedMps: Double, val peakSpeedKmh: Double, val peakSpinRpm: Double, val peakSpinDps: Double, val maxAbsRollDeg: Double, val maxAbsPitchDeg: Double)`
- `data class SavedFlightMeta(val id: String, val flightId: Int, val savedAtEpochMs: Long, val sampleCount: Int, val sampleRateHz: Int, val durationSec: Double, val summary: FlightSummary)`
- `data class SavedFlight(val meta: SavedFlightMeta, val samples: List<TelemetrySample>)`

### `model/ControlCommand.kt`
- `sealed class ControlCommand`:
  - `data class StartTransfer(val startIdx: Long) : ControlCommand()` (`0x01` + `u32` LE = 5 bytes)
  - `data class AckFlight(val flightId: Int) : ControlCommand()` (`0x02` + `u16` LE = 3 bytes)
  - `data object PauseTransfer : ControlCommand()` (`0x03` = 1 byte)
  - `data object Calibrate : ControlCommand()` (`0x04` = 1 byte)
  - `data object ZeroYawVel : ControlCommand()` (`0x05` = 1 byte)

### `model/Contracts.kt`
- `BleTransport`:
  - `val connectionState: StateFlow<BleConnectionState>`
  - `val discoveredDevices: StateFlow<List<DiscoveredBleDevice>>`
  - `val mtu: StateFlow<Int>`
  - `val rssi: StateFlow<Int?>`
  - `val statusPackets: Flow<ByteArray>`
  - `val dataPackets: Flow<ByteArray>`
  - `fun startScan()`, `fun stopScan()`, `fun connect(address: String, autoConnect: Boolean)`, `fun disconnect()`, `fun setAutoReconnect(enabled: Boolean)`
  - `suspend fun readStatus(): Result<ByteArray>`
  - `suspend fun writeControl(payload: ByteArray): Result<Unit>`
- `FlightRepository`:
  - `val flights: StateFlow<List<SavedFlightMeta>>`
  - `suspend fun saveFlight(flightId: Int, sampleRateHz: Int, samples: List<TelemetrySample>): Result<SavedFlightMeta>`
  - `suspend fun loadFlight(id: String): Result<SavedFlight>`
  - `suspend fun deleteFlight(id: String): Result<Unit>`
  - `suspend fun savePartialBuffer(flightId: Int, sampleCount: Int, sampleRateHz: Int, samples: Array<TelemetrySample?>, receivedMask: BooleanArray)`
  - `suspend fun loadPartialBuffer(): PartialTransferState?`
  - `suspend fun clearPartialBuffer()`
- `BinaryCodecPort` / `CsvFormatterPort` (in `protocol/` and `csv/`):
  - `BinaryCodec.decodeStatus(bytes: ByteArray): Result<DiscStatus>`
  - `BinaryCodec.decodeDataChunk(bytes: ByteArray): Result<TelemetryChunk>`
  - `BinaryCodec.encodeControl(command: ControlCommand): ByteArray`
  - `CsvFormatter.CSV_HEADER = "millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps"`
  - `CsvFormatter.formatCsv(samples: List<TelemetrySample>): String`

## Write Ownership Matrix (Strict File Boundaries)
- **M1**: `test_app_ver1/` root Gradle files, `gradle/`, `local.properties`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/**`, `app/src/main/java/com/smartfrisbee/telemetry/model/**`, initial `MainActivity.kt`
- **M2**: `app/src/main/java/com/smartfrisbee/telemetry/{protocol,csv,storage}/**`, `app/src/test/java/com/smartfrisbee/telemetry/{protocol,csv,storage}/**`
- **M3**: `app/src/main/java/com/smartfrisbee/telemetry/{ble,transfer}/**`, `app/src/test/java/com/smartfrisbee/telemetry/{ble,transfer}/**`
- **M4**: `app/src/main/java/com/smartfrisbee/telemetry/ui/**`, `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`, `app/src/test/java/com/smartfrisbee/telemetry/ui/**`
- **E2E Track**: `app/src/test/java/com/smartfrisbee/telemetry/e2e/**`, `.agents/teamwork/TEST_INFRA.md`, `.agents/teamwork/TEST_READY.md` (note: also place pointer or `TEST_INFRA.md`/`TEST_READY.md` per Project Pattern — keep project root clean or in `.agents/teamwork/`? Wait: Project Pattern says `TEST_INFRA.md` & `TEST_READY.md` at project root, let's check: E2E workers can place `TEST_INFRA.md` and `TEST_READY.md` in `Android App/test_app_ver1/` or Workspace root `.agents/teamwork/`; let's place `TEST_INFRA.md` & `TEST_READY.md` at `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/TEST_INFRA.md` and `TEST_READY.md` so we keep Workspace root tidy AND inside `.agents/teamwork/`!)
