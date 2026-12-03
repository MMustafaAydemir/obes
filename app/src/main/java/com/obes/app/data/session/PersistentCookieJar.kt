package com.obes.app.data.session

import com.obes.app.data.remote.hasSameOrigin
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class PersistentCookieJar internal constructor(
    private val origin: HttpUrl,
    private val persistence: CookiePersistence,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : CookieJar {
    override fun loadForRequest(url: HttpUrl): List<Cookie> = runBlocking { currentCookies(url) }

    internal suspend fun currentCookies(url: HttpUrl): List<Cookie> {
        if (!origin.hasSameOrigin(url)) return emptyList()
        val now = nowMillis()
        return persistence.read().cookies.filter { it.isAlive(now) }
            .map(StoredObsCookie::toCookie)
            .filter { it.matches(url) }
            .sortedByDescending { it.path.length }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!origin.hasSameOrigin(url) || cookies.isEmpty()) return
        runBlocking {
            val now = nowMillis()
            persistence.update { existing ->
                val current = existing.cookies.filter { it.isAlive(now) }
                    .associateByTo(linkedMapOf(), StoredObsCookie::identity)
                for (cookie in cookies) {
                    if (!url.host.equals(cookie.domain, ignoreCase = true) &&
                        (cookie.hostOnly || !url.host.endsWith(".${cookie.domain}"))
                    ) continue
                    val record = StoredObsCookie(cookie)
                    if (record.isAlive(now)) current[record.identity] = record
                    else current.remove(record.identity)
                }
                existing.copy(cookies = current.values.toList())
            }
        }
    }

    suspend fun clearSession() {
        persistence.update { StoredObsSession() }
    }

    internal suspend fun importSession(source: PersistentCookieJar, userAgent: String) {
        require(origin.hasSameOrigin(source.origin))
        val current = source.persistence.read().copy(userAgent = userAgent)
        persistence.update { current }
    }

    internal fun userAgent(): String? = runBlocking { persistence.read().userAgent }

    internal suspend fun importWebViewHeaders(
        headers: List<Pair<HttpUrl, String>>,
        userAgent: String? = null,
        required: Set<String> = emptySet(),
        landingUrl: HttpUrl = origin,
    ): Boolean {
        val observed = mutableListOf<Cookie>()
        headers.sortedBy { (url, _) -> url.encodedPath.length }.forEach { (url, header) ->
            if (!origin.hasSameOrigin(url)) return@forEach
            val cookies = header.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
                .distinctBy { it.name }
            for (cookie in cookies) {
                if (observed.any { it.name == cookie.name && it.value == cookie.value && it.matches(url) }) {
                    continue
                }
                observed += Cookie.Builder().name(cookie.name).value(cookie.value)
                    .hostOnlyDomain(origin.host).path(url.encodedPath).secure().httpOnly().build()
            }
        }
        val available = observed.filter { it.value.isNotEmpty() && it.matches(landingUrl) }.mapTo(hashSetOf()) { it.name }
        if (observed.isEmpty() || !available.containsAll(required)) return false
        val browserAgent = userAgent?.takeIf { it.isNotBlank() && it.all { char -> char in ' '..'~' } }
        persistence.update { StoredObsSession(observed.map(::StoredObsCookie), browserAgent) }
        return true
    }
}
