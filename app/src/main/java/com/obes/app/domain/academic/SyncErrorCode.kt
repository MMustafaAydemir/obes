package com.obes.app.domain.academic

@JvmInline
value class SyncErrorCode private constructor(val value: String) {
    val isConnectionFailure: Boolean get() = value.startsWith("NETWORK_")

    companion object {
        val DNS_OR_OFFLINE = SyncErrorCode("DNS_OR_OFFLINE")
        val TLS_HANDSHAKE = SyncErrorCode("TLS_HANDSHAKE")
        val CLEARTEXT_BLOCKED = SyncErrorCode("CLEARTEXT_BLOCKED")
        val COOKIE_MISSING = SyncErrorCode("COOKIE_MISSING")
        val MENU_RESOLVE_FAILED = SyncErrorCode("MENU_RESOLVE_FAILED")
        val SESSION_EXPIRED = SyncErrorCode("SESSION_EXPIRED")
        val PARSE_FAILED = SyncErrorCode("PARSE_FAILED")
        val NETWORK_IO = SyncErrorCode("NETWORK_IO")
        internal val NETWORK_TIMEOUT = SyncErrorCode("NETWORK_TIMEOUT")
        internal val NETWORK_EOF = SyncErrorCode("NETWORK_EOF")
        internal val NETWORK_RESET = SyncErrorCode("NETWORK_RESET")
        internal val NETWORK_PROTOCOL = SyncErrorCode("NETWORK_PROTOCOL")
        internal val NETWORK_TLS = SyncErrorCode("NETWORK_TLS")
        internal val NETWORK_DNS = SyncErrorCode("NETWORK_DNS")
        internal val HTTP_4XX = SyncErrorCode("HTTP_4XX")
        internal val HTTP_5XX = SyncErrorCode("HTTP_5XX")
        internal val GPA_RECALC_SKIPPED_NO_LETTER_CHANGE = SyncErrorCode("GPA_RECALC_SKIPPED_NO_LETTER_CHANGE")
        internal val GPA_RECALCULATED_ON_LETTER_DIFF = SyncErrorCode("GPA_RECALCULATED_ON_LETTER_DIFF")
        internal val OFFICIAL_AGNO_UPDATED = SyncErrorCode("OFFICIAL_AGNO_UPDATED")
        internal val OFFICIAL_AGNO_NOT_FOUND = SyncErrorCode("OFFICIAL_AGNO_NOT_FOUND")
        internal val OFFICIAL_AGNO_REQUEST_FAILED = SyncErrorCode("OFFICIAL_AGNO_REQUEST_FAILED")
        internal val OFFICIAL_DNO_UPDATED = SyncErrorCode("OFFICIAL_DNO_UPDATED")
        internal val OFFICIAL_DNO_NOT_FOUND = SyncErrorCode("OFFICIAL_DNO_NOT_FOUND")
        internal val OFFICIAL_DNO_REQUEST_FAILED = SyncErrorCode("OFFICIAL_DNO_REQUEST_FAILED")
        internal val LOGIN_REJECTED_OTHER = SyncErrorCode("LOGIN_REJECTED_OTHER")
        internal val DIRECT_LOGIN_TRIGGERED = SyncErrorCode("DIRECT_LOGIN_TRIGGERED")
        internal val DIRECT_LOGIN_CAPTCHA_READY = SyncErrorCode("DIRECT_LOGIN_CAPTCHA_READY")
        internal val EXAM_AVG_AUTO_SAVED = SyncErrorCode("EXAM_AVG_AUTO_SAVED")
        internal val EXAM_AVG_INLINE_PARSED = SyncErrorCode("EXAM_AVG_INLINE_PARSED")
        internal val EXAM_AVG_DETAIL_FETCHED = SyncErrorCode("EXAM_AVG_DETAIL_FETCHED")
        internal val EXAM_AVG_NO_TRIGGER = SyncErrorCode("EXAM_AVG_NO_TRIGGER")
        internal val EXAM_AVG_PARSE_MISS = SyncErrorCode("EXAM_AVG_PARSE_MISS")
        internal val EXAM_AVG_CACHE_MISS = SyncErrorCode("EXAM_AVG_CACHE_MISS")
        internal val GRADES_TRIGGER_SUMMARY = SyncErrorCode("GRADES_TRIGGER_SUMMARY")
        internal val ANNOUNCEMENTS_NOT_FOUND = SyncErrorCode("ANNOUNCEMENTS_NOT_FOUND")

        internal fun nativeLogin(reason: String): SyncErrorCode = SyncErrorCode("INTERACTIVE_$reason")

        fun http(status: Int): SyncErrorCode {
            require(status in 100..599)
            return SyncErrorCode("HTTP_STATUS_$status")
        }
    }
}
