package com.obes.app.domain.academic

@JvmInline
value class SyncErrorCode private constructor(val value: String) {
    companion object {
        val DNS_OR_OFFLINE = SyncErrorCode("DNS_OR_OFFLINE")
        val TLS_HANDSHAKE = SyncErrorCode("TLS_HANDSHAKE")
        val CLEARTEXT_BLOCKED = SyncErrorCode("CLEARTEXT_BLOCKED")
        val COOKIE_MISSING = SyncErrorCode("COOKIE_MISSING")
        val MENU_RESOLVE_FAILED = SyncErrorCode("MENU_RESOLVE_FAILED")
        val SESSION_EXPIRED = SyncErrorCode("SESSION_EXPIRED")
        val PARSE_FAILED = SyncErrorCode("PARSE_FAILED")
        val NETWORK_IO = SyncErrorCode("NETWORK_IO")
        internal val GPA_RECALC_SKIPPED_NO_LETTER_CHANGE = SyncErrorCode("GPA_RECALC_SKIPPED_NO_LETTER_CHANGE")
        internal val GPA_RECALCULATED_ON_LETTER_DIFF = SyncErrorCode("GPA_RECALCULATED_ON_LETTER_DIFF")
        internal val LOGIN_REJECTED_OTHER = SyncErrorCode("LOGIN_REJECTED_OTHER")
        internal val DIRECT_LOGIN_TRIGGERED = SyncErrorCode("DIRECT_LOGIN_TRIGGERED")
        internal val DIRECT_LOGIN_CAPTCHA_READY = SyncErrorCode("DIRECT_LOGIN_CAPTCHA_READY")

        internal fun nativeLogin(reason: String): SyncErrorCode = SyncErrorCode("INTERACTIVE_$reason")

        fun http(status: Int): SyncErrorCode {
            require(status in 100..599)
            return SyncErrorCode("HTTP_STATUS_$status")
        }
    }
}
