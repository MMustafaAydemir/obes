package com.obes.app.domain.profile

import com.obes.app.domain.academic.GradingPolicy
import java.net.URI
import kotlinx.serialization.Serializable

interface UniversityProfiles {
    suspend fun load(): List<UniversityProfile>
}

@Serializable
data class UniversityProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val login: ObsPage,
    val pages: Map<String, ObsPage> = emptyMap(),
    val grading: GradingPolicy = GradingPolicy(),
    val loginSuccessPath: String? = null,
    val sessionRefererPath: String? = null,
    val requiredSessionCookies: Set<String> = emptySet(),
    val diagnosticPaths: Set<String> = emptySet(),
    val nativeLogin: NativeLoginForm? = null,
) {
    init {
        val base = URI.create(baseUrl)
        require(
            base.scheme.equals("https", ignoreCase = true) && base.host != null &&
                base.rawUserInfo == null && base.rawPath in setOf("", "/") &&
                base.rawQuery == null && base.rawFragment == null,
        ) { "The OBS base URL must be an HTTPS origin." }
        require(id.isNotBlank() && name.isNotBlank())
        require(login.path != null) { "The login page requires a direct path." }
        loginSuccessPath?.let(::rootRelativePath)
        sessionRefererPath?.let(::rootRelativePath)
        diagnosticPaths.forEach(::rootRelativePath)
        nativeLogin?.let { form ->
            rootRelativePath(form.challengeImagePath)
            form.redirectPaths.forEach(::rootRelativePath)
        }
    }

    val loginUrl: String
        get() = resolvePath(checkNotNull(login.path))

    fun pageUrl(key: String): String? = pages[key]?.path?.let(::resolvePath)

    fun resolvePath(path: String): String =
        URI.create(baseUrl).resolve(rootRelativePath(path)).toASCIIString()
}

@Serializable
data class NativeLoginForm(
    val formSelector: String,
    val hiddenFieldsSelector: String,
    val requiredHiddenFields: Set<String>,
    val usernameField: String,
    val passwordField: String,
    val challengeField: String,
    val challengeImageSelector: String,
    val challengeImagePath: String,
    val submitSelector: String,
    val eventTarget: String,
    val invalidCredentialsSelector: String,
    val invalidChallengeSelector: String,
    val passwordCopyField: String? = null,
    val additionalInputFields: Set<String> = emptySet(),
    val rejectionSelector: String? = null,
    val redirectPaths: Set<String> = emptySet(),
)

@Serializable
data class ObsPage(
    val path: String? = null,
    val selectors: Map<String, String> = emptyMap(),
    val menu: ObsMenuRoute? = null,
    val examStatistics: ObsExamStatistics? = null,
) {
    init {
        require(path != null || menu != null) { "Provide a direct path or a menu route." }
        path?.let(::rootRelativePath)
    }
}

@Serializable
data class ObsExamStatistics(
    val averageLabels: List<String>,
    val examIdAttribute: String? = null,
    val weightAttribute: String? = null,
    val inlineAverageSelector: String? = null,
    val inlineAverageAttributes: List<String> = emptyList(),
    val averageHeaderSelector: String? = null,
    val detailTriggerSelector: String? = null,
    val detailTriggerAttributes: List<String> = emptyList(),
    val coursePostBackSelector: String? = null,
    val coursePostBackTargetPattern: String? = null,
    val detailContainerSelector: String? = null,
    val detailExamSelector: String? = null,
    val detailExamLabelSelector: String? = null,
    val detailAverageSelector: String? = null,
    val detailSummaryTableSelector: String? = null,
    val detailSummaryExamHeaderSelector: String? = null,
    val detailSummaryAverageHeaderSelector: String? = null,
    val detailKeyValueAverageSelector: String? = null,
    val detailSectionTypes: Map<String, String> = emptyMap(),
    val detailParticipantTableSelector: String? = null,
    val detailParticipantScoreHeaderSelector: String? = null,
    val detailFrequencyHeaderSelector: String? = null,
    val detailIframeSelector: String? = null,
    val popupPaths: Set<String> = emptySet(),
) {
    init {
        popupPaths.forEach(::rootRelativePath)
        coursePostBackTargetPattern?.let(::Regex)
        detailSectionTypes.values.forEach(::Regex)
    }
}

@Serializable
data class ObsMenuRoute(
    val shellPath: String,
    val linkSelector: String,
    val linkAttribute: String = "href",
    val iframeSelector: String? = null,
    val linkAttributes: List<String> = emptyList(),
    val formSelectors: Map<String, String> = emptyMap(),
) {
    init {
        rootRelativePath(shellPath)
        require(linkSelector.isNotBlank() && linkAttribute.isNotBlank())
    }
}

private fun rootRelativePath(path: String): URI {
    val uri = URI.create(path)
    require(
        path.startsWith('/') && !path.startsWith("//") &&
            !uri.isAbsolute && uri.rawAuthority == null && uri.rawFragment == null,
    ) { "An OBS page must use a root-relative path." }
    return uri
}
