package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.privacy.PrivacyModel
import ro.upb.traveler.profile.CodeError
import ro.upb.traveler.profile.NameError
import ro.upb.traveler.profile.PhoneError
import ro.upb.traveler.profile.ProfileMessage
import ro.upb.traveler.profile.ProfileSetupModel
import ro.upb.traveler.profile.ProfileSetupState
import ro.upb.traveler.profile.ProfileStep
import ro.upb.traveler.profile.ProfileTabModel
import ro.upb.traveler.profile.ProfileTabState
import ro.upb.traveler.profile.normalizePhone
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.complete_profile_title
import ro.upb.traveler.resources.profile_age_checkbox
import ro.upb.traveler.resources.profile_age_warning
import ro.upb.traveler.resources.profile_code_change_phone
import ro.upb.traveler.resources.profile_code_confirm
import ro.upb.traveler.resources.profile_code_label
import ro.upb.traveler.resources.profile_code_resend
import ro.upb.traveler.resources.profile_code_resend_wait
import ro.upb.traveler.resources.profile_code_sent
import ro.upb.traveler.resources.profile_code_title
import ro.upb.traveler.resources.profile_error_code_invalid_format
import ro.upb.traveler.resources.profile_error_code_required
import ro.upb.traveler.resources.profile_error_name_required
import ro.upb.traveler.resources.profile_error_name_too_long
import ro.upb.traveler.resources.profile_error_phone_invalid
import ro.upb.traveler.resources.profile_error_phone_required
import ro.upb.traveler.resources.profile_first_name
import ro.upb.traveler.resources.profile_form_intro
import ro.upb.traveler.resources.profile_last_name
import ro.upb.traveler.resources.profile_msg_code_expired
import ro.upb.traveler.resources.profile_msg_code_invalid
import ro.upb.traveler.resources.profile_msg_no_internet
import ro.upb.traveler.resources.profile_msg_phone_rejected
import ro.upb.traveler.resources.profile_msg_phone_used
import ro.upb.traveler.resources.profile_msg_rate_limited
import ro.upb.traveler.resources.profile_msg_rate_limited_now
import ro.upb.traveler.resources.profile_msg_server_error
import ro.upb.traveler.resources.profile_msg_too_many_attempts
import ro.upb.traveler.resources.profile_phone
import ro.upb.traveler.resources.profile_phone_hint
import ro.upb.traveler.resources.profile_saving
import ro.upb.traveler.resources.profile_send_code
import ro.upb.traveler.resources.profile_send_code_wait
import ro.upb.traveler.resources.profile_sending
import ro.upb.traveler.resources.profile_tab_error
import ro.upb.traveler.resources.profile_tab_loading
import ro.upb.traveler.resources.profile_tab_name
import ro.upb.traveler.resources.profile_tab_no_internet
import ro.upb.traveler.resources.profile_tab_not_found
import ro.upb.traveler.resources.profile_tab_phone
import ro.upb.traveler.resources.profile_tab_points
import ro.upb.traveler.resources.profile_tab_retry
import ro.upb.traveler.resources.profile_title
import ro.upb.traveler.resources.sign_out
import ro.upb.traveler.resources.signing_out

/**
 * The profile form of a new account: name, surname, phone and the age confirmation, then the SMS code.
 * The typed values live in [model], so errors and the change of step never clear them.
 */
@Composable
fun CompleteProfileScreen(model: ProfileSetupModel, modifier: Modifier = Modifier) {
    val state by model.state.collectAsState()
    val language = Locale.current.language
    LaunchedEffect(language) { model.setLanguage(language) }

    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.complete_profile_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        when (state.step) {
            ProfileStep.Form -> ProfileForm(state, model)
            ProfileStep.Code -> CodeStep(state, model)
        }
    }
}

