package dev.tap.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHttpServerTest {

    @Test
    fun sessionTokenMustMatchAnExactQueryParameter() {
        val token = "0123456789abcdef0123456789abcdef"

        assertTrue(LocalHttpServer.hasValidSessionToken("/file/0?token=$token", token))
        assertTrue(LocalHttpServer.hasValidSessionToken("/?x=1&token=$token", token))
        assertFalse(LocalHttpServer.hasValidSessionToken("/file/0", token))
        assertFalse(LocalHttpServer.hasValidSessionToken("/file/0?token=${token}extra", token))
        assertFalse(LocalHttpServer.hasValidSessionToken("/file/0?other_token=$token", token))
    }

    @Test
    fun generatedDownloadLinksPreserveTheSessionToken() {
        val token = "secure-token"

        assertEquals("/file/3?token=$token", LocalHttpServer.withSessionToken("/file/3", token))
        assertEquals("/contact.vcf?token=$token", LocalHttpServer.withSessionToken("/contact.vcf", token))
        assertEquals("/file/3", LocalHttpServer.withSessionToken("/file/3", null))
    }
}
