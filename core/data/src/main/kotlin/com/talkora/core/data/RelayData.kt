package com.talkora.core.data

import android.content.Context
import android.net.Uri
import com.talkora.core.contracts.AdminActivity
import com.talkora.core.contracts.AiSettings
import com.talkora.core.contracts.AdminAnnouncement
import com.talkora.core.contracts.AdminHistoryEntry
import com.talkora.core.contracts.AdminMember
import com.talkora.core.contracts.AdminOverview
import com.talkora.core.contracts.AdminPerson
import com.talkora.core.contracts.AdminReceipt
import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.AdminRequest
import com.talkora.core.contracts.AdminThread
import com.talkora.core.contracts.AdminThreadMessage
import com.talkora.core.contracts.AdminTicket
import com.talkora.core.contracts.AnnouncementCard
import com.talkora.core.contracts.AnnouncementDraft
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Audience
import com.talkora.core.contracts.Badge
import com.talkora.core.contracts.Badges
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Faq
import com.talkora.core.contracts.FaqCategory
import com.talkora.core.contracts.FaqEntry
import com.talkora.core.contracts.GuideStep
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.OfficialKind
import com.talkora.core.contracts.OfficialMessage
import com.talkora.core.contracts.RELAY_USER_ID
import com.talkora.core.contracts.RelayAdmin
import com.talkora.core.contracts.RelayInfo
import com.talkora.core.contracts.RelayService
import com.talkora.core.contracts.RelaySettings
import com.talkora.core.contracts.RelayUpload
import com.talkora.core.contracts.StarTopupSummary
import com.talkora.core.contracts.TopupCard
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.WithdrawCard
import com.talkora.core.contracts.VerificationCard
import com.talkora.core.contracts.VerificationRequest
import com.talkora.core.contracts.VerificationStage
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.OffsetDateTime

// Reading what the server sends ---------------------------------------------------------------------------

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
private fun JsonObject.bool(key: String): Boolean = str(key)?.toBooleanStrictOrNull() ?: false
private fun JsonObject.int(key: String): Int = str(key)?.toDoubleOrNull()?.toInt() ?: 0
private fun JsonObject.intOrNull(key: String): Int? = str(key)?.toDoubleOrNull()?.toInt()

/** Counts the admin can't see come back null; an older server sends no "sections", which means every one. */
internal fun parseOverview(o: JsonObject): AdminOverview = AdminOverview(
    users = o.int("users"), verified = o.int("verified"), pending = o.intOrNull("pending"),
    awaitingPayment = o.intOrNull("awaitingPayment"), rejected = o.intOrNull("rejected"), waiting = o.intOrNull("waiting"),
    openTickets = o.intOrNull("openTickets"), owner = o.str("role") == "owner",
    announcements = o.list("announcements").mapNotNull { it as? JsonObject }.map {
        AdminActivity(it.time("at"), it.str("title").orEmpty(), it.str("status").orEmpty())
    },
    activity = o.list("activity").mapNotNull { it as? JsonObject }.map {
        AdminActivity(it.time("at"), it.str("action").orEmpty(), listOfNotNull(it.str("by"), it.str("who")).joinToString(" → "))
    },
    starRequests = o.intOrNull("starRequests"), channelRequests = o.intOrNull("channelRequests"),
    sections = if (o["sections"] is JsonArray) AdminSection.parse(o.strings("sections")).orEmpty() else AdminSection.entries.toSet(),
)
private fun JsonObject.num(key: String): Double? = str(key)?.toDoubleOrNull()
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
private fun JsonObject.strings(key: String): List<String> = list(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.time(key: String): Instant? = str(key)?.let {
    runCatching { Instant.parse(it) }.getOrNull() ?: runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(it.replace(' ', 'T').let { s -> if (Regex("[+-]\\d\\d$").containsMatchIn(s)) "$s:00" else s }).toInstant() }.getOrNull()
}

