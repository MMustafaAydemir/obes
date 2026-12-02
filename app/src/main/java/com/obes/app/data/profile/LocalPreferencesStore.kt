package com.obes.app.data.profile

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.obes.app.domain.profile.LocalPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Singleton
class LocalPreferencesStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = DataStoreFactory.create(
        serializer = PreferencesSerializer,
        produceFile = { context.noBackupFilesDir.resolve("local-preferences.json") },
    )
    val data = store.data

    suspend fun update(transform: (LocalPreferences) -> LocalPreferences) {
        store.updateData(transform)
    }
}

private object PreferencesSerializer : Serializer<LocalPreferences> {
    override val defaultValue = LocalPreferences()

    override suspend fun readFrom(input: InputStream): LocalPreferences = try {
        Json.decodeFromString(input.readBytes().decodeToString())
    } catch (_: SerializationException) {
        throw CorruptionException("Invalid local preferences.")
    }

    override suspend fun writeTo(t: LocalPreferences, output: OutputStream) {
        output.write(Json.encodeToString(t).encodeToByteArray())
    }
}
