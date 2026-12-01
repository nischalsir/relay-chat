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
internal class StoredFiles(context: Context, private val client: SupabaseClient) {
    private val folder = File(context.cacheDir, "stored")
    private val shared = File(context.cacheDir, "shared")
    private val captures = File(context.cacheDir, "capture")
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _transfers = MutableStateFlow(emptyMap<String, TransferState>())

    /** Downloads in progress or failed, by path. */
    val transfers: StateFlow<Map<String, TransferState>> = _transfers

    fun kept(path: String): File? = fileFor(path).takeIf { it.exists() }

    fun keep(path: String, source: File) {
        runCatching {
            folder.mkdirs()
            source.copyTo(fileFor(path), overwrite = true)
        }
    }

    fun remove(path: String) {
        fileFor(path).delete()
        sharedFolder(path).deleteRecursively()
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
        try {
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
            if (!part.renameTo(file)) throw IOException("rename")
            _transfers.update { it - path }
            return file
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** Part of signing out. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        listOf(folder, shared, captures).forEach { it.deleteRecursively() }
        _transfers.value = emptyMap()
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
        }
        .diskCache(null)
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
