package com.hijilabs.notihook.worker

import com.hijilabs.notihook.data.HttpMethod
import com.hijilabs.notihook.data.PayloadType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardRetryPolicyTest {

    @Test
    fun `server errors are retryable`() {
        assertTrue(ForwardNotificationWorker.isRetryable(500))
        assertTrue(ForwardNotificationWorker.isRetryable(502))
        assertTrue(ForwardNotificationWorker.isRetryable(503))
    }

    @Test
    fun `client errors are not retryable`() {
        // A rejected request produces the same rejection when repeated, so
        // retrying only burns battery and delays the failure report.
        assertFalse(ForwardNotificationWorker.isRetryable(400))
        assertFalse(ForwardNotificationWorker.isRetryable(401))
        assertFalse(ForwardNotificationWorker.isRetryable(403))
        assertFalse(ForwardNotificationWorker.isRetryable(404))
        assertFalse(ForwardNotificationWorker.isRetryable(422))
    }

    @Test
    fun `rate limits and timeouts are retryable`() {
        // The server explicitly asks for a later attempt, so the
        // notification must not be dropped because of it.
        assertTrue(ForwardNotificationWorker.isRetryable(408))
        assertTrue(ForwardNotificationWorker.isRetryable(429))
    }

    @Test
    fun `a rejected request is not retried`() {
        // The endpoint answered and refused the request. Sending it again
        // would produce the same refusal, and the user would see the same
        // webhook delivered repeatedly.
        assertFalse(ForwardNotificationWorker.isRetryable(400))
        assertFalse(ForwardNotificationWorker.isRetryable(401))
        assertFalse(ForwardNotificationWorker.isRetryable(403))
        assertFalse(ForwardNotificationWorker.isRetryable(404))
    }

    @Test
    fun `a 2xx whose body did not match is not retried`() {
        // The endpoint answered successfully but the answer did not carry
        // the expected marker. That answer will be the same next time, so
        // the forward is reported as failed instead of being sent again.
        assertFalse(ForwardNotificationWorker.isRetryable(200))
        assertFalse(ForwardNotificationWorker.isRetryable(202))
    }

    @Test
    fun `a malformed url is reported instead of producing a request`() {
        var thrown = false
        try {
            ForwardNotificationWorker.buildRequestSpec(
                url = "not a url",
                method = HttpMethod.GET,
                payloadType = PayloadType.FORM,
                payload = linkedMapOf("apikey" to "hijilabs"),
                userAgent = "NotiHook/1.0"
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }

        assertTrue(thrown)
    }
}
