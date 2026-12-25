package dev.stow.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A channel removed from its own page: YouTube's videos load again, under the name it had. */
class ChannelPageRulesTest {
    @Test fun onlyChannelsYouDontFollowLoadFromYouTube() {
        assertFalse(ChannelPageRules.loads(followed = true))
        assertTrue(ChannelPageRules.loads(followed = false))
    }

    @Test fun theHeaderAndFollowStayWhileItLoads() {
        val title = ChannelPageRules.title(current = "", lastSeen = "Test")
        assertEquals("Test", title)
        assertEquals("New name", ChannelPageRules.title("New name", "Test"))
        assertTrue(ChannelPageRules.showsHeader(followed = false, hasVideos = false, title = title))
        assertFalse("nothing known yet", ChannelPageRules.showsHeader(followed = false, hasVideos = false, title = ""))
        assertTrue(ChannelPageRules.showsHeader(followed = true, hasVideos = false, title = ""))
    }
}
