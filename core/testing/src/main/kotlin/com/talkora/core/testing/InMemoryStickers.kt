package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.StickerRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class InMemoryStickers : StickerRepository {
    private val all = MutableStateFlow(emptyList<Uri>())
    override fun observe(): Flow<List<Uri>> = all
    override suspend fun fromPhoto(source: Uri): AppResult<Uri> {
        all.update { listOf(source) + it }
        return AppResult.Success(source)
    }
    override suspend fun fromMessage(ref: MediaRef): AppResult<Uri> = AppResult.Success(Uri.EMPTY)
    override suspend fun fromEmoji(emoji: String): AppResult<Uri> = AppResult.Success(Uri.EMPTY)
    override suspend fun remove(sticker: Uri) = all.update { it - sticker }
}
