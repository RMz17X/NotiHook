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
}
