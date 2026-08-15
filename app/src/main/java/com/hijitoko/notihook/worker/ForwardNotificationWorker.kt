package com.hijitoko.notihook.worker

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.hijitoko.notihook.data.AppConfigEntity
import com.hijitoko.notihook.data.ForwardStatus
import com.hijitoko.notihook.data.GlobalSettingsEntity
import com.hijitoko.notihook.data.HttpMethod
import com.hijitoko.notihook.data.NotificationRepository
import com.hijitoko.notihook.data.PayloadType
import com.hijitoko.notihook.forward.AdditionalValuesCodec
import com.hijitoko.notihook.forward.ForwardPayloadBuilder
import com.hijitoko.notihook.forward.ForwardPayloadInput
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class ForwardNotificationWorker(
    appContext: android.content.Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val repository = NotificationRepository.fromWorker(this)
    private val client = OkHttpClient()

    override suspend fun doWork(): Result {
        val notificationId = inputData.getLong(KEY_NOTIFICATION_ID, -1L)
        if (notificationId <= 0) return Result.failure()

        val record = repository.getNotificationById(notificationId) ?: return Result.failure()
        val appConfig = repository.getAppConfig(record.packageName)
        if (appConfig == null || !appConfig.enabled || !appConfig.forwardEnabled || appConfig.apiUrl.isBlank()) {
            repository.updateForwardResult(record.id, ForwardStatus.SKIPPED, "No app forward config", now())
            return Result.success()
        }
        val global = repository.getGlobalSettingsSync()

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
            additionalValues = AdditionalValuesCodec.decode(appConfig.additionalValuesJson)
        )

        return try {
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
                    if (response.code >= 500 && !isLastAttempt()) {
                        repository.updateForwardResult(record.id, ForwardStatus.RETRYING, error, 0L)
                        Result.retry()
                    } else {
                        repository.updateForwardResult(record.id, ForwardStatus.FAILED, error, 0L)
                        Result.failure()
                    }
                }
            }
        } catch (e: IOException) {
            if (isLastAttempt()) {
                repository.updateForwardResult(record.id, ForwardStatus.FAILED, e.message ?: "Network error", 0L)
                Result.failure()
            } else {
                repository.updateForwardResult(record.id, ForwardStatus.RETRYING, e.message ?: "Network error", 0L)
                Result.retry()
            }
        } catch (e: Exception) {
            repository.updateForwardResult(record.id, ForwardStatus.FAILED, e.message ?: "Unknown error", 0L)
            Result.failure()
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

        /**
         * Decides whether a forward response counts as successful according to the
         * per-app expected response setting:
         *  - [AppConfigEntity.MODE_HTTP_200]: HTTP status code must be exactly 200.
         *  - [AppConfigEntity.MODE_STATUS_SUCCESS] or any custom value (e.g. "DONE"):
         *    the response body must report that status (JSON `status` field or,
         *    as a fallback, the raw body containing the value).
         * A blank setting falls back to accepting any 2xx response.
         */
        internal fun responseMatches(expectedResponse: String, code: Int, body: String): Boolean {
            return when {
                expectedResponse == AppConfigEntity.MODE_HTTP_200 -> code == 200
                expectedResponse.isBlank() -> code in 200..299
                else -> bodyContainsStatus(body, expectedResponse)
            }
        }

        internal fun bodyContainsStatus(body: String, expected: String): Boolean {
            if (body.isBlank() || expected.isBlank()) return false
            return try {
                val json = JSONObject(body)
                val status = json.optString("status")
                status.equals(expected, ignoreCase = true) ||
                    (status.isBlank() && body.contains(expected, ignoreCase = true))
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
                HttpMethod.GET -> RequestSpec(
                    url = ForwardPayloadBuilder.buildGetUrl(url, payload),
                    method = HttpMethod.GET,
                    body = null,
                    userAgent = resolvedUserAgent,
                    contentType = null
                )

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