@Composable
private fun ProfileForm(state: ProfileSetupState, model: ProfileSetupModel) {
    Text(stringResource(Res.string.profile_form_intro), style = MaterialTheme.typography.bodyLarge)
    ProfileField(
        value = state.firstName,
        onChange = model::onFirstName,
        label = Res.string.profile_first_name,
        error = state.firstNameError?.let { nameErrorText(it) },
        keyboardType = KeyboardType.Text,
        capitalization = KeyboardCapitalization.Words,
        enabled = !state.busy,
    )
    ProfileField(
        value = state.lastName,
        onChange = model::onLastName,
        label = Res.string.profile_last_name,
        error = state.lastNameError?.let { nameErrorText(it) },
        keyboardType = KeyboardType.Text,
        capitalization = KeyboardCapitalization.Words,
        enabled = !state.busy,
    )
    val phoneError = state.serverPhoneError?.let { messageText(it, state) }
        ?: state.phoneError?.let { phoneErrorText(it) }
    ProfileField(
        value = state.phone,
        onChange = model::onPhone,
        label = Res.string.profile_phone,
        hint = stringResource(Res.string.profile_phone_hint),
        error = phoneError,
        keyboardType = KeyboardType.Phone,
        enabled = !state.busy,
    )
    AgeCheckbox(state.ageConfirmed, state.ageWarning, enabled = !state.busy, onChange = model::onAgeConfirmed)
    state.message?.takeIf { it != state.serverPhoneError }?.let { MessageText(messageText(it, state)) }
    Button(
        onClick = model::submitForm,
        enabled = state.canSendCode,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(
            when {
                state.busy -> stringResource(Res.string.profile_sending)
                state.rateLimited && state.resendSeconds > 0 -> stringResource(Res.string.profile_send_code_wait, state.resendSeconds)
                else -> stringResource(Res.string.profile_send_code)
            },
        )
    }
}

@Composable
private fun CodeStep(state: ProfileSetupState, model: ProfileSetupModel) {
    Text(
        stringResource(Res.string.profile_code_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        stringResource(Res.string.profile_code_sent, normalizePhone(state.phone) ?: state.phone),
        style = MaterialTheme.typography.bodyLarge,
    )
    ProfileField(
        value = state.code,
        onChange = model::onCode,
        label = Res.string.profile_code_label,
        error = state.codeError?.let { codeErrorText(it) },
        keyboardType = KeyboardType.NumberPassword,
        enabled = !state.busy,
    )
    // The error of the code, or why a new code cannot be asked for yet. Read out by screen readers when it appears.
    state.message?.let { MessageText(messageText(it, state)) }
    Button(
        onClick = model::submitCode,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(Res.string.profile_saving), modifier = Modifier.padding(start = 8.dp))
        } else {
            Text(stringResource(Res.string.profile_code_confirm))
        }
    }
    val highlightResend = state.message == ProfileMessage.TooManyAttempts || state.message == ProfileMessage.CodeExpired
    val resendLabel = if (state.resendSeconds > 0) {
        stringResource(Res.string.profile_code_resend_wait, state.resendSeconds)
    } else {
        stringResource(Res.string.profile_code_resend)
    }
    if (highlightResend) {
        Button(onClick = model::resend, enabled = state.canResend, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(resendLabel) }
    } else {
        OutlinedButton(onClick = model::resend, enabled = state.canResend, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(resendLabel)
        }
    }
    TextButton(onClick = model::editDetails, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(Res.string.profile_code_change_phone))
    }
}

@Composable
private fun ProfileField(
    value: String,
    onChange: (String) -> Unit,
    label: StringResource,
    error: String?,
    keyboardType: KeyboardType,
    enabled: Boolean,
    hint: String? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        placeholder = hint?.let { { Text(it) } },
        isError = error != null,
        // The error text is read out together with the field.
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = capitalization),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The whole row toggles the box, so the touch target is large and the screen reader reads label and state together. */
@Composable
private fun AgeCheckbox(checked: Boolean, warning: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Text(
                text = stringResource(Res.string.profile_age_checkbox),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (warning) MessageText(stringResource(Res.string.profile_age_warning))
    }
}

