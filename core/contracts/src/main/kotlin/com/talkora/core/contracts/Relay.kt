package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * Relay, the app's own account: announcements, automatic answers, support and verification, in an ordinary chat that
 * every person has. Its chat is not end-to-end encrypted, so it can answer; the app says so. Only the server writes as
 * Relay, so a message is official only when it arrives as [MessageContent.Official].
 */
const val RELAY_USER_ID = "7e1a7000-0000-4000-8000-000000000001"

val UserId.isRelay: Boolean get() = value == RELAY_USER_ID

/** Set by the server only: Relay's own mark, and accounts the Relay team verified. */
data class Badge(
    val official: Boolean,
    val verified: Boolean,
    /** The glow ring colour a verified person chose; null means the default blue. */
    val ring: String? = null,
)

/** Badges are public. Ask for the people on screen; the answers are kept for a while. */
interface Badges {
    val all: StateFlow<Map<UserId, Badge>>
    fun want(users: Collection<UserId>)
    /** Asks again, for someone whose badge may have changed. */
    suspend fun refresh(users: Collection<UserId>)
    /** Verified only: my glow ring colour, which everyone sees. */
    suspend fun setMyRing(me: UserId, ring: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
}

enum class OfficialKind {
    /** Relay answered by itself. */
    AUTO,
    /** Answered by Relay AI. */
    AI,
    /** Written by someone on the Relay team. */
    ADMIN,
    ANNOUNCEMENT,
    SYSTEM,
    VERIFICATION,
    TOPUP,
    WITHDRAW,
}

enum class VerificationStage { PAYMENT, MORE, RECEIVED, PENDING, APPROVED, REJECTED, CANCELLED, REMOVED }

data class OfficialMessage(
    val kind: OfficialKind,
    val text: String,
    val title: String? = null,
    /** Quick replies: tapping one sends its words. */
    val chips: List<String> = emptyList(),
    val verification: VerificationCard? = null,
    val topup: TopupCard? = null,
    val withdraw: WithdrawCard? = null,
    val announcement: AnnouncementCard? = null,
    val ticket: Long? = null,
    /** Relay asks for a phone number: the app shows a box to type it in. */
    val phoneAsk: Boolean = false,
    /** Screenshots of the steps Relay AI's answer talks about, in order. */
    val steps: List<GuideStep> = emptyList(),
)

/** One screenshot of a how-to guide, with the words under it. */
data class GuideStep(val image: MediaRef, val caption: String)

data class WithdrawCard(
    val stage: VerificationStage,
    val request: String?,
    val billNo: String? = null,
    val stars: Long = 0L,
    val method: String = "eSewa",
    val currency: String = "NPR",
    val gross: Double = 0.0,
    val txFee: Double = 0.0,
    val taxAmount: Double = 0.0,
    val platformFee: Double = 0.0,
    val netAmount: Double = 0.0,
    val qr: MediaRef? = null,
    val esewaRef: String? = null,
    val esewaNote: String? = null,
    val reason: String? = null,
    val paidAt: Instant? = null,
)

data class TopupCard(
    val stage: VerificationStage,
    val request: String?,
    val stars: Long = 0L,
    val fee: String? = null,
    val currency: String? = null,
    val method: String? = null,
    val note: String? = null,
    val qr: MediaRef? = null,
    val requirements: List<String> = emptyList(),
    val receipt: MediaRef? = null,
    val reason: String? = null,
)

data class VerificationCard(
    val stage: VerificationStage,
    val request: String?,
    val fee: String? = null,
    val currency: String? = null,
    val method: String? = null,
    val note: String? = null,
    val qr: MediaRef? = null,
    val requirements: List<String> = emptyList(),
    val receipt: MediaRef? = null,
    val reason: String? = null,
)

data class AnnouncementCard(
    val id: String,
    val category: String,
    val image: MediaRef? = null,
    val video: MediaRef? = null,
    val link: String? = null,
    val pinned: Boolean = false,
)

data class VerificationRequest(val id: String, val status: String, val reason: String?)

data class RelayInfo(
    val conversation: ConversationId?,
    val verified: Boolean,
    val admin: Boolean,
    val verificationOpen: Boolean,
    val request: VerificationRequest?,
    /** The pinned announcement in my Relay chat. */
    val pinned: MessageId?,
    val announcementPushes: Boolean,
    val updatePushes: Boolean,
    val verifiedAt: Instant? = null,
    val verifiedUntil: Instant? = null,
    /** The paid plan (1, 3 or 12 months) behind an active badge; null for a free trial or a granted badge. */
    val planMonths: Int? = null,
    val trialEligible: Boolean = false,
    val trialUsed: Boolean = false,
    val fee: Double? = null,
    val currency: String = "NPR",
    val stars: Long = 0L,
    val openTopup: StarTopupSummary? = null,
)

/** What a person does with Relay besides writing to it. */
interface RelayService {
    val info: StateFlow<RelayInfo?>
    suspend fun refresh(): AppResult<RelayInfo>
    suspend fun claimTrial(): AppResult<Unit> = AppResult.Success(Unit)
    suspend fun startVerification(): AppResult<Unit>
    /** Starts a paid Relay Verified plan: 1, 3 or 12 months, paid in Relay chat. */
    suspend fun startVerificationPlan(months: Int): AppResult<Unit> = startVerification()
    /** Uploads the receipt privately (only the Relay team can see it) and hands it in. */
    suspend fun submitReceipt(request: String, file: Uri, transactionId: String?, amount: Double?, note: String?): AppResult<Unit>
    suspend fun cancelVerification(request: String): AppResult<Unit>
    suspend fun setPushes(announcements: Boolean? = null, updates: Boolean? = null): AppResult<Unit>
}

// Admin -------------------------------------------------------------------------------------------------

/** A part of Relay admin an owner can give or take away; [key] is the server's name for it. */
enum class AdminSection(val key: String, val label: String) {
    STARS("stars", "Stars"), VERIFICATION("verification", "Verification"), INBOX("inbox", "Inbox"),
    TICKETS("tickets", "Tickets"), CHANNELS("channels", "Channels"), ANNOUNCEMENTS("announcements", "Announcements"),
    FESTIVALS("festivals", "Festivals"), PACKS("packs", "Packs"), FAQ("faq", "FAQ"), SETTINGS("settings", "Settings");

