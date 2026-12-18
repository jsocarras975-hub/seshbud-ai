package com.seshbud.ai

/** Pure helpers kept free of Android APIs so they can be unit-tested on the JVM. */
internal object SeshBudLogic {
    val personas = listOf("classic", "comedian", "chill", "coach")

    fun buildApiUrl(baseUrl: String, path: String): String =
        baseUrl.trimEnd('/') + if (path.startsWith("/")) path else "/$path"

    fun isValidPassword(password: String): Boolean = password.length in 10..128

    fun isValidEmail(email: String): Boolean {
        val trimmed = email.trim()
        return trimmed.length in 3..254 && trimmed.count { it == '@' } == 1 &&
            trimmed.substringBefore('@').isNotBlank() &&
            trimmed.substringAfter('@').contains('.')
    }
}
