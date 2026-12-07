# Handoff Report: M3 Iteration 1 — Serialized GATT Operation Queue & BLE Permission Helper

**Summary:** Designed a pure-Kotlin, zero-`android.*` `GattOperationQueue` using a synchronized FIFO state machine with `CompletableDeferred<Result<T>>`, per-operation timeouts (counted only once active, compatible with `runTest` virtual time), `cancelAll(reason)` for active and queued operations, and token + type/tag stale-callback protection; paired with a `lintDebug`-clean `BlePermissionHelper` matching `AndroidManifest.xml` and a comprehensive JVM unit test plan (`GattOperationQueueTest.kt` and `BlePermissionHelperTest.kt`).

---

## 1. Observation

1. **Project Toolchain & Dependencies** (`Android App/test_app_ver1/app/build.gradle.kts:10-79`, `gradle.properties:1-11`):
   - `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`, JVM target 17 (Gradle runs on JDK 21).
   - `unitTests.isReturnDefaultValues = true` (`app/build.gradle.kts:44`).
   - Available dependencies: `androidx.core:core-ktx:1.18.0`, `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0`, `junit:junit:4.13.2`, `org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0`. No third-party mocking framework (Mockito/MockK) or Nordic BLE dependency is configured.
2. **Manifest BLE Permissions** (`Android App/test_app_ver1/app/src/main/AndroidManifest.xml:5-27`):
   - API <= 30 (`android:maxSdkVersion="30"`): `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`.
   - API 31+ (`tools:targetApi="s"`): `BLUETOOTH_SCAN` (`android:usesPermissionFlags="neverForLocation"`), `BLUETOOTH_CONNECT`.
3. **BLE Protocol & Transport Contracts** (`ANDROID_BLE_APP_SPEC.md:148-178`, `PROJECT.md:92-93`, `PROJECT.md:116-152`, `BleUuids.kt:5-25`, `Contracts.kt:6-22`):
   - Service UUID: `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`; Characteristics: `STATUS` (`0001`, Read/Notify), `DATA` (`0002`, Notify), `CONTROL` (`0003`, Write with response); `CCCD_UUID` (`00002902-0000-1000-8000-00805f9b34fb`); `TARGET_MTU = 247`.
   - Post-connect GATT sequence requires serialized async ops: `requestMtu(247)` -> `discoverServices()` -> `writeDescriptor` (`STATUS` CCCD) -> `writeDescriptor` (`DATA` CCCD) -> `readCharacteristic` (`STATUS`), followed during lifecycle by `writeCharacteristic` (`CONTROL`) and optional `readRemoteRssi()` (`android_explorer_m3_2/DISPATCH.md:24-37`).
   - `BleTransport` methods `readStatus(): Result<ByteArray>` and `writeControl(payload: ByteArray): Result<Unit>` are `suspend` functions returning `kotlin.Result`.
4. **Codebase Style & Coroutine Conventions** (`FileFlightRepository.kt:12-20, 70-116`, `AndroidCsvExporter.kt:16-50`):
   - Explicit `catch (ce: CancellationException) { throw ce }` before general exception handling so structured concurrency cancellation is never converted into `Result.failure`.
   - Constructor-injected clocks/dispatchers with sensible production defaults for deterministic JVM testing.

---

## 2. Logic Chain

1. **Why FIFO `ArrayDeque` + `synchronized(stateLock)` + `CompletableDeferred<Result<T>>` instead of bare `Mutex.withLock`:**
   - From Obs. 3, `AndroidBleGattClient` initiates GATT operations on caller coroutines, while completions arrive on Android Binder threads (`BluetoothGattCallback`) and disconnect (`onConnectionStateChange`) can call `cancelAll(reason)` at any moment.
   - If queued operations merely waited on `Mutex.withLock`, `cancelAll(reason)` could not fail already-queued callers before they acquired the mutex and risked calling `initiate()` on a disconnected `BluetoothGatt`.
   - With an explicit `ArrayDeque<PendingOp<*>>` and `activeOp: PendingOp<*>?` guarded by a short-lived `stateLock`:
     - Only `activeOp` ever has `initiate()` in flight (strictly 1 op at a time).
     - `cancelAll(reason)` atomically clears `activeOp` and drains `pendingQueue`, completing every pending `startedSignal(false)` and `resultDeferred(Result.failure(reason))` immediately so queued callers wake up with `Result.failure(reason)` without ever invoking `initiate()`, while leaving the queue reusable after reconnect.
     - `BluetoothGattCallback` threads complete `activeOp` synchronously under `stateLock` without needing to launch coroutines.

