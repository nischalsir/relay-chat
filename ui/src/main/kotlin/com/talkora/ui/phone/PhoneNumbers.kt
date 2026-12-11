package com.talkora.ui.phone

import android.content.Context
import android.telephony.TelephonyManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ContactMatch
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MyPhone
import com.talkora.core.contracts.PhoneRepository
import com.talkora.core.contracts.Phones
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.FieldError
import com.talkora.ui.components.LocalGroupedPage
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

// What is being typed ------------------------------------------------------------------------------------------------

/** A phone number being typed: the country (for the flag), its calling code, and the rest of the number. */
data class PhoneDraft(val region: String?, val code: String, val number: String) {
    /** The full number, like +9779812345678, or null while it isn't a real number yet. */
    val e164: String? get() = code.toIntOrNull()?.let { Phones.e164(it, number) }

    /** The country code was typed: the flag follows it, unless the country already shown shares the code (+1). */
    fun withCode(raw: String): PhoneDraft {
        val digits = raw.filter { it.isDigit() }.take(3)
        val code = digits.toIntOrNull() ?: return copy(code = digits, region = null)
        val keep = region != null && Phones.regionHasCode(region, code)
        return copy(code = digits, region = if (keep) region else Phones.regionOf(code))
    }

    /** The rest of the number was typed or pasted. A pasted +977... fills in the country code too. */
    fun withNumber(raw: String): PhoneDraft {
        if (raw.trimStart().startsWith("+")) {
            val parts = Phones.split(raw)
            if (parts != null) return withCode(parts.first.toString()).copy(number = parts.second)
        }
        return copy(number = raw.filter { it.isDigit() || it == ' ' || it == '-' }.take(17))
    }

    companion object {
        fun startingIn(region: String) = PhoneDraft(region, Phones.codeOf(region).takeIf { it > 0 }?.toString().orEmpty(), "")

        val Saver: Saver<PhoneDraft, List<String>> = Saver(
            save = { listOf(it.region.orEmpty(), it.code, it.number) },
            restore = { PhoneDraft(it[0].ifEmpty { null }, it[1], it[2]) },
        )
    }
}

/** The country this phone is in: the SIM's, the network's, or the language's. Nepal when none says. */
fun homeRegion(context: Context): String {
    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    return listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
        .map { it.uppercase() }
        .firstOrNull { it.length == 2 && Phones.codeOf(it) != 0 }
        ?: "NP"
}

@Composable
fun rememberPhoneDraft(): androidx.compose.runtime.MutableState<PhoneDraft> {
    val context = LocalContext.current
    return rememberSaveable(stateSaver = PhoneDraft.Saver) { mutableStateOf(PhoneDraft.startingIn(homeRegion(context))) }
}

fun AppError.phoneMessage(): String = when {
    this is AppError.InvalidInput && field == "invalidPhone" -> "Enter your full number with its country code."
    this is AppError.InvalidInput && field == "phoneTaken" -> "That number is already on another Relay account."
    this is AppError.RateLimited -> "You've changed your number a lot today. Try again tomorrow."
    else -> toUserMessage()
}

// The field ------------------------------------------------------------------------------------------------------------

