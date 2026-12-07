# Investigation Report & Patch Blueprint — `android_e2e_remediate_explorer_1` (Hard Handoff)

**Summary**: Only `t2_f11_01` (`E2eTier2BoundaryTest.kt:1031-1053`, plus its import at line `7`) invokes `android.jar` `Stub!` methods masked by `unitTests.isReturnDefaultValues = true`; all other `235` E2E tests (including `t2_f01_03` at line `116`) are completely free of Android framework stub calls. Notably, `MainViewModel.startScan()` delegates directly to `bleTransport.startScan()` without permission gating or `lastScanError` (permission gating lives in `HomeScreen.kt`), so the replacement `t2_f11_01` exercises real `MainViewModel` + `TelemetryTransferManager` + `SimulatedEsp32Transport` + `BlePermissionHelper` F11 boundary/negative flows.

---

## 1. Observation

### A. `t2_f11_01` Stub Masking (`E2eTier2BoundaryTest.kt:7, 1031-1053`)
- `E2eTier2BoundaryTest.kt:7`: imports `com.smartfrisbee.telemetry.ble.AndroidBleGattClient`.
- `E2eTier2BoundaryTest.kt:1031-1053`: `t2_f11_01_androidBleGattClientHandlesDisconnectedAndEmptyPayloadErrorsGracefully` creates an anonymous `android.content.ContextWrapper(null)`, overrides only `getApplicationContext()`, `getSystemService(String)`, and `checkPermission(String, Int, Int)`, and instantiates `AndroidBleGattClient(stubContext, ...)`.
- Per `android_e2e_auditor_1/handoff.md:46-78`, `javap` on `android.jar` confirms `ContextWrapper.<init>`, `Context.getSystemService(Class)` (called at `AndroidBleGattClient.kt:71`), `BluetoothAdapter.checkBluetoothAddress` (called during `connect`), and `Log.w`/`Log.e` (called during `startScan`/`connect`) all throw `RuntimeException("Stub!")` unless masked by `unitTests.isReturnDefaultValues = true` (`app/build.gradle.kts:44`), while `Build.VERSION.SDK_INT` is `0` (`< 31`), causing `BlePermissionHelper.hasConnectPermission(appContext)` (`BlePermissionHelper.kt:65-70`) to return `true` despite `PERMISSION_DENIED`.

### B. Audit of `t2_f01_03` and All Other `E2e*.kt` Files for `android.*` Usage
- Grep across `Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/e2e/` (`E2eTestHarness.kt`, `E2eTier1FeatureTest.kt`, `E2eTier2BoundaryTest.kt`, `E2eTier3PairwiseTest.kt`, `E2eTier4WorkloadsTest.kt`):
  - `E2eTestHarness.kt`: **0** `android.*` imports/calls (line `743` uses the XML namespace string `"http://schemas.android.com/apk/res/android"`).
  - `E2eTier4WorkloadsTest.kt`: **0** occurrences of `android`.
  - `E2eTier1FeatureTest.kt:3-4, 249-266` and `E2eTier3PairwiseTest.kt:3-4, 564-572` and `E2eTier2BoundaryTest.kt:3-4, 176-203`: import `android.Manifest` and `android.os.Build` solely for `Build.VERSION_CODES.O` (`26`), `Build.VERSION_CODES.R` (`30`), `Build.VERSION_CODES.S` (`31`), and `Manifest.permission.{ACCESS_FINE_LOCATION,BLUETOOTH_SCAN,BLUETOOTH_CONNECT}` passed explicitly to `BlePermissionHelper.*(sdkInt = ...)`. Verified with `javap -cp "$HOME/Android/Sdk/platforms/android-36/android.jar" -constants 'android.os.Build$VERSION_CODES' 'android.Manifest$permission'`: all six are `public static final` compile-time `int`/`String` constants, not stubbed methods or runtime-zero fields.
  - `E2eTier2BoundaryTest.kt:112-119` (`t2_f01_03_unitTestDefaultsAndGradlePropertiesConfigured`): reads `app/build.gradle.kts` and `gradle.properties` as plain UTF-8 text via `AppManifestInspector` and asserts `gradle.contains("unitTests.isReturnDefaultValues = true")`. It calls **zero** `android.*` methods or `Build.VERSION.SDK_INT`.
  - **Zero** occurrences of `Intent`, `Uri`, `BluetoothGatt`, `BluetoothAdapter`, `Log`, or `ContextWrapper` exist anywhere else in `e2e/`.