2. **Why caller-scoped `withTimeoutOrNull` after `startedSignal.await()` (with active-cancellation fallback):**
   - An operation waiting behind earlier queued operations must NOT lose its timeout budget while sitting in `pendingQueue`. Using `startedSignal: CompletableDeferred<Boolean>` ensures the `timeoutMs` clock starts **only** once the operation becomes `activeOp` and `initiate()` returns `true`.
   - Running `withTimeoutOrNull(timeoutMs) { op.resultDeferred.await() }` directly in the caller's coroutine means `kotlinx.coroutines.test.runTest` virtual time (`advanceTimeBy`) works out of the box with zero extra `TestDispatcher` plumbing.
   - If the caller's coroutine is cancelled externally (`CancellationException`) while `op` is **queued**, `op` is removed from `pendingQueue` and `ce` is rethrown. If cancelled while `op` is **active** on BLE hardware, `activeOp` cannot be freed immediately without risking overlapping `BluetoothGatt` calls, so `ce` is rethrown immediately AND a fallback timer on `fallbackDispatcher` (`Dispatchers.Default` by default) arms `timeoutMs` to advance the queue if the BLE callback never arrives.

3. **Why dual completion APIs (`complete(token, ...)` + `completeActive(type, tag, ...)`):**
   - Real `BluetoothGattCallback` methods do not receive our queue token, only operation type and characteristic/descriptor UUIDs. `completeActive(type, tag, result)` verifies both `activeOp.type == type` and (when both non-null) `activeOp.tag == tag` before settling `activeOp`, preventing stale/wrong-type callbacks from completing a newer op.
   - Pure JVM unit tests (and token-aware wrappers) can pass `token` captured from `initiate: (token: Long) -> Boolean` into `complete(token, result)`, proving exact generation/token isolation even between two consecutive operations of the same type and tag.
   - Settling `op.settled = true` and clearing `activeOp = null` atomically under `stateLock` makes double-completion impossible (`complete*` returns `false` on any second call).

4. **Why `BlePermissionHelper` uses `sdkInt: Int = Build.VERSION.SDK_INT` with `@SuppressLint("InlinedApi")`:**
   - From Obs. 2 & 3, `AndroidManifest.xml` gates `ACCESS_FINE_LOCATION` at `maxSdkVersion="30"` and `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` at API 31+ (`Build.VERSION_CODES.S`).
   - Parameterizing `sdkInt: Int = Build.VERSION.SDK_INT` makes both the API 31+ and API <= 30 branches 100% deterministic to test on the JVM despite `isReturnDefaultValues = true` returning `0` for `Build.VERSION.SDK_INT`.
   - Annotating `@SuppressLint("InlinedApi")` on the `sdkInt`-parameterized methods prevents Android Lint on `compileSdk = 36` from flagging `Manifest.permission.BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` when guarded by `sdkInt >= Build.VERSION_CODES.S` instead of literal `Build.VERSION.SDK_INT`.

---

## 3. Implementation Blueprint

### 3.1 `app/src/main/java/com/smartfrisbee/telemetry/ble/GattOperationQueue.kt`

