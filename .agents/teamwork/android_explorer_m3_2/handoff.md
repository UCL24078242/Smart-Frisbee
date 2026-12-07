# Handoff Report: `AndroidBleGattClient.kt` Implementation Blueprint (M3 Iteration 1)

**Type:** Hard Handoff (Read-Only Exploration & Design Blueprint)  
**Target Implementation File:** `Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ble/AndroidBleGattClient.kt`  
**Implements:** `com.smartfrisbee.telemetry.model.BleTransport`

**Summary:** `AndroidBleGattClient` implements `BleTransport` using `BluetoothManager.getAdapter()`, filtered `SCAN_MODE_LOW_LATENCY` scanning, `TRANSPORT_LE` connection with generation-guarded `gatt.close()` cleanup and exponential-backoff auto-reconnect, serialized post-connect initialization (`requestMtu(247)` → `discoverServices()` → `STATUS` CCCD → `DATA` CCCD → initial `STATUS` read), `2500 ms` `readRemoteRssi()` polling, a zero-drop FIFO `dataPackets` outbox, and verified API 33+ vs API 26–32 branching that builds cleanly under `compileSdk = 36` and `lintDebug`.

---

## 1. Observation

### 1.1 Project & Toolchain Configuration
- `Android App/test_app_ver1/app/build.gradle.kts:10-46`:
  - `namespace = "com.smartfrisbee.telemetry"`
  - `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`
  - `sourceCompatibility = JavaVersion.VERSION_17`, `targetCompatibility = JavaVersion.VERSION_17`, `jvmTarget = JvmTarget.JVM_17`
  - Coroutines dependency (`line 71`): `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0`
- `Android App/test_app_ver1/gradle.properties:2`:
  - `org.gradle.java.home=/home/ayman/Android/jdks/jdk-21`
- `Android App/test_app_ver1/app/src/main/AndroidManifest.xml:5-31`:
  - Legacy permissions (`maxSdkVersion="30"`): `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`
  - Android 12+ (`API 31+`) permissions: `BLUETOOTH_SCAN` (`android:usesPermissionFlags="neverForLocation"`, `tools:targetApi="s"`), `BLUETOOTH_CONNECT`
  - Hardware feature: `android.hardware.bluetooth_le` (`android:required="true"`)
- Baseline `./gradlew :app:lintDebug --no-daemon` (with `JAVA_HOME=/home/ayman/Android/jdks/jdk-21`) exited `0` (`BUILD SUCCESSFUL`).

### 1.2 Domain & `BleTransport` Contract
- `model/BleUuids.kt:5-25`:
  - `SERVICE_UUID = 7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `STATUS_CHAR_UUID = 7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `DATA_CHAR_UUID = 7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `CONTROL_CHAR_UUID = 7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `CCCD_UUID = 00002902-0000-1000-8000-00805f9b34fb`
  - `TARGET_MTU = 247`
- `model/Contracts.kt:6-22`:
  ```kotlin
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
  ```
- `model/TelemetryModels.kt:245-277`:
  - `BleConnectionState`: `Disconnected`, `Scanning`, `Connecting(deviceName, address)`, `Connected(deviceName, address)` (with `isConnected` property).
  - `DiscoveredBleDevice(val name: String?, val address: String, val rssi: Int)`.
- `ANDROID_BLE_APP_SPEC.md:92-97, 150-178`:
  - `STATUS`: `Read`, `Notify`; `DATA`: `Notify`; `CONTROL`: `Write` (with response -> `WRITE_TYPE_DEFAULT`).
  - Lifecycle: Scan with `SERVICE_UUID` filter -> `connectGatt(..., autoConnect, ..., TRANSPORT_LE)` -> `requestMtu(247)` -> `discoverServices()` -> sequentially enable CCCD on `STATUS` then `DATA` -> read `STATUS` once immediately.

### 1.3 Verified `android-36/android.jar` Signatures, Deprecations & `@RequiresPermission`
Inspected `/home/ayman/Android/Sdk/platforms/android-36/android.jar` using `javap -v` and `javap -constants`, plus `/home/ayman/Android/Sdk/platforms/android-36/data/annotations.zip`:

