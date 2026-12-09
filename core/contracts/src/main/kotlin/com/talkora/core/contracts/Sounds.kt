package com.talkora.core.contracts

import android.content.Context
import android.net.Uri
import androidx.annotation.RawRes
import kotlinx.coroutines.flow.StateFlow

/** [res] is null for the phone's own sound and for silence. */
data class AppSound(val id: String, val name: String, @field:RawRes val res: Int?)

object AppSounds {
    const val PHONE = "phone"
    const val SILENT = "silent"

    val messages = listOf(
        AppSound("talkora", "Relay", R.raw.sound_talkora),
        AppSound("drop", "Drop", R.raw.sound_drop),
        AppSound("chime", "Chime", R.raw.sound_chime),
        AppSound("pop", "Pop", R.raw.sound_pop),
        AppSound("rise", "Rise", R.raw.sound_rise),
        AppSound(PHONE, "Phone's own sound", null),
        AppSound(SILENT, "Silent", null),
    )
    val ringtones = listOf(
        AppSound("talkora", "Relay", R.raw.ring_talkora),
        AppSound("classic", "Classic", R.raw.ring_classic),
        AppSound(PHONE, "Phone's own ringtone", null),
        AppSound(SILENT, "Silent (vibrate only)", null),
    )

    /** A sound the person picked from their phone (Relay Verified), copied into the app as files/sounds/<id>.<ext>. */
    const val CUSTOM_PREFIX = "custom_"

    fun isCustom(id: String) = id.startsWith(CUSTOM_PREFIX) && id.length <= 40 && id.all { it.isLetterOrDigit() || it == '_' }

    fun customFile(context: Context, id: String): java.io.File? =
        if (!isCustom(id)) null else java.io.File(context.filesDir, "sounds").listFiles()?.firstOrNull { it.nameWithoutExtension == id }

    fun message(id: String) =
        if (isCustom(id)) AppSound(id, "Your sound", null) else messages.firstOrNull { it.id == id } ?: messages.first()

    fun ringtone(id: String) = ringtones.firstOrNull { it.id == id } ?: ringtones.first()

    /** By name: the number of a resource changes from one build to the next. */
    fun uri(context: Context, sound: AppSound): Uri? =
        if (isCustom(sound.id)) customFile(context, sound.id)?.let(Uri::fromFile) else sound.res?.let { Uri.parse("android.resource://${context.packageName}/raw/${context.resources.getResourceEntryName(it)}") }
}

/** Kept on this device. Values are [AppSound.id]. */
interface SoundRepository {
    val message: StateFlow<String>
    val ringtone: StateFlow<String>
    fun setMessage(id: String)
    fun setRingtone(id: String)
    /** Conversation id to sound id, for chats with their own sound. */
    val chats: StateFlow<Map<String, String>>
    /** Null goes back to the general sound. */
    fun setChat(conversation: ConversationId, id: String?)
}