/** A Relay message's payload. Anything unexpected still shows its words. */
internal fun officialOf(text: String?, payload: String?): OfficialMessage {
    val p = payload?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
    val kind = when (p.str("k")) {
        "ai" -> OfficialKind.AI
        "admin" -> OfficialKind.ADMIN
        "announcement" -> OfficialKind.ANNOUNCEMENT
        "verification" -> OfficialKind.VERIFICATION
        "topup" -> OfficialKind.TOPUP
        "withdraw" -> OfficialKind.WITHDRAW
        "system", "phone_ask", "phone_saved" -> OfficialKind.SYSTEM
        else -> OfficialKind.AUTO
    }
    val verification = if (kind == OfficialKind.VERIFICATION) {
        val stage = VerificationStage.entries.firstOrNull { it.name.equals(p.str("stage"), ignoreCase = true) } ?: VerificationStage.PENDING
        VerificationCard(
            stage = stage,
            request = p.str("request"),
            fee = p.str("fee")?.let { f -> f.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: f },
            currency = p.str("currency"),
            method = p.str("method"),
            note = p.str("note")?.takeIf { it.isNotBlank() },
            qr = p.str("qr")?.let { MediaRef("relay-files/$it") },
            requirements = p.strings("requirements"),
            receipt = p.str("receipt")?.let { MediaRef("relay-receipts/$it") },
            reason = p.str("reason"),
        )
    } else null
    val topup = if (kind == OfficialKind.TOPUP) {
        val stage = VerificationStage.entries.firstOrNull { it.name.equals(p.str("stage"), ignoreCase = true) } ?: VerificationStage.PENDING
        TopupCard(
            stage = stage,
            request = p.str("request"),
            stars = p.str("stars")?.toLongOrNull() ?: p.num("stars")?.toLong() ?: 0L,
            fee = p.str("fee")?.let { f -> f.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: f },
            currency = p.str("currency"),
            method = p.str("method"),
            note = p.str("note")?.takeIf { it.isNotBlank() },
            qr = p.str("qr")?.let { MediaRef("relay-files/$it") },
            requirements = p.strings("requirements"),
            receipt = p.str("receipt")?.let { MediaRef("relay-receipts/$it") },
            reason = p.str("reason"),
        )
    } else null
    val withdraw = if (kind == OfficialKind.WITHDRAW) {
        val stage = VerificationStage.entries.firstOrNull { it.name.equals(p.str("stage"), ignoreCase = true) } ?: VerificationStage.PENDING
        WithdrawCard(
            stage = stage,
            request = p.str("request"),
            billNo = p.str("billNo"),
            stars = p.str("stars")?.toLongOrNull() ?: p.num("stars")?.toLong() ?: 0L,
            method = p.str("method") ?: "eSewa",
            currency = p.str("currency") ?: "NPR",
            gross = p.num("gross") ?: 0.0,
            txFee = p.num("txFee") ?: 0.0,
            taxAmount = p.num("taxAmount") ?: 0.0,
            platformFee = p.num("platformFee") ?: 0.0,
            netAmount = p.num("netAmount") ?: 0.0,
            qr = p.str("qr")?.let { MediaRef("relay-receipts/$it") },
            esewaRef = p.str("esewaRef"),
            esewaNote = p.str("esewaNote"),
            reason = p.str("reason"),
            paidAt = p.time("paidAt"),
        )
    } else null
    val announcement = if (kind == OfficialKind.ANNOUNCEMENT) {
        AnnouncementCard(
            id = p.str("id").orEmpty(),
            category = p.str("category") ?: "general",
            image = p.str("image")?.let { MediaRef("relay-files/$it") },
            video = p.str("video")?.let { MediaRef("relay-files/$it") },
            link = p.str("link")?.takeIf { it.startsWith("https://") },
            pinned = p.bool("pinned"),
        )
    } else null
    // An announcement's words repeat its title and link; the card shows those on their own.
    val body = if (kind == OfficialKind.ANNOUNCEMENT) p.str("body") ?: text.orEmpty() else text.orEmpty()
    return OfficialMessage(
        kind = kind, text = body, title = p.str("title"), chips = p.strings("chips").take(6),
        verification = verification, topup = topup, withdraw = withdraw, announcement = announcement, ticket = p.str("ticket")?.toLongOrNull(),
        phoneAsk = p.str("k") == "phone_ask",
        steps = guideStepsOf(p),
    )
}

/** Only pictures from Relay's guides folder, as the server keeps them. */
private val GUIDE_PICTURE = Regex("^guides/[a-z0-9-]+/[0-9]+\\.(png|webp|jpg)$")

