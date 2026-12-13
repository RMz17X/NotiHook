package com.hijilabs.notihook.worker

import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.hijilabs.notihook.data.AppConfigEntity
import com.hijilabs.notihook.data.ForwardStatus
import com.hijilabs.notihook.data.GlobalSettingsEntity
import com.hijilabs.notihook.data.HttpMethod
import com.hijilabs.notihook.data.NotificationRepository
import com.hijilabs.notihook.data.PayloadType
import com.hijilabs.notihook.forward.AdditionalValuesCodec
import com.hijilabs.notihook.forward.ForwardPayloadBuilder
import com.hijilabs.notihook.forward.ForwardPayloadInput
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ForwardNotificationWorker(
    appContext: android.content.Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val repository = NotificationRepository.fromWorker(this)

    override suspend fun doWork(): Result {
        val notificationId = inputData.getLong(KEY_NOTIFICATION_ID, -1L)
        if (notificationId <= 0) return Result.failure()

        // A missing record means the row was already removed (for example by a
        // history prune). Retrying cannot help because the payload is gone, so
        // the work is reported as done instead of failing forever.
        val record = repository.getNotificationById(notificationId) ?: return Result.success()
        val appConfig = repository.getAppConfig(record.packageName)
        if (appConfig == null || !appConfig.enabled || !appConfig.forwardEnabled || appConfig.apiUrl.isBlank()) {
            repository.updateForwardResult(record.id, ForwardStatus.SKIPPED, "No app forward config", now())
            return Result.success()
        }
        val global = repository.getGlobalSettingsSync()

        return try {
            val payload = ForwardPayloadBuilder.buildPayloadMap(
                input = ForwardPayloadInput(
                    title = record.title,
                    text = record.text,
                    bigText = record.bigText,
                    subText = record.subText,
                    infoText = record.infoText,
                    name = record.appName,
                    pkg = record.packageName
                ),
                // A malformed additional-values blob must not abort the forward;
                // it is user supplied text that is stored verbatim.
                additionalValues = AdditionalValuesCodec.decodeOrEmpty(appConfig.additionalValuesJson)
            )

            val response = client.newCall(
                buildRequestSpec(
                    url = appConfig.apiUrl,
                    method = appConfig.httpMethod,
                    payloadType = appConfig.payloadType,
                    payload = payload,
                    userAgent = global.userAgent
                ).toRequest()
            ).execute()
            response.use {
                val body = response.body?.string().orEmpty()
                if (responseMatches(appConfig.expectedResponse, response.code, body)) {
                    repository.updateForwardResult(record.id, ForwardStatus.SUCCESS, "", now())
                    Result.success()
                } else {
                    val error = "HTTP ${response.code}: response does not match expected '${appConfig.expectedResponse}'"
                    // The retry decision is made on the HTTP status alone.
                    //
                    // A 5xx, a rate limit and a request timeout are
                    // transient server-side conditions: the request was not
                    // processed, so sending it again is the right thing to
                    // do. A 2xx whose body did not match the configured
                    // contract, and a 4xx that rejected the request, are not
                    // retried at all - they would produce exactly the same
                    // result on a second attempt.
                    if (isRetryable(response.code) && !isLastAttempt()) {
                        repository.updateForwardResult(record.id, ForwardStatus.RETRYING, error, 0L)
                        Result.retry()
                    } else {
                        repository.updateForwardResult(record.id, ForwardStatus.FAILED, error, 0L)
                        Result.failure()
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Forward attempt ${runAttemptCount + 1}/$MAX_FORWARD_ATTEMPTS failed for notification ${record.id}", e)
            val error = describe(e, "Network error")
            if (isLastAttempt()) {
                repository.updateForwardResult(record.id, ForwardStatus.FAILED, error, 0L)
                Result.failure()
            } else {
                repository.updateForwardResult(record.id, ForwardStatus.RETRYING, error, 0L)
                Result.retry()
            }
        } catch (e: CancellationException) {
            // The work was cancelled (for example a manual resend replaced it).
            // Swallowing the cancellation would break structured concurrency
            // and mark a perfectly good record as failed.
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Forward attempt ${runAttemptCount + 1}/$MAX_FORWARD_ATTEMPTS errored for notification ${record.id}", e)
            repository.updateForwardResult(record.id, ForwardStatus.FAILED, describe(e, "Unknown error"), 0L)
            Result.failure()
        }
    }

    /**
     * Builds a diagnostic message that keeps the exception type. The bare
     * message of a network failure is often just "timeout" or "Canceled",
     * which tells the user nothing about what went wrong.
     */
    private fun describe(e: Exception, fallback: String): String {
        val message = e.message?.takeIf { it.isNotBlank() }
        return if (message == null) {
            "${e.javaClass.simpleName}: $fallback"
        } else {
            "${e.javaClass.simpleName}: $message"
        }
    }

    /**
     * WorkManager 2.10 does not impose a retry limit on its own, so enforce
     * one here: once the record has been attempted [MAX_FORWARD_ATTEMPTS]
     * times we mark it FAILED instead of returning [Result.retry] (which would
     * otherwise keep retrying forever and leave the record stuck in NOT_SENT).
     */
    private fun isLastAttempt(): Boolean = runAttemptCount >= MAX_FORWARD_ATTEMPTS - 1

    private fun now(): Long = System.currentTimeMillis()

    companion object {
        const val KEY_NOTIFICATION_ID = "notification_id"

        private const val TAG = "NotiHookForward"

        /**
         * A shared client so connections are reused between forwards. WorkManager
         * creates a new worker instance for every run, so a per-instance client
         * would throw away the connection pool each time and pay a fresh TCP +
         * TLS handshake for every single notification.
         */
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        /**
         * Only a transient server-side failure is worth retrying. A plain
         * 4xx means the request itself was rejected (bad URL, missing key,
         * unauthorized), so repeating it produces the same rejection.
         *
         * Two 4xx codes are the exception because the server explicitly asks
         * for a later attempt: 408 (Request Timeout) and 429 (Too Many
         * Requests). Without them a rate-limited endpoint loses the
         * notification entirely.
         */
        internal fun isRetryable(code: Int): Boolean = code >= 500 || code == 408 || code == 429

        /**
         * Decides whether a forward response counts as successful according to the
         * per-app expected response setting:
         *  - [AppConfigEntity.MODE_HTTP_200]: HTTP status code must be exactly 200.
         *  - [AppConfigEntity.MODE_STATUS_SUCCESS] or any custom value (e.g. "DONE"):
         *    the response body must report that status (JSON `status` field or,
         *    as a fallback, the raw body containing the value).
         *  - A blank setting falls back to accepting any 2xx response.
         *
         * A response that is not 2xx is never a success, whatever the body
         * says: an endpoint that answers "HTTP 404" with a body that happens
         * to contain the expected marker has rejected the request, and
         * recording it as delivered would hide that from the user.
         *
         * The "200" mode stays strict: it accepts exactly 200, so a 204 is
         * still a failure there. The no-content exemption applies to the
         * status and custom modes, where the expected value lives in the
         * body and there is no body to look at.
         */
        internal fun responseMatches(expectedResponse: String, code: Int, body: String): Boolean {
            return when {
                expectedResponse == AppConfigEntity.MODE_HTTP_200 -> code == 200
                expectedResponse.isBlank() -> code in 200..299
                // "No Content" responses carry no body at all, so there is
                // nothing to match against. The endpoint accepted the request,
                // which is what the user asked for.
                code == NO_CONTENT_STATUS || code == RESET_CONTENT_STATUS -> true
                code !in 200..299 -> false
                else -> bodyContainsStatus(body, expectedResponse)
            }
        }

        internal fun bodyContainsStatus(body: String, expected: String): Boolean {
            if (body.isBlank() || expected.isBlank()) return false
            return try {
                val json = JSONObject(body)
                // A JSON null is stored as JSONObject.NULL. On the Android
                // platform optString() coerces that sentinel to the literal
                // string "null", which is not blank and would therefore
                // suppress the body fallback. isNull() asks the question
                // directly and behaves the same on every implementation.
                val statusMissing = json.isNull("status")
                val status = json.optString("status")
                status.equals(expected, ignoreCase = true) ||
                    (statusMissing && body.contains(expected, ignoreCase = true))
            } catch (_: Exception) {
                body.contains(expected, ignoreCase = true)
            }
        }

        internal fun resolveUserAgent(userAgent: String): String {
            return userAgent.trim().ifBlank { GlobalSettingsEntity.DEFAULT_USER_AGENT }
        }

        internal fun buildRequestSpec(
            url: String,
            method: String,
            payloadType: String,
            payload: Map<String, String>,
            userAgent: String
        ): RequestSpec {
            val resolvedUserAgent = resolveUserAgent(userAgent)
            return when (method) {
                HttpMethod.GET -> {
                    val fullUrl = ForwardPayloadBuilder.buildGetUrl(url, payload)
                        ?: throw IllegalArgumentException("Invalid webhook URL: $url")
                    RequestSpec(
                        url = fullUrl,
                        method = HttpMethod.GET,
                        body = null,
                        userAgent = resolvedUserAgent,
                        contentType = null
                    )
                }

                else -> {
                    if (payloadType == PayloadType.JSON) {
                        RequestSpec(
                            url = url,
                            method = HttpMethod.POST,
                            body = ForwardPayloadBuilder.toJsonBody(payload)
                                .toRequestBody(JSON_MEDIA_TYPE.toMediaType()),
                            userAgent = resolvedUserAgent,
                            contentType = JSON_MEDIA_TYPE
                        )
                    } else {
                        val formBuilder = FormBody.Builder()
                        payload.forEach { (key, value) -> formBuilder.add(key, value) }
                        val formBody = formBuilder.build()
                        RequestSpec(
                            url = url,
                            method = HttpMethod.POST,
                            body = formBody,
                            userAgent = resolvedUserAgent,
                            contentType = formBody.contentType().toString()
                        )
                    }
                }
            }
        }

        private const val JSON_MEDIA_TYPE = "application/json; charset=utf-8"

        /** Maximum number of forwarding attempts (initial run + retries) before the record is marked FAILED. */
        private const val MAX_FORWARD_ATTEMPTS = 3

        /** HTTP 204: the request was accepted, the response carries no body. */
        private const val NO_CONTENT_STATUS = 204

        /** HTTP 205: the request was accepted, the response carries no body. */
        private const val RESET_CONTENT_STATUS = 205
    }
}

internal data class RequestSpec(
    val url: String,
    val method: String,
    val body: okhttp3.RequestBody?,
    val userAgent: String,
    val contentType: String?
) {
    fun toRequest(): Request {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)

        if (!contentType.isNullOrBlank()) {
            requestBuilder.header("Content-Type", contentType)
        }

        return when (method) {
            HttpMethod.GET -> requestBuilder.get().build()
            else -> requestBuilder.post(requireNotNull(body)).build()
        }
    }
}
