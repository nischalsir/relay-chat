package com.talkora.core.data

import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.crossfade
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.TransferState
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.storage.storage
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Stored files on the device, fetched with the signed-in user's own access. A path is never reused for
 * different content, so a kept file never goes stale.
 */
internal class StoredFiles(
    context: Context,
    private val client: SupabaseClient,
    root: File = context.cacheDir,
    /** Keys of end-to-end encrypted files: those are decrypted before anything can use them. */
    private val keys: com.talkora.core.data.e2e.E2eDao? = null,
) {
    private val folder = File(root, "stored")
    private val shared = File(root, "shared")
    private val once = File(root, "once")
    private val captures = File(root, "capture")
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _transfers = MutableStateFlow(emptyMap<String, TransferState>())

    private val _version = MutableStateFlow(0)

    /** Changes whenever a file arrives or goes. */
    val version: StateFlow<Int> = _version

    /** Downloads in progress, by path. */
    val transfers: StateFlow<Map<String, TransferState>> = _transfers

    fun kept(path: String): File? = fileFor(path).takeIf { it.exists() }

    fun keep(path: String, source: File) {
        runCatching {
            folder.mkdirs()
            source.copyTo(fileFor(path), overwrite = true)
            _version.update { it + 1 }
        }
    }

    fun remove(path: String) {
        fileFor(path).delete()
        sharedFolder(path).deleteRecursively()
        _version.update { it + 1 }
    }

    /** Copies under their own names, for other apps. */
    fun sharedFolder(path: String) = File(shared, UUID.nameUUIDFromBytes(path.toByteArray()).toString())

    /** Downloads once, however many ask. */
    suspend fun get(path: String): File = withContext(Dispatchers.IO) {
        locks.getOrPut(path) { Mutex() }.withLock {
            kept(path) ?: download(path)
        }
    }

    private suspend fun download(path: String): File {
        folder.mkdirs()
        val part = File.createTempFile("part", null, folder)
        _transfers.update { it + (path to TransferState.InProgress(0f)) }
        try {
            client.awaitSession()
            coroutineScope {
                val channel = ByteChannel()
                val bytes = async {
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = channel.readAvailable(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            total += count
                        }
                        total
                    }
                }
                client.storage.from(path.substringBefore('/')).downloadAuthenticated(path.substringAfter('/'), channel)
                channel.flushAndClose()
                if (bytes.await() == 0L) throw IOException("empty")
            }
            val file = fileFor(path)
            val key = keys?.fileKey(path)
            if (key != null) {
                // Checked and decrypted; the encrypted copy is not kept.
                val plain = File.createTempFile("open", null, folder)
                try {
                    com.talkora.core.data.e2e.FileCrypt.decrypt(part, plain, com.talkora.core.data.e2e.FileKey(key.key, key.digest))
                    if (!plain.renameTo(file)) throw IOException("rename")
                } finally {
                    plain.delete()
                    part.delete()
                }
            } else if (!part.renameTo(file)) throw IOException("rename")
            _version.update { it + 1 }
            return file
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            _transfers.update { it - path }
        }
    }

    /** Takes a file out of the cache; nothing of it stays there. */
    suspend fun takeOnce(path: String, extension: String): File = withContext(Dispatchers.IO) {
        val target = File(once.apply { mkdirs() }, UUID.randomUUID().toString() + extension)
        try {
            get(path).copyTo(target)
        } finally {
            remove(path)
        }
    }

    /** Left behind if the app was closed while one was being looked at. */
    fun forgetOnce() {
        once.deleteRecursively()
    }

    /** Part of signing out. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        listOf(folder, shared, captures, once).forEach { it.deleteRecursively() }
        _transfers.value = emptyMap()
        _version.update { it + 1 }
    }

    private fun fileFor(path: String): File = File(
        folder,
        MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) },
    )
}

/** Lets Coil show a [MediaRef]. */
internal class StoredImages(private val context: Context, private val files: StoredFiles) {
    fun loader(): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(Keyer<MediaRef> { ref, _ -> ref.path })
            add(Fetcher.Factory<MediaRef> { ref, _, _ -> StoredFetcher(ref) })
            // GIFs, stickers and memes come straight from KLIPY's addresses.
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory())
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil3.gif.AnimatedImageDecoder.Factory()) else add(coil3.gif.GifDecoder.Factory())
        }
        // Only for those; a chat's own files are kept by StoredFiles. Scrolling back does not download them again.
        .diskCache {
            coil3.disk.DiskCache.Builder()
                .directory(context.cacheDir.resolve("gifs").toOkioPath())
                .maxSizeBytes(48L * 1024 * 1024)
                .build()
        }
        .crossfade(true)
        .build()

    private inner class StoredFetcher(private val ref: MediaRef) : Fetcher {
        override suspend fun fetch(): FetchResult {
            val kept = files.kept(ref.path) != null
            return SourceFetchResult(
                source = ImageSource(files.get(ref.path).toOkioPath(), FileSystem.SYSTEM),
                mimeType = null,
                dataSource = if (kept) DataSource.DISK else DataSource.NETWORK,
            )
        }
    }
}
