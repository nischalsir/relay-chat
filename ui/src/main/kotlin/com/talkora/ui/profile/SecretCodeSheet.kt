package com.talkora.ui.profile

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.unlockWithPhone
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LockedChatsViewModel @Inject constructor(
    private val locks: PrivacyLocks,
    private val conversations: ConversationRepository,
) : ViewModel() {
    val lockedCount: Int get() = locks.chats.value.size

    /** Deletes every locked chat's messages on this phone and takes them out of Locked chats. */
    suspend fun clearLockedChats(): Int {
        val ids = locks.chats.value.toList()
        ids.forEach { id ->
            conversations.clear(ConversationId(id), remove = true)
            locks.setChatLocked(ConversationId(id), false)
        }
        return ids.size
    }
}

private enum class CodeStep { MENU, SET, CHANGE, TURN_OFF }

/**
 * The secret code for hidden locked chats, WhatsApp-style: set once and never shown again. After that you can change
 * it (with the old code), turn it off (with the code), reset it with your fingerprint, or clear your locked chats.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SecretCodeSheet(onDismiss: () -> Unit, onChanged: (hasCode: Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = TalkoraTheme.colors
    val vm: LockedChatsViewModel = hiltViewModel()
    val scope = rememberCoroutineScope()
    var hasCode by remember { mutableStateOf(PrivacyFlags.hasVaultCode(context)) }
    var step by remember { mutableStateOf(if (hasCode) CodeStep.MENU else CodeStep.SET) }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun newCodeProblem(): String? = when {
        next.trim().length < PrivacyFlags.MIN_CODE -> "Use at least ${PrivacyFlags.MIN_CODE} characters."
        next.trim() != again.trim() -> "The two codes don't match."
        else -> null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                when (step) {
                    CodeStep.MENU -> "Secret code"
                    CodeStep.SET -> "Set a secret code"
                    CodeStep.CHANGE -> "Change secret code"
                    CodeStep.TURN_OFF -> "Turn off secret code"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                when (step) {
                    CodeStep.MENU -> "Your locked chats are hidden. Type your secret code in the Chats search to open them. The code is never shown again."
                    CodeStep.SET -> "Locked chats will disappear from the Chats list. Type this code in the Chats search to find them. You won't be able to see the code later, so remember it."
                    CodeStep.CHANGE -> "Enter your current code, then the new one."
                    CodeStep.TURN_OFF -> "Enter your code. Locked chats will show in the Chats list again (still locked)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            problem?.let { Text(it, color = colors.destructive, style = MaterialTheme.typography.bodySmall) }

            when (step) {
                CodeStep.MENU -> {
                    SettingsRow(icon = TalkoraIcons.Edit, title = "Change secret code", onClick = { problem = null; step = CodeStep.CHANGE }, showDivider = true)
                    SettingsRow(icon = TalkoraIcons.Lock, title = "Turn off secret code", subtitle = "Show the Locked chats entry again", onClick = { problem = null; step = CodeStep.TURN_OFF }, showDivider = true)
                    SettingsRow(
                        icon = TalkoraIcons.Shield,
                        title = "Forgot code? Reset it",
                        subtitle = "Confirm with your fingerprint or screen lock",
                        onClick = {
                            unlockWithPhone(context, "Reset secret code") { why ->
                                if (why == null) {
                                    PrivacyFlags.setVaultCode(context, null)
                                    hasCode = false
                                    onChanged(false)
                                    step = CodeStep.SET
                                    problem = null
                                    toast("Secret code removed. Set a new one or close.")
                                } else {
                                    problem = why
                                }
                            }
                        },
                        showDivider = true,
                    )
                    SettingsRow(
                        icon = TalkoraIcons.Trash,
                        title = "Clear locked chats",
                        subtitle = "Delete messages in all locked chats and remove the code",
                        destructive = true,
                        onClick = { confirmClear = true },
                    )
                }
                CodeStep.SET, CodeStep.CHANGE -> {
                    if (step == CodeStep.CHANGE) CodeField(current, { current = it }, "Current code")
                    CodeField(next, { next = it }, "New code (${PrivacyFlags.MIN_CODE}–${PrivacyFlags.MAX_CODE} characters)")
                    CodeField(again, { again = it }, "Repeat new code")
                    Spacer(Modifier.height(4.dp))
                    PrimaryPillButton(
                        text = "Save code",
                        enabled = next.isNotBlank() && again.isNotBlank() && (step == CodeStep.SET || current.isNotBlank()),
                        onClick = {
                            if (step == CodeStep.CHANGE && !PrivacyFlags.matchesVaultCode(context, current)) {
                                problem = "That's not your current code."
                                return@PrimaryPillButton
                            }
                            newCodeProblem()?.let { problem = it; return@PrimaryPillButton }
                            PrivacyFlags.setVaultCode(context, next)
                            hasCode = true
                            onChanged(true)
                            toast("Secret code saved")
                            onDismiss()
                        },
                    )
                }
                CodeStep.TURN_OFF -> {
                    CodeField(current, { current = it }, "Secret code")
                    PrimaryPillButton(
                        text = "Turn off",
                        enabled = current.isNotBlank(),
                        onClick = {
                            if (!PrivacyFlags.matchesVaultCode(context, current)) {
                                problem = "That code isn't right. Forgot it? Go back and reset it with your fingerprint."
                                return@PrimaryPillButton
                            }
                            PrivacyFlags.setVaultCode(context, null)
                            hasCode = false
                            onChanged(false)
                            toast("Secret code turned off")
                            onDismiss()
                        },
                    )
                }
            }
            if (step != CodeStep.MENU && hasCode) {
                TextButton(onClick = { problem = null; current = ""; next = ""; again = ""; step = CodeStep.MENU }) {
                    Text("Back", color = colors.textSecondary)
                }
            }
        }
    }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Clear locked chats?", color = colors.textPrimary) },
            text = {
                Text(
                    "Messages in your ${vm.lockedCount} locked chat(s) will be deleted from this phone and the secret code removed. This can't be undone.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    unlockWithPhone(context, "Clear locked chats") { why ->
                        if (why != null) {
                            problem = why
                            return@unlockWithPhone
                        }
                        scope.launch {
                            val n = vm.clearLockedChats()
                            PrivacyFlags.setVaultCode(context, null)
                            hasCode = false
                            onChanged(false)
                            toast(if (n == 0) "No locked chats to clear" else "Cleared $n locked chat(s)")
                            onDismiss()
                        }
                    }
                }) { Text("Clear", color = colors.destructive, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun CodeField(value: String, onChange: (String) -> Unit, label: String) {
    SoftPillPasswordField(
        value = value,
        onValueChange = { onChange(it.take(PrivacyFlags.MAX_CODE)) },
        label = label,
        placeholder = "••••",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
