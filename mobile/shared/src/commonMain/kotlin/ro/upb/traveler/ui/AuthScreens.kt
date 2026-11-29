package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.auth.AuthError
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.app_name
import ro.upb.traveler.resources.auth_error_cancelled
import ro.upb.traveler.resources.auth_error_deactivated
import ro.upb.traveler.resources.auth_error_no_internet
import ro.upb.traveler.resources.auth_error_provider_unavailable
import ro.upb.traveler.resources.auth_error_session_expired
import ro.upb.traveler.resources.auth_error_unknown
import ro.upb.traveler.resources.complete_profile_message
import ro.upb.traveler.resources.complete_profile_title
import ro.upb.traveler.resources.login_button
import ro.upb.traveler.resources.login_progress
import ro.upb.traveler.resources.login_retry
import ro.upb.traveler.resources.login_subtitle
import ro.upb.traveler.resources.restoring_progress

/** The text that tells the user why the sign-in failed. */
fun AuthError.message(): StringResource =
    when (this) {
        AuthError.Cancelled -> Res.string.auth_error_cancelled
        AuthError.NoInternet -> Res.string.auth_error_no_internet
        AuthError.ProviderUnavailable -> Res.string.auth_error_provider_unavailable
        AuthError.AccountDeactivated -> Res.string.auth_error_deactivated
        AuthError.SessionExpired -> Res.string.auth_error_session_expired
        AuthError.Unknown -> Res.string.auth_error_unknown
    }

/** Shown while the app looks for a stored session at the start. */
@Composable
fun SplashScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(24.dp))
        CircularProgressIndicator()
        Text(stringResource(Res.string.restoring_progress), modifier = Modifier.padding(top = 12.dp))
    }
}

/** The login screen: the app name, the sign-in button, a progress state and the reason of the last failure. */
@Composable
fun LoginScreen(signingIn: Boolean, error: AuthError?, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.displaySmall)
        Text(
            stringResource(Res.string.login_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
        )
        if (error != null && !signingIn) {
            Text(
                stringResource(error.message()),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            )
        }
        if (signingIn) {
            CircularProgressIndicator()
            Text(stringResource(Res.string.login_progress), modifier = Modifier.padding(top = 12.dp))
        } else {
            Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (error == null) Res.string.login_button else Res.string.login_retry))
            }
        }
    }
}

/**
 * Placeholder for the profile form. TODO(US-02.4): replace the content with the real form (name, surname,
 * phone, age confirmation) and navigate to the map when the profile is saved. The route name
 * COMPLETE_PROFILE_ROUTE stays.
 */
@Composable
fun CompleteProfileScreen(modifier: Modifier = Modifier) =
    PlaceholderScreen(Res.string.complete_profile_title, Res.string.complete_profile_message, modifier)
