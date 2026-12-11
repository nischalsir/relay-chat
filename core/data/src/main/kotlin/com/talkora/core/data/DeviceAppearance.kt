package com.talkora.core.data

import android.content.Context
import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AppearanceRepository
import com.talkora.core.contracts.ChatLook
import com.talkora.core.contracts.ConversationId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

internal class DeviceAppearance(
    context: Context,
    private val photos: MediaPreparer,
    looksPrefs: String = "looks",
    sizesPrefs: String = "text_size",
    private val folder: File = File(context.filesDir, "backgrounds"),
) : AppearanceRepository, ReloadsSettings {
    private val store = context.getSharedPreferences(looksPrefs, Context.MODE_PRIVATE)
    private val looks = MutableStateFlow(
        store.all.mapNotNull { (key, value) -> (value as? String)?.let(::read)?.let { key to it } }.toMap(),
    )

    private val sizes = context.getSharedPreferences(sizesPrefs, Context.MODE_PRIVATE)
    private val _textScale = MutableStateFlow(sizes.getFloat("scale", 1f))
    override val textScale: kotlinx.coroutines.flow.StateFlow<Float> = _textScale

    override fun setTextScale(scale: Float) {
        val wanted = scale.coerceIn(0.85f, 1.3f)
        sizes.edit().putFloat("scale", wanted).apply()
        _textScale.value = wanted
    }

    override fun observeDefault(): Flow<ChatLook?> = looks.map { it[DEFAULT] }.distinctUntilChanged()

    override fun observe(id: ConversationId): Flow<ChatLook?> = looks.map { it[id.value] }.distinctUntilChanged()

    override suspend fun setDefault(look: ChatLook) = change(DEFAULT, look)

    override suspend fun set(id: ConversationId, look: ChatLook?) = change(id.value, look)

    override suspend fun importPhoto(source: Uri): AppResult<String> =
        when (val file = photos.background(source, folder)) {
            null -> fail(AppError.UnsupportedType(""))
            else -> AppResult.Success(PHOTO + file.path)
        }

    private suspend fun change(key: String, look: ChatLook?) = withContext(Dispatchers.IO) {
        synchronized(this@DeviceAppearance) {
            val next = if (look == null) looks.value - key else looks.value + (key to look)
            store.edit().apply { if (look == null) remove(key) else putString(key, look.theme + SEPARATOR + look.background) }.apply()
            looks.value = next
            // Photos no chat uses any more.
            val used = next.values.mapTo(mutableSetOf()) { it.background.removePrefix(PHOTO) }
            folder.listFiles()?.filter { it.path !in used && System.currentTimeMillis() - it.lastModified() > KEEP_MS }?.forEach { it.delete() }
        }
        Unit
    }

    override fun reload() {
        looks.value = store.all.mapNotNull { (key, value) -> (value as? String)?.let(::read)?.let { key to it } }.toMap()
        _textScale.value = sizes.getFloat("scale", 1f)
    }

    /** Part of signing out. */
    fun clear() {
        store.edit().clear().apply()
        sizes.edit().clear().apply()
        folder.deleteRecursively()
        looks.value = emptyMap()
        _textScale.value = 1f
    }

    private fun read(text: String): ChatLook? {
        val parts = text.split(SEPARATOR)
        return if (parts.size == 2) ChatLook(parts[0], parts[1]) else null
    }

    private companion object {
        const val DEFAULT = "default"
        const val PHOTO = "photo:"
        const val SEPARATOR = "\n"

        /** Long enough for a photo just picked and not yet chosen. */
        const val KEEP_MS = 10 * 60 * 1000L
    }
}