    companion object {
        /** Null stays null (everything); keys this app doesn't know are dropped. */
        fun parse(keys: List<String>?): Set<AdminSection>? = keys?.mapNotNull { k -> entries.firstOrNull { it.key == k } }?.toSet()
    }
}

/** Counts are null for sections the admin can't use. */
data class AdminOverview(
    val users: Int,
    val verified: Int,
    val pending: Int?,
    val awaitingPayment: Int?,
    val rejected: Int?,
    val waiting: Int?,
    val openTickets: Int?,
    val owner: Boolean,
    val announcements: List<AdminActivity>,
    val activity: List<AdminActivity>,
    val starRequests: Int? = null,
    val channelRequests: Int? = null,
    val sections: Set<AdminSection> = AdminSection.entries.toSet(),
)

data class AdminActivity(val at: Instant?, val title: String, val detail: String)

data class AdminPerson(val id: UserId, val username: String, val name: String, val photo: MediaRef?, val verified: Boolean)

data class AdminReceipt(val file: MediaRef, val transactionId: String?, val amount: Double?, val note: String?, val at: Instant?)

data class AdminRequest(
    val id: String,
    val person: AdminPerson,
    val joined: Instant?,
    val status: String,
    val fee: Double?,
    val currency: String?,
    val created: Instant?,
    val submitted: Instant?,
    val decided: Instant?,
    val reason: String?,
    val receipts: List<AdminReceipt>,
)

data class AdminHistoryEntry(val at: Instant?, val action: String, val by: String?, val detail: String?)

data class AdminThread(
    val person: AdminPerson,
    val manual: Boolean,
    val waiting: Boolean,
    val assignedTo: UserId?,
    val at: Instant?,
    val last: String?,
    val openTickets: Int,
)

data class AdminThreadMessage(
    val id: String,
    val seq: Long,
    val fromRelay: Boolean,
    val text: String?,
    val kind: OfficialKind?,
    val at: Instant?,
    val deleted: Boolean,
)

data class AdminTicket(
    val id: String,
    val number: Long,
    val person: AdminPerson,
    val kind: String,
    val body: String,
    val status: String,
    val created: Instant?,
)

enum class Audience { ALL, VERIFIED, UNVERIFIED }

data class AnnouncementDraft(
    val title: String = "",
    val body: String = "",
    val category: String = "general",
    val link: String = "",
    val image: String? = null,
    val video: String? = null,
    val audience: Audience = Audience.ALL,
    val pinned: Boolean = false,
)

data class AdminAnnouncement(
    val id: String,
    val draft: AnnouncementDraft,
    val status: String,
    val sendAt: Instant?,
    val sentAt: Instant?,
    val source: String,
    val delivered: Int,
)

data class FaqCategory(val id: String, val name: String, val position: Int)
data class FaqEntry(
    val id: String?,
    val category: String?,
    val question: String,
    val answer: String,
    val keywords: List<String>,
    val published: Boolean,
    val position: Int,
    val hits: Int = 0,
)
data class Faq(val categories: List<FaqCategory>, val entries: List<FaqEntry>)

data class RelaySettings(
    val fee: Double?,
    val currency: String,
    val method: String,
    val note: String,
    val qr: String?,
    val requirements: List<String>,
    val waitMinutes: Int,
    val allowResubmit: Boolean,
    val githubRepo: String,
    val features: Map<String, Boolean>,
    val texts: Map<String, String>,
    val relayBio: String,
) {
    companion object {
        val FEATURES = listOf("auto_replies", "faq", "verification", "tickets", "welcome", "github")
        val TEXTS = listOf("verify_intro", "received", "still_waiting", "approved", "rejected", "more_info", "not_open", "unknown", "human", "menu")
    }
}

/** [sections] null means everything (always so for owners). */
data class AdminMember(val id: UserId, val username: String, val name: String, val owner: Boolean, val sections: Set<AdminSection>? = null)

enum class RelayUpload { QR, ANNOUNCEMENT, AVATAR }

/** The Relay team's tools. Every call is checked on the server; someone who isn't an admin gets an error. */
/** Relay AI's provider, as admins see it: the key itself never comes back, only its last characters. */
data class AiSettings(val keySet: Boolean, val keyHint: String?, val model: String, val baseUrl: String)

interface RelayAdmin {
    suspend fun overview(): AppResult<AdminOverview>
    suspend fun requests(status: String?): AppResult<List<AdminRequest>>
    suspend fun history(user: UserId): AppResult<List<AdminHistoryEntry>>
    /** [decision]: approve, reject or more. */
    suspend fun decide(request: String, decision: String, reason: String?): AppResult<Unit>
    suspend fun note(request: String?, user: UserId?, note: String): AppResult<Unit>
    suspend fun setVerified(user: UserId, verified: Boolean, reason: String?): AppResult<Unit>

