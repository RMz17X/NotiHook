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
}
