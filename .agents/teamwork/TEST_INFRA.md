# E2E Test Infra: Smart Frisbee Telemetry (`test_app_ver1`)

## Test Philosophy
- Opaque-box, requirement-driven. Derived strictly from `.agents/teamwork/ORIGINAL_REQUEST.md`, `Android App/ANDROID_BLE_APP_SPEC.md`, and `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`.
- Methodology: Category-Partition (Tier 1) + Boundary Value Analysis & Negative Testing (Tier 2) + Pairwise Combinatorial Testing (Tier 3) + Real-World Workload Scenarios (Tier 4).
- Zero hardcoded or tautological assertions; every scenario drives the real production stack (`BinaryCodec`, `GattOperationQueue`, `TelemetryTransferManager`, `FileFlightRepository`, `CsvFormatter`, `FlightSummaryCalculator`, `BlePermissionHelper`, `MainViewModel`, `HomeFormatters`, `TelemetryChartMath`, `AndroidManifest.xml`).

## Feature Inventory (N = 20)
| # | Feature | Source (requirement) | Tier 1 | Tier 2 | Tier 3 | Tier 4 |
|---|---------|----------------------|:------:|:------:|:------:|:------:|
| F1 | Toolchain & Build / APK Structure | `ORIGINAL_REQUEST` Acceptance Criteria | >=5 | >=5 | ✓ | ✓ |
| F2 | AndroidManifest BLE Permissions & FileProvider | `ANDROID_BLE_APP_SPEC` §2, `ORIGINAL_REQUEST` R1/C6 | >=5 | >=5 | ✓ | ✓ |
| F3 | Core Domain Models & UUID Contracts | `ANDROID_BLE_APP_SPEC` §3, `BleUuids` | >=5 | >=5 | ✓ | ✓ |
| F4 | `STATUS` 12-Byte Little-Endian Decoder | `ANDROID_BLE_APP_SPEC` §4.1 | >=5 | >=5 | ✓ | ✓ |
| F5 | `DATA` Notification Chunk Decoder & Unit Scaling | `ANDROID_BLE_APP_SPEC` §4.2 | >=5 | >=5 | ✓ | ✓ |
| F6 | `CONTROL` Command Encoder (`0x01`–`0x05`) | `ANDROID_BLE_APP_SPEC` §4.3 | >=5 | >=5 | ✓ | ✓ |
| F7 | Flight Summary Calculator | `ANDROID_BLE_APP_SPEC` §6 (Screen 2) | >=5 | >=5 | ✓ | ✓ |
| F8 | 15-Column CSV Formatter & Exporter | `python_telemetry_logger.py:76-81`, `SPEC` §6 | >=5 | >=5 | ✓ | ✓ |
| F9 | Local Flight & Partial-Buffer Persistence | `ANDROID_BLE_APP_SPEC` §5, §6 | >=5 | >=5 | ✓ | ✓ |
| F10 | Serialized GATT Operation Queue | `ANDROID_BLE_APP_SPEC` §3, `ORIGINAL_REQUEST` R1 | >=5 | >=5 | ✓ | ✓ |
| F11 | BLE Discovery, Connection & Auto-Reconnect | `ANDROID_BLE_APP_SPEC` §3, §6 (Screen 1) | >=5 | >=5 | ✓ | ✓ |
| F12 | Disc State Tracking (`0`–`4`) & Telemetry Metrics | `ANDROID_BLE_APP_SPEC` §4.1, §6 | >=5 | >=5 | ✓ | ✓ |
| F13 | Static-Gated Auto-Sync & Manual Sync | `ANDROID_BLE_APP_SPEC` §5, `ORIGINAL_REQUEST` R1 | >=5 | >=5 | ✓ | ✓ |
| F14 | Interruption & `next_missing_idx` Resume | `ANDROID_BLE_APP_SPEC` §5, `ORIGINAL_REQUEST` R1 | >=5 | >=5 | ✓ | ✓ |
| F15 | Verified Commit & `ACK_FLIGHT` Gating | `ANDROID_BLE_APP_SPEC` §5, `ORIGINAL_REQUEST` R1 | >=5 | >=5 | ✓ | ✓ |
| F16 | Static-Only Control Gating (`CALIBRATE` / `ZERO_YAW_VEL`) | `ANDROID_BLE_APP_SPEC` §5, §6 | >=5 | >=5 | ✓ | ✓ |
| F17 | Screen 1 Home Status, Progress & Controls State | `ANDROID_BLE_APP_SPEC` §6 (Screen 1) | >=5 | >=5 | ✓ | ✓ |
| F18 | Screen 2 Flight Summary, Plots & Handover Shading | `ANDROID_BLE_APP_SPEC` §6 (Screen 2) | >=5 | >=5 | ✓ | ✓ |
| F19 | `Flights` History Tab, Delete Isolation & Navigation | `ANDROID_BLE_APP_SPEC` §6 (`Flights`) | >=5 | >=5 | ✓ | ✓ |
| F20 | `Export` Tab & End-to-End Flow Wiring | `ANDROID_BLE_APP_SPEC` §6 (`Export`), `ORIGINAL_REQUEST` R2 | >=5 | >=5 | ✓ | ✓ |

## Test Architecture
- **Test runner**: Gradle JVM unit test runner via `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --tests "com.smartfrisbee.telemetry.e2e.*" --no-daemon --console=plain` (and full `testDebugUnitTest`).
- **Location**: `Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/e2e/`
- **Files**:
  - `E2eTestHarness.kt` — `SimulatedEsp32Peripheral` (wire-level LE byte encoder, MTU chunking, state transitions, fault injection, command capture), `E2eMainDispatcherRule`, `RecordingCsvExportPort`, and manifest/CSV fixture helpers.
  - `E2eTier1FeatureTest.kt` — Tier 1 equivalence-class coverage (`>= 100` tests, `>= 5` per feature F1–F20).
  - `E2eTier2BoundaryTest.kt` — Tier 2 boundary, extreme, and negative error-handling coverage (`>= 100` tests, `>= 5` per feature F1–F20).
  - `E2eTier3PairwiseTest.kt` — Tier 3 pairwise cross-feature combinations (`>= 20` tests).
  - `E2eTier4WorkloadsTest.kt` — Tier 4 realistic end-to-end frisbee session scenarios (`>= 10` tests).

## Coverage Thresholds (N = 20)
- Tier 1: `>= 100` test cases (`5 * 20`)
- Tier 2: `>= 100` test cases (`5 * 20`)
- Tier 3: `>= 20` test cases (`N = 20`)
- Tier 4: `>= 10` test cases (`max(5, 20 / 2) = 10`)
- **Total Minimum Required**: `>= 230` E2E test cases.
