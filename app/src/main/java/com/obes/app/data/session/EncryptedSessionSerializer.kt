package com.obes.app.data.session

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.obes.app.core.crypto.sessionAead
import com.google.crypto.tink.Aead
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
class SessionState(
    val sessions: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "SessionState(sessions=redacted)"
}

internal class EncryptedSessionSerializer(
    key: () -> Aead = ::sessionAead,
) : Serializer<SessionState> {
    private val aead by lazy(key)
    private val associatedData = "OBES/session-store/v1".encodeToByteArray()

    override val defaultValue = SessionState()

    override suspend fun readFrom(input: InputStream): SessionState {
        val ciphertext = input.readBytes()
        val plaintext = try {
            aead.decrypt(ciphertext, associatedData)
        } catch (_: GeneralSecurityException) {
            throw IOException("Could not decrypt OBS sessions.")
        }
        return try {
            Json.decodeFromString<SessionState>(plaintext.decodeToString())
        } catch (_: SerializationException) {
            throw CorruptionException("Invalid OBS session data.")
        } finally {
            plaintext.fill(0)
        }
    }

    override suspend fun writeTo(t: SessionState, output: OutputStream) {
        val plaintext = Json.encodeToString(SessionState.serializer(), t).encodeToByteArray()
        val ciphertext = try {
            aead.encrypt(plaintext, associatedData)
        } catch (_: GeneralSecurityException) {
            throw IOException("Could not encrypt OBS sessions.")
        } finally {
            plaintext.fill(0)
        }
        output.write(ciphertext)
    }
}