/**
 * A phone number box: the flag and country code on the left, the number on the right. Typing a country code shows its
 * flag; tapping the flag picks a country from the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneNumberField(
    draft: PhoneDraft,
    onChange: (PhoneDraft) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = "Phone number",
    supportingText: String? = null,
    errorText: String? = null,
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    var picking by remember { mutableStateOf(false) }
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary)
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = when {
                errorText != null -> colors.destructiveSoft
                LocalGroupedPage.current -> colors.groupedCard
                else -> colors.surfaceSubtle
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .clickable(enabled = enabled) { picking = true }
                        .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                        .semantics { contentDescription = "Country: " + (draft.region?.let { Locale("", it).displayCountry } ?: "none") },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(Phones.flagOf(draft.region), fontSize = 20.sp)
                    Icon(TalkoraIcons.ChevronDown, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                }
                Text("+", style = textStyle)
                BasicTextField(
                    value = draft.code,
                    onValueChange = { onChange(draft.withCode(it)) },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                    modifier = Modifier.widthIn(min = 18.dp, max = 44.dp).semantics { contentDescription = "Country code" },
                )
                Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(24.dp).background(colors.surfaceBorder))
                Box(Modifier.weight(1f).padding(end = 18.dp)) {
                    if (draft.number.isEmpty()) Text("98XXXXXXXX", style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
                    BasicTextField(
                        value = draft.number,
                        onValueChange = { onChange(draft.withNumber(it)) },
                        enabled = enabled,
                        singleLine = true,
                        textStyle = textStyle,
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = imeAction),
                        keyboardActions = KeyboardActions(onDone = { onDone() }, onNext = { onDone() }),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Phone number" },
                    )
                }
            }
        }
        if (errorText != null) {
            FieldError(message = errorText, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        } else if (supportingText != null) {
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        }
    }
    if (picking) {
        CountryPicker(
            onPick = { country -> picking = false; onChange(draft.copy(region = country.region, code = country.code.toString())) },
            onDismiss = { picking = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountryPicker(onPick: (Phones.Country) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    val all = remember { Phones.countries() }
    var query by remember { mutableStateOf("") }
    val shown = remember(query) {
        val q = query.trim().removePrefix("+").lowercase()
        if (q.isEmpty()) all else all.filter { it.name.lowercase().contains(q) || it.code.toString().startsWith(q) || it.region.lowercase() == q }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
    ) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            Text("Choose a country", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.padding(horizontal = 20.dp))
            SoftPillTextField(
                value = query,
                onValueChange = { query = it.take(40) },
                placeholder = "Search countries or codes",
                leadingIcon = TalkoraIcons.Search,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                items(shown, key = { it.region }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c.flag, fontSize = 22.sp)
                        Spacer(Modifier.width(14.dp))
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
                        Text("+${c.code}", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
            }
        }
    }
}

// The state ------------------------------------------------------------------------------------------------------------

data class ContactsState(
    val searched: Boolean = false,
    val loading: Boolean = false,
    val matches: List<ContactMatch> = emptyList(),
    /** Contacts who aren't on Relay, to invite. */
    val others: List<com.talkora.core.contracts.PhoneContact> = emptyList(),
    val busy: Set<UserId> = emptySet(),
    val error: String? = null,
)

data class PhoneUiState(
    /** False while the server can't keep phone numbers: nothing about phone numbers shows. */
    val available: Boolean = false,
    val loaded: Boolean = false,
    val mine: MyPhone? = null,
    val saving: Boolean = false,
    val error: String? = null,
    /** "Add your number" was skipped on the Chats tab: it never shows again. */
    val cardSkipped: Boolean = false,
    val contacts: ContactsState = ContactsState(),
) {
    val showCard: Boolean get() = available && loaded && mine == null && !cardSkipped
}

