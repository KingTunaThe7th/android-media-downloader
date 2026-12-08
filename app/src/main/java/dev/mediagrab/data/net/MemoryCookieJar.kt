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

    private val cookies = mutableListOf<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        for (cookie in cookies) {
            this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain }
            this.cookies += cookie
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }

    @Synchronized
    fun clear() = cookies.clear()

    @Synchronized
    fun size(): Int = cookies.size

    /**
     * Replaces the jar contents with cookies pasted from a browser (Netscape `cookies.txt`).
     * Returns how many lines were accepted; unparseable lines are skipped, not thrown.
     */
    @Synchronized
    fun importCookies(raw: String): Int {
        cookies.clear()
        if (raw.isBlank()) return 0
        var imported = 0
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            // domain \t includeSubdomains \t path \t secure \t expiry \t name \t value
            val fields = trimmed.split('\t')
            if (fields.size < 7) continue
            val domain = fields[0].removePrefix(".").trim()
            val path = fields[2].trim().ifBlank { "/" }
            val secure = fields[3].trim().equals("TRUE", ignoreCase = true)
            val expiry = fields[4].trim().toLongOrNull() ?: 0L
            val name = fields[5].trim()
            val value = fields[6].trim()
            if (domain.isEmpty() || name.isEmpty()) continue
            val built = runCatching {
                Cookie.Builder()
                    .name(name)
                    .value(value)
                    .path(path)
                    .apply {
                        if (fields[1].trim().equals("TRUE", ignoreCase = true)) {
                            domain(domain)
                        } else {
                            hostOnlyDomain(domain)
                        }
                    }
                    .apply { if (expiry > 0L) expiresAt(expiry * 1000L) }
                    .apply { if (secure) secure() }
                    .build()
            }.getOrNull() ?: continue
            cookies.removeAll { it.name == built.name && it.domain == built.domain }
            cookies += built
            imported++
        }
        return imported
    }
}
