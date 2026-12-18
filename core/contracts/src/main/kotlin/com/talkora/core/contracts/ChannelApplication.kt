package com.talkora.core.contracts

import android.net.Uri

/** What a channel is for, as the application asks it. */
enum class ChannelKind(val wire: String, val label: String) {
    SHOP("shop", "Shop / business"),
    SCHOOL("school", "School / college"),
    CLUB("club", "Club / community"),
    CREATOR("creator", "Creator"),
    NEWS("news", "News / info"),
    OTHER("other", "Other");

    companion object {
        fun of(wire: String?): ChannelKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** The ID card an applicant shows. */
enum class IdType(val wire: String, val label: String) {
    CITIZENSHIP("citizenship", "Citizenship"),
    PASSPORT("passport", "Passport"),
    LICENCE("licence", "Driving licence"),
    NATIONAL_ID("national_id", "National ID");

    companion object {
        fun of(wire: String?): IdType? = entries.firstOrNull { it.wire == wire }
    }
}

/** A channel application as it is being filled in. Photos are picked from the phone; null keeps what was sent before. */
data class ChannelForm(
    val name: String = "",
    val kind: ChannelKind? = null,
    val about: String = "",
    val why: String = "",
    val link: String = "",
    val idName: String = "",
    val idType: IdType? = null,
    val idFront: Uri? = null,
    val idBack: Uri? = null,
    val consent: Boolean = false,
) {
    companion object {
        const val NAME_MAX = 50
        const val TEXT_MIN = 30
        const val TEXT_MAX = 300
        const val LINK_MAX = 200
        const val ID_NAME_MAX = 80
    }
}

private val LINK = Regex("^https?://\\S{3,}$")

/**
 * The first thing to fix before the form can be sent, as words for the applicant, or null. [hasFront] is whether a
 * front photo is picked now or was sent before.
 */
fun channelFormProblem(form: ChannelForm, hasFront: Boolean): String? {
    val link = form.link.trim()
    return when {
        form.name.trim().length !in 1..ChannelForm.NAME_MAX -> "Add a name"
        form.kind == null -> "Pick what kind of channel it is"
        form.about.trim().length !in ChannelForm.TEXT_MIN..ChannelForm.TEXT_MAX -> "Tell us what you'll post (at least 30 characters)"
        form.why.trim().length !in ChannelForm.TEXT_MIN..ChannelForm.TEXT_MAX -> "Tell us why you want a channel (at least 30 characters)"
        link.isNotEmpty() && (link.length > ChannelForm.LINK_MAX || !LINK.matches(link)) -> "Check the link — it should start with https://"
        form.idName.trim().length !in 2..ChannelForm.ID_NAME_MAX -> "Type your name as it is on your ID"
        form.idType == null -> "Pick your ID type"
        !hasFront -> "Add a photo of the front of your ID"
        !form.consent -> "Tick the box to confirm it's your real ID"
        else -> null
    }
}
