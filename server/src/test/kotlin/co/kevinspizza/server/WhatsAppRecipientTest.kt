package co.kevinspizza.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WhatsAppRecipientTest {
    @Test
    fun `usa to para numeros telefonicos`() {
        assertEquals("to" to "573001234567", whatsAppRecipient("573001234567"))
        assertEquals("to" to "+573001234567", whatsAppRecipient("+573001234567"))
    }

    @Test
    fun `usa recipient para identificadores privados de usuario`() {
        val bsuid = "user.9373795779eb6441c8adb2eaee5b848e7"
        assertEquals("recipient" to bsuid, whatsAppRecipient(bsuid))
    }

    @Test
    fun `distingue telefonos llamables de identificadores privados`() {
        assertTrue(isWhatsAppPhoneNumber("573001234567"))
        assertFalse(isWhatsAppPhoneNumber("user.9373795779eb6441"))
    }
}