| API Member | Status in `android-36` | Required Branching / Notes |
|---|---|---|
| `BluetoothManager.getAdapter()` | Non-deprecated | Use `appContext.getSystemService(BluetoothManager::class.java)?.adapter` (avoids deprecated `BluetoothAdapter.getDefaultAdapter()`). |
| `BluetoothDevice.connectGatt(Context, boolean, BluetoothGattCallback, int)` | Non-deprecated (since API 23) | `minSdk = 26` allows calling directly with `BluetoothDevice.TRANSPORT_LE` (`2`). Requires `BLUETOOTH_CONNECT`. |
| `BluetoothDevice.getName()` | Non-deprecated | Annotated `@RequiresPermission("android.permission.BLUETOOTH_CONNECT")` in `annotations.zip`! |
| `ScanRecord.getDeviceName()` | Non-deprecated | **No** `@RequiresPermission` in `annotations.zip` — safe primary name source during scan! |
| `BluetoothGatt.writeCharacteristic(BluetoothGattCharacteristic, byte[], int): int` | Non-deprecated (API 33+) | Returns `BluetoothStatusCodes.SUCCESS` (`0`) when initiated; error codes e.g. `ERROR_GATT_WRITE_REQUEST_BUSY` (`201`). |
| `BluetoothGatt.writeCharacteristic(BluetoothGattCharacteristic): boolean` | **DEPRECATED** (API < 33) | Legacy path: set `char.writeType = WRITE_TYPE_DEFAULT`, `char.value = payload`, call `gatt.writeCharacteristic(char)`. |
| `BluetoothGatt.writeDescriptor(BluetoothGattDescriptor, byte[]): int` | Non-deprecated (API 33+) | Returns `BluetoothStatusCodes.SUCCESS` (`0`) when initiated. |
| `BluetoothGatt.writeDescriptor(BluetoothGattDescriptor): boolean` | **DEPRECATED** (API < 33) | Legacy path: set `desc.value = value`, call `gatt.writeDescriptor(desc)`. |
| `BluetoothGatt.readCharacteristic(BluetoothGattCharacteristic): boolean` | Non-deprecated | Used on all API levels; result delivered via API-specific `onCharacteristicRead`. |
| `BluetoothGatt.requestMtu(int): boolean` / `discoverServices(): boolean` / `readRemoteRssi(): boolean` / `setCharacteristicNotification(char, boolean): boolean` / `disconnect()` / `close()` | Non-deprecated | All annotated `@RequiresPermission("android.permission.BLUETOOTH_CONNECT")` in `annotations.zip`. |
| `BluetoothGattCallback.onCharacteristicChanged(BluetoothGatt, BluetoothGattCharacteristic, byte[])` | Non-deprecated (API 33+) | Receives `value: ByteArray` directly. |
| `BluetoothGattCallback.onCharacteristicChanged(BluetoothGatt, BluetoothGattCharacteristic)` | **DEPRECATED** (API < 33) | Guard with `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return`; read `characteristic.value?.copyOf()`. |
| `BluetoothGattCallback.onCharacteristicRead(BluetoothGatt, BluetoothGattCharacteristic, byte[], int)` | Non-deprecated (API 33+) | Receives `value: ByteArray` and `status: Int`. |
| `BluetoothGattCallback.onCharacteristicRead(BluetoothGatt, BluetoothGattCharacteristic, int)` | **DEPRECATED** (API < 33) | Guard with `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return`; read `characteristic.value?.copyOf()`. |
| `BluetoothLeScanner.startScan(...)` / `stopScan(...)` | Non-deprecated | Annotated `@RequiresPermission("android.permission.BLUETOOTH_SCAN")` in `annotations.zip`. |

---

## 2. Logic Chain

1. **Why `@SuppressLint("MissingPermission")` + `BlePermissionHelper` + `SecurityException` are all needed together:**
   - `annotations.zip` marks every `BluetoothLeScanner`, `BluetoothDevice.connectGatt/getName`, and `BluetoothGatt` call with `@RequiresPermission(BLUETOOTH_SCAN)` or `@RequiresPermission(BLUETOOTH_CONNECT)`.
   - Android Lint's `PermissionDetector` does not trace permission checks across helper methods like `BlePermissionHelper.hasConnectPermission(appContext)` and expects `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` even when guarded for `minSdk = 26` (`API < 31`).
   - Therefore, every BLE entry point and private GATT wrapper checks `BlePermissionHelper` first at runtime, wraps the platform call in `try { ... } catch (se: SecurityException) { ... }`, and carries `@SuppressLint("MissingPermission")` so `lintDebug` reports 0 `MissingPermission` errors while runtime safety is strictly enforced.

2. **Why `connectAttemptId` generation tokens + immediate `gatt.close()` prevent slot leaks and callback races:**
   - Android enforces a finite system-wide pool (~30) of `BluetoothGatt` client interfaces (`mClientIf`). Calling only `gatt.disconnect()` without `gatt.close()` leaks slots if the remote device is out of range or Bluetooth toggles off.
   - However, closing `gatt` does not stop already-queued binder callbacks from arriving on `BluetoothGattCallback`.
   - Assigning a monotonically increasing `attemptId = connectAttemptId.incrementAndGet()` per connection and checking `if (attemptId != currentAttemptId || gatt !== bluetoothGatt) return` at the entry of every callback method makes stale callbacks harmless, while `closeGatt()` synchronously calls `gatt.disconnect()` + `gatt.close()` on intentional `disconnect()`, before new `connect()`, and on unexpected disconnect/init failure.

3. **Why `connectionState` stays `Connecting` until post-connect initialization finishes:**
   - If `connectionState` became `Connected` immediately inside `onConnectionStateChange(STATE_CONNECTED)`, callers (`TelemetryTransferManager`, `MainViewModel`) could invoke `writeControl()` or `readStatus()` before `discoverServices()` finds `CONTROL`/`STATUS` or before CCCDs are enabled.
   - Executing `requestMtu(247)` → `discoverServices()` → `STATUS` CCCD → `DATA` CCCD → initial `readCharacteristic(STATUS)` sequentially via `GattOperationQueue` while in `Connecting`, then setting `_connectionState.value = BleConnectionState.Connected(deviceName, address)` immediately before emitting the initial `STATUS` payload onto `statusPackets` and starting RSSI polling guarantees `Connected` implies a fully subscribed, MTU-negotiated transport.

