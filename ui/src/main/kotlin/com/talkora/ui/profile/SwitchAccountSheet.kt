package com.talkora.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.AccountSwitcher
import com.talkora.core.contracts.SavedAccount
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.NameBadge
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class AccountSwitchViewModel @Inject constructor(
    private val switcher: AccountSwitcher,
) : ViewModel() {
    val accounts: StateFlow<List<SavedAccount>> = switcher.accounts
    val canReturnToPrevious: StateFlow<Boolean> = switcher.canReturnToPrevious
    val canAddMore: StateFlow<Boolean> = switcher.canAddMore

    fun switchTo(userId: UserId) = switcher.switchTo(userId)
    fun addAccount() = switcher.addAccount()
    fun cancelAddAccount() = switcher.cancelAddAccount()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwitchAccountSheet(
    accounts: List<SavedAccount>,
    canAddMore: Boolean,
    onSwitchTo: (UserId) -> Unit,
    onAddAccount: () -> Unit,
    onDismiss: () -> Unit,
    /** My account, my channels and Relay admin; empty for people with neither, who see the sheet as before. */
    modes: List<AppMode> = emptyList(),
    current: AppMode = AppMode.Account,
    onMode: (AppMode) -> Unit = {},
    /** False inside admin mode: only the modes. */
    showAccounts: Boolean = true,
) {
    val colors = TalkoraTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            if (modes.isNotEmpty()) {
                val me = accounts.firstOrNull { it.active }
                Text(
                    text = "Switch to",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(12.dp))
                modes.forEachIndexed { idx, mode ->
                    ModeRow(
                        mode = mode,
                        title = modeTitle(mode, me?.displayName ?: "My account"),
                        photo = if (mode == AppMode.Account) me?.photo else null,
                        chosen = mode == current,
                        onClick = {
                            onDismiss()
                            if (mode != current) onMode(mode)
                        },
                    )
                    if (idx < modes.lastIndex) Spacer(Modifier.height(8.dp))
                }
                if (showAccounts) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = colors.divider)
                    Spacer(Modifier.height(14.dp))
                }
            }
            if (showAccounts) {
            Text(
                text = "Switch account",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Each account keeps its own encrypted chats and keys on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(16.dp))

            accounts.forEachIndexed { idx, acct ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (acct.active) colors.accentSoft else colors.surfaceSubtle.copy(alpha = 0.45f))
                        .clickable {
                            onDismiss()
                            if (!acct.active) onSwitchTo(acct.userId)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TalkoraAvatar(
                        name = acct.displayName,
                        photo = acct.photo,
                        size = 44.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = acct.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            NameBadge(acct.userId, 16.dp, Modifier.padding(start = 5.dp))
                        }
                        Text(
                            text = "@${acct.username}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (acct.active) colors.accent else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (acct.active) {
                        Surface(
                            shape = CircleShape,
                            color = colors.accent,
                        ) {
                            Text(
                                text = "Active",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onAccent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (idx < accounts.lastIndex) {
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = canAddMore) {
                        onDismiss()
                        onAddAccount()
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canAddMore) colors.accentSoft else colors.surfaceSubtle),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TalkoraIcons.Plus,
                        contentDescription = null,
                        tint = if (canAddMore) colors.accent else colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Add account",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canAddMore) colors.textPrimary else colors.textSecondary,
                    )
                    Text(
                        text = if (canAddMore) {
                            "Sign in to or create another Relay profile"
                        } else {
                            "Up to 5 accounts can be saved on this phone"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            }
        }
    }
    }
}

@Composable
private fun ModeRow(mode: AppMode, title: String, photo: com.talkora.core.contracts.MediaRef?, chosen: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (chosen) colors.accentSoft else colors.surfaceSubtle.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mode == AppMode.Admin) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(colors.accent), contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.Shield, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(22.dp))
            }
        } else {
            TalkoraAvatar(name = title, photo = photo, size = 44.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = modeSubtitle(mode),
                style = MaterialTheme.typography.bodySmall,
                color = if (chosen) colors.accent else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chosen) Icon(TalkoraIcons.Check, contentDescription = "Current", tint = colors.accent, modifier = Modifier.size(20.dp))
    }
}
