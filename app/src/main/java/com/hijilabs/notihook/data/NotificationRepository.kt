package com.hijilabs.notihook.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.hijilabs.notihook.forward.AdditionalValuesCodec
import com.hijilabs.notihook.worker.ForwardNotificationWorker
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
    data object Failure : AppUpdateCheckResult
}

class NotificationRepository(private val context: Context) {
    private val dao = AppDatabase.getInstance(context).notificationCatcherDao()
    private val httpClient = OkHttpClient()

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
        val existing = dao.getAppConfig(packageName)
        if (existing == null) {
            // Seed new configs from the global expected response default so a
            // value set once in Settings applies to every newly configured app.
            val globalDefault = dao.getGlobalSettings()?.defaultExpectedResponse
                ?.trim()
                ?.ifBlank { null }
                ?: AppConfigEntity.DEFAULT_EXPECTED_RESPONSE
            dao.upsertAppConfig(
                AppConfigEntity(
                    packageName = packageName,
                    appName = appName,
                    enabled = enabled,
                    forwardEnabled = false,
                    expectedResponse = globalDefault
                )
            )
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
        val existing = dao.getAppConfig(packageName)
        val mergedEnabled = existing?.enabled ?: false
        val config = AppConfigEntity(
            packageName = packageName,
            appName = appName,
            enabled = mergedEnabled,
            forwardEnabled = if (mergedEnabled) forwardEnabled else false,
            apiUrl = apiUrl.trim(),
            httpMethod = httpMethod,
            payloadType = payloadType,
            additionalValuesJson = AdditionalValuesCodec.encode(additionalValues),
            expectedResponse = expectedResponse.trim().ifBlank { AppConfigEntity.DEFAULT_EXPECTED_RESPONSE }
        )
        dao.upsertAppConfig(config)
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

        dao.pruneToLimit(5000)

        val appConfig = dao.getAppConfig(packageName)
        if (appConfig?.forwardEnabled == true && appConfig.apiUrl.isNotBlank()) {
            enqueueForward(id)
        }
    }

    suspend fun getNotificationById(id: Long): NotificationRecordEntity? = dao.getNotificationById(id)

    suspend fun updateForwardResult(id: Long, status: String, error: String, forwardedAt: Long) {
        dao.updateForwardResult(id, status, error, forwardedAt)
    }

    /** Resets a record back to the pending state so it can be forwarded again (manual resend). */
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
                if (!response.isSuccessful) return@withContext AppUpdateCheckResult.Failure

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext AppUpdateCheckResult.Failure

                val json = JSONObject(body)
                val latestTag = json.optString("tag_name").removePrefix("v").trim()
                if (latestTag.isBlank()) return@withContext AppUpdateCheckResult.Failure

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
        }.getOrElse { AppUpdateCheckResult.Failure }
    }

    suspend fun getAvailableAppUpdate(): AppUpdateInfo? {
        return when (val result = checkAppUpdate()) {
            is AppUpdateCheckResult.Available -> result.update
            AppUpdateCheckResult.NoUpdate -> null
            AppUpdateCheckResult.Failure -> null
        }
    }

    /**
     * Enqueues the forward work for a notification. With [force] = true the
     * work is replaced (cancelling any in-flight retry) so a manual resend
     * always starts a fresh attempt.
     */
    fun enqueueForward(notificationId: Long, force: Boolean = false) {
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

        WorkManager.getInstance(context).enqueueUniqueWork(
            "forward_notification_$notificationId",
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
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

        private const val PUBLIC_REPO_URL = "https://github.com/rickicode/NotiHook"
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/rickicode/NotiHook/releases/latest"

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