    /** [filter]: waiting, mine, manual or all. */
    suspend fun inbox(filter: String): AppResult<List<AdminThread>>
    suspend fun thread(user: UserId): AppResult<List<AdminThreadMessage>>
    suspend fun reply(user: UserId, text: String): AppResult<Unit>
    suspend fun threadState(user: UserId, manual: Boolean? = null, resolve: Boolean = false, assignTo: UserId? = null): AppResult<Unit>

    suspend fun tickets(status: String?): AppResult<List<AdminTicket>>
    suspend fun ticketStatus(ticket: String, status: String): AppResult<Unit>

    suspend fun announcements(): AppResult<List<AdminAnnouncement>>
    /** New when [id] is null. Returns its id. */
    suspend fun saveAnnouncement(id: String?, draft: AnnouncementDraft): AppResult<String>
    /** Now when [at] is null. */
    suspend fun sendAnnouncement(id: String, at: Instant?): AppResult<Unit>
    suspend fun removeAnnouncement(id: String, delete: Boolean): AppResult<Unit>

    suspend fun faq(): AppResult<Faq>
    suspend fun saveFaq(entry: FaqEntry): AppResult<String>
    suspend fun deleteFaq(id: String): AppResult<Unit>
    suspend fun saveCategory(id: String?, name: String, position: Int): AppResult<String>
    suspend fun deleteCategory(id: String): AppResult<Unit>

