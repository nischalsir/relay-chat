package com.talkora.core.contracts

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.security.MessageDigest
import java.util.Locale

/** My own number, as the server has it. */
data class MyPhone(
    /** Like +9779812345678. */
    val e164: String,
    /** Two letters, like NP; null when it was typed into the Relay chat. */
    val country: String?,
    /** Whether people who have this number in their contacts can find me. */
    val discoverable: Boolean,
)

/** Someone in the phone's contacts who uses Relay. */
data class ContactMatch(
    val user: UserId,
    val username: String,
    val displayName: String,
    val photo: MediaRef?,
    /** The name they have in the phone's contacts. */
    val contactName: String,
    /** Null when we aren't friends and no request was sent either way. */
    val state: FriendState?,
) {
    val name: String get() = displayName.ifBlank { username }
}

/** Someone in the phone's contacts who isn't on Relay yet. */
data class PhoneContact(
    val name: String,
    /** Like +9779812345678. */
    val e164: String,
)

/** What a look through the phone's contacts found. */
data class ContactsFound(
    val onRelay: List<ContactMatch> = emptyList(),
    /** Everyone else in the contacts, by name, to invite. Never sent anywhere. */
    val notOnRelay: List<PhoneContact> = emptyList(),
)

interface PhoneRepository {
    /** False until the server can keep phone numbers; screens then leave phone numbers out. */
    suspend fun available(): Boolean = false
    suspend fun mine(): AppResult<MyPhone?> = AppResult.Success(null)
    /** Gives back the number as saved, like +9779812345678. */
    suspend fun save(e164: String, country: String?): AppResult<String> = AppResult.Failure(AppError.Unknown)
    suspend fun clear(): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    suspend fun setDiscoverable(on: Boolean): AppResult<Unit> = AppResult.Failure(AppError.Unknown)

    /**
     * Reads the phone's contacts (the permission must already be granted) and finds the people on Relay. Only scrambled
     * numbers leave the phone (see [Phones.hash]); the server keeps none of them.
     */
    suspend fun findContacts(): AppResult<ContactsFound> = AppResult.Success(ContactsFound())

    /** For tests and previews: a server that doesn't know phone numbers. */
    object None : PhoneRepository
}

/** Country codes, flags and number checks, with Google's libphonenumber. */
object Phones {
    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    data class Country(val region: String, val code: Int, val name: String) {
        val flag: String get() = flagOf(region)
    }

    /** NP -> 🇳🇵. */
    fun flagOf(region: String?): String {
        val r = region?.uppercase().orEmpty()
        if (r.length != 2 || r.any { it !in 'A'..'Z' }) return "🌐"
        return String(Character.toChars(0x1F1E6 + (r[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (r[1] - 'A')))
    }

    /** Every country that has a calling code, by name. */
    fun countries(locale: Locale = Locale.getDefault()): List<Country> = util.supportedRegions
        .map { Country(it, util.getCountryCodeForRegion(it), Locale("", it).getDisplayCountry(locale).ifBlank { it }) }
        .sortedBy { it.name.lowercase(locale) }

    /** NP -> 977; 0 when unknown. */
    fun codeOf(region: String): Int = util.getCountryCodeForRegion(region.uppercase())

    /** 977 -> NP, 1 -> US; null when no country uses the code. */
    fun regionOf(code: Int): String? = util.getRegionCodeForCountryCode(code).takeIf { it != "ZZ" }

    /** Whether some country uses [code] and [region] is one of them (+1 is shared by the US, Canada and others). */
    fun regionHasCode(region: String, code: Int): Boolean = codeOf(region) == code && code != 0

    /** A full number from the country code and the rest; null unless it is a real number in that country. */
    fun e164(code: Int, national: String): String? {
        val digits = national.filter { it.isDigit() }
        if (code <= 0 || digits.length < 4) return null
        return runCatching {
            val number = util.parse("+$code$digits", null)
            if (util.isValidNumber(number)) util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164) else null
        }.getOrNull()
    }

    /** Splits +9779812345678 into 977 and 9812345678; null when it doesn't read as a number. */
    fun split(raw: String): Pair<Int, String>? = runCatching {
        val number = util.parse(raw.trim(), null)
        number.countryCode to util.getNationalSignificantNumber(number)
    }.getOrNull()

    /**
     * A number as written in the phone's contacts, like "098-123 45678" or "+44 7700 900123". Numbers without a
     * country code are read as numbers in [region]. Null when it can't be a phone number.
     */
    fun normalise(raw: String, region: String): String? = runCatching {
        val number = util.parse(raw, region.uppercase())
        if (util.isPossibleNumber(number)) util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164) else null
    }.getOrNull()

    /** +9779812345678 -> +977 981-2345678. */
    fun pretty(e164: String): String = runCatching {
        util.format(util.parse(e164, null), PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL)
    }.getOrDefault(e164)

    /**
     * The scrambled copy of a number that is sent instead of the number. The server works out the same thing for each
     * person's own number (private.phone_hash), so a match means the same number.
     */
    fun hash(e164: String): String = MessageDigest.getInstance("SHA-256")
        .digest("relay-contacts-v1:$e164".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
