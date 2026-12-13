package com.hijilabs.notihook.worker

import com.hijilabs.notihook.data.AppConfigEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardResponseValidationTest {

    @Test
    fun `http 200 mode accepts exactly 200`() {
        assertTrue(ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_HTTP_200, 200, ""))
        assertFalse(ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_HTTP_200, 201, ""))
        assertFalse(ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_HTTP_200, 500, ""))
    }

    @Test
    fun `the response contract is the same in every mode`() {
        // A table of every mode against every interesting status, so a
        // change to one branch cannot silently change another.
        val modes = listOf(
            AppConfigEntity.MODE_HTTP_200,
            AppConfigEntity.MODE_STATUS_SUCCESS,
            "DONE"
        )

        for (mode in modes) {
            // No mode accepts a status outside 2xx.
            assertFalse("$mode / 400", ForwardNotificationWorker.responseMatches(mode, 400, ""))
            assertFalse("$mode / 404", ForwardNotificationWorker.responseMatches(mode, 404, ""))
            assertFalse("$mode / 500", ForwardNotificationWorker.responseMatches(mode, 500, ""))
            assertFalse(
                "$mode / 404 with a matching body",
                ForwardNotificationWorker.responseMatches(mode, 404, """{"status":"DONE"}""")
            )
        }

        // The "200" mode is strict: it only accepts exactly 200, so a 204
        // (which the status modes accept) is still a failure there.
        assertTrue(
            "200 mode / 200",
            ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_HTTP_200, 200, "")
        )
        assertFalse(
            "200 mode / 204",
            ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_HTTP_200, 204, "")
        )

        // The status modes accept a no-content response, because there is
        // no body to match against.
        assertTrue(
            "success mode / 204",
            ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_STATUS_SUCCESS, 204, "")
        )
        assertTrue(
            "custom mode / 205",
            ForwardNotificationWorker.responseMatches("DONE", 205, "")
        )
    }

    @Test
    fun `success mode matches json status field`() {
        assertTrue(
            ForwardNotificationWorker.responseMatches(
                AppConfigEntity.MODE_STATUS_SUCCESS,
                200,
                """{"status": "success"}"""
            )
        )
        assertFalse(
            ForwardNotificationWorker.responseMatches(
                AppConfigEntity.MODE_STATUS_SUCCESS,
                200,
                """{"status": "failed"}"""
            )
        )
    }

    @Test
    fun `custom mode matches json status field or plain body`() {
        assertTrue(
            ForwardNotificationWorker.responseMatches(
                "DONE",
                200,
                """{"status": "DONE"}"""
            )
        )
        assertTrue(
            ForwardNotificationWorker.responseMatches(
                "DONE",
                200,
                "processing finished: DONE"
            )
        )
        assertFalse(
            ForwardNotificationWorker.responseMatches(
                "DONE",
                200,
                """{"status": "PENDING"}"""
            )
        )
    }

    @Test
    fun `custom mode is case insensitive`() {
        assertTrue(
            ForwardNotificationWorker.responseMatches(
                "done",
                200,
                """{"status": "DONE"}"""
            )
        )
    }

    @Test
    fun `blank expected response accepts any 2xx`() {
        assertTrue(ForwardNotificationWorker.responseMatches("", 200, ""))
        assertTrue(ForwardNotificationWorker.responseMatches("", 204, "no content"))
        assertFalse(ForwardNotificationWorker.responseMatches("", 500, "error"))
    }

    @Test
    fun `empty body never matches a status`() {
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 200, ""))
    }

    @Test
    fun `a non 2xx response is never a success even when the body matches`() {
        // The endpoint rejected the request. Recording it as delivered would
        // hide that from the user.
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 404, """{"status":"DONE"}"""))
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 400, """{"status":"DONE"}"""))
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 500, """{"status":"DONE"}"""))
        assertFalse(ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_STATUS_SUCCESS, 403, """{"status":"success"}"""))
    }

    @Test
    fun `no content is accepted because there is no body to match`() {
        // A webhook receiver that answers 204 has accepted the request; there
        // is no body, so there is nothing to validate.
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 204, ""))
        assertTrue(ForwardNotificationWorker.responseMatches(AppConfigEntity.MODE_STATUS_SUCCESS, 204, ""))
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 205, ""))
    }

    @Test
    fun `a json null status falls back to searching the body`() {
        // On Android optString("status") coerces a JSON null to the literal
        // string "null", which is not blank and would therefore suppress the
        // body fallback. The check uses isNull() instead, so it behaves the
        // same on every implementation.
        //
        // The JVM org.json used here returns an empty string for a JSON
        // null, so this test cannot see the platform difference on its own.
        // The instrumented test pins the platform behaviour.
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null,"result":"DONE"}"""))
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null,"message":"DONE"}"""))
    }

    @Test
    fun `a json null status is treated as an absent status`() {
        // The status must not be read as the text "null": a body that
        // contains the literal text "null" but no marker must not match.
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null}"""))
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null,"result":"ok"}"""))
    }

    @Test
    fun `an explicit status wins over the body fallback`() {
        // A body that carries a status field is judged by that field; the
        // raw body is not searched for the expected value.
        assertFalse(ForwardNotificationWorker.responseMatches("OK", 200, """{"status":"FAILED","note":"OK"}"""))
    }

    @Test
    fun `a missing status field falls back to searching the body`() {
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"result":"DONE"}"""))
    }
}
