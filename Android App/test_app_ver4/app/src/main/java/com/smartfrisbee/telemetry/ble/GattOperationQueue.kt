package com.smartfrisbee.telemetry.ble

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class GattOperationType {
    REQUEST_MTU,
    DISCOVER_SERVICES,
    WRITE_DESCRIPTOR,
    READ_CHARACTERISTIC,
    WRITE_CHARACTERISTIC,
    READ_REMOTE_RSSI,
}

class GattOperationTimeoutException(
    val operationType: GattOperationType,
    val operationName: String,
    val timeoutMs: Long,
) : RuntimeException("GATT operation '$operationName' ($operationType) timed out after ${timeoutMs}ms")

class GattOperationInitiationException(
    val operationType: GattOperationType,
    val operationName: String,
    message: String = "Failed to initiate GATT operation '$operationName' ($operationType)",
) : RuntimeException(message)

class GattOperationFailedException(
    val operationType: GattOperationType,
    val operationName: String,
    val status: Int,
    message: String = "GATT operation '$operationName' ($operationType) failed with status=$status",
) : RuntimeException(message)

class GattDisconnectedException(
    message: String = "BLE GATT connection closed",
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class GattOperationQueue(
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    fallbackDispatcher: CoroutineDispatcher = Dispatchers.Default,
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
        var settledResult: Result<T>? = null
        var callerCancelled: Boolean = false
        var fallbackTimeoutJob: Job? = null
    }

    private val stateLock = Any()
    private var nextToken: Long = 1L
    private var activeOp: PendingOp<*>? = null
    private val pendingQueue = ArrayDeque<PendingOp<*>>()
    private val fallbackScope = CoroutineScope(SupervisorJob() + fallbackDispatcher)

    val activeOperationType: GattOperationType?
        get() = synchronized(stateLock) { activeOp?.type }

    val activeToken: Long?
        get() = synchronized(stateLock) { activeOp?.token }

    val pendingCount: Int
        get() = synchronized(stateLock) { pendingQueue.size }

    suspend fun <T> enqueue(
        type: GattOperationType,
        label: String = type.name,
        tag: Any? = null,
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<T> {
        require(timeoutMs > 0L) {
            "timeoutMs must be > 0, got $timeoutMs"
        }

        val actualOp: PendingOp<T>
        val shouldStartImmediately: Boolean
        synchronized(stateLock) {
            val token = nextToken++
            actualOp = PendingOp(
                token = token,
                type = type,
                label = label,
                tag = tag,
                timeoutMs = timeoutMs,
                initiate = initiate,
            )
            if (activeOp == null) {
                activeOp = actualOp
                shouldStartImmediately = true
            } else {
                pendingQueue.addLast(actualOp)
                shouldStartImmediately = false
            }
        }

        if (shouldStartImmediately) {
            driveStartLoop(actualOp)
        }

        return try {
            val started = actualOp.startedSignal.await()
            if (!started) {
                actualOp.resultDeferred.await()
            } else {
                val timedResult = withTimeoutOrNull(timeoutMs) {
                    actualOp.resultDeferred.await()
                }
                timedResult ?: handleOperationTimeout(actualOp)
            }
        } catch (ce: CancellationException) {
            handleCallerCancellation(actualOp, ce)
            throw ce
        }
    }

    suspend fun requestMtu(
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<Int> = enqueue(
        type = GattOperationType.REQUEST_MTU,
        label = "requestMtu",
        tag = null,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    suspend fun discoverServices(
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<Unit> = enqueue(
        type = GattOperationType.DISCOVER_SERVICES,
        label = "discoverServices",
        tag = null,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    suspend fun writeDescriptor(
        tag: Any? = null,
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<Unit> = enqueue(
        type = GattOperationType.WRITE_DESCRIPTOR,
        label = "writeDescriptor",
        tag = tag,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    suspend fun readCharacteristic(
        tag: Any? = null,
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<ByteArray> = enqueue(
        type = GattOperationType.READ_CHARACTERISTIC,
        label = "readCharacteristic",
        tag = tag,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    suspend fun writeCharacteristic(
        tag: Any? = null,
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<Unit> = enqueue(
        type = GattOperationType.WRITE_CHARACTERISTIC,
        label = "writeCharacteristic",
        tag = tag,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    suspend fun readRemoteRssi(
        timeoutMs: Long = defaultTimeoutMs,
        initiate: (token: Long) -> Boolean,
    ): Result<Int> = enqueue(
        type = GattOperationType.READ_REMOTE_RSSI,
        label = "readRemoteRssi",
        tag = null,
        timeoutMs = timeoutMs,
        initiate = initiate,
    )

    fun <T> complete(token: Long, result: Result<T>): Boolean {
        val nextToStart: PendingOp<*>?
        synchronized(stateLock) {
            val op = activeOp ?: return false
            if (op.settled || op.token != token) {
                return false
            }
            @Suppress("UNCHECKED_CAST")
            settleActiveOpLocked(op as PendingOp<T>, result)
            nextToStart = advanceQueueLocked()
        }
        if (nextToStart != null) {
            driveStartLoop(nextToStart)
        }
        return true
    }

    fun <T> completeSuccess(token: Long, value: T): Boolean =
        complete(token, Result.success(value))

    fun completeFailure(token: Long, error: Throwable): Boolean =
        complete<Any?>(token, Result.failure(error))

    fun <T> completeActive(
        type: GattOperationType,
        tag: Any? = null,
        result: Result<T>,
    ): Boolean {
        val nextToStart: PendingOp<*>?
        synchronized(stateLock) {
            val op = activeOp ?: return false
            if (op.settled || op.type != type) {
                return false
            }
            if (tag != null && op.tag != null && op.tag != tag) {
                return false
            }
            @Suppress("UNCHECKED_CAST")
            settleActiveOpLocked(op as PendingOp<T>, result)
            nextToStart = advanceQueueLocked()
        }
        if (nextToStart != null) {
            driveStartLoop(nextToStart)
        }
        return true
    }

    fun <T> completeActiveSuccess(
        type: GattOperationType,
        tag: Any? = null,
        value: T,
    ): Boolean = completeActive(type, tag, Result.success(value))

    fun completeActiveFailure(
        type: GattOperationType,
        tag: Any? = null,
        error: Throwable,
    ): Boolean = completeActive<Any?>(type, tag, Result.failure(error))

    fun <T> completeActiveWithStatus(
        type: GattOperationType,
        status: Int,
        value: T,
        tag: Any? = null,
    ): Boolean {
        val nextToStart: PendingOp<*>?
        synchronized(stateLock) {
            val op = activeOp ?: return false
            if (op.settled || op.type != type) {
                return false
            }
            if (tag != null && op.tag != null && op.tag != tag) {
                return false
            }
            val result: Result<T> = if (status == GATT_SUCCESS) {
                Result.success(value)
            } else {
                Result.failure(GattOperationFailedException(type, op.label, status))
            }
            @Suppress("UNCHECKED_CAST")
            settleActiveOpLocked(op as PendingOp<T>, result)
            nextToStart = advanceQueueLocked()
        }
        if (nextToStart != null) {
            driveStartLoop(nextToStart)
        }
        return true
    }

    fun cancelAll(reason: Throwable = GattDisconnectedException()) {
        synchronized(stateLock) {
            val current = activeOp
            activeOp = null
            val queued = pendingQueue.toList()
            pendingQueue.clear()

            if (current != null && !current.settled) {
                settleOpFailureLocked(current, reason)
                current.startedSignal.complete(false)
            }
            for (q in queued) {
                if (!q.settled) {
                    settleOpFailureLocked(q, reason)
                    q.startedSignal.complete(false)
                }
            }
        }
    }

    private fun driveStartLoop(initialOp: PendingOp<*>) {
        var current: PendingOp<*>? = initialOp
        while (current != null) {
            val op = current
            val cancelledBeforeStart = synchronized(stateLock) {
                if (op.callerCancelled && activeOp === op && !op.settled) {
                    settleOpFailureLocked(op, CancellationException("Cancelled before GATT initiation"))
                    activeOp = null
                    op.startedSignal.complete(false)
                    current = advanceQueueLocked()
                    true
                } else {
                    false
                }
            }
            if (cancelledBeforeStart) continue

            var initiated = false
            var thrown: Throwable? = null
            try {
                initiated = op.initiate(op.token)
            } catch (t: Throwable) {
                thrown = t
            }

            synchronized(stateLock) {
                if (initiated && thrown == null) {
                    op.startedSignal.complete(true)
                    current = null
                } else {
                    val failure = thrown ?: GattOperationInitiationException(op.type, op.label)
                    if (activeOp === op && !op.settled) {
                        settleOpFailureLocked(op, failure)
                        activeOp = null
                        op.startedSignal.complete(false)
                        current = advanceQueueLocked()
                    } else {
                        op.startedSignal.complete(false)
                        current = null
                    }
                }
            }
        }
    }

    private fun <T> handleOperationTimeout(op: PendingOp<T>): Result<T> {
        val nextToStart: PendingOp<*>?
        val finalResult: Result<T>
        synchronized(stateLock) {
            if (activeOp === op && !op.settled) {
                val timeoutError = GattOperationTimeoutException(op.type, op.label, op.timeoutMs)
                settleActiveOpLocked(op, Result.failure(timeoutError))
                nextToStart = advanceQueueLocked()
                finalResult = Result.failure(timeoutError)
            } else {
                nextToStart = null
                finalResult = op.settledResult
                    ?: Result.failure(GattOperationTimeoutException(op.type, op.label, op.timeoutMs))
            }
        }
        if (nextToStart != null) {
            driveStartLoop(nextToStart)
        }
        return finalResult
    }

    private fun <T> handleCallerCancellation(op: PendingOp<T>, ce: CancellationException) {
        synchronized(stateLock) {
            if (pendingQueue.remove(op)) {
                settleOpFailureLocked(op, ce)
                op.startedSignal.complete(false)
            } else if (activeOp === op && !op.settled) {
                op.callerCancelled = true
                if (op.fallbackTimeoutJob == null) {
                    op.fallbackTimeoutJob = fallbackScope.launch {
                        delay(op.timeoutMs)
                        handleOperationTimeout(op)
                    }
                }
            }
        }
    }

    private fun <T> settleActiveOpLocked(op: PendingOp<T>, result: Result<T>) {
        op.settled = true
        op.settledResult = result
        op.fallbackTimeoutJob?.cancel()
        op.fallbackTimeoutJob = null
        activeOp = null
        op.resultDeferred.complete(result)
    }

    @Suppress("UNCHECKED_CAST")
    private fun settleOpFailureLocked(op: PendingOp<*>, error: Throwable) {
        val typed = op as PendingOp<Any?>
        typed.settled = true
        val failure = Result.failure<Any?>(error)
        typed.settledResult = failure
        typed.fallbackTimeoutJob?.cancel()
        typed.fallbackTimeoutJob = null
        typed.resultDeferred.complete(failure)
    }

    private fun advanceQueueLocked(): PendingOp<*>? {
        val next = pendingQueue.removeFirstOrNull()
        if (next != null) {
            activeOp = next
        }
        return next
    }
}
