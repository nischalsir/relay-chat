package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.util.UUID

/** Badges for the preview: Relay is official and Asha is verified. */
class InMemoryBadges : Badges {
    private val known = MutableStateFlow(
        mapOf(UserId(RELAY_USER_ID) to Badge(official = true, verified = false), UserId("u1") to Badge(official = false, verified = true)),
    )
    override val all: StateFlow<Map<UserId, Badge>> = known.asStateFlow()
    override fun want(users: Collection<UserId>) = Unit
    override suspend fun refresh(users: Collection<UserId>) = Unit
    fun set(user: UserId, verified: Boolean) = known.update { it + (user to Badge(official = user.value == RELAY_USER_ID, verified = verified)) }
}

/** Relay for the preview: sample requests, threads, announcements and FAQ, kept in memory. The preview's account is an admin. */
class InMemoryRelay(private val b: InMemoryBackend, private val badges: InMemoryBadges) : RelayService, RelayAdmin {
    private val chat = b.conversationIdFor(UserId(RELAY_USER_ID))
    private val _info = MutableStateFlow<RelayInfo?>(
        RelayInfo(
            conversation = chat,
            verified = false,
            admin = true,
            verificationOpen = true,
            request = null,
            pinned = null,
            announcementPushes = true,
            updatePushes = true,
            trialEligible = true,
            trialUsed = false,
            fee = 500.0,
            currency = "NPR",
        ),
    )
    override val info: StateFlow<RelayInfo?> = _info.asStateFlow()

    private var settings = RelaySettings(
        fee = 500.0, currency = "NPR", method = "eSewa", note = "Write your username in the payment remarks.", qr = null,
        requirements = listOf("A real profile photo", "Your account is at least a week old"), waitMinutes = 60, allowResubmit = true,
        githubRepo = "nischalsir/relay-chat", features = RelaySettings.FEATURES.associateWith { true }, texts = emptyMap(),
        relayBio = "The official Relay account: updates, help and verification.",
    )
    private fun person(p: Profile) = AdminPerson(p.id, p.username, p.displayName, p.photo, badges.all.value[p.id]?.verified == true)
    private val requests = MutableStateFlow(
        listOf(
            AdminRequest(
                "r1", person(b.people[1]), Instant.now().minusSeconds(86_400 * 40), "pending", 500.0, "NPR", Instant.now().minusSeconds(7_200),
                Instant.now().minusSeconds(3_600), null, null,
                listOf(AdminReceipt(MediaRef("sample/receipt.jpg"), "0ABC12XYZ", 500.0, "Paid from my sister's account", Instant.now().minusSeconds(3_600))),
            ),
            AdminRequest("r2", person(b.people[3]), Instant.now().minusSeconds(86_400 * 3), "awaiting_payment", 500.0, "NPR", Instant.now().minusSeconds(600), null, null, null, emptyList()),
        ),
    )
    private val announcementList = MutableStateFlow(
        listOf(
            AdminAnnouncement("a1", AnnouncementDraft("Planned maintenance", "Relay will be down for about 10 minutes tonight at 11pm.", "maintenance", pinned = true),
                "sent", null, Instant.now().minusSeconds(200), "admin", 4),
        ),
    )
    private val faqData = MutableStateFlow(
        Faq(
            listOf(FaqCategory("c1", "Messages", 1), FaqCategory("c2", "Verification", 2)),
            listOf(
                FaqEntry("f1", "c1", "How do I send photos?", "Tap the paperclip next to the message box, then Gallery.", listOf("photo", "picture"), true, 1, 12),
                FaqEntry("f2", "c2", "How do I verify my account?", "Type \"verify\" here.", listOf("verify", "badge"), true, 1, 5),
            ),
        ),
    )
    private val adminList = MutableStateFlow(listOf(AdminMember(b.me.id, b.me.username, b.me.displayName, owner = true)))
    private val ticketList = MutableStateFlow(
        listOf(AdminTicket("t1", 1, person(b.people[2]), "bug", "Voice messages stop after a minute.", "open", Instant.now().minusSeconds(5_000))),
    )

    override suspend fun refresh(): AppResult<RelayInfo> = AppResult.Success(_info.value!!)

