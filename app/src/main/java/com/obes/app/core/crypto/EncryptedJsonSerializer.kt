package com.obes.app.core.crypto

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.google.crypto.tink.Aead
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal class EncryptedJsonSerializer<T>(
    override val defaultValue: T,
    private val serializer: KSerializer<T>,
    context: String,
    key: () -> Aead,
) : Serializer<T> {
    private val aead by lazy(key)
    private val associatedData = context.encodeToByteArray()

    override suspend fun readFrom(input: InputStream): T {
        val plaintext = try {
            aead.decrypt(input.readBytes(), associatedData)
        } catch (_: GeneralSecurityException) {
            throw IOException("Could not decrypt local data.")
        }
        return try {
            Json.decodeFromString(serializer, plaintext.decodeToString())
        } catch (_: SerializationException) {
            throw CorruptionException("Invalid encrypted local data.")
        } finally {
            plaintext.fill(0)
        }
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        val plaintext = Json.encodeToString(serializer, t).encodeToByteArray()
        val ciphertext = try {
            aead.encrypt(plaintext, associatedData)
        } catch (_: GeneralSecurityException) {
            throw IOException("Could not encrypt local data.")
        } finally {
            plaintext.fill(0)
        }
        output.write(ciphertext)
    }
}
