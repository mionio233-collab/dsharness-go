package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.*
import org.junit.Test

class AccountAuthValidationTest {
    @Test fun usernameMatchesServiceRules() {
        for (value in listOf("user_1", "USER_1", "1234", " user_1 ", "a".repeat(20))) assertTrue(value, AccountAuthValidation.username(value))
        for (value in listOf("abc", "a".repeat(21), "user name", "测试用户", "user@example.com")) assertFalse(value, AccountAuthValidation.username(value))
    }

    @Test fun invalidRegistrationCannotConsumeAnEmailProof() {
        assertTrue(AccountAuthValidation.registration("user_1", "password1", "password1"))
        assertFalse(AccountAuthValidation.registration("user", "password1", "different1"))
        assertFalse(AccountAuthValidation.registration("", "password1", "password1"))
        assertFalse(AccountAuthValidation.registration("user", "short1", "short1"))
        assertFalse(AccountAuthValidation.registration("user", "abcdefgh", "abcdefgh"))
        assertFalse(AccountAuthValidation.registration("user", "12345678", "12345678"))
    }

    @Test fun passwordLimitAndAsciiRulesMatchServer() {
        assertTrue(AccountAuthValidation.password("P" + "1".repeat(255)))
        assertFalse(AccountAuthValidation.password("P" + "1".repeat(256)))
        assertFalse(AccountAuthValidation.password("password１"))
    }

    @Test fun verificationRequiresAnEmailAndSixAsciiDigits() {
        assertTrue(AccountAuthValidation.email(" user@example.com "))
        for (value in listOf("", "user", "user@", "user name@example.com", "user@example.com\nother")) assertFalse(AccountAuthValidation.email(value))
        assertTrue(AccountAuthValidation.code("012345"))
        for (value in listOf("12345", "1234567", "１２３４５６", "12a456")) assertFalse(AccountAuthValidation.code(value))
    }
}
