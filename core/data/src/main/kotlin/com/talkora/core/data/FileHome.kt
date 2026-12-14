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

    /** Files that are fetched again when needed: profile photos and the like. Chat files are never left here. */
    val cacheFolder: File get() = cache

    fun fileFor(path: String): File = File(if (isChat(path)) media else cache, nameOf(path))

    /** The file if the phone has it. Chat files left in the cache by an older version are moved first. */
    fun kept(path: String): File? {
        val file = fileFor(path)
        if (file.exists()) return file
        if (!isChat(path)) return null
        val old = File(cache, nameOf(path)).takeIf { it.exists() } ?: return null
        file.parentFile?.mkdirs()
        if (!old.renameTo(file)) {
            // Across disks: copied whole first, so a half copy is never taken for the file.
            val part = File.createTempFile("part", null, file.parentFile)
            try {
                old.copyTo(part, overwrite = true)
                if (!part.renameTo(file)) return null
            } finally {
                part.delete()
            }
            old.delete()
        }
        return file
    }

    /**
     * Run at start. Chat files an older version left in the cache are all moved now, not when first looked at: the
     * cache may be cleared before then, and the server copy may be gone by that time. [descriptions] are the media and
     * link preview JSON of the messages on this phone; any chat file path in them counts. Downloads cut off by the app
     * closing are cleared: those from before [startedAt], so a download begun since is left alone.
     */
    fun settle(descriptions: List<String>, startedAt: Long) {
        if (cache.list()?.isNotEmpty() == true) {
            descriptions.asSequence().flatMap { OBJECT.findAll(it) }.forEach { kept(MediaOutbox.BUCKET + "/" + it.value) }
        }
        media.listFiles()
            ?.filter { (it.name.startsWith("part") || it.name.startsWith("open")) && it.lastModified() < startedAt }
            ?.forEach { it.delete() }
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
        private const val UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
        private val OBJECT = Regex("$UUID/$UUID/$UUID/[A-Za-z0-9._-]{1,80}")

        fun isChat(path: String) = path.startsWith(MediaOutbox.BUCKET + "/")

        /** The chat file paths a message's media JSON names: the file and any picture of it. */
        fun chatPaths(description: String): List<String> =
            OBJECT.findAll(description).map { MediaOutbox.BUCKET + "/" + it.value }.distinct().toList()

        private fun nameOf(path: String) =
            MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
