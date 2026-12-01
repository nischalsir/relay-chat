package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow

/** This person's own stickers, kept on this device. */
interface StickerRepository {
    /** Newest first. */
    fun observe(): Flow<List<Uri>>
    suspend fun fromPhoto(source: Uri): AppResult<Uri>
    /** Keeps a sticker somebody sent. */
    suspend fun fromMessage(ref: MediaRef): AppResult<Uri>
    /** A large picture of an emoji, ready to send. It is not kept in the list. */
    suspend fun fromEmoji(emoji: String): AppResult<Uri>
    suspend fun remove(sticker: Uri)
}
