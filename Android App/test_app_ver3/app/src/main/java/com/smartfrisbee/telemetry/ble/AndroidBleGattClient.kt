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
import android.bluetooth.le.BluetoothLeScanner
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

class AndroidBleGattClient(
    context: Context,
    private val operationQueue: GattOperationQueue = GattOperationQueue(),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rssiPollIntervalMs: Long = DEFAULT_RSSI_POLL_INTERVAL_MS,
    private val reconnectBaseDelayMs: Long = DEFAULT_RECONNECT_BASE_DELAY_MS,
    private val reconnectMaxDelayMs: Long = DEFAULT_RECONNECT_MAX_DELAY_MS,
) : BleTransport {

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

    private val _mtu = MutableStateFlow(DEFAULT_ATT_MTU)
    override val mtu: StateFlow<Int> = _mtu.asStateFlow()

    private val _rssi = MutableStateFlow<Int?>(null)
    override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

    private val _statusPackets = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = STATUS_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val statusPackets: Flow<ByteArray> = _statusPackets.asSharedFlow()

    private val _dataPackets = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = DATA_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val dataPackets: Flow<ByteArray> = _dataPackets.asSharedFlow()

    private val dataOutbox = Channel<ByteArray>(capacity = Channel.UNLIMITED)

    private val scanLock = Any()
    private val discoveredMap = LinkedHashMap<String, DiscoveredBleDevice>()
    private val isScanning = AtomicBoolean(false)

    private val gattLock = Any()

    @Volatile
    private var bluetoothGatt: BluetoothGatt? = null

    @Volatile
    private var statusChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var dataChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var controlChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var targetAddress: String? = null

    @Volatile
    private var targetDeviceName: String? = null

    @Volatile
    private var lastAutoConnect: Boolean = true

    private val userInitiatedDisconnect = AtomicBoolean(false)
    private val autoReconnectEnabled = AtomicBoolean(true)
    private val connectAttemptId = AtomicLong(0L)

    private var initJob: Job? = null
    private var rssiJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttemptCount: Int = 0

    init {
        scope.launch {
            for (packet in dataOutbox) {
                _dataPackets.emit(packet)
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach(::handleScanResult)
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "BLE scan failed with errorCode=$errorCode")
            isScanning.set(false)
            if (_connectionState.value is BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
        }
    }

    override fun startScan() {
        if (!BlePermissionHelper.hasScanPermission(appContext)) {
            Log.w(TAG, "startScan ignored: missing BLE scan permission")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Log.w(TAG, "startScan ignored: Bluetooth adapter unavailable or disabled")
            if (_connectionState.value is BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            Log.w(TAG, "startScan ignored: BluetoothLeScanner unavailable")
            return
        }
        if (!isScanning.compareAndSet(false, true)) {
            return
        }

        synchronized(scanLock) {
            discoveredMap.clear()
            _discoveredDevices.value = emptyList()
        }

        if (_connectionState.value is BleConnectionState.Disconnected) {
            _connectionState.value = BleConnectionState.Scanning
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleUuids.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val started = startLeScanSafely(scanner, listOf(filter), settings)
        if (!started) {
            isScanning.set(false)
            if (_connectionState.value is BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
        }
    }

    override fun stopScan() {
        if (!isScanning.getAndSet(false)) {
            return
        }
        if (BlePermissionHelper.hasScanPermission(appContext) && bluetoothAdapter?.isEnabled == true) {
            stopLeScanSafely(bluetoothAdapter?.bluetoothLeScanner)
        }
        if (_connectionState.value is BleConnectionState.Scanning) {
            _connectionState.value = BleConnectionState.Disconnected
        }
    }

    override fun connect(address: String, autoConnect: Boolean) {
        userInitiatedDisconnect.set(false)
        connectInternal(address = address, autoConnect = autoConnect, resetRetryCount = true)
    }

    override fun disconnect() {
        userInitiatedDisconnect.set(true)
        stopScan()
        synchronized(gattLock) {
            connectAttemptId.incrementAndGet()
            reconnectJob?.cancel()
            reconnectJob = null
            initJob?.cancel()
            initJob = null
            rssiJob?.cancel()
            rssiJob = null
            operationQueue.cancelAll(GattDisconnectedException("Disconnected by user"))
            closeGattLocked()
            _mtu.value = DEFAULT_ATT_MTU
            _rssi.value = null
            _connectionState.value = BleConnectionState.Disconnected
        }
    }

    override fun setAutoReconnect(enabled: Boolean) {
        autoReconnectEnabled.set(enabled)
        if (!enabled) {
            synchronized(gattLock) {
                reconnectJob?.cancel()
                reconnectJob = null
            }
        }
    }

    override suspend fun readStatus(): Result<ByteArray> {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) {
            return Result.failure(SecurityException("Missing BLUETOOTH_CONNECT permission"))
        }
        val gatt: BluetoothGatt?
        val char: BluetoothGattCharacteristic?
        synchronized(gattLock) {
            gatt = bluetoothGatt
            char = statusChar
        }
        if (gatt == null || char == null || !_connectionState.value.isConnected) {
            return Result.failure(IllegalStateException("BLE GATT client is not connected"))
        }
        return operationQueue.readCharacteristic(
            tag = BleUuids.STATUS_CHAR_UUID,
            timeoutMs = GATT_OP_TIMEOUT_MS,
        ) {
            readCharacteristicSafely(gatt, char)
        }
    }

    override suspend fun writeControl(payload: ByteArray): Result<Unit> {
        if (payload.isEmpty()) {
            return Result.failure(IllegalArgumentException("Control payload must not be empty"))
        }
        if (!BlePermissionHelper.hasConnectPermission(appContext)) {
            return Result.failure(SecurityException("Missing BLUETOOTH_CONNECT permission"))
        }
        val gatt: BluetoothGatt?
        val char: BluetoothGattCharacteristic?
        synchronized(gattLock) {
            gatt = bluetoothGatt
            char = controlChar
        }
        if (gatt == null || char == null || !_connectionState.value.isConnected) {
            return Result.failure(IllegalStateException("BLE GATT client is not connected"))
        }
        val copy = payload.copyOf()
        return operationQueue.writeCharacteristic(
            tag = BleUuids.CONTROL_CHAR_UUID,
            timeoutMs = GATT_OP_TIMEOUT_MS,
        ) {
            writeCharacteristicCompat(gatt, char, copy)
        }
    }

    fun release() {
        disconnect()
        dataOutbox.close()
        scope.cancel()
    }

    private fun connectInternal(
        address: String,
        autoConnect: Boolean,
        resetRetryCount: Boolean,
    ) {
        val normalizedAddress = address.trim().uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(normalizedAddress)) {
            Log.e(TAG, "Invalid Bluetooth address: '$address'")
            _connectionState.value = BleConnectionState.Disconnected
            return
        }

        stopScan()

        val adapter = bluetoothAdapter
        if (!BlePermissionHelper.hasConnectPermission(appContext) ||
            adapter == null ||
            !adapter.isEnabled
        ) {
            Log.w(TAG, "connect ignored: missing permission or Bluetooth adapter unavailable/disabled")
            _connectionState.value = BleConnectionState.Disconnected
            return
        }

        val attemptId: Long
        synchronized(gattLock) {
            reconnectJob?.cancel()
            reconnectJob = null
            initJob?.cancel()
            initJob = null
            rssiJob?.cancel()
            rssiJob = null
            attemptId = connectAttemptId.incrementAndGet()
            closeGattLocked()
            operationQueue.cancelAll(GattDisconnectedException("New connection requested"))
            targetAddress = normalizedAddress
            lastAutoConnect = autoConnect
            if (resetRetryCount) {
                reconnectAttemptCount = 0
            }
        }

        val device = try {
            adapter.getRemoteDevice(normalizedAddress)
        } catch (iae: IllegalArgumentException) {
            Log.e(TAG, "Failed to resolve remote device for $normalizedAddress", iae)
            _connectionState.value = BleConnectionState.Disconnected
            return
        }

        val resolvedName = discoveredMapName(normalizedAddress) ?: getDeviceNameSafely(device)
        targetDeviceName = resolvedName
        _connectionState.value = BleConnectionState.Connecting(
            deviceName = resolvedName,
            address = normalizedAddress,
        )

        val gatt = connectGattSafely(device, autoConnect, createGattCallback(attemptId))
        var staleOrNull = false
        synchronized(gattLock) {
            if (gatt == null || attemptId != connectAttemptId.get()) {
                staleOrNull = true
                if (attemptId == connectAttemptId.get()) {
                    _connectionState.value = BleConnectionState.Disconnected
                }
            } else {
                bluetoothGatt = gatt
            }
        }
        if (staleOrNull && gatt != null) {
            closeSpecificGattSafely(gatt)
        }
    }

    private fun createGattCallback(attemptId: Long): BluetoothGattCallback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                var shouldHandle = true
                synchronized(gattLock) {
                    if (attemptId != connectAttemptId.get()) {
                        shouldHandle = false
                    } else if (bluetoothGatt == null) {
                        bluetoothGatt = gatt
                    } else if (bluetoothGatt !== gatt) {
                        shouldHandle = false
                    }
                }
                if (!shouldHandle) {
                    closeSpecificGattSafely(gatt)
                    return
                }

                if (status == BluetoothGatt.GATT_SUCCESS &&
                    newState == BluetoothProfile.STATE_CONNECTED
                ) {
                    runPostConnectInit(gatt, attemptId)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED ||
                    status != BluetoothGatt.GATT_SUCCESS
                ) {
                    handleGattDisconnected(
                        attemptId = attemptId,
                        gatt = gatt,
                        status = status,
                        allowReconnect = true,
                    )
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (!isAttemptCurrent(attemptId, gatt)) return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    _mtu.value = mtu
                }
                operationQueue.completeActiveWithStatus(
                    type = GattOperationType.REQUEST_MTU,
                    status = status,
                    value = mtu,
                )
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (!isAttemptCurrent(attemptId, gatt)) return
                operationQueue.completeActiveWithStatus(
                    type = GattOperationType.DISCOVER_SERVICES,
                    status = status,
                    value = Unit,
                )
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                if (!isAttemptCurrent(attemptId, gatt)) return
                operationQueue.completeActiveWithStatus(
                    type = GattOperationType.WRITE_DESCRIPTOR,
                    status = status,
                    value = Unit,
                    tag = descriptor.characteristic?.uuid,
                )
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (!isAttemptCurrent(attemptId, gatt)) return
                operationQueue.completeActiveWithStatus(
                    type = GattOperationType.WRITE_CHARACTERISTIC,
                    status = status,
                    value = Unit,
                    tag = characteristic.uuid,
                )
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                handleCharacteristicRead(
                    attemptId = attemptId,
                    gatt = gatt,
                    uuid = characteristic.uuid,
                    copy = value.copyOf(),
                    status = status,
                )
            }

            @Deprecated("Deprecated in Java")
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
                val copy = characteristic.value?.copyOf() ?: ByteArray(0)
                handleCharacteristicRead(
                    attemptId = attemptId,
                    gatt = gatt,
                    uuid = characteristic.uuid,
                    copy = copy,
                    status = status,
                )
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                handleCharacteristicChanged(
                    attemptId = attemptId,
                    gatt = gatt,
                    uuid = characteristic.uuid,
                    copy = value.copyOf(),
                )
            }

            @Deprecated("Deprecated in Java")
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
                val copy = characteristic.value?.copyOf() ?: return
                handleCharacteristicChanged(
                    attemptId = attemptId,
                    gatt = gatt,
                    uuid = characteristic.uuid,
                    copy = copy,
                )
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                if (!isAttemptCurrent(attemptId, gatt)) return
                operationQueue.completeActiveWithStatus(
                    type = GattOperationType.READ_REMOTE_RSSI,
                    status = status,
                    value = rssi,
                )
            }
        }

    private fun handleCharacteristicRead(
        attemptId: Long,
        gatt: BluetoothGatt,
        uuid: java.util.UUID,
        copy: ByteArray,
        status: Int,
    ) {
        if (!isAttemptCurrent(attemptId, gatt)) return
        operationQueue.completeActiveWithStatus(
            type = GattOperationType.READ_CHARACTERISTIC,
            status = status,
            value = copy,
            tag = uuid,
        )
    }

    private fun handleCharacteristicChanged(
        attemptId: Long,
        gatt: BluetoothGatt,
        uuid: java.util.UUID,
        copy: ByteArray,
    ) {
        if (!isAttemptCurrent(attemptId, gatt)) return
        when (uuid) {
            BleUuids.STATUS_CHAR_UUID -> _statusPackets.tryEmit(copy)
            BleUuids.DATA_CHAR_UUID -> dataOutbox.trySend(copy)
        }
    }

    private fun runPostConnectInit(gatt: BluetoothGatt, attemptId: Long) {
        synchronized(gattLock) {
            if (!isAttemptCurrent(attemptId, gatt)) return
            initJob?.cancel()
            rssiJob?.cancel()
            rssiJob = null
            initJob = scope.launch {
                try {
                    // 1. Request MTU 247 (non-fatal if platform declines/overrides on Android 14+)
                    val mtuResult = operationQueue.requestMtu(timeoutMs = GATT_OP_TIMEOUT_MS) {
                        requestMtuSafely(gatt, BleUuids.TARGET_MTU)
                    }
                    mtuResult.onSuccess { negotiatedMtu ->
                        _mtu.value = negotiatedMtu
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.w(TAG, "requestMtu(${BleUuids.TARGET_MTU}) failed; continuing: ${err.message}")
                    }
                    if (!isAttemptCurrent(attemptId, gatt)) return@launch

                    // 2. Discover GATT services
                    val discoverResult = operationQueue.discoverServices(
                        timeoutMs = DISCOVER_SERVICES_TIMEOUT_MS,
                    ) {
                        discoverServicesSafely(gatt)
                    }
                    if (discoverResult.isFailure) {
                        val err = discoverResult.exceptionOrNull()
                        if (err is CancellationException) throw err
                        Log.e(TAG, "discoverServices failed: ${err?.message}")
                        handleGattDisconnected(attemptId, gatt, status = -1, allowReconnect = true)
                        return@launch
                    }
                    if (!isAttemptCurrent(attemptId, gatt)) return@launch

                    val service = gatt.getService(BleUuids.SERVICE_UUID)
                    val resolvedStatus = service?.getCharacteristic(BleUuids.STATUS_CHAR_UUID)
                    val resolvedData = service?.getCharacteristic(BleUuids.DATA_CHAR_UUID)
                    val resolvedControl = service?.getCharacteristic(BleUuids.CONTROL_CHAR_UUID)
                    if (service == null || resolvedStatus == null || resolvedData == null || resolvedControl == null) {
                        Log.e(TAG, "Peripheral missing required Smart Frisbee GATT service or characteristics")
                        handleGattDisconnected(attemptId, gatt, status = -1, allowReconnect = false)
                        return@launch
                    }

                    synchronized(gattLock) {
                        if (!isAttemptCurrent(attemptId, gatt)) return@launch
                        statusChar = resolvedStatus
                        dataChar = resolvedData
                        controlChar = resolvedControl
                    }

                    // 3. Sequentially enable STATUS CCCD (0x2902)
                    val statusCccdResult = enableNotifications(gatt, resolvedStatus)
                    if (statusCccdResult.isFailure) {
                        val err = statusCccdResult.exceptionOrNull()
                        if (err is CancellationException) throw err
                        Log.e(TAG, "Failed to enable STATUS CCCD: ${err?.message}")
                        handleGattDisconnected(attemptId, gatt, status = -1, allowReconnect = true)
                        return@launch
                    }
                    if (!isAttemptCurrent(attemptId, gatt)) return@launch

                    // 4. Sequentially enable DATA CCCD (0x2902)
                    val dataCccdResult = enableNotifications(gatt, resolvedData)
                    if (dataCccdResult.isFailure) {
                        val err = dataCccdResult.exceptionOrNull()
                        if (err is CancellationException) throw err
                        Log.e(TAG, "Failed to enable DATA CCCD: ${err?.message}")
                        handleGattDisconnected(attemptId, gatt, status = -1, allowReconnect = true)
                        return@launch
                    }
                    if (!isAttemptCurrent(attemptId, gatt)) return@launch

                    // 5. Read initial STATUS once immediately
                    val initialStatusResult = operationQueue.readCharacteristic(
                        tag = BleUuids.STATUS_CHAR_UUID,
                        timeoutMs = GATT_OP_TIMEOUT_MS,
                    ) {
                        readCharacteristicSafely(gatt, resolvedStatus)
                    }
                    val initialStatusBytes = initialStatusResult.getOrElse { err ->
                        if (err is CancellationException) throw err
                        Log.e(TAG, "Initial STATUS read failed: ${err.message}")
                        handleGattDisconnected(attemptId, gatt, status = -1, allowReconnect = true)
                        return@launch
                    }

                    val connectedAddress: String
                    val connectedName: String?
                    synchronized(gattLock) {
                        if (!isAttemptCurrent(attemptId, gatt)) return@launch
                        reconnectAttemptCount = 0
                        connectedAddress = targetAddress ?: ""
                        connectedName = targetDeviceName
                        _connectionState.value = BleConnectionState.Connected(
                            deviceName = connectedName,
                            address = connectedAddress,
                        )
                    }
                    _statusPackets.tryEmit(initialStatusBytes)
                    startRssiPolling(attemptId)
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
        }
    }

    private suspend fun enableNotifications(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ): Result<Unit> {
        if (!setCharacteristicNotificationSafely(gatt, characteristic, true)) {
            return Result.failure(
                IllegalStateException("setCharacteristicNotification failed for ${characteristic.uuid}")
            )
        }
        val cccd = characteristic.getDescriptor(BleUuids.CCCD_UUID)
            ?: return Result.failure(
                IllegalStateException("CCCD 0x2902 missing on ${characteristic.uuid}")
            )
        return operationQueue.writeDescriptor(
            tag = characteristic.uuid,
            timeoutMs = GATT_OP_TIMEOUT_MS,
        ) {
            writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }
    }

    private fun startRssiPolling(attemptId: Long) {
        synchronized(gattLock) {
            rssiJob?.cancel()
            rssiJob = scope.launch {
                while (isActive &&
                    attemptId == connectAttemptId.get() &&
                    _connectionState.value.isConnected
                ) {
                    delay(rssiPollIntervalMs)
                    if (!isActive ||
                        attemptId != connectAttemptId.get() ||
                        !_connectionState.value.isConnected
                    ) {
                        break
                    }
                    val gatt = synchronized(gattLock) { bluetoothGatt } ?: break
                    if (!BlePermissionHelper.hasConnectPermission(appContext)) continue
                    val result = operationQueue.readRemoteRssi(timeoutMs = RSSI_OP_TIMEOUT_MS) {
                        readRemoteRssiSafely(gatt)
                    }
                    result.onSuccess { rssiValue ->
                        if (attemptId == connectAttemptId.get() &&
                            _connectionState.value.isConnected
                        ) {
                            _rssi.value = rssiValue
                        }
                    }
                }
            }
        }
    }

    private fun handleGattDisconnected(
        attemptId: Long,
        gatt: BluetoothGatt,
        status: Int,
        allowReconnect: Boolean,
    ) {
        var addressToReconnect: String? = null
        var autoConnectToUse = true
        var backoffMs = reconnectBaseDelayMs

        synchronized(gattLock) {
            if (attemptId != connectAttemptId.get() ||
                (bluetoothGatt != null && bluetoothGatt !== gatt)
            ) {
                return
            }
            connectAttemptId.incrementAndGet()
            initJob?.cancel()
            initJob = null
            rssiJob?.cancel()
            rssiJob = null
            operationQueue.cancelAll(GattDisconnectedException("BLE disconnected (status=$status)"))
            closeGattLocked()
            _mtu.value = DEFAULT_ATT_MTU
            _rssi.value = null
            _connectionState.value = BleConnectionState.Disconnected

            val savedAddress = targetAddress
            if (allowReconnect &&
                autoReconnectEnabled.get() &&
                !userInitiatedDisconnect.get() &&
                savedAddress != null
            ) {
                val shift = reconnectAttemptCount.coerceAtMost(4)
                backoffMs = (reconnectBaseDelayMs * (1L shl shift)).coerceAtMost(reconnectMaxDelayMs)
                reconnectAttemptCount++
                addressToReconnect = savedAddress
                autoConnectToUse = lastAutoConnect
            }
        }

        val reconnectTarget = addressToReconnect
        if (reconnectTarget != null) {
            synchronized(gattLock) {
                reconnectJob?.cancel()
                reconnectJob = scope.launch {
                    delay(backoffMs)
                    if (isActive &&
                        autoReconnectEnabled.get() &&
                        !userInitiatedDisconnect.get()
                    ) {
                        connectInternal(
                            address = reconnectTarget,
                            autoConnect = autoConnectToUse,
                            resetRetryCount = false,
                        )
                    }
                }
            }
        }
    }

    private fun isAttemptCurrent(attemptId: Long, gatt: BluetoothGatt): Boolean =
        attemptId == connectAttemptId.get() && gatt === bluetoothGatt

    private fun handleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address ?: return
        val advName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
        val resolvedName = advName ?: getDeviceNameSafely(device)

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
    }

    private fun discoveredMapName(address: String): String? =
        synchronized(scanLock) {
            discoveredMap[address]?.name
        }

    private fun closeGattLocked() {
        val gatt = bluetoothGatt
        bluetoothGatt = null
        statusChar = null
        dataChar = null
        controlChar = null
        if (gatt != null) {
            closeSpecificGattSafely(gatt)
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeSpecificGattSafely(gatt: BluetoothGatt) {
        if (BlePermissionHelper.hasConnectPermission(appContext)) {
            try {
                gatt.disconnect()
            } catch (_: SecurityException) {
                // Ignored during teardown
            } catch (_: Exception) {
                // Ignored during teardown
            }
        }
        try {
            gatt.close()
        } catch (_: SecurityException) {
            // Ignored during teardown
        } catch (_: Exception) {
            // Ignored during teardown
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLeScanSafely(
        scanner: BluetoothLeScanner,
        filters: List<ScanFilter>,
        settings: ScanSettings,
    ): Boolean {
        if (!BlePermissionHelper.hasScanPermission(appContext)) return false
        return try {
            scanner.startScan(filters, settings, scanCallback)
            true
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException starting BLE scan", se)
            false
        } catch (ise: IllegalStateException) {
            Log.e(TAG, "IllegalStateException starting BLE scan", ise)
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopLeScanSafely(scanner: BluetoothLeScanner?) {
        if (scanner == null || !BlePermissionHelper.hasScanPermission(appContext)) return
        try {
            scanner.stopScan(scanCallback)
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException stopping BLE scan", se)
        } catch (ise: IllegalStateException) {
            Log.w(TAG, "IllegalStateException stopping BLE scan", ise)
        }
    }

    @SuppressLint("MissingPermission")
    private fun getDeviceNameSafely(device: BluetoothDevice): String? {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return null
        return try {
            device.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectGattSafely(
        device: BluetoothDevice,
        autoConnect: Boolean,
        callback: BluetoothGattCallback,
    ): BluetoothGatt? {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return null
        return try {
            device.connectGatt(
                appContext,
                autoConnect,
                callback,
                BluetoothDevice.TRANSPORT_LE,
            )
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException in connectGatt", se)
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestMtuSafely(gatt: BluetoothGatt, mtu: Int): Boolean {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
        return try {
            gatt.requestMtu(mtu)
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun discoverServicesSafely(gatt: BluetoothGatt): Boolean {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
        return try {
            gatt.discoverServices()
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun setCharacteristicNotificationSafely(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        enable: Boolean,
    ): Boolean {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
        return try {
            gatt.setCharacteristicNotification(characteristic, enable)
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun readCharacteristicSafely(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ): Boolean {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
        return try {
            gatt.readCharacteristic(characteristic)
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun readRemoteRssiSafely(gatt: BluetoothGatt): Boolean {
        if (!BlePermissionHelper.hasConnectPermission(appContext)) return false
        return try {
            gatt.readRemoteRssi()
        } catch (_: SecurityException) {
            false
        }
    }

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
        } catch (_: SecurityException) {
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
        } catch (_: SecurityException) {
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
}
