package com.obes.app.data.remote

import com.obes.app.data.proliz.ProlizDocument
import com.obes.app.data.proliz.ProlizFormatException
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.profile.ObsMenuRoute
import com.obes.app.domain.profile.ObsPage
import com.obes.app.domain.profile.UniversityProfile
import java.io.IOException
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class WebFormsPage internal constructor(
    val html: String,
    internal val url: HttpUrl,
    internal val definition: ObsPage,
)

class WebFormsPostBackClient internal constructor(
    private val profile: UniversityProfile,
    private val calls: Call.Factory,
) {
    private val origin = profile.baseUrl.toHttpUrl()

    suspend fun open(key: String): WebFormsPage {
        val definition = profile.pages[key] ?: throw ProlizFormatException("Missing OBS page: $key")
        val direct = profile.pageUrl(key)?.toHttpUrl()
        val menu = definition.menu
        val result = when {
            direct == null -> resolveMenu(definition, checkNotNull(menu))
            menu == null -> openPage(direct, definition)
            else -> try {
                openPage(direct, definition)
            } catch (_: SessionExpiredException) {
                // Some inner pages redirect to login before the authenticated shell has been visited.
                resolveMenu(definition, menu)
            } catch (failure: ObsAccessException) {
                if (failure.code != SyncErrorCode.PARSE_FAILED && failure.trace?.status !in menuFallbackStatuses) {
                    throw failure
                }
                resolveMenu(definition, menu)
            }
        }
        return WebFormsPage(result.html, result.url, definition)
    }

    private suspend fun openPage(url: HttpUrl, definition: ObsPage): HtmlResponse {
        val result = get(url)
        if (!result.matches(definition)) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, result.trace)
        }
        return result
    }

    suspend fun postBack(
        page: WebFormsPage,
        eventTarget: String,
        eventArgument: String = "",
        fieldOverrides: Map<String, String> = emptyMap(),
    ): WebFormsPage {
        require(fieldOverrides.keys.none { it.startsWith("__") }) {
            "WebForms state fields come from the current page."
        }
        val markup = ProlizDocument(page.definition)
        val form = try {
            markup.required(Jsoup.parse(page.html), "form")
        } catch (failure: ProlizFormatException) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(page.url), failure)
        }
        if (!form.attr("method").equals("POST", ignoreCase = true)) {
            throw ObsAccessException(SyncErrorCode.PARSE_FAILED, ObsRequestTrace(page.url))
        }
        val destination = page.url.resolveObsUrl(form.attr("action").ifBlank { page.url.toString() })
        val fields = form.select(markup.selector("fields")).flatMap(::controlValues)
        val overrides = fieldOverrides + mapOf(
            "__EVENTTARGET" to eventTarget,
            "__EVENTARGUMENT" to eventArgument,
        )
        val body = webFormsBody(fields, overrides)
        val result = exchange(Request.Builder().url(destination).post(body).build())
        return WebFormsPage(result.html, result.url, page.definition)
    }

    private suspend fun resolveMenu(definition: ObsPage, menu: ObsMenuRoute): HtmlResponse {
        val url = profile.resolvePath(menu.shellPath).toHttpUrl()
        val shell = get(url)
        val document = Jsoup.parse(shell.html)
        if (definition.hasContentSignature && shell.matches(definition, document)) return shell
        val attributes = (listOf(menu.linkAttribute) + menu.linkAttributes).distinct()
        val targets = document.select(menu.linkSelector).flatMap { item ->
            attributes.mapNotNull { menuTarget(item.attr(it)) }
        }
        val destination = targets.firstOrNull { it is MenuTarget.Url } ?: targets.firstOrNull()
            ?: throw menuFailure(shell)

        var page = when (destination) {
            is MenuTarget.Url -> get(resolveMenuUrl(shell, destination.reference))
            is MenuTarget.PostBack -> {
                if (menu.formSelectors.isEmpty()) {
                    throw menuFailure(shell)
                }
                val form = ObsPage(path = menu.shellPath, selectors = menu.formSelectors)
                val result = postBack(WebFormsPage(shell.html, shell.url, form), destination.target, destination.argument)
                HtmlResponse(200, null, result.url, result.html)
            }
        }

        val visited = hashSetOf(page.url)
        repeat(4) { hop ->
            val content = Jsoup.parse(page.html)
            if ((definition.hasContentSignature || menu.iframeSelector == null || hop > 0) &&
                page.matches(definition, content)
            ) return page
            val frame = menu.iframeSelector?.let(content::select)?.firstNotNullOfOrNull { element ->
                sequenceOf(element.attr("src"), element.attr("data-src"))
                    .map(String::trim).firstOrNull { it.isNotEmpty() && !it.equals("about:blank", true) }
            }
            val reference = frame ?: content.wrapperRedirect() ?: throw menuFailure(page)
            val next = resolveMenuUrl(page, reference)
            if (hop == 3 || !visited.add(next)) throw menuFailure(page, next)
            page = get(next)
        }
        error("Unreachable OBS wrapper limit.")
    }

    private val ObsPage.hasContentSignature: Boolean get() = "contentSignature" in selectors

    private fun HtmlResponse.matches(definition: ObsPage, document: Document = Jsoup.parse(html)): Boolean =
        definition.selectors["contentSignature"]?.let { document.selectFirst(it) != null } ?: true

    private fun resolveMenuUrl(page: HtmlResponse, reference: String): HttpUrl = try {
        page.url.resolveObsUrl(reference)
    } catch (failure: IOException) {
        if (failure is ObsAccessException) throw failure
        throw menuFailure(page, page.url.resolve(reference), failure)
    }

    private fun menuFailure(
        page: HtmlResponse,
        redirect: HttpUrl? = null,
        cause: IOException? = null,
    ) = ObsAccessException(SyncErrorCode.MENU_RESOLVE_FAILED, page.trace.copy(redirect = redirect), cause)

    private fun Document.wrapperRedirect(): String? {
        val refresh = select("meta[http-equiv=refresh][content]").firstNotNullOfOrNull {
            refreshTarget.matchEntire(it.attr("content").trim())?.groupValues?.get(1)?.trim(' ', '\'', '"')
        }
        return refresh ?: select("script:not([src])").mapNotNull {
            wrapperLocation.matchEntire(it.data().trim())?.groupValues?.get(2)
        }.distinct().singleOrNull()
    }

    private fun menuTarget(value: String): MenuTarget? {
        val reference = value.trim()
        if (reference.isEmpty() || reference.startsWith('#')) return null
        if (!reference.startsWith("javascript:", ignoreCase = true) && !reference.contains('(')) {
            return MenuTarget.Url(reference)
        }
        postBackTarget.find(reference)?.let {
            return MenuTarget.PostBack(it.groupValues[1], it.groupValues[2])
        }
        val url = quotedPage.find(reference)?.groupValues?.get(1) ?: return null
        return MenuTarget.Url(url)
    }

    private suspend fun get(url: HttpUrl) = exchange(Request.Builder().url(url).build())

    private fun controlValues(field: Element): List<Pair<String, String>> {
        val name = field.attr("name")
        if (name.isBlank() || field.hasAttr("disabled")) return emptyList()
        return when {
            field.normalName() == "input" && field.attr("type").equals("hidden", ignoreCase = true) ->
                listOf(name to field.attr("value"))
            field.normalName() == "select" -> {
                val options = field.getElementsByTag("option")
                    .filterNot { it.hasAttr("disabled") || it.parent()?.hasAttr("disabled") == true }
                val selected = options.filter { it.hasAttr("selected") }
                val values = if (field.hasAttr("multiple")) selected
                else listOfNotNull(selected.firstOrNull() ?: options.firstOrNull())
                values.map { name to if (it.hasAttr("value")) it.attr("value") else it.text() }
            }
            else -> emptyList()
        }
    }

    private suspend fun exchange(initial: Request): HtmlResponse {
        var request = initial
        repeat(6) {
            if (!origin.hasSameOrigin(request.url)) throw IOException("Invalid OBS destination.")
            val response = try {
                fetch(request)
            } catch (failure: IOException) {
                if (failure is ObsAccessException || failure is SessionExpiredException) throw failure
                throw ObsAccessException(classifySyncError(failure), ObsRequestTrace(request.url), failure)
            }
            if (response.code in 200..299) return response
            val location = response.location
            if (response.code !in setOf(301, 302, 303, 307, 308) || location.isNullOrBlank()) {
                throw ObsAccessException(SyncErrorCode.http(response.code), response.trace)
            }
            val target = try {
                response.url.resolveObsUrl(location)
            } catch (failure: IOException) {
                val code = (failure as? ObsAccessException)?.code ?: SyncErrorCode.http(response.code)
                throw ObsAccessException(code, response.trace, failure)
            }
            request = request.newBuilder().url(target).apply {
                if (response.code in setOf(301, 302, 303)) get()
            }.build()
        }
        throw ObsAccessException(SyncErrorCode.NETWORK_IO, ObsRequestTrace(initial.url, request.url))
    }

    private suspend fun fetch(request: Request): HtmlResponse = calls.readResponse(request) {
        HtmlResponse(
            code = it.code,
            location = it.header("Location"),
            url = it.request.url,
            html = if (it.isSuccessful) it.body?.string().orEmpty() else "",
        )
    }

    private class HtmlResponse(
        val code: Int,
        val location: String?,
        val url: HttpUrl,
        val html: String,
    ) {
        val trace: ObsRequestTrace
            get() = ObsRequestTrace(url, location?.let(url::resolve), code)
    }

    private sealed interface MenuTarget {
        data class Url(val reference: String) : MenuTarget
        data class PostBack(val target: String, val argument: String) : MenuTarget
    }

    private companion object {
        val refreshTarget = Regex("""(?:0|1)\s*;\s*url\s*=\s*(.+)""", RegexOption.IGNORE_CASE)
        val wrapperLocation = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*(['"])([^'"\r\n]+)\1\s*;?""")
        val menuFallbackStatuses = setOf(400, 401, 403, 404, 405, 409, 500)
        val postBackTarget = Regex("""__doPostBack\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]*)['"]\s*\)""")
        val quotedPage = Regex("""['"]([^'"\s]+\.aspx(?:\?[^'"]*)?)['"]""", RegexOption.IGNORE_CASE)
    }
}