/** An error or a hint under the form. Screen readers announce it when it appears. */
@Composable
private fun MessageText(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun nameErrorText(error: NameError): String =
    stringResource(if (error == NameError.Required) Res.string.profile_error_name_required else Res.string.profile_error_name_too_long)

@Composable
private fun phoneErrorText(error: PhoneError): String =
    stringResource(if (error == PhoneError.Required) Res.string.profile_error_phone_required else Res.string.profile_error_phone_invalid)

@Composable
private fun codeErrorText(error: CodeError): String =
    stringResource(if (error == CodeError.Required) Res.string.profile_error_code_required else Res.string.profile_error_code_invalid_format)

@Composable
private fun messageText(message: ProfileMessage, state: ProfileSetupState): String =
    when (message) {
        ProfileMessage.CodeInvalid -> stringResource(Res.string.profile_msg_code_invalid)
        ProfileMessage.CodeExpired -> stringResource(Res.string.profile_msg_code_expired)
        ProfileMessage.TooManyAttempts -> stringResource(Res.string.profile_msg_too_many_attempts)
        ProfileMessage.PhoneAlreadyUsed -> stringResource(Res.string.profile_msg_phone_used)
        ProfileMessage.PhoneRejected -> stringResource(Res.string.profile_msg_phone_rejected)
        ProfileMessage.RateLimited ->
            if (state.resendSeconds > 0) {
                stringResource(Res.string.profile_msg_rate_limited, state.resendSeconds)
            } else {
                stringResource(Res.string.profile_msg_rate_limited_now)
            }
        ProfileMessage.NoInternet -> stringResource(Res.string.profile_msg_no_internet)
        ProfileMessage.ServerError -> stringResource(Res.string.profile_msg_server_error)
    }

/** The profile tab: name, phone and points from `GET /me/profile`, and the sign-out button. */
@Composable
fun ProfileScreen(
    model: ProfileTabModel,
    privacy: PrivacyModel,
    onSignOut: () -> Unit,
    signingOut: Boolean,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(model) { model.load() }
    val state by model.state.collectAsState()
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.profile_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Column(
            modifier = Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val current = state) {
                ProfileTabState.Loading -> {
                    CircularProgressIndicator()
                    Text(stringResource(Res.string.profile_tab_loading))
                }
                is ProfileTabState.Loaded -> {
                    val profile = current.profile
                    ProfileRow(Res.string.profile_tab_name, "${profile.firstName} ${profile.lastName}")
                    ProfileRow(Res.string.profile_tab_phone, profile.phone)
                    ProfileRow(Res.string.profile_tab_points, profile.pointsBalance.toString())
                }
                ProfileTabState.NotFound -> RetryMessage(Res.string.profile_tab_not_found, model)
                ProfileTabState.NoInternet -> RetryMessage(Res.string.profile_tab_no_internet, model)
                ProfileTabState.Error -> RetryMessage(Res.string.profile_tab_error, model)
            }
        }
        Button(onClick = onSignOut, enabled = !signingOut, modifier = Modifier.padding(top = 24.dp).heightIn(min = 48.dp)) {
            Text(stringResource(if (signingOut) Res.string.signing_out else Res.string.sign_out))
        }
        PrivacySection(privacy, modifier = Modifier.padding(top = 16.dp))
    }
}

/** A label and its value, read as one line by screen readers. */
@Composable
private fun ProfileRow(label: StringResource, value: String) {
    val labelText = stringResource(label)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Text("$labelText:", style = MaterialTheme.typography.titleMedium)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun RetryMessage(message: StringResource, model: ProfileTabModel) {
    Text(stringResource(message), textAlign = TextAlign.Center)
    OutlinedButton(onClick = model::load, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(Res.string.profile_tab_retry))
    }
}
