package com.obes.app.data.session

import androidx.datastore.core.DataStore
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class ObsCookieStore @Inject constructor(private val store: DataStore<SessionState>) {
    fun open(profile: UniversityProfile, accountId: String): PersistentCookieJar =
        PersistentCookieJar(profile.baseUrl.toHttpUrl(), persistence(profile, accountId))

    internal fun openTemporary(profile: UniversityProfile): PersistentCookieJar =
        PersistentCookieJar(profile.baseUrl.toHttpUrl(), object : CookiePersistence {
            private val lock = Mutex()
            private var state = StoredObsSession()

            override suspend fun read(): StoredObsSession = lock.withLock { state }

            override suspend fun update(transform: (StoredObsSession) -> StoredObsSession) {
                lock.withLock { state = transform(state) }
            }
        })
    suspend fun hasSession(profile: UniversityProfile, accountId: String): Boolean {
        val url = (profile.sessionRefererPath?.let(profile::resolvePath) ?: profile.loginUrl).toHttpUrl()
        val names = open(profile, accountId).currentCookies(url).filter { it.value.isNotEmpty() }.map { it.name }
        return names.isNotEmpty() && names.containsAll(profile.requiredSessionCookies)
    }

    private fun persistence(profile: UniversityProfile, accountId: String): CookiePersistence {
        require(accountId.isNotBlank())
        val origin = profile.baseUrl.toHttpUrl().newBuilder().encodedPath("/").build().toString()
        val key = "$origin${profile.id.length}:${profile.id}$accountId"
        return object : CookiePersistence {
            override suspend fun read(): StoredObsSession = decode(store.data.first().sessions[key])

            override suspend fun update(transform: (StoredObsSession) -> StoredObsSession) {
                store.updateData { state ->
                    val existing = state.sessions[key]
                    val updated = transform(decode(existing))
                    val sessions = if (updated == StoredObsSession()) {
                        state.sessions - key
                    } else {
                        state.sessions + (key to Json.encodeToString(updated))
                    }
                    if (sessions == state.sessions) state else SessionState(sessions)
                }
            }
        }
    }

    private fun decode(value: String?): StoredObsSession = try {
        when {
            value == null -> StoredObsSession()
            Json.parseToJsonElement(value) is JsonArray -> StoredObsSession(Json.decodeFromString(value))
            else -> Json.decodeFromString(value)
        }
    } catch (_: SerializationException) {
        throw IOException("Invalid stored OBS cookies.")
    }
}

internal interface CookiePersistence {
    suspend fun read(): StoredObsSession
    suspend fun update(transform: (StoredObsSession) -> StoredObsSession)
}

@Serializable
internal data class StoredObsSession(
    val cookies: List<StoredObsCookie> = emptyList(),
    val userAgent: String? = null,
) {
    override fun toString(): String = "StoredObsSession(redacted)"
}

@Serializable
internal class StoredObsCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAt: Long?,
    val secure: Boolean,
    val httpOnly: Boolean,
    val hostOnly: Boolean,
) {
    constructor(cookie: Cookie) : this(
        cookie.name,
        cookie.value,
        cookie.domain,
        cookie.path,
        cookie.expiresAt.takeIf { cookie.persistent },
        cookie.secure,
        cookie.httpOnly,
        cookie.hostOnly,
    )

    val identity: Triple<String, String, String>
        get() = Triple(name, domain, path)

    fun isAlive(now: Long): Boolean = expiresAt == null || expiresAt > now

    fun toCookie(): Cookie = Cookie.Builder().name(name).value(value).path(path).apply {
        if (hostOnly) hostOnlyDomain(domain) else domain(domain)
        expiresAt?.let { expiresAt(it) }
        if (secure) secure()
        if (httpOnly) httpOnly()
    }.build()

    override fun toString(): String = "StoredObsCookie(redacted)"
}
