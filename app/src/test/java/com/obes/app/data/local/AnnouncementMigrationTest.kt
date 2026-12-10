package com.obes.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import java.sql.DriverManager
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AnnouncementMigrationTest {
    @Test
    fun `v7 preserves academic rows and v8 isolates identical keys per account`() {
        val schema = checkNotNull(javaClass.getResourceAsStream("/com.obes.app.data.local.ObesDatabase/7.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys=ON")
                schema.getValue("database").jsonObject.getValue("entities").jsonArray.forEach {
                    val entity = it.jsonObject
                    sql.execute(entity.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", entity.getValue("tableName").jsonPrimitive.content))
                }
                val accounts = listOf("primary", "secondary:fixture", "demo:fixture")
                accounts.forEach { id ->
                    sql.execute("INSERT INTO student_accounts (id, universityProfileId, isDemo, lastSyncedAtEpochMillis) VALUES ('$id', 'fixture', ${if (id.startsWith("demo:")) 1 else 0}, 42)")
                }
                sql.execute("INSERT INTO enrollments (id, accountId, termKey, courseKey, courseCode, courseName) VALUES ('sample', 'primary', 'term', 'SYN', 'SYN', 'Synthetic')")
                sql.execute("INSERT INTO grades (enrollmentId, letterGrade) VALUES ('sample', 'BB')")
                val db = mockk<SupportSQLiteDatabase>()
                every { db.execSQL(any<String>()) } answers { sql.execute(firstArg<String>()); Unit }
                announcementsMigration.migrate(db)
                sql.executeQuery("SELECT letterGrade FROM grades WHERE enrollmentId = 'sample'").use {
                    assertTrue(it.next())
                    assertEquals("BB", it.getString(1))
                }
                sql.executeQuery("SELECT COUNT(*) FROM student_accounts WHERE lastSyncedAtEpochMillis = 42 AND lastAnnouncementsSyncAt IS NULL").use {
                    assertTrue(it.next())
                    assertEquals(3, it.getInt(1))
                }
                accounts.forEach { id ->
                    sql.execute("INSERT INTO announcements (accountId, externalKey, title, linksJson, hasDetail, isRead) VALUES ('$id', 'same-key', 'Fixture', '[]', 0, 0)")
                }
                sql.execute("UPDATE announcements SET isRead = 1 WHERE accountId = 'primary' AND externalKey = 'same-key'")
                sql.executeQuery("SELECT accountId FROM announcements WHERE isRead = 1").use {
                    assertTrue(it.next())
                    assertEquals("primary", it.getString(1))
                    assertFalse(it.next())
                }
                sql.execute("DELETE FROM student_accounts WHERE id = 'secondary:fixture'")
                sql.executeQuery("SELECT COUNT(*) FROM announcements").use {
                    assertTrue(it.next())
                    assertEquals(2, it.getInt(1))
                }
                sql.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
            }
        }
    }
}
