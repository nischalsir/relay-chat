package com.talkora.ui.relay

import com.talkora.core.contracts.AdminOverview
import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.Profile

/** Admin mode's bottom bar. */
enum class AdminBottom(val label: String) { HOME("Home"), REQUESTS("Requests"), CONTENT("Content"), TEAM("Team") }

/** What one admin sees in admin mode, from the sections the owner gave them. */
data class AdminSpace(
    val bottoms: List<AdminBottom>,
    val requests: List<AdminSection>,
    val content: List<AdminSection>,
    /** Home's "needs you" tiles. */
    val tiles: List<AdminSection>,
)

private val REQUESTS = listOf(AdminSection.INBOX, AdminSection.TICKETS, AdminSection.CHANNELS, AdminSection.VERIFICATION)
private val CONTENT = listOf(AdminSection.ANNOUNCEMENTS, AdminSection.FESTIVALS, AdminSection.PACKS, AdminSection.FAQ)
private val TILES = listOf(AdminSection.INBOX, AdminSection.TICKETS, AdminSection.CHANNELS)

fun adminSpace(sections: Set<AdminSection>, owner: Boolean): AdminSpace {
    val requests = REQUESTS.filter { it in sections }
    val content = CONTENT.filter { it in sections }
    return AdminSpace(
        bottoms = buildList {
            add(AdminBottom.HOME)
            if (requests.isNotEmpty()) add(AdminBottom.REQUESTS)
            if (content.isNotEmpty()) add(AdminBottom.CONTENT)
            if (owner || AdminSection.SETTINGS in sections) add(AdminBottom.TEAM)
        },
        requests = requests,
        content = content,
        tiles = TILES.filter { it in sections },
    )
}

/** How many wait in a request section; null for sections that aren't requests or that the admin can't see. */
fun requestCount(o: AdminOverview, s: AdminSection): Int? = when (s) {
    AdminSection.INBOX -> o.waiting
    AdminSection.TICKETS -> o.openTickets
    AdminSection.CHANNELS -> o.channelRequests
    else -> null
}

/** People search leaves me out; an admin can badge their own account too. */
fun withMe(query: String, me: Profile?, found: List<Profile>): List<Profile> =
    if (me != null && me.username.startsWith(query, ignoreCase = true) && found.none { it.id == me.id }) listOf(me) + found else found

/** Stays where you are unless that part was taken away. */
fun keepBottom(current: AdminBottom, space: AdminSpace): AdminBottom = if (current in space.bottoms) current else AdminBottom.HOME