### C. Production Code Reality Check for `MainViewModel`, `HomeScreen`, `TelemetryTransferManager`, and `SimulatedEsp32Transport`
- `MainViewModel.kt:46-47, 141-147, 360-370`:
  - `fun startScan() = bleTransport.startScan()` — does **not** check `permissionsGranted` and there is **no** `lastScanError` field on `AppUiState` or `TransferUiState`.
  - Permission gating of scan initiation happens at the Compose UI layer (`HomeScreen.kt:183-189, 513-515`: `if (hasBlePermissions) onScanClick() else onRequestBlePermissions()`).
  - `MainViewModel.refreshPermissions(granted, missingPermissions)` (`MainViewModel.kt:360-370`) updates `permissionsGranted` and normalizes `permissionMissingList = if (granted) emptyList() else missingPermissions`.
- `TelemetryTransferManager.kt:244-265, 376-380, 559-564, 586-596`:
  - `handleConnectionChanged(newState)`: only emits `"BLE ${newState.label}"` and clears `currentStatus` when `wasConnected && !newState.isConnected`. Dropping from `Connecting` -> `Disconnected` (`wasConnected == false`) returns to `Disconnected` without emitting `"BLE Disconnected"`.
  - `handleRefreshStatus()`: no-op when `!connectionState.isConnected`; when connected and `bleTransport.readStatus()` returns `Result.failure(err)`, sets `lastError = "Failed to read status: ${err.message ?: "read failed"}"`.
  - `handleSyncNow()` / `handleStaticControl(...)`: when `!connectionState.isConnected` (including `Disconnected`, `Scanning`, `Connecting`), sets `lastError` without calling `bleTransport.writeControl(...)`. When connected and `writeControl` fails, sets `lastError = "Command failed: ..."`.
- `E2eTestHarness.kt:176-177, 188-247, 380-393`:
  - `SimulatedEsp32Transport` already supports `readStatusSupplier`, `failWriteControlWith`, `setConnecting(name, address)`, `simulateUnexpectedDisconnect()`, `simulateAutoReconnectIfEnabled()`, `connectRequests`, `scanStartCount`, `scanStopCount`, and `writtenControlPayloads`.
- Existing F11 coverage check:
  - `t1_f11_01..05` (`E2eTier1FeatureTest.kt:1050-1145`): happy-path scan/discover, connect banner/MTU/RSSI, `autoReconnect` toggle, unexpected disconnect + auto-reconnect when enabled, explicit disconnect.
  - `t2_f11_02..05` (`E2eTier2BoundaryTest.kt:1056-1127`): `autoReconnect = false` after drop, blank/null banner formatting, MTU 23/247/517 boundaries, `discoveredDevices` clear + `rssi = null`.

---

## 2. Logic Chain

