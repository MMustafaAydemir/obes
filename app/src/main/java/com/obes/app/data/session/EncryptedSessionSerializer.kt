package com.obes.app.data.session

import androidx.datastore.core.Serializer
import com.obes.app.core.crypto.EncryptedJsonSerializer
import com.obes.app.core.crypto.sessionAead
import com.google.crypto.tink.Aead
import kotlinx.serialization.Serializable

@Serializable
class SessionState(
    val sessions: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "SessionState(sessions=redacted)"
}

internal class EncryptedSessionSerializer(
    key: () -> Aead = ::sessionAead,
) : Serializer<SessionState> by EncryptedJsonSerializer(
    SessionState(), SessionState.serializer(), "OBES/session-store/v1", key,
)