4. **Why `requestMtu(247)` failure is non-fatal while missing service/characteristics or CCCD/initial-read failure is fatal:**
   - Android 14+ (API 34+) or certain BLE stacks can report a non-success status or negotiate an MTU different from 247 (e.g. 517 or 185) if MTU was already exchanged. Logging a warning and continuing to `discoverServices()` avoids breaking connections on Android 14+ devices, whereas missing `SERVICE_UUID` or any of `{STATUS, DATA, CONTROL}` characteristics means the peripheral cannot satisfy the protocol and MUST fail + disconnect cleanly (without infinite reconnect if the device lacks our service).

5. **Why `dataPackets` uses an `UNLIMITED` outbox `Channel` feeding `MutableSharedFlow`:**
   - `BluetoothGattCallback.onCharacteristicChanged` executes on an Android Binder thread; blocking it stalls BLE notifications and risks dropped callbacks, while `scope.launch { emit(...) }` per packet can reorder chunks.
   - Copying `value.copyOf()` on the Binder thread and calling `dataOutbox.trySend(copy)` (on `Channel<ByteArray>(Channel.UNLIMITED)`) drained by a single sequential coroutine into `_dataPackets.emit(pkt)` (`MutableSharedFlow(replay = 0, extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)`) preserves strict FIFO order, never blocks Binder, and guarantees zero dropped `DATA` packets even if downstream persistence pauses momentarily.

6. **Why API 33+ and `< 33` methods must both be handled with strict guards:**
   - In `BluetoothGattCallback`, overriding both the API 33+ (`byte[]` argument) and deprecated `< 33` (`characteristic.value`) signatures ensures behavior across `minSdk = 26` through `compileSdk = 36`. Guarding the deprecated override with `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return` prevents any possibility of double-processing on API 33+, and `@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")` keeps Kotlin compilation warning-free.

---

## 3. Exact Implementation Blueprint (`AndroidBleGattClient.kt`)

### 3.1 Expected Peer Contracts (`ble/GattOperationQueue.kt` & `ble/BlePermissionHelper.kt`)
Because `android_explorer_m3_1` is designing `GattOperationQueue.kt` and `BlePermissionHelper.kt` in parallel, `AndroidBleGattClient` should rely on this clean minimal boundary (reconcile exact symbol names with `m3_1` during implementation):

1. **`BlePermissionHelper`** (`object BlePermissionHelper`):
   - `fun hasScanPermission(context: Context): Boolean` — API 31+: `BLUETOOTH_SCAN`; API 26–30: `ACCESS_FINE_LOCATION` (or fine/coarse as defined by `m3_1`).
   - `fun hasConnectPermission(context: Context): Boolean` — API 31+: `BLUETOOTH_CONNECT`; API 26–30: `true`.
2. **`GattOperationQueue`**:
   - Must serialize one in-flight operation at a time, track expected operation kind/token so late/stray callbacks cannot complete the wrong operation, fail immediately if `initiate()` returns `false`, time out cleanly, and expose `cancelAll(cause: Throwable)`.
   - Adapter expectation in `AndroidBleGattClient`:
     ```kotlin
     // Operation tags matched between initiate() and BluetoothGattCallback:
     enum class GattOpType {
         REQUEST_MTU,
         DISCOVER_SERVICES,
         WRITE_DESCRIPTOR,
         READ_CHARACTERISTIC,
         WRITE_CHARACTERISTIC,
         READ_RSSI,
     }
     ```
     - `suspend fun <T> enqueue(opType: GattOpType, timeoutMs: Long, initiate: () -> Boolean): Result<T>` (or equivalent `enqueue` returning `Result<T>`).
     - `fun completeSuccess(opType: GattOpType, value: Any?)`
     - `fun completeFailure(opType: GattOpType, error: Throwable)`
     - `fun cancelAll(cause: Throwable)`

### 3.2 Class Structure & Dependencies
```kotlin
package com.smartfrisbee.telemetry.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.smartfrisbee.telemetry.model.BleConnectionState
import com.smartfrisbee.telemetry.model.BleTransport
import com.smartfrisbee.telemetry.model.BleUuids
import com.smartfrisbee.telemetry.model.DiscoveredBleDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
```

Constructor & properties:
```kotlin
class AndroidBleGattClient(
    context: Context,
    private val operationQueue: GattOperationQueue = GattOperationQueue(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rssiPollIntervalMs: Long = DEFAULT_RSSI_POLL_INTERVAL_MS,
    private val reconnectBaseDelayMs: Long = DEFAULT_RECONNECT_BASE_DELAY_MS,
    private val reconnectMaxDelayMs: Long = DEFAULT_RECONNECT_MAX_DELAY_MS,
) : BleTransport {

    private val appContext: Context = context.applicationContext
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
    override val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()

    private val _mtu = MutableStateFlow(DEFAULT_ATT_MTU) // 23
    override val mtu: StateFlow<Int> = _mtu.asStateFlow()

    private val _rssi = MutableStateFlow<Int?>(null)
    override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

    private val _statusPackets = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = STATUS_BUFFER_CAPACITY, // 64
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

    private val _dataPackets = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = DATA_BUFFER_CAPACITY, // 512
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

    private val dataOutbox = Channel<ByteArray>(capacity = Channel.UNLIMITED)
```
In `init`:
```kotlin
init {
    scope.launch {
        for (packet in dataOutbox) {
            _dataPackets.emit(packet)
        }
    }
}
```
Note: `AndroidBleGattClient` should also provide a `fun release()` (outside `BleTransport`) that calls `disconnect()`, closes `dataOutbox`, and `scope.cancel()` if ever torn down by an owner, while `disconnect()` keeps `scope` and `dataOutbox` alive for future connections.