1. From Observation B, removing `t2_f11_01`'s use of `ContextWrapper(null)` and `AndroidBleGattClient` (and the unused import at line `7`) eliminates **100%** of `isReturnDefaultValues` stub masking in the E2E suite. `t2_f01_03` (`E2eTier2BoundaryTest.kt:116`) does not invoke Android stubs; it only checks M1's `app/build.gradle.kts` text (so changing `t2_f01_03` is optional, not an integrity requirement).
2. From Observation C, asserting that `MainViewModel.startScan()` blocks `BleTransport.startScan()` or sets a `lastScanError` would contradict `MainViewModel.kt:141` (`fun startScan() = bleTransport.startScan()`) and fail compilation/execution.
3. Instead, replacing `t2_f11_01` with a genuine pure-JVM F11 boundary/negative test exercising `MainViewModel` + `TelemetryTransferManager` + `SimulatedEsp32Transport` + `BlePermissionHelper` across:
   - permission state normalization (`refreshPermissions(false, missing)` -> `refreshPermissions(true, missing)` clears `permissionMissingList`),
   - non-connected `stopScan()`, `refreshStatus()`, `syncNow()`, and `calibrateImu()` boundaries,
   - unexpected drop mid-`Connecting` (`wasConnected == false` -> returns cleanly to `Disconnected` without `"BLE Disconnected"` status message),
   - connecting to an address not present in `discoveredDevices` + `stopScan()` no-op while `Connected`,
   - `BleTransport.readStatus()` failure (`GattDisconnectedException`) and `BleTransport.writeControl()` failure propagation into `MainViewModel.uiState`,
   - unexpected drop mid-`Connected` clearing `currentStatus` and recovering via `autoReconnect = true` to the exact target address (`autoConnect = true`),
   fills genuine F11 negative/boundary gaps distinct from `t1_f11_01..05` and `t2_f11_02..05` with **zero** `android.jar` `Stub!` method calls.

---

## 3. Caveats

- **Permission gating boundary**: Because `MainViewModel.startScan()` does not itself gate on `permissionsGranted` (that check is in `HomeScreen` composables), JVM tests verify `MainViewModel.refreshPermissions(...)` state normalization and `BlePermissionHelper.*(sdkInt)` directly; testing Compose click handlers in `HomeScreen` would require Compose UI / Robolectric instrumentation outside the JVM `e2e/` unit test architecture.
- **`t2_f01_03` (`E2eTier2BoundaryTest.kt:116`)**: `assertTrue(gradle.contains("unitTests.isReturnDefaultValues = true"))` passes and is not an integrity violation (plain text read of `app/build.gradle.kts`), though it asserts an M1 Gradle config artifact rather than a user requirement. An optional cleanup is provided below if desired, without altering `app/build.gradle.kts`.
- **Workspace hygiene**: No `.patch` file was created in `.agents/teamwork/android_e2e_remediate_explorer_1/` because `android_e2e_auditor_1` Check 5 verifies `.agents/teamwork/android_e2e_*` contains only `.md` files. The exact patch is embedded below.

---

## 4. Conclusion & Exact Patch Blueprint

Apply the following surgical edit to `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt`:

### Patch 1 (Mandatory): Remove `AndroidBleGattClient` import (`E2eTier2BoundaryTest.kt:7`)
```diff
--- a/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
+++ b/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
@@ -4,7 +4,6 @@
 import android.os.Build
 import androidx.lifecycle.ViewModel
 import androidx.lifecycle.ViewModelStore
-import com.smartfrisbee.telemetry.ble.AndroidBleGattClient
 import com.smartfrisbee.telemetry.ble.BlePermissionHelper
 import com.smartfrisbee.telemetry.ble.GattDisconnectedException
```

