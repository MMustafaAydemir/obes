package com.obes.app.data.academic

import com.obes.app.data.OfflineHttp
import com.obes.app.data.fixture
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.response
import com.obes.app.data.samsunProfile
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.StudyAccount
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ProlizAnnouncementSourceTest {
    private val profile = samsunProfile()
    private val primary = StudyAccount.Real(profile.id, AccountSlot.PRIMARY.accountId("fixture"))
    private val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("fixture"))

    @Test
    fun `empty general callback leaves faculty tab and department postback independently available`() = runTest {
        val diagnostics = mutableListOf<AnnouncementDiagnostic>()
        val shell = """
            <form method="post" action="index.aspx">
                <input type="hidden" name="__VIEWSTATE" value="fixture-state">
                <a href="#" onclick="menu_close(1, '/oibs/start.aspx?gkm=fixture-general')"><span>Genel Duyurular</span></a>
                <button type="button" data-bs-target="#faculty-panel">Fakülte Duyuruları</button>
                <a href="javascript:__doPostBack('deptTab','')">Bölüm Duyuruları</a>
                <section id="faculty-panel" data-announcements>
                    <article class="announcement-item" data-announcement-id="faculty">
                        <h3 class="announcement-title">Sentetik fakülte duyurusu</h3>
                        <div class="announcement-content">Sentetik fakülte metni</div>
                    </article>
                </section>
            </form>
        """.trimIndent()
        OfflineHttp { request ->
            when (request.url.encodedPath.substringAfterLast('/')) {
                "start.aspx" -> {
                    assertEquals("fixture-general", request.url.queryParameter("gkm"))
                    request.response("<table id='grd_duyuru'><tr><td>Genel duyuru yok.</td></tr></table>")
                }
                "index.aspx" -> if (request.method == "GET") request.response(shell) else {
                    val body = request.body as FormBody
                    val fields = (0 until body.size).associate { body.name(it) to body.value(it) }
                    assertEquals("deptTab", fields["__EVENTTARGET"])
                    request.response("""<section data-announcements><article class="announcement-item" data-announcement-id="dept">
                        <h3 class="announcement-title">Sentetik bölüm duyurusu</h3><div class="announcement-content">Sentetik bölüm metni</div>
                        </article></section>""")
                }
                else -> error("Unexpected request")
            }
        }.use { offline ->
            val source = ProlizAnnouncementSource({ _, _ -> WebFormsPostBackClient(profile, offline.client) }, diagnostics::add)
            val items = source.fetch(primary, profile)
            assertEquals(setOf("Fakülte Duyuruları", "Bölüm Duyuruları"), items.map { it.category }.toSet())
            assertEquals(listOf(
                AnnouncementDiagnostic.CategoryChecked(AccountSlot.PRIMARY, AnnouncementCategory.GENERAL, CategoryStatus.EMPTY, 0),
                AnnouncementDiagnostic.CategoryChecked(AccountSlot.PRIMARY, AnnouncementCategory.FACULTY, CategoryStatus.FOUND, 1),
                AnnouncementDiagnostic.CategoryChecked(AccountSlot.PRIMARY, AnnouncementCategory.DEPARTMENT, CategoryStatus.FOUND, 1),
            ), diagnostics.filterIsInstance<AnnouncementDiagnostic.CategoryChecked>())
        }
    }

    @Test
    fun `menu and shell merge date variants and retain safe readable inline content`() = runTest {
        val diagnostics = mutableListOf<AnnouncementDiagnostic>()
        OfflineHttp { request ->
            when (request.url.encodedPath.substringAfterLast('/')) {
                "index.aspx" -> request.response(fixture("announcements_shell"))
                "announcement.aspx" -> {
                    assertEquals("synthetic-only", request.url.queryParameter("gkm"))
                    request.response(fixture("announcements_list"))
                }
                else -> error("Unexpected request")
            }
        }.use { offline ->
            val source = ProlizAnnouncementSource({ _, _ -> WebFormsPostBackClient(profile, offline.client) }, diagnostics::add)
            val result = source.fetch(primary, profile)
            assertEquals(4, result.size)
            val merged = result.single { it.title == "Sentetik bölüm toplantısı" }
            assertTrue(merged.content!!.startsWith("Birinci satır metni.\nİkinci satır."))
            assertFalse(merged.content.contains("secret_example"))
            assertEquals(listOf("https://example.org/duyuru"), merged.links.map { it.url })
            assertEquals("Gömülü sentetik ayrıntı", result.single { it.title == "Sentetik modal" }.content)
            val expected = LocalDateTime.of(2026, 12, 9, 14, 30).atZone(ZoneId.of("Europe/Istanbul")).toInstant().toEpochMilli()
            assertEquals(expected, result.single { it.title == "Sentetik PostBack" }.publishedAtEpochMillis)
            assertEquals(AnnouncementDiagnostic.Parsed(AccountSlot.PRIMARY, 4, 2), diagnostics.last())
        }
    }

    @Test
    fun `detail resolves fresh postback or URL with the account client and detects login redirects`() = runTest {
        val opened = mutableListOf<String>()
        var expireDetail = false
        OfflineHttp { request ->
            when (request.url.encodedPath.substringAfterLast('/')) {
                "index.aspx" -> request.response(fixture("announcements_shell"))
                "announcement.aspx" -> if (request.method == "GET") request.response(fixture("announcements_list")) else {
                    val body = request.body as FormBody
                    val data = (0 until body.size).associate { body.name(it) to body.value(it) }
                    assertEquals("grid\$ctl02\$detail", data["__EVENTTARGET"])
                    assertEquals("synthetic-state", data["__VIEWSTATE"])
                    assertEquals("synthetic-validation", data["__EVENTVALIDATION"])
                    assertTrue(request.header("Referer")!!.endsWith("gkm=synthetic-only"))
                    request.response("<div class='modal-body'><p>Sentetik POST ayrıntısı</p></div>")
                }
                "announcement_detail.aspx" -> if (expireDetail) request.response(code = 302, location = profile.loginUrl)
                    else request.response("<div class='announcement-detail'>Sentetik GET ayrıntısı</div>")
                else -> error("Unexpected request")
            }
        }.use { offline ->
            val source = ProlizAnnouncementSource({ _, id ->
                opened += id
                WebFormsPostBackClient(profile, offline.client)
            })
            val items = source.fetch(primary, profile)
            val post = items.single { it.title == "Sentetik PostBack" }
            val get = items.single { it.title == "Sentetik detay bağlantısı" }
            assertEquals("Sentetik POST ayrıntısı", source.detail(primary, profile, post).content)
            assertEquals("Sentetik GET ayrıntısı", source.detail(secondary, profile, get).content)
            expireDetail = true
            assertThrowsExactly(SessionExpiredException::class.java) {
                kotlinx.coroutines.runBlocking { source.detail(secondary, profile, get) }
            }
            assertEquals(listOf(primary.localId, primary.localId, secondary.localId, secondary.localId), opened)
        }
    }

    @Test
    fun `known empty iframe is distinguished from unrecognized HTML`() = runTest {
        val routes = mutableListOf<String>()
        OfflineHttp { request ->
            val path = request.url.encodedPath.substringAfterLast('/')
            routes += path
            when (path) {
                "index.aspx" -> request.response("<iframe src='duyuru_new.aspx'></iframe>")
                "duyuru_new.aspx" -> request.response("<table id='grd_duyuru'><tr><td>Genel duyuru bulunmamaktadır.</td></tr></table>")
                else -> request.response(code = 404)
            }
        }.use { offline ->
            val source = ProlizAnnouncementSource({ _, _ -> WebFormsPostBackClient(profile, offline.client) })
            assertTrue(source.fetch(primary, profile).isEmpty())
            assertTrue(routes.contains("duyuru_new.aspx"))
        }
    }
}
