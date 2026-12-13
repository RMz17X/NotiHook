package com.hijilabs.notihook.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NotificationCatcherDao {

    @Insert
    suspend fun insertNotification(record: NotificationRecordEntity): Long

    @Query(
        """
        SELECT * FROM notification_records
        WHERE packageName IN (SELECT packageName FROM app_configs WHERE enabled = 1)
        ORDER BY postedAt DESC
        """
    )
    fun observeEnabledHistories(): Flow<List<NotificationRecordEntity>>

    @Query("SELECT * FROM notification_records WHERE id = :id LIMIT 1")
    suspend fun getNotificationById(id: Long): NotificationRecordEntity?

    /**
     * Returns the records captured for the same logical notification
     * ([notificationKey] is stable across updates of one notification) whose
     * post time lies within the given window around [postedAt].
     *
     * Used to de-duplicate the "updated notification" callbacks the system
     * delivers. The candidates are filtered by content in the repository (see
     * [NotificationRecordEntity.hasSameContent]) so the content comparison
     * stays exact and unit-testable.
     */
    @Query(
        """
        SELECT * FROM notification_records
        WHERE packageName = :packageName
          AND notificationKey = :notificationKey
          AND postedAt >= :sincePostedAt
          AND postedAt <= :untilPostedAt
        ORDER BY id DESC
        """
    )
    suspend fun findCandidatesByNotificationKey(
        packageName: String,
        notificationKey: String,
        sincePostedAt: Long,
        untilPostedAt: Long
    ): List<NotificationRecordEntity>

    @Query(
        """
        UPDATE notification_records
        SET forwardStatus = :status,
            forwardError = :error,
            forwardedAt = :forwardedAt
        WHERE id = :id
        """
    )
    suspend fun updateForwardResult(id: Long, status: String, error: String, forwardedAt: Long)

    @Query(
        """
        UPDATE notification_records
        SET forwardStatus = :status,
            forwardedAt = 0
        WHERE id = :id
        """
    )
    suspend fun resetForwardStatus(id: Long, status: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppConfig(config: AppConfigEntity)

    @Query(
        """
        UPDATE app_configs
        SET enabled = :enabled,
            appName = :appName,
            forwardEnabled = :forwardEnabled
        WHERE packageName = :packageName
        """
    )
    suspend fun updateEnabledState(packageName: String, appName: String, enabled: Boolean, forwardEnabled: Boolean)

    @Query("SELECT * FROM app_configs")
    fun observeAppConfigs(): Flow<List<AppConfigEntity>>

    @Query("SELECT * FROM app_configs WHERE packageName = :packageName LIMIT 1")
    suspend fun getAppConfig(packageName: String): AppConfigEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM app_configs WHERE packageName = :packageName AND enabled = 1)")
    suspend fun isPackageEnabled(packageName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGlobalSettings(settings: GlobalSettingsEntity)

    @Query("SELECT * FROM global_settings WHERE id = 1 LIMIT 1")
    fun observeGlobalSettings(): Flow<GlobalSettingsEntity?>

    @Query("SELECT * FROM global_settings WHERE id = 1 LIMIT 1")
    suspend fun getGlobalSettings(): GlobalSettingsEntity?

    /**
     * Keeps the history bounded. Retention is ordered by insertion order
     * ([NotificationRecordEntity.id]) rather than
     * [NotificationRecordEntity.postedAt]: the system replays active
     * notifications with their original post time when the listener is
     * re-bound, so a freshly captured row can carry an old timestamp and
     * would otherwise be pruned immediately.
     *
     * Rows that still owe a forward ([ForwardStatus.NOT_SENT] /
     * [ForwardStatus.RETRYING]) are never pruned, otherwise the pending
     * WorkManager job would find no record and silently drop the webhook.
     *
     * To keep that exception from growing the table without bound, the
     * pending rows beyond the allowed backlog are first marked as failed
     * (see [getPendingForwardIds] and
     * [NotificationRepository.excessPendingIds]) and become prunable.
     */
    @Query(
        """
        DELETE FROM notification_records
        WHERE id NOT IN (
            SELECT id FROM notification_records
            ORDER BY id DESC
            LIMIT :limit
        )
        AND forwardStatus NOT IN ('NOT_SENT', 'RETRYING')
        """
    )
    suspend fun pruneToLimit(limit: Int)

    /**
     * The ids of the rows that still owe a forward, newest first.
     *
     * Used to cap the pending backlog: the newest rows are the ones the
     * queued WorkManager jobs are about to read, the older ones have been
     * waiting long enough to be given up on.
     */
    @Query(
        """
        SELECT id FROM notification_records
        WHERE forwardStatus IN ('NOT_SENT', 'RETRYING')
        ORDER BY id DESC
        LIMIT :maxRows
        """
    )
    suspend fun getPendingForwardIds(maxRows: Int): List<Long>

    /**
     * Marks the given rows as failed so they can be pruned.
     */
    @Query(
        """
        UPDATE notification_records
        SET forwardStatus = 'FAILED',
            forwardError = :error
        WHERE id IN (:ids)
        """
    )
    suspend fun markForwardFailed(ids: List<Long>, error: String)

    /**
     * Creates the row for a newly enabled app without ever overwriting an
     * existing configuration. [OnConflictStrategy.IGNORE] keeps a concurrent
     * save of the API endpoint safe: the insert is dropped instead of
     * replacing (and therefore resetting) the row another writer just
     * populated.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAppConfigIfAbsent(config: AppConfigEntity): Long
}