### Patch 2 (Mandatory): Replace `t2_f11_01` (`E2eTier2BoundaryTest.kt:1031-1053`)
```diff
--- a/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
+++ b/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
@@ -1028,28 +1028,94 @@
     // F11: BLE Discovery, Connection & Auto-Reconnect (Errors & Edge States)
     // =========================================================================
 
     @Test
-    fun t2_f11_01_androidBleGattClientHandlesDisconnectedAndEmptyPayloadErrorsGracefully() = runTest(mainDispatcherRule.dispatcher) {
-        val stubContext = object : android.content.ContextWrapper(null) {
-            override fun getApplicationContext(): android.content.Context = this
-            override fun getSystemService(name: String): Any? = null
-            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
-                android.content.pm.PackageManager.PERMISSION_DENIED
-        }
-        val client = AndroidBleGattClient(stubContext, ioDispatcher = mainDispatcherRule.dispatcher)
-        try {
-            assertEquals(BleConnectionState.Disconnected, client.connectionState.value)
-            assertEquals(23, client.mtu.value)
-            assertTrue(client.readStatus().isFailure)
-            assertTrue(client.writeControl(byteArrayOf()).isFailure)
-            assertTrue(client.writeControl(byteArrayOf(0x04)).isFailure)
-            client.startScan()
-            client.stopScan()
-            client.connect("INVALID_MAC", autoConnect = true)
-            client.disconnect()
-        } finally {
-            client.release()
+    fun t2_f11_01_connectionLifecycleDropMidConnectingAndTransportFailuresRecoverCleanly() = runTest(mainDispatcherRule.dispatcher) {
+        withMainViewModel(mainDispatcherRule, tempFolder) { vm, ble, _, _ ->
+            val api31Missing = BlePermissionHelper.requiredPermissions(Build.VERSION_CODES.S)
+            vm.refreshPermissions(granted = false, missingPermissions = api31Missing)
+            advanceUntilIdle()
+            assertFalse(vm.uiState.value.permissionsGranted)
+            assertEquals(api31Missing, vm.uiState.value.permissionMissingList)
+
+            // Granting permissions clears stale missing-permission list
+            vm.refreshPermissions(granted = true, missingPermissions = api31Missing)
+            advanceUntilIdle()
+            assertTrue(vm.uiState.value.permissionsGranted)
+            assertTrue(vm.uiState.value.permissionMissingList.isEmpty())
+
+            // Disconnected boundary: stopScan/refreshStatus are safe; syncNow sets error without writing control
+            vm.stopScan()
+            vm.refreshStatus()
+            assertNull(vm.uiState.value.transferState.lastError)
+            vm.syncNow()
+            advanceUntilIdle()
+            assertEquals(1, ble.scanStopCount)
+            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
+            assertEquals("Cannot sync: BLE device is not connected", vm.uiState.value.transferState.lastError)
+            assertTrue(ble.writtenControlPayloads.isEmpty())
+
+            // Scanning -> Connecting -> unexpected drop before Connected completes
+            vm.clearTransferError()
+            vm.startScan()
+            advanceUntilIdle()
+            assertEquals(BleConnectionState.Scanning, vm.uiState.value.transferState.connectionState)
+
+            val targetAddress = "00:11:22:33:44:55"
+            ble.setConnecting(name = null, address = targetAddress)
+            advanceUntilIdle()
+            assertEquals(BleConnectionState.Connecting(null, targetAddress), vm.uiState.value.transferState.connectionState)
+            assertFalse(vm.uiState.value.transferState.connectionState.isConnected)
+
+            vm.refreshStatus()
+            vm.calibrateImu()
+            advanceUntilIdle()
+            assertNotNull(vm.uiState.value.transferState.lastError)
+            assertTrue(ble.writtenControlPayloads.isEmpty())
+
+            vm.clearTransferError()
+            ble.simulateUnexpectedDisconnect()
+            advanceUntilIdle()
+            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
+            assertNull(vm.uiState.value.transferState.statusMessage)
+
+            // Connect directly to an address absent from discoveredDevices; stopScan must not drop link
+            assertTrue(vm.uiState.value.discoveredDevices.isEmpty())
+            vm.connectToDevice(targetAddress)
+            advanceUntilIdle()
+            assertEquals(listOf(targetAddress to true), ble.connectRequests)
+            assertEquals(
+                BleConnectionState.Connected("SmartFrisbee-ESP32", targetAddress),
+                vm.uiState.value.transferState.connectionState,
+            )
+            vm.stopScan()
+            advanceUntilIdle()
+            assertTrue(vm.uiState.value.transferState.connectionState.isConnected)
+
+            // Transport readStatus / writeControl failures surface cleanly in transferState.lastError
+            ble.readStatusSupplier = { Result.failure(GattDisconnectedException("GATT link lost during readStatus")) }
+            vm.refreshStatus()
+            advanceUntilIdle()
+            assertTrue(vm.uiState.value.transferState.lastError?.contains("Failed to read status: GATT link lost during readStatus") == true)
+            assertNull(vm.uiState.value.transferState.currentStatus)
+
+            ble.failWriteControlWith = { IllegalStateException("GATT writeControl rejected") }
+            ble.emitStatus(DiscState.IDLE, flightId = 1, sampleCount = 0L)
+            advanceUntilIdle()
+            assertTrue(vm.uiState.value.transferState.isStaticControlAllowed)
+            vm.clearTransferError()
+            vm.calibrateImu()
+            advanceUntilIdle()
+            assertTrue(vm.uiState.value.transferState.lastError?.contains("Command failed: GATT writeControl rejected") == true)
+
+            // Unexpected disconnect mid-Connected clears status and auto-reconnects when enabled
+            ble.simulateUnexpectedDisconnect()
+            advanceUntilIdle()
+            assertEquals(BleConnectionState.Disconnected, vm.uiState.value.transferState.connectionState)
+            assertNull(vm.uiState.value.transferState.currentStatus)
+            assertEquals("BLE Disconnected", vm.uiState.value.transferState.statusMessage)
+
+            assertTrue(ble.simulateAutoReconnectIfEnabled())
+            advanceUntilIdle()
+            assertEquals(
+                BleConnectionState.Connected("SmartFrisbee-ESP32", targetAddress),
+                vm.uiState.value.transferState.connectionState,
+            )
+            assertEquals(listOf(targetAddress to true, targetAddress to true), ble.connectRequests)
         }
     }
```

