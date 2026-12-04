package com.talkora.core.contracts

/**
 * What makes a Relay password strong enough, for signup, reset and change alike: 8+ characters, upper and lower
 * case letters and a number, not a common password, and nothing from the person's own name, username or email.
 */
object PasswordRules {
    const val MIN_LENGTH = 8

    enum class Rule(val label: String) {
        LENGTH("At least $MIN_LENGTH characters"),
        UPPER("An uppercase letter (A–Z)"),
        LOWER("A lowercase letter (a–z)"),
        DIGIT("A number (0–9)"),
        NOT_PERSONAL("Doesn't contain your name, username or email"),
        NOT_COMMON("Not a common password"),
    }

    private val common = setOf(
        "password", "password1", "password123", "passw0rd", "12345678", "123456789", "1234567890", "qwerty123",
        "qwertyuiop", "iloveyou", "11111111", "00000000", "abc12345", "abcd1234", "admin123", "welcome1",
        "letmein1", "relay123", "relaychat", "football", "baseball", "sunshine", "princess", "starwars",
    )

    /** Pieces of a name, username or email (before the @) that must not appear in the password. */
    fun personalWords(vararg sources: String?): List<String> = sources.filterNotNull()
        .flatMap { source -> source.substringBefore('@').split(' ', '.', '_', '-', '+') + source.substringBefore('@') }
        .map { it.trim().lowercase() }
        .filter { it.length >= 3 }
        .distinct()

    /** The rules [password] breaks; empty means it is strong enough. */
    fun broken(password: String, personal: List<String> = emptyList()): List<Rule> {
        val lower = password.lowercase()
        return buildList {
            if (password.length < MIN_LENGTH) add(Rule.LENGTH)
            if (password.none { it.isUpperCase() }) add(Rule.UPPER)
            if (password.none { it.isLowerCase() }) add(Rule.LOWER)
            if (password.none { it.isDigit() }) add(Rule.DIGIT)
            if (personal.any { it.length >= 3 && it in lower }) add(Rule.NOT_PERSONAL)
            if (lower in common || lower.toSet().size <= 2) add(Rule.NOT_COMMON)
        }
    }

    fun isStrong(password: String, personal: List<String> = emptyList()): Boolean = broken(password, personal).isEmpty()

    /** One plain sentence for the first broken rule, or null. */
    fun problem(password: String, personal: List<String> = emptyList()): String? = when (broken(password, personal).firstOrNull()) {
        null -> null
        Rule.LENGTH -> "Password must be at least $MIN_LENGTH characters."
        Rule.UPPER, Rule.LOWER -> "Use both uppercase and lowercase letters in your password."
        Rule.DIGIT -> "Add at least one number to your password."
        Rule.NOT_PERSONAL -> "Your password can't contain your name, username or email."
        Rule.NOT_COMMON -> "That password is too common. Pick something harder to guess."
    }
}
