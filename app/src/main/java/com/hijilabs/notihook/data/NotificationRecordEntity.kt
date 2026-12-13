package com.hijilabs.notihook.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "notification_records")
data class NotificationRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val bigText: String,
    val subText: String,
    val infoText: String,
    val notificationKey: String,
    val postedAt: Long,
    val rawExtras: String,
    val forwardStatus: String = ForwardStatus.NOT_SENT,
    val forwardError: String = "",
    val forwardedAt: Long = 0L
) {
    /**
     * True when this record carries exactly the same visible content as the
     * supplied notification fields. Used to recognise an *update* of an
     * already captured notification (identical content, new callback) so it
     * is not stored and forwarded a second time.
     */
    fun hasSameContent(
        title: String,
        text: String,
        bigText: String,
        subText: String,
        infoText: String
    ): Boolean =
        this.title == title &&
            this.text == text &&
            this.bigText == bigText &&
            this.subText == subText &&
            this.infoText == infoText
}

object ForwardStatus {
    const val NOT_SENT = "NOT_SENT"
    const val SUCCESS = "SUCCESS"
    const val FAILED = "FAILED"
    const val SKIPPED = "SKIPPED"
    const val RETRYING = "RETRYING"

    /**
     * A record can be sent again when the forward did not succeed.
     *
     * NOT_SENT counts as resendable because a notification can be stored
     * without ever being scheduled for forwarding (for example when the
     * process is killed between storing the record and enqueueing the work).
     * SKIPPED counts as well: the app may have had forwarding turned off at
     * capture time and the user may want to push it after enabling it.
     */
    fun canResend(status: String): Boolean =
        status == FAILED || status == NOT_SENT || status == SKIPPED
}
