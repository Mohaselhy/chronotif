package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppStackPreviewTest {
    @Test fun plainNotificationHasNoMessagePreview() {
        assertNull(appStackPreviewMessage<String>(null))
        assertNull(appStackPreviewMessage(emptyList<String>()))
    }

    @Test fun oneMessageRetainsExistingPreview() {
        assertEquals("only", appStackPreviewMessage(listOf("only")))
    }

    @Test fun multipleMessagesUseNewestWithoutRemovingAny() {
        val messages = listOf("older", "newer", "newest")
        assertEquals("newest", appStackPreviewMessage(messages))
        assertEquals(listOf("older", "newer", "newest"), messages)
    }
}
