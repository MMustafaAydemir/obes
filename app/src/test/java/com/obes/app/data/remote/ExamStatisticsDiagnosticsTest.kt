package com.obes.app.data.remote

import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.SyncErrorCode
import java.io.EOFException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.FormBody
import okhttp3.Request
import com.obes.app.data.samsunProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExamStatisticsDiagnosticsTest {
    @Test
    fun `request and failure lines expose only allowlisted paths and fixed socket reasons`() {
        val profile = samsunProfile()
        val body = FormBody.Builder().add("__VIEWSTATE", "private-state").build()
        val request = Request.Builder().url(profile.pageUrl("grades") + "?gkm=secret")
            .header("Cookie", "secret").header("X-MicrosoftAjax", "Delta=true").post(body).build()
        assertEquals("EXAM_AVG_REQ slot=SECONDARY method=POST path=/oibs/std/not_listesi_op.aspx " +
            "proto=HTTP_1_1 phase=DETAIL fields=1 hasViewState=true ajax=true bodyBytes=${body.contentLength()}",
            examRequestLine(profile, AccountSlot.SECONDARY, request, detail = true))
        val faults = mapOf("ECONNRESET" to "reset", "EPIPE" to "broken_pipe",
            "ECONNABORTED" to "abort", "Socket closed" to "closed", "unclassified" to "other")
        for ((message, reason) in faults) {
            assertEquals("EXAM_AVG_FAIL slot=PRIMARY code=NETWORK_RESET ex=SocketException reason=$reason elapsedMs=7",
                examFailureLine(AccountSlot.PRIMARY, SocketException("$message private-state"), 7))
        }
    }

    @Test
    fun `diagnostics retain transport type and exclude URL status detail and messages`() {
        val trace = ObsRequestTrace("https://obs.samsun.edu.tr/oibs/start.aspx?gkm=secret".toHttpUrl())
        val failures = listOf(
            SocketTimeoutException("secret") to "NETWORK_TIMEOUT",
            EOFException("secret") to "NETWORK_EOF",
            SocketException("Connection reset: secret") to "NETWORK_RESET",
            ProtocolException("secret") to "NETWORK_PROTOCOL",
            SSLHandshakeException("secret") to "NETWORK_TLS",
            UnknownHostException("secret") to "NETWORK_DNS",
        )
        for ((cause, code) in failures) {
            val diagnostic = diagnoseExamStatistics(
                ObsAccessException(classifySyncError(cause), trace, cause), AccountSlot.SECONDARY,
            )
            assertEquals("code=$code slot=SECONDARY exception=${cause.javaClass.simpleName}", diagnostic.line())
        }
        for ((status, code) in listOf(404 to "HTTP_4XX", 503 to "HTTP_5XX")) {
            val diagnostic = diagnoseExamStatistics(
                ObsAccessException(SyncErrorCode.http(status), trace.copy(status = status)), AccountSlot.PRIMARY,
            )
            assertEquals("code=$code slot=PRIMARY exception=ObsAccessException", diagnostic.line())
        }
    }
}
