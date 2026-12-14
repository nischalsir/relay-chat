package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface MediaRepository {
    /** For ActivityResultContracts.TakePicture and CaptureVideo. */
    fun createCaptureUri(kind: MessageKind): Uri
    fun observeTransfer(ref: MediaRef): Flow<TransferState>
    /** Returns a local content URI. */
    suspend fun download(ref: MediaRef): AppResult<Uri>
    suspend fun saveToDevice(ref: MediaRef, fileName: String): AppResult<Unit>
    fun limits(): MediaLimits
}

data class MediaLimits(
    val imageBytes: Long,
    val videoBytes: Long,
    val fileBytes: Long,
    val voiceBytes: Long,
)

data class VoiceRecording(val uri: Uri, val durationMs: Long, val waveform: List<Int>)

sealed interface RecorderState {
    data object Idle : RecorderState
    /** [amplitude] is 0 to 1. */
    /** [levels]: the newest loudness values, 0 to 1, for the moving bars. */
    data class Recording(val elapsedMs: Long, val amplitude: Float, val paused: Boolean = false, val levels: List<Float> = emptyList()) : RecorderState
    /** Ready to preview, send or discard. */
    data class Recorded(val recording: VoiceRecording) : RecorderState
    data class Failed(val error: AppError) : RecorderState
}

interface VoiceRecorder {
    val state: StateFlow<RecorderState>
    suspend fun start(): AppResult<Unit>
    suspend fun stop(): AppResult<VoiceRecording>
    /** Deletes the file. */
    fun cancel()
    /** The recording is being sent: back to idle, and the file is left for the sender. */
    fun handOff() = cancel()
    /** A voice draft comes back, ready to play, send or delete. */
    fun restore(recording: VoiceRecording) {}
    fun pause() {}
    fun resume() {}
}

data class PlaybackState(
    val messageId: MessageId?,
    val playing: Boolean,
    val buffering: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val error: AppError?,
    /** It played to the end. */
    val finished: Boolean = false,
)

/** Plays one voice message at a time. */
interface VoicePlayer {
    val state: StateFlow<PlaybackState>
    fun play(messageId: MessageId, ref: MediaRef)
    fun preview(recording: VoiceRecording)
    /** A file already on the phone, such as a voice message that plays only once. */
    fun playFile(messageId: MessageId, file: android.net.Uri) {}
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun stop()
}

/** What a chat's files take up on this phone, in bytes. */
data class ChatStorage(
    val conversationId: ConversationId,
    val photos: Long,
    val videos: Long,
    val voice: Long,
    val files: Long,
) {
    val total: Long get() = photos + videos + voice + files

    fun bytes(kind: StorageKind): Long = when (kind) {
        StorageKind.PHOTOS -> photos
        StorageKind.VIDEOS -> videos
        StorageKind.VOICE -> voice
        StorageKind.FILES -> files
    }
}

enum class StorageKind { PHOTOS, VIDEOS, VOICE, FILES }

/**
 * The space chats take up on this phone. Chat files are kept here for good: once every phone has a file, the server
 * deletes its copy. So a file cleared here may not download again; the screen says so before anything is cleared.
 */
interface ChatStorageManager {
    /** Every chat with files on this phone, largest first. */
    suspend fun chats(): List<ChatStorage>

    /** Deletes this phone's copies of the chat's files of [kinds]. Returns the bytes freed. */
    suspend fun clear(conversationId: ConversationId, kinds: Set<StorageKind>): Long

    /** Copies made for sharing, profile photos and downloaded updates: all can be fetched or made again. */
    suspend fun cacheBytes(): Long

    suspend fun clearCache(): Long
}

/**
 * Save to gallery: photos and videos that people send are copied into the phone's gallery (Pictures/Relay and
 * Movies/Relay) when they download by themselves. Kept on this phone only. Locked chats, stickers and
 * view-once photos are never copied.
 */
interface GallerySaver {
    val on: StateFlow<Boolean>
    fun set(on: Boolean)
}
