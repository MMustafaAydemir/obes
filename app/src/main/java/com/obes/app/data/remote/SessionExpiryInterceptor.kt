package com.obes.app.data.remote

import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import org.jsoup.Jsoup

class SessionExpiredException internal constructor(internal val trace: ObsRequestTrace?) :
    IOException("The OBS session has expired.") {
    constructor() : this(null)
}

class SessionExpiryInterceptor(profile: UniversityProfile) : Interceptor {
    private val loginUrl = profile.loginUrl.toHttpUrl()
    private val signature = profile.login.selectors["expirySignature"]
    private val submit = profile.login.selectors["expirySubmit"]

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        try {
            val redirect = response.header("Location")?.let(response.request.url::resolve)
            if (redirectsToLogin(response) || showsLoginForm(response)) {
                throw SessionExpiredException(ObsRequestTrace(response.request.url, redirect, response.code))
            }
            return response
        } catch (failure: Exception) {
            response.body?.close()
            throw failure
        }
    }

    private fun redirectsToLogin(response: Response): Boolean {
        if (response.code !in setOf(301, 302, 303, 307, 308)) return false
        val destination = response.header("Location")?.let(response.request.url::resolve) ?: return false
        return loginUrl.hasSameOrigin(destination) &&
            loginUrl.encodedPath.equals(destination.encodedPath, ignoreCase = true)
    }

    private fun showsLoginForm(response: Response): Boolean {
        val selector = signature ?: return false
        if (response.code in 300..399) return false
        val content = response.body ?: return false
        val contentType = content.contentType()
        if (contentType != null && contentType.subtype !in setOf("html", "xhtml+xml")) return false
        val document = Jsoup.parse(response.peekBody(512L * 1024).string())
        return document.selectFirst(selector) != null &&
            (submit == null || document.selectFirst(submit) != null)
    }
}