- **Imports constraint**: Pure Kotlin + `kotlinx.coroutines.*` ONLY. **Zero `android.*` imports.**
- **Public Types & Exceptions**:
  - `enum class GattOperationType { REQUEST_MTU, DISCOVER_SERVICES, WRITE_DESCRIPTOR, READ_CHARACTERISTIC, WRITE_CHARACTERISTIC, READ_REMOTE_RSSI }`
  - `class GattOperationTimeoutException(val operationType: GattOperationType, val operationName: String, val timeoutMs: Long) : RuntimeException(...)`
  - `class GattOperationInitiationException(val operationType: GattOperationType, val operationName: String, message: String = ...) : RuntimeException(...)`
  - `class GattOperationFailedException(val operationType: GattOperationType, val operationName: String, val status: Int, message: String = ...) : RuntimeException(...)`
  - `class GattDisconnectedException(message: String = "BLE GATT connection closed", cause: Throwable? = null) : RuntimeException(message, cause)`
- **Class Constructor**:
  ```kotlin
  class GattOperationQueue(
      private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
      private val fallbackDispatcher: CoroutineDispatcher = Dispatchers.Default,
  ) {
      companion object {
          const val DEFAULT_TIMEOUT_MS: Long = 5_000L
          const val GATT_SUCCESS: Int = 0
      }
      init {
          require(defaultTimeoutMs > 0L) {
              "defaultTimeoutMs must be > 0, got $defaultTimeoutMs"
          }
      }
  ```
- **Internal State** (guarded strictly by `private val stateLock = Any()`, never held across `initiate` or `suspend` calls):
  - `private var nextToken: Long = 1L`
  - `private var activeOp: PendingOp<*>? = null`
  - `private val pendingQueue = ArrayDeque<PendingOp<*>>()`
  - `private val fallbackScope = CoroutineScope(SupervisorJob() + fallbackDispatcher)`
  - `PendingOp<T>`:
    ```kotlin
    private class PendingOp<T>(
        val token: Long,
        val type: GattOperationType,
        val label: String,
        val tag: Any?,
        val timeoutMs: Long,
        val initiate: (token: Long) -> Boolean,
    ) {
        val startedSignal = CompletableDeferred<Boolean>()
        val resultDeferred = CompletableDeferred<Result<T>>()
        var settled: Boolean = false
        var callerCancelled: Boolean = false
        var fallbackTimeoutJob: Job? = null
    }
    ```
- **Core Public API**:
  1. Generic enqueue:
     ```kotlin
     suspend fun <T> enqueue(
         type: GattOperationType,
         label: String = type.name,
         tag: Any? = null,
         timeoutMs: Long = defaultTimeoutMs,
         initiate: (token: Long) -> Boolean,
     ): Result<T>
     ```
  2. Typed convenience wrappers (all delegate to `enqueue`):
     - `suspend fun requestMtu(timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<Int>`
     - `suspend fun discoverServices(timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<Unit>`
     - `suspend fun writeDescriptor(tag: Any? = null, timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<Unit>`
     - `suspend fun readCharacteristic(tag: Any? = null, timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<ByteArray>`
     - `suspend fun writeCharacteristic(tag: Any? = null, timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<Unit>`
     - `suspend fun readRemoteRssi(timeoutMs: Long = defaultTimeoutMs, initiate: (token: Long) -> Boolean): Result<Int>`
  3. Token-based completions (for exact generation/token safety):
     - `fun <T> complete(token: Long, result: Result<T>): Boolean`
     - `fun <T> completeSuccess(token: Long, value: T): Boolean = complete(token, Result.success(value))`
     - `fun completeFailure(token: Long, error: Throwable): Boolean = complete<Any?>(token, Result.failure(error))`
  4. Type/tag-based completions (for `BluetoothGattCallback`):
     - `fun <T> completeActive(type: GattOperationType, tag: Any? = null, result: Result<T>): Boolean`
     - `fun <T> completeActiveSuccess(type: GattOperationType, tag: Any? = null, value: T): Boolean = completeActive(type, tag, Result.success(value))`
     - `fun completeActiveFailure(type: GattOperationType, tag: Any? = null, error: Throwable): Boolean = completeActive<Any?>(type, tag, Result.failure(error))`
     - `fun <T> completeActiveWithStatus(type: GattOperationType, status: Int, value: T, tag: Any? = null): Boolean` (if `status == GATT_SUCCESS` completes with `Result.success(value)`, else `Result.failure(GattOperationFailedException(type, op.label, status))`)
  5. Cancellation & Diagnostics:
     - `fun cancelAll(reason: Throwable = GattDisconnectedException())`
     - `val activeOperationType: GattOperationType?` (synchronized read of `activeOp?.type`)
     - `val activeToken: Long?` (synchronized read of `activeOp?.token`)
     - `val pendingCount: Int` (synchronized read of `pendingQueue.size`)

