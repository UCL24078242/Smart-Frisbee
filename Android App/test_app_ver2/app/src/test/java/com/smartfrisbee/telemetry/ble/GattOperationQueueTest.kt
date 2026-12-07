package com.smartfrisbee.telemetry.ble

import com.smartfrisbee.telemetry.model.BleUuids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class GattOperationQueueTest {

    @Test
    fun strictSerializationPreventsConcurrentInFlightOperations() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val executionOrder = mutableListOf<Int>()
        val tokens = mutableListOf<Long>()

        val job1 = async {
            queue.enqueue<Int>(GattOperationType.WRITE_CHARACTERISTIC, label = "op1") { token ->
                val count = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { maxOf(it, count) }
                executionOrder.add(1)
                tokens.add(token)
                true
            }
        }
        val job2 = async {
            queue.enqueue<Int>(GattOperationType.WRITE_CHARACTERISTIC, label = "op2") { token ->
                val count = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { maxOf(it, count) }
                executionOrder.add(2)
                tokens.add(token)
                true
            }
        }
        val job3 = async {
            queue.enqueue<Int>(GattOperationType.WRITE_CHARACTERISTIC, label = "op3") { token ->
                val count = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { maxOf(it, count) }
                executionOrder.add(3)
                tokens.add(token)
                true
            }
        }

        runCurrent()
        assertEquals(listOf(1), executionOrder)
        assertEquals(1, inFlight.get())
        assertEquals(2, queue.pendingCount)

        inFlight.decrementAndGet()
        assertTrue(queue.completeSuccess(tokens[0], 101))
        runCurrent()
        assertEquals(listOf(1, 2), executionOrder)
        assertEquals(1, inFlight.get())
        assertEquals(1, queue.pendingCount)

        inFlight.decrementAndGet()
        assertTrue(queue.completeSuccess(tokens[1], 102))
        runCurrent()
        assertEquals(listOf(1, 2, 3), executionOrder)
        assertEquals(1, inFlight.get())
        assertEquals(0, queue.pendingCount)

        inFlight.decrementAndGet()
        assertTrue(queue.completeSuccess(tokens[2], 103))

        assertEquals(101, job1.await().getOrThrow())
        assertEquals(102, job2.await().getOrThrow())
        assertEquals(103, job3.await().getOrThrow())
        assertEquals(1, maxInFlight.get())
        assertNull(queue.activeOperationType)
    }

    @Test
    fun operationTimeoutRejectsActiveOpAndAdvancesToNextQueuedOp() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        var op1Started = false
        var op2Started = false
        var op2Token = -1L

        val job1 = async {
            queue.requestMtu {
                op1Started = true
                true
            }
        }
        val job2 = async {
            queue.discoverServices { token ->
                op2Started = true
                op2Token = token
                true
            }
        }

        runCurrent()
        assertTrue(op1Started)
        assertFalse(op2Started)

        advanceTimeBy(4_999L)
        runCurrent()
        assertFalse(job1.isCompleted)
        assertFalse(op2Started)

        advanceTimeBy(1L)
        runCurrent()
        val result1 = job1.await()
        assertTrue(result1.isFailure)
        assertTrue(result1.exceptionOrNull() is GattOperationTimeoutException)
        assertTrue(op2Started)

        // Op2 timeout budget started only when Op2 became active at t=5000ms
        advanceTimeBy(4_999L)
        runCurrent()
        assertFalse(job2.isCompleted)
        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)

        assertTrue(queue.completeSuccess(op2Token, Unit))
        assertTrue(job2.await().isSuccess)
    }

    @Test
    fun cancelAllOnDisconnectFailsActiveAndQueuedOpsAndAllowsReconnectReuse() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        var op2Initiated = false
        var op3Initiated = false

        val job1 = async { queue.requestMtu { true } }
        val job2 = async {
            queue.discoverServices {
                op2Initiated = true
                true
            }
        }
        val job3 = async {
            queue.writeDescriptor(tag = BleUuids.STATUS_CHAR_UUID) {
                op3Initiated = true
                true
            }
        }

        runCurrent()
        assertEquals(GattOperationType.REQUEST_MTU, queue.activeOperationType)
        assertEquals(2, queue.pendingCount)

        queue.cancelAll(GattDisconnectedException("link lost"))
        runCurrent()

        val r1 = job1.await()
        val r2 = job2.await()
        val r3 = job3.await()
        assertTrue(r1.exceptionOrNull() is GattDisconnectedException)
        assertTrue(r2.exceptionOrNull() is GattDisconnectedException)
        assertTrue(r3.exceptionOrNull() is GattDisconnectedException)
        assertFalse(op2Initiated)
        assertFalse(op3Initiated)
        assertNull(queue.activeOperationType)
        assertEquals(0, queue.pendingCount)

        // Reusable across reconnect
        var op4Token = -1L
        val job4 = async {
            queue.requestMtu { token ->
                op4Token = token
                true
            }
        }
        runCurrent()
        assertTrue(queue.completeSuccess(op4Token, 247))
        assertEquals(247, job4.await().getOrThrow())
    }

    @Test
    fun staleTokenAndDoubleCompletionCannotCompleteNewerOp() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        assertFalse(queue.completeSuccess(999L, Unit))

        var token1 = -1L
        var token2 = -1L

        val job1 = async {
            queue.requestMtu { t ->
                token1 = t
                true
            }
        }
        val job2 = async {
            queue.requestMtu { t ->
                token2 = t
                true
            }
        }

        runCurrent()
        assertTrue(queue.completeSuccess(token1, 185))
        assertFalse(queue.completeSuccess(token1, 247))
        runCurrent()

        assertEquals(185, job1.await().getOrThrow())
        assertEquals(GattOperationType.REQUEST_MTU, queue.activeOperationType)
        assertEquals(token2, queue.activeToken)

        assertTrue(queue.completeSuccess(token2, 247))
        assertEquals(247, job2.await().getOrThrow())

        // Timeout stale token isolation
        var staleToken = -1L
        var freshToken = -1L
        val timedOutJob = async {
            queue.requestMtu { t ->
                staleToken = t
                true
            }
        }
        val activeJob = async {
            queue.requestMtu { t ->
                freshToken = t
                true
            }
        }
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue(timedOutJob.await().exceptionOrNull() is GattOperationTimeoutException)

        assertFalse(queue.completeSuccess(staleToken, 100))
        assertEquals(freshToken, queue.activeToken)
        assertTrue(queue.completeSuccess(freshToken, 247))
        assertEquals(247, activeJob.await().getOrThrow())
    }

    @Test
    fun completeActiveValidatesTypeAndTagAgainstStaleOrMismatchedCallbacks() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        val expectedPayload = byteArrayOf(0x03, 0x06, 0x01, 0x00)

        val readJob = async {
            queue.readCharacteristic(tag = BleUuids.STATUS_CHAR_UUID) { true }
        }
        runCurrent()

        assertFalse(
            queue.completeActiveSuccess(
                type = GattOperationType.WRITE_CHARACTERISTIC,
                tag = BleUuids.STATUS_CHAR_UUID,
                value = Unit,
            )
        )
        assertFalse(
            queue.completeActiveSuccess(
                type = GattOperationType.READ_CHARACTERISTIC,
                tag = BleUuids.DATA_CHAR_UUID,
                value = byteArrayOf(0x01),
            )
        )
        assertTrue(
            queue.completeActiveSuccess(
                type = GattOperationType.READ_CHARACTERISTIC,
                tag = BleUuids.STATUS_CHAR_UUID,
                value = expectedPayload,
            )
        )
        assertArrayEquals(expectedPayload, readJob.await().getOrThrow())

        val failedWriteJob = async {
            queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) { true }
        }
        runCurrent()
        assertTrue(
            queue.completeActiveWithStatus(
                type = GattOperationType.WRITE_CHARACTERISTIC,
                status = 133,
                value = Unit,
                tag = BleUuids.CONTROL_CHAR_UUID,
            )
        )
        val writeFailure = failedWriteJob.await().exceptionOrNull()
        assertTrue(writeFailure is GattOperationFailedException)
        assertEquals(133, (writeFailure as GattOperationFailedException).status)
    }

    @Test
    fun sequentialMixedPostConnectGattOperations() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        val steps = mutableListOf<String>()
        val statusBytes = ByteArray(12) { it.toByte() }

        val sequenceJob = async {
            val mtuRes = queue.requestMtu {
                steps.add("mtu")
                true
            }
            val discoverRes = queue.discoverServices {
                steps.add("discover")
                true
            }
            val statusCccdRes = queue.writeDescriptor(tag = BleUuids.STATUS_CHAR_UUID) {
                steps.add("status_cccd")
                true
            }
            val dataCccdRes = queue.writeDescriptor(tag = BleUuids.DATA_CHAR_UUID) {
                steps.add("data_cccd")
                true
            }
            val readStatusRes = queue.readCharacteristic(tag = BleUuids.STATUS_CHAR_UUID) {
                steps.add("read_status")
                true
            }
            val writeControlRes = queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) {
                steps.add("write_control")
                true
            }
            listOf(
                mtuRes.getOrThrow(),
                discoverRes.getOrThrow(),
                statusCccdRes.getOrThrow(),
                dataCccdRes.getOrThrow(),
                readStatusRes.getOrThrow(),
                writeControlRes.getOrThrow(),
            )
        }

        runCurrent()
        assertEquals(listOf("mtu"), steps)
        assertTrue(queue.completeActiveWithStatus(GattOperationType.REQUEST_MTU, 0, 247))

        runCurrent()
        assertEquals(listOf("mtu", "discover"), steps)
        assertTrue(queue.completeActiveWithStatus(GattOperationType.DISCOVER_SERVICES, 0, Unit))

        runCurrent()
        assertEquals(listOf("mtu", "discover", "status_cccd"), steps)
        assertTrue(
            queue.completeActiveWithStatus(
                GattOperationType.WRITE_DESCRIPTOR,
                0,
                Unit,
                tag = BleUuids.STATUS_CHAR_UUID,
            )
        )

        runCurrent()
        assertEquals(listOf("mtu", "discover", "status_cccd", "data_cccd"), steps)
        assertTrue(
            queue.completeActiveWithStatus(
                GattOperationType.WRITE_DESCRIPTOR,
                0,
                Unit,
                tag = BleUuids.DATA_CHAR_UUID,
            )
        )

        runCurrent()
        assertEquals(listOf("mtu", "discover", "status_cccd", "data_cccd", "read_status"), steps)
        assertTrue(
            queue.completeActiveWithStatus(
                GattOperationType.READ_CHARACTERISTIC,
                0,
                statusBytes,
                tag = BleUuids.STATUS_CHAR_UUID,
            )
        )

        runCurrent()
        assertEquals(
            listOf("mtu", "discover", "status_cccd", "data_cccd", "read_status", "write_control"),
            steps,
        )
        assertTrue(
            queue.completeActiveWithStatus(
                GattOperationType.WRITE_CHARACTERISTIC,
                0,
                Unit,
                tag = BleUuids.CONTROL_CHAR_UUID,
            )
        )

        val results = sequenceJob.await()
        assertEquals(247, results[0])
        assertArrayEquals(statusBytes, results[4] as ByteArray)
        assertNull(queue.activeOperationType)
    }

    @Test
    fun initiationFalseAndThrownExceptionFailOnlyCurrentOpAndAdvanceQueue() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )
        var token2 = -1L
        var token4 = -1L

        val job1 = async { queue.requestMtu { false } }
        val job2 = async {
            queue.discoverServices { token ->
                token2 = token
                true
            }
        }
        val job3 = async {
            queue.writeCharacteristic { throw IllegalStateException("GATT dead") }
        }
        val job4 = async {
            queue.readRemoteRssi { token ->
                token4 = token
                true
            }
        }

        runCurrent()
        val res1 = job1.await()
        assertTrue(res1.exceptionOrNull() is GattOperationInitiationException)

        assertEquals(GattOperationType.DISCOVER_SERVICES, queue.activeOperationType)
        assertTrue(queue.completeSuccess(token2, Unit))
        runCurrent()

        assertTrue(job2.await().isSuccess)
        val res3 = job3.await()
        assertTrue(res3.exceptionOrNull() is IllegalStateException)

        assertEquals(GattOperationType.READ_REMOTE_RSSI, queue.activeOperationType)
        assertTrue(queue.completeSuccess(token4, -58))
        assertEquals(-58, job4.await().getOrThrow())
    }

    @Test
    fun callerCancellationRethrowsCancellationExceptionAndUnblocksQueuedOps() = runTest {
        val queue = GattOperationQueue(
            defaultTimeoutMs = 5_000L,
            fallbackDispatcher = StandardTestDispatcher(testScheduler),
        )

        // (a) Cancel queued op2 before op1 completes
        var op1Token = -1L
        var op2Initiated = false
        var op3Token = -1L

        val op1Job = async {
            queue.requestMtu { t ->
                op1Token = t
                true
            }
        }
        var op2Cancelled = false
        val op2Job = launch {
            try {
                queue.discoverServices {
                    op2Initiated = true
                    true
                }
            } catch (ce: CancellationException) {
                op2Cancelled = true
                throw ce
            }
        }
        val op3Job = async {
            queue.readRemoteRssi { t ->
                op3Token = t
                true
            }
        }

        runCurrent()
        op2Job.cancel()
        runCurrent()
        assertTrue(op2Cancelled)
        assertFalse(op2Initiated)

        assertTrue(queue.completeSuccess(op1Token, 247))
        runCurrent()
        assertEquals(247, op1Job.await().getOrThrow())
        assertFalse(op2Initiated)

        assertEquals(GattOperationType.READ_REMOTE_RSSI, queue.activeOperationType)
        assertTrue(queue.completeSuccess(op3Token, -61))
        assertEquals(-61, op3Job.await().getOrThrow())

        // (b) Cancel active op -> fallback timeout advances queue to next op
        var nextOpToken = -1L
        var activeCancelled = false
        val activeJob = launch {
            try {
                queue.writeCharacteristic(tag = BleUuids.CONTROL_CHAR_UUID) { true }
            } catch (ce: CancellationException) {
                activeCancelled = true
                throw ce
            }
        }
        val queuedAfterActiveJob = async {
            queue.readRemoteRssi { t ->
                nextOpToken = t
                true
            }
        }

        runCurrent()
        activeJob.cancel()
        runCurrent()
        assertTrue(activeCancelled)
        assertEquals(GattOperationType.WRITE_CHARACTERISTIC, queue.activeOperationType)

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(GattOperationType.READ_REMOTE_RSSI, queue.activeOperationType)
        assertTrue(queue.completeSuccess(nextOpToken, -64))
        assertEquals(-64, queuedAfterActiveJob.await().getOrThrow())
    }
}
