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
        // org.json turns a JSON null into the literal string "null", which is
        // not blank, so it must not disable the body fallback.
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null,"result":"DONE"}"""))
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null,"message":"DONE"}"""))
    }

    @Test
    fun `a json null status without the marker still does not match`() {
        assertFalse(ForwardNotificationWorker.responseMatches("DONE", 200, """{"status":null}"""))
    }

    @Test
    fun `a missing status field falls back to searching the body`() {
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 200, """{"result":"DONE"}"""))
    }
}