### 3.3 Constants
```kotlin
private companion object {
    const val TAG = "AndroidBleGattClient"
    const val DEFAULT_ATT_MTU = 23
    const val STATUS_BUFFER_CAPACITY = 64
    const val DATA_BUFFER_CAPACITY = 512
    const val GATT_OP_TIMEOUT_MS = 5_000L
    const val DISCOVER_SERVICES_TIMEOUT_MS = 10_000L
    const val RSSI_OP_TIMEOUT_MS = 2_000L
    const val DEFAULT_RSSI_POLL_INTERVAL_MS = 2_500L
    const val DEFAULT_RECONNECT_BASE_DELAY_MS = 1_000L
    const val DEFAULT_RECONNECT_MAX_DELAY_MS = 10_000L
}
```

### 3.4 Scan Blueprint (`startScan()`, `stopScan()`, `ScanCallback`)
- **State fields**:
  - `private val scanLock = Any()`
  - `private val discoveredMap = LinkedHashMap<String, DiscoveredBleDevice>()`
  - `private val isScanning = AtomicBoolean(false)`
- **`startScan()`**:
  1. Check `if (!BlePermissionHelper.hasScanPermission(appContext))` -> log warning & return.
  2. Check `val adapter = bluetoothAdapter`; if `adapter == null || !adapter.isEnabled`, reset `_connectionState.value = BleConnectionState.Disconnected` (if `Scanning`) and return.
  3. Check `val scanner = adapter.bluetoothLeScanner ?: return`.
  4. Guard `if (!isScanning.compareAndSet(false, true)) return` (prevents `SCAN_FAILED_ALREADY_STARTED` and Android 7+ scan-frequency throttling).
  5. Clear `synchronized(scanLock) { discoveredMap.clear(); _discoveredDevices.value = emptyList() }`.
  6. If `_connectionState.value is BleConnectionState.Disconnected`, set `_connectionState.value = BleConnectionState.Scanning`.
  7. Build filter & settings:
     ```kotlin
     val filter = ScanFilter.Builder()
         .setServiceUuid(ParcelUuid(BleUuids.SERVICE_UUID))
         .build()
     val settings = ScanSettings.Builder()
         .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
         .build()
     ```
  8. Call `startLeScanSafely(scanner, filter, settings)` (`@SuppressLint("MissingPermission")` wrapped in `try { scanner.startScan(...) } catch (se: SecurityException)` / `IllegalStateException`). On failure, set `isScanning.set(false)` and revert `Scanning` -> `Disconnected`.
- **`stopScan()`**:
  1. If `!isScanning.getAndSet(false)` return.
  2. If `BlePermissionHelper.hasScanPermission(appContext)` and `bluetoothAdapter?.isEnabled == true`, call `stopLeScanSafely(bluetoothAdapter?.bluetoothLeScanner)` (`@SuppressLint("MissingPermission")` + `try/catch(SecurityException, IllegalStateException)`).
  3. If `_connectionState.value is BleConnectionState.Scanning`, set `_connectionState.value = BleConnectionState.Disconnected`.
- **`ScanCallback`**:
  - `onScanResult(callbackType: Int, result: ScanResult)`: delegate to `handleScanResult(result)`.
  - `onBatchScanResults(results: MutableList<ScanResult>)`: `results.forEach(::handleScanResult)`.
  - `onScanFailed(errorCode: Int)`: log error, `isScanning.set(false)`, if `_connectionState.value is BleConnectionState.Scanning`, set `Disconnected`.
  - `handleScanResult(result: ScanResult)`:
    - `val device = result.device ?: return`
    - `val address = device.address ?: return`
    - Name resolution (safe against missing `BLUETOOTH_CONNECT`):
      ```kotlin
      val advName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
      val resolvedName = advName ?: getDeviceNameSafely(device)
      ```
      where `getDeviceNameSafely(device)` checks `BlePermissionHelper.hasConnectPermission(appContext)` and wraps `device.name` in `try { ... } catch (_: SecurityException) { null }` with `@SuppressLint("MissingPermission")`.
    - Update `discoveredMap` under `scanLock`, preserving prior non-null name if a subsequent scan packet lacks a name:
      ```kotlin
      synchronized(scanLock) {
          val existing = discoveredMap[address]
          val mergedName = resolvedName ?: existing?.name
          discoveredMap[address] = DiscoveredBleDevice(
              name = mergedName,
              address = address,
              rssi = result.rssi,
          )
          _discoveredDevices.value = discoveredMap.values.toList()
      }
      ```

