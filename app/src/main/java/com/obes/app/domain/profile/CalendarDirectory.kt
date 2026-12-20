package com.obes.app.domain.profile

import com.obes.app.domain.academic.Course
import kotlinx.serialization.Serializable

@Serializable
data class Department(val id: String, val name: String, val prefix: String, val site: String, val archive: String? = null, val unit: String? = null)

@Serializable
data class CalendarDirectory(
    val domain: String,
    val zoneId: String,
    val archive: String,
    val links: String,
    val files: String,
    val rows: String,
    val departments: List<Department>,
) {
    fun suggest(courses: List<Course>): Department? {
        val counts = courses.groupingBy {
            it.id.code.trim().takeWhile(Char::isLetter).uppercase().replace('İ', 'I').replace('Ş','S').replace('Ö','O')
                .replace('Ü','U').replace('Ç','C').replace('Ğ','G')
        }.eachCount()
        val ranked = departments.groupBy { department ->
            department.prefix.split(',').filter(String::isNotBlank).sumOf { counts[it] ?: 0 }
        }.filterKeys { it > 0 }
        return ranked.maxByOrNull { it.key }?.value?.singleOrNull()
    }
}