    override suspend fun claimTrial(): AppResult<Unit> {
        val current = _info.value
        if (current?.verified == true) return AppResult.Failure(AppError.InvalidInput("alreadyVerified"))
        if (current?.trialUsed == true) return AppResult.Failure(AppError.InvalidInput("trialAlreadyUsed"))
        val now = Instant.now()
        val until = now.plusSeconds(30L * 86_400L)
        _info.update { it?.copy(verified = true, verifiedAt = now, verifiedUntil = until, trialEligible = false, trialUsed = true) }
        badges.set(b.me.id, true)
        say(OfficialMessage(OfficialKind.VERIFICATION, "Welcome to Relay Verified! Your 1-month free trial is active.", verification = VerificationCard(VerificationStage.APPROVED, null)))
        return ok
    }

    override suspend fun startVerification(): AppResult<Unit> {
        val id = UUID.randomUUID().toString()
        _info.update { it?.copy(request = VerificationRequest(id, "awaiting_payment", null)) }
        say(OfficialMessage(OfficialKind.VERIFICATION, "To get verified, pay the fee and send the receipt here.",
            verification = VerificationCard(VerificationStage.PAYMENT, id, "500", "NPR", "eSewa", settings.note, null, settings.requirements)))
        return ok
    }

    override suspend fun submitReceipt(request: String, file: Uri, transactionId: String?, amount: Double?, note: String?): AppResult<Unit> {
        _info.update { it?.copy(request = VerificationRequest(request, "pending", null)) }
        say(OfficialMessage(OfficialKind.VERIFICATION, "Thanks! The Relay team will check your receipt, usually within an hour.",
            verification = VerificationCard(VerificationStage.RECEIVED, request)))
        return ok
    }

    override suspend fun cancelVerification(request: String): AppResult<Unit> {
        _info.update { it?.copy(request = null) }
        say(OfficialMessage(OfficialKind.VERIFICATION, "Your verification request was cancelled.", verification = VerificationCard(VerificationStage.CANCELLED, request)))
        return ok
    }

    override suspend fun setPushes(announcements: Boolean?, updates: Boolean?): AppResult<Unit> {
        _info.update { it?.copy(announcementPushes = announcements ?: it.announcementPushes, updatePushes = updates ?: it.updatePushes) }
        return ok
    }

    private fun say(m: OfficialMessage) = b.add(chat, b.message(UserId(RELAY_USER_ID), MessageContent.Official(m)))

    override suspend fun overview(): AppResult<AdminOverview> = AppResult.Success(
        AdminOverview(
            users = b.people.size, verified = badges.all.value.values.count { it.verified },
            pending = requests.value.count { it.status == "pending" }, awaitingPayment = requests.value.count { it.status == "awaiting_payment" },
            rejected = requests.value.count { it.status == "rejected" }, waiting = 1, openTickets = ticketList.value.count { it.status == "open" },
            owner = true,
            announcements = announcementList.value.map { AdminActivity(it.sentAt, it.draft.title, it.status) },
            activity = listOf(AdminActivity(Instant.now().minusSeconds(3_600), "receipt submitted", "ben_t")),
        ),
    )

    override suspend fun requests(status: String?) = AppResult.Success(requests.value.filter { status == null || it.status == status })
    override suspend fun history(user: UserId) = AppResult.Success(
        listOf(AdminHistoryEntry(Instant.now().minusSeconds(3_600), "receipt submitted", null, "Transaction 0ABC12XYZ")),
    )

    override suspend fun decide(request: String, decision: String, reason: String?): AppResult<Unit> {
        val r = requests.value.firstOrNull { it.id == request } ?: return fail(AppError.NotFound)
        if (r.status != "pending") return fail(AppError.InvalidInput("alreadyDecided"))
        if (decision != "approve" && reason.isNullOrBlank()) return fail(AppError.InvalidInput("reasonNeeded"))
        val status = when (decision) { "approve" -> "approved"; "reject" -> "rejected"; else -> "needs_more" }
        requests.update { all -> all.map { if (it.id == request) it.copy(status = status, reason = reason, decided = Instant.now()) else it } }
        if (decision == "approve") badges.set(r.person.id, true)
        return ok
    }

    override suspend fun note(request: String?, user: UserId?, note: String) = ok
    override suspend fun setVerified(user: UserId, verified: Boolean, reason: String?): AppResult<Unit> { badges.set(user, verified); return ok }

    override suspend fun inbox(filter: String) = AppResult.Success(
        listOf(AdminThread(person(b.people[0]), manual = false, waiting = true, assignedTo = null, at = Instant.now().minusSeconds(300), last = "Can I change my username?", openTickets = 0)),
    )

    override suspend fun thread(user: UserId) = AppResult.Success(
        listOf(
            AdminThreadMessage("m2", 2, true, "I couldn't find an answer to that. I've passed your message to the Relay team.", OfficialKind.AUTO, Instant.now().minusSeconds(290), false),
            AdminThreadMessage("m1", 1, false, "Can I change my username?", null, Instant.now().minusSeconds(300), false),
        ),
    )

