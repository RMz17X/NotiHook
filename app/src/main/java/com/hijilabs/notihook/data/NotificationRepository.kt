package com.hijilabs.notihook.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.hijilabs.notihook.forward.AdditionalValuesCodec
import com.hijilabs.notihook.forward.ForwardPayloadBuilder
import com.hijilabs.notihook.worker.ForwardNotificationWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
)

data class AppUpdateInfo(
    val versionName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val downloadUrl: String,
)

sealed interface AppUpdateCheckResult {
    data class Available(val update: AppUpdateInfo) : AppUpdateCheckResult
    data object NoUpdate : AppUpdateCheckResult

    /**
     * The check could not be completed.
     *
     * [httpStatus] carries the status code of the release API when there
     * was one, so the user can be told why the check failed instead of a
     * generic message. It is 0 when the request never got an answer.
     */
    data class Failure(val httpStatus: Int = 0) : AppUpdateCheckResult
}

class NotificationRepository(private val context: Context) {
    private val database = AppDatabase.getInstance(context)
    private val dao = database.notificationCatcherDao()
    private val httpClient by lazy { OkHttpClient() }

    fun observeEnabledHistories(): Flow<List<NotificationRecordEntity>> = dao.observeEnabledHistories()

    fun observeGlobalSettings(): Flow<GlobalSettingsEntity> {
        return dao.observeGlobalSettings().map { value ->
            if (value == null) {
                GlobalSettingsEntity()
            } else {
                value.copy(
                    userAgent = value.userAgent.ifBlank { GlobalSettingsEntity.DEFAULT_USER_AGENT },
                    defaultExpectedResponse = value.defaultExpectedResponse.ifBlank {
                        AppConfigEntity.DEFAULT_EXPECTED_RESPONSE
                    }
                )
            }
        }
    }

    fun observeAppConfigs(): Flow<List<AppConfigEntity>> = dao.observeAppConfigs()

    /**
     * Saves the global settings, preserving whichever field was not provided.
     * A blank [defaultExpectedResponse] is normalized back to the default.
     */
    suspend fun saveGlobalSettings(userAgent: String, defaultExpectedResponse: String? = null) {
        val current = dao.getGlobalSettings()
        val resolvedDefault = (defaultExpectedResponse ?: current?.defaultExpectedResponse)
            ?.trim()
            ?.ifBlank { null }
            ?: AppConfigEntity.DEFAULT_EXPECTED_RESPONSE
        dao.upsertGlobalSettings(
            GlobalSettingsEntity(
                userAgent = userAgent.trim().ifBlank { GlobalSettingsEntity.DEFAULT_USER_AGENT },
                defaultExpectedResponse = resolvedDefault
            )
        )
    }

    suspend fun setAppEnabled(packageName: String, appName: String, enabled: Boolean) {
        // The read-modify-write happens inside one Room transaction so that a
        // concurrent savePerAppForwardConfig() can neither lose the API
        // endpoint nor have it reset to the defaults by a stale REPLACE.
        database.withTransaction {
            val existing = dao.getAppConfig(packageName)
            if (existing == null) {
                // Seed new configs from the global expected response default so a
                // value set once in Settings applies to every newly configured app.
                val globalDefault = dao.getGlobalSettings()?.defaultExpectedResponse
                    ?.trim()
                    ?.ifBlank { null }
                    ?: AppConfigEntity.DEFAULT_EXPECTED_RESPONSE
                // IGNORE, not REPLACE: if another writer created the row in the
                // meantime its endpoint must survive this toggle.
                val inserted = dao.insertAppConfigIfAbsent(
                    AppConfigEntity(
                        packageName = packageName,
                        appName = appName,
                        enabled = enabled,
                        forwardEnabled = false,
                        expectedResponse = globalDefault
                    )
                )
                if (inserted == -1L) {
                    // The row already existed (insert was ignored). Apply the
                    // toggle to it instead of silently dropping it.
                    val current = dao.getAppConfig(packageName)
                    if (current != null) {
                        dao.updateEnabledState(
                            packageName = packageName,
                            appName = appName,
                            enabled = enabled,
                            forwardEnabled = if (enabled) current.forwardEnabled else false
                        )
                    }
                }
            } else {
                // Update only the toggle-related columns so a concurrent
                // savePerAppForwardConfig() can never be overwritten by a stale copy.
                dao.updateEnabledState(
                    packageName = packageName,
                    appName = appName,
                    enabled = enabled,
                    forwardEnabled = if (enabled) existing.forwardEnabled else false
                )
            }
        }
    }

