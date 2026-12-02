package com.obes.app.data.remote

import com.obes.app.domain.academic.SyncErrorCode
import java.io.IOException
import okhttp3.HttpUrl

internal fun HttpUrl.hasSameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

internal fun HttpUrl.resolveObsUrl(reference: String): HttpUrl {
    val target = resolve(reference.trim())
    if (target?.scheme == "http") {
        throw ObsAccessException(SyncErrorCode.CLEARTEXT_BLOCKED, ObsRequestTrace(this, target))
    }
    if (target == null || !hasSameOrigin(target) || target.scheme != "https" ||
        target.username.isNotEmpty() || target.password.isNotEmpty()
    ) {
        throw IOException("Invalid OBS destination.")
    }
    return target.newBuilder().fragment(null).build()
}
