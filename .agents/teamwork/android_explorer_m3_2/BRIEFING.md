# BRIEFING — 2026-11-23T08:58:00Z

## Mission
Design a `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`, `lintDebug`-clean implementation blueprint for `AndroidBleGattClient.kt` (implementing `BleTransport`).

## 🔒 My Identity
- Archetype: teamwork_explorer
- Roles: explorer, investigator, synthesizer
- Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m3_2
- Original parent: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Milestone: M3 Iteration 1 (AndroidBleGattClient.kt blueprint)

## 🔒 Key Constraints
- Read-only investigation — do NOT modify app source files
- Do NOT touch `esp32_pico_imu_telemetry.ino`
- Output blueprint to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m3_2/handoff.md` and notify `7a09b8c4-a672-4401-8a3d-6fe70e816843`
- `.agents/teamwork/` must contain only metadata (no source/test/data files; avoid `AGENTS.md`/`GEMINI.md`)

## Current Parent
- Conversation ID: 7a09b8c4-a672-4401-8a3d-6fe70e816843
- Updated: 2026-11-23T08:55:15Z

## Investigation State
- **Explored paths**: `ORIGINAL_REQUEST.md`, `PROJECT.md`, `ANDROID_BLE_APP_SPEC.md`, `BleUuids.kt`, `Contracts.kt`, `TelemetryModels.kt`, `ControlCommand.kt`, `DiscState.kt`, `app/build.gradle.kts`, `AndroidManifest.xml`, `strings.xml`, `MainActivity.kt`, `AndroidCsvExporter.kt`, `android-36/android.jar` (`javap`), `android-36/data/annotations.zip`, baseline `./gradlew :app:lintDebug`
- **Key findings**:
  - Baseline `:app:lintDebug` passes cleanly with `JAVA_HOME=/home/ayman/Android/jdks/jdk-21`.
  - Exact API 33+ vs <33 deprecated methods verified in `android-36/android.jar` (`writeCharacteristic`, `writeDescriptor`, `onCharacteristicChanged`, `onCharacteristicRead`, `getValue`/`setValue`, `BluetoothAdapter.getDefaultAdapter`).
  - `annotations.zip` confirms `@RequiresPermission(BLUETOOTH_SCAN / BLUETOOTH_CONNECT)` on `BluetoothLeScanner`, `BluetoothDevice.connectGatt`, `BluetoothDevice.getName()`, and all `BluetoothGatt` operations — requiring `BlePermissionHelper` runtime guards + `SecurityException` catches + `@SuppressLint("MissingPermission")` on guarded private wrappers.
  - `ScanRecord.getDeviceName()` does NOT require `BLUETOOTH_CONNECT`, providing safe device name resolution during scan.
- **Unexplored areas**: None for this blueprint (`android_explorer_m3_1` `handoff.md` not yet written, so expected `GattOperationQueue`/`BlePermissionHelper` adapter contracts are explicitly documented).

## Key Decisions Made
- Use `BluetoothManager.getAdapter()` instead of deprecated `BluetoothAdapter.getDefaultAdapter()`.
- Use generation token `connectAttemptId` + `gatt.close()` on both intentional `disconnect()` and unexpected disconnect/init failure to prevent Android GATT slot leaks and stale callback races.
- Transition `connectionState` to `Connected` only after `requestMtu(247)` -> `discoverServices()` -> `STATUS` CCCD -> `DATA` CCCD -> initial `readCharacteristic(STATUS)` succeed, then emit initial `STATUS` on `statusPackets` and start `2500 ms` `readRemoteRssi()` polling via `GattOperationQueue`.
- Use `Channel.UNLIMITED` outbox drainer into `MutableSharedFlow(replay = 0, extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)` for `dataPackets` to guarantee zero packet drops and non-blocking Binder callbacks.

## Artifact Index
- `.agents/teamwork/android_explorer_m3_2/DISPATCH.md` — dispatch log
- `.agents/teamwork/android_explorer_m3_2/BRIEFING.md` — working memory
- `.agents/teamwork/android_explorer_m3_2/progress.md` — liveness heartbeat
- `.agents/teamwork/android_explorer_m3_2/handoff.md` — full `AndroidBleGattClient.kt` implementation blueprint