- **Exact Execution & State Transition Rules**:
  1. `enqueue(...)`:
     - `require(timeoutMs > 0L)`
     - Under `stateLock`: allocate `op` with `token = nextToken++`. If `activeOp == null`, set `activeOp = op` and `shouldStartImmediately = true`; else `pendingQueue.addLast(op)` and `shouldStartImmediately = false`.
     - If `shouldStartImmediately`, call `driveStartLoop(op)` outside `stateLock`.
     - `try`:
       - `val started = op.startedSignal.await()`
       - If `!started`, return `op.resultDeferred.await()` (failed during initiation or `cancelAll` while queued).
       - `val timedResult = withTimeoutOrNull(timeoutMs) { op.resultDeferred.await() }`
       - Return `timedResult ?: handleOperationTimeout(op)`
     - `catch (ce: CancellationException)`:
       - Call `handleCallerCancellation(op, ce)`
       - `throw ce`
  2. `driveStartLoop(initialOp: PendingOp<*>?)` (iterative `while (current != null)` to avoid stack overflow on consecutive initiation failures):
     - Invoke `current.initiate(current.token)` **outside `stateLock`**, catching `Throwable` (if `CancellationException`, still treat as failure to settle `current` and advance queue, or record `ce`).
     - Under `stateLock`:
       - If `initiate` returned `true`:
         - `current.startedSignal.complete(true)`
         - `current = null` (loop ends; `activeOp` awaits callback/timeout/`cancelAll`)
       - Else (`false` or threw `failure`):
         - If `activeOp === current && !current.settled`:
           - `current.settled = true`
           - `activeOp = null`
           - `current.resultDeferred.complete(Result.failure(failure))`
           - `current.startedSignal.complete(false)`
           - `val next = pendingQueue.removeFirstOrNull()`
           - `if (next != null) activeOp = next`
           - `current = next`
         - Else (already settled by synchronous `complete()` or `cancelAll()` inside `initiate()`):
           - `current.startedSignal.complete(false)`
           - `current = null`
  3. `complete(token, result)` and `completeActive(type, tag, result)`:
     - Under `stateLock`:
       - Check `val op = activeOp ?: return false`
       - Check `!op.settled`
       - For `complete`: require `op.token == token`; for `completeActive`: require `op.type == type && (tag == null || op.tag == null || op.tag == tag)`
       - Set `op.settled = true`, `op.fallbackTimeoutJob?.cancel()`, `activeOp = null`
       - `@Suppress("UNCHECKED_CAST") (op as PendingOp<T>).resultDeferred.complete(result)`
       - `val next = pendingQueue.removeFirstOrNull()`
       - `if (next != null) activeOp = next`
     - Outside `stateLock`: if `next != null`, `driveStartLoop(next)`
     - Return `true`
  4. `handleOperationTimeout(op: PendingOp<T>): Result<T>`:
     - Under `stateLock`:
       - If `activeOp === op && !op.settled`:
         - `op.settled = true`
         - `activeOp = null`
         - `val err = GattOperationTimeoutException(op.type, op.label, op.timeoutMs)`
         - `op.resultDeferred.complete(Result.failure(err))`
         - `val next = pendingQueue.removeFirstOrNull()`
         - `if (next != null) activeOp = next`
       - Else: `next = null` (a callback or `cancelAll` beat the timeout boundary; preserve its result!)
     - Outside `stateLock`: if `next != null`, `driveStartLoop(next)`
     - Return `op.resultDeferred.getCompleted()`
  5. `handleCallerCancellation(op: PendingOp<T>, ce: CancellationException)`:
     - Under `stateLock`:
       - If `pendingQueue.remove(op)`:
         - `op.settled = true`
         - `op.resultDeferred.complete(Result.failure(ce))`
         - `op.startedSignal.complete(false)`
       - Else if `activeOp === op && !op.settled`:
         - `op.callerCancelled = true`
         - `op.fallbackTimeoutJob = fallbackScope.launch { delay(op.timeoutMs); handleOperationTimeout(op) }` (prevents wedging the queue if BLE stack never replies after caller cancelled).
  6. `cancelAll(reason: Throwable)`:
     - Under `stateLock`:
       - `val current = activeOp`
       - `activeOp = null`
       - `val queued = pendingQueue.toList()`
       - `pendingQueue.clear()`
       - If `current != null && !current.settled`:
         - `current.settled = true`
         - `current.fallbackTimeoutJob?.cancel()`
         - `current.resultDeferred.complete(Result.failure(reason))`
         - `current.startedSignal.complete(false)`
       - For each `q` in `queued`:
         - If `!q.settled`:
           - `q.settled = true`
           - `q.resultDeferred.complete(Result.failure(reason))`
           - `q.startedSignal.complete(false)`

