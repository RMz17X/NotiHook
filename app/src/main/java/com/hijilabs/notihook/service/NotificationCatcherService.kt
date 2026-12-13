package com.hijilabs.notihook.service

import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.hijilabs.notihook.data.NotificationRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class NotificationCatcherService : NotificationListenerService() {

    private companion object {
        const val TAG = "NotiHookCatcher"
    }

    // A failing ingest must never take the whole app down: the listener runs
    // for the whole session and a transient storage error would otherwise
    // reach the thread's default uncaught-exception handler and kill the
    // process (SupervisorJob only isolates sibling coroutines, it does not
    // absorb exceptions).
    private val scope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.IO +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Notification ingest failed", e) }
    )
    // Reuse a single repository instance instead of building one (and its
    // OkHttpClient/connection pool) for every posted notification.
    private val repository by lazy { NotificationRepository(applicationContext) }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val safeSbn = sbn ?: return
        val notification = safeSbn.notification ?: return
        val extras = notification.extras ?: return

        val packageName = safeSbn.packageName
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: Exception) {
            packageName
        }

        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val bigText = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        val subText = extras.getCharSequence("android.subText")?.toString().orEmpty()
        val infoText = extras.getCharSequence("android.infoText")?.toString().orEmpty()

        val rawExtras = try {
            JSONObject().apply {
                extras.keySet().forEach { key ->
                    put(key, extras.valueAsString(key))
                }
            }.toString()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to serialize notification extras", e)
            "{}"
        }

        scope.launch {
            // onDestroy() cancels this scope. If the cancellation lands between
            // storing the record and scheduling the forward, the notification
            // would be stored as NOT_SENT and never forwarded. NonCancellable
            // keeps the store+schedule pair atomic with respect to the
            // service teardown.
            //
            // The history prune is deliberately outside that block: it is a
            // DELETE over the whole table and it is not part of the pair that
            // has to survive a teardown. Holding the teardown for it would
            // stall NotificationListenerService.onDestroy() on the main
            // thread.
            withContext(NonCancellable) {
                repository.ingestNotification(
                    packageName = packageName,
                    appName = appName,
                    title = title,
                    text = text,
                    bigText = bigText,
                    subText = subText,
                    infoText = infoText,
                    notificationKey = safeSbn.key.orEmpty(),
                    postedAt = safeSbn.postTime,
                    rawExtras = rawExtras,
                )
            }
            repository.pruneHistory()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun Bundle.valueAsString(key: String): String {
        @Suppress("DEPRECATION")
        val value = get(key) ?: return ""
        return when (value) {
            is Array<*> -> value.joinToString(",") { it?.toString() ?: "" }
            is IntArray -> value.joinToString(",")
            is LongArray -> value.joinToString(",")
            is FloatArray -> value.joinToString(",")
            is DoubleArray -> value.joinToString(",")
            is BooleanArray -> value.joinToString(",")
            is ByteArray -> value.joinToString(",")
            is ShortArray -> value.joinToString(",")
            is CharArray -> value.joinToString(",")
            else -> value.toString()
        }
    }
}
