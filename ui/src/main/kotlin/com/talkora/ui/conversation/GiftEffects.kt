package com.talkora.ui.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.ui.wallet.GiftMessagePayload
import com.talkora.ui.wallet.GiftShowcase
import com.talkora.ui.wallet.RelayGiftMessage
import java.time.Duration
import java.time.Instant

/** Each gift's full-screen moment plays once per app run, and only while the gift is fresh. */
internal object GiftShowcaseLog {
    private val played = HashSet<String>()

    fun gift(message: Message, now: Instant = Instant.now()): GiftMessagePayload? {
        val text = (message.content as? MessageContent.Text)?.text ?: return null
        val gift = RelayGiftMessage.parse(MessageEffect.strip(text)) ?: return null
        if (Duration.between(message.sentAt, now).abs() > Duration.ofMinutes(2)) return null
        return if (synchronized(played) { played.add(message.id.value) }) gift else null
    }
}

/** Plays the newest fresh gift in this chat over everything, the way it looks to the sender and to the person who gets it. */
@Composable
internal fun GiftEffectPlayer(newest: Message?, senderLabel: (Message) -> String) {
    val playing = remember { mutableStateOf<Triple<String, GiftMessagePayload, String>?>(null) }
    LaunchedEffect(newest?.id) {
        val m = newest ?: return@LaunchedEffect
        val gift = GiftShowcaseLog.gift(m) ?: return@LaunchedEffect
        playing.value = Triple(m.id.value, gift, senderLabel(m))
    }
    val current = playing.value ?: return
    GiftShowcase(gift = current.second, senderLabel = current.third, key = current.first) { playing.value = null }
}
