package com.obes.app.data.remote

import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class SessionExpiredException internal constructor(internal val trace: ObsRequestTrace?) :
    IOException("The OBS session has expired.") {
    constructor() : this(null)
}

class SessionExpiryInterceptor(private val profile: UniversityProfile) : Interceptor {
    private val loginUrl = profile.loginUrl.toHttpUrl()
    private val signature = profile.login.selectors["expirySignature"]
    private val expiryError = profile.login.selectors["expiryError"]

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        try {
            val redirect = response.header("Location")?.let(response.request.url::resolve)
            if (redirectsToLogin(response) || showsExpiredSession(response)) {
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

    private fun showsExpiredSession(response: Response): Boolean {
        if (signature == null && expiryError == null) return false
        if (response.code in 300..399) return false
        val content = response.body ?: return false
        val contentType = content.contentType()
        if (contentType != null && contentType.subtype !in setOf("html", "xhtml+xml")) return false
        return isObsLoginDocument(profile, Jsoup.parse(response.peekBody(512L * 1024).string()))
    }
}

internal fun isObsLoginDocument(profile: UniversityProfile, document: Document): Boolean {
    val selectors = profile.login.selectors
    val signature = selectors["expirySignature"]
    val submit = selectors["expirySubmit"]
    val expiryError = selectors["expiryError"]
    return (signature != null && document.selectFirst(signature) != null &&
        (submit == null || document.selectFirst(submit) != null)) ||
        (expiryError != null && document.selectFirst(expiryError) != null)
}
