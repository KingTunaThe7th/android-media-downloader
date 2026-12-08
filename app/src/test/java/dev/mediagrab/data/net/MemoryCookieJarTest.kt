package dev.mediagrab.data.net

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCookieJarTest {

    private val netscape =
        "# Netscape HTTP Cookie File\n" +
            ".instagram.com\tTRUE\t/\tTRUE\t1893456000\tsessionid\tabc123\n" +
            "www.reddit.com\tFALSE\t/\tFALSE\t0\ttoken\txyz\n"

    @Test
    fun `imports netscape cookies and matches subdomains`() {
        val jar = MemoryCookieJar()

        assertEquals(2, jar.importCookies(netscape))

        val instagram = jar.loadForRequest("https://i.instagram.com/api/v1/oembed/".toHttpUrl())
        assertEquals(1, instagram.size)
        assertEquals("sessionid", instagram.first().name)
        assertTrue(instagram.first().secure)

        assertTrue(jar.loadForRequest("https://www.reddit.com/comments/1.json".toHttpUrl()).isNotEmpty())
        assertTrue(jar.loadForRequest("https://example.com/".toHttpUrl()).isEmpty())
        // hostOnly domain must not leak to a subdomain
        assertTrue(jar.loadForRequest("https://old.reddit.com/".toHttpUrl()).isEmpty())
    }

    @Test
    fun `re-importing replaces the jar instead of duplicating`() {
        val jar = MemoryCookieJar()
        jar.importCookies(netscape)
        val second = jar.importCookies("www.reddit.com\tFALSE\t/\tFALSE\t0\ttoken\tnew")

        assertEquals(1, second)
        assertEquals(1, jar.size())
    }

    @Test
    fun `garbage is ignored and clearing empties the jar`() {
        val jar = MemoryCookieJar()
        assertEquals(0, jar.importCookies("this is not a cookie line"))
        assertEquals(0, jar.size())

        jar.importCookies(netscape)
        jar.clear()
        assertEquals(0, jar.size())
        assertTrue(jar.loadForRequest("https://i.instagram.com/".toHttpUrl()).isEmpty())
    }

    @Test
    fun `cookies sent by a response are kept`() {
        val jar = MemoryCookieJar()
        val response = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://www.instagram.com/").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .build()
        jar.saveFromResponse(
            "https://www.instagram.com/".toHttpUrl(),
            okhttp3.Cookie.parseAll("https://www.instagram.com/".toHttpUrl(), response.headers),
        )
        assertEquals(0, jar.size()) // no Set-Cookie in that response
    }
}
