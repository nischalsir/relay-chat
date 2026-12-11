package com.talkora.core.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ContactMatch
import com.talkora.core.contracts.ContactsFound
import com.talkora.core.contracts.PhoneContact
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MyPhone
import com.talkora.core.contracts.PhoneRepository
import com.talkora.core.contracts.Phones
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.util.Locale

@Serializable
internal data class MyPhoneRow(
    val e164: String,
    val country: String? = null,
    val discoverable: Boolean = true,
)

@Serializable
internal data class ContactMatchRow(
    val hash: String,
    @SerialName("user_id") val userId: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val state: String? = null,
)

/** Most numbers one look at the contacts sends; the server refuses more. */
private const val MAX_CONTACTS = 5000

internal class SupabasePhoneRepository(
    private val context: Context,
    private val client: SupabaseClient,
) : PhoneRepository {
    /** Null until asked; false while the server has no phone numbers (its migration isn't applied). */
    @Volatile private var serverKnows: Boolean? = null

    override suspend fun available(): Boolean {
        serverKnows?.let { return it }
        mine()
        // Offline or some other trouble: assume it can, so signup still asks for the number.
        return serverKnows ?: true
    }

    override suspend fun mine(): AppResult<MyPhone?> = probe("my_phone", fallback = null) {
        rpc("my_phone").decodeList<MyPhoneRow>().firstOrNull()?.let { MyPhone(it.e164, it.country, it.discoverable) }
    }

    override suspend fun save(e164: String, country: String?): AppResult<String> = attempt {
        rpc("set_my_phone") {
            put("e164", e164)
            put("country", country)
        }.decodeAs<String>()
    }

    override suspend fun clear(): AppResult<Unit> = attempt { rpc("clear_my_phone"); Unit }

    override suspend fun setDiscoverable(on: Boolean): AppResult<Unit> = attempt {
        rpc("set_phone_discoverable") { put("visible", on) }
        Unit
    }

    override suspend fun findContacts(): AppResult<ContactsFound> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return AppResult.Failure(AppError.PermissionMissing(Manifest.permission.READ_CONTACTS))
        }
        val region = (mine() as? AppResult.Success)?.value?.country ?: homeRegion()
        val contacts = withContext(Dispatchers.IO) { readContacts(region) }
        if (contacts.isEmpty()) return AppResult.Success(ContactsFound())
        // Only the scrambled copies leave the phone; the names stay here to label the matches.
        val byHash = contacts.entries.associate { (number, name) -> Phones.hash(number) to name }
        val matched = HashSet<String>()
        val onRelay = probe("match_contacts", fallback = emptyList()) {
            rpc("match_contacts") { putJsonArray("hashes") { byHash.keys.take(MAX_CONTACTS).forEach { add(it) } } }
                .decodeList<ContactMatchRow>()
                .distinctBy { it.userId }
                .map { row ->
                    matched += row.hash.lowercase()
                    ContactMatch(
                        user = UserId(row.userId),
                        username = row.username.orEmpty(),
                        displayName = row.displayName.orEmpty(),
                        photo = row.avatarPath?.takeIf { it.isNotBlank() }?.let { MediaRef("avatars/$it") },
                        contactName = byHash[row.hash].orEmpty(),
                        state = when (row.state) {
                            "friend" -> FriendState.FRIEND
                            "incoming" -> FriendState.INCOMING
                            "outgoing" -> FriendState.OUTGOING
                            else -> null
                        },
                    )
                }
                .sortedBy { it.contactName.ifBlank { it.name }.lowercase() }
        }
        if (onRelay is AppResult.Failure) return onRelay
        val people = (onRelay as AppResult.Success).value
        // Everyone else, to invite: once per person (by name), read on this phone and never sent anywhere.
        val found = people.mapTo(HashSet()) { it.contactName }
        val notOnRelay = contacts.entries
            .filter { (number, name) -> name.isNotBlank() && name !in found && Phones.hash(number) !in matched }
            .distinctBy { it.value.lowercase() }
            .map { PhoneContact(name = it.value, e164 = it.key) }
            .sortedBy { it.name.lowercase() }
        return AppResult.Success(ContactsFound(people, notOnRelay))
    }

    /** Every number in the contacts as +977..., with the name it is saved under. */
    private fun readContacts(region: String): Map<String, String> {
        val found = LinkedHashMap<String, String>()
        val columns = arrayOf(
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        )
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, columns, null, null, null)?.use { c ->
            while (c.moveToNext() && found.size < MAX_CONTACTS) {
                val normalized = c.getString(1)?.takeIf { it.startsWith("+") }
                val number = normalized?.let { Phones.normalise(it, region) }
                    ?: c.getString(0)?.let { Phones.normalise(it, region) }
                    ?: continue
                found.putIfAbsent(number, c.getString(2).orEmpty())
            }
        }
        return found
    }

    /** The country of the SIM, or of the network, or of the phone's language. */
    private fun homeRegion(): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            .map { it.uppercase() }
            .firstOrNull { it.length == 2 && Phones.codeOf(it) != 0 }
            ?: "NP"
    }

    /** [block], noting whether the server has [function] at all. */
    private suspend fun <T> probe(function: String, fallback: T, block: suspend () -> T): AppResult<T> = try {
        AppResult.Success(block()).also { serverKnows = true }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (missingFunction(e, function)) {
            serverKnows = false
            AppResult.Success(fallback)
        } else {
            AppResult.Failure(e.toAppError())
        }
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}
