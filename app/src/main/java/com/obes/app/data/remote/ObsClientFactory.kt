package com.obes.app.data.remote

import android.content.Context
import android.webkit.WebSettings
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.profile.UniversityProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Request

@Singleton
class ObsClientFactory @Inject constructor(
    private val cookies: ObsCookieStore,
    @ApplicationContext context: Context,
) {
    private val http = obsHttpClient()
    private val defaultAgent by lazy { WebSettings.getDefaultUserAgent(context) }

    fun create(profile: UniversityProfile, accountId: String): WebFormsPostBackClient {
        val jar = cookies.open(profile, accountId)
        return authenticated(profile, jar)
    }

    internal fun authenticated(profile: UniversityProfile, jar: PersistentCookieJar): WebFormsPostBackClient {
        val client = http.newBuilder().cookieJar(jar)
            .addInterceptor(ObsBrowserHeaders(profile, jar) { defaultAgent })
            .addInterceptor(SessionExpiryInterceptor(profile))
            .build()
        return WebFormsPostBackClient(profile, client)
    }

    internal fun nativeLogin(profile: UniversityProfile, jar: PersistentCookieJar): NativeLoginTransport {
        val agent = defaultAgent
        val client = http.newBuilder().cookieJar(jar).addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(browserRequest(request, agent, request.header("Referer") ?: profile.loginUrl))
        }.build()
        return NativeLoginTransport(client, agent)
    }
}

internal class ObsBrowserHeaders(
    private val profile: UniversityProfile,
    private val cookies: PersistentCookieJar,
    private val defaultAgent: () -> String,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val referer = profile.sessionRefererPath?.let(profile::resolvePath)?.toHttpUrl()
        val required = profile.requiredSessionCookies
        if (required.isNotEmpty()) {
            // A wrapper outside the session directory may legitimately receive only root-scoped cookies.
            val directory = referer?.encodedPath?.substringBeforeLast('/')?.plus('/')
            val protectedUrl = if (directory == null || request.url.encodedPath.startsWith(directory)) request.url
            else checkNotNull(referer)
            val available = cookies.loadForRequest(protectedUrl).filter { it.value.isNotEmpty() }.map { it.name }
            if (!available.containsAll(required)) {
                throw ObsAccessException(SyncErrorCode.COOKIE_MISSING, ObsRequestTrace(request.url))
            }
        }
        return chain.proceed(browserRequest(request, cookies.userAgent() ?: defaultAgent(), referer?.toString()))
    }
}

private fun browserRequest(request: Request, userAgent: String, referer: String?): Request =
    request.newBuilder()
        .header("User-Agent", userAgent)
        .header("Accept", request.header("Accept") ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "tr-TR,tr;q=0.9")
        .apply { referer?.let { header("Referer", it) } }
        .build()

internal fun obsHttpClient(): OkHttpClient {
    val limiter = PoliteRequestLimiter()
    return OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 2
            maxRequestsPerHost = 2
        })
        // The network interceptor runs for each exchange, including OkHttp's own follow-ups.
        .addNetworkInterceptor { chain ->
            runBlocking { limiter.awaitStart() }
            chain.proceed(chain.request())
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
}
