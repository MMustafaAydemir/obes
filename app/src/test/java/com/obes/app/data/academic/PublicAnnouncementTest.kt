package com.obes.app.data.academic

import com.obes.app.data.local.PublicPageEntity
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.AnnouncementSourceType.*
import com.obes.app.domain.academic.PublicAnnouncement
import java.io.IOException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PublicAnnouncementTest {
    private val parser = PublicAnnouncementParser(samsunProfile().webAnnouncements!!, "samsun.edu.tr")
    private val url = "https://sample.samsun.edu.tr/k/duyurular/".toHttpUrl()

    private fun card(link: String, summary: String = "") = """
        <article class="box">
            <div class="time"><span>4 Ocak 2027</span></div>
            <div class="head"><a href="$link"><span class="title">Test &amp; örnek</span></a></div>
            <div class="desc">$summary</div>
        </article>"""

    private fun archive(content: String) = """
        <nav>${card("/menu/")}</nav>
        <section aria-label="Yazı Listesi" class="boxs">$content</section>
        <div class="pagenavi"><a href="page/2/">2</a><a href="page/3/">3</a></div>"""

    @Test fun readsOnlyArchiveAndCanonicalLinks() {
        val data = parser.parse(archive(card("/one/", "<b>Özet</b>") + card("/one/#detail") + card("/two/")), url, 1)
        assertEquals(2, data.items.size)
        assertEquals(PublicAnnouncement("Test & örnek", "4 Ocak 2027", "Özet",
            "https://sample.samsun.edu.tr/one/"), data.items.first())
        assertNull(data.items.last().summary)
        assertEquals("https://sample.samsun.edu.tr/k/duyurular/page/2/", data.nextUrl)
    }

    @Test fun rejectsExternalLinksCredentialsAndHttp() {
        val invalid = listOf("https://samsun.edu.tr.fake.org/", "http://samsun.edu.tr/",
            "https://x@samsun.edu.tr/", "javascript:alert(1)", "https://samsun.edu.tr:8443/")
        val html = archive(card("/good/") + invalid.joinToString("") { card(it) })
            .replace("page/2/", "https://evil.example/next/")
        val page = parser.parse(html, url, 1)
        assertEquals("https://sample.samsun.edu.tr/good/", page.items.single().url)
        assertNull(page.nextUrl)
    }

    @Test fun emptyArchiveIsDistinctFromMarkupFailure() {
        assertTrue(parser.parse(archive(""), url, 1).items.isEmpty())
        assertThrows(IOException::class.java) { parser.parse(archive("<div>Unexpected</div>"), url, 1) }
        assertThrows(IOException::class.java) { parser.parse("<body>Error</body>", url, 1) }
    }

    @Test fun reconstructsSeparateOrderedPagesWithoutDuplicates() {
        fun row(source: String, page: Int, vararg links: String) = PublicPageEntity("demo", source, null, page,
            Json.encodeToString(links.map { PublicAnnouncement(it, null, null, it) }), if (page == 1) "next" else null, page.toLong())
        val result = listOf(row(DEPARTMENT.name, 2, "b", "c"), row(UNIVERSITY.name, 1, "a"),
            row(DEPARTMENT.name, 1, "a", "b")).toFeeds()
        assertEquals(listOf("a","b","c"), result.getValue(DEPARTMENT).items.map { it.url })
        assertEquals(1, result.getValue(UNIVERSITY).items.size)
        assertEquals(1L, result.getValue(DEPARTMENT).lastSuccessAt)
        assertNull(result.getValue(DEPARTMENT).nextUrl)
        assertFalse(OBS in result)
    }
}
