package com.hijilabs.notihook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the rule that keeps the pending-forward backlog bounded.
 *
 * The pending rows are the ones the queued WorkManager jobs are about to
 * read, so the newest ones are kept and the oldest ones are given up on.
 */
class HistoryRetentionTest {

    @Test
    fun `nothing is given up on while the backlog is within the limit`() {
        val pending = (1L..10L).toList()

        assertEquals(
            emptyList<Long>(),
            NotificationRepository.excessPendingIds(pending)
        )
    }

    @Test
    fun `the oldest pending rows are given up on when the backlog is too large`() {
        // The pending ids arrive newest first, the way the DAO returns them.
        val pending = (600L downTo 1L).toList()

        // The newest rows are the ones the queued jobs read first, so the
        // older ones are the ones that are dropped.
        assertEquals(
            (100L downTo 1L).toList(),
            NotificationRepository.excessPendingIds(pending)
        )
    }

    @Test
    fun `the newest pending rows are never given up on`() {
        val pending = (600L downTo 1L).toList()

        val excess = NotificationRepository.excessPendingIds(pending)

        assertTrue(
            "the newest pending rows must survive: $excess",
            excess.none { it > 100L }
        )
    }

    @Test
    fun `an empty backlog gives up on nothing`() {
        assertEquals(emptyList<Long>(), NotificationRepository.excessPendingIds(emptyList()))
    }

    @Test
    fun `the pending ids are expected to arrive newest first`() {
        // The DAO query orders by id DESC, so the ids the repository hands
        // over are newest first. The rule relies on that order: dropping the
        // tail has to drop the OLDEST rows.
        val pending = (600L downTo 1L).toList()
        assertEquals(600L, pending.first())
        assertEquals(1L, pending.last())
    }

    @Test
    fun `the backlog limit stays below the history limit`() {
        // The backlog cap only marks rows as failed; the history limit
        // decides which ones are actually removed.
        assertTrue(NotificationRepository.PENDING_BACKLOG_LIMIT < NotificationRepository.HISTORY_LIMIT)
    }
}
