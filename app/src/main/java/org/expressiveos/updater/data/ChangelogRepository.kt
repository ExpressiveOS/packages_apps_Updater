/*
 * SPDX-FileCopyrightText: 2026 PixelOS
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.updater.data

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.expressiveos.updater.R
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils

sealed interface ChangelogState {
    data object Idle : ChangelogState

    data object Loading : ChangelogState

    data class Loaded(val markdown: String) : ChangelogState

    data object Error : ChangelogState
}

/** Fetches the plain text changelog the OTA server publishes for the device. */
class ChangelogRepository(private val context: Context) {
    private val client =
        OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).followRedirects(false).build()

    @Volatile private var cachedKey: String? = null

    @Volatile private var cachedMarkdown: String? = null

    suspend fun fetchChangelog(update: Update): String =
        withContext(Dispatchers.IO) {
            val device = DeviceInfoUtils.device
            require(device.isNotBlank()) { "Missing device name" }

            val key = "$device/${update.downloadId}/${update.timestamp}"
            if (cachedKey == key) {
                cachedMarkdown?.let {
                    return@withContext it
                }
            }

            val bundled = readBundledChangelog(update)
            val url = context.getString(R.string.menu_changelog_url, device)
            val raw = bundled ?: try {
                fetch(url)
            } catch (e: Exception) {
                readLocalChangelog() ?: throw e
            }
            val lines = raw.trimEnd().lines()
            val markdown =
                toMarkdown(
                    lines = lines.take(MAX_LINES),
                    truncated = lines.size > MAX_LINES,
                    url = url,
                )
            cachedKey = key
            cachedMarkdown = markdown
            markdown
        }

    private fun fetch(url: String): String {
        require(url.startsWith("https://")) { "Changelog URL must use HTTPS" }

        return client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Unexpected changelog HTTP status: ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty changelog response")
            val contentLength = body.contentLength()
            if (contentLength > MAX_RESPONSE_BYTES) {
                throw IOException("Changelog response is too large: $contentLength bytes")
            }
            // readByteArray(n) needs exactly n bytes and throws EOFException on anything
            // shorter, so buffer up to the cap without requiring it.
            val source = body.source()
            if (source.request(MAX_RESPONSE_BYTES + 1)) {
                throw IOException("Changelog response exceeds $MAX_RESPONSE_BYTES bytes")
            }
            source.buffer.readByteArray().decodeToString()
        }
    }

    // The changelog is plain text, so keep its line breaks and don't let Markdown reinterpret it.
    private fun toMarkdown(lines: List<String>, truncated: Boolean, url: String): String =
        buildString {
                lines.forEach { append(it.trimEnd().escapeMarkdown()).append("  \n") }

                if (truncated) {
                    append("\n[")
                        .append(context.getString(R.string.changelog_view_all))
                        .append("](")
                        .append(url)
                        .append(")\n")
                }
            }
            .trim()

    private fun String.escapeMarkdown() = buildString {
        this@escapeMarkdown.forEach {
            if (it in MARKDOWN_SPECIAL_CHARS) {
                append('\\')
            }
            append(it)
        }
    }

    private fun readLocalChangelog(): String? {
        val paths = listOf(
            "/system/etc/Changelog.txt",
            "/product/etc/Changelog.txt",
            "/system_ext/etc/Changelog.txt"
        )
        for (path in paths) {
            val file = java.io.File(path)
            if (file.isFile && file.length() > 0) {
                try {
                    return file.readText(Charsets.UTF_8)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to read local changelog from $path", e)
                }
            }
        }
        return null
    }

    private fun readBundledChangelog(update: Update): String? {
        val file = update.file ?: return null
        if (!file.isFile || file.length() == 0L) {
            return null
        }
        return try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("changelog.txt")
                    ?: zip.getEntry("META-INF/com/android/changelog.txt")
                    ?: zip.getEntry("Changelog.txt")
                entry?.let {
                    zip.getInputStream(it).bufferedReader(Charsets.UTF_8).use { reader ->
                        val text = reader.readText()
                        if (text.isNotBlank()) text else null
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read bundled changelog from ${file.name}", e)
            null
        }
    }

    private companion object {
        const val TAG = "ChangelogRepository"
        const val MAX_LINES = 200
        const val MAX_RESPONSE_BYTES = 256L * 1024L

        const val MARKDOWN_SPECIAL_CHARS = "\\`*_{}[]()<>#+-.!|~="
    }
}
