package com.talkora.ui.wallet

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AdminStarTopup
import com.talkora.core.contracts.AdminStarWithdrawal
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.WalletRepository
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraLoadingListSkeleton
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

enum class StarsAdminSection(val label: String) {
    TOPUPS("Top-ups"),
    WITHDRAWALS("Withdrawals"),
}

data class StarsAdminUiState(
    val section: StarsAdminSection = StarsAdminSection.TOPUPS,
    val filter: String = "pending",
    val withdrawFilter: String = "pending",
    val items: List<AdminStarTopup>? = null,
    val withdrawals: List<AdminStarWithdrawal>? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

@HiltViewModel
class StarsAdminViewModel @Inject constructor(
    private val wallet: WalletRepository,
    private val media: MediaRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(StarsAdminUiState())
    val state: StateFlow<StarsAdminUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var loadWithdrawalsJob: Job? = null

    fun setSection(section: StarsAdminSection) {
        _state.update { it.copy(section = section, error = null) }
        if (section == StarsAdminSection.TOPUPS && _state.value.items == null) load()
        if (section == StarsAdminSection.WITHDRAWALS && _state.value.withdrawals == null) loadWithdrawals()
    }

    fun load(filter: String = _state.value.filter) {
        loadJob?.cancel()
        _state.update { it.copy(filter = filter, items = null, error = null) }
        loadJob = viewModelScope.launch {
            when (val r = wallet.adminTopups(filter.takeIf { it != "all" })) {
                is AppResult.Success -> _state.update { it.copy(items = r.value) }
                is AppResult.Failure -> _state.update { it.copy(error = r.error.walletMessage(), items = emptyList()) }
            }
        }
    }

    fun loadWithdrawals(filter: String = _state.value.withdrawFilter) {
        loadWithdrawalsJob?.cancel()
        _state.update { it.copy(withdrawFilter = filter, withdrawals = null, error = null) }
        loadWithdrawalsJob = viewModelScope.launch {
            when (val r = wallet.adminWithdrawals(filter.takeIf { it != "all" })) {
                is AppResult.Success -> _state.update { it.copy(withdrawals = r.value) }
                is AppResult.Failure -> _state.update { it.copy(error = r.error.walletMessage(), withdrawals = emptyList()) }
            }
        }
    }

    fun decide(topupId: String, decision: String, reason: String?, onDone: () -> Unit = {}) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val r = wallet.adminDecideTopup(topupId, decision, reason)) {
                is AppResult.Success -> {
                    val msg = when (decision) {
                        "approve" -> "Approved & Stars credited!"
                        "reject" -> "Top-up rejected."
                        else -> "Asked user for a clearer receipt."
                    }
                    _state.update { it.copy(busy = false, notice = msg) }
                    onDone()
                    load()
                }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error.walletMessage()) }
            }
        }
    }

    fun decideWithdrawal(
        withdrawalId: String,
        decision: String,
        payoutRef: String?,
        reason: String?,
        onDone: () -> Unit = {},
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val r = wallet.adminDecideWithdrawal(withdrawalId, decision, payoutRef, reason)) {
                is AppResult.Success -> {
                    val msg = if (decision == "approve") {
                        "Payout marked paid & custom bill sent!"
                    } else {
                        "Withdrawal rejected & Stars refunded."
                    }
                    _state.update { it.copy(busy = false, notice = msg) }
                    onDone()
                    loadWithdrawals()
                }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error.walletMessage()) }
            }
        }
    }

    fun grant(username: String, stars: Long, reason: String, onDone: () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val r = wallet.adminGrantStars(username, stars, reason)) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false, notice = "Added $stars ★ to @${username.trim().removePrefix("@")}. New balance: ${r.value} ★") }
                    onDone()
                }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error.walletMessage()) }
            }
        }
    }

    fun openReceipt(ref: MediaRef, onOpen: (android.net.Uri) -> Unit) {
        viewModelScope.launch {
            when (val r = media.download(ref)) {
                is AppResult.Success -> onOpen(r.value)
                is AppResult.Failure -> _state.update { it.copy(error = r.error.walletMessage()) }
            }
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }
}

