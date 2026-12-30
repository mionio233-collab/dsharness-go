package io.github.hakunm.deepseekharness.ui

/** Mirrors account-service field rules without making network requests for incomplete forms. */
internal object AccountAuthValidation {
    fun email(value: String): Boolean = value.trim().let {
        it.length <= 254 && it.matches(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
    }
    fun username(value: String): Boolean = value.trim().matches(Regex("[a-zA-Z0-9_]{4,20}"))
    fun password(value: String): Boolean = value.length in 8..256 && value.any { it in 'a'..'z' || it in 'A'..'Z' } && value.any { it in '0'..'9' }
    fun code(value: String): Boolean = value.matches(Regex("[0-9]{6}"))
    fun registration(username: String, password: String, confirmation: String): Boolean =
        this.username(username) && this.password(password) && password == confirmation
}