### 3.2 `app/src/main/java/com/smartfrisbee/telemetry/ble/BlePermissionHelper.kt`

- **Imports**: `android.Manifest`, `android.annotation.SuppressLint`, `android.content.Context`, `android.content.pm.PackageManager`, `android.os.Build`, `androidx.core.content.ContextCompat`.
- **Object Signature & Methods**:
  ```kotlin
  object BlePermissionHelper {

      @SuppressLint("InlinedApi")
      @JvmOverloads
      fun requiredPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
          if (sdkInt >= Build.VERSION_CODES.S) {
              listOf(
                  Manifest.permission.BLUETOOTH_SCAN,
                  Manifest.permission.BLUETOOTH_CONNECT,
              )
          } else {
              listOf(Manifest.permission.ACCESS_FINE_LOCATION)
          }

      @SuppressLint("InlinedApi")
      @JvmOverloads
      fun scanPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
          if (sdkInt >= Build.VERSION_CODES.S) {
              listOf(Manifest.permission.BLUETOOTH_SCAN)
          } else {
              listOf(Manifest.permission.ACCESS_FINE_LOCATION)
          }

      @SuppressLint("InlinedApi")
      @JvmOverloads
      fun connectPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
          if (sdkInt >= Build.VERSION_CODES.S) {
              listOf(Manifest.permission.BLUETOOTH_CONNECT)
          } else {
              emptyList()
          }

      @JvmOverloads
      fun missingPermissions(
          context: Context,
          sdkInt: Int = Build.VERSION.SDK_INT,
      ): List<String> = requiredPermissions(sdkInt).filter { permission ->
          ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
      }

      @JvmOverloads
      fun hasRequiredPermissions(
          context: Context,
          sdkInt: Int = Build.VERSION.SDK_INT,
      ): Boolean = missingPermissions(context, sdkInt).isEmpty()

      @JvmOverloads
      fun hasScanPermission(
          context: Context,
          sdkInt: Int = Build.VERSION.SDK_INT,
      ): Boolean = scanPermissions(sdkInt).all { permission ->
          ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
      }

      @JvmOverloads
      fun hasConnectPermission(
          context: Context,
          sdkInt: Int = Build.VERSION.SDK_INT,
      ): Boolean = connectPermissions(sdkInt).all { permission ->
          ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
      }
  }
  ```

### 3.3 Unit Test Plan (`GattOperationQueueTest.kt` & `BlePermissionHelperTest.kt`)

