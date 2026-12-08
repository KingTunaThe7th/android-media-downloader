package dev.mediagrab.data.extract.site

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RedditResolverTest {

    private val resolver = RedditResolver(OkHttpClient())

    @Test
    fun `finds the post id in comment links`() {
        assertEquals(
            "1ydgmf5",
            resolver.postId("https://www.reddit.com/r/FitGirlRepack/comments/1ydgmf5/if_you_have_a_low_end_/"),
        )
        assertEquals("1ydgmf5", resolver.postId("https://old.reddit.com/comments/1ydgmf5.json"))
        // /s/<shareId> carries no post id — the redirect has to supply it.
        assertNull(resolver.postId("https://www.reddit.com/r/FitGirlRepack/s/5f7MoBoieM"))
    }

    @Test
    fun `reads the dash video url from the listing`() {
        val json = """
            [{"kind":"Listing","data":{"children":[{"kind":"t3","data":
              {"secure_media":{"reddit_video":
                {"fallback_url":"https://v.redd.it/abc123/DASH_720.mp4?source=fallback","duration":31}
              }}
            }]}},
            {"kind":"Listing","data":{"children":[]}}]
        """.trimIndent()

        assertEquals("https://v.redd.it/abc123/DASH_720.mp4", resolver.videoUrlFrom(json))
    }

    @Test
    fun `falls back to a crosspost parent and to media`() {
        val crosspost = """
            [{"data":{"children":[{"data":{"crosspost_parent_list":[
              {"secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/zzz/DASH_480.mp4?x=1"}}}
            ]}}]}}]
        """.trimIndent()
        assertEquals("https://v.redd.it/zzz/DASH_480.mp4", resolver.videoUrlFrom(crosspost))

        val media = """
            [{"data":{"children":[{"data":{"media":{"reddit_video":
              {"fallback_url":"https://v.redd.it/y/DASH_360.mp4"}
            }}}]}}]
        """.trimIndent()
        assertEquals("https://v.redd.it/y/DASH_360.mp4", resolver.videoUrlFrom(media))
    }

    @Test
    fun `a text post has no video`() {
        val json = """[{"data":{"children":[{"data":{"selftext":"hello","is_video":false}}]}}]"""
        assertNull(resolver.videoUrlFrom(json))
        assertNull(resolver.videoUrlFrom("not json at all"))
        assertNull(resolver.videoUrlFrom(""))
    }
}
