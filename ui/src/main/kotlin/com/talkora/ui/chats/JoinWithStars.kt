package com.talkora.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupInvite
import com.talkora.core.contracts.GroupRepository
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

internal fun starsText(n: Int) = when (n) {
    0 -> "Free"
    1 -> "1 Star"
    else -> "$n Stars"
}

/** The price the owner chose: 0 for free, or the Stars typed; null while that isn't 1 to the limit. */
internal fun chosenPrice(paid: Boolean, text: String): Int? =
    if (!paid) 0 else text.trim().toIntOrNull()?.takeIf { it in 1..ChannelRepository.JOIN_STARS_MAX }

internal fun AppError.isPriceChange() = this == AppError.InvalidInput("priceChanged")

/** Paid groups I'm invited to, for the cards over my chats. */
@HiltViewModel
class GroupInvitesViewModel @Inject constructor(private val groups: GroupRepository) : ViewModel() {
    var invites by mutableStateOf<List<GroupInvite>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun refresh() {
        viewModelScope.launch { reload() }
    }

    /** Quiet when it fails: the cards are extra, and the chat list already says when the phone is offline. */
    private suspend fun reload() {
        (groups.invites() as? AppResult.Success)?.let { invites = it.value }
    }

    fun join(invite: GroupInvite, onOpen: (ConversationId) -> Unit) = run {
        when (val r = groups.join(invite.id, invite.price)) {
            is AppResult.Success -> { remove(invite); onOpen(invite.id) }
            is AppResult.Failure -> {
                error = r.error.toUserMessage()
                if (r.error.isPriceChange() || r.error == AppError.NotFound) reload()
            }
        }
    }

    fun decline(invite: GroupInvite) = run {
        when (val r = groups.removeInvite(invite.id)) {
            is AppResult.Success -> remove(invite)
            is AppResult.Failure -> error = r.error.toUserMessage()
        }
    }

    private fun remove(invite: GroupInvite) { invites = invites.filterNot { it.id == invite.id } }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            block()
            busy = false
        }
    }
}

/** Asks before paying: what it costs, what I have, and where to get more. [balance] is null until the wallet loads. */
@Composable
fun JoinWithStarsDialog(
    title: String,
    price: Int,
    balance: Long?,
    onPay: () -> Unit,
    onBuyStars: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    about: String? = null,
    error: String? = null,
) {
    val colors = TalkoraTheme.colors
    val short = balance != null && balance < price
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surfaceElevated,
        title = { Text(if (price > 0) "Join $title for ${starsText(price)}?" else "Join $title?", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                about?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.textPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                if (price > 0) Text(
                    "You pay once, and the Stars go to its owner. They aren't given back if you leave, but coming back is free.",
                    color = colors.textSecondary,
                )
                if (price > 0 && balance != null) {
                    val have = if (balance == 0L) "You have no Stars" else if (balance == 1L) "You have 1 Star" else "You have $balance Stars"
                    Text(if (short) "$have, which isn't enough." else "$have.", color = if (short) colors.destructive else colors.textPrimary)
                }
                error?.let { Text(it, color = colors.destructive) }
            }
        },
        confirmButton = {
            if (short) TextButton(onClick = onBuyStars) { Text("Get Stars", color = colors.accent) }
            else TextButton(enabled = !busy, onClick = onPay) { Text(if (price > 0) "Join for $price ★" else "Join", color = colors.accent) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) } },
    )
}

/** The owner picks free or Stars, and how many. */
@Composable
fun JoinPriceDialog(current: Int, group: Boolean, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    var text by remember { mutableStateOf(if (current > 0) current.toString() else "") }
    var paid by remember { mutableStateOf(current > 0) }
    val price = chosenPrice(paid, text)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text(if (group) "Joining this group" else "Following this channel", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column {
                    PriceChoice("Free", selected = !paid) { paid = false }
                    PriceChoice("Stars", selected = paid) { paid = true }
                }
                if (paid) SoftPillTextField(
                    value = text, onValueChange = { new -> text = new.filter { it in '0'..'9' }.take(5) }, placeholder = "How many Stars",
                    isError = text.isNotEmpty() && price == null,
                    errorText = if (text.isNotEmpty() && price == null) "From 1 to ${ChannelRepository.JOIN_STARS_MAX} Stars." else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text(
                    if (!paid) (if (group) "Admins add people straight away." else "Anyone can follow.")
                    else if (group) "New people get an invite and are in once they pay. The Stars go to your wallet. People already in don't pay."
                    else "New followers pay once, and only then see the posts. The Stars go to your wallet. People already following don't pay.",
                    color = colors.textSecondary,
                )
            }
        },
        confirmButton = {
            val ready = price != null && price != current
            TextButton(enabled = ready, onClick = { price?.let(onSave) }) { Text("Save", color = if (ready) colors.accent else colors.textMuted) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) } },
    )
}

@Composable
private fun PriceChoice(label: String, selected: Boolean, onPick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onPick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.textSecondary))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
    }
}

/** Over my chats: each paid group I'm invited to, with Join and Decline. */
@Composable
fun GroupInviteCards(vm: GroupInvitesViewModel, balance: Long?, onJoined: (ConversationId) -> Unit, onBuyStars: () -> Unit) {
    val colors = TalkoraTheme.colors
    var joining by remember { mutableStateOf<ConversationId?>(null) }
    val asking = vm.invites.firstOrNull { it.id == joining }
    Column(Modifier.fillMaxWidth()) {
        if (asking == null) vm.error?.let {
            TalkoraErrorBanner(it, onDismiss = { vm.error = null }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        vm.invites.forEach { invite ->
            Surface(
                shape = RoundedCornerShape(20.dp), color = colors.accentSoft,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 8.dp)) {
                    Text("Invited to ${invite.title}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        listOfNotNull(
                            invite.invitedBy?.let { "From $it" },
                            if (invite.members == 1) "1 member" else "${invite.members} members",
                            if (invite.price > 0) "${starsText(invite.price)} to join" else "Free to join",
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp, end = 6.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(enabled = !vm.busy, onClick = { vm.decline(invite) }) { Text("Decline", color = colors.textSecondary) }
                        Button(
                            enabled = !vm.busy, onClick = { vm.error = null; joining = invite.id }, shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        ) { Text(if (invite.price > 0) "Join for ${invite.price} ★" else "Join") }
                    }
                }
            }
        }
    }
    // Looked up each time: after a price change the dialog shows the new one.
    if (asking != null) JoinWithStarsDialog(
        title = asking.title, price = asking.price, balance = balance, busy = vm.busy, error = vm.error,
        onPay = { vm.join(asking) { joining = null; onJoined(it) } },
        onBuyStars = { joining = null; onBuyStars() },
        onDismiss = { joining = null; vm.error = null },
    )
}
