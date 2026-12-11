package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ContentPack
import com.talkora.core.contracts.ContentPacks
import com.talkora.core.contracts.InstalledPack
import com.talkora.core.contracts.Occasion
import com.talkora.core.contracts.PackFile
import com.talkora.core.contracts.PackKind
import com.talkora.core.contracts.PackTheme
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

private const val BUCKET = "relay-files"

// Packs as JSON: what the server sends, and what each downloaded pack keeps next to its files ----------------------

internal object PackJson {
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.long(key: String): Long = str(key)?.toDoubleOrNull()?.toLong() ?: 0L

    private fun color(hex: String?): Long? =
        hex?.takeIf { Regex("#[0-9A-Fa-f]{6}").matches(it) }?.let { 0xFF000000L or it.substring(1).toLong(16) }

    fun hex(color: Long): String = "#%06X".format(color and 0xFFFFFF)

    fun pack(o: JsonObject): ContentPack? {
        val id = o.str("id")?.takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: return null
        val kind = when (o.str("kind")) {
            "stickers" -> PackKind.STICKERS
            "wallpapers" -> PackKind.WALLPAPERS
            "themes" -> PackKind.THEMES
            else -> return null
        }
        val items = (o["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val files = if (kind == PackKind.THEMES) emptyList() else items.mapNotNull { i ->
            // Only this pack's own folder: a pack never reaches other files.
            i.str("path")?.takeIf { it.startsWith("packs/$id/") && !it.contains("..") }?.let { PackFile(it, i.long("size")) }
        }
        val themes = if (kind != PackKind.THEMES) emptyList() else items.mapNotNull { i ->
            val themeId = i.str("id")?.takeIf { Regex("[a-z0-9_-]{1,24}").matches(it) } ?: return@mapNotNull null
            PackTheme(
                id = themeId, name = i.str("name")?.take(24) ?: return@mapNotNull null,
                from = color(i.str("from")) ?: return@mapNotNull null,
                to = color(i.str("to")) ?: return@mapNotNull null,
                text = color(i.str("text")) ?: 0xFFFFFFFFL,
            )
        }
        return ContentPack(
            id = id, kind = kind, name = o.str("name").orEmpty().take(40), description = o.str("description").orEmpty().take(160),
            verifiedOnly = o.str("verifiedOnly") == "true", version = o.long("version").toInt().coerceAtLeast(1),
            size = o.long("size"), files = files, themes = themes, published = o.str("published") != "false",
            occasion = o.str("occasion")?.takeIf { Regex("[a-z0-9_-]{1,24}").matches(it) },
            bundle = o.str("bundle")?.trim()?.takeIf { it.isNotEmpty() }?.take(40),
            bundleOrder = o.long("bundleOrder").toInt(),
        )
    }

    private fun millis(at: String): Long? = runCatching { java.time.OffsetDateTime.parse(at).toInstant().toEpochMilli() }.getOrNull()

    fun occasions(json: String): List<Occasion> =
        (Json.parseToJsonElement(json) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            Occasion(
                id = o.str("id") ?: return@mapNotNull null,
                name = o.str("name").orEmpty(),
                title = o.str("title").orEmpty(),
                body = o.str("body").orEmpty(),
                icon = o.str("icon"),
                live = o.str("live") == "true",
                greetedAt = o.str("greetedAt")?.let(::millis),
                packs = o.long("packs").toInt(),
                nextAt = o.str("nextAt")?.let(::millis),
                yearly = o.str("yearly") == "true",
                auto = o.str("auto") != "false",
            )
        }

    fun items(pack: ContentPack): JsonArray = buildJsonArray {
        if (pack.kind == PackKind.THEMES) {
            pack.themes.forEach { t ->
                addJsonObject { put("id", t.id); put("name", t.name); put("from", hex(t.from)); put("to", hex(t.to)); put("text", hex(t.text)) }
            }
        } else {
            pack.files.forEach { f -> addJsonObject { put("path", f.path); put("size", f.size) } }
        }
    }

    fun write(pack: ContentPack): String = buildJsonObject {
        put("id", pack.id)
        put("kind", pack.kind.name.lowercase())
        put("name", pack.name)
        put("description", pack.description)
        put("verifiedOnly", pack.verifiedOnly)
        put("version", pack.version)
        put("size", pack.size)
        put("items", items(pack))
        pack.occasion?.let { put("occasion", it) }
        pack.bundle?.let { put("bundle", it) }
        put("bundleOrder", pack.bundleOrder)
    }.toString()

    fun list(text: String): List<ContentPack> =
        (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::pack) }
}