    suspend fun savePerAppForwardConfig(
        packageName: String,
        appName: String,
        forwardEnabled: Boolean,
        apiUrl: String,
        httpMethod: String,
        payloadType: String,
        additionalValues: Map<String, String>,
        expectedResponse: String
    ) {
        // Same reasoning as setAppEnabled(): the endpoint and the "catch"
        // toggle are written together so a concurrent toggle cannot wipe the
        // endpoint (or a concurrent save reset the toggle).
        //
        // The reserved keys are dropped here as well as in the UI: they are
        // filled in by the notification itself, so keeping them would store
        // a value that is silently overwritten on every forward.
        val usableValues = additionalValues.filterKeys { !ForwardPayloadBuilder.isReservedPayloadKey(it) }
        database.withTransaction {
            val existing = dao.getAppConfig(packageName)
            val mergedEnabled = existing?.enabled ?: false
            dao.upsertAppConfig(
                AppConfigEntity(
                    packageName = packageName,
                    appName = appName,
                    enabled = mergedEnabled,
                    forwardEnabled = if (mergedEnabled) forwardEnabled else false,
                    apiUrl = apiUrl.trim(),
                    httpMethod = httpMethod,
                    payloadType = payloadType,
                    additionalValuesJson = AdditionalValuesCodec.encode(usableValues),
                    expectedResponse = expectedResponse.trim().ifBlank { AppConfigEntity.DEFAULT_EXPECTED_RESPONSE }
                )
            )
        }
    }
    suspend fun getAppConfig(packageName: String): AppConfigEntity? = dao.getAppConfig(packageName)

    suspend fun ingestNotification(
        packageName: String,
        appName: String,
        title: String,
        text: String,
        bigText: String,
        subText: String,
        infoText: String,
        notificationKey: String,
        postedAt: Long,
        rawExtras: String,
    ) {
        if (!dao.isPackageEnabled(packageName)) return

        // The system re-delivers onNotificationPosted() every time a
        // notification is *updated* (progress tick, action applied, media
        // metadata refresh) and replays every active notification when the
        // listener is re-bound. Without de-duplication each of those would
        // create another history row and another webhook POST for the same
        // logical notification.
        if (notificationKey.isNotBlank()) {
            val candidates = dao.findCandidatesByNotificationKey(
                packageName = packageName,
                notificationKey = notificationKey,
                sincePostedAt = postedAt - DUPLICATE_WINDOW_MILLIS,
                untilPostedAt = postedAt + DUPLICATE_WINDOW_MILLIS
            )
            if (candidates.any { it.hasSameContent(title, text, bigText, subText, infoText) }) {
                return
            }
        }

        val id = dao.insertNotification(
            NotificationRecordEntity(
                packageName = packageName,
                appName = appName,
                title = title,
                text = text,
                bigText = bigText,
                subText = subText,
                infoText = infoText,
                notificationKey = notificationKey,
                postedAt = postedAt,
                rawExtras = rawExtras,
            )
        )

        val appConfig = dao.getAppConfig(packageName)
        if (appConfig?.forwardEnabled == true && appConfig.apiUrl.isNotBlank()) {
            enqueueForward(id)
        } else {
            // No forward is scheduled for this record, so it must not keep the
            // "pending" status: the history prune spares pending rows, and
            // rows that are never forwarded would accumulate without bound.
            dao.updateForwardResult(
                id = id,
                status = ForwardStatus.SKIPPED,
                error = "",
                forwardedAt = 0L
            )
        }
    }

    /**
     * Keeps the history bounded. Runs after the notification has been
     * stored and its forward scheduled: pruning first could delete the row
     * the pending WorkManager job is about to read.
     *
     * Rows that are still pending are spared from the prune, so the backlog
     * of pending rows has to be capped separately. Otherwise a device that
     * cannot reach the endpoint for a long time (every forward stays queued)
     * would grow the table without bound. The excess rows are marked as
     * failed instead of deleted, so the user can see that they were never
     * delivered and can resend them.
     */
    suspend fun pruneHistory() {
        val excessPending = excessPendingIds()
        if (excessPending.isNotEmpty()) {
            dao.markForwardFailed(
                ids = excessPending,
                error = "Not delivered: the forward backlog was too large"
            )
        }
        dao.pruneToLimit(HISTORY_LIMIT)
    }

    /**
     * The pending rows that have been waiting long enough to be given up on.
     *
     * The pending rows are the ones the queued WorkManager jobs are about to
     * read, so the newest ones are kept and the oldest ones are given up on.
     * The returned ids are marked as failed rather than deleted, so the user
     * can see that they were never delivered and can resend them.
     */
    suspend fun excessPendingIds(): List<Long> {
        val pending = dao.getPendingForwardIds(PENDING_BACKLOG_LIMIT + 1)
        return excessPendingIds(pending)
    }

