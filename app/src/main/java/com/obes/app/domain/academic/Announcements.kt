package com.obes.app.domain.academic

import kotlinx.serialization.Serializable

@Serializable
data class AnnouncementLink(val label: String, val url: String) {
    override fun toString() = "AnnouncementLink(redacted)"
}

data class Announcement(
    val externalKey: String,
    val title: String,
    val publishedAtText: String? = null,
    val publishedAtEpochMillis: Long? = null,
    val sender: String? = null,
    val category: String? = null,
    val summary: String? = null,
    val content: String? = null,
    val links: List<AnnouncementLink> = emptyList(),
    val hasDetail: Boolean = false,
    val isRead: Boolean = false,
    internal val matchKey: String? = null,
) {
    override fun toString() = "Announcement(redacted)"
}

data class AnnouncementFeed(val items: List<Announcement> = emptyList(), val lastSuccessAt: Long? = null)
