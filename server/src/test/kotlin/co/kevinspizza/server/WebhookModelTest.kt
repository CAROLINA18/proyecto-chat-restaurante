package co.kevinspizza.server

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebhookModelTest {
    @Test
    fun `acepta remitentes identificados solamente por from_user_id`() {
        val message = Json.decodeFromString<WebhookMessage>(
            """{"from_user_id":"usuario-meta-123","id":"mensaje-1","type":"text","text":{"body":"Quiero una pizza de jamón y queso"}}""",
        )

        assertNull(message.from)
        assertEquals("usuario-meta-123", message.fromUserId)
        assertEquals("Quiero una pizza de jamón y queso", message.text?.body)
    }
}
