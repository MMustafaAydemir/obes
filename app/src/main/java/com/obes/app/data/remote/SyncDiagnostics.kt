package com.obes.app.data.remote

import com.obes.app.data.proliz.ProlizFormatException
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal data class ObsRequestTrace(
    val request: HttpUrl,
    val redirect: HttpUrl? = null,
    val status: Int? = null,
) {
    override fun toString(): String = "ObsRequestTrace(redacted)"
}

internal class ObsAccessException(
    val code: SyncErrorCode,
    val trace: ObsRequestTrace? = null,
    cause: IOException? = null,
) : IOException(code.value, cause)

internal data class SyncDiagnostic(
    val code: SyncErrorCode,
    val exceptionType: String,
    val httpStatus: Int?,
    val requestPath: String?,
    val redirectPath: String?,
    val slot: AccountSlot? = null,
) {
    fun line(): String = slot?.let { "code=${code.value} slot=${it.name}" } ?: ("code=${code.value} exception=$exceptionType http=${httpStatus ?: "-"} " +
        "path=${requestPath ?: "-"} redirectPath=${redirectPath ?: "-"}")
}

internal fun diagnoseSync(profile: UniversityProfile, failure: IOException): SyncDiagnostic {
    val access = failure as? ObsAccessException
    val transport = (access?.cause as? IOException) ?: failure
    val trace = access?.trace ?: (failure as? SessionExpiredException)?.trace ?: (failure as? NativeLoginException)?.trace
    val code = access?.code ?: classifySyncError(failure)
    val allowedPaths = buildList {
        add(profile.loginUrl)
        profile.nativeLogin?.let { form ->
            add(profile.resolvePath(form.challengeImagePath))
            form.redirectPaths.forEach { add(profile.resolvePath(it)) }
        }
        profile.loginSuccessPath?.let { add(profile.resolvePath(it)) }
        profile.sessionRefererPath?.let { add(profile.resolvePath(it)) }
        for (page in profile.pages.values) {
            page.path?.let { add(profile.resolvePath(it)) }
            page.menu?.let { add(profile.resolvePath(it.shellPath)) }
        }
        profile.diagnosticPaths.forEach { add(profile.resolvePath(it)) }
    }.mapTo(hashSetOf()) { it.toHttpUrl().encodedPath.lowercase() }
    val origin = profile.baseUrl.toHttpUrl()
    fun path(url: HttpUrl?): String? {
        if (url == null) return null
        return if (origin.hasSameOrigin(url) && url.encodedPath.lowercase() in allowedPaths) {
            url.encodedPath
        } else "/[redacted]"
    }

    return SyncDiagnostic(code, transport.javaClass.simpleName, trace?.status, path(trace?.request), path(trace?.redirect))
}

internal fun classifySyncError(failure: IOException): SyncErrorCode = when (failure) {
    is ObsAccessException -> failure.code
    is NativeLoginException -> failure.reason.code
    is SessionExpiredException -> SyncErrorCode.SESSION_EXPIRED
    is ProlizFormatException -> SyncErrorCode.PARSE_FAILED
    is SSLException -> SyncErrorCode.TLS_HANDSHAKE
    is UnknownServiceException -> if (failure.message.orEmpty().contains("CLEARTEXT", ignoreCase = true)) {
        SyncErrorCode.CLEARTEXT_BLOCKED
    } else SyncErrorCode.NETWORK_IO
    is UnknownHostException, is NoRouteToHostException, is ConnectException -> SyncErrorCode.DNS_OR_OFFLINE
    else -> SyncErrorCode.NETWORK_IO
}