private val adminTimeFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")
private fun Instant?.fmt(): String = this?.let { adminTimeFmt.format(it.atZone(ZoneId.systemDefault())) } ?: "—"
private fun fmtAmount(value: Double): String =
    if (value.isFinite() && value % 1.0 == 0.0) value.toLong().toString()
    else "%.2f".format(java.util.Locale.US, value)

@Composable
fun StarsAdminTab(vm: StarsAdminViewModel) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var reasonPrompt by remember { mutableStateOf<Pair<AdminStarTopup, String>?>(null) }
    var reasonText by remember { mutableStateOf("") }
    var confirmApprove by remember { mutableStateOf<AdminStarTopup?>(null) }
    var payWithdrawPrompt by remember { mutableStateOf<AdminStarWithdrawal?>(null) }
    var payoutRefText by remember { mutableStateOf("") }
    var rejectWithdrawPrompt by remember { mutableStateOf<AdminStarWithdrawal?>(null) }
    var rejectWithdrawReason by remember { mutableStateOf("") }
    var bigReceipt by remember { mutableStateOf<MediaRef?>(null) }
    var grantOpen by remember { mutableStateOf(false) }
    var grantUser by remember { mutableStateOf("") }
    var grantStars by remember { mutableStateOf("100") }
    var grantReason by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { vm.load() }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StarsAdminSection.entries.forEach { sec ->
                val selected = state.section == sec
                Surface(
                    onClick = { vm.setSection(sec) },
                    shape = CircleShape,
                    color = if (selected) colors.textPrimary else colors.surfaceElevated,
                    border = if (selected) null else BorderStroke(0.75.dp, colors.divider),
                ) {
                    Text(
                        text = sec.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) colors.background else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { vm.dismiss(); grantOpen = true }, shape = CircleShape) {
                Text("Grant Stars")
            }
        }

        if (state.section == StarsAdminSection.TOPUPS) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "pending" to "To review",
                    "needs_more" to "Needs more",
                    "awaiting_payment" to "Awaiting",
                    "approved" to "Approved",
                    "rejected" to "Rejected",
                    "all" to "All",
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = state.filter == key,
                        onClick = { vm.load(key) },
                        label = { Text(label) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.accentSoft,
                            selectedLabelColor = colors.accent,
                        ),
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "pending" to "Pending",
                    "completed" to "Paid",
                    "rejected" to "Rejected",
                    "all" to "All",
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = state.withdrawFilter == key,
                        onClick = { vm.loadWithdrawals(key) },
                        label = { Text(label) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF60BB46).copy(alpha = 0.18f),
                            selectedLabelColor = Color(0xFF60BB46),
                        ),
                    )
                }
            }
        }

        state.error?.let { err ->
            Surface(
                color = colors.destructive.copy(alpha = 0.1f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable(onClick = vm::dismiss),
            ) {
                Text(err, color = colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }
        state.notice?.let { msg ->
            Surface(
                color = colors.accentSoft,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable(onClick = vm::dismiss),
            ) {
                Text(msg, color = colors.accent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }

        if (state.section == StarsAdminSection.WITHDRAWALS) {
            val wList = state.withdrawals
            if (wList == null) {
                TalkoraLoadingListSkeleton(rows = 4, modifier = Modifier.padding(vertical = 8.dp))
            } else if (wList.isEmpty()) {
                Text(
                    text = "No eSewa withdrawal requests here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                ) {
                    items(wList, key = { it.id }) { wd ->
                        val esewaGreen = Color(0xFF60BB46)
                        Surface(
                            color = colors.surfaceElevated,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(0.75.dp, colors.divider),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TalkoraAvatar(name = wd.person.name, photo = wd.person.photo, size = 40.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(wd.person.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                                        Text("@${wd.person.username} · ${wd.created.fmt()}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    }
                                    Surface(shape = CircleShape, color = StarGold.copy(alpha = 0.18f)) {
                                        Text(
                                            text = "${wd.stars} ★",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = StarGoldDeep,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Gross ${wd.currency} ${fmtAmount(wd.grossAmount)} · Tx -${fmtAmount(wd.txFee)} · Tax -${fmtAmount(wd.taxAmount)} · Platform -${fmtAmount(wd.platformFee)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                                Text(
                                    text = "Send to eSewa: ${wd.currency} ${fmtAmount(wd.netAmount)} (${wd.status})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = esewaGreen,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                wd.esewaNote?.let {
                                    Text("eSewa note: $it", style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.padding(top = 2.dp))
                                }
                                wd.billNo?.let {
                                    Text("Bill #$it${wd.esewaRef?.let { ref -> " · Ref $ref" }.orEmpty()}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                }
                                wd.reason?.let {
                                    Text("Reason: $it", style = MaterialTheme.typography.bodySmall, color = colors.destructive)
                                }
                                Spacer(Modifier.height(8.dp))
                                Surface(color = Color.White, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                    AsyncImage(
                                        model = wd.qr,
                                        contentDescription = "User eSewa QR",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 200.dp)
                                            .padding(8.dp)
                                            .clickable { bigReceipt = wd.qr },
                                    )
                                }
                                Text("Tap QR to enlarge & scan in eSewa", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.padding(top = 3.dp))
                                if (wd.status == "pending") {
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { payoutRefText = ""; payWithdrawPrompt = wd },
                                            enabled = !state.busy,
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(containerColor = esewaGreen, contentColor = Color.White),
                                            modifier = Modifier.weight(1.4f),
                                        ) {
                                            Text("Mark Paid & Send Bill", maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = { rejectWithdrawReason = ""; rejectWithdrawPrompt = wd },
                                            enabled = !state.busy,
                                            shape = CircleShape,
                                            modifier = Modifier.weight(0.9f),
                                        ) { Text("Reject", color = colors.destructive) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
        val list = state.items
        if (list == null) {
            TalkoraLoadingListSkeleton(rows = 4, modifier = Modifier.padding(vertical = 8.dp))
        } else if (list.isEmpty()) {
            Text(
                text = "No Star top-up requests here.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(24.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            ) {
                items(list, key = { it.id }) { req ->
                    Surface(
                        color = colors.surfaceElevated,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.75.dp, colors.divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TalkoraAvatar(name = req.person.name, photo = req.person.photo, size = 40.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(req.person.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                                    Text("@${req.person.username} · ${req.submitted.fmt()}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                                Surface(shape = CircleShape, color = StarGold.copy(alpha = 0.18f)) {
                                    Text(
                                        text = "${req.stars} ★",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = StarGoldDeep,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Pack: ${req.packId} · ${req.currency} ${fmtAmount(req.amount)} · Status: ${req.status}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            req.reason?.let {
                                Text("Note: $it", style = MaterialTheme.typography.bodySmall, color = colors.destructive)
                            }
                            req.receipts.forEach { r ->
                                Spacer(Modifier.height(8.dp))
                                val isPdf = r.file.path.endsWith(".pdf", ignoreCase = true)
                                if (isPdf) {
                                    OutlinedButton(
                                        onClick = {
                                            vm.openReceipt(r.file) { uri ->
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                                    )
                                                }
                                            }
                                        },
                                        shape = CircleShape,
                                    ) { Text("Open PDF receipt") }
                                } else {
                                    AsyncImage(
                                        model = r.file,
                                        contentDescription = "Payment receipt",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 200.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { bigReceipt = r.file },
                                    )
                                }
                                val meta = listOfNotNull(
                                    r.transactionId?.let { "TX: $it" },
                                    r.amount?.let { "Paid: ${fmtAmount(it)}" },
                                    r.note,
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(meta, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                            if (req.status in setOf("pending", "needs_more", "awaiting_payment")) {
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { confirmApprove = req },
                                        enabled = !state.busy && req.receipts.isNotEmpty(),
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(containerColor = StarEmerald, contentColor = Color.White),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Approve +${req.stars}★", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { reasonText = ""; reasonPrompt = req to "more" },
                                        enabled = !state.busy,
                                        shape = CircleShape,
                                    ) { Text("More") }
                                    OutlinedButton(
                                        onClick = { reasonText = ""; reasonPrompt = req to "reject" },
                                        enabled = !state.busy,
                                        shape = CircleShape,
                                    ) { Text("Reject", color = colors.destructive) }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    payWithdrawPrompt?.let { wd ->
        AlertDialog(
            onDismissRequest = { payWithdrawPrompt = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Confirm eSewa payout & send bill", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Confirm only after sending ${wd.currency} ${fmtAmount(wd.netAmount)} to @${wd.person.username}'s eSewa QR. Relay will generate & deliver the official Payout Bill in chat and Wallet.",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = payoutRefText,
                        onValueChange = { payoutRefText = it.take(80) },
                        label = { Text("eSewa Reference ID (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        val id = wd.id
                        val ref = payoutRefText.trim().ifEmpty { null }
                        payWithdrawPrompt = null
                        vm.decideWithdrawal(id, "approve", ref, null)
                    },
                ) { Text("Paid · Send Bill", color = Color(0xFF60BB46), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { payWithdrawPrompt = null }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }

    rejectWithdrawPrompt?.let { wd ->
        AlertDialog(
            onDismissRequest = { rejectWithdrawPrompt = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Reject & refund ${wd.stars} ★?", color = colors.textPrimary) },
            text = {
                OutlinedTextField(
                    value = rejectWithdrawReason,
                    onValueChange = { rejectWithdrawReason = it.take(500) },
                    label = { Text("Reason shown to @${wd.person.username}") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = rejectWithdrawReason.isNotBlank() && !state.busy,
                    onClick = {
                        val id = wd.id
                        val r = rejectWithdrawReason
                        rejectWithdrawPrompt = null
                        vm.decideWithdrawal(id, "reject", null, r)
                    },
                ) { Text("Reject & Refund", color = colors.destructive, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { rejectWithdrawPrompt = null }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }

    confirmApprove?.let { req ->
        AlertDialog(
            onDismissRequest = { confirmApprove = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Confirm payment & credit ${req.stars} ★?", color = colors.textPrimary) },
            text = {
                Text(
                    "Only approve after confirming you received ${req.currency} ${fmtAmount(req.amount)} from @${req.person.username}. This immediately adds ${req.stars} ★ Stars to their wallet.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        val id = req.id
                        confirmApprove = null
                        vm.decide(id, "approve", null)
                    },
                ) { Text("Verify & Credit", color = StarEmerald, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmApprove = null }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }

    reasonPrompt?.let { (req, decision) ->
        AlertDialog(
            onDismissRequest = { reasonPrompt = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (decision == "reject") "Reject Star top-up" else "Ask for clearer receipt", color = colors.textPrimary) },
            text = {
                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it.take(500) },
                    label = { Text("Reason shown to @${req.person.username}") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = reasonText.isNotBlank() && !state.busy,
                    onClick = {
                        val id = req.id
                        val r = reasonText
                        reasonPrompt = null
                        vm.decide(id, decision, r)
                    },
                ) { Text("Send", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { reasonPrompt = null }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }

    if (grantOpen) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) grantOpen = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Grant Stars (audited)", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.error?.let { err ->
                        Text(err, color = colors.destructive, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = grantUser,
                        onValueChange = { grantUser = it.removePrefix("@").take(30) },
                        label = { Text("Username") },
                        enabled = !state.busy,
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = grantStars,
                        onValueChange = { grantStars = it.filter(Char::isDigit).take(6) },
                        label = { Text("Stars amount") },
                        enabled = !state.busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = grantReason,
                        onValueChange = { grantReason = it.take(200) },
                        label = { Text("Reason (e.g. Manual eSewa top-up)") },
                        enabled = !state.busy,
                    )
                }
            },
            confirmButton = {
                val amount = grantStars.toLongOrNull() ?: 0L
                TextButton(
                    enabled = grantUser.trim().length >= 3 && amount > 0 && grantReason.isNotBlank() && !state.busy,
                    onClick = {
                        vm.grant(grantUser, amount, grantReason) {
                            grantOpen = false
                            grantUser = ""
                            grantReason = ""
                        }
                    },
                ) {
                    if (state.busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    else Text("Credit +$amount ★", color = StarEmerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(enabled = !state.busy, onClick = { grantOpen = false }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }

    bigReceipt?.let { ref ->
        Dialog(onDismissRequest = { bigReceipt = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
                Box {
                    AsyncImage(
                        model = ref,
                        contentDescription = "Receipt / QR",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                            .clickable { bigReceipt = null },
                    )
                }
            }
        }
    }
}