    suspend fun getNotificationById(id: Long): NotificationRecordEntity? = dao.getNotificationById(id)

    suspend fun updateForwardResult(id: Long, status: String, error: String, forwardedAt: Long) {
        dao.updateForwardResult(id, status, error, forwardedAt)
    }

    /**
     * Resets a record back to the pending state so it can be forwarded again
     * (manual resend).
     *
     * The previous error message is kept: the new attempt has not run yet,
     * so clearing the message would leave the row showing "pending" with no
     * explanation if the resend never reached the endpoint. The worker
     * replaces the message with its own result.
     */
    suspend fun markForwardPending(id: Long) {
        dao.resetForwardStatus(id, ForwardStatus.NOT_SENT)
    }

    suspend fun getGlobalSettingsSync(): GlobalSettingsEntity {
        val value = dao.getGlobalSettings() ?: return GlobalSettingsEntity()
        return value.copy(
            userAgent = value.userAgent.ifBlank { GlobalSettingsEntity.DEFAULT_USER_AGENT },
            defaultExpectedResponse = value.defaultExpectedResponse.ifBlank {
                AppConfigEntity.DEFAULT_EXPECTED_RESPONSE
            }
        )
    }

    fun getInstalledApps(): List<InstalledAppItem> {
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .asSequence()
            .filter { appInfo ->
                shouldIncludeApp(
                    packageName = appInfo.packageName,
                    appFlags = appInfo.flags,
                    currentPackageName = context.packageName
                )
            }
            .map { appInfo ->
                InstalledAppItem(
                    packageName = appInfo.packageName,
                    appName = pm.getApplicationLabel(appInfo)?.toString().orEmpty().ifBlank {
                        appInfo.packageName
                    }
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appName.lowercase() }
            .toList()

        return apps
    }

    suspend fun checkAppUpdate(): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    // The most common cause is a release repository that is
                    // private or gone: GitHub answers 404 to an
                    // unauthenticated request either way. The status is
                    // reported to the caller so the reason is not hidden
                    // behind a generic "failed to check for updates".
                    Log.w(TAG, "Update check against $LATEST_RELEASE_URL returned HTTP ${response.code}")
                    return@withContext AppUpdateCheckResult.Failure(response.code)
                }

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext AppUpdateCheckResult.Failure()

                val json = JSONObject(body)
                val latestTag = json.optString("tag_name").removePrefix("v").trim()
                if (latestTag.isBlank()) return@withContext AppUpdateCheckResult.Failure()

                val currentVersion = resolveCurrentVersionName()
                if (compareVersions(latestTag, currentVersion) <= 0) {
                    return@withContext AppUpdateCheckResult.NoUpdate
                }

