## 2026-11-23T08:55:15Z

You are `android_explorer_m3_2` (`teamwork_explorer`) for **Milestone M3 Iteration 1: Android BLE GATT Client (`AndroidBleGattClient.kt`)**.
Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m3_2`
Read-only exploration role: investigate and design, do NOT modify app source files yet.

MANDATORY FIRST STEP:
Read:
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/orchestrator_1/PROJECT.md`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/{BleUuids,Contracts,TelemetryModels}.kt`
5. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/build.gradle.kts`

Objective:
Design the exact `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`, `lintDebug`-clean implementation blueprint for `app/src/main/java/com/smartfrisbee/telemetry/ble/AndroidBleGattClient.kt` (implementing `BleTransport`):
1. **Scan**:
   - `ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUuids.SERVICE_UUID)).build()`, `ScanSettings.SCAN_MODE_LOW_LATENCY`, tracking `DiscoveredBleDevice(name, address, rssi)` in `discoveredDevices: StateFlow<List<DiscoveredBleDevice>>`.
   - Permission guard (`BlePermissionHelper`), `BluetoothAdapter.isEnabled` check, `SecurityException` safety.
2. **Connect & Auto-Reconnect**:
   - `connect(address, autoConnect)` using `BluetoothDevice.TRANSPORT_LE` (`connectGatt(appContext, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)`).
   - `autoReconnect` toggle: when unexpected disconnect happens and `autoReconnectEnabled == true` (and user didn't call `disconnect()`), reconnect cleanly (either via `autoConnect = true` GATT or close+recreate backoff).
   - Remember `gatt.close()` cleanup on intentional `disconnect()` so Android BLE GATT client slots don't leak!
3. **Post-Connect Initialization Sequence (via `GattOperationQueue`)**:
   - `requestMtu(247)` (`onMtuChanged` updates `mtu: StateFlow<Int>`)
   - `discoverServices()` (`onServicesDiscovered` locates `BleUuids.SERVICE_UUID` and `STATUS`, `DATA`, `CONTROL` characteristics; fail/disconnect if missing!)
   - Sequential CCCD `0x2902` enable (`STATUS`, then `DATA`: `setCharacteristicNotification(char, true)` + `writeDescriptor` with `ENABLE_NOTIFICATION_VALUE`)
   - Initial `readCharacteristic(STATUS)` -> emit initial `STATUS` packet on `statusPackets` flow!
4. **Android API 33+ vs API 26–32 Callback & Write Compatibility (`compileSdk = 36`!)**:
   - Inspect `android-36` `android.jar` (or verify exact signatures) for `BluetoothGatt` / `BluetoothGattCallback` deprecated vs non-deprecated methods:
     - `writeCharacteristic(char, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)` (API 33+) vs `char.value = value; char.writeType = WRITE_TYPE_DEFAULT; writeCharacteristic(char)` (API < 33)
     - `writeDescriptor(desc, ENABLE_NOTIFICATION_VALUE)` (API 33+) vs `desc.value = ...; writeDescriptor(desc)` (API < 33)
     - `onCharacteristicChanged(gatt, char, value)` (API 33+) AND `onCharacteristicChanged(gatt, char)` (API < 33)
     - `onCharacteristicRead(gatt, char, value, status)` (API 33+) AND `onCharacteristicRead(gatt, char, status)` (API < 33)
     - Verify `@Suppress("DEPRECATION")` / `Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU` handling compiles cleanly with `lintDebug` 0 errors!
5. **Live RSSI Polling**:
   - Periodic `readRemoteRssi()` (e.g. every `2500 ms` while connected, queued through `GattOperationQueue` or non-conflicting) updating `rssi: StateFlow<Int?>`.
6. **Flows**:
   - `statusPackets: SharedFlow<ByteArray>` and `dataPackets: SharedFlow<ByteArray>` with ample `extraBufferCapacity` (e.g. `256` with `DROP_OLDEST` or `SUSPEND`? Note `DATA` packets at 100% throughput MUST NOT be dropped if `tryEmit` buffer is sized generously, e.g., `extraBufferCapacity = 512`!).

Output:
Write blueprint to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_explorer_m3_2/handoff.md` and notify `7a09b8c4-a672-4401-8a3d-6fe70e816843`.
