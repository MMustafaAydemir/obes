package com.obes.app.core.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient

internal fun sessionAead(): Aead =
    AndroidKeystoreKmsClient.getOrGenerateNewAeadKey("android-keystore://obes-session-v1")
