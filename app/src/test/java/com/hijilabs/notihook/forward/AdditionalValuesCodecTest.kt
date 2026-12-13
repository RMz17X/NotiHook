package com.hijilabs.notihook.forward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdditionalValuesCodecTest {

    @Test
    fun `decodes a valid json object`() {
        val decoded = AdditionalValuesCodec.decodeOrEmpty("""{"apikey":"hijilabs","source":"notif"}""")

        assertEquals("hijilabs", decoded["apikey"])
        assertEquals("notif", decoded["source"])
    }

    @Test
    fun `blank value decodes to an empty map`() {
        assertTrue(AdditionalValuesCodec.decodeOrEmpty("").isEmpty())
        assertTrue(AdditionalValuesCodec.decodeOrEmpty("   ").isEmpty())
    }

    @Test
    fun `malformed json does not throw and decodes to an empty map`() {
        // The value is free text typed by the user; a typo must not abort the
        // forward nor crash the configuration screen.
        assertTrue(AdditionalValuesCodec.decodeOrEmpty("{not json").isEmpty())
        assertTrue(AdditionalValuesCodec.decodeOrEmpty("{\"apikey\":").isEmpty())
        assertTrue(AdditionalValuesCodec.decodeOrEmpty("plain text").isEmpty())
    }

    @Test
    fun `encode then decode round trips`() {
        val values = mapOf("apikey" to "hijilabs", "source" to "notif")

        val decoded = AdditionalValuesCodec.decodeOrEmpty(AdditionalValuesCodec.encode(values))

        assertEquals(values, decoded)
    }
}
