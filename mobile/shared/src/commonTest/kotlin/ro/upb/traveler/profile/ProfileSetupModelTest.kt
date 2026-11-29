@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.profile

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.ProfileDto
import ro.upb.traveler.api.ProfileRequest
import ro.upb.traveler.api.ProfileResult
import ro.upb.traveler.api.SaveProfileResult
import ro.upb.traveler.api.SendCodeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FakeProfileBackend : ProfileBackend {
    val sent = mutableListOf<String>()
    val saved = mutableListOf<ProfileRequest>()
    var sendAnswer: () -> SendCodeResult = { SendCodeResult.Sent }
    var saveAnswer: () -> SaveProfileResult = { SaveProfileResult.Saved(PROFILE) }
    var loadAnswer: () -> ProfileResult = { ProfileResult.Found(PROFILE) }

    override suspend fun sendCode(phone: String): SendCodeResult {
        sent += phone
        return sendAnswer()
    }

    override suspend fun save(profile: ProfileRequest): SaveProfileResult {
        saved += profile
        return saveAnswer()
    }

    override suspend fun load(): ProfileResult = loadAnswer()

    companion object {
        val PROFILE = ProfileDto("u1", "Ana", "Pop", "+40721234567", "ro", 120, "active")
    }
}

class ProfileSetupModelTest {
    private val backend = FakeProfileBackend()
    private var savedCalls = 0

    private fun TestScope.model() = ProfileSetupModel(backend, CoroutineScope(backgroundScope.coroutineContext), onSaved = { savedCalls++ })

    private fun ProfileSetupModel.fill(age: Boolean = true) {
        onFirstName("  Ana ")
        onLastName("Pop")
        onPhone("0721 234 567")
        onAgeConfirmed(age)
    }

    private suspend fun TestScope.toCodeStep(m: ProfileSetupModel) {
        m.fill()
        m.submitForm()
        runCurrent()
        assertEquals(ProfileStep.Code, m.state.value.step)
    }

    // ---- form validation

    @Test
    fun anEmptyFormSendsNothingAndShowsTheFieldErrors() = runTest {
        val m = model()
        m.submitForm()
        runCurrent()
        val s = m.state.value
        assertTrue(backend.sent.isEmpty())
        assertEquals(ProfileStep.Form, s.step)
        assertEquals(NameError.Required, s.firstNameError)
        assertEquals(NameError.Required, s.lastNameError)
        assertEquals(PhoneError.Required, s.phoneError)
    }

    @Test
    fun withoutTheAgeConfirmationNothingIsSentAndTheWarningShows() = runTest {
        val m = model()
        m.fill(age = false)
        m.submitForm()
        runCurrent()
        assertTrue(backend.sent.isEmpty())
        assertTrue(m.state.value.ageWarning)
        m.onAgeConfirmed(true)
        assertFalse(m.state.value.ageWarning)
    }

    @Test
    fun anInvalidPhoneIsRefusedBeforeTheRequest() = runTest {
        val m = model()
        m.fill()
        m.onPhone("12345")
        m.submitForm()
        runCurrent()
        assertTrue(backend.sent.isEmpty())
        assertEquals(PhoneError.Invalid, m.state.value.phoneError)
    }

    // ---- form -> code -> saved

    @Test
    fun theFormSendsTheCodeToTheNormalizedNumberAndMovesToTheCodeStep() = runTest {
        val m = model()
        toCodeStep(m)
        assertEquals(listOf("+40721234567"), backend.sent)
        assertEquals(ProfileSetupModel.RESEND_COOLDOWN_SECONDS, m.state.value.resendSeconds)
        assertNull(m.state.value.message)
    }

    @Test
    fun theCorrectCodeSavesTheProfileAndRefreshesTheSession() = runTest {
        val m = model()
        m.setLanguage("en")
        toCodeStep(m)
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        val body = backend.saved.single()
        assertEquals(ProfileRequest("Ana", "Pop", "+40721234567", "123456", true, "en"), body)
        assertEquals(1, savedCalls)
        assertTrue(m.state.value.saved)
        assertFalse(m.state.value.busy)
    }

    @Test
    fun theLanguageIsRomanianUnlessTheAppIsInEnglish() = runTest {
        val m = model()
        assertEquals("ro", m.state.value.language)
        m.setLanguage("en")
        assertEquals("en", m.state.value.language)
        m.setLanguage("fr")
        assertEquals("ro", m.state.value.language)
    }

