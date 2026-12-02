package com.talkora.core.data

import java.io.File
import java.security.MessageDigest

/**
 * Where stored files live on the phone. Chat files are kept in the app's files folder, which Android never clears:
 * once a friend's phone has them, the server deletes its copy. Everything else (profile photos) stays in the cache.
 */
internal class FileHome(cacheRoot: File, filesRoot: File) {
    private val cache = File(cacheRoot, "stored")
    private val media = File(filesRoot, "media")

    val folders: List<File> get() = listOf(cache, media)

    fun fileFor(path: String): File = File(if (isChat(path)) media else cache, nameOf(path))

    /** The file if the phone has it. Chat files left in the cache by an older version are moved first. */
    fun kept(path: String): File? {
        val file = fileFor(path)
        if (file.exists()) return file
        if (!isChat(path)) return null
        val old = File(cache, nameOf(path)).takeIf { it.exists() } ?: return null
        file.parentFile?.mkdirs()
        if (!old.renameTo(file)) {
            old.copyTo(file, overwrite = true)
            old.delete()
        }
        return file
    }

    /** A folder for partial downloads next to where [path] will be kept, so the final rename stays on one disk. */
    fun workFolder(path: String): File = fileFor(path).parentFile!!.apply { mkdirs() }

    fun markGone(path: String) {
        media.mkdirs()
        File(media, nameOf(path) + GONE).createNewFile()
    }

    fun gone(path: String): Boolean = File(media, nameOf(path) + GONE).exists()

    fun remove(path: String) {
        fileFor(path).delete()
        File(cache, nameOf(path)).delete()
    }

    companion object {
        private const val GONE = ".gone"

        fun isChat(path: String) = path.startsWith(MediaOutbox.BUCKET + "/")

        private fun nameOf(path: String) =
            MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