**`app/src/test/java/com/smartfrisbee/telemetry/ble/GattOperationQueueTest.kt`** (using `kotlinx.coroutines.test.runTest`, `advanceTimeBy`, `runCurrent`, `AtomicInteger`):

| # | Test Method | What It Proves |
|---|---|---|
| 1 | `strictSerializationPreventsConcurrentInFlightOperations` | Enqueue 3 ops concurrently; assert `inFlightCount == 1`, `maxConcurrentInFlight == 1`, Op2/Op3 do not invoke `initiate` until Op1's callback completes, and execution order is strictly FIFO `[1, 2, 3]`. |
| 2 | `operationTimeoutRejectsActiveOpAndAdvancesToNextQueuedOp` | Enqueue Op1 + Op2 with `defaultTimeoutMs = 5_000L`. Advance `4_999 ms` -> Op1 still active, Op2 not started. Advance `1 ms` -> Op1 fails with `GattOperationTimeoutException`, Op2 starts now. Advance `4_999 ms` more -> Op2 still active (its timeout started when Op2 became active, not at `t=0`), then complete Op2 successfully. |
| 3 | `cancelAllOnDisconnectFailsActiveAndQueuedOpsAndAllowsReconnectReuse` | Op1 active, Op2 & Op3 queued; call `cancelAll(GattDisconnectedException("link lost"))`. Assert Op1/Op2/Op3 all return `Result.failure(GattDisconnectedException)`, Op2 & Op3 `initiate` were never invoked, `activeOperationType == null`, `pendingCount == 0`. Enqueue Op4 afterward and verify normal completion. |
| 4 | `staleTokenAndDoubleCompletionCannotCompleteNewerOp` | (a) Complete Op1 twice -> second call returns `false`, does not affect Op2. (b) Let Op1 (`token1`) time out so Op2 (`token2`) starts; call `completeSuccess(token1, 247)` -> returns `false`, Op2 remains active and succeeds via `token2`. (c) Complete when idle returns `false`. |
| 5 | `completeActiveValidatesTypeAndTagAgainstStaleOrMismatchedCallbacks` | Active Op1 is `READ_CHARACTERISTIC` with `tag = BleUuids.STATUS_CHAR_UUID`. Calling `completeActiveSuccess(WRITE_CHARACTERISTIC, ...)` returns `false`; `completeActiveSuccess(READ_CHARACTERISTIC, tag = BleUuids.DATA_CHAR_UUID, ...)` returns `false`; `completeActiveSuccess(READ_CHARACTERISTIC, tag = BleUuids.STATUS_CHAR_UUID, value = payload)` returns `true` and delivers `payload`. Also test `completeActiveWithStatus` with `status != 0` producing `GattOperationFailedException(status)`. |
| 6 | `sequentialMixedPostConnectGattOperations` | Run full Smart Frisbee post-connect sequence: `requestMtu(247)` -> `discoverServices()` -> `writeDescriptor(STATUS)` -> `writeDescriptor(DATA)` -> `readCharacteristic(STATUS)` -> `writeCharacteristic(CONTROL)`. Assert exact sequential initiation, non-overlap, and returned values (`247`, `Unit`, `Unit`, `Unit`, 12-byte status array, `Unit`). |
| 7 | `initiationFalseAndThrownExceptionFailOnlyCurrentOpAndAdvanceQueue` | Op1 `initiate` returns `false` -> `GattOperationInitiationException`, Op2 runs and succeeds. Op3 `initiate` throws `IllegalStateException` -> `Result.failure(IllegalStateException)`, Op4 runs and succeeds. |
| 8 | `callerCancellationRethrowsCancellationExceptionAndUnblocksQueuedOps` | (a) Cancel queued `op2` job before `op1` completes -> `op2` throws `CancellationException`, `op2.initiate` never runs, `op3` runs after `op1`. (b) Cancel active `op1` job -> `op1` throws `CancellationException`; once `op1` hardware callback arrives (or fallback timeout fires), `op2` starts and succeeds. |