/** The pictures a pack's files are saved as on the phone: the last part of their path. */
internal fun packFileName(path: String): String = path.substringAfterLast('/')

/**
 * Packs on this phone, in files/packs/<id>/ with a pack.json beside the pictures. A download goes into a
 * separate folder first and replaces the old one only when complete, so a pack is never half there.
 */
internal class RelayPacks(
    context: Context,
    private val client: SupabaseClient,
    private val now: () -> Long = System::currentTimeMillis,
) : ContentPacks {
    private val root = File(context.filesDir, "packs").apply { mkdirs() }
    private val store = context.getSharedPreferences("packs", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val downloadGate = Mutex()

    private val _catalog = MutableStateFlow(PackJson.list(store.getString(CATALOG, null) ?: "[]"))
    override val catalog: StateFlow<List<ContentPack>> = _catalog.asStateFlow()
    private val _installed = MutableStateFlow(readInstalled())
    override val installed: StateFlow<List<InstalledPack>> = _installed.asStateFlow()
    private val _downloading = MutableStateFlow<Map<String, Float>>(emptyMap())
    override val downloading: StateFlow<Map<String, Float>> = _downloading.asStateFlow()
    private val _eventIcon = MutableStateFlow(store.getString(EVENT, null))
    override val eventIcon: StateFlow<String?> = _eventIcon.asStateFlow()

    override suspend fun refresh(force: Boolean): AppResult<Unit> {
        runCatching { client.auth.awaitInitialization() }
        if (client.auth.currentSessionOrNull() == null) return AppResult.Success(Unit)
        refreshEvent()
        if (!force && now() - store.getLong(CHECKED, 0) < EVERY && store.contains(CATALOG)) return AppResult.Success(Unit)
        val loaded = attempt {
            client.postgrest.rpc("relay_packs").data
        }
        val text = when (loaded) {
            is AppResult.Success -> loaded.value
            is AppResult.Failure -> return loaded
        }
        val packs = PackJson.list(text)
        store.edit().putString(CATALOG, text).putLong(CHECKED, now()).apply()
        _catalog.value = packs
        // Taken down by the Relay team: gone from this phone too. A newer version: fetched by itself.
        val byId = packs.associateBy { it.id }
        _installed.value.forEach { have ->
            val latest = byId[have.pack.id]
            if (latest == null) remove(have.pack.id)
            else if (latest.version > have.pack.version) download(latest.id)
        }
        // A festival downloaded as a bundle stays whole: a part the Relay team adds later comes down by itself.
        // Parts only for Relay Verified wait for the person to tap them, since this side can't tell who's verified.
        val festivals = _installed.value.mapNotNull { have -> byId[have.pack.id]?.occasion }.toSet()
        val have = _installed.value.map { it.pack.id }.toSet()
        packs.filter { it.occasion in festivals && it.id !in have && !it.verifiedOnly }.forEach { download(it.id) }
        return AppResult.Success(Unit)
    }

    /** Cheap, so every time: an event icon shows up the next time the app opens. */
    private suspend fun refreshEvent() {
        runCatching { client.auth.awaitInitialization() }
        if (client.auth.currentSessionOrNull() == null) return
        val loaded = attempt {
            client.postgrest.rpc("relay_app_event").data
        }
        if (loaded !is AppResult.Success) return
        val icon = (runCatching { Json.parseToJsonElement(loaded.value) }.getOrNull() as? JsonObject)
            ?.let { (it["icon"] as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull }
            ?.takeIf { it in EVENT_ICONS }
        store.edit().putString(EVENT, icon).apply()
        _eventIcon.value = icon
    }

    override suspend fun download(id: String): AppResult<Unit> {
        val pack = _catalog.value.firstOrNull { it.id == id } ?: return fail(AppError.NotFound)
        val alreadyDownloading = downloadGate.withLock {
            if (id in _downloading.value) true
            else {
                _downloading.update { it + (id to 0f) }
                false
            }
        }
        if (alreadyDownloading) return AppResult.Success(Unit)
        try {
            return attempt {
                withContext(Dispatchers.IO) {
                    val temp = File(root, "$id.part").apply { deleteRecursively(); mkdirs() }
                    val total = pack.files.sumOf { it.size }.coerceAtLeast(1)
                    var done = 0L
                    for (file in pack.files) {
                        client.auth.awaitInitialization()
                        val bytes = client.storage.from(BUCKET).downloadAuthenticated(file.path)
                        File(temp, packFileName(file.path)).writeBytes(bytes)
                        done += file.size
                        _downloading.update { it + (id to (done.toFloat() / total).coerceIn(0f, 1f)) }
                    }
                    File(temp, MANIFEST).writeText(PackJson.write(pack))
                    lock.withLock {
                        val folder = File(root, id)
                        folder.deleteRecursively()
                        if (!temp.renameTo(folder)) error("rename failed")
                        folder.setLastModified(now())
                        _installed.value = readInstalled()
                    }
                }
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                downloadGate.withLock { _downloading.update { it - id } }
                withContext(Dispatchers.IO) { File(root, "$id.part").deleteRecursively() }
            }
        }
    }

    override suspend fun remove(id: String) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                File(root, id).deleteRecursively()
                _installed.value = readInstalled()
            }
        }
    }

    private fun readInstalled(): List<InstalledPack> =
        root.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.endsWith(".part") }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { folder ->
                val manifest = File(folder, MANIFEST).takeIf { it.exists() } ?: return@mapNotNull null
                val pack = runCatching { Json.parseToJsonElement(manifest.readText()) as? JsonObject }.getOrNull()
                    ?.let(PackJson::pack)?.takeIf { it.id == folder.name } ?: return@mapNotNull null
                val files = pack.files.map { File(folder, packFileName(it.path)) }.filter { it.exists() }
                InstalledPack(pack, files)
            }

    private companion object {
        const val MANIFEST = "pack.json"
        const val CATALOG = "catalog"
        const val CHECKED = "checked"
        const val EVENT = "eventIcon"
        val EVENT_ICONS = setOf("christmas", "newyear", "festival")
        const val EVERY = 3 * 60 * 60 * 1000L
    }
}

