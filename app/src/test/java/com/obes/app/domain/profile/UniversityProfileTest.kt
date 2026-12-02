package com.obes.app.domain.profile

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class UniversityProfileTest {
    @Test
    fun `inner pages resolve directly against the OBS origin`() {
        val profile = Json.decodeFromString<UniversityProfile>(
            """
            {
              "id": "test",
              "name": "Test Üniversitesi",
              "baseUrl": "https://obs.example.test",
              "login": { "path": "/student/login" },
              "pages": {
                "grades": { "path": "/student/grades?term=2", "selectors": { "table": "#grades" } }
              }
            }
            """.trimIndent(),
        )

        assertEquals("https://obs.example.test/student/login", profile.loginUrl)
        assertEquals("https://obs.example.test/student/grades?term=2", profile.pageUrl("grades"))
        assertEquals("#grades", profile.pages.getValue("grades").selectors["table"])
        assertNull(profile.pageUrl("attendance"))
    }

    @Test
    fun `inner pages cannot replace the OBS origin`() {
        listOf("//other.example.test/grades", "https://other.example.test/grades").forEach { path ->
            assertThrows(IllegalArgumentException::class.java) { ObsPage(path) }
        }
    }
}
