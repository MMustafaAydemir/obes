package com.obes.app.data.update

import android.content.Context
import com.obes.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.toByteString

private const val RELEASE_REPOSITORY = "MMustafaAydemir/obes"
internal val latestReleaseUrl = "https://api.github.com/repos/$RELEASE_REPOSITORY/releases/latest".toHttpUrl()
private const val MAX_METADATA_BYTES = 1024L * 1024
private const val MAX_APK_BYTES = 100L * 1024 * 1024
private val assetHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
private val stableVersion = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")
private val sha256 = Regex("sha256:([0-9a-fA-F]{64})")
private val json = Json { ignoreUnknownKeys = true }

internal data class AppUpdate(val version: String, val url: HttpUrl, val size: Long, val sha256Hex: String)

internal enum class AppUpdateError {
    RELEASE_UNAVAILABLE, INVALID_RELEASE, DOWNLOAD_FAILED, INVALID_APK, INCOMPATIBLE_SIGNATURE,
}

internal class AppUpdateException(val reason: AppUpdateError) : IOException()

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
private data class GitHubAsset(
    val name: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)

internal fun parseAppUpdate(metadata: String, installedVersion: String): AppUpdate? {
    val release = json.decodeFromString<GitHubRelease>(metadata)
    if (release.draft || release.prerelease) throw AppUpdateException(AppUpdateError.INVALID_RELEASE)
    val remote = release.tag.versionParts() ?: throw AppUpdateException(AppUpdateError.INVALID_RELEASE)
    val installed = installedVersion.versionParts() ?: throw AppUpdateException(AppUpdateError.INVALID_RELEASE)
    val difference = remote.indices.firstOrNull { remote[it] != installed[it] } ?: return null
    if (remote[difference] < installed[difference]) return null

    val version = remote.joinToString(".")
    val filename = "obes-v$version-release.apk"
    val asset = release.assets.singleOrNull { it.name == filename && it.state == "uploaded" }
        ?: throw AppUpdateException(AppUpdateError.INVALID_RELEASE)
    val url = "https://github.com/$RELEASE_REPOSITORY/releases/download/${release.tag}/$filename".toHttpUrl()
    val digest = sha256.matchEntire(asset.digest.orEmpty())?.groupValues?.get(1)?.lowercase()
    if (asset.downloadUrl != url.toString() || asset.size !in 1..MAX_APK_BYTES || digest == null) {
        throw AppUpdateException(AppUpdateError.INVALID_RELEASE)
    }
    return AppUpdate(version, url, asset.size, digest)
}

private fun String.versionParts(): List<Int>? = stableVersion.matchEntire(this)?.groupValues?.drop(1)?.map {
    it.toIntOrNull() ?: return null
}

@Singleton
internal class GitHubAppUpdates @Inject constructor(@ApplicationContext private val context: Context) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(2, TimeUnit.MINUTES)
        .build()

    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(latestReleaseUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "OBES/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null || body.source().request(MAX_METADATA_BYTES + 1)) {
                throw AppUpdateException(AppUpdateError.RELEASE_UNAVAILABLE)
            }
            parseAppUpdate(body.string(), BuildConfig.VERSION_NAME)
        }
    }

    suspend fun download(update: AppUpdate): File = withContext(Dispatchers.IO) {
        val directory = context.cacheDir.resolve("updates")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
        // Completed downloads are temporary. Keep the most recent APK available to Android's installer.
        directory.listFiles()?.forEach { file ->
            if (file.lastModified() < System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)) file.delete()
        }
        val apk = File.createTempFile("obes-", ".apk", directory)
        var verified = false
        try {
            openAsset(update.url).use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) throw AppUpdateException(AppUpdateError.DOWNLOAD_FAILED)
                body.byteStream().use { input ->
                    apk.outputStream().use { output -> copyVerifiedAsset(update, input, output) }
                }
            }
            verifyUpdateApk(context, apk, update.version)
            verified = true
            apk
        } finally {
            if (!verified) apk.delete()
        }
    }

    private fun openAsset(start: HttpUrl): Response {
        var url = start
        repeat(4) {
            if (!url.isHttps || url.port != 443 || url.host !in assetHosts ||
                url.username.isNotEmpty() || url.password.isNotEmpty()
            ) throw AppUpdateException(AppUpdateError.DOWNLOAD_FAILED)
            val response = client.newCall(Request.Builder().url(url).build()).execute()
            if (!response.isRedirect) return response
            url = response.use { it.header("Location")?.let(url::resolve) }
                ?: throw AppUpdateException(AppUpdateError.DOWNLOAD_FAILED)
        }
        throw AppUpdateException(AppUpdateError.DOWNLOAD_FAILED)
    }
}

internal suspend fun copyVerifiedAsset(update: AppUpdate, input: InputStream, output: OutputStream) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var bytes = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count == -1) break
        bytes += count
        if (bytes > update.size) throw AppUpdateException(AppUpdateError.INVALID_APK)
        digest.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
    if (bytes != update.size || digest.digest().toByteString().hex() != update.sha256Hex) {
        throw AppUpdateException(AppUpdateError.INVALID_APK)
    }
}
