package com.obes.app.data.remote

import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.profile.NativeLoginForm
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class InvalidCredentialsException : IOException("OBS credentials rejected.")
class InvalidChallengeException : IOException("OBS security code rejected.")

internal enum class NativeLoginFailure {
    NO_FORM, EXTERNAL_SSO, FORM_INCOMPLETE, CAPTCHA_UNAVAILABLE, UNEXPECTED_POST_RESPONSE, CHALLENGE_USED,
    REJECTED_OTHER, RETURNED_TO_LOGIN;

    val code get() = if (this == REJECTED_OTHER) SyncErrorCode.LOGIN_REJECTED_OTHER else SyncErrorCode.nativeLogin(name)
}

internal open class NativeLoginException(val reason: NativeLoginFailure, val trace: ObsRequestTrace? = null) :
    IOException(reason.code.value)

internal class InteractiveLoginRequiredException(reason: NativeLoginFailure, trace: ObsRequestTrace? = null) :
    NativeLoginException(reason, trace)

internal class NativeLoginTransport(val calls: Call.Factory, val userAgent: String)

internal class NativeLoginAttempt(
    val profile: UniversityProfile,
    val image: ByteArray,
    val jar: PersistentCookieJar,
    val transport: NativeLoginTransport,
    val action: HttpUrl,
    val fields: List<Pair<String, String>>,
    val referer: HttpUrl = action,
    val slot: AccountSlot = AccountSlot.PRIMARY,
) {
    val submitted = AtomicBoolean(false)
    override fun toString(): String = "NativeLoginAttempt(redacted)"
}

