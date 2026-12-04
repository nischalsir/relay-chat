package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.talkora.core.contracts.LinkPreview
import com.talkora.core.contracts.LinkPreviews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Reads a page's own description of itself (Open Graph), and a small copy of its picture. Only the sender's phone looks. */
internal class DeviceLinkPreviews(
    private val context: Context,
    private val previewDir: File = File(context.cacheDir, "previews"),
) : LinkPreviews {
    override suspend fun fetch(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        runCatching {
            if (!url.startsWith("https://")) return@runCatching null
            val page = open(url, PAGE_BYTES, "text/html") ?: return@runCatching null
            val html = page.first.toString(Charsets.UTF_8)
            fun meta(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
                Regex("<meta[^>]+(?:property|name)=[\"']" + Regex.escape(key) + "[\"'][^>]*>", RegexOption.IGNORE_CASE).find(html)?.value
                    ?.let { Regex("content=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
                    ?.let(::decode)?.trim()?.takeIf { it.isNotEmpty() }
            }
            val title = meta("og:title", "twitter:title")
                ?: Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let(::decode)?.trim()?.takeIf { it.isNotEmpty() }
            val description = meta("og:description", "twitter:description", "description")
            val site = meta("og:site_name") ?: runCatching { URL(page.second).host.removePrefix("www.") }.getOrNull()
            if (title == null && description == null) return@runCatching null
            val image = meta("og:image", "twitter:image")?.let { runCatching { URL(URL(page.second), it).toString() }.getOrNull() }
                ?.takeIf { it.startsWith("https://") }?.let(::picture)
            LinkPreview(url, title?.take(200), description?.take(300), site?.take(100), localImage = image)
        }.getOrNull()
    }

    /** Body and the address it finally came from. */
    private fun open(address: String, limit: Int, accept: String): Pair<ByteArray, String>? {
        var target = address
        repeat(4) {
            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) RelayLinkPreview/1.0")
                setRequestProperty("Accept", accept)
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    target = connection.getHeaderField("Location")?.let { URL(URL(target), it).toString() } ?: return null
                    if (!target.startsWith("https://")) return null
                    return@repeat
                }
                if (code != 200) return null
                return connection.inputStream.use { it.readUpTo(limit) } to target
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun picture(address: String): Uri? {
        val bytes = open(address, IMAGE_BYTES, "image/*")?.first ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SIDE && bounds.outHeight / (sample * 2) >= SIDE) sample *= 2
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = SIDE.toFloat() / maxOf(full.width, full.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true) else full
        if (small !== full) full.recycle()
        return try {
            val dir = previewDir.apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24L * 60 * 60 * 1000 }?.forEach { it.delete() }
            val file = File(dir, UUID.randomUUID().toString() + ".jpg")
            file.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            Uri.fromFile(file)
        } finally {
            small.recycle()
        }
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun decode(text: String) = text.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

    private companion object {
        const val PAGE_BYTES = 512 * 1024
        const val IMAGE_BYTES = 3 * 1024 * 1024
        const val SIDE = 480
    }
}