    override suspend fun reply(user: UserId, text: String) = ok
    override suspend fun threadState(user: UserId, manual: Boolean?, resolve: Boolean, assignTo: UserId?) = ok
    override suspend fun tickets(status: String?) = AppResult.Success(ticketList.value.filter { status == null || it.status == status })
    override suspend fun ticketStatus(ticket: String, status: String): AppResult<Unit> {
        ticketList.update { all -> all.map { if (it.id == ticket) it.copy(status = status) else it } }
        return ok
    }

    override suspend fun announcements() = AppResult.Success(announcementList.value)
    override suspend fun saveAnnouncement(id: String?, draft: AnnouncementDraft): AppResult<String> {
        if (draft.title.isBlank() || draft.body.isBlank()) return fail(AppError.InvalidInput("text"))
        val key = id ?: UUID.randomUUID().toString()
        announcementList.update { all ->
            if (all.any { it.id == key }) all.map { if (it.id == key) it.copy(draft = draft) else it }
            else listOf(AdminAnnouncement(key, draft, "draft", null, null, "admin", 0)) + all
        }
        return AppResult.Success(key)
    }

    override suspend fun sendAnnouncement(id: String, at: Instant?): AppResult<Unit> {
        val a = announcementList.value.firstOrNull { it.id == id } ?: return fail(AppError.NotFound)
        announcementList.update { all -> all.map { if (it.id == id) it.copy(status = if (at == null) "sent" else "scheduled", sendAt = at, sentAt = if (at == null) Instant.now() else null) else it } }
        if (at == null) say(OfficialMessage(OfficialKind.ANNOUNCEMENT, a.draft.body, a.draft.title, announcement = AnnouncementCard(id, a.draft.category, link = a.draft.link.ifBlank { null }, pinned = a.draft.pinned)))
        return ok
    }

    override suspend fun removeAnnouncement(id: String, delete: Boolean): AppResult<Unit> {
        announcementList.update { all -> if (delete) all.filterNot { it.id == id } else all.map { if (it.id == id) it.copy(status = "archived") else it } }
        return ok
    }

    override suspend fun faq() = AppResult.Success(faqData.value)
    override suspend fun saveFaq(entry: FaqEntry): AppResult<String> {
        if (entry.question.isBlank() || entry.answer.isBlank()) return fail(AppError.InvalidInput("invalidFaq"))
        val key = entry.id ?: UUID.randomUUID().toString()
        faqData.update { f -> f.copy(entries = f.entries.filterNot { it.id == key } + entry.copy(id = key)) }
        return AppResult.Success(key)
    }
    override suspend fun deleteFaq(id: String): AppResult<Unit> { faqData.update { f -> f.copy(entries = f.entries.filterNot { it.id == id }) }; return ok }
    override suspend fun saveCategory(id: String?, name: String, position: Int): AppResult<String> {
        val key = id ?: UUID.randomUUID().toString()
        faqData.update { f -> f.copy(categories = f.categories.filterNot { it.id == key } + FaqCategory(key, name, position)) }
        return AppResult.Success(key)
    }
    override suspend fun deleteCategory(id: String): AppResult<Unit> {
        faqData.update { f -> f.copy(categories = f.categories.filterNot { it.id == id }, entries = f.entries.map { if (it.category == id) it.copy(category = null) else it }) }
        return ok
    }

    override suspend fun settings() = AppResult.Success(settings)
    override suspend fun saveSettings(settings: RelaySettings): AppResult<Unit> {
        if ((settings.fee ?: 1.0) <= 0) return fail(AppError.InvalidInput("invalidFee"))
        this.settings = settings
        return ok
    }
    override suspend fun saveRelayProfile(bio: String?, avatar: String?): AppResult<Unit> {
        if (bio != null) settings = settings.copy(relayBio = bio)
        return ok
    }
    override suspend fun upload(kind: RelayUpload, file: Uri): AppResult<String> = AppResult.Success("sample/${UUID.randomUUID()}.jpg")

    override suspend fun admins() = AppResult.Success(adminList.value)
    override suspend fun setAdmin(username: String, role: String?): AppResult<Unit> {
        val p = b.people.firstOrNull { it.username == username.removePrefix("@") } ?: return fail(AppError.NotFound)
        adminList.update { all -> all.filterNot { it.id == p.id } + listOfNotNull(role?.let { AdminMember(p.id, p.username, p.displayName, it == "owner") }) }
        return ok
    }
}