class ProlizDirectLoginClient @Inject constructor(
    private val clients: ObsClientFactory,
    private val cookies: ObsCookieStore,
) {
    internal suspend fun prepare(
        profile: UniversityProfile, slot: AccountSlot = AccountSlot.PRIMARY,
    ): NativeLoginAttempt = withContext(Dispatchers.IO) {
        val config = profile.nativeLogin ?: throw InteractiveLoginRequiredException(NativeLoginFailure.NO_FORM)
        val loginUrl = profile.loginUrl.toHttpUrl()
        val jar = cookies.openTemporary(profile)
        val transport = clients.nativeLogin(profile, jar)

        val configuredFields = setOf(config.usernameField, config.passwordField, config.challengeField)
        val page = fetchPage(transport.calls, loginUrl, setOf(loginUrl.encodedPath), NativeLoginFailure.NO_FORM)
        val form = page.document.select(config.formSelector).firstOrNull { form ->
            form.attr("method").equals("post", ignoreCase = true) &&
                configuredFields.size == 3 &&
                form.select("input[name]:not([disabled])").map { it.attr("name") }.containsAll(configuredFields)
        } ?: run {
            page.document.scriptDestination()?.let {
                page.resolve(it, NativeLoginFailure.NO_FORM)
            }
            throw InteractiveLoginRequiredException(NativeLoginFailure.NO_FORM, page.trace)
        }
        val submit = form.selectFirst(config.submitSelector) ?: throw page.failure(NativeLoginFailure.FORM_INCOMPLETE)
        val postback = sequenceOf(submit.attr("href"), submit.attr("onclick"))
            .mapNotNull { eventTarget.find(it)?.groupValues?.get(2) }.firstOrNull()
        if (postback != null && postback != config.eventTarget) {
            throw page.failure(NativeLoginFailure.FORM_INCOMPLETE)
        }
        val action = page.resolve(form.attr("action").ifBlank { page.url.toString() }, NativeLoginFailure.FORM_INCOMPLETE)
        if (!loginUrl.encodedPath.equals(action.encodedPath, ignoreCase = true)) {
            throw page.failure(NativeLoginFailure.FORM_INCOMPLETE)
        }

        val hiddenInputs = form.select(config.hiddenFieldsSelector)
            .filter { it.normalName() == "input" && it.attr("type").equals("hidden", ignoreCase = true) && !it.hasAttr("disabled") }
            .map { it.attr("name") to it.attr("value") }
        if (!hiddenInputs.filter { it.second.isNotBlank() }.map { it.first }.containsAll(config.requiredHiddenFields)) {
            throw page.failure(NativeLoginFailure.FORM_INCOMPLETE)
        }
        val hiddenNames = hiddenInputs.mapTo(hashSetOf()) { it.first }
        val controls = form.select("input[name]:not([disabled])")
        val copyField = config.passwordCopyField
        if (copyField != null) {
            val copyInput = controls.singleOrNull { it.attr("name") == copyField }
            if (copyField in configuredFields || copyInput?.attr("type")?.lowercase() !in setOf("password", "hidden")) {
                throw page.failure(NativeLoginFailure.FORM_INCOMPLETE)
            }
        }
        val submittedNames = hiddenNames + configuredFields + config.additionalInputFields + listOfNotNull(copyField)
        val fields = controls.filter { it.attr("name") in submittedNames }.map { input ->
            val name = input.attr("name")
            name to if (name in configuredFields || name == copyField) "" else input.attr("value")
        }
        val source = form.selectFirst(config.challengeImageSelector)?.attr("src")
            ?: throw page.failure(NativeLoginFailure.CAPTCHA_UNAVAILABLE)
        val imageUrl = page.resolve(source, NativeLoginFailure.CAPTCHA_UNAVAILABLE, allowSso = false)
        if (!imageUrl.encodedPath.equals(profile.resolvePath(config.challengeImagePath).toHttpUrl().encodedPath, ignoreCase = true)) {
            throw page.failure(NativeLoginFailure.CAPTCHA_UNAVAILABLE)
        }
        val image = transport.calls.readResponse(
            Request.Builder().url(imageUrl)
                .header("Referer", page.url.toString())
                .header("Accept", "image/png,image/jpeg,image/gif,image/webp").build(),
        ) { response ->
            val error = NativeLoginException(NativeLoginFailure.CAPTCHA_UNAVAILABLE, response.trace())
            val body = response.body ?: throw error
            val type = body.contentType()
            if (!response.isSuccessful || type?.type != "image" || type.subtype !in rasterTypes ||
                body.source().request(imageLimit + 1)
            ) throw error
            body.bytes().takeIf { it.isNotEmpty() } ?: throw error
        }
        NativeLoginAttempt(profile, image, jar, transport, action, fields, page.url, slot)
    }

    internal suspend fun signIn(
        attempt: NativeLoginAttempt,
        accountId: String,
        username: String,
        password: String,
        answer: String,
    ) {
        attempt.checkSlot(accountId)
        authenticate(attempt, username, password, answer)
        persistSession(attempt, accountId)
    }

    internal suspend fun authenticate(
        attempt: NativeLoginAttempt,
        username: String,
        password: String,
        answer: String,
    ) = withContext(Dispatchers.IO) {
        if (username.isBlank() || password.isEmpty() || answer.isBlank() || !attempt.submitted.compareAndSet(false, true)) {
            throw NativeLoginException(NativeLoginFailure.CHALLENGE_USED)
        }
        val profile = attempt.profile
        val config = profile.nativeLogin ?: throw InteractiveLoginRequiredException(NativeLoginFailure.NO_FORM)
        val successPath = profile.loginSuccessPath ?: throw NativeLoginException(NativeLoginFailure.FORM_INCOMPLETE)
        val success = profile.resolvePath(successPath).toHttpUrl()
        val landing = profile.resolvePath(profile.sessionRefererPath ?: successPath).toHttpUrl()
        val shellPaths = setOf(success.encodedPath, landing.encodedPath)
        val allowed = shellPaths + attempt.action.encodedPath +
            config.redirectPaths.map { profile.resolvePath(it).toHttpUrl().encodedPath }
        val postValues = buildMap {
            put(config.usernameField, username)
            put(config.passwordField, password)
            config.passwordCopyField?.let { put(it, password) }
            put(config.challengeField, answer)
            put("__EVENTTARGET", config.eventTarget)
            put("__EVENTARGUMENT", "")
        }
        val body = browserForm(attempt.fields, postValues)
        val origin = attempt.action.newBuilder().encodedPath("/").query(null).build().toString().removeSuffix("/")
        val request = Request.Builder().url(attempt.action).post(OneShotForm(body))
            .header("Referer", attempt.referer.toString()).header("Origin", origin).build()
        val calls = attempt.transport.calls
        val unexpected = NativeLoginFailure.UNEXPECTED_POST_RESPONSE

        val next = calls.readResponse(request) { response ->
            if (response.code in redirectStatuses) {
                response.resolveRedirect(allowed, unexpected)
            } else {
                val page = response.loginPage(unexpected, inspectRejection = true)
                page.checkLoginErrors(config)
                if (!response.isSuccessful) throw response.httpFailure()
                val destination = page.document.scriptDestination()
                    ?.let { page.resolve(it, unexpected) } ?: throw page.failure(unexpected)
                if (!destination.matchesPath(allowed)) throw page.failure(unexpected, destination)
                destination
            }
        }
        // The first hop was resolved above. Follow the rest with GET and retain the same cookie jar.
        val page = fetchPage(calls, next, allowed, unexpected, attempt.referer, maxRedirects = 4)
        page.checkLoginErrors(config)
        if (page.url.matchesPath(setOf(attempt.action.encodedPath)) ||
            page.document.selectFirst(config.formSelector)?.let {
                    it.getElementsByAttribute("name").any { field -> field.attr("name") == config.passwordField }
                } == true
        ) throw InteractiveLoginRequiredException(NativeLoginFailure.RETURNED_TO_LOGIN, page.trace)
        if (page.trace.status != 200 || !page.url.matchesPath(shellPaths) ||
            profile.login.selectors["successSignature"]?.let { page.document.selectFirst(it) == null } == true
        ) throw page.failure(unexpected)
        val observed = attempt.jar.currentCookies(page.url).filter { it.value.isNotEmpty() }.map { it.name }
        if (observed.isEmpty() || !observed.containsAll(profile.requiredSessionCookies)) {
            throw ObsAccessException(SyncErrorCode.COOKIE_MISSING, page.trace)
        }
    }

    internal suspend fun persistSession(attempt: NativeLoginAttempt, accountId: String) {
        attempt.checkSlot(accountId)
        cookies.open(attempt.profile, accountId).importSession(attempt.jar, attempt.transport.userAgent)
    }

    private fun NativeLoginAttempt.checkSlot(accountId: String) {
        if (slot != AccountSlot.forAccountId(accountId)) throw NativeLoginException(NativeLoginFailure.CHALLENGE_USED)
    }

    private suspend fun fetchPage(
        calls: Call.Factory,
        startingUrl: HttpUrl,
        allowed: Set<String>,
        reason: NativeLoginFailure,
        referer: HttpUrl? = null,
        maxRedirects: Int = 2,
    ): LoginPage {
        var url = startingUrl
        repeat(maxRedirects + 1) { hop ->
            val (page, redirect) = calls.readResponse(Request.Builder().url(url).apply {
                referer?.let { header("Referer", it.toString()) }
            }.build()) { response ->
                if (response.code !in redirectStatuses) {
                    return@readResponse response.loginPage(reason, inspectRejection = referer != null) to null
                }
                val target = response.resolveRedirect(allowed, reason)
                if (hop == maxRedirects) throw NativeLoginException(reason, response.trace(target))
                null to target
            }
            if (page != null) return page
            url = checkNotNull(redirect)
        }
        error("Unreachable redirect limit.")
    }

    private fun LoginPage.checkLoginErrors(config: NativeLoginForm) {
        if (document.selectFirst(config.invalidChallengeSelector) != null) throw InvalidChallengeException()
        if (document.selectFirst(config.invalidCredentialsSelector) != null) throw InvalidCredentialsException()
        val rejected = config.rejectionSelector?.let(document::select)?.any { it.text().isNotBlank() } == true
        if (rejected) throw failure(NativeLoginFailure.REJECTED_OTHER)
    }

    private fun Response.loginPage(reason: NativeLoginFailure, inspectRejection: Boolean = false): LoginPage {
        if (!isSuccessful && (!inspectRejection || code !in setOf(401, 403))) throw httpFailure()
        val content = body ?: throw NativeLoginException(reason, trace())
        if (content.source().request(524_289L)) throw NativeLoginException(reason, trace())
        return LoginPage(Jsoup.parse(content.string()), trace())
    }

    private fun Response.resolveRedirect(allowed: Set<String>, reason: NativeLoginFailure): HttpUrl =
        resolveLoginTarget(trace(), header("Location").orEmpty(), reason).also {
            if (!it.matchesPath(allowed)) throw NativeLoginException(reason, trace(it))
        }

    private fun Response.trace(redirect: HttpUrl? = null) = ObsRequestTrace(request.url, redirect, code)

    private fun Response.httpFailure() = ObsAccessException(
        SyncErrorCode.http(code), ObsRequestTrace(request.url, status = code),
    )

    private class LoginPage(val document: Document, val trace: ObsRequestTrace) {
        val url get() = trace.request
        fun failure(reason: NativeLoginFailure, target: HttpUrl? = null) = NativeLoginException(reason, trace.copy(redirect = target))
        fun resolve(reference: String, reason: NativeLoginFailure, allowSso: Boolean = true): HttpUrl =
            resolveLoginTarget(trace, reference, reason, allowSso)
    }

    private fun Document.scriptDestination(): String? = select("script:not([src])").asSequence()
        .flatMap { script -> locationLiteral.findAll(script.data()) }
        .map { it.groupValues[2].ifEmpty { it.groupValues[4] } }
        .distinct().toList().singleOrNull()

    private fun HttpUrl.matchesPath(paths: Set<String>) = paths.any { it.equals(encodedPath, ignoreCase = true) }

    private fun browserForm(fields: List<Pair<String, String>>, overrides: Map<String, String>): FormBody {
        val names = fields.mapTo(hashSetOf()) { it.first }
        val merged = fields.map { (name, value) -> name to (overrides[name] ?: value) } +
            overrides.filterKeys { it !in names }.toList()
        return FormBody.Builder().apply {
            merged.forEach { (name, value) ->
                addEncoded(URLEncoder.encode(name, "UTF-8"), URLEncoder.encode(value, "UTF-8"))
            }
        }.build()
    }

    private class OneShotForm(private val form: FormBody) : RequestBody() {
        override fun contentType(): MediaType = form.contentType()
        override fun contentLength(): Long = form.contentLength()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
    }

    private companion object {
        const val imageLimit = 262_144L
        val rasterTypes = setOf("png", "jpeg", "gif", "webp")
        val redirectStatuses = setOf(301, 302, 303, 307, 308)
        val eventTarget = Regex("""__doPostBack\(\s*(['"])([^'"]+)\1""")
        val locationLiteral = Regex(
            """(?:^|[;{}\r\n])\s*(?:window\.)?location(?:(?:\.href)?\s*=\s*(['"])([^'"\\\r\n]+)\1|""" +
                """\.(?:replace|assign)\(\s*(['"])([^'"\\\r\n]+)\3\s*\))\s*(?=;|$)""",
        )

        fun resolveLoginTarget(
            trace: ObsRequestTrace,
            reference: String,
            reason: NativeLoginFailure,
            allowSso: Boolean = true,
        ): HttpUrl {
            val from = trace.request
            val target = reference.trim().takeIf(String::isNotEmpty)?.let(from::resolve)
            val context = trace.copy(redirect = target)
            if (allowSso && target?.isHttps == true && !from.hasSameOrigin(target) &&
                target.username.isEmpty() && target.password.isEmpty()
            ) throw InteractiveLoginRequiredException(NativeLoginFailure.EXTERNAL_SSO, context)
            return try {
                if (target == null) throw NativeLoginException(reason, context)
                from.resolveObsUrl(reference)
            } catch (failure: ObsAccessException) {
                throw ObsAccessException(failure.code, context)
            } catch (_: IOException) {
                throw NativeLoginException(reason, context)
            }
        }
    }
}
