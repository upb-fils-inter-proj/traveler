package ro.upb.traveler.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProfileValidationTest {
    @Test
    fun namesAreTrimmedAndMustHave1To80Characters() {
        assertNull(validateName("Ana"))
        assertNull(validateName("  Ana  "))
        assertNull(validateName("A"))
        assertNull(validateName("Ștefan Țepeș"))
        assertNull(validateName("a".repeat(80)))
        assertNull(validateName(" " + "a".repeat(80) + " "))
        assertEquals(NameError.Required, validateName(""))
        assertEquals(NameError.Required, validateName("   "))
        assertEquals(NameError.TooLong, validateName("a".repeat(81)))
    }

    @Test
    fun e164NumbersAreAccepted() {
        assertEquals("+40721234567", normalizePhone("+40721234567"))
        assertEquals("+40721234567", normalizePhone(" +40 721 234 567 "))
        assertEquals("+14155552671", normalizePhone("+1 (415) 555-2671"))
        assertEquals("+40721234567", normalizePhone("+40.721.234.567"))
    }

    @Test
    fun romanianMobileAndDoubleZeroFormatsAreConverted() {
        assertEquals("+40721234567", normalizePhone("0721234567"))
        assertEquals("+40721234567", normalizePhone("0721 234 567"))
        assertEquals("+40721234567", normalizePhone("0040721234567"))
        assertEquals("+40721234567", normalizePhone("0040 721 234 567"))
    }

    @Test
    fun otherNumbersAreRefused() {
        assertNull(normalizePhone(""))
        assertNull(normalizePhone("0212345678")) // Romanian landline: only 07.. is converted
        assertNull(normalizePhone("072123456")) // too short
        assertNull(normalizePhone("07212345678")) // too long
        assertNull(normalizePhone("40721234567")) // no plus
        assertNull(normalizePhone("+0721234567")) // country code cannot start with 0
        assertNull(normalizePhone("+4072123")) // fewer than 8 digits
        assertNull(normalizePhone("+4072123456789012")) // more than 15 digits
        assertNull(normalizePhone("+40abc1234567"))
    }

    @Test
    fun phoneErrorsTellEmptyFromInvalid() {
        assertEquals(PhoneError.Required, validatePhone("  "))
        assertEquals(PhoneError.Invalid, validatePhone("123"))
        assertNull(validatePhone("0721 234 567"))
    }

    @Test
    fun codeHas4To10Digits() {
        assertNull(validateCode("123456"))
        assertNull(validateCode(" 1234 "))
        assertNull(validateCode("1234567890"))
        assertEquals(CodeError.Required, validateCode(""))
        assertEquals(CodeError.Invalid, validateCode("123"))
        assertEquals(CodeError.Invalid, validateCode("12345678901"))
        assertEquals(CodeError.Invalid, validateCode("12a456"))
    }

    @Test
    fun theFormNeedsTheAgeConfirmation() {
        val filled = ProfileSetupState(firstName = "Ana", lastName = "Pop", phone = "0721234567")
        assertEquals(false, filled.formValid)
        assertEquals(true, filled.copy(ageConfirmed = true).formValid)
        assertEquals(false, filled.copy(ageConfirmed = true, lastName = " ").formValid)
        assertEquals(false, filled.copy(ageConfirmed = true, phone = "12").formValid)
    }

    @Test
    fun errorsShowOnlyAfterTheFirstTry() {
        val empty = ProfileSetupState()
        assertNull(empty.firstNameError)
        assertEquals(false, empty.ageWarning)
        val tried = empty.copy(showErrors = true)
        assertEquals(NameError.Required, tried.firstNameError)
        assertEquals(PhoneError.Required, tried.phoneError)
        assertEquals(true, tried.ageWarning)
        assertEquals(true, empty.copy(serverAgeError = true).ageWarning)
    }
}
