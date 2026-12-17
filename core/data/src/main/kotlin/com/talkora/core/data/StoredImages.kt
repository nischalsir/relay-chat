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
    filesRoot: File = context.filesDir,
    /** Chat files are fetched through R2 links; without it (tests), straight from Supabase Storage. */
    private val r2: R2Files? = null,
) {
    private val home = FileHome(root, filesRoot)
    private val startedAt = System.currentTimeMillis()
    private val slotSubdir: String? = root.name.takeIf { root != context.cacheDir && it.isNotBlank() }
    private val shared = File(context.cacheDir, "shared").let { if (slotSubdir != null) File(it, slotSubdir) else it }
    private val once = File(root, "once")
    internal val captureDir = File(context.cacheDir, "capture").let { if (slotSubdir != null) File(it, slotSubdir) else it }
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _transfers = MutableStateFlow(emptyMap<String, TransferState>())

    private val _version = MutableStateFlow(0)

    /** Changes whenever a file arrives or goes. */
    val version: StateFlow<Int> = _version

    /** Downloads in progress, by path. */
    val transfers: StateFlow<Map<String, TransferState>> = _transfers

    fun kept(path: String): File? = home.kept(path)

    /** Bytes this phone keeps for [path]; 0 when it has none. Nothing is moved or fetched. */
    fun keptBytes(path: String): Long = home.fileFor(path).length()

    /** Copies that can be fetched or made again: profile photos and the copies made for sharing. */
    val cacheFolders: List<File> get() = listOf(home.cacheFolder, shared)

    /** The server no longer has it and this phone never got it. */
    fun gone(path: String): Boolean = home.gone(path)

    fun keep(path: String, source: File) {
        runCatching {
            home.workFolder(path)
            source.copyTo(home.fileFor(path), overwrite = true)
            _version.update { it + 1 }
        }
    }

    fun remove(path: String) {
        home.remove(path)
        sharedFolder(path).deleteRecursively()
        _version.update { it + 1 }
    }

    /** Copies under their own names, for other apps. */
    fun sharedFolder(path: String) = File(shared, UUID.nameUUIDFromBytes(path.toByteArray()).toString())

    /** Downloads once, however many ask. */
    suspend fun get(path: String, confirmReceipt: Boolean = true): File = withContext(Dispatchers.IO) {
        locks.getOrPut(path) { Mutex() }.withLock {
            kept(path) ?: download(path, confirmReceipt)
        }
    }

    private suspend fun download(path: String, confirmReceipt: Boolean): File {
        val folder = home.workFolder(path)
        val part = File.createTempFile("part", null, folder)
        _transfers.update { it + (path to TransferState.InProgress(0f)) }
        try {
            val chat = FileHome.isChat(path)
            val objectPath = path.substringAfter('/')
            val fetched = if (chat && r2 != null) {
                r2.download(objectPath, part) { done -> _transfers.update { it + (path to TransferState.InProgress(done)) } }
            } else R2Files.Fetched.LEGACY
            when (fetched) {
                R2Files.Fetched.DONE -> Unit
                R2Files.Fetched.GONE -> {
                    home.markGone(path)
                    _version.update { it + 1 }
                    throw MediaGone()
                }
                R2Files.Fetched.LEGACY -> fetchFromSupabase(path, part)
            }
            if (part.length() == 0L) throw IOException("empty")
            val file = home.fileFor(path)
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
            } else {
                // Never cache raw ciphertext as plaintext or confirm receipt when an encrypted file's key hasn't arrived yet.
                if (isEncryptedChatPath(path)) throw IOException("missing file key")
                if (!part.renameTo(file)) throw IOException("rename")
            }
            _version.update { it + 1 }
            // Kept for good: the server may let its copy go once every phone has said so.
            if (confirmReceipt && chat && r2 != null) r2.received(objectPath, keys?.local()?.deviceId)
            return file
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            _transfers.update { it - path }
        }
    }

    private fun isEncryptedChatPath(path: String): Boolean {
        if (!FileHome.isChat(path)) return false
        val leaf = path.substringAfterLast('/')
        return leaf == "f1" || leaf == "f2" || leaf == "p"
    }

    private suspend fun fetchFromSupabase(path: String, part: File) {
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
    }

    /** Copies a view-once file out of the cache without deleting the source yet; call [finishOnce] after server ack. */
    suspend fun takeOnce(path: String, extension: String): File = withContext(Dispatchers.IO) {
        val target = File(once.apply { mkdirs() }, UUID.randomUUID().toString() + extension)
        get(path, confirmReceipt = false).copyTo(target)
    }

    /** Deletes local copy and confirms receipt once view-once open succeeded on the server. */
    suspend fun finishOnce(path: String) = withContext(Dispatchers.IO) {
        remove(path)
        if (FileHome.isChat(path) && r2 != null) {
            try {
                r2.received(path.substringAfter('/'), keys?.local()?.deviceId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** Left behind if the app was closed while one was being looked at. */
    fun forgetOnce() {
        once.deleteRecursively()
    }

    /** See [FileHome.settle]. */
    suspend fun settle(descriptions: suspend () -> List<String>) = withContext(Dispatchers.IO) {
        runCatching { home.settle(descriptions(), startedAt) }.onFailure { android.util.Log.w("StoredFiles", "settle", it) }
        _version.update { it + 1 }
    }

    /** Part of signing out. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        (home.folders + listOf(shared, captureDir, once)).forEach { it.deleteRecursively() }
        locks.clear()
        _transfers.value = emptyMap()
        _version.update { it + 1 }
    }

}

/** Lets Coil show a [MediaRef]. */
internal class StoredImages(private val context: Context, private val files: StoredFiles) {
    fun loader(): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(Keyer<MediaRef> { ref, _ -> ref.path })
            add(Fetcher.Factory<MediaRef> { ref, _, _ -> StoredFetcher(ref) })
            // GIFs, stickers and memes come straight from KLIPY's addresses, honoring the user's proxy.
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = {
                okhttp3.OkHttpClient.Builder().followProxy().build()
            }))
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
