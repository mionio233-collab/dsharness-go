package io.github.hakunm.deepseekharness

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionModeTest {
    @Test
    fun `no server and no API is offline`() {
        assertEquals(ConnectionMode.OFFLINE, ConnectionMode.derive(false, false))
    }

    @Test
    fun `configured API without server is local API`() {
        assertEquals(ConnectionMode.LOCAL_API, ConnectionMode.derive(false, true))
    }

    @Test
    fun `server connection is online without API`() {
        assertEquals(ConnectionMode.ONLINE, ConnectionMode.derive(true, false))
    }

    @Test
    fun `server connection takes priority over configured API`() {
        assertEquals(ConnectionMode.ONLINE, ConnectionMode.derive(true, true))
    }

    @Test
    fun `disconnect and configuration changes are reflected immediately`() {
        assertEquals(ConnectionMode.ONLINE, ConnectionMode.derive(true, true))
        assertEquals(ConnectionMode.LOCAL_API, ConnectionMode.derive(false, true))
        assertEquals(ConnectionMode.OFFLINE, ConnectionMode.derive(false, false))
        assertEquals(ConnectionMode.LOCAL_API, ConnectionMode.derive(false, true))
    }
}
