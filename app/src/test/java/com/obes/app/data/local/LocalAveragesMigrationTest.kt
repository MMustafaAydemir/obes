package com.obes.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import java.sql.DriverManager
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LocalAveragesMigrationTest {
    @Test
    fun `migration from version four preserves accounts grades terms schedule and attendance`() {
        val schema = checkNotNull(javaClass.getResourceAsStream("/com.obes.app.data.local.ObesDatabase/4.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys=ON")
                for (entry in schema.getValue("database").jsonObject.getValue("entities").jsonArray) {
                    val entity = entry.jsonObject
                    sql.execute(entity.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", entity.getValue("tableName").jsonPrimitive.content))
                }
                sql.execute("INSERT INTO student_accounts (id, universityProfileId, isDemo, cumulativeGpa, officialAgno, sessionStatus) VALUES ('fixture', 'demo-profile', 0, 2.75, 3.99, 'ACTIVE')")
                sql.execute("INSERT INTO student_accounts (id, universityProfileId, isDemo) VALUES ('demo:demo-profile', 'demo-profile', 1)")
                sql.execute("INSERT INTO academic_terms (accountId, termKey, label) VALUES ('fixture', 'term', '2025-2026 Güz')")
                sql.execute("INSERT INTO enrollments (id, accountId, termKey, courseKey, courseCode, courseName) VALUES ('course', 'fixture', 'term', 'sample', 'SMP', 'Sample')")
                sql.execute("INSERT INTO grades (enrollmentId, letterGrade) VALUES ('course', 'BB')")
                sql.execute("INSERT INTO schedule_slots (enrollmentId, dayOfWeek, startMinuteOfDay, endMinuteOfDay) VALUES ('course', 1, 510, 570)")
                sql.execute("INSERT INTO attendance (enrollmentId, component, absentHours) VALUES ('course', 'THEORY', 2)")
                val db = mockk<SupportSQLiteDatabase>()
                every { db.execSQL(any<String>()) } answers { sql.execute(firstArg<String>()); Unit }
                localAveragesMigration.migrate(db)

                sql.executeQuery("""
                    SELECT cumulativeGpa, officialAgno, sessionStatus, gradeFingerprint, localAveragesJson,
                           letterGrade, startMinuteOfDay, absentHours, label
                    FROM student_accounts JOIN enrollments ON enrollments.accountId = student_accounts.id
                    JOIN grades ON grades.enrollmentId = enrollments.id
                    JOIN schedule_slots ON schedule_slots.enrollmentId = enrollments.id
                    JOIN attendance ON attendance.enrollmentId = enrollments.id
                    JOIN academic_terms ON academic_terms.accountId = student_accounts.id
                """.trimIndent()).use { row ->
                    assertTrue(row.next())
                    assertEquals(2.75, row.getDouble("cumulativeGpa"))
                    assertEquals(3.99, row.getDouble("officialAgno"))
                    assertEquals("ACTIVE", row.getString("sessionStatus"))
                    assertEquals("2025-2026 Güz", row.getString("label"))
                    assertNull(row.getObject("gradeFingerprint"))
                    assertNull(row.getObject("localAveragesJson"))
                    assertEquals("BB", row.getString("letterGrade"))
                    assertEquals(510, row.getInt("startMinuteOfDay"))
                    assertEquals(2.0, row.getDouble("absentHours"))
                    assertFalse(row.next())
                }
                sql.execute("UPDATE student_accounts SET gradeFingerprint = 'hash', localAveragesJson = '{}' WHERE id = 'fixture'")
                sql.executeQuery("SELECT gradeFingerprint, localAveragesJson FROM student_accounts WHERE isDemo = 1").use { row ->
                    assertTrue(row.next())
                    assertNull(row.getObject("gradeFingerprint"))
                    assertNull(row.getObject("localAveragesJson"))
                }
                sql.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
            }
        }
    }
}
