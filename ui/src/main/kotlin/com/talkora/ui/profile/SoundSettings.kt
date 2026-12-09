package com.talkora.ui.profile

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.AppSound
import com.talkora.core.contracts.AppSounds
import com.talkora.core.contracts.SoundRepository
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popOn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class SoundsViewModel @Inject constructor(val sounds: SoundRepository) : ViewModel()

@Composable
internal fun SoundSettings() {
    val sounds = hiltViewModel<SoundsViewModel>().sounds
    val message by sounds.message.collectAsStateWithLifecycle()
    val ringtone by sounds.ringtone.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf<Boolean?>(null) } // true: message sound

    SettingsSectionCard(title = "Sounds") {
        SettingsRow(
            icon = TalkoraIcons.Bell, title = "Message sound", subtitle = AppSounds.message(message).name,
            onClick = { choosing = true }, showDivider = true,
        )
        SettingsRow(
            icon = TalkoraIcons.Phone, title = "Ringtone", subtitle = AppSounds.ringtone(ringtone).name,
            onClick = { choosing = false },
        )
    }
    choosing?.let { forMessages ->
        SoundSheet(
            title = if (forMessages) "Message sound" else "Ringtone",
            choices = if (forMessages) AppSounds.messages else AppSounds.ringtones,
            chosen = if (forMessages) message else ringtone,
            ringtone = !forMessages,
            onChoose = { if (forMessages) sounds.setMessage(it) else sounds.setRingtone(it) },
            onDismiss = { choosing = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundSheet(
    title: String, choices: List<AppSound>, chosen: String, ringtone: Boolean, onChoose: (String) -> Unit, onDismiss: () -> Unit,
    /** The sound a choice really plays (a "same as" choice plays the one it follows). */
    heard: (AppSound) -> AppSound = { it },
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val preview = remember { Preview() }
    DisposableEffect(Unit) { onDispose { preview.stop() } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { preview.stop() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            Text(
                title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            choices.forEach { sound ->
                val on = sound.id == chosen
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.RadioButton) {
                            onChoose(sound.id)
                            preview.play(context, heard(sound), ringtone)
                        }
                        .semantics { selected = on }
                        .padding(horizontal = 24.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        sound.name, style = MaterialTheme.typography.bodyLarge, color = if (on) colors.accent else colors.textPrimary,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    if (on) Icon(TalkoraIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp).popOn(sound.id))
                }
            }
        }
    }
}

private class Preview {
    private var player: MediaPlayer? = null

    fun play(context: android.content.Context, sound: AppSound, ringtone: Boolean) {
        stop()
        if (sound.id == AppSounds.SILENT) return
        val uri = AppSounds.uri(context, sound) ?: RingtoneManager.getActualDefaultRingtoneUri(
            context, if (ringtone) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION,
        ) ?: return
        val mp = MediaPlayer()
        val ok = runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            mp.setDataSource(context, uri)
            mp.setOnPreparedListener {
                if (player === it) runCatching { it.start() } else runCatching { it.release() }
            }
            mp.setOnCompletionListener {
                if (player === it) player = null
                runCatching { it.release() }
            }
            mp.setOnErrorListener { failed, _, _ ->
                if (player === failed) player = null
                runCatching { failed.release() }
                true
            }
            player = mp
            mp.prepareAsync()
        }.isSuccess
        if (!ok) {
            if (player === mp) player = null
            runCatching { mp.release() }
        }
    }

    fun stop() {
        val current = player
        player = null
        runCatching { current?.release() }
    }
}

/** In a chat's details: its own notification sound, kept on this phone. */
@Composable
internal fun ChatSoundRow(conversation: com.talkora.core.contracts.ConversationId) {
    val sounds = hiltViewModel<SoundsViewModel>().sounds
    val chats by sounds.chats.collectAsStateWithLifecycle()
    val general by sounds.message.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    val own = chats[conversation.value]
    SettingsRow(
        icon = TalkoraIcons.Bell,
        title = "Notification sound",
        subtitle = own?.let { AppSounds.message(it).name } ?: "Same as other chats (${AppSounds.message(general).name})",
        onClick = { choosing = true },
        showDivider = true,
    )
    if (choosing) {
        SoundSheet(
            title = "Sound for this chat",
            choices = listOf(AppSound(SAME, "Same as other chats", AppSounds.message(general).res)) + AppSounds.messages,
            chosen = own ?: SAME,
            ringtone = false,
            onChoose = { sounds.setChat(conversation, it.takeIf { id -> id != SAME }) },
            onDismiss = { choosing = false },
            // Previewing "Same as other chats" plays the general sound, silence included.
            heard = { if (it.id == SAME) AppSounds.message(general) else it },
        )
    }
}

private const val SAME = "same"
