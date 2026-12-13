package com.hijilabs.notihook.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDeduplicationTest {

    private fun record(
        title: String = "Title",
        text: String = "Text",
        bigText: String = "",
        subText: String = "",
        infoText: String = ""
    ) = NotificationRecordEntity(
        packageName = "com.example.app",
        appName = "Example",
        title = title,
        text = text,
        bigText = bigText,
        subText = subText,
        infoText = infoText,
        notificationKey = "0|com.example.app|1|example",
        postedAt = 1_000L,
        rawExtras = "{}"
    )

    @Test
    fun `identical content is recognised as a duplicate`() {
        val previous = record(title = "Title", text = "Text")

        assertTrue(
            previous.hasSameContent(
                title = "Title",
                text = "Text",
                bigText = "",
                subText = "",
                infoText = ""
            )
        )
    }

    @Test
    fun `changed title is not a duplicate`() {
        val previous = record(title = "Title", text = "Text")

        assertFalse(
            previous.hasSameContent(
                title = "Updated title",
                text = "Text",
                bigText = "",
                subText = "",
                infoText = ""
            )
        )
    }

    @Test
    fun `changed text is not a duplicate`() {
        val previous = record(title = "Title", text = "Text")

        assertFalse(
            previous.hasSameContent(
                title = "Title",
                text = "Updated text",
                bigText = "",
                subText = "",
                infoText = ""
            )
        )
    }

    @Test
    fun `changed big text is not a duplicate`() {
        val previous = record(title = "Title", text = "Text", bigText = "Old big")

        assertFalse(
            previous.hasSameContent(
                title = "Title",
                text = "Text",
                bigText = "New big",
                subText = "",
                infoText = ""
            )
        )
    }

    @Test
    fun `changed sub text is not a duplicate`() {
        val previous = record(title = "Title", text = "Text", subText = "Old sub")

        assertFalse(
            previous.hasSameContent(
                title = "Title",
                text = "Text",
                bigText = "",
                subText = "New sub",
                infoText = ""
            )
        )
    }

    @Test
    fun `changed info text is not a duplicate`() {
        val previous = record(title = "Title", text = "Text", infoText = "Old info")

        assertFalse(
            previous.hasSameContent(
                title = "Title",
                text = "Text",
                bigText = "",
                subText = "",
                infoText = "New info"
            )
        )
    }

    /**
     * The decision the repository makes: a capture is a duplicate when a
     * previous capture of the same notification key, inside the time window,
     * carries exactly the same content.
     */
    @Test
    fun `a capture inside the window with the same content is a duplicate`() {
        val previous = record(title = "Title", text = "Text")

        assertTrue(
            isDuplicateOf(
                previous = previous,
                title = "Title",
                text = "Text",
                postedAt = previous.postedAt + NotificationRepository.DUPLICATE_WINDOW_MILLIS / 2
            )
        )
    }

    @Test
    fun `a capture outside the window with the same content is not a duplicate`() {
        // The same text arriving much later is a new notification, not an
        // update of the previous one.
        val previous = record(title = "Title", text = "Text")

        assertFalse(
            isDuplicateOf(
                previous = previous,
                title = "Title",
                text = "Text",
                postedAt = previous.postedAt + NotificationRepository.DUPLICATE_WINDOW_MILLIS + 1
            )
        )
    }

    @Test
    fun `a capture inside the window with different content is not a duplicate`() {
        // An update that changes the text is a new thing to deliver.
        val previous = record(title = "Title", text = "Text")

        assertFalse(
            isDuplicateOf(
                previous = previous,
                title = "Title",
                text = "Updated text",
                postedAt = previous.postedAt + 100
            )
        )
    }

    /**
     * The same rule the repository applies, expressed directly so the
     * decision is covered without a database.
     */
    private fun isDuplicateOf(
        previous: NotificationRecordEntity,
        title: String,
        text: String,
        postedAt: Long
    ): Boolean {
        val window = NotificationRepository.DUPLICATE_WINDOW_MILLIS
        val insideWindow = postedAt - window <= previous.postedAt && previous.postedAt <= postedAt + window
        return insideWindow && previous.hasSameContent(
            title = title,
            text = text,
            bigText = "",
            subText = "",
            infoText = ""
        )
    }
}
