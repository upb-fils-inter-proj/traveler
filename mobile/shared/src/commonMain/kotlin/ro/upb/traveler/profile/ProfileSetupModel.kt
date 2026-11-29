package ro.upb.traveler.profile

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.ProfileDto
import ro.upb.traveler.api.ProfileRequest
import ro.upb.traveler.api.SaveProfileResult
import ro.upb.traveler.api.SendCodeResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.saveProfile
import ro.upb.traveler.api.sendPhoneCode

enum class ProfileStep { Form, Code }

/** What went wrong, for the message under the form. Each one has a Romanian and an English text. */
enum class ProfileMessage {
    CodeInvalid,
    CodeExpired,

    /** Too many wrong codes: the user has to ask for a new one. */
    TooManyAttempts,
    PhoneAlreadyUsed,
    PhoneRejected,

    /** 429: wait [ProfileSetupState.resendSeconds] seconds. */
    RateLimited,
    NoInternet,
    ServerError,
}

/**
 * All the state of the profile screen. The typed values are never cleared by an error: only a new account
 * or a sign-out resets them.
 */
data class ProfileSetupState(
    val step: ProfileStep = ProfileStep.Form,
    val firstName: String = "",
    val lastName: String = "",
    val phone: String = "",
    val code: String = "",
    val ageConfirmed: Boolean = false,
    /** `ro` or `en`, taken from the language of the app. */
    val language: String = "ro",
    /** The user tried to continue once: the errors of the fields are shown. */
    val showErrors: Boolean = false,
    val busy: Boolean = false,
    /** Seconds until a new code can be asked for (after a code was sent, or after a 429). */
    val resendSeconds: Int = 0,
    /** A 429 is being waited out: the code cannot be sent from the form either. */
    val rateLimited: Boolean = false,
    val message: ProfileMessage? = null,
    /** The server refused the phone number (taken by another account, or not valid). Cleared when it is edited. */
    val serverPhoneError: ProfileMessage? = null,
    /** The server said the age was not confirmed. */
    val serverAgeError: Boolean = false,
    /** The profile is saved and the session refreshed. */
    val saved: Boolean = false,
) {
    val firstNameError: NameError? get() = if (showErrors) validateName(firstName) else null
    val lastNameError: NameError? get() = if (showErrors) validateName(lastName) else null
    val phoneError: PhoneError? get() = if (showErrors) validatePhone(phone) else null
    val codeError: CodeError? get() = if (showErrors && step == ProfileStep.Code) validateCode(code) else null

    /** The warning about the age shows after the first try, or when the server asked for it. */
    val ageWarning: Boolean get() = !ageConfirmed && (showErrors || serverAgeError)

    val formValid: Boolean
        get() = validateName(firstName) == null && validateName(lastName) == null &&
            validatePhone(phone) == null && ageConfirmed

    val canSendCode: Boolean get() = !busy && !(rateLimited && resendSeconds > 0)
    val canResend: Boolean get() = !busy && resendSeconds == 0
}

/**
 * The state holder of the profile screen: form, then the SMS code, then the save. It lives as long as the
 * sign-in (it is held by `AuthManager`), so the typed values survive the change of step, the rotation of the
 * screen and every error. [onSaved] runs after `PUT /me/profile` succeeded and refreshes the session.
 */
