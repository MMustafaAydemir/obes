package com.obes.app.data.session

import android.webkit.CookieManager
import com.obes.app.data.remote.hasSameOrigin
import com.obes.app.domain.profile.UniversityProfile
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class WebViewCookieImporter @Inject constructor(private val cookies: ObsCookieStore) {
    /** Call after the WebView has completed a successful login. */
    suspend fun import(profile: UniversityProfile, accountId: String, landingUrl: String, userAgent: String): Boolean {
        val origin = profile.baseUrl.toHttpUrl()
        val landing = landingUrl.toHttpUrlOrNull() ?: return false
        if (!origin.hasSameOrigin(landing) || landing.username.isNotEmpty() ||
            landing.password.isNotEmpty()
        ) return false
        withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }

        val headers = withContext(Dispatchers.Main.immediate) {
            val manager = CookieManager.getInstance()
            profile.cookieProbeUrls(landing).mapNotNull { url -> manager.getCookie(url.toString())?.let { url to it } }
        }

        return cookies.open(profile, accountId).importWebViewHeaders(
            headers, userAgent, profile.requiredSessionCookies, landing,
        )
    }

}

// CookieManager exposes cookie pairs, so use only paths where the WebView actually sent them.
internal fun UniversityProfile.cookieProbeUrls(landing: HttpUrl): List<HttpUrl> {
    val configuredPages = pages.values.flatMap { page ->
        listOfNotNull(page.path, page.menu?.shellPath).map { resolvePath(it).toHttpUrl() }
    }
    return (listOf(landing, loginUrl.toHttpUrl()) + configuredPages).flatMap { url ->
        val path = url.encodedPath
        listOf(url.newBuilder().fragment(null).build()) +
            path.indices.filter { path[it] == '/' }.map { path.take(it + 1) }
            .map { url.newBuilder().encodedPath(it).query(null).fragment(null).build() }
    }.distinct()
}
