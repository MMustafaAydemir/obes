package com.obes.app.data.profile

import android.content.Context
import com.obes.app.domain.profile.UniversityProfile
import com.obes.app.domain.profile.UniversityProfiles
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Singleton
class BundledUniversityProfiles @Inject constructor(
    @ApplicationContext context: Context,
) : UniversityProfiles {
    private val assets = context.assets

    override suspend fun load(): List<UniversityProfile> = withContext(Dispatchers.IO) {
        assets.list("profiles").orEmpty()
            .filter { it.endsWith(".json") }
            .sorted()
            .map { filename ->
                assets.open("profiles/$filename").bufferedReader().use { reader ->
                    Json.decodeFromString<UniversityProfile>(reader.readText())
                }
            }
    }
}
