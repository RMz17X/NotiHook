package com.hijilabs.notihook.forward

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

data class ForwardPayloadInput(
    val title: String,
    val text: String,
    val bigText: String,
    val subText: String,
    val infoText: String,
    val name: String,
    val pkg: String,
)

object ForwardPayloadBuilder {

    /**
     * Payload fields that the notification itself fills in. The notification
     * values always win over the additional values, so a key that collides
     * with one of these would be dropped from every forward without a trace.
     */
    val RESERVED_PAYLOAD_KEYS: Set<String> = setOf(
        "title",
        "text",
        "bigtext",
        "subtext",
        "infotext",
        "name",
        "pkg"
    )

    /**
     * True when [key] collides with a field the notification fills in. The
     * comparison is case-insensitive because the notification fields are
     * lowercase, so "Title" would otherwise be sent as a separate parameter
     * alongside "title".
     */
    fun isReservedPayloadKey(key: String): Boolean =
        key.trim().lowercase() in RESERVED_PAYLOAD_KEYS

    fun buildPayloadMap(
        input: ForwardPayloadInput,
        additionalValues: Map<String, String>
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        // The notification fields are written last on purpose: they describe
        // the notification itself and must not be overwritten by a
        // user-supplied value. A colliding key is rejected when the
        // configuration is saved (see isReservedPayloadKey), so it never
        // reaches this point unnoticed.
        result.putAll(additionalValues)
        result["title"] = input.title
        result["text"] = input.text
        result["bigtext"] = input.bigText
        result["subtext"] = input.subText
        result["infotext"] = input.infoText
        result["name"] = input.name
        result["pkg"] = input.pkg
        return result
    }

    /**
     * Appends [params] to [baseUrl] as query parameters.
     *
     * Returns null when the URL cannot be parsed, so the caller can report a
     * configuration error instead of sending a request to a malformed target.
     */
    fun buildGetUrl(baseUrl: String, params: Map<String, String>): String? {
        val httpUrl = baseUrl.toHttpUrlOrNull() ?: return null
        val builder = httpUrl.newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    fun toJsonBody(params: Map<String, String>): String {
        return JSONObject(params).toString()
    }
}

object AdditionalValuesCodec {
    /**
     * Decodes the stored additional values. A malformed blob (the value is
     * user supplied text) must not abort the forward, so an unparsable value
     * is treated as "no additional values".
     *
     * The failure is logged: the forward then goes out without the user's
     * API key, and the endpoint rejects it with a message that points at the
     * response contract rather than at the real cause.
     */
    fun decodeOrEmpty(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return try {
            decode(json)
        } catch (e: Exception) {
            Log.w(
                TAG,
                "Stored additional values are not valid JSON; the forward will be sent without them",
                e
            )
            emptyMap()
        }
    }

    fun encode(values: Map<String, String>): String {
        return JSONObject(values).toString()
    }

    private fun decode(json: String): Map<String, String> {
        val objectValue = JSONObject(json)
        return objectValue.keys().asSequence().associateWith { key ->
            objectValue.optString(key)
        }
    }

    private const val TAG = "NotiHookForward"
}