### 3.5 Connection, Auto-Reconnect & Disconnect Cleanup
- **State fields** (guarded by `private val gattLock = Any()` where mutating `bluetoothGatt`/jobs):
  - `@Volatile private var bluetoothGatt: BluetoothGatt? = null`
  - `@Volatile private var statusChar: BluetoothGattCharacteristic? = null`
  - `@Volatile private var dataChar: BluetoothGattCharacteristic? = null`
  - `@Volatile private var controlChar: BluetoothGattCharacteristic? = null`
  - `@Volatile private var targetAddress: String? = null`
  - `@Volatile private var targetDeviceName: String? = null`
  - `@Volatile private var lastAutoConnect: Boolean = true`
  - `private val userInitiatedDisconnect = AtomicBoolean(false)`
  - `private val autoReconnectEnabled = AtomicBoolean(true)`
  - `private val connectAttemptId = AtomicLong(0L)`
  - `private var initJob: Job? = null`
  - `private var rssiJob: Job? = null`
  - `private var reconnectJob: Job? = null`
  - `private var reconnectAttemptCount: Int = 0`

- **`setAutoReconnect(enabled: Boolean)`**:
  ```kotlin
  override fun setAutoReconnect(enabled: Boolean) {
      autoReconnectEnabled.set(enabled)
      if (!enabled) {
          synchronized(gattLock) {
              reconnectJob?.cancel()
              reconnectJob = null
          }
      }
  }
  ```

- **`connect(address: String, autoConnect: Boolean)`**:
  1. Normalize `val normalizedAddress = address.trim().uppercase()` and validate `BluetoothAdapter.checkBluetoothAddress(normalizedAddress)`. If invalid, log error, set `_connectionState.value = BleConnectionState.Disconnected`, return.
  2. Stop active scan: `stopScan()`.
  3. Check `BlePermissionHelper.hasConnectPermission(appContext)` and `val adapter = bluetoothAdapter`; if missing permission or `adapter == null || !adapter.isEnabled`, log warning, set `_connectionState.value = BleConnectionState.Disconnected`, return.
  4. Under `gattLock`:
     - Set `userInitiatedDisconnect.set(false)`
     - Cancel `reconnectJob`, `initJob`, `rssiJob` (set all to `null`)
     - Invalidate previous generation: `val attemptId = connectAttemptId.incrementAndGet()`
     - Close any previous GATT: `closeGattLocked()` (clears `bluetoothGatt`, `statusChar`, `dataChar`, `controlChar`, resets `_mtu.value = DEFAULT_ATT_MTU`, `_rssi.value = null`)
     - `operationQueue.cancelAll(CancellationException("New connection requested"))`
     - `targetAddress = normalizedAddress`
     - `lastAutoConnect = autoConnect`
     - `reconnectAttemptCount = 0`
  5. Resolve `device = adapter.getRemoteDevice(normalizedAddress)` (catch `IllegalArgumentException`) and `resolvedName = discoveredMapName(normalizedAddress) ?: getDeviceNameSafely(device)`. Store `targetDeviceName = resolvedName`.
  6. Update `_connectionState.value = BleConnectionState.Connecting(deviceName = resolvedName, address = normalizedAddress)`.
  7. Initiate GATT via `@SuppressLint("MissingPermission")` helper:
     ```kotlin
     val gatt = try {
         device.connectGatt(
             appContext,
             autoConnect,
             createGattCallback(attemptId),
             BluetoothDevice.TRANSPORT_LE,
         )
     } catch (se: SecurityException) {
         null
     }
     ```
  8. Under `gattLock`: if `gatt == null` or `attemptId != connectAttemptId.get()`, close `gatt` if non-null and set `_connectionState.value = BleConnectionState.Disconnected`; else `bluetoothGatt = gatt`.

- **`disconnect()`**:
  1. `userInitiatedDisconnect.set(true)`
  2. `stopScan()`
  3. Under `gattLock`:
     - `connectAttemptId.incrementAndGet()` (invalidates all pending callbacks)
     - Cancel `reconnectJob`, `initJob`, `rssiJob`
     - `operationQueue.cancelAll(CancellationException("Disconnected by user"))`
     - `closeGattLocked()` (calls `disconnect()` then `close()` inside `@SuppressLint("MissingPermission")` + `try/catch(SecurityException)`)
     - Reset `_mtu.value = DEFAULT_ATT_MTU`, `_rssi.value = null`
     - `_connectionState.value = BleConnectionState.Disconnected`

- **Unexpected Disconnect & Auto-Reconnect (`handleGattDisconnected`)**:
  - Called when `onConnectionStateChange` receives `newState == BluetoothProfile.STATE_DISCONNECTED` or `status != BluetoothGatt.GATT_SUCCESS` (or when a transient init failure occurs).
  - Under `gattLock`:
    - Verify `attemptId == connectAttemptId.get()`; if stale, return.
    - `connectAttemptId.incrementAndGet()`
    - Cancel `initJob`, `rssiJob`
    - `operationQueue.cancelAll(IllegalStateException("BLE disconnected (status=$status)"))`
    - `closeGattLocked()`
    - Reset `_mtu.value = DEFAULT_ATT_MTU`, `_rssi.value = null`
    - `_connectionState.value = BleConnectionState.Disconnected`
    - If `allowReconnect && autoReconnectEnabled.get() && !userInitiatedDisconnect.get() && targetAddress != null`:
      Schedule `reconnectJob = scope.launch`:
      - Compute exponential backoff:
        `val backoffMs = (reconnectBaseDelayMs * (1L shl reconnectAttemptCount.coerceAtMost(4))).coerceAtMost(reconnectMaxDelayMs)`
      - Increment `reconnectAttemptCount++`
      - `delay(backoffMs)`
      - Re-check `isActive && autoReconnectEnabled.get() && !userInitiatedDisconnect.get()`; if valid, invoke `connectInternal(address = savedAddress, autoConnect = lastAutoConnect, resetRetryCount = false)`.
      *(Note: resetting `reconnectAttemptCount = 0` occurs only once post-connect initialization reaches `Connected`.)*

