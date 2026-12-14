package com.talkora.core.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.talkora.core.contracts.GallerySaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** [GallerySaver] for this phone. Not saved with the account: one phone may want it and another not. */
internal class DeviceGallery(private val context: Context) : GallerySaver {
    private val store = context.getSharedPreferences("gallery_save", Context.MODE_PRIVATE)
    private val _on = MutableStateFlow(store.getBoolean(ON, false))
    override val on: StateFlow<Boolean> = _on

    /** One empty file per copied photo or video, so none is copied twice. */
    private val copied = File(context.filesDir, "gallery_copied")

    override fun set(on: Boolean) {
        store.edit().putBoolean(ON, on).apply()
        _on.value = on
    }

    /**
     * Copies [file] into the gallery, once for each [key]. Android 10 and newer only: older versions need a storage
     * permission Relay doesn't ask for.
     */
    suspend fun keep(file: File, mimeType: String, fileName: String, key: String): Unit = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext
        if (!_on.value || !file.exists()) return@withContext
        val video = mimeType.startsWith("video/")
        if (!video && !mimeType.startsWith("image/")) return@withContext
        copied.mkdirs()
        val mark = File(copied, digest(key))
        if (mark.exists()) return@withContext
        val name = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank {
            "Relay_${System.currentTimeMillis()}" + if (video) ".mp4" else ".jpg"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Relay",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val resolver = context.contentResolver
        val target = resolver.insert(collection, values) ?: throw IOException("no gallery entry")
        try {
            (resolver.openOutputStream(target) ?: throw IOException("no gallery stream")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            mark.createNewFile()
            Unit
        } catch (e: Exception) {
            runCatching { resolver.delete(target, null, null) }
            throw e
        }
    }

    private fun digest(key: String): String =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val ON = "on"
    }
}
