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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.ConnectionPool
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import com.obes.app.domain.academic.AccountSlot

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

    // Called inside the repository's per-account lock, before attempting a protected read.
    internal suspend fun createWithSession(profile: UniversityProfile, accountId: String): WebFormsPostBackClient {
        if (!cookies.hasSession(profile, accountId)) throw ObsAccessException(SyncErrorCode.COOKIE_MISSING)
        return create(profile, accountId)
    }

    internal fun createExamStatistics(profile: UniversityProfile, accountId: String): WebFormsPostBackClient {
        val jar = cookies.open(profile, accountId)
        val transport = examStatisticsTransport(authenticatedTransport(profile, jar, http))
        return WebFormsPostBackClient(profile, transport, examSlot = AccountSlot.forAccountId(accountId))
    }

    internal fun createAnnouncements(profile: UniversityProfile, accountId: String): WebFormsPostBackClient {
        val jar = cookies.open(profile, accountId)
        return WebFormsPostBackClient(profile, examStatisticsTransport(authenticatedTransport(profile, jar, http)))
    }

    internal fun authenticated(
        profile: UniversityProfile, jar: PersistentCookieJar, transport: OkHttpClient = http,
    ): WebFormsPostBackClient {
        return WebFormsPostBackClient(profile, authenticatedTransport(profile, jar, transport))
    }

    private fun authenticatedTransport(
        profile: UniversityProfile, jar: PersistentCookieJar, transport: OkHttpClient,
    ): OkHttpClient =
        transport.newBuilder().cookieJar(jar)
            .addInterceptor(ObsBrowserHeaders(profile, jar) { defaultAgent })
            .addInterceptor(SessionExpiryInterceptor(profile))
            .build()

    internal fun nativeLogin(profile: UniversityProfile, jar: PersistentCookieJar): NativeLoginTransport {
        val agent = defaultAgent
        val client = http.newBuilder().cookieJar(jar).addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(browserRequest(request, agent, request.header("Referer") ?: profile.loginUrl))
        }.build()
        return NativeLoginTransport(client, agent)
    }
}

internal fun examStatisticsTransport(client: OkHttpClient): OkHttpClient =
    client.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val builder = request.newBuilder().header("Connection", "close")
            val body = request.body
            if (request.method == "POST" && body is FormBody) {
                val origin = request.url.newBuilder().encodedPath("/").query(null).fragment(null).build()
                val form = ExamStatisticsForm(body)
                builder.header("Origin", origin.toString().removeSuffix("/"))
                    .header("Content-Type", form.contentType().toString())
                    .post(form)
            }
            chain.proceed(builder.build())
        }
        .build()

private class ExamStatisticsForm(private val form: FormBody) : RequestBody() {
    override fun contentType() = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()
    override fun contentLength() = form.contentLength()
    override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
    // A failed POST is replayed by the statistics flow only after reopening the form.
    override fun isOneShot() = true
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
        return chain.proceed(browserRequest(request, cookies.userAgent() ?: defaultAgent(),
            request.header("Referer") ?: referer?.toString()))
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
