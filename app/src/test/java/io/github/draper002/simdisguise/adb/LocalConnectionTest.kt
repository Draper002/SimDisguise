package io.github.draper002.simdisguise.adb

import io.github.draper002.simdisguise.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalConnectionTest {
    private class Fake(scope: CoroutineScope, wifiPort: Int? = null) {
        val callbacks = mutableListOf<(Int?) -> Unit>()
        var stops = 0
        val connection = LocalConnection(scope, 5, 15) { wifi, change ->
            callbacks.add(change)
            if (wifi && wifiPort != null) change(wifiPort)
            val stop: () -> Unit = { stops++ }
            stop
        }
    }

    @Test fun pairingCanResolveAfterSubmitAndCannotReviveAfterStop() = runBlocking {
        val fake = Fake(this)
        val link = fake.connection
        link.start()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { link.awaitCurrent() }
        assertFalse(waiting.isCompleted)
        val resolved = fake.callbacks.last()
        resolved(44001)
        assertEquals(44001, waiting.await())
        assertTrue(link.stillCurrent(44001))
        link.stop()
        resolved(44001)
        assertFalse(link.stillCurrent(44001))
        assertEquals(fake.callbacks.size, fake.stops)
    }

    @Test fun delayedWifiResolutionOnlyUsesTheNewSession() = runBlocking {
        val fake = Fake(this, 44001)
        val link = fake.connection
        link.start()
        assertEquals(44001, link.awaitCurrent())
        fake.callbacks.first()(12345)
        assertTrue(link.stillCurrent(44001))
        assertEquals(ConnectionStatus.AVAILABLE, link.status.value)
        link.stop()
        assertEquals(fake.callbacks.size, fake.stops)
    }

    @Test fun lossAndConflictsInvalidateAReadyHint() = runBlocking {
        val fake = Fake(this, 44001)
        val link = fake.connection
        link.start()
        assertEquals(44001, link.awaitCurrent())
        fake.callbacks[1](44002)
        assertFalse(link.stillCurrent(44001))
        assertFalse(link.stillCurrent(44002))
        fake.callbacks[1](null)
        assertTrue(link.stillCurrent(44001))
        fake.callbacks.last()(null)
        assertFalse(link.stillCurrent(44001))
        link.stop()
    }

    @Test fun timeoutCannotQueueAnOperationForLater() = runBlocking {
        val fake = Fake(this)
        val link = fake.connection
        link.start()
        val first = link.awaitCurrent()
        assertNull(first)
        assertEquals(ConnectionStatus.UNAVAILABLE, link.status.value)
        fake.callbacks.last()(44001)
        assertEquals(44001, link.awaitCurrent())
        link.stop()
        fake.callbacks.last()(44001)
        assertEquals(ConnectionStatus.IDLE, link.status.value)
        assertNull(link.awaitCurrent())
    }

    @Test fun leavingTheAppCancelsSearchEvenIfItImmediatelyReturns() = runBlocking {
        val fake = Fake(this)
        val link = fake.connection
        link.start()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { link.awaitCurrent() }
        link.stop()
        link.start()
        fake.callbacks.last()(44444)
        assertNull(waiting.await())
        assertTrue(link.stillCurrent(44444))
        link.stop()
    }
}