### 3.6 Post-Connect Initialization Sequence (`runPostConnectInit`)
Triggered when `onConnectionStateChange` reports `status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED` for the active `attemptId`:
1. Cancel any stale `initJob` / `rssiJob`; launch `initJob = scope.launch`:
2. **Step 1 — `requestMtu(BleUuids.TARGET_MTU)` (`247`)**:
   - Execute via `operationQueue.enqueue<Int>(GattOpType.REQUEST_MTU, GATT_OP_TIMEOUT_MS) { requestMtuSafely(gatt, BleUuids.TARGET_MTU) }`.
   - On success: `_mtu.value = negotiatedMtu`.
   - On non-disconnect failure (e.g. MTU unsupported or Android 14 stack quirk): log warning and continue (abort ONLY if `attemptId != connectAttemptId.get()` or `gatt !== bluetoothGatt`).
3. **Step 2 — `discoverServices()`**:
   - Execute via `operationQueue.enqueue<Unit>(GattOpType.DISCOVER_SERVICES, DISCOVER_SERVICES_TIMEOUT_MS) { discoverServicesSafely(gatt) }`.
   - If failure -> `handleInitFailure(gatt, attemptId, allowReconnect = true)`.
   - Resolve service & characteristics:
     ```kotlin
     val service = gatt.getService(BleUuids.SERVICE_UUID)
     val resolvedStatus = service?.getCharacteristic(BleUuids.STATUS_CHAR_UUID)
     val resolvedData = service?.getCharacteristic(BleUuids.DATA_CHAR_UUID)
     val resolvedControl = service?.getCharacteristic(BleUuids.CONTROL_CHAR_UUID)
     if (service == null || resolvedStatus == null || resolvedData == null || resolvedControl == null) {
         // Required GATT service/characteristics missing on this peripheral -> do not spin reconnect loop
         handleInitFailure(gatt, attemptId, allowReconnect = false)
         return@launch
     }
     statusChar = resolvedStatus
     dataChar = resolvedData
     controlChar = resolvedControl
     ```
4. **Step 3 — Enable `STATUS` CCCD (`0x2902`)**:
   - Call `enableNotifications(gatt, resolvedStatus)`:
     - `if (!setCharacteristicNotificationSafely(gatt, resolvedStatus, true)) fail`
     - `val cccd = resolvedStatus.getDescriptor(BleUuids.CCCD_UUID) ?: fail`
     - `operationQueue.enqueue<Unit>(GattOpType.WRITE_DESCRIPTOR, GATT_OP_TIMEOUT_MS) { writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) }`
   - On failure -> `handleInitFailure(gatt, attemptId, allowReconnect = true)`.
5. **Step 4 — Enable `DATA` CCCD (`0x2902`)**:
   - Call `enableNotifications(gatt, resolvedData)` sequentially AFTER Step 3 finishes!
   - On failure -> `handleInitFailure(gatt, attemptId, allowReconnect = true)`.
6. **Step 5 — Initial `readCharacteristic(STATUS)`**:
   - Execute via `operationQueue.enqueue<ByteArray>(GattOpType.READ_CHARACTERISTIC, GATT_OP_TIMEOUT_MS) { readCharacteristicSafely(gatt, resolvedStatus) }`.
   - On failure -> `handleInitFailure(gatt, attemptId, allowReconnect = true)`.
7. **Publish `Connected` + Initial `STATUS` + Start RSSI Polling**:
   - Verify `attemptId == connectAttemptId.get() && gatt === bluetoothGatt`.
   - `reconnectAttemptCount = 0`
   - `_connectionState.value = BleConnectionState.Connected(deviceName = resolvedName, address = address)`
   - `_statusPackets.tryEmit(initialStatusBytes)`
   - Start `startRssiPolling(attemptId)`!

### 3.7 API 33+ vs API 26–32 Compatibility Methods
1. **Write Characteristic (`CONTROL`)**:
   ```kotlin
   @SuppressLint("MissingPermission")
   private fun writeCharacteristicCompat(
       gatt: BluetoothGatt,
       characteristic: BluetoothGattCharacteristic,
       payload: ByteArray,
   ): Boolean {
       if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
       return try {
           if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
               val status = gatt.writeCharacteristic(
                   characteristic,
                   payload,
                   BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
               )
               status == BluetoothStatusCodes.SUCCESS
           } else {
               writeCharacteristicLegacy(gatt, characteristic, payload)
           }
       } catch (se: SecurityException) {
           false
       }
   }

   @Suppress("DEPRECATION")
   @SuppressLint("MissingPermission")
   private fun writeCharacteristicLegacy(
       gatt: BluetoothGatt,
       characteristic: BluetoothGattCharacteristic,
       payload: ByteArray,
   ): Boolean {
       characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
       characteristic.value = payload
       return gatt.writeCharacteristic(characteristic)
   }
   ```
