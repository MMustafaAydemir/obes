package com.obes.app.data.local

import java.sql.DriverManager
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PublicPageMigrationTest {
    private fun tables(version: Int): Map<String, String> {
        val path = "/com.obes.app.data.local.ObesDatabase/$version.json"
        val schema = checkNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use {
            Json.parseToJsonElement(it.readText()).jsonObject
        }
        return schema.getValue("database").jsonObject.getValue("entities").jsonArray.associate {
            val table = it.jsonObject.getValue("tableName").jsonPrimitive.content
            table to it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)
        }
    }

    @Test fun v11AddsIndependentPagesWithoutChangingExistingTables() {
        val initial = tables(10)
        val updated = tables(11)
        val added = "public_announcement_pages"
        assertEquals(initial, updated - added)
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys=ON")
                initial.values.forEach { sql.execute(it) }
                sql.execute("INSERT INTO student_accounts (id, universityProfileId, isDemo) VALUES ('a', 'test', 0)")
                sql.execute("INSERT INTO announcements (accountId, externalKey, title, linksJson, hasDetail, isRead) VALUES ('a','key','old','[]',0,1)")
                sql.execute(updated.getValue(added))
                for (source in listOf("DEPARTMENT", "UNIVERSITY"))
                    sql.execute("INSERT INTO $added (accountId, source, page, itemsJson, syncedAt) VALUES ('a','$source',1,'[]',42)")
                sql.executeQuery("SELECT isRead FROM announcements WHERE title='old'").use {
                    assertTrue(it.next())
                    assertEquals(1, it.getInt(1))
                }
                sql.execute("DELETE FROM student_accounts WHERE id='a'")
                sql.executeQuery("SELECT * FROM $added").use { assertFalse(it.next()) }
            }
        }
    }
}