@HiltViewModel
class PhoneViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val phones: PhoneRepository,
    private val friends: FriendRepository,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("phone_number", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(PhoneUiState(cardSkipped = prefs.getBoolean("card_skipped", false)))
    val state: StateFlow<PhoneUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val available = phones.available()
            // Only a real answer counts: offline, someone with a number must not be asked for it again.
            val mine = phones.mine() as? AppResult.Success ?: return@launch
            _state.update { it.copy(available = available, loaded = true, mine = mine.value) }
        }
    }

    /** Saves [draft]; [onSaved] runs once the server has it. */
    fun save(draft: PhoneDraft, onSaved: () -> Unit = {}) {
        val e164 = draft.e164
        if (e164 == null) {
            _state.update { it.copy(error = "Enter your full number with its country code.") }
            return
        }
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            when (val res = phones.save(e164, draft.region)) {
                is AppResult.Success -> {
                    _state.update { it.copy(saving = false, mine = MyPhone(res.value, draft.region, it.mine?.discoverable ?: true)) }
                    onSaved()
                }
                is AppResult.Failure -> _state.update { it.copy(saving = false, error = res.error.phoneMessage()) }
            }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun skipCard() {
        prefs.edit().putBoolean("card_skipped", true).apply()
        _state.update { it.copy(cardSkipped = true) }
    }

    fun remove() {
        viewModelScope.launch {
            when (val res = phones.clear()) {
                is AppResult.Success -> _state.update { it.copy(mine = null) }
                is AppResult.Failure -> _state.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    fun setDiscoverable(on: Boolean) {
        val before = _state.value.mine ?: return
        _state.update { it.copy(mine = before.copy(discoverable = on)) }
        viewModelScope.launch {
            val res = phones.setDiscoverable(on)
            if (res is AppResult.Failure) _state.update { it.copy(mine = before, error = res.error.toUserMessage()) }
        }
    }

    /** Looks once per visit; [force] looks again (the server allows a few looks a day). */
    fun findContacts(force: Boolean = false) {
        val now = _state.value.contacts
        if (now.loading || (now.searched && !force)) return
        _state.update { it.copy(contacts = it.contacts.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val res = phones.findContacts()
            _state.update {
                it.copy(
                    contacts = when (res) {
                        is AppResult.Success -> it.contacts.copy(
                            searched = true, loading = false, matches = res.value.onRelay, others = res.value.notOnRelay,
                        )
                        is AppResult.Failure -> it.contacts.copy(
                            searched = res.error !is AppError.PermissionMissing,
                            loading = false,
                            error = when (res.error) {
                                is AppError.PermissionMissing -> null
                                is AppError.RateLimited -> "You've looked a few times today. Try again tomorrow."
                                else -> res.error.toUserMessage()
                            },
                        )
                    },
                )
            }
        }
    }

    fun addContact(match: ContactMatch) {
        if (match.user in _state.value.contacts.busy) return
        setBusy(match.user, true)
        viewModelScope.launch {
            val res = if (match.state == FriendState.INCOMING) {
                friends.answer(match.user, true).let { r -> if (r is AppResult.Success) AppResult.Success(true) else r as AppResult.Failure }
            } else {
                friends.add(match.user)
            }
            _state.update { s ->
                val contacts = s.contacts.copy(busy = s.contacts.busy - match.user)
                when (res) {
                    is AppResult.Success -> s.copy(contacts = contacts.copy(matches = contacts.matches.map {
                        if (it.user == match.user) it.copy(state = if (res.value) FriendState.FRIEND else FriendState.OUTGOING) else it
                    }))
                    is AppResult.Failure -> s.copy(contacts = contacts.copy(error = res.error.toUserMessage()))
                }
            }
        }
    }

    private fun setBusy(user: UserId, on: Boolean) = _state.update {
        it.copy(contacts = it.contacts.copy(busy = if (on) it.contacts.busy + user else it.contacts.busy - user))
    }
}

// Where it shows -----------------------------------------------------------------------------------------------------

/** On the Chats tab, once, for people who have no number yet. */
@Composable
fun AddPhoneCard(state: PhoneUiState, onAdd: () -> Unit, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    AnimatedVisibility(state.showCard, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.accentSoft, modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 8.dp)) {
                Text("Add your number so friends can find you", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(
                    "Friends who have your number in their contacts will see you're on Relay.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 2.dp, end = 6.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                    TextButton(onClick = onSkip) { Text("Skip", color = colors.textSecondary) }
                    Button(
                        onClick = onAdd,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        shape = CircleShape,
                    ) { Text("Add number") }
                }
            }
        }
    }
}

/** A sheet to type the number in, from the Chats card or from Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPhoneSheet(
    state: PhoneUiState,
    onSave: (PhoneDraft, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onTyping: () -> Unit = {},
    /** From Settings, for someone who has a number: whether people can find them by it. */
    onDiscoverable: ((Boolean) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    var draft by rememberPhoneDraft()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalGroupedPage provides true) {
            Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
                Text(if (state.mine == null) "Add your number" else "Change your number", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    "Friends who have it in their contacts can find you. It isn't shown on your profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                )
                PhoneNumberField(
                    draft = draft,
                    onChange = { draft = it; onTyping() },
                    label = null,
                    errorText = state.error,
                    enabled = !state.saving,
                    onDone = { onSave(draft, onDismiss) },
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { onSave(draft, onDismiss) },
                    enabled = !state.saving && draft.e164 != null,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    if (state.saving) CircularProgressIndicator(color = colors.onAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    else Text("Save number", fontWeight = FontWeight.SemiBold)
                }
                val mine = state.mine
                if (mine != null && onDiscoverable != null) {
                    Spacer(Modifier.height(18.dp))
                    Text("Now: ${Phones.pretty(mine.e164)}", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "People who have my number can find me",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.Switch(checked = mine.discoverable, onCheckedChange = onDiscoverable)
                    }
                }
                if (mine != null && onRemove != null) {
                    TextButton(onClick = { onRemove(); onDismiss() }, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Remove my number", color = colors.destructive)
                    }
                }
            }
        }
    }
}

/** Under Relay's message that asks for a number: a box to type it in, or the number already saved. */
@Composable
fun PhoneAskPart(state: PhoneUiState, onSave: (PhoneDraft, () -> Unit) -> Unit, onTyping: () -> Unit, canType: Boolean = true) {
    val colors = TalkoraTheme.colors
    val mine = state.mine
    if (mine == null && (!state.available || !canType)) return
    Spacer(Modifier.height(10.dp))
    if (mine != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Saved: ${Phones.pretty(mine.e164)}", style = MaterialTheme.typography.bodyMedium, color = colors.bubbleIncomingText, fontWeight = FontWeight.Medium)
        }
        return
    }
    var draft by rememberPhoneDraft()
    PhoneNumberField(
        draft = draft,
        onChange = { draft = it; onTyping() },
        label = null,
        errorText = state.error,
        enabled = !state.saving,
        onDone = { onSave(draft) {} },
    )
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = { onSave(draft) {} },
        enabled = !state.saving && draft.e164 != null,
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        shape = CircleShape,
    ) {
        if (state.saving) CircularProgressIndicator(color = colors.onAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        else Text("Save number")
    }
}
