package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.talkora.core.contracts.AdminPerson
import com.talkora.core.contracts.AdminReceipt
import com.talkora.core.contracts.AdminStarTopup
import com.talkora.core.contracts.AdminStarWithdrawal
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Badges
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GiftItem
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.RelayService
import com.talkora.core.contracts.SentGiftResult
import com.talkora.core.contracts.StarCounterparty
import com.talkora.core.contracts.StarPack
import com.talkora.core.contracts.StarTopupSummary
import com.talkora.core.contracts.StarTransaction
import com.talkora.core.contracts.StarTxKind
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VerifiedGift
import com.talkora.core.contracts.WalletRepository
import com.talkora.core.contracts.WalletSummary
import com.talkora.core.contracts.WithdrawConfig
import com.talkora.core.contracts.WithdrawalBill
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

internal class SupabaseWalletRepository(
    private val context: Context,
    private val client: SupabaseClient,
    private val account: Account,
    private val relay: RelayService,
    private val badges: Badges,
) : WalletRepository {
    private val _summary = MutableStateFlow<WalletSummary?>(null)
    override val summary: StateFlow<WalletSummary?> = _summary.asStateFlow()

    fun clear() {
        _summary.value = null
    }

    override suspend fun refresh(): AppResult<WalletSummary> {
        val who = account.userId ?: run {
            _summary.value = null
            return fail(AppError.NotSignedIn)
        }
        return attempt {
            val o = rpc("wallet_summary").obj()
            parseSummary(o).also {
                if (account.userId == who) _summary.value = it
            }
        }
    }

    override suspend fun startTopup(packId: String): AppResult<ConversationId> = attempt {
        val o = rpc("start_star_topup") { put("p_pack_id", packId) }.obj()
        val cid = o.str("conversationId")?.takeIf { it.isNotBlank() } ?: throw ServerCodeException("not_found")
        runCatching { refresh() }
        runCatching { relay.refresh() }
        ConversationId(cid)
    }

    override suspend fun submitTopupReceipt(
        topupId: String,
        file: Uri,
        transactionId: String?,
        amount: Double?,
        note: String?,
    ): AppResult<Unit> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        var mime = context.contentResolver.getType(file) ?: "image/jpeg"
        val readLimit = if (mime == "application/pdf") RECEIPT_MAX.toLong() else RECEIPT_READ_MAX
        val rawBytes = when (val read = readBounded(file, readLimit)) {
            is AppResult.Success -> read.value
            is AppResult.Failure -> return read
        }

        val bytes: ByteArray = if (mime != "application/pdf" && (mime !in RECEIPT_TYPES || rawBytes.size > 4_000_000)) {
            val reencoded = withContext(Dispatchers.Default) {
                runCatching {
                    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@runCatching null
                    val maxSide = 2048
                    val scaled = if (decoded.width > maxSide || decoded.height > maxSide) {
                        val ratio = minOf(maxSide.toFloat() / decoded.width, maxSide.toFloat() / decoded.height)
                        Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * ratio).toInt().coerceAtLeast(1),
                            (decoded.height * ratio).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== decoded) decoded.recycle() }
                    } else decoded
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
                    scaled.recycle()
                    out.toByteArray()
                }.getOrNull()
            }
            if (reencoded != null && reencoded.size in 1..RECEIPT_MAX) {
                mime = "image/jpeg"
                reencoded
            } else {
                rawBytes
            }
        } else {
            rawBytes
        }

        if (mime !in RECEIPT_TYPES) return fail(AppError.UnsupportedType(mime))
        if (bytes.isEmpty() || bytes.size > RECEIPT_MAX) return fail(AppError.TooLarge(RECEIPT_MAX.toLong()))

        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "application/pdf" -> "pdf"
            else -> "jpg"
        }
        val path = "$me/$topupId/${UUID.randomUUID()}.$ext"
        return attempt {
            client.awaitSession()
            client.storage.from("relay-receipts").upload(path, bytes) {
                contentType = ContentType.parse(mime)
            }
            try {
                rpc("submit_star_topup_receipt") {
                    put("p_topup_id", topupId)
                    put("p_file_path", path)
                    putOrNull("p_transaction", transactionId?.trim()?.ifEmpty { null })
                    if (amount == null) put("p_paid", JsonNull) else put("p_paid", amount)
                    putOrNull("p_words", note?.trim()?.ifEmpty { null })
                }
            } catch (e: Exception) {
                runCatching { client.storage.from("relay-receipts").delete(path) }
                throw e
            }
            runCatching { refresh() }
            runCatching { relay.refresh() }
            Unit
        }
    }

    override suspend fun cancelTopup(topupId: String): AppResult<Unit> = attempt {
        rpc("cancel_star_topup") { put("p_topup_id", topupId) }
        runCatching { refresh() }
        runCatching { relay.refresh() }
        Unit
    }

    override suspend fun buyVerifiedWithStars(months: Int, clientTxId: String): AppResult<Long> = attempt {
        val me = account.userId ?: throw ServerCodeException("not_signed_in")
        if (months !in setOf(1, 3, 12)) throw ServerCodeException("invalid_input")
        val o = rpc("buy_verified_with_stars") {
            put("p_months", months)
            put("p_tx_id", clientTxId)
        }.obj()
        val newBalance = o.long("balance")
        runCatching { refresh() }
        runCatching { relay.refresh() }
        runCatching { badges.refresh(listOf(UserId(me))) }
        newBalance
    }

    override suspend fun sendGift(
        recipient: UserId,
        giftId: String,
        conversationId: ConversationId,
        note: String?,
        clientTxId: String,
        quantity: Int,
    ): AppResult<SentGiftResult> = attempt {
        val cleanNote = note?.trim()?.ifEmpty { null }
        // The server works out the price and the total from its own catalogue. The app sends only which gift and how many.
        val o = try {
            rpc("send_star_gift_v2") {
                put("p_recipient", recipient.value)
                put("p_gift_id", giftId)
                put("p_quantity", quantity)
                put("p_conversation", conversationId.value)
                putOrNull("p_note", cleanNote)
                put("p_tx_id", clientTxId)
            }.obj()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // A server without migration v73 only knows one gift at a time.
            if (!missingFunction(e, "send_star_gift_v2") || quantity != 1) throw e
            rpc("send_star_gift") {
                put("p_recipient", recipient.value)
                put("p_gift_id", giftId)
                put("p_conversation", conversationId.value)
                putOrNull("p_note", cleanNote)
                put("p_tx_id", clientTxId)
            }.obj()
        }
        val total = o.long("stars")
        val qty = o.long("quantity").toInt().takeIf { it > 0 } ?: 1
        val result = SentGiftResult(
            txId = o.str("txId").orEmpty(),
            giftId = o.str("giftId") ?: giftId,
            giftName = o.str("giftName").orEmpty(),
            giftEmoji = o.str("giftEmoji") ?: "🎁",
            stars = total,
            accentHex = o.str("accentHex") ?: "#F59E0B",
            balance = o.long("balance"),
            quantity = qty,
            unitStars = o.long("unitStars").takeIf { it > 0 } ?: (total / qty),
            tier = o.str("tier"),
        )
        runCatching { refresh() }
        runCatching { relay.refresh() }
        result
    }

    override suspend fun giftViewsSeen(txIds: List<String>): AppResult<Set<String>> = attempt {
        val ids = txIds.filter { UUID_SHAPE.matches(it) }.distinct().take(200)
        if (ids.isEmpty()) return@attempt emptySet()
        val res = rpc("gift_views_seen") { put("p_tx_ids", JsonArray(ids.map { JsonPrimitive(it) })) }
        (res.json() as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    override suspend fun markGiftViewed(txId: String, messageId: String?): AppResult<Unit> = attempt {
        if (!UUID_SHAPE.matches(txId)) return@attempt
        rpc("mark_gift_viewed") {
            put("p_tx_id", txId)
            putOrNull("p_message_id", messageId)
        }
        Unit
    }

    override suspend fun verifyGifts(txIds: List<String>): AppResult<List<VerifiedGift>> = attempt {
        val ids = txIds.filter { UUID_SHAPE.matches(it) }.distinct().take(100)
        if (ids.isEmpty()) return@attempt emptyList()
        rpc("verify_star_gifts") {
            put("p_tx_ids", JsonArray(ids.map { JsonPrimitive(it) }))
        }.objects().map { g ->
            VerifiedGift(
                txId = g.str("txId").orEmpty(),
                senderId = UserId(g.str("senderId").orEmpty()),
                recipientId = UserId(g.str("recipientId").orEmpty()),
                giftId = g.str("giftId").orEmpty(),
                quantity = g.long("quantity").toInt().coerceAtLeast(1),
                stars = g.long("stars"),
            )
        }
    }

    override suspend fun requestWithdrawal(
        stars: Long,
        qrFile: Uri,
        esewaNote: String?,
        clientTxId: String,
    ): AppResult<ConversationId> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        var mime = context.contentResolver.getType(qrFile) ?: "image/jpeg"
        val rawBytes = when (val read = readBounded(qrFile, RECEIPT_READ_MAX)) {
            is AppResult.Success -> read.value
            is AppResult.Failure -> return read
        }
        val bytes: ByteArray = if (mime !in QR_IMAGE_TYPES || rawBytes.size > 4_000_000) {
            val reencoded = withContext(Dispatchers.Default) {
                runCatching {
                    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@runCatching null
                    val maxSide = 1600
                    val scaled = if (decoded.width > maxSide || decoded.height > maxSide) {
                        val ratio = minOf(maxSide.toFloat() / decoded.width, maxSide.toFloat() / decoded.height)
                        Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * ratio).toInt().coerceAtLeast(1),
                            (decoded.height * ratio).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== decoded) decoded.recycle() }
                    } else decoded
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    scaled.recycle()
                    out.toByteArray()
                }.getOrNull()
            }
            if (reencoded != null && reencoded.size in 1..RECEIPT_MAX) {
                mime = "image/jpeg"
                reencoded
            } else {
                rawBytes
            }
        } else {
            rawBytes
        }
        if (mime !in QR_IMAGE_TYPES) return fail(AppError.UnsupportedType(mime))
        if (bytes.isEmpty() || bytes.size > RECEIPT_MAX) return fail(AppError.TooLarge(RECEIPT_MAX.toLong()))

        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        val path = "$me/withdraw/${UUID.randomUUID()}.$ext"
        return attempt {
            client.awaitSession()
            client.storage.from("relay-receipts").upload(path, bytes) {
                contentType = ContentType.parse(mime)
            }
            val cid = try {
                val o = rpc("request_star_withdrawal") {
                    put("p_stars", stars)
                    put("p_qr_path", path)
                    putOrNull("p_esewa_note", esewaNote?.trim()?.ifEmpty { null })
                    put("p_tx_id", clientTxId)
                }.obj()
                o.str("conversationId")?.takeIf { it.isNotBlank() } ?: throw ServerCodeException("not_found")
            } catch (e: Exception) {
                runCatching { client.storage.from("relay-receipts").delete(path) }
                throw e
            }
            runCatching { refresh() }
            runCatching { relay.refresh() }
            ConversationId(cid)
        }
    }

    override suspend fun adminWithdrawals(status: String?): AppResult<List<AdminStarWithdrawal>> = attempt {
        rpc("admin_star_withdrawals") { putOrNull("p_status", status) }.objects().map { o ->
            AdminStarWithdrawal(
                id = o.str("id").orEmpty(),
                person = AdminPerson(
                    id = UserId(o.str("user").orEmpty()),
                    username = o.str("username").orEmpty(),
                    name = o.str("name")?.ifBlank { null } ?: o.str("username").orEmpty(),
                    photo = o.str("avatar")?.let { MediaRef("avatars/$it") },
                    verified = o.bool("verified"),
                ),
                stars = o.long("stars"),
                method = o.str("method") ?: "eSewa",
                qr = MediaRef("relay-receipts/${o.str("qrPath").orEmpty()}"),
                esewaNote = o.str("esewaNote"),
                grossAmount = o.num("grossAmount") ?: 0.0,
                txFee = o.num("txFee") ?: 0.0,
                taxAmount = o.num("taxAmount") ?: 0.0,
                platformFee = o.num("platformFee") ?: 0.0,
                netAmount = o.num("netAmount") ?: 0.0,
                currency = o.str("currency") ?: "NPR",
                status = o.str("status").orEmpty(),
                billNo = o.str("billNo"),
                esewaRef = o.str("esewaRef"),
                reason = o.str("reason"),
                created = o.time("created"),
                decided = o.time("decided"),
            )
        }
    }

    override suspend fun adminDecideWithdrawal(
        id: String,
        decision: String,
        esewaRef: String?,
        reason: String?,
    ): AppResult<Unit> = attempt {
        rpc("admin_decide_star_withdrawal") {
            put("p_id", id)
            put("p_decision", decision)
            putOrNull("p_esewa_ref", esewaRef?.trim()?.ifEmpty { null })
            putOrNull("p_reason", reason?.trim()?.ifEmpty { null })
        }
        Unit
    }

    override suspend fun adminTopups(status: String?): AppResult<List<AdminStarTopup>> = attempt {
        rpc("admin_star_topups") { putOrNull("p_status", status) }.objects().map { o ->
            AdminStarTopup(
                id = o.str("id").orEmpty(),
                person = AdminPerson(
                    id = UserId(o.str("user").orEmpty()),
                    username = o.str("username").orEmpty(),
                    name = o.str("name")?.ifBlank { null } ?: o.str("username").orEmpty(),
                    photo = o.str("avatar")?.let { MediaRef("avatars/$it") },
                    verified = o.bool("verified"),
                ),
                packId = o.str("packId").orEmpty(),
                stars = o.long("stars"),
                amount = o.num("amount") ?: 0.0,
                currency = o.str("currency") ?: "NPR",
                status = o.str("status").orEmpty(),
                reason = o.str("reason"),
                created = o.time("created"),
                submitted = o.time("submitted"),
                decided = o.time("decided"),
                receipts = o.list("receipts").mapNotNull { it as? JsonObject }.map { r ->
                    AdminReceipt(
                        file = MediaRef("relay-receipts/${r.str("path").orEmpty()}"),
                        transactionId = r.str("transaction"),
                        amount = r.num("amount"),
                        note = r.str("note"),
                        at = r.time("at"),
                    )
                },
            )
        }
    }

    override suspend fun adminDecideTopup(topupId: String, decision: String, reason: String?): AppResult<Unit> = attempt {
        rpc("admin_decide_star_topup") {
            put("p_topup_id", topupId)
            put("p_decision", decision)
            putOrNull("p_reason", reason?.trim()?.ifEmpty { null })
        }
        Unit
    }

    override suspend fun adminGrantStars(username: String, stars: Long, reason: String): AppResult<Long> = attempt {
        val o = rpc("admin_grant_stars") {
            put("p_username", username.trim().removePrefix("@"))
            put("p_stars", stars)
            put("p_reason", reason.trim())
        }.obj()
        o.long("balance")
    }

    private suspend fun readBounded(file: Uri, maxBytes: Long): AppResult<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openInputStream(file) ?: return@withContext fail(AppError.NotFound)
            stream.use { input ->
                val out = ByteArrayOutputStream()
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

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }

    private fun parseSummary(o: JsonObject): WalletSummary {
        val costsObj = o.obj("verifiedCosts")
        val verifiedCosts = buildMap {
            put(1, costsObj?.long("1")?.takeIf { it > 0 } ?: 100L)
            put(3, costsObj?.long("3")?.takeIf { it > 0 } ?: 250L)
            put(12, costsObj?.long("12")?.takeIf { it > 0 } ?: 850L)
        }
        val wdCfgObj = o.obj("withdrawConfig")
        val withdrawConfig = WithdrawConfig(
            minStars = wdCfgObj?.long("minStars")?.takeIf { it > 0 } ?: 100L,
            txFee = wdCfgObj?.num("txFee") ?: 10.0,
            taxPercent = wdCfgObj?.num("taxPercent") ?: 5.0,
            platformPercent = wdCfgObj?.num("platformPercent") ?: 10.0,
            method = wdCfgObj?.str("method") ?: "eSewa",
            currency = wdCfgObj?.str("currency") ?: "NPR",
        )
        val openWithdrawal = o.obj("openWithdrawal")?.let(::parseBill)
        val openTopup = o.obj("openTopup")?.let { t ->
            StarTopupSummary(
                id = t.str("id").orEmpty(),
                packId = t.str("packId").orEmpty(),
                stars = t.long("stars"),
                amount = t.num("amount") ?: 0.0,
                currency = t.str("currency") ?: "NPR",
                status = t.str("status").orEmpty(),
                reason = t.str("reason"),
                createdAt = t.time("createdAt"),
            )
        }
        val packs = o.list("packs").mapNotNull { it as? JsonObject }.map { p ->
            StarPack(
                id = p.str("id").orEmpty(),
                title = p.str("title").orEmpty(),
                stars = p.long("stars"),
                amount = p.num("amount") ?: 0.0,
                currency = p.str("currency") ?: "NPR",
                badge = p.str("badge")?.takeIf { it.isNotBlank() },
            )
        }
        val gifts = o.list("gifts").mapNotNull { it as? JsonObject }.map { g ->
            GiftItem(
                id = g.str("id").orEmpty(),
                name = g.str("name").orEmpty(),
                emoji = g.str("emoji") ?: "🎁",
                stars = g.long("stars"),
                accentHex = g.str("accentHex") ?: "#F59E0B",
                tier = g.str("tier"),
                category = g.str("category"),
                animation = g.str("animation"),
                sound = g.str("sound")?.takeIf { it.isNotBlank() },
                artKey = g.str("artKey")?.takeIf { it.isNotBlank() },
            )
        }
        val history = o.list("history").mapNotNull { it as? JsonObject }.mapNotNull { tx ->
            val kind = starTxKind(tx.str("kind")) ?: return@mapNotNull null
            val cp = tx.obj("counterparty")?.let { c ->
                StarCounterparty(
                    id = UserId(c.str("id").orEmpty()),
                    username = c.str("username").orEmpty(),
                    name = c.str("name")?.ifBlank { null } ?: c.str("username").orEmpty(),
                    photo = c.str("avatar")?.let { MediaRef("avatars/$it") },
                )
            }
            StarTransaction(
                id = tx.str("id").orEmpty(),
                kind = kind,
                delta = tx.long("delta"),
                balanceAfter = tx.long("balanceAfter"),
                giftId = tx.str("giftId"),
                giftName = tx.str("giftName"),
                giftEmoji = tx.str("giftEmoji"),
                quantity = tx.long("quantity").toInt().takeIf { it > 0 } ?: 1,
                note = tx.str("note")?.takeIf { it.isNotBlank() },
                bill = tx.obj("bill")?.let(::parseBill),
                createdAt = tx.time("createdAt") ?: Instant.now(),
                counterparty = cp,
            )
        }
        return WalletSummary(
            balance = o.long("balance"),
            totalEarned = o.long("totalEarned"),
            totalSpent = o.long("totalSpent"),
            currency = o.str("currency") ?: "NPR",
            verifiedCosts = verifiedCosts,
            withdrawConfig = withdrawConfig,
            openTopup = openTopup,
            openWithdrawal = openWithdrawal,
            packs = packs,
            gifts = gifts,
            history = history,
        )
    }

    private fun parseBill(b: JsonObject): WithdrawalBill = WithdrawalBill(
        billNo = b.str("billNo"),
        withdrawalId = b.str("withdrawalId") ?: b.str("id"),
        method = b.str("method") ?: "eSewa",
        status = b.str("status") ?: "pending",
        stars = b.long("stars"),
        gross = b.num("gross") ?: b.num("grossAmount") ?: 0.0,
        txFee = b.num("txFee") ?: 0.0,
        taxAmount = b.num("taxAmount") ?: 0.0,
        platformFee = b.num("platformFee") ?: 0.0,
        netAmount = b.num("netAmount") ?: 0.0,
        currency = b.str("currency") ?: "NPR",
        esewaRef = b.str("esewaRef"),
        esewaNote = b.str("esewaNote"),
        reason = b.str("reason"),
        requestedAt = b.time("requestedAt") ?: b.time("createdAt"),
        paidAt = b.time("paidAt"),
    )

    private fun PostgrestResult.json(): JsonElement =
        data.takeIf { it.isNotBlank() && it != "null" }?.let { Json.parseToJsonElement(it) } ?: JsonNull

    private fun PostgrestResult.objects(): List<JsonObject> =
        (json() as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun PostgrestResult.obj(): JsonObject =
        json() as? JsonObject ?: JsonObject(emptyMap())

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.bool(key: String): Boolean =
        str(key)?.toBooleanStrictOrNull() ?: false

    private fun JsonObject.num(key: String): Double? = str(key)?.toDoubleOrNull()

    private fun JsonObject.long(key: String): Long =
        str(key)?.toLongOrNull() ?: num(key)?.toLong() ?: 0L

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    private fun JsonObject.time(key: String): Instant? = str(key)?.let {
        runCatching { Instant.parse(it) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull()
            ?: runCatching {
                OffsetDateTime.parse(
                    it.replace(' ', 'T').let { s -> if (Regex("[+-]\\d\\d$").containsMatchIn(s)) "$s:00" else s },
                ).toInstant()
            }.getOrNull()
    }

    private fun JsonObjectBuilder.putOrNull(key: String, value: String?) =
        if (value == null) put(key, JsonNull) else put(key, value)

    private companion object {
        const val RECEIPT_MAX = 5 * 1024 * 1024
        const val RECEIPT_READ_MAX = 25L * 1024 * 1024
        val RECEIPT_TYPES = setOf("image/jpeg", "image/png", "image/webp", "application/pdf")
        val QR_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        val UUID_SHAPE = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    }
}

/** Null for a kind this version doesn't know: the row is left out. */
internal fun starTxKind(wire: String?): StarTxKind? = when (wire) {
    "topup" -> StarTxKind.TOPUP
    "verified" -> StarTxKind.VERIFIED
    "gift_sent" -> StarTxKind.GIFT_SENT
    "gift_received" -> StarTxKind.GIFT_RECEIVED
    "admin_grant" -> StarTxKind.ADMIN_GRANT
    "withdraw" -> StarTxKind.WITHDRAW
    "withdraw_refund" -> StarTxKind.WITHDRAW_REFUND
    "referral_bonus" -> StarTxKind.REFERRAL_BONUS
    "join_paid" -> StarTxKind.JOIN_PAID
    "join_earned" -> StarTxKind.JOIN_EARNED
    "join_refund" -> StarTxKind.JOIN_REFUND
    else -> null
}