**Recommended Companion Test: `app/src/test/java/com/smartfrisbee/telemetry/ble/BlePermissionHelperTest.kt`**:
- Verify `requiredPermissions(30)` and `requiredPermissions(26)` equal `listOf(Manifest.permission.ACCESS_FINE_LOCATION)`.
- Verify `requiredPermissions(31)` and `requiredPermissions(35)` equal `listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)`.
- Verify `scanPermissions` and `connectPermissions` for API 30 vs API 31+.

---

## 4. Caveats

1. **Read-Only Exploration**: App source files were not modified or compiled during this exploration turn; all compilation, `lintDebug`, and `testDebugUnitTest` claims await execution by the M3 implementation worker.
2. **Android `BluetoothGattCallback` Same-Type / Same-UUID Stale Callback Edge Case**: On real Android hardware, if an op of `(type=WRITE_CHARACTERISTIC, tag=CONTROL_CHAR_UUID)` times out on the client while the controller actually finishes it late right as a *second* `(type=WRITE_CHARACTERISTIC, tag=CONTROL_CHAR_UUID)` is in flight, `BluetoothGattCallback.onCharacteristicWrite` carries no correlation token from Android. `completeActive` prevents all cross-type and cross-UUID mismatches, while token-based `complete(token)` is exact; on BLE, ATT allows only one outstanding request/write-with-response per connection so Android serializes at the L2CAP/ATT layer anyway.
3. **Active-Op Caller Cancellation Fallback**: When a caller cancels an already-active operation without calling `cancelAll`, `fallbackDispatcher` (`Dispatchers.Default` in production) arms a safety timeout so the queue cannot wedge. Tests exercising that specific sub-case with virtual time should pass `StandardTestDispatcher(testScheduler)` as `fallbackDispatcher`.

---

## 5. Conclusion

The M3 Iteration 1 design is complete and ready for implementation:
- `GattOperationQueue.kt` is 100% pure Kotlin (zero `android.*` imports), enforces single-in-flight serialization via an explicit synchronized FIFO queue + `CompletableDeferred<Result<T>>`, isolates per-op timeouts to active execution time, supports `cancelAll(reason)` on disconnect across active and queued ops, prevents double/stale completions via tokens and `(type, tag)` matching, and rethrows `CancellationException` cleanly.
- `BlePermissionHelper.kt` cleanly encapsulates API 31+ (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`) vs API <= 30 (`ACCESS_FINE_LOCATION`) permissions matching `AndroidManifest.xml`, with `@SuppressLint("InlinedApi")` for `lintDebug` cleanliness and `sdkInt` injection for JVM unit testing.
- `GattOperationQueueTest.kt` (plus `BlePermissionHelperTest.kt`) provides deterministic virtual-time JVM verification for every required behavior.

---

## 6. Verification Method

After the M3 worker creates the files in `Android App/test_app_ver1`:
1. **Zero `android.*` import check**:
   ```bash
   grep -n "^import android\." "Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/ble/GattOperationQueue.kt"
   ```
   Expected: exit code 1 (zero matches).
2. **JVM Unit Tests**:
   ```bash
   cd "Android App/test_app_ver1" && ./gradlew testDebugUnitTest --tests "com.smartfrisbee.telemetry.ble.*"
   ```
   Expected: all tests in `GattOperationQueueTest` (and `BlePermissionHelperTest`) pass, exit code 0.
3. **Full Debug Build & Lint Check**:
   ```bash
   cd "Android App/test_app_ver1" && ./gradlew assembleDebug lintDebug testDebugUnitTest
   ```
   Expected: exit code 0 with 0 lint errors on `BlePermissionHelper.kt` and `GattOperationQueue.kt`.
4. **Invalidation Conditions**: Any `android.*` import in `GattOperationQueue.kt`, any test relying on `Thread.sleep` instead of virtual time, or any `InlinedApi`/`NewApi` lint error in `BlePermissionHelper.kt`.