/** The Relay team's side: making, uploading, publishing and removing packs. Every call is checked on the server. */
internal class PackAdmin(private val context: Context, private val client: SupabaseClient) {

    suspend fun packs(): AppResult<List<ContentPack>> = attempt {
        client.auth.awaitInitialization()
        PackJson.list(client.postgrest.rpc("relay_admin_packs").data)
    }

    suspend fun upload(packId: String, kind: PackKind, file: Uri): AppResult<PackFile> {
        if (kind == PackKind.THEMES) return fail(AppError.InvalidInput("themes"))
        val encoded = withContext(Dispatchers.IO) { runCatching { encode(kind, file) }.getOrNull() }
            ?: return fail(AppError.UnsupportedType(context.contentResolver.getType(file).orEmpty()))
        val (bytes, ext, mime) = encoded
        val path = "packs/$packId/${UUID.randomUUID().toString().replace("-", "").take(20)}.$ext"
        return attempt {
            client.auth.awaitInitialization()
            client.storage.from(BUCKET).upload(path, bytes) { contentType = ContentType.parse(mime) }
            PackFile(path, bytes.size.toLong())
        }
    }

    suspend fun save(pack: ContentPack): AppResult<Int> = attempt {
        client.auth.awaitInitialization()
        val result = client.postgrest.rpc("relay_admin_save_pack", buildJsonObject {
            put("pack_id", pack.id)
            put("kind", pack.kind.name.lowercase())
            put("name", pack.name.trim())
            put("description", pack.description.trim())
            put("verified_only", pack.verifiedOnly)
            put("items", PackJson.items(pack))
        })
        result.data.trim().toIntOrNull() ?: 1
    }

