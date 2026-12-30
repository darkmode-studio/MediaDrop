package com.darkmodestudio.mediadrop

import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale

object DownloadPolicy {
    const val HD = "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]"

    fun instagram(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http")) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        return listOf("instagram.com", "instagr.am").any { host == it || host.endsWith(".$it") }
    }

    fun reelVideo(url: String, mode: String): Boolean =
        mode in setOf("best_mp4", "hd_720") && instagram(url) &&
            Regex("/reels?/[A-Za-z0-9_-]+/?").matches(URI(url).path.orEmpty())

    // Reserve the destination atomically, including on legacy public storage.
    fun copyUnique(source: File, dir: File, name: String): File {
        if (!source.isFile || source.length() == 0L) throw IOException("Empty media file")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create media folder")
        val clean = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").takeLast(190)
        val stem = clean.substringBeforeLast('.').trim('.',' ').ifEmpty { "media" }
        val suffix = if ('.' in clean) "." + clean.substringAfterLast('.') else ""
        for (i in 0..9999) {
            val file = File(dir, stem + (if (i == 0) "" else " ($i)") + suffix)
            if (!file.createNewFile()) continue
            try {
                file.outputStream().use { out ->
                    source.inputStream().use { input ->
                        if (input.copyTo(out) != source.length()) throw IOException("Incomplete media copy")
                    }
                }
                return file
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
        throw IOException("Too many files with the same name")
    }
}
