package co.kevinspizza.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfigTest {
    @Test fun orderLineTotalUsesCents() {
        val line = OrderLine("1", "Pizza", 2, 18_000_00)
        assertEquals(36_000_00, line.quantity * line.unitPriceCents)
    }

    @Test fun verifiesMetaWebhookSignature() {
        val signature = "sha256=784f1567adf99a2b1b2c96b611bf05eec6ed2649c970d124d7b0f6c11201c5c2"
        assertTrue(validWhatsAppSignature("pedido", signature, "secreto"))
        assertFalse(validWhatsAppSignature("pedido cambiado", signature, "secreto"))
    }

    @Test fun distinguishesQuestionsFromAdditionalItems() {
        assertTrue(looksLikeCustomerQuestion("Â¿CuÃ¡nto demora mi pedido?"))
        assertTrue(looksLikeCustomerQuestion("Quiero saber el precio de una pizza hawaiana"))
        assertFalse(looksLikeCustomerQuestion("Agrega otra pizza hawaiana mediana"))
    }
}
