package dev.mediagrab.data.net

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * In-memory cookie store shared by the resolver and the downloader.
 *
 * Many tube sites mint a session when you load the page and then refuse the media URL without
 * it (they answer with a 37-byte placeholder GIF instead of the file). Sharing one jar between
 * "fetch the page" and "download the file" is what makes those sites work.
 */
class MemoryCookieJar : CookieJar {

    private val store = LinkedHashMap<String, MutableList<Cookie>>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val bucket = store.getOrPut(url.host) { mutableListOf() }
        for (cookie in cookies) {
            bucket.removeAll { it.name == cookie.name }
            bucket += cookie
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        store[url.host].orEmpty().filter { it.matches(url) }

    @Synchronized
    fun clear() = store.clear()
}
