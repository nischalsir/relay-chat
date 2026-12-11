package com.talkora.ui.auth

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.ProfileRepository
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Just after signing in, the app loads underneath a "Logging in as @name" cover: the chat list syncs and the chats'
 * profile pictures are fetched ahead, so the app opens full instead of filling in piece by piece. Never longer than
 * [MAX_MS]; never shorter than [MIN_MS], so it doesn't flash.
 */
@HiltViewModel
class SigningInViewModel @Inject constructor(
    profiles: ProfileRepository,
    private val conversations: ConversationRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val me = profiles.observeMe().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private var job: Job? = null

    fun cancel() {
        job?.cancel()
        job = null
        _loading.value = false
    }

    fun begin() {
        job?.cancel()
        _loading.value = true
        job = viewModelScope.launch {
            val started = now()
            withTimeoutOrNull(MAX_MS) {
                val inbox = settledInbox(started)
                val loader = SingletonImageLoader.get(context)
                val photos = (listOfNotNull(me.value?.photo) + inbox.mapNotNull { it.photo }).distinct().take(MAX_PHOTOS)
                photos.map { ref -> async { runCatching { loader.execute(ImageRequest.Builder(context).data(ref).build()) } } }.awaitAll()
            }
            val left = MIN_MS - (now() - started)
            if (left > 0) delay(left)
            _loading.value = false
        }
    }

    /** The chat list once it has stopped changing: the first sync is in. An account with no chats settles empty. */
    private suspend fun settledInbox(started: Long): List<ConversationSummary> {
        var latest: List<ConversationSummary> = emptyList()
        var changedAt = now()
        val watch = viewModelScope.launch {
            conversations.observeInbox().collect { latest = it; changedAt = now() }
        }
        try {
            while (true) {
                delay(150)
                val quiet = now() - changedAt > QUIET_MS
                if (quiet && (latest.isNotEmpty() || now() - started > EMPTY_WAIT_MS)) return latest
            }
        } finally {
            watch.cancel()
        }
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val MAX_MS = 10_000L
        const val MIN_MS = 1_200L
        const val QUIET_MS = 900L
        const val EMPTY_WAIT_MS = 3_000L
        const val MAX_PHOTOS = 40
    }
}

/** The cover itself: your photo, a spinner in the middle, and who is signing in. Nothing underneath can be touched. */
@Composable
fun SigningInCover(visible: Boolean, vm: SigningInViewModel) {
    val me by vm.me.collectAsStateWithLifecycle()
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(320))) {
        val colors = TalkoraTheme.colors
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        trackColor = colors.accent.copy(alpha = 0.14f),
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(112.dp),
                    )
                    TalkoraAvatar(name = me?.displayName ?: "", photo = me?.photo, size = 92.dp)
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    "Logging in as",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    me?.username?.let { "@$it" } ?: "your account",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Getting your chats ready…",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}