private fun guideStepsOf(p: JsonObject): List<GuideStep> =
    (p["steps"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val image = o.str("image")?.takeIf { GUIDE_PICTURE.matches(it) } ?: return@mapNotNull null
        GuideStep(MediaRef("relay-files/$image"), o.str("caption").orEmpty())
    }.take(8)

private suspend fun SupabaseClient.call(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
    awaitSession()
    return postgrest.rpc(name, buildJsonObject(arguments))
}

private fun PostgrestResult.json(): JsonElement = data.takeIf { it.isNotBlank() && it != "null" }?.let { Json.parseToJsonElement(it) } ?: JsonNull
private fun PostgrestResult.objects(): List<JsonObject> = (json() as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun PostgrestResult.obj(): JsonObject = json() as? JsonObject ?: JsonObject(emptyMap())

private fun JsonObjectBuilder.putOrNull(key: String, value: String?) = if (value == null) put(key, JsonNull) else put(key, value)

private fun personOf(o: JsonObject) = AdminPerson(
    id = UserId(o.str("user").orEmpty()),
    username = o.str("username").orEmpty(),
    name = o.str("name")?.ifBlank { null } ?: o.str("username").orEmpty(),
    photo = o.str("avatar")?.let { MediaRef("avatars/$it") },
    verified = o.bool("verified"),
)

// Badges ----------------------------------------------------------------------------------------------------

internal class SupabaseBadges internal constructor(
    private val scope: CoroutineScope,
    private val debounceMs: Long,
    private val saveRing: (suspend (String) -> AppResult<Unit>)? = null,
    private val fetchBatch: suspend (List<UserId>) -> AppResult<Map<UserId, Badge>>,
) : Badges {
    constructor(client: SupabaseClient, scope: CoroutineScope) : this(
        scope = scope,
        debounceMs = 250L,
        fetchBatch = { users ->
            attempt {
                buildMap {
                    for (part in users.chunked(400)) {
                        val rows = client.call("get_badges") { putJsonArray("ids") { part.forEach { add(JsonPrimitive(it.value)) } } }.objects()
                        rows.forEach { put(UserId(it.str("user_id").orEmpty()), Badge(it.bool("official"), it.bool("verified"))) }
                        // Ring colours are extra: a server without them still gives badges.
                        val verified = rows.filter { it.bool("verified") }.mapNotNull { it.str("user_id") }
                        if (verified.isNotEmpty()) {
                            runCatching {
                                client.call("get_rings") { putJsonArray("ids") { verified.forEach { add(JsonPrimitive(it)) } } }.objects()
                            }.getOrNull()?.forEach { row ->
                                val id = UserId(row.str("user_id").orEmpty())
                                get(id)?.let { put(id, it.copy(ring = row.str("ring"))) }
                            }
                        }
                    }
                }
            }
        },
        saveRing = { ring -> attempt { client.call("relay_set_ring") { put("p_ring", ring) }; Unit } },
    )

    private val known = MutableStateFlow(mapOf(UserId(RELAY_USER_ID) to Badge(official = true, verified = false)))
    override val all: StateFlow<Map<UserId, Badge>> = known.asStateFlow()
    private val wanted = mutableSetOf<UserId>()
    private val asked = mutableSetOf<UserId>()
    private var job: Job? = null

    override fun want(users: Collection<UserId>) {
        synchronized(this) {
            val fresh = users.filter { it.value.isNotBlank() && it !in asked }
            if (fresh.isEmpty()) return
            wanted += fresh
            asked += fresh
            if (job?.isActive == true) return
            // A screenful at a time; drain anything queued while a fetch was in flight.
            job = scope.launch {
                try {
                    while (true) {
                        delay(debounceMs)
                        val batch = synchronized(this@SupabaseBadges) { wanted.toList().also { wanted.clear() } }
                        if (batch.isNotEmpty() && fetch(batch) !is AppResult.Success) {
                            synchronized(this@SupabaseBadges) { asked -= batch.toSet() }
                        }
                        val done = synchronized(this@SupabaseBadges) {
                            if (wanted.isEmpty()) {
                                job = null
                                true
                            } else false
                        }
                        if (done) return@launch
                    }
                } finally {
                    synchronized(this@SupabaseBadges) {
                        if (job === coroutineContext[Job]) job = null
                    }
                }
            }
        }
    }

    override suspend fun refresh(users: Collection<UserId>) {
        fetch(users.toList())
    }

    override suspend fun setMyRing(me: UserId, ring: String): AppResult<Unit> {
        val save = saveRing ?: return AppResult.Failure(com.talkora.core.contracts.AppError.Unknown)
        val done = save(ring)
        if (done is AppResult.Success) known.update { all -> all[me]?.let { all + (me to it.copy(ring = ring)) } ?: all }
        return done
    }

    private suspend fun fetch(users: List<UserId>): AppResult<Unit> = when (val res = fetchBatch(users)) {
        is AppResult.Success -> {
            val found = res.value
            known.update { all -> all + users.associateWith { found[it] ?: Badge(official = it.value == RELAY_USER_ID, verified = false) } }
            AppResult.Success(Unit)
        }
        is AppResult.Failure -> res
    }
}

// What a person does ------------------------------------------------------------------------------------------

internal class SupabaseRelay(
    private val context: Context,
    private val client: SupabaseClient,
    private val account: Account,
    private val badges: Badges,
) : RelayService, RelayAdmin {
    private val _info = MutableStateFlow<RelayInfo?>(null)
    override val info: StateFlow<RelayInfo?> = _info.asStateFlow()
    private val packAdmin = PackAdmin(context, client)

    override suspend fun packs() = packAdmin.packs()
    override suspend fun uploadPackFile(packId: String, kind: com.talkora.core.contracts.PackKind, file: Uri) = packAdmin.upload(packId, kind, file)
    override suspend fun savePack(pack: com.talkora.core.contracts.ContentPack) = packAdmin.save(pack)
    override suspend fun publishPack(id: String, publish: Boolean) = packAdmin.publish(id, publish)
    override suspend fun deletePack(id: String) = packAdmin.delete(id)
    override suspend fun eventIcon() = packAdmin.eventIcon()
    override suspend fun setEventIcon(icon: String?) = packAdmin.setEventIcon(icon)
    override suspend fun occasions() = packAdmin.occasions()
    override suspend fun setOccasion(id: String, live: Boolean) = packAdmin.setOccasion(id, live)
    override suspend fun saveOccasion(id: String, title: String, body: String) = packAdmin.saveOccasion(id, title, body)
    override suspend fun planOccasion(id: String, nextAt: Long?, yearly: Boolean, auto: Boolean) = packAdmin.planOccasion(id, nextAt, yearly, auto)
    override suspend fun testOccasion(id: String) = packAdmin.testOccasion(id)
    override suspend fun tidyPackFiles(packId: String, keep: List<String>): AppResult<Unit> = attempt { packAdmin.tidy(packId, keep) }

    /** Drops cached account-specific Relay state on sign-out or account switch. */
    fun clear() {
        _info.value = null
    }

    override suspend fun refresh(): AppResult<RelayInfo> {
        val who = account.userId ?: run {
            _info.value = null
            return fail(AppError.NotSignedIn)
        }
        return attempt {
            val o = client.call("relay_info").obj()
            RelayInfo(
                conversation = o.str("conversation")?.let(::ConversationId),
                verified = o.bool("verified"),
                admin = o.bool("admin"),
                verificationOpen = o.bool("verificationOpen"),
                request = o.obj("request")?.let { VerificationRequest(it.str("id").orEmpty(), it.str("status").orEmpty(), it.str("reason")) },
                pinned = o.str("pinned")?.let(::MessageId),
                announcementPushes = o.obj("prefs")?.str("announcements")?.toBooleanStrictOrNull() ?: true,
                updatePushes = o.obj("prefs")?.str("updates")?.toBooleanStrictOrNull() ?: true,
                verifiedAt = o.time("verifiedAt"),
                verifiedUntil = o.time("verifiedUntil"),
                planMonths = o.num("planMonths")?.toInt(),
                trialEligible = false, // The free month is gone (v60); the server refuses a claim too.
                trialUsed = o.bool("trialUsed"),
                fee = o.num("fee"),
                currency = o.str("currency") ?: "NPR",
                stars = o.str("stars")?.toLongOrNull() ?: o.num("stars")?.toLong() ?: 0L,
                openTopup = o.obj("openTopup")?.let { t ->
                    StarTopupSummary(
                        id = t.str("id").orEmpty(),
                        packId = t.str("packId").orEmpty(),
                        stars = t.str("stars")?.toLongOrNull() ?: t.num("stars")?.toLong() ?: 0L,
                        amount = t.num("amount") ?: 0.0,
                        currency = t.str("currency") ?: "NPR",
                        status = t.str("status").orEmpty(),
                        reason = t.str("reason"),
                    )
                },
            ).also {
                if (account.userId == who) _info.value = it
            }
        }
    }

    override suspend fun claimTrial(): AppResult<Unit> = attempt {
        val me = account.userId ?: throw ServerCodeException("not_signed_in")
        client.call("relay_claim_trial")
        refresh()
        badges.refresh(listOf(UserId(me)))
    }

    override suspend fun startVerification(): AppResult<Unit> = attempt {
        client.call("relay_verify")
        refresh()
    }

    override suspend fun startVerificationPlan(months: Int): AppResult<Unit> = attempt {
        // The server falls back to 1 month for anything else; refuse it here so the price shown is the price asked.
        if (months !in setOf(1, 3, 12)) throw ServerCodeException("invalid_plan")
        client.call("relay_verify_plan") { put("p_months", months) }
        refresh()
    }

    private suspend fun readBounded(file: Uri, maxBytes: Long): AppResult<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openInputStream(file) ?: return@withContext fail(AppError.NotFound)
            stream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return@withContext fail(AppError.TooLarge(maxBytes))
                    out.write(buf, 0, read)
                }
                AppResult.Success(out.toByteArray())
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            fail(AppError.NotFound)
        }
    }

    override suspend fun submitReceipt(request: String, file: Uri, transactionId: String?, amount: Double?, note: String?): AppResult<Unit> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        var mime = context.contentResolver.getType(file) ?: "image/jpeg"
        val readLimit = if (mime == "application/pdf") RECEIPT_MAX.toLong() else RECEIPT_READ_MAX
        val rawBytes = when (val read = readBounded(file, readLimit)) {
            is AppResult.Success -> read.value
            is AppResult.Failure -> return read
        }

        // Automatically compress oversized screenshots (> 4 MB) or non-standard image formats (e.g. HEIC) into JPEG so uploads never fail.
        val bytes: ByteArray = if (mime != "application/pdf" && (mime !in RECEIPT_TYPES || rawBytes.size > 4_000_000)) {
            val reencoded = withContext(Dispatchers.Default) {
                runCatching {
                    val decoded = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@runCatching null
                    val maxSide = 2048
                    val scaled = if (decoded.width > maxSide || decoded.height > maxSide) {
                        val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                        android.graphics.Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * scale).toInt().coerceAtLeast(1),
                            (decoded.height * scale).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== decoded) decoded.recycle() }
                    } else {
                        decoded
                    }
                    val out = java.io.ByteArrayOutputStream()
                    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                    scaled.recycle()
                    out.toByteArray()
                }.getOrNull()
            }
            if (reencoded != null) {
                mime = "image/jpeg"
                reencoded
            } else {
                rawBytes
            }
        } else {
            rawBytes
        }

        if (mime !in RECEIPT_TYPES) return fail(AppError.UnsupportedType(mime))
        if (bytes.size > RECEIPT_MAX) return fail(AppError.TooLarge(RECEIPT_MAX.toLong()))
        val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "application/pdf" -> "pdf"; else -> "jpg" }
        val path = "$me/$request/${newMessageId()}.$ext"
        return attempt {
            client.awaitSession()
            client.storage.from("relay-receipts").upload(path, bytes) { contentType = ContentType.parse(mime) }
            client.call("relay_submit_receipt") {
                put("request_id", request)
                put("file_path", path)
                putOrNull("transaction_id", transactionId?.trim()?.ifBlank { null })
                if (amount != null) put("amount", amount) else put("amount", JsonNull)
                putOrNull("note", note?.trim()?.ifBlank { null })
            }
            refresh()
        }
    }

    override suspend fun cancelVerification(request: String): AppResult<Unit> = attempt {
        client.call("relay_cancel_verification") { put("request_id", request) }
        refresh()
    }

    override suspend fun setPushes(announcements: Boolean?, updates: Boolean?): AppResult<Unit> = attempt {
        client.call("relay_set_prefs") {
            if (announcements != null) put("announcements", announcements)
            if (updates != null) put("updates", updates)
        }
        refresh()
    }

    // Admin --------------------------------------------------------------------------------------------------

    override suspend fun overview(): AppResult<AdminOverview> = attempt { parseOverview(client.call("relay_admin_overview").obj()) }

    override suspend fun requests(status: String?): AppResult<List<AdminRequest>> = attempt {
        client.call("relay_admin_verifications") { putOrNull("status", status) }.objects().map { o ->
            AdminRequest(
                id = o.str("id").orEmpty(), person = personOf(o), joined = o.time("joined"), status = o.str("status").orEmpty(),
                fee = o.num("fee"), currency = o.str("currency"), created = o.time("created"), submitted = o.time("submitted"),
                decided = o.time("decided"), reason = o.str("reason"),
                receipts = o.list("receipts").mapNotNull { it as? JsonObject }.map {
                    AdminReceipt(MediaRef("relay-receipts/${it.str("path")}"), it.str("transaction"), it.num("amount"), it.str("note"), it.time("at"))
                },
            )
        }
    }

    override suspend fun history(user: UserId): AppResult<List<AdminHistoryEntry>> = attempt {
        client.call("relay_admin_history") { put("user_id", user.value) }.objects().map { o ->
            val details = o.obj("details")
            AdminHistoryEntry(
                at = o.time("at"), action = o.str("action").orEmpty(), by = o.str("by"),
                detail = details?.let { d -> d.str("note") ?: d.str("reason") ?: d.str("transaction")?.let { "Transaction $it" } },
            )
        }
    }

    override suspend fun decide(request: String, decision: String, reason: String?): AppResult<Unit> = attempt {
        client.call("relay_admin_decide") { put("request_id", request); put("decision", decision); putOrNull("reason", reason?.trim()?.ifBlank { null }) }
    }

    override suspend fun note(request: String?, user: UserId?, note: String): AppResult<Unit> = attempt {
        client.call("relay_admin_note") { putOrNull("request_id", request); putOrNull("user_id", user?.value); put("note", note.trim()) }
    }

    override suspend fun setVerified(user: UserId, verified: Boolean, reason: String?): AppResult<Unit> = attempt {
        client.call("relay_admin_set_verified") { put("user_id", user.value); put("verified", verified); putOrNull("reason", reason) }
        badges.refresh(listOf(user))
    }

    override suspend fun inbox(filter: String): AppResult<List<AdminThread>> = attempt {
        client.call("relay_admin_inbox") { put("filter", filter) }.objects().map { o ->
            AdminThread(
                person = personOf(o), manual = o.str("mode") == "admin", waiting = o.bool("needsAdmin"),
                assignedTo = o.str("assignedTo")?.let(::UserId), at = o.time("at"), last = o.str("last"), openTickets = o.int("openTickets"),
            )
        }
    }

    override suspend fun thread(user: UserId): AppResult<List<AdminThreadMessage>> = attempt {
        client.call("relay_admin_thread") { put("user_id", user.value); put("max_rows", 200) }.objects().map { o ->
            val fromRelay = o.bool("fromRelay")
            val payload = o.obj("payload")
            AdminThreadMessage(
                id = o.str("id").orEmpty(), seq = o.str("seq")?.toLongOrNull() ?: 0, fromRelay = fromRelay,
                text = o.str("text"), kind = if (fromRelay) officialOf(o.str("text"), payload?.toString()).kind else null,
                at = o.time("at"), deleted = o.bool("deleted"),
            )
        }
    }

    override suspend fun reply(user: UserId, text: String): AppResult<Unit> = attempt {
        client.call("relay_admin_reply") { put("user_id", user.value); put("body", text.trim()) }
    }

    override suspend fun threadState(user: UserId, manual: Boolean?, resolve: Boolean, assignTo: UserId?): AppResult<Unit> = attempt {
        client.call("relay_admin_thread_state") {
            put("user_id", user.value)
            putOrNull("mode", manual?.let { if (it) "admin" else "auto" })
            put("resolve", resolve)
            putOrNull("assign_to", assignTo?.value)
        }
    }

    override suspend fun tickets(status: String?): AppResult<List<AdminTicket>> = attempt {
        client.call("relay_admin_tickets") { putOrNull("status", status) }.objects().map { o ->
            AdminTicket(
                id = o.str("id").orEmpty(), number = o.str("number")?.toLongOrNull() ?: 0, person = personOf(o),
                kind = o.str("kind").orEmpty(), body = o.str("body").orEmpty(), status = o.str("status").orEmpty(), created = o.time("created"),
            )
        }
    }

    override suspend fun ticketStatus(ticket: String, status: String): AppResult<Unit> = attempt {
        client.call("relay_admin_ticket_status") { put("ticket_id", ticket); put("status", status) }
    }

    override suspend fun announcements(): AppResult<List<AdminAnnouncement>> = attempt {
        client.call("relay_admin_announcements").objects().map { o ->
            val audience = o.obj("audience")?.str("kind")
            AdminAnnouncement(
                id = o.str("id").orEmpty(),
                draft = AnnouncementDraft(
                    title = o.str("title").orEmpty(), body = o.str("body").orEmpty(), category = o.str("category") ?: "general",
                    link = o.str("link").orEmpty(), image = o.str("image"), video = o.str("video"),
                    audience = when (audience) { "verified" -> Audience.VERIFIED; "unverified" -> Audience.UNVERIFIED; else -> Audience.ALL },
                    pinned = o.bool("pinned"),
                ),
                status = o.str("status").orEmpty(), sendAt = o.time("sendAt"), sentAt = o.time("sent"), source = o.str("source").orEmpty(),
                delivered = o.int("delivered"),
            )
        }
    }

    override suspend fun saveAnnouncement(id: String?, draft: AnnouncementDraft): AppResult<String> = attempt {
        client.call("relay_admin_save_announcement") {
            putOrNull("announcement_id", id)
            putJsonObject("fields") {
                put("title", draft.title.trim())
                put("body", draft.body.trim())
                put("category", draft.category)
                put("link", draft.link.trim())
                putOrNull("image", draft.image)
                putOrNull("video", draft.video)
                put("pinned", draft.pinned)
                putJsonObject("audience") { put("kind", draft.audience.name.lowercase()) }
            }
        }.data.trim().trim('"')
    }

    override suspend fun sendAnnouncement(id: String, at: Instant?): AppResult<Unit> = attempt {
        client.call("relay_admin_send_announcement") { put("announcement_id", id); putOrNull("send_at", at?.toString()) }
    }

    override suspend fun removeAnnouncement(id: String, delete: Boolean): AppResult<Unit> = attempt {
        client.call("relay_admin_remove_announcement") { put("announcement_id", id); put("delete_it", delete) }
    }

    override suspend fun faq(): AppResult<Faq> = attempt {
        val o = client.call("relay_admin_faq").obj()
        Faq(
            categories = o.list("categories").mapNotNull { it as? JsonObject }.map { FaqCategory(it.str("id").orEmpty(), it.str("name").orEmpty(), it.int("position")) },
            entries = o.list("entries").mapNotNull { it as? JsonObject }.map {
                FaqEntry(it.str("id"), it.str("category"), it.str("question").orEmpty(), it.str("answer").orEmpty(), it.strings("keywords"),
                    it.bool("published"), it.int("position"), it.int("hits"))
            },
        )
    }

    override suspend fun saveFaq(entry: FaqEntry): AppResult<String> = attempt {
        client.call("relay_admin_save_faq") {
            putOrNull("faq_id", entry.id)
            putOrNull("category_id", entry.category)
            put("question", entry.question.trim())
            put("answer", entry.answer.trim())
            putJsonArray("keywords") { entry.keywords.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(JsonPrimitive(it)) } }
            put("published", entry.published)
            put("sort_order", entry.position)
        }.data.trim().trim('"')
    }

    override suspend fun deleteFaq(id: String): AppResult<Unit> = attempt {
        client.call("relay_admin_delete_faq") { put("faq_id", id) }
    }

    override suspend fun saveCategory(id: String?, name: String, position: Int): AppResult<String> = attempt {
        client.call("relay_admin_save_category") { putOrNull("category_id", id); put("name", name.trim()); put("sort_order", position) }.data.trim().trim('"')
    }

    override suspend fun deleteCategory(id: String): AppResult<Unit> = attempt {
        client.call("relay_admin_delete_category") { put("category_id", id) }
    }

    override suspend fun settings(): AppResult<RelaySettings> = attempt {
        val o = client.call("relay_admin_settings").obj()
        RelaySettings(
            fee = o.num("fee"), currency = o.str("currency") ?: "NPR", method = o.str("payment_method") ?: "eSewa",
            note = o.str("payment_note").orEmpty(), qr = o.str("qr_path"), requirements = o.strings("requirements"),
            waitMinutes = o.int("wait_minutes").takeIf { it > 0 } ?: 60, allowResubmit = o.str("allow_resubmit")?.toBooleanStrictOrNull() ?: true,
            githubRepo = o.str("github_repo").orEmpty(),
            features = o.obj("features")?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false }.orEmpty(),
            texts = o.obj("texts")?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty(),
            relayBio = o.str("relayBio").orEmpty(),
        )
    }

    override suspend fun saveSettings(settings: RelaySettings): AppResult<Unit> = attempt {
        client.call("relay_admin_save_settings") { put("patch", relaySettingsPatch(settings)) }
    }

    override suspend fun saveRelayProfile(bio: String?, avatar: String?): AppResult<Unit> = attempt {
        client.call("relay_admin_profile") { putOrNull("bio", bio?.trim()); putOrNull("avatar_path", avatar) }
        if (avatar != null) removeOldRelayPhotos(avatar)
    }

    /** Relay's earlier photos, now unused. Best effort: the new photo is already set, so a failure here changes nothing. */
    private suspend fun removeOldRelayPhotos(current: String) {
        try {
            val bucket = client.storage.from("avatars")
            val old = bucket.list(RELAY_USER_ID).map { "$RELAY_USER_ID/${it.name}" }.filter { it != current }
            if (old.isNotEmpty()) bucket.delete(old)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    override suspend fun upload(kind: RelayUpload, file: Uri): AppResult<String> {
        if (kind == RelayUpload.AVATAR) {
            // Relay's photo sits with everyone's photos, where every person may see it, and like theirs it's a square
            // WebP: the avatars bucket takes nothing else.
            val bytes = when (val encoded = BitmapPhotoEncoder(context).encode(file)) {
                is AppResult.Success -> encoded.value
                is AppResult.Failure -> return encoded
            }
            return attempt {
                client.awaitSession()
                "$RELAY_USER_ID/${newMessageId()}.webp".also {
                    client.storage.from("avatars").upload(it, bytes) { contentType = ContentType.parse("image/webp") }
                }
            }
        }
        val mime = context.contentResolver.getType(file) ?: "image/jpeg"
        val allowed = if (kind == RelayUpload.ANNOUNCEMENT) UPLOAD_TYPES + "video/mp4" else UPLOAD_TYPES
        if (mime !in allowed) return fail(AppError.UnsupportedType(mime))
        val max = if (mime == "video/mp4") 50L * 1024 * 1024 else 10L * 1024 * 1024
        val bytes = when (val read = readBounded(file, max)) {
            is AppResult.Success -> read.value
            is AppResult.Failure -> return read
        }
        val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; "video/mp4" -> "mp4"; else -> "jpg" }
        val name = "${newMessageId()}.$ext"
        return attempt {
            client.awaitSession()
            when (kind) {
                RelayUpload.AVATAR -> error("handled above")
                RelayUpload.QR -> "settings/$name".also { client.storage.from("relay-files").upload(it, bytes) { contentType = ContentType.parse(mime) } }
                RelayUpload.ANNOUNCEMENT -> "announcements/$name".also { client.storage.from("relay-files").upload(it, bytes) { contentType = ContentType.parse(mime) } }
            }
        }
    }

    override suspend fun admins(): AppResult<List<AdminMember>> = attempt {
        client.call("relay_admin_admins").objects().map { o ->
            AdminMember(
                UserId(o.str("user").orEmpty()), o.str("username").orEmpty(), o.str("name").orEmpty(), o.str("role") == "owner",
                sections = if (o["sections"] is JsonArray) AdminSection.parse(o.strings("sections")) else null,
            )
        }
    }

    override suspend fun aiSettings(): AppResult<AiSettings> = attempt { client.call("relay_admin_ai_status").obj().toAiSettings() }

    override suspend fun saveAiSettings(key: String?, model: String?, baseUrl: String?): AppResult<AiSettings> = attempt {
        client.call("relay_admin_set_ai") {
            putOrNull("p_key", key?.trim()?.takeIf { it.isNotEmpty() })
            putOrNull("p_model", model?.trim()?.takeIf { it.isNotEmpty() })
            putOrNull("p_base_url", baseUrl?.trim()?.takeIf { it.isNotEmpty() })
        }.obj().toAiSettings()
    }

    private fun JsonObject.toAiSettings() = AiSettings(
        keySet = str("key_set")?.toBooleanStrictOrNull() ?: false,
        keyHint = str("key_hint"),
        model = str("model").orEmpty(),
        baseUrl = str("base_url").orEmpty(),
    )

    override suspend fun setAdmin(username: String, role: String?): AppResult<Unit> = attempt {
        client.call("relay_admin_set_admin") { put("username", username.trim().removePrefix("@").lowercase()); putOrNull("role", role) }
    }

    override suspend fun setSections(username: String, sections: Set<AdminSection>?): AppResult<Unit> = attempt {
        client.call("relay_admin_set_sections") {
            put("username", username.trim().removePrefix("@").lowercase())
            if (sections == null) put("sections", JsonNull)
            else put("sections", JsonArray(AdminSection.entries.filter { it in sections }.map { JsonPrimitive(it.key) }))
        }
    }

    private companion object {
        val RECEIPT_TYPES = setOf("image/jpeg", "image/png", "image/webp", "application/pdf")
        const val RECEIPT_MAX = 5 * 1024 * 1024
        const val RECEIPT_READ_MAX = 25L * 1024 * 1024
        val UPLOAD_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/gif")
    }
}

