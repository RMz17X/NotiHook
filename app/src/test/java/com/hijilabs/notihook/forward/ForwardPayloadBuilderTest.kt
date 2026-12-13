package com.hijilabs.notihook.forward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
class ForwardPayloadBuilderTest {

    @Test
    fun `buildPayloadMap merges notification fields and additional values`() {
        val input = ForwardPayloadInput(
            title = "Bayar Transaksi QR Statis Merchan",
            text = "Transaksi pembayaran invoice",
            bigText = "Transaksi pembayaran invoice",
            subText = "",
            infoText = "",
            name = "bale merchant",
            pkg = "com.btn.btnmerchant"
        )

        val payload = ForwardPayloadBuilder.buildPayloadMap(
            input = input,
            additionalValues = mapOf("apikey" to "hijilabs", "source" to "notif")
        )

        assertEquals("hijilabs", payload["apikey"])
        assertEquals("Bayar Transaksi QR Statis Merchan", payload["title"])
        assertEquals("Transaksi pembayaran invoice", payload["text"])
        assertEquals("com.btn.btnmerchant", payload["pkg"])
        assertEquals("notif", payload["source"])
    }

    @Test
    fun `buildGetUrl appends encoded query params`() {
        val url = ForwardPayloadBuilder.buildGetUrl(
            baseUrl = "https://example.com/hook",
            params = mapOf(
                "title" to "Bayar Transaksi",
                "apikey" to "hijilabs"
            )
        )

        assertNotNull(url)
        val actual = url!!
        assertTrue(actual.startsWith("https://example.com/hook?"))
        assertTrue(actual.contains("apikey=hijilabs"))
        // OkHttp encodes spaces as %20 in query parameters (not +).
        assertTrue(actual.contains("title=Bayar%20Transaksi") || actual.contains("title=Bayar+Transaksi"))
    }

    @Test
    fun `buildGetUrl keeps existing query parameters`() {
        val url = ForwardPayloadBuilder.buildGetUrl(
            baseUrl = "https://example.com/hook?channel=wa",
            params = mapOf("apikey" to "hijilabs")
        )

        assertNotNull(url)
        val actual = url!!
        assertTrue(actual.contains("channel=wa"))
        assertTrue(actual.contains("apikey=hijilabs"))
    }

    @Test
    fun `buildGetUrl returns null for a malformed url`() {
        // A malformed endpoint must be reported as a configuration error
        // instead of silently producing a request to a broken target.
        assertNull(
            ForwardPayloadBuilder.buildGetUrl(
                baseUrl = "not a url",
                params = mapOf("apikey" to "hijilabs")
            )
        )
    }

    @Test
    fun `notification fields are reserved keys`() {
        // These keys are filled in by the notification itself, so the
        // additional values must not be allowed to use them.
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("title"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("text"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("bigtext"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("subtext"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("infotext"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("name"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("pkg"))
    }

    @Test
    fun `reserved key check ignores case and surrounding whitespace`() {
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("Title"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("TITLE"))
        assertTrue(ForwardPayloadBuilder.isReservedPayloadKey("  title  "))
    }

    @Test
    fun `ordinary keys are not reserved`() {
        assertFalse(ForwardPayloadBuilder.isReservedPayloadKey("apikey"))
        assertFalse(ForwardPayloadBuilder.isReservedPayloadKey("source"))
        assertFalse(ForwardPayloadBuilder.isReservedPayloadKey("titles"))
        assertFalse(ForwardPayloadBuilder.isReservedPayloadKey(""))
    }
}
