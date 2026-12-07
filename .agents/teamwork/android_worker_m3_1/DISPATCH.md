## 2026-11-23T08:59:32Z

Sender: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
Role: `android_worker_m3_1` (`teamwork_worker`)
Milestone: Milestone M3 Iteration 1: Serialized BLE GATT Client & Transfer State Machine

Write Ownership:
- `app/src/main/java/com/smartfrisbee/telemetry/ble/{GattOperationQueue,BlePermissionHelper,AndroidBleGattClient}.kt`
- `app/src/main/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManager.kt`
- `app/src/test/java/com/smartfrisbee/telemetry/ble/{GattOperationQueueTest,BlePermissionHelperTest}.kt`
- `app/src/test/java/com/smartfrisbee/telemetry/transfer/TelemetryTransferManagerTest.kt`
NEVER modify `model/*.kt`, `protocol/*.kt`, `csv/*.kt`, `storage/*.kt`, `AndroidManifest.xml`, `build.gradle.kts`, or `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`.

Tasks:
1. Implement `ble/GattOperationQueue.kt` & `ble/BlePermissionHelper.kt` per `android_explorer_m3_1/handoff.md`.
2. Implement `ble/AndroidBleGattClient.kt` per `android_explorer_m3_2/handoff.md`, reconciled to `android_explorer_m3_1`'s `GattOperationQueue` API.
3. Implement `transfer/TelemetryTransferManager.kt` per `android_explorer_m3_3/handoff.md`.
4. Implement JVM unit tests: `GattOperationQueueTest.kt` (8 cases), `BlePermissionHelperTest.kt`, `TelemetryTransferManagerTest.kt` (12 cases).
5. Run serialized verification with `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain`.
6. Write `handoff.md` and message `7a09b8c4-a672-4401-8a3d-6fe70e816843`.