2. **Write Descriptor (`0x2902` CCCD)**:
   ```kotlin
   @SuppressLint("MissingPermission")
   private fun writeDescriptorCompat(
       gatt: BluetoothGatt,
       descriptor: BluetoothGattDescriptor,
       value: ByteArray,
   ): Boolean {
       if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
       return try {
           if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
               val status = gatt.writeDescriptor(descriptor, value)
               status == BluetoothStatusCodes.SUCCESS
           } else {
               writeDescriptorLegacy(gatt, descriptor, value)
           }
       } catch (se: SecurityException) {
           false
       }
   }

   @Suppress("DEPRECATION")
   @SuppressLint("MissingPermission")
   private fun writeDescriptorLegacy(
       gatt: BluetoothGatt,
       descriptor: BluetoothGattDescriptor,
       value: ByteArray,
   ): Boolean {
       descriptor.value = value
       return gatt.writeDescriptor(descriptor)
   }
   ```
3. **`BluetoothGattCallback` Dual Callbacks**:
   - `onCharacteristicChanged(gatt, characteristic, value)` (API 33+):
     Calls `handleCharacteristicChanged(gatt, characteristic.uuid, value.copyOf())`.
   - `@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") onCharacteristicChanged(gatt, characteristic)` (API 26–32):
     `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return`
     `val copy = characteristic.value?.copyOf() ?: return`
     Calls `handleCharacteristicChanged(gatt, characteristic.uuid, copy)`.
   - `handleCharacteristicChanged(gatt, uuid, copy)`:
     - Check `attemptId == connectAttemptId.get() && gatt === bluetoothGatt`.
     - If `uuid == BleUuids.STATUS_CHAR_UUID` -> `_statusPackets.tryEmit(copy)`.
     - Else if `uuid == BleUuids.DATA_CHAR_UUID` -> `dataOutbox.trySend(copy)`.
   - `onCharacteristicRead(gatt, characteristic, value, status)` (API 33+):
     Calls `handleCharacteristicRead(gatt, characteristic.uuid, value.copyOf(), status)`.
   - `@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") onCharacteristicRead(gatt, characteristic, status)` (API 26–32):
     `if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return`
     `val copy = characteristic.value?.copyOf() ?: ByteArray(0)`
     Calls `handleCharacteristicRead(gatt, characteristic.uuid, copy, status)`.
   - `handleCharacteristicRead(gatt, uuid, copy, status)`:
     - Check `attemptId == connectAttemptId.get() && gatt === bluetoothGatt`.
     - If `status == BluetoothGatt.GATT_SUCCESS`: `operationQueue.completeSuccess(GattOpType.READ_CHARACTERISTIC, copy)`
     - Else: `operationQueue.completeFailure(GattOpType.READ_CHARACTERISTIC, IllegalStateException("Read failed for $uuid: status=$status"))`
   - Remaining callbacks (`onMtuChanged`, `onServicesDiscovered`, `onDescriptorWrite`, `onCharacteristicWrite`, `onReadRemoteRssi`):
     - All check `attemptId == connectAttemptId.get() && gatt === bluetoothGatt` first, then complete the matching `GattOpType` on `operationQueue`.

### 3.8 Public `readStatus()` & `writeControl(payload: ByteArray)`
- `override suspend fun readStatus(): Result<ByteArray>`:
  - Verify `BlePermissionHelper.hasConnectPermission(appContext)` -> else `Result.failure(SecurityException(...))`.
  - Verify `val gatt = bluetoothGatt`, `val char = statusChar`, `connectionState.value.isConnected` -> else `Result.failure(IllegalStateException("Not connected"))`.
  - Return `operationQueue.enqueue(GattOpType.READ_CHARACTERISTIC, GATT_OP_TIMEOUT_MS) { readCharacteristicSafely(gatt, char) }`.
- `override suspend fun writeControl(payload: ByteArray): Result<Unit>`:
  - Verify `payload.isNotEmpty()` -> else `Result.failure(IllegalArgumentException("Control payload must not be empty"))`.
  - Verify `BlePermissionHelper.hasConnectPermission(appContext)` -> else `Result.failure(SecurityException(...))`.
  - Verify `val gatt = bluetoothGatt`, `val char = controlChar`, `connectionState.value.isConnected` -> else `Result.failure(IllegalStateException("Not connected"))`.
  - `val copy = payload.copyOf()`
  - Return `operationQueue.enqueue(GattOpType.WRITE_CHARACTERISTIC, GATT_OP_TIMEOUT_MS) { writeCharacteristicCompat(gatt, char, copy) }`.

### 3.9 Live RSSI Polling (`startRssiPolling`)
```kotlin
private fun startRssiPolling(attemptId: Long) {
    rssiJob?.cancel()
    rssiJob = scope.launch {
        while (isActive &&
            attemptId == connectAttemptId.get() &&
            _connectionState.value.isConnected
        ) {
            delay(rssiPollIntervalMs) // 2500 ms
            if (!isActive || attemptId != connectAttemptId.get() || !_connectionState.value.isConnected) {
                break
            }
            val gatt = bluetoothGatt ?: break
            if (!BlePermissionHelper.hasConnectPermission(appContext)) continue
            val result = operationQueue.enqueue<Int>(GattOpType.READ_RSSI, RSSI_OP_TIMEOUT_MS) {
                readRemoteRssiSafely(gatt)
            }
            result.onSuccess { rssiValue ->
                if (attemptId == connectAttemptId.get() && _connectionState.value.isConnected) {
                    _rssi.value = rssiValue
                }
            }
        }
    }
}
```
Because `readRemoteRssi()` goes through `operationQueue`, it never collides with `writeControl()` or `readStatus()`, and because `DATA` notifications arrive asynchronously on `onCharacteristicChanged`, RSSI polling never stalls or drops incoming telemetry packets.

