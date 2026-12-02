package com.obes.app.data

import com.obes.app.domain.profile.UniversityProfile
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

private fun resource(name: String): String =
    checkNotNull(TestResources::class.java.getResourceAsStream("/$name"))
        .bufferedReader().use { it.readText() }

private object TestResources

internal fun fixture(name: String): String = resource("fixtures/proliz/$name.html")

internal fun samsunProfile(): UniversityProfile =
    Json.decodeFromString(resource("profiles/samsun-universitesi.json"))

internal class OfflineHttp(
    vararg interceptors: Interceptor,
    respond: (Request) -> Response,
) : AutoCloseable {
    val client = OkHttpClient.Builder().followRedirects(false).apply {
        interceptors.forEach { addInterceptor(it) }
        addInterceptor { chain -> respond(chain.request()) }
    }.build()

    override fun close() {
        client.dispatcher.executorService.shutdown()
    }
}

internal fun Request.response(html: String = "", code: Int = 200, location: String? = null): Response =
    Response.Builder().request(this).protocol(Protocol.HTTP_1_1)
        .code(code).message("Offline test").body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
        .apply { location?.let { header("Location", it) } }
        .build()