/** What relay_admin_save_settings is sent for these settings. */
internal fun relaySettingsPatch(settings: RelaySettings): JsonObject = buildJsonObject {
    // A whole fee goes as a whole number, so Relay's words say "NPR 100", not "NPR 100.0".
    val fee = settings.fee
    when {
        fee == null -> put("fee", JsonNull)
        fee % 1.0 == 0.0 -> put("fee", fee.toLong())
        else -> put("fee", fee)
    }
    put("currency", settings.currency.trim().uppercase())
    put("payment_method", settings.method.trim())
    put("payment_note", settings.note.trim())
    putOrNull("qr_path", settings.qr)
    putJsonArray("requirements") { settings.requirements.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(JsonPrimitive(it)) } }
    put("wait_minutes", settings.waitMinutes)
    put("allow_resubmit", settings.allowResubmit)
    put("github_repo", settings.githubRepo.trim())
    putJsonObject("features") { settings.features.forEach { (k, v) -> put(k, v) } }
    // An emptied text goes as null, which puts Relay back on its built-in words.
    putJsonObject("texts") {
        RelaySettings.TEXTS.forEach { k ->
            val words = settings.texts[k]?.trim().orEmpty()
            if (words.isEmpty()) put(k, JsonNull) else put(k, words)
        }
    }
}