    suspend fun settings(): AppResult<RelaySettings>
    suspend fun saveSettings(settings: RelaySettings): AppResult<Unit>
    suspend fun saveRelayProfile(bio: String?, avatar: String?): AppResult<Unit>
    /** Uploads a picture or video for Relay; returns its path. */
    suspend fun upload(kind: RelayUpload, file: Uri): AppResult<String>

    suspend fun admins(): AppResult<List<AdminMember>>
    /** [role]: owner, admin, or null to remove. Owners only. */
    suspend fun setAdmin(username: String, role: String?): AppResult<Unit>
    /** Owners only. Null gives everything. */
    suspend fun setSections(username: String, sections: Set<AdminSection>?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)

    suspend fun aiSettings(): AppResult<AiSettings> = AppResult.Failure(AppError.Unknown)
    /** Owners only. A null or blank [key] keeps the current key. */
    suspend fun saveAiSettings(key: String?, model: String?, baseUrl: String?): AppResult<AiSettings> = AppResult.Failure(AppError.Unknown)

    /** Every pack, published or not. */
    suspend fun packs(): AppResult<List<ContentPack>> = AppResult.Failure(AppError.Unknown)
    /**
     * Shrinks a picture for pack [packId] and uploads it into the pack's folder. Stickers become 512-pixel WebP
     * (a GIF stays as it is, so it keeps moving), wallpapers up to 1600 pixels.
     */
    suspend fun uploadPackFile(packId: String, kind: PackKind, file: Uri): AppResult<PackFile> = AppResult.Failure(AppError.Unknown)
    /** Creates or changes [pack] (its id is made on the phone). Returns its version. */
    suspend fun savePack(pack: ContentPack): AppResult<Int> = AppResult.Failure(AppError.Unknown)
    suspend fun publishPack(id: String, publish: Boolean): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Removes the pack and its files. Phones that have it remove it at their next check. */
    suspend fun deletePack(id: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** The event app icon every phone shows (christmas, newyear, festival), or null for the normal one. */
    suspend fun eventIcon(): AppResult<String?> = AppResult.Failure(AppError.Unknown)
    suspend fun setEventIcon(icon: String?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Every festival, in calendar order, with its greeting, day and switches. */
    suspend fun occasions(): AppResult<List<Occasion>> = AppResult.Failure(AppError.Unknown)
    /** Switches a festival on or off. Returns true when this sent its greeting. */
    suspend fun setOccasion(id: String, live: Boolean): AppResult<Boolean> = AppResult.Failure(AppError.Unknown)
    suspend fun saveOccasion(id: String, title: String, body: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Sets a festival's next day (null for none), whether it repeats yearly, and whether it greets by itself. */
    suspend fun planOccasion(id: String, nextAt: Long?, yearly: Boolean, auto: Boolean): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Sends the greeting to the admin alone, with their name in it. */
    suspend fun testOccasion(id: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Removes files of [packId] from storage that [keep] doesn't list, left behind by edits. */
    suspend fun tidyPackFiles(packId: String, keep: List<String>): AppResult<Unit> = AppResult.Success(Unit)
}