    @Test
    fun aMalformedCodeIsRefusedBeforeTheRequest() = runTest {
        val m = model()
        toCodeStep(m)
        m.onCode("12")
        m.submitCode()
        runCurrent()
        assertTrue(backend.saved.isEmpty())
        assertEquals(CodeError.Invalid, m.state.value.codeError)
    }

    @Test
    fun theCodeFieldKeepsOnlyDigits() = runTest {
        val m = model()
        m.onCode("12 3-4a56")
        assertEquals("123456", m.state.value.code)
        m.onCode("123456789012")
        assertEquals("1234567890", m.state.value.code)
    }

    // ---- errors keep the data

    @Test
    fun aWrongCodeShowsTheMessageAndKeepsEverythingTyped() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.CodeInvalid }
        m.onCode("000000")
        m.submitCode()
        runCurrent()
        val s = m.state.value
        assertEquals(ProfileMessage.CodeInvalid, s.message)
        assertEquals(ProfileStep.Code, s.step)
        assertEquals("  Ana ", s.firstName)
        assertEquals("Pop", s.lastName)
        assertEquals("0721 234 567", s.phone)
        assertTrue(s.ageConfirmed)
        assertEquals("000000", s.code)
        assertFalse(s.saved)
        assertEquals(0, savedCalls)
        assertFalse(s.busy)
    }

    @Test
    fun anExpiredCodeShowsItsMessageAndAllowsANewCodeAtOnce() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.CodeExpired }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        assertEquals(ProfileMessage.CodeExpired, m.state.value.message)
        assertEquals(0, m.state.value.resendSeconds)
        assertTrue(m.state.value.canResend)
        m.resend()
        runCurrent()
        assertEquals(2, backend.sent.size)
        assertNull(m.state.value.message)
        assertEquals("", m.state.value.code)
        assertEquals("Pop", m.state.value.lastName)
    }

    @Test
    fun tooManyAttemptsOffersANewCode() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.TooManyAttempts }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        assertEquals(ProfileMessage.TooManyAttempts, m.state.value.message)
        assertTrue(m.state.value.canResend)
        m.resend()
        runCurrent()
        assertEquals(2, backend.sent.size)
        assertEquals(ProfileStep.Code, m.state.value.step)
    }

    @Test
    fun theServerAgeErrorSendsTheUserBackToTheFormWithTheWarning() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.AgeNotConfirmed }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        val s = m.state.value
        assertEquals(ProfileStep.Form, s.step)
        assertTrue(s.ageWarning)
        assertEquals("Pop", s.lastName)
        assertFalse(s.saved)
    }

    @Test
    fun aPhoneUsedByAnotherAccountShowsOnThePhoneFieldUntilItIsEdited() = runTest {
        val m = model()
        m.fill()
        backend.sendAnswer = { SendCodeResult.PhoneAlreadyUsed }
        m.submitForm()
        runCurrent()
        var s = m.state.value
        assertEquals(ProfileStep.Form, s.step)
        assertEquals(ProfileMessage.PhoneAlreadyUsed, s.serverPhoneError)
        assertEquals("0721 234 567", s.phone)
        m.onPhone("0722 000 000")
        s = m.state.value
        assertNull(s.serverPhoneError)
        assertNull(s.message)
    }

    @Test
    fun aPhoneUsedByAnotherAccountAtSaveTimeGoesBackToTheForm() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.PhoneAlreadyUsed }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        assertEquals(ProfileStep.Form, m.state.value.step)
        assertEquals(ProfileMessage.PhoneAlreadyUsed, m.state.value.serverPhoneError)
    }

    @Test
    fun theBackendRefusingThePhoneShowsAMessage() = runTest {
        val m = model()
        m.fill()
        backend.sendAnswer = { SendCodeResult.PhoneInvalid }
        m.submitForm()
        runCurrent()
        assertEquals(ProfileMessage.PhoneRejected, m.state.value.serverPhoneError)
    }

    @Test
    fun fieldErrorsFromTheServerGoBackToTheForm() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { SaveProfileResult.FieldErrors(mapOf("lastName" to "TOO_LONG")) }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        assertEquals(ProfileStep.Form, m.state.value.step)
        assertEquals(ProfileMessage.ServerError, m.state.value.message)
    }

    @Test
    fun aNetworkErrorKeepsTheDataAndAllowsATryAgain() = runTest {
        val m = model()
        m.fill()
        backend.sendAnswer = { throw NetworkException(RuntimeException("offline")) }
        m.submitForm()
        runCurrent()
        assertEquals(ProfileMessage.NoInternet, m.state.value.message)
        assertEquals("Pop", m.state.value.lastName)
        assertTrue(m.state.value.canSendCode)
        backend.sendAnswer = { SendCodeResult.Sent }
        m.submitForm()
        runCurrent()
        assertEquals(ProfileStep.Code, m.state.value.step)
    }

    @Test
    fun aServerErrorOnSaveKeepsTheCodeStep() = runTest {
        val m = model()
        toCodeStep(m)
        backend.saveAnswer = { throw RuntimeException("boom") }
        m.onCode("123456")
        m.submitCode()
        runCurrent()
        assertEquals(ProfileMessage.ServerError, m.state.value.message)
        assertEquals(ProfileStep.Code, m.state.value.step)
        assertEquals("123456", m.state.value.code)
    }

    @Test
    fun editingTheDetailsKeepsTheValuesAndDropsTheCode() = runTest {
        val m = model()
        toCodeStep(m)
        m.onCode("123456")
        m.editDetails()
        val s = m.state.value
        assertEquals(ProfileStep.Form, s.step)
        assertEquals("Pop", s.lastName)
        assertEquals("0721 234 567", s.phone)
        assertTrue(s.ageConfirmed)
        assertEquals("", s.code)
    }

    @Test
    fun resetForgetsEverything() = runTest {
        val m = model()
        toCodeStep(m)
        m.setLanguage("en")
        m.reset()
        val s = m.state.value
        assertEquals(ProfileStep.Form, s.step)
        assertEquals("", s.firstName)
        assertEquals(0, s.resendSeconds)
        assertEquals("en", s.language)
    }

    @Test
    fun aSecondTapWhileBusyIsIgnored() = runTest {
        val m = model()
        m.fill()
        m.submitForm()
        m.submitForm() // before the first one ran
        runCurrent()
        assertEquals(1, backend.sent.size)
    }

    // ---- resend countdown

    @Test
    fun theResendButtonWaitsForTheCooldown() = runTest {
        val m = model()
        toCodeStep(m)
        assertEquals(60, m.state.value.resendSeconds)
        assertFalse(m.state.value.canResend)
        m.resend()
        runCurrent()
        assertEquals(1, backend.sent.size)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(30, m.state.value.resendSeconds)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(0, m.state.value.resendSeconds)
        assertTrue(m.state.value.canResend)
        m.resend()
        runCurrent()
        assertEquals(2, backend.sent.size)
        assertEquals(60, m.state.value.resendSeconds) // the countdown starts again
    }

    @Test
    fun retryAfterOn429BlocksTheSendButtonForThatLong() = runTest {
        val m = model()
        m.fill()
        backend.sendAnswer = { SendCodeResult.RateLimited(42) }
        m.submitForm()
        runCurrent()
        var s = m.state.value
        assertEquals(ProfileStep.Form, s.step)
        assertEquals(ProfileMessage.RateLimited, s.message)
        assertEquals(42, s.resendSeconds)
        assertFalse(s.canSendCode)
        m.submitForm() // ignored while waiting
        runCurrent()
        assertEquals(1, backend.sent.size)

        advanceTimeBy(41_000)
        runCurrent()
        s = m.state.value
        assertEquals(1, s.resendSeconds)
        assertEquals(ProfileMessage.RateLimited, s.message)
        advanceTimeBy(1_000)
        runCurrent()
        s = m.state.value
        assertEquals(0, s.resendSeconds)
        assertNull(s.message)
        assertTrue(s.canSendCode)

        backend.sendAnswer = { SendCodeResult.Sent }
        m.submitForm()
        runCurrent()
        assertEquals(ProfileStep.Code, m.state.value.step)
        assertFalse(m.state.value.rateLimited)
    }

    @Test
    fun retryAfterOnAResendKeepsTheCodeStepAndShowsTheRemainingTime() = runTest {
        val m = model()
        toCodeStep(m)
        advanceTimeBy(60_000)
        runCurrent()
        backend.sendAnswer = { SendCodeResult.RateLimited(90) }
        m.resend()
        runCurrent()
        assertEquals(ProfileStep.Code, m.state.value.step)
        assertEquals(ProfileMessage.RateLimited, m.state.value.message)
        assertEquals(90, m.state.value.resendSeconds)
        assertFalse(m.state.value.canResend)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(80, m.state.value.resendSeconds)
    }

    @Test
    fun resendIsIgnoredOnTheFormStep() = runTest {
        val m = model()
        m.resend()
        runCurrent()
        assertTrue(backend.sent.isEmpty())
    }
}