class ProfileSetupModel(
    private val api: TouristApi,
    private val scope: CoroutineScope,
    private val onSaved: suspend (ProfileDto) -> Unit,
    private val resendCooldownSeconds: Int = RESEND_COOLDOWN_SECONDS,
) {
    private val mutableState = MutableStateFlow(ProfileSetupState())
    val state: StateFlow<ProfileSetupState> = mutableState.asStateFlow()
    private var countdown: Job? = null

    /** Sets the language sent with the profile, from the language of the app (`ro` or `en`). */
    fun setLanguage(language: String) {
        val code = if (language == "en") "en" else "ro"
        mutableState.update { it.copy(language = code) }
    }

    fun onFirstName(value: String) = mutableState.update { it.copy(firstName = value) }

    fun onLastName(value: String) = mutableState.update { it.copy(lastName = value) }

    fun onPhone(value: String) = mutableState.update {
        // Editing the number clears what the server said about it.
        it.copy(phone = value, serverPhoneError = null, message = if (it.message in PHONE_MESSAGES) null else it.message)
    }

    fun onAgeConfirmed(value: Boolean) = mutableState.update { it.copy(ageConfirmed = value, serverAgeError = false) }

    fun onCode(value: String) = mutableState.update { it.copy(code = value.filter { c -> c in '0'..'9' }.take(MAX_CODE_LENGTH)) }

    /** "Send code" on the form. Nothing is sent while a field is wrong or the age is not confirmed. */
    fun submitForm() {
        val current = mutableState.value
        if (current.busy) return
        mutableState.update { it.copy(showErrors = true) }
        if (!current.formValid || !current.canSendCode) return
        sendCode(fromForm = true)
    }

    /** "Send a new code" on the code step. */
    fun resend() {
        val current = mutableState.value
        if (current.busy || current.step != ProfileStep.Code || !current.canResend) return
        sendCode(fromForm = false)
    }

    /** Back to the form to correct the number or the names. The typed values stay. */
    fun editDetails() = mutableState.update {
        if (it.busy) it else it.copy(step = ProfileStep.Form, message = null, code = "")
    }

    /** "Confirm" on the code step. */
    fun submitCode() {
        val current = mutableState.value
        if (current.busy || current.step != ProfileStep.Code) return
        mutableState.update { it.copy(showErrors = true) }
        // Re-check everything before the request: the age must be confirmed and the code well formed.
        val phone = normalizePhone(current.phone)
        if (!current.formValid || phone == null || validateCode(current.code) != null) return
        mutableState.update { it.copy(busy = true, message = null) }
        scope.launch {
            val result = try {
                api.saveProfile(
                    ProfileRequest(
                        firstName = current.firstName.trim(),
                        lastName = current.lastName.trim(),
                        phone = phone,
                        code = current.code.trim(),
                        ageConfirmed = current.ageConfirmed,
                        language = current.language,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(busy = false, message = failure(e)) }
                return@launch
            }
            handleSave(result)
        }
    }

    /** Forgets everything: another account signs in, or the user signed out. */
    fun reset() {
        countdown?.cancel()
        countdown = null
        mutableState.value = ProfileSetupState(language = mutableState.value.language)
    }

    private fun sendCode(fromForm: Boolean) {
        val phone = normalizePhone(mutableState.value.phone) ?: return
        mutableState.update { it.copy(busy = true, message = null, serverPhoneError = null) }
        scope.launch {
            val result = try {
                api.sendPhoneCode(phone)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(busy = false, message = failure(e)) }
                return@launch
            }
            when (result) {
                SendCodeResult.Sent -> {
                    mutableState.update {
                        it.copy(busy = false, step = ProfileStep.Code, code = "", rateLimited = false, message = null)
                    }
                    startCountdown(resendCooldownSeconds)
                }
                SendCodeResult.PhoneInvalid -> mutableState.update {
                    it.copy(busy = false, step = ProfileStep.Form, message = ProfileMessage.PhoneRejected, serverPhoneError = ProfileMessage.PhoneRejected)
                }
                SendCodeResult.PhoneAlreadyUsed -> mutableState.update {
                    it.copy(busy = false, step = ProfileStep.Form, message = ProfileMessage.PhoneAlreadyUsed, serverPhoneError = ProfileMessage.PhoneAlreadyUsed)
                }
                is SendCodeResult.RateLimited -> {
                    mutableState.update { it.copy(busy = false, rateLimited = true, message = ProfileMessage.RateLimited) }
                    startCountdown(result.retryAfterSeconds)
                }
            }
        }
    }

    private suspend fun handleSave(result: SaveProfileResult) {
        when (result) {
            is SaveProfileResult.Saved -> {
                // The session is refreshed before the screen changes, so that the app opens the map.
                try {
                    onSaved(result.profile)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The profile is saved. The session is refreshed at the next start if this failed.
                }
                countdown?.cancel()
                mutableState.update { it.copy(busy = false, saved = true, message = null) }
            }
            SaveProfileResult.AgeNotConfirmed -> mutableState.update {
                it.copy(busy = false, step = ProfileStep.Form, serverAgeError = true, ageConfirmed = false, message = null)
            }
            is SaveProfileResult.FieldErrors -> mutableState.update {
                // The client rules should have caught these: go back to the form, where the errors show.
                val phoneRefused = "phone" in result.errors
                it.copy(
                    busy = false,
                    step = ProfileStep.Form,
                    showErrors = true,
                    message = if (phoneRefused) ProfileMessage.PhoneRejected else ProfileMessage.ServerError,
                    serverPhoneError = if (phoneRefused) ProfileMessage.PhoneRejected else null,
                )
            }
            SaveProfileResult.CodeInvalid -> mutableState.update { it.copy(busy = false, message = ProfileMessage.CodeInvalid) }
            SaveProfileResult.CodeExpired -> {
                mutableState.update { it.copy(busy = false, message = ProfileMessage.CodeExpired, resendSeconds = 0) }
                countdown?.cancel()
            }
            SaveProfileResult.TooManyAttempts -> {
                mutableState.update { it.copy(busy = false, message = ProfileMessage.TooManyAttempts, resendSeconds = 0) }
                countdown?.cancel()
            }
            SaveProfileResult.PhoneAlreadyUsed -> mutableState.update {
                it.copy(busy = false, step = ProfileStep.Form, message = ProfileMessage.PhoneAlreadyUsed, serverPhoneError = ProfileMessage.PhoneAlreadyUsed)
            }
            is SaveProfileResult.RateLimited -> {
                mutableState.update { it.copy(busy = false, rateLimited = true, message = ProfileMessage.RateLimited) }
                startCountdown(result.retryAfterSeconds)
            }
        }
    }

    private fun failure(e: Exception): ProfileMessage =
        if (e is NetworkException) ProfileMessage.NoInternet else ProfileMessage.ServerError

    private fun startCountdown(seconds: Int) {
        countdown?.cancel()
        mutableState.update { it.copy(resendSeconds = seconds) }
        countdown = scope.launch {
            var left = seconds
            while (left > 0) {
                delay(1_000)
                left--
                mutableState.update { it.copy(resendSeconds = left, rateLimited = it.rateLimited && left > 0, message = if (left == 0 && it.message == ProfileMessage.RateLimited) null else it.message) }
            }
        }
    }

    companion object {
        /** Seconds before "send a new code" is offered again. */
        const val RESEND_COOLDOWN_SECONDS = 60
        private val PHONE_MESSAGES = setOf(ProfileMessage.PhoneAlreadyUsed, ProfileMessage.PhoneRejected)
    }
}
