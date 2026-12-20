package com.obes.app.data.proliz

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.models.PageMatchBounds
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import java.io.File
import java.io.IOException

private const val PDF_EXTENSION = 13
private val transcriptMarkers = listOf(transcriptPeriodTitle, transcriptFields, transcriptGpaValue)

internal fun supportsTranscriptText(): Boolean =
    Build.VERSION.SDK_INT >= 35 ||
        (Build.VERSION.SDK_INT >= 31 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= PDF_EXTENSION)

internal fun transcriptText(context: Context, bytes: ByteArray, patterns: List<Regex> = transcriptMarkers): List<List<TranscriptText>> {
    if (!supportsTranscriptText()) return emptyList()
    val temp = File.createTempFile("obes-transcript-", ".pdf", context.cacheDir)
    try {
        temp.writeBytes(bytes)
        val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
        temp.delete()
        return try {
            if (Build.VERSION.SDK_INT >= 35) readTranscript(descriptor, patterns) else readBackportedTranscript(descriptor, patterns)
        } catch (failure: SecurityException) {
            throw IOException("Unreadable OBS transcript.", failure)
        }
    } finally {
        temp.delete()
    }
}

@RequiresApi(35)
private fun readTranscript(descriptor: ParcelFileDescriptor, patterns: List<Regex>): List<List<TranscriptText>> =
    openRenderer(descriptor, ::PdfRenderer).use { doc ->
        transcriptPages(doc.pageCount) { index ->
            doc.openPage(index).use { page -> locateTranscriptText(page.textContents.map { it.text }, page::searchText, patterns) }
        }
    }

@RequiresExtension(extension = Build.VERSION_CODES.S, version = PDF_EXTENSION)
private fun readBackportedTranscript(descriptor: ParcelFileDescriptor, patterns: List<Regex>): List<List<TranscriptText>> =
    openRenderer(descriptor, ::PdfRendererPreV).use { doc ->
        transcriptPages(doc.pageCount) { index ->
            doc.openPage(index).use { page -> locateTranscriptText(page.textContents.map { it.text }, page::searchText, patterns) }
        }
    }

private inline fun <T> openRenderer(descriptor: ParcelFileDescriptor, open: (ParcelFileDescriptor) -> T): T =
    try {
        open(descriptor)
    } catch (failure: Exception) {
        descriptor.close()
        throw failure
    }

private inline fun transcriptPages(count: Int, readPage: (Int) -> List<TranscriptText>): List<List<TranscriptText>> {
    if (count > 32) throw IOException("Unexpected OBS transcript length.")
    return List(count, readPage)
}

@RequiresExtension(extension = Build.VERSION_CODES.S, version = PDF_EXTENSION)
private fun locateTranscriptText(
    textBlocks: List<String>,
    search: (String) -> List<PageMatchBounds>,
    patterns: List<Regex>,
): List<TranscriptText> {
    val markers = textBlocks.flatMap { block ->
        patterns.flatMap { pattern -> pattern.findAll(block).map { it.value }.toList() }
    }.distinct()
    // Text extraction can leave block bounds empty. Search returns the coordinates of each match.
    return markers.flatMap { text ->
        search(text).mapNotNull { match ->
            val bounds = match.bounds.singleOrNull() ?: return@mapNotNull null
            TranscriptText(text, bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
    }
}
