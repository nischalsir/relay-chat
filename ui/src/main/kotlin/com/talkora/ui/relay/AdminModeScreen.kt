package com.talkora.ui.relay

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.SavedAccount
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.AppMode
import com.talkora.ui.profile.SwitchAccountSheet
import com.talkora.ui.theme.TalkoraTheme

/**
 * Relay admin as its own space: Home · Requests · Content · Team, showing only what this admin was given.
 * The title opens the switcher; Back returns to My account.
 */
@Composable
fun AdminModeScreen(
    vm: RelayAdminViewModel,
    modes: List<AppMode>,
    accounts: List<SavedAccount>,
    onMode: (AppMode) -> Unit,
    onBack: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val state by vm.state.collectAsStateWithLifecycle()
    val o = state.overview
    // Until Home has loaded, only Home: nothing is shown that the server may refuse.
    val space = adminSpace(o?.sections.orEmpty(), o?.owner == true)
    var bottom by rememberSaveable { mutableStateOf(AdminBottom.HOME) }
    var request by rememberSaveable { mutableStateOf<AdminSection?>(null) }
    var content by rememberSaveable { mutableStateOf<AdminSection?>(null) }
    var teamTab by rememberSaveable { mutableStateOf(AdminTab.ADMINS) }
    var switching by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(o) { if (o != null) bottom = keepBottom(bottom, space) }
    val requestNow = request?.takeIf { it in space.requests } ?: space.requests.firstOrNull()
    val contentNow = content?.takeIf { it in space.content } ?: space.content.firstOrNull()
    val teamTabs = buildList {
        if (o?.owner == true) add(AdminTab.ADMINS)
        if (AdminSection.SETTINGS in o?.sections.orEmpty()) add(AdminTab.SETTINGS)
    }
    val teamNow = teamTab.takeIf { it in teamTabs } ?: teamTabs.firstOrNull()
    val shown: AdminTab? = when (bottom) {
        AdminBottom.HOME -> AdminTab.OVERVIEW
        AdminBottom.REQUESTS -> requestNow?.let { AdminTab.valueOf(it.name) }
        AdminBottom.CONTENT -> contentNow?.let { AdminTab.valueOf(it.name) }
        AdminBottom.TEAM -> teamNow
    }
    LaunchedEffect(shown) {
        shown?.let { vm.refresh(it) }
        // Keeps the counts on the chips fresh after work in another section.
        if (shown != AdminTab.OVERVIEW) vm.refresh(AdminTab.OVERVIEW)
    }
    val context = LocalContext.current
    LaunchedEffect(state.notice) {
        state.notice?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show(); vm.dismiss() }
    }
    BackHandler(onBack = onBack)

    /** Home's tiles jump to their section. */
    fun go(tab: AdminTab) {
        val section = AdminSection.entries.firstOrNull { it.name == tab.name } ?: return
        when (section) {
            in space.requests -> { request = section; bottom = AdminBottom.REQUESTS }
            in space.content -> { content = section; bottom = AdminBottom.CONTENT }
            else -> Unit
        }
    }

    com.talkora.ui.components.GroupedPage {
        Column(Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(TalkoraIcons.Back, contentDescription = "Back to my account", tint = colors.textPrimary) }
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Switch") { switching = true }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Relay admin", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    Spacer(Modifier.width(4.dp))
                    Icon(TalkoraIcons.ChevronDown, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
                }
            }
            when (bottom) {
                AdminBottom.REQUESTS -> AdminNav(
                    tabs = space.requests.map { AdminTab.valueOf(it.name) }, current = shown ?: AdminTab.OVERVIEW,
                    badges = if (o == null) emptyMap() else space.requests.associate { AdminTab.valueOf(it.name) to requestCount(o, it) },
                    onPick = { t -> request = AdminSection.valueOf(t.name) },
                )
                AdminBottom.CONTENT -> AdminNav(
                    tabs = space.content.map { AdminTab.valueOf(it.name) }, current = shown ?: AdminTab.OVERVIEW,
                    badges = emptyMap(), onPick = { t -> content = AdminSection.valueOf(t.name) },
                )
                AdminBottom.TEAM -> if (teamTabs.size > 1) AdminNav(tabs = teamTabs, current = shown ?: AdminTab.ADMINS, badges = emptyMap(), onPick = { teamTab = it })
                AdminBottom.HOME -> Unit
            }
            AdminErrorBanner(state.error, vm::dismiss, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Box(Modifier.weight(1f)) {
                shown?.let { AdminTabContent(it, state, vm, ::go) }
            }
            HorizontalDivider(color = colors.divider)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                space.bottoms.forEach { b ->
                    val badge = if (b == AdminBottom.REQUESTS && o != null) space.requests.sumOf { requestCount(o, it) ?: 0 } else 0
                    BottomItem(b.label, b.icon(), chosen = b == bottom, badge = badge, modifier = Modifier.weight(1f)) { bottom = b }
                }
            }
        }
    }
    if (switching) {
        SwitchAccountSheet(
            accounts = accounts, canAddMore = false, onSwitchTo = {}, onAddAccount = {},
            onDismiss = { switching = false },
            modes = modes, current = AppMode.Admin, onMode = onMode, showAccounts = false,
        )
    }
}

private fun AdminBottom.icon(): ImageVector = when (this) {
    AdminBottom.HOME -> TalkoraIcons.Shield
    AdminBottom.REQUESTS -> TalkoraIcons.ChatBubble
    AdminBottom.CONTENT -> TalkoraIcons.Edit
    AdminBottom.TEAM -> TalkoraIcons.Friends
}

@Composable
private fun BottomItem(label: String, icon: ImageVector, chosen: Boolean, badge: Int, modifier: Modifier, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val tint = if (chosen) colors.accent else colors.textSecondary
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = label, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).padding(start = 18.dp)) { CountBadge(badge, onAccent = false) }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, color = tint)
    }
}
