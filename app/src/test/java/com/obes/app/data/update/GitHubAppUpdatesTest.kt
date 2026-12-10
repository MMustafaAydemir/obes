package com.obes.app.data.update

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class GitHubAppUpdatesTest {
    @Test
    fun `a stable newer release with a verified asset is offered`() {
        val update = requireNotNull(parseAppUpdate(release("v2.10.0"), "2.9.9"))
        assertEquals("2.10.0", update.version)
        assertEquals(1024L, update.size)
        assertEquals("a".repeat(64), update.sha256Hex)
    }

    @Test
    fun `same and older releases do not offer an update`() {
        assertNull(parseAppUpdate(release("v2.9.0"), "2.9.0"))
        assertNull(parseAppUpdate(release("v2.9.1"), "2.10.0"))
    }

    @Test
    fun `rejects prereleases and assets without a trusted URL and SHA-256`() {
        val release = release("v2.10.0")
        val invalid = listOf(
            release.replace("\"prerelease\": false", "\"prerelease\": true"),
            release.replace("github.com/MMustafaAydemir/obes", "github.com/other/obes"),
            release.replace("github.com/", "elsewhere.example/"),
            release.replace("sha256:", "sha512:"),
            release.replace("\"size\": 1024", "\"size\": 0"),
            release.replace("obes-v2.10.0-release.apk", "obes-test.apk"),
        )
        for (candidate in invalid) {
            val failure = assertThrows(AppUpdateException::class.java) { parseAppUpdate(candidate, "2.9.0") }
            assertEquals(AppUpdateError.INVALID_RELEASE, failure.reason)
        }
    }

    @Test
    fun `download requires the advertised length and SHA-256`() = runTest {
        val bytes = "abc".encodeToByteArray()
        val update = requireNotNull(parseAppUpdate(release("v2.10.0"), "2.9.0")).copy(
            size = bytes.size.toLong(),
            sha256Hex = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        )
        val output = ByteArrayOutputStream()
        copyVerifiedAsset(update, bytes.inputStream(), output)
        assertArrayEquals(bytes, output.toByteArray())

        for (invalid in listOf("abd", "ab", "abcd")) {
            val failure = runCatching {
                copyVerifiedAsset(update, invalid.byteInputStream(), ByteArrayOutputStream())
            }.exceptionOrNull() as? AppUpdateException
            assertEquals(AppUpdateError.INVALID_APK, failure?.reason)
        }
    }

    private fun release(tag: String) = """
        {
          "tag_name": "$tag",
          "draft": false,
          "prerelease": false,
          "assets": [{
            "name": "obes-$tag-release.apk",
            "state": "uploaded",
            "size": 1024,
            "digest": "sha256:${"a".repeat(64)}",
            "browser_download_url": "https://github.com/MMustafaAydemir/obes/releases/download/$tag/obes-$tag-release.apk"
          }]
        }
    """.trimIndent()
}
