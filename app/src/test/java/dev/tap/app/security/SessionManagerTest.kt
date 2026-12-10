package dev.tap.app.security

import dev.tap.app.protocol.ConnectionMethod
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SessionManagerTest {
    @Test
    fun `receiver advertised session id is adopted by sender`() = runBlocking {
        val manager = SessionManager()
        val session = manager.createSessionWithId("12345678-advertised", "Sender", ConnectionMethod.BLE)

        assertEquals("12345678-advertised", session.sessionId)
        assertSame(session, manager.getSession("12345678-advertised"))
    }

    @Test
    fun `unique eight character BLE prefix resolves session`() = runBlocking {
        val manager = SessionManager()
        val session = manager.createSessionWithId("abcdef12-full-session", "Receiver", ConnectionMethod.BLE)

        assertSame(session, manager.getSession("abcdef12"))
        assertNull(manager.getSession("short"))
    }
}
