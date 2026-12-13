package com.hijilabs.notihook

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hijilabs.notihook.data.AppConfigEntity
import com.hijilabs.notihook.worker.ForwardNotificationWorker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pins the response validation against the *real* platform `org.json`.
 *
 * The JVM library used by the local unit tests and the Android platform
 * implementation differ in one way that matters here: for a JSON null,
 * Android's `optString` returns the literal string "null" while the JVM
 * library returns an empty string. The forward worker has to behave the
 * same on both, and only an instrumented test can show the platform
 * behaviour.
 */
@RunWith(AndroidJUnit4::class)
class ForwardResponseValidationInstrumentedTest {

    @Test
    fun thePlatformCoercesAJsonNullStatusToTheTextNull() {
        // This is the platform behaviour the production code has to cope
        // with. If a future platform changes it, this test fails and the
        // guard in bodyContainsStatus can be revisited.
        assertEquals("null", JSONObject("""{"status":null}""").optString("status"))
    }

    @Test
    fun aJsonNullStatusFallsBackToSearchingTheBody() {
        // The status is present but null, so it carries no value. The body
        // is searched for the configured marker instead.
        assertTrue(
            ForwardNotificationWorker.responseMatches(
                "DONE",
                200,
                """{"status":null,"result":"DONE"}"""
            )
        )
    }

    @Test
    fun aJsonNullStatusWithoutTheMarkerDoesNotMatch() {
        assertFalse(
            ForwardNotificationWorker.responseMatches(
                "DONE",
                200,
                """{"status":null,"result":"ok"}"""
            )
        )
    }

    @Test
    fun aResponseOutside2xxIsNeverASuccess() {
        assertFalse(
            ForwardNotificationWorker.responseMatches(
                AppConfigEntity.MODE_STATUS_SUCCESS,
                500,
                """{"status":"success"}"""
            )
        )
    }

    @Test
    fun aNoContentResponseIsAccepted() {
        assertTrue(ForwardNotificationWorker.responseMatches("DONE", 204, ""))
    }

    @Test
    fun theAppRunsUnderTheExpectedPackage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.hijilabs.notihook", context.packageName)
    }
}
