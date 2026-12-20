package com.obes.app.data.academic

import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.UniversityProfile
import com.obes.app.domain.profile.WebAnnouncementConfig
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

internal data class PublicPage(val items: List<PublicAnnouncement>, val nextUrl: String?)

internal class PublicAnnouncementParser(private val config: WebAnnouncementConfig, private val domain: String) {
    fun parse(html: String, url: HttpUrl, page: Int): PublicPage {
        val doc = Jsoup.parse(html, url.toString())
        val list = doc.selectFirst(config.container) ?: throw IOException("Missing announcement archive")
        val entries = list.select(config.item)
        val items = entries.mapNotNull { card ->
            val anchor = card.selectFirst(config.link) ?: return@mapNotNull null
            val href = anchor.attr("href").trim()
            if (href.isBlank() || href.startsWith("#")) return@mapNotNull null
            val target = url.resolve(href)?.takeIf { it.university(domain) && it != url }
                ?: return@mapNotNull null
            val title = anchor.selectFirst(config.title)?.text()?.trim()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            PublicAnnouncement(title.take(500), card.selectFirst(config.date)?.text()?.take(80)?.ifBlank { null },
                card.selectFirst(config.summary)?.text()?.trim()?.take(600)?.ifBlank { null },
                target.newBuilder().fragment(null).build().toString())
        }.distinctBy { it.url }
        if (items.isEmpty() && (list.childrenSize() > 0 || list.hasText())) throw IOException("Unexpected announcement list")
        val next = doc.select(config.pages).firstOrNull { it.text().trim().toIntOrNull() == page + 1 }
            ?.attr("href")?.let(url::resolve)?.takeIf { it.university(domain) && it.host == url.host && it != url }
        return PublicPage(items, next?.toString())
    }
}

internal fun interface PublicAnnouncementSource {
    suspend fun fetch(profile: UniversityProfile, source: AnnouncementSourceType, departmentId: String?,
        page: Int, next: String?): PublicPage
}

internal class UniversityAnnouncementSource @Inject constructor() : PublicAnnouncementSource {
    override suspend fun fetch(profile: UniversityProfile, source: AnnouncementSourceType, departmentId: String?,
        page: Int, next: String?): PublicPage = withContext(Dispatchers.IO) {
        val config = profile.webAnnouncements ?: throw IOException()
        val directory = profile.calendar ?: throw IOException()
        val archive = when (source) {
            AnnouncementSourceType.OBS -> null
            AnnouncementSourceType.UNIVERSITY -> config.universityArchive.toHttpUrlOrNull()
            AnnouncementSourceType.DEPARTMENT -> directory.departments.singleOrNull { it.id == departmentId }?.let {
                it.site.toHttpUrlOrNull()?.resolve(it.archive ?: directory.archive)
            }
        } ?: throw IOException()
        val url = if (page == 1) archive else next?.toHttpUrlOrNull() ?: throw IOException()
        if (!url.university(directory.domain) || url.host != archive.host ||
            !url.encodedPath.startsWith(archive.encodedPath)) throw IOException()
        val bytes = PublicUniversityHttp.download(url, directory.domain)
        PublicAnnouncementParser(config, directory.domain).parse(bytes.decodeToString(), url, page)
    }
}

internal fun demoPublicPage(source: AnnouncementSourceType): PublicPage {
    val titles = when (source) {
        AnnouncementSourceType.DEPARTMENT -> listOf("Proje sunum takvimi", "Staj bilgilendirme toplantısı")
        AnnouncementSourceType.UNIVERSITY -> listOf("Kütüphane çalışma saatleri", "Bahar dönemi etkinlikleri")
        AnnouncementSourceType.OBS -> error("OBS uses its own demo feed")
    }
    return PublicPage(titles.map { PublicAnnouncement(it, "12 Ocak 2027", "Demo için hazırlanmış örnek duyuru.", null) }, null)
}