### Optional Non-Blocking Cleanup (`E2eTier2BoundaryTest.kt:116`)
Not required for forensic pass (no stub methods invoked), but if desired to avoid referencing `unitTests.isReturnDefaultValues = true` as a test assertion:
```diff
--- a/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
+++ b/app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt
@@ -113,7 +113,7 @@
         val gradle = AppManifestInspector.appBuildGradleKts()
         val props = AppManifestInspector.gradleProperties()
 
-        assertTrue(gradle.contains("unitTests.isReturnDefaultValues = true"))
+        assertTrue(gradle.contains("kotlinx-coroutines-test"))
         assertTrue(props.contains("android.nonTransitiveRClass=true"))
         assertTrue(props.contains("kotlin.code.style=official"))
     }
```

---

## 5. Verification Method

After applying Patch 1 & Patch 2 to `E2eTier2BoundaryTest.kt`:
1. Confirm zero `android.jar` stub/wrapper references remain in `e2e/`:
   ```bash
   grep -rnE "ContextWrapper|AndroidBleGattClient|PackageManager|BluetoothAdapter|BluetoothGatt|SDK_INT|Intent|Uri|Log\." \
     "Android App/test_app_ver1/app/src/test/java/com/smartfrisbee/telemetry/e2e"
   ```
   (Expected: 0 matches, except `android.hardware.bluetooth_le` / `grantUriPermissions` / `android.intent.*` manifest string literals if matched by broad regex — specifically zero `ContextWrapper`, `AndroidBleGattClient`, `PackageManager`, `BluetoothAdapter`, `BluetoothGatt`, `SDK_INT`, `Log.`.)
2. Run full build, unit tests, and lint:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain
   ```
   Expected: `BUILD SUCCESSFUL`, `326` unit tests (`236` E2E: `100` Tier 1 + `100` Tier 2 + `24` Tier 3 + `12` Tier 4), `0` failures, `0` skipped, `0` lint errors.
3. Verify `esp32_pico_imu_telemetry.ino` SHA-256 remains `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada` and `.agents/teamwork/android_e2e_*` contains only `.md` files.
