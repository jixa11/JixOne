package com.metrolist.music.utils

import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class JixLinksTest {
    private val page = JixLinks.SHARE_PAGE

    @Test
    fun youtubeLinksBecomeJixOneLinks() {
        assertEquals("$page?v=abc123", JixLinks.share("https://music.youtube.com/watch?v=abc123&si=x"))
        assertEquals("$page?v=abc123", JixLinks.share("https://youtu.be/abc123"))
        assertEquals("$page?list=PL1", JixLinks.share("https://music.youtube.com/playlist?list=PL1"))
        assertEquals("$page?b=MPREb_1", JixLinks.share("https://music.youtube.com/browse/MPREb_1"))
        assertEquals("$page?c=UC1", JixLinks.share("https://music.youtube.com/channel/UC1"))
    }

    @Test
    fun otherTextIsLeftAlone() {
        assertEquals("My playlist\n1. Song", JixLinks.share("My playlist\n1. Song"))
        assertEquals("https://music.youtube.com/playlist?list=null", JixLinks.share("https://music.youtube.com/playlist?list=null"))
        assertEquals(null, JixLinks.share(null))
    }

    @Test
    fun jixOneLinksOpenAsYouTubeMusic() {
        assertEquals("https://music.youtube.com/watch?v=abc123", JixLinks.toYouTube("jixone://open?v=abc123".toUri()).toString())
        assertEquals("https://music.youtube.com/playlist?list=PL1", JixLinks.toYouTube("$page?list=PL1".toUri()).toString())
        assertEquals("https://music.youtube.com/channel/UC1", JixLinks.toYouTube("$page?c=UC1&noapp=1".toUri()).toString())
        val yt = "https://youtu.be/abc123".toUri()
        assertEquals(yt, JixLinks.toYouTube(yt))
    }
}
