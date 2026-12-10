package com.obes.app.data.remote

import com.obes.app.data.proliz.ProlizFormatException
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.PublishedExam
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.FormBody
import okhttp3.Request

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
    val includeSlotException: Boolean = false,
    val examCounts: ExamStatisticsCounts? = null,
    val courseHasTrigger: Boolean? = null,
    val requestedExamType: String? = null,
    val availableExamTypes: Int? = null,
    val computedExamAverage: Boolean? = null,
) {
    fun line(): String = slot?.let {
        buildString {
            if (code != SyncErrorCode.GRADES_TRIGGER_SUMMARY) append("code=")
            append("${code.value} slot=${it.name}")
            if (includeSlotException) append(" exception=$exceptionType")
            examCounts?.let { counts ->
                append(" courses=${counts.courses} coursesWithTrigger=${counts.coursesWithTrigger} exams=${counts.exams}")
            }
            courseHasTrigger?.let { append(" courseHasTrigger=$it") }
            requestedExamType?.let {
                val type = when (it) {
                    PublishedExam.MIDTERM, PublishedExam.FINAL, PublishedExam.MAKEUP, PublishedExam.EXCUSED_MAKEUP -> it
                    else -> "other"
                }
                append(" requestedType=$type")
            }
            availableExamTypes?.let { append(" availableTypesCount=$it") }
            computedExamAverage?.let { append(if (it) " source=computed" else " source=direct") }
        }
    } ?: ("code=${code.value} exception=$exceptionType http=${httpStatus ?: "-"} " +
        "path=${requestPath ?: "-"} redirectPath=${redirectPath ?: "-"}")
}

internal data class ExamStatisticsCounts(val courses: Int, val coursesWithTrigger: Int, val exams: Int)

internal fun diagnoseExamStatistics(failure: IOException, slot: AccountSlot): SyncDiagnostic {
    val access = failure as? ObsAccessException
    val transport = examTransportException(failure)
    val status = access?.trace?.status ?: access?.code?.value?.removePrefix("HTTP_STATUS_")?.toIntOrNull()
    val original = classifySyncError(failure)
    val code = when {
        status != null && original.value.startsWith("HTTP_STATUS_") && status in 400..499 -> SyncErrorCode.HTTP_4XX
        status != null && original.value.startsWith("HTTP_STATUS_") && status in 500..599 -> SyncErrorCode.HTTP_5XX
        original == SyncErrorCode.TLS_HANDSHAKE -> SyncErrorCode.NETWORK_TLS
        original == SyncErrorCode.NETWORK_IO || original == SyncErrorCode.DNS_OR_OFFLINE -> when (transport) {
            is SocketTimeoutException -> SyncErrorCode.NETWORK_TIMEOUT
            is EOFException -> SyncErrorCode.NETWORK_EOF
            is ProtocolException -> SyncErrorCode.NETWORK_PROTOCOL
            is SSLException -> SyncErrorCode.NETWORK_TLS
            is UnknownHostException, is NoRouteToHostException -> SyncErrorCode.NETWORK_DNS
            is ConnectException -> SyncErrorCode.NETWORK_IO
            is SocketException -> SyncErrorCode.NETWORK_RESET
            else -> when (transport.javaClass.simpleName) {
                "StreamResetException" -> SyncErrorCode.NETWORK_PROTOCOL
                "ConnectionShutdownException" -> SyncErrorCode.NETWORK_EOF
                else -> original
            }
        }
        else -> original
    }
    return SyncDiagnostic(code, transport.javaClass.simpleName.ifBlank { "IOException" }, null, null, null,
        slot, includeSlotException = true)
}

internal fun examTransportException(failure: IOException): IOException =
    (failure as? ObsAccessException)?.cause as? IOException ?: failure

internal fun examRequestLine(profile: UniversityProfile, slot: AccountSlot, request: Request, detail: Boolean): String {
    val configuredPaths = buildList {
        add(profile.loginUrl)
        profile.sessionRefererPath?.let { add(profile.resolvePath(it)) }
        profile.diagnosticPaths.forEach { add(profile.resolvePath(it)) }
        profile.pages["grades"]?.let { grades ->
            grades.path?.let { add(profile.resolvePath(it)) }
            grades.menu?.let { add(profile.resolvePath(it.shellPath)) }
            grades.examStatistics?.popupPaths?.forEach { add(profile.resolvePath(it)) }
        }
    }.map { it.toHttpUrl().encodedPath }
    val path = request.url.encodedPath.takeIf {
        request.url.hasSameOrigin(profile.baseUrl.toHttpUrl()) && configuredPaths.any { allowed -> allowed.equals(it, true) }
    } ?: "/[redacted]"
    val body = request.body as? FormBody
    val hasViewState = body != null && (0 until body.size).any { body.name(it) == "__VIEWSTATE" && body.value(it).isNotBlank() }
    val ajax = request.header("X-MicrosoftAjax") == "Delta=true"
    val phase = if (detail) "DETAIL" else "PAGE"
    return "EXAM_AVG_REQ slot=${slot.name} method=${request.method} path=$path proto=HTTP_1_1 " +
        "phase=$phase fields=${body?.size ?: 0} hasViewState=$hasViewState ajax=$ajax bodyBytes=${body?.contentLength() ?: 0}"
}

internal fun examFailureLine(slot: AccountSlot, failure: IOException, elapsedMs: Long): String {
    val diagnostic = diagnoseExamStatistics(failure, slot)
    val transport = examTransportException(failure)
    val detail = (transport as? SocketException)?.message.orEmpty()
    val reason = when {
        detail.contains("reset", ignoreCase = true) || detail.contains("ECONNRESET", ignoreCase = true) -> "reset"
        detail.contains("broken pipe", ignoreCase = true) || detail.contains("EPIPE", ignoreCase = true) -> "broken_pipe"
        detail.contains("abort", ignoreCase = true) || detail.contains("ECONNABORTED", ignoreCase = true) -> "abort"
        detail.contains("closed", ignoreCase = true) -> "closed"
        else -> "other"
    }
    return "EXAM_AVG_FAIL slot=${slot.name} code=${diagnostic.code.value} ex=${diagnostic.exceptionType} " +
        "reason=$reason elapsedMs=$elapsedMs"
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
