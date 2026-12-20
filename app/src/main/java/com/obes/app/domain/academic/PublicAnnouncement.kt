package com.obes.app.domain.academic

import kotlinx.serialization.Serializable

enum class AnnouncementSourceType(val label: String) {
    OBS("OBS"), DEPARTMENT("Bölüm"), UNIVERSITY("Üniversite")
}

@Serializable
data class PublicAnnouncement(
    val title: String,
    val date: String?,
    val summary: String?,
    val url: String?,
)

data class PublicFeed(
    val departmentId: String?,
    val items: List<PublicAnnouncement>,
    val lastSuccessAt: Long,
    val page: Int,
    val nextUrl: String?,
)