    suspend fun eventIcon(): AppResult<String?> = attempt {
        client.auth.awaitInitialization()
        (Json.parseToJsonElement(client.postgrest.rpc("relay_app_event").data) as? JsonObject)
            ?.let { (it["icon"] as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull }
    }

    suspend fun setEventIcon(icon: String?): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_set_event_icon", buildJsonObject { if (icon == null) put("icon", JsonNull) else put("icon", icon) })
        Unit
    }

    suspend fun occasions(): AppResult<List<Occasion>> = attempt {
        client.auth.awaitInitialization()
        PackJson.occasions(client.postgrest.rpc("relay_admin_occasions").data)
    }

    suspend fun setOccasion(id: String, live: Boolean): AppResult<Boolean> = attempt {
        client.auth.awaitInitialization()
        val result = client.postgrest.rpc("relay_admin_set_occasion", buildJsonObject { put("occasion_id", id); put("live", live) }).data
        ((Json.parseToJsonElement(result) as? JsonObject)?.get("greeted") as? JsonPrimitive)?.contentOrNull == "true"
    }

    suspend fun saveOccasion(id: String, title: String, body: String): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_save_occasion", buildJsonObject { put("occasion_id", id); put("title", title.trim()); put("body", body.trim()) })
        Unit
    }

    suspend fun planOccasion(id: String, nextAt: Long?, yearly: Boolean, auto: Boolean): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_plan_occasion", buildJsonObject {
            put("occasion_id", id)
            if (nextAt == null) put("next_at", JsonNull) else put("next_at", java.time.Instant.ofEpochMilli(nextAt).toString())
            put("yearly", yearly)
            put("auto", auto)
        })
        Unit
    }

    suspend fun testOccasion(id: String): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_test_occasion", buildJsonObject { put("occasion_id", id) })
        Unit
    }

    suspend fun publish(id: String, publish: Boolean): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_publish_pack", buildJsonObject { put("pack_id", id); put("publish", publish) })
        Unit
    }

    suspend fun delete(id: String): AppResult<Unit> = attempt {
        client.auth.awaitInitialization()
        client.postgrest.rpc("relay_admin_delete_pack", buildJsonObject { put("pack_id", id) })
        tidy(id, emptyList())
    }

    /** Best effort: a leftover file costs only space. */
    suspend fun tidy(id: String, keep: List<String>) {
        runCatching {
            val bucket = client.storage.from(BUCKET)
            val stale = bucket.list("packs/$id").map { "packs/$id/${it.name}" }.filter { it !in keep }
            if (stale.isNotEmpty()) bucket.delete(stale)
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    /** Stickers: 512 px WebP (a GIF as it is). Wallpapers: up to 1600 px WebP. */
    private fun encode(kind: PackKind, file: Uri): Triple<ByteArray, String, String>? {
        val mime = context.contentResolver.getType(file).orEmpty()
        if (kind == PackKind.STICKERS && mime == "image/gif") {
            val raw = context.contentResolver.openInputStream(file)?.use { it.readBytes() } ?: return null
            return if (raw.size <= 2 * 1024 * 1024) Triple(raw, "gif", "image/gif") else null
        }
        val side = if (kind == PackKind.STICKERS) 512 else 1600
        val bitmap = decode(file, side) ?: return null
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bitmap.compress(format, if (kind == PackKind.STICKERS) 90 else 82, out)
        bitmap.recycle()
        return Triple(out.toByteArray(), "webp", "image/webp")
    }

    private fun decode(file: Uri, side: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, file)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, side.toFloat() / maxOf(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(file)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
        val decoded = context.contentResolver.openInputStream(file)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val scale = minOf(1f, side.toFloat() / maxOf(decoded.width, decoded.height))
        if (scale >= 1f) return decoded
        return Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
            .also { if (it !== decoded) decoded.recycle() }
    }
}
