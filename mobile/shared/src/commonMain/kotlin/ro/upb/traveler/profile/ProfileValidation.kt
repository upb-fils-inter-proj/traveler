package ro.upb.traveler.profile

/** Longest first or last name the backend accepts. */
const val MAX_NAME_LENGTH = 80

/** The code of the SMS has 4 to 10 digits (the backend accepts up to 10 characters). */
const val MIN_CODE_LENGTH = 4
const val MAX_CODE_LENGTH = 10

enum class NameError { Required, TooLong }

enum class PhoneError { Required, Invalid }

enum class CodeError { Required, Invalid }

/** A name is trimmed, then it must have 1 to [MAX_NAME_LENGTH] characters. */
fun validateName(raw: String): NameError? {
    val name = raw.trim()
    return when {
        name.isEmpty() -> NameError.Required
        name.length > MAX_NAME_LENGTH -> NameError.TooLong
        else -> null
    }
}

private val E164 = Regex("^\\+[1-9][0-9]{7,14}$")
private val ROMANIAN_MOBILE = Regex("^07[0-9]{8}$")
private val SEPARATORS = Regex("[\\s\\-.()]")

/**
 * The number in E.164 form, or null when it is not valid. Same rules as the backend: spaces, dashes, dots and
 * brackets are ignored, `00` stands for `+`, and a Romanian mobile number `07xx xxx xxx` becomes `+407xxxxxxxx`.
 * Any other national format is refused.
 */
fun normalizePhone(raw: String): String? {
    var number = raw.trim().replace(SEPARATORS, "")
    if (number.startsWith("00")) {
        number = "+" + number.substring(2)
    } else if (ROMANIAN_MOBILE.matches(number)) {
        number = "+40" + number.substring(1)
    }
    return number.takeIf { E164.matches(it) }
}

fun validatePhone(raw: String): PhoneError? =
    when {
        raw.isBlank() -> PhoneError.Required
        normalizePhone(raw) == null -> PhoneError.Invalid
        else -> null
    }

fun validateCode(raw: String): CodeError? {
    val code = raw.trim()
    return when {
        code.isEmpty() -> CodeError.Required
        code.length !in MIN_CODE_LENGTH..MAX_CODE_LENGTH || !code.all { it in '0'..'9' } -> CodeError.Invalid
        else -> null
    }
}