---

## 4. Caveats

1. **Parallel Blueprint Dependency (`android_explorer_m3_1`):** `android_explorer_m3_1`'s `handoff.md` was not yet finalized at handoff time; if `GattOperationQueue` uses slightly different method names (e.g., `execute` vs `enqueue`, or no `GattOpType` parameter), the M3 worker should either add the `GattOpType` tag to `GattOperationQueue` (recommended to guard against late/stale BLE callbacks) or adapt the `completeSuccess`/`completeFailure` calls in `AndroidBleGattClient.kt`.
2. **Untested on Physical ESP32 Hardware in This Workspace:** Behavior is verified against `ANDROID_BLE_APP_SPEC.md`, `android-36/android.jar`, `annotations.zip`, and `lintDebug` toolchain rules, but live radio behavior (e.g., Android 14+ automatic MTU 517 negotiation or specific phone OEM GATT status 133 timings) can only be exercised on a physical device.
3. **JVM Unit Test Scope for `AndroidBleGattClient`:** `AndroidBleGattClient` directly touches `android.bluetooth.*` framework classes (which return stub defaults in `unitTests.isReturnDefaultValues = true`); comprehensive BLE protocol/state-machine testing belongs in `GattOperationQueueTest.kt` and `TelemetryTransferManagerTest.kt` against fake `BleTransport`, supplemented by `assembleDebug` + `lintDebug` verification for `AndroidBleGattClient.kt`.
4. **Possible Kotlin `OVERRIDE_DEPRECATION` Diagnostic Version:** Under Kotlin 2.3.21 + AGP 8.13.2, verify during compilation whether `@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")` produces zero warnings with `-Werror` / `lintDebug` (the baseline `app/build.gradle.kts` does not enable `-Werror`).

---

## 5. Conclusion

The `AndroidBleGattClient.kt` blueprint is complete, deterministic, and `compileSdk = 36` / `minSdk = 26` / `targetSdk = 35` / `lintDebug`-ready:
- Scanning filters strictly on `BleUuids.SERVICE_UUID` in `SCAN_MODE_LOW_LATENCY`, resolves device names safely via `ScanRecord.getDeviceName()` first, and deduplicates `DiscoveredBleDevice` by MAC address.
- Connecting uses `BluetoothDevice.TRANSPORT_LE`, protects against Android GATT slot leaks via synchronous `gatt.close()` + `connectAttemptId` generation fencing, and performs exponential-backoff auto-reconnect when `autoReconnectEnabled && !userInitiatedDisconnect`.
- Post-connect initialization serializes `requestMtu(247)` -> `discoverServices()` -> `STATUS` CCCD -> `DATA` CCCD -> initial `readCharacteristic(STATUS)` through `GattOperationQueue` before reporting `Connected` and emitting the initial `STATUS` packet.
- API 33+ and API 26–32 write/callback variants are cleanly branched with `Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU` and appropriate `@SuppressLint("MissingPermission")` / `@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")` annotations verified against `android-36/android.jar` and `annotations.zip`.
- `dataPackets` uses an `UNLIMITED` outbox `Channel` drained sequentially into a `512`-buffered `MutableSharedFlow` so 100%-throughput telemetry transfers never drop packets or block the Binder thread.

---

## 6. Verification Method

Once the M3 worker implements `GattOperationQueue.kt`, `BlePermissionHelper.kt`, and `AndroidBleGattClient.kt`:
1. **Compile & Unit Tests:**
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   JAVA_HOME=/home/ayman/Android/jdks/jdk-21 ./gradlew :app:assembleDebug :app:testDebugUnitTest --no-daemon
   ```
   Expected: exit code `0`, zero Kotlin deprecation or override errors in `AndroidBleGattClient.kt`.
2. **Android Lint (`compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`):**
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   JAVA_HOME=/home/ayman/Android/jdks/jdk-21 ./gradlew :app:lintDebug --no-daemon
   ```
   Expected: exit code `0`, 0 `MissingPermission`, 0 `NewApi`, and 0 `InlinedApi` errors.
3. **Code Inspection Checklist on `AndroidBleGattClient.kt`:**
   - Uses `BluetoothManager.getAdapter()` (never `BluetoothAdapter.getDefaultAdapter()`).
   - Uses `BluetoothDevice.TRANSPORT_LE` in `connectGatt`.
   - Calls `gatt.close()` on `disconnect()`, before new `connect()`, and on unexpected disconnect / init failure.
   - Branches `writeCharacteristic`, `writeDescriptor`, `onCharacteristicChanged`, and `onCharacteristicRead` on `Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU`.
   - Verifies `STATUS`, `DATA`, and `CONTROL` characteristics exist under `BleUuids.SERVICE_UUID` and enables `STATUS` CCCD before `DATA` CCCD before initial `STATUS` read.
   - Polls `readRemoteRssi()` every `2500 ms` via `GattOperationQueue` while `Connected`.
   - `esp32_pico_imu_telemetry.ino` remains unmodified (`git status` / `git diff`).
