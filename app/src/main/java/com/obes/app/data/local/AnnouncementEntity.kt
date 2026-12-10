package com.obes.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "announcements",
    primaryKeys = ["accountId", "externalKey"],
    foreignKeys = [
        ForeignKey(
            entity = StudentAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("accountId")],
)
data class AnnouncementEntity(
    val accountId: String,
    val externalKey: String,
    val title: String,
    val publishedAtText: String?,
    val publishedAtEpochMillis: Long?,
    val sender: String?,
    val category: String?,
    val summary: String?,
    val content: String?,
    val linksJson: String,
    val hasDetail: Boolean,
    val isRead: Boolean,
    val matchKey: String?,
) {
    override fun toString() = "AnnouncementEntity(redacted)"
}