                val releaseUrl = json.optString("html_url").ifBlank { PUBLIC_REPO_URL }
                val releaseNotes = json.optString("body").trim()
                val assets = json.optJSONArray("assets")
                val apkDownloadUrl = buildList {
                    if (assets != null) {
                        for (index in 0 until assets.length()) {
                            val asset = assets.optJSONObject(index) ?: continue
                            val name = asset.optString("name")
                            val url = asset.optString("browser_download_url")
                            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                                add(url)
                            }
                        }
                    }
                }.firstOrNull() ?: releaseUrl

                AppUpdateCheckResult.Available(
                    AppUpdateInfo(
                        versionName = latestTag,
                        releaseNotes = releaseNotes,
                        releaseUrl = releaseUrl,
                        downloadUrl = apkDownloadUrl,
                    )
                )
            }
        }.getOrElse { AppUpdateCheckResult.Failure() }
    }

    suspend fun getAvailableAppUpdate(): AppUpdateInfo? {
        return when (val result = checkAppUpdate()) {
            is AppUpdateCheckResult.Available -> result.update
            AppUpdateCheckResult.NoUpdate -> null
            is AppUpdateCheckResult.Failure -> null
        }
    }

    /**
     * Enqueues the forward work for a notification. With [force] = true the
     * work is replaced (cancelling any in-flight retry) so a manual resend
     * always starts a fresh attempt.
     *
     * Returns true when the work was scheduled. A failure to schedule is
     * recorded on the row: without it the notification would sit in the
     * history as "pending" forever, with no work scheduled and no error
     * shown.
     */
    suspend fun enqueueForward(notificationId: Long, force: Boolean = false): Boolean {
        val request = OneTimeWorkRequestBuilder<ForwardNotificationWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                10,
                TimeUnit.SECONDS
            )
            .setInputData(workDataOf(ForwardNotificationWorker.KEY_NOTIFICATION_ID to notificationId))
            .build()

        return try {
            // WorkManager enqueues on its own executor and reports the
            // outcome through the returned Operation. Waiting for it is what
            // makes an asynchronous scheduling failure visible; catching only
            // the synchronous call would miss it and leave the row pending
            // forever with no work scheduled.
            WorkManager.getInstance(context).enqueueUniqueWork(
                "forward_notification_$notificationId",
                if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            ).await()
            true
        } catch (e: CancellationException) {
            // The caller was cancelled (the listener service is going away).
            // That is not a scheduling failure and must not be recorded as one.
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not schedule the forward for notification $notificationId", e)
            updateForwardResult(
                id = notificationId,
                status = ForwardStatus.FAILED,
                error = "Could not schedule the forward: ${e.message ?: e.javaClass.simpleName}",
                forwardedAt = 0L
            )
            false
        }
    }

    companion object {
        fun shouldIncludeApp(
            packageName: String,
            appFlags: Int,
            currentPackageName: String,
        ): Boolean {
            if (packageName == currentPackageName) return false

            val isSystemApp = appFlags and ApplicationInfo.FLAG_SYSTEM != 0
            val isUpdatedSystemApp = appFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
            return !isSystemApp || isUpdatedSystemApp
        }

        fun fromWorker(worker: CoroutineWorker): NotificationRepository {
            return NotificationRepository(worker.applicationContext)
        }

        /** Maximum number of notification records kept in the local history. */
        const val HISTORY_LIMIT = 5000

        /**
         * Maximum number of notifications that may stay in the "waiting to be
         * forwarded" state at the same time.
         *
         * Pending rows are spared from the history prune, so this is what
         * keeps the table bounded when the device cannot reach the endpoint
         * for a long time.
         */
        const val PENDING_BACKLOG_LIMIT = 500

        /**
         * The pending rows that have waited long enough to be given up on.
         *
         * [pendingIds] must be ordered newest first (the newest rows are the
         * ones the queued WorkManager jobs read first). The rows beyond the
         * backlog limit are returned; the caller marks them as failed so
         * they become prunable and the user can resend them.
         */
        fun excessPendingIds(pendingIds: List<Long>): List<Long> =
            pendingIds.drop(PENDING_BACKLOG_LIMIT)

        private const val TAG = "NotiHookRepository"

        /**
         * How far the post time of a capture may differ from the post time of
         * an earlier capture of the same notification key for the two to be
         * considered the same notification.
         *
         * The system hands out the *same* key for every notification an app
         * posts with the same id and tag, so the key alone cannot tell an
         * update apart from a genuinely new notification. The window keeps
         * the check tight: a replayed notification (the system re-delivers
         * every active notification when the listener is re-bound, with the
         * original post time) and a burst of updates fall inside it, while a
         * notification posted much later with the same key is still recorded.
         */
        const val DUPLICATE_WINDOW_MILLIS = 2_000L

        /**
         * The repository that holds the public releases.
         *
         * The update check runs on the device without any GitHub
         * credentials, so this repository has to be PUBLIC: GitHub answers
         * 404 to an unauthenticated request for a private repository, which
         * is indistinguishable from a repository that does not exist.
         *
         * Both this constant and [LATEST_RELEASE_URL] have to be changed
         * together when the repository is renamed or made public.
         */
        private const val PUBLIC_REPO_URL = "https://github.com/RMz17X/NotiHook-Private"
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/RMz17X/NotiHook-Private/releases/latest"

        /**
         * Compares two version strings like "1.10.0" or "1.2-rc1".
         * Numeric segments are compared numerically, and a missing segment
         * sorts below a numeric segment but above a pre-release suffix
         * (so "1.0" < "1.0.1" and "1.0-rc1" < "1.0").
         */
        private fun compareVersions(left: String, right: String): Int {
            val leftParts = left.removePrefix("v").split('.', '-', '_')
            val rightParts = right.removePrefix("v").split('.', '-', '_')
            val maxSize = maxOf(leftParts.size, rightParts.size)

            for (index in 0 until maxSize) {
                val leftPart = leftParts.getOrNull(index)
                val rightPart = rightParts.getOrNull(index)

                val result = when {
                    leftPart == null -> if (rightPart?.toIntOrNull() != null) -1 else 1
                    rightPart == null -> if (leftPart.toIntOrNull() != null) 1 else -1
                    else -> {
                        val leftNum = leftPart.toIntOrNull()
                        val rightNum = rightPart.toIntOrNull()
                        when {
                            leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                            leftNum != null -> 1
                            rightNum != null -> -1
                            leftPart == rightPart -> 0
                            else -> leftPart.compareTo(rightPart)
                        }
                    }
                }

                if (result != 0) return result
            }

            return 0
        }
    }

    private fun resolveCurrentVersionName(): String {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        return packageInfo.versionName?.removePrefix("v")?.trim().orEmpty()
    }
}
