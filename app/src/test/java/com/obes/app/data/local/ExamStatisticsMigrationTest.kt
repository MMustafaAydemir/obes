package com.obes.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.obes.app.domain.academic.AccountSlot
import io.mockk.every
import io.mockk.mockk
import java.sql.DriverManager
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ExamStatisticsMigrationTest {
    @Test
    fun `version five upgrades existing grades into independent exam rows without losing account data`() {
        val schema = checkNotNull(javaClass.getResourceAsStream("/com.obes.app.data.local.ObesDatabase/5.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        val primary = AccountSlot.PRIMARY.accountId("test")
        val secondary = AccountSlot.SECONDARY.accountId("test")
        val demo = "demo:profile"
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys=ON")
                schema.getValue("database").jsonObject.getValue("entities").jsonArray.forEach {
                    val entity = it.jsonObject
                    sql.execute(entity.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", entity.getValue("tableName").jsonPrimitive.content))
                }
                listOf(primary, secondary, demo).forEachIndexed { index, id ->
                    val demoFlag = if (id == demo) 1 else 0
                    sql.execute("INSERT INTO student_accounts (id, universityProfileId, isDemo, gradeFingerprint) VALUES ('$id', 'profile', $demoFlag, 'legacy')")
                    sql.execute("INSERT INTO enrollments (id, accountId, termKey, courseKey, courseCode, courseName) VALUES ('e$index', '$id', 'term', 'SYN', 'SYN', 'Synthetic')")
                    sql.execute("INSERT INTO grades (enrollmentId, midterm, finalExam, letterGrade) VALUES ('e$index', ${70 + index}, 82, 'BB')")
                }
                val db = mockk<SupportSQLiteDatabase>()
                every { db.execSQL(any<String>()) } answers { sql.execute(firstArg<String>()); Unit }
                examStatisticsMigration.migrate(db)
                sql.executeQuery("SELECT COUNT(*) FROM exams WHERE classAverage IS NULL AND weightPercent IS NULL AND hasDetail = 0").use {
                    assertTrue(it.next())
                    assertEquals(6, it.getInt(1))
                }
                sql.execute("UPDATE exams SET classAverage = 62.5 WHERE enrollmentId = 'e0' AND examId = 'midterm'")
                sql.execute("UPDATE exams SET classAverage = 93.0 WHERE enrollmentId = 'e1' AND examId = 'midterm'")
                examPostBackMigration.migrate(db)
                sql.executeQuery("SELECT COUNT(*) FROM exams WHERE postBackTarget IS NULL AND postBackArgument IS NULL").use {
                    assertTrue(it.next())
                    assertEquals(6, it.getInt(1))
                }
                sql.executeQuery("""
                    SELECT a.id, a.gradeFingerprint, g.letterGrade, x.score, x.classAverage
                    FROM exams x JOIN enrollments e ON e.id = x.enrollmentId
                    JOIN grades g ON g.enrollmentId = e.id JOIN student_accounts a ON a.id = e.accountId
                    WHERE x.examId = 'midterm' ORDER BY e.id
                """.trimIndent()).use { rows ->
                    listOf(primary to 62.5, secondary to 93.0, demo to null).forEachIndexed { index, (id, average) ->
                        assertTrue(rows.next())
                        assertEquals(id, rows.getString("id"))
                        assertEquals("legacy", rows.getString("gradeFingerprint"))
                        assertEquals("BB", rows.getString("letterGrade"))
                        assertEquals(70.0 + index, rows.getDouble("score"))
                        assertEquals(average, rows.getObject("classAverage"))
                    }
                    assertFalse(rows.next())
                }
                sql.execute("DELETE FROM student_accounts WHERE id = '$secondary'")
                sql.executeQuery("SELECT COUNT(*) FROM exams WHERE enrollmentId = 'e1'").use {
                    assertTrue(it.next())
                    assertEquals(0, it.getInt(1))
                }
                sql.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
            }
        }
    }
}
