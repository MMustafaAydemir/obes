package com.obes.app.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

internal fun verifyUpdateApk(context: Context, file: File, advertisedVersion: String) {
    val manager = context.packageManager
    val flags = signatureFlags()
    val archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
        ?: throw AppUpdateException(AppUpdateError.INVALID_APK)
    val installed = manager.getPackageInfo(context.packageName, flags)
    if (archive.packageName != context.packageName || archive.versionName != advertisedVersion ||
        PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)
    ) throw AppUpdateException(AppUpdateError.INVALID_APK)

    val installedSigners = installed.signers()
    if (installedSigners.isEmpty() || archive.signers() != installedSigners) {
        throw AppUpdateException(AppUpdateError.INCOMPATIBLE_SIGNATURE)
    }
}

@Suppress("DEPRECATION")
private fun signatureFlags() =
    if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
private fun PackageInfo.signers(): Set<Signature> =
    (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures).orEmpty().toSet()
