package app.norppa.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WriteOrderTest {
    private val asked = mutableListOf<String>()

    private fun send(create: Boolean, bridge: BridgeResponse, plain: Int = 403, graph: Int? = null): Int = runBlocking {
        fun answer(route: String, response: BridgeResponse) = response.also { asked += route }
        sendWrite(
            create = create,
            landed = BridgeResponse::ok,
            unsent = BridgeResponse::unsent,
            bridge = { answer("bridge", bridge) },
            plain = { answer("plain", BridgeResponse(plain, "")) },
            graph = graph?.let { code -> { answer("graph", BridgeResponse(code, "")) } },
        ).code
    }

    @Test fun `a create goes to the WebView and nowhere else`() {
        assertEquals(200, send(create = true, bridge = BridgeResponse(200, "")))
        assertEquals(listOf("bridge"), asked)
    }

    @Test fun `a refused create is not repeated from the plain client`() {
        assertEquals(403, send(create = true, bridge = BridgeResponse(403, "")))
        assertEquals(listOf("bridge"), asked)
    }

    @Test fun `a create that never left the WebView goes out from the plain client`() {
        assertEquals(201, send(create = true, bridge = BridgeResponse(0, "page_unavailable"), plain = 201))
        assertEquals(listOf("bridge", "plain"), asked)
    }

    @Test fun `a create that may have arrived, or belongs to another account, is not sent again`() {
        listOf("timeout", "account_changed").forEach { reason ->
            asked.clear()
            assertEquals(0, send(create = true, bridge = BridgeResponse(0, reason), plain = 201))
            assertEquals(listOf("bridge"), asked)
        }
    }

    @Test fun `a removal needs no page`() {
        assertEquals(204, send(create = false, bridge = BridgeResponse(200, ""), plain = 204))
        assertEquals(listOf("plain"), asked)
    }

    @Test fun `the player's mutation is the last resort`() {
        assertEquals(200, send(create = true, bridge = BridgeResponse(403, ""), graph = 200))
        assertEquals(listOf("bridge", "graph"), asked)
        asked.clear()
        assertEquals(403, send(create = false, bridge = BridgeResponse(403, ""), graph = 400))
        assertEquals(listOf("plain", "bridge", "graph"), asked)
    }
}
