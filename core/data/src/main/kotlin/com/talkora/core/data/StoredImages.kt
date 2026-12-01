package com.talkora.core.data

import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.request.crossfade
import com.talkora.core.contracts.MediaRef
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.security.MessageDigest

/**
 * Loads stored files with the signed-in user's own access, and keeps them on the device. A path is never
 * reused for different content, so a kept file never goes stale.
 */
internal class StoredImages(private val context: Context, private val client: SupabaseClient) {
    private val folder = File(context.cacheDir, "stored")

    fun loader(): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(Keyer<MediaRef> { ref, _ -> ref.path })
            add(Fetcher.Factory<MediaRef> { ref, options, _ -> StoredFetcher(ref, options) })
        }
        .diskCache(null)
        .crossfade(true)
        .build()

    /** Part of signing out. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        folder.deleteRecursively()
        Unit
    }

    private inner class StoredFetcher(private val ref: MediaRef, private val options: Options) : Fetcher {
        override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
            val file = File(folder, name(ref.path))
            val kept = file.exists()
            if (!kept) {
                val bytes = client.storage.from(ref.path.substringBefore('/'))
                    .downloadAuthenticated(ref.path.substringAfter('/'))
                folder.mkdirs()
                val part = File.createTempFile("part", null, folder)
                part.writeBytes(bytes)
                part.renameTo(file)
            }
            SourceFetchResult(
                source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
                mimeType = null,
                dataSource = if (kept) DataSource.DISK else DataSource.NETWORK,
            )
        }
    }

    private fun name(path: String): String =
        MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
}
