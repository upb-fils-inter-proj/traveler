package ro.upb.traveler.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.push.PushPermissionPrompt
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.push_prompt_allow
import ro.upb.traveler.resources.push_prompt_body
import ro.upb.traveler.resources.push_prompt_not_now
import ro.upb.traveler.resources.push_prompt_title

/** The explanation before the system dialog of the notification permission (see [PushPermissionPrompt]). */
@Composable
fun PushPermissionDialog(prompt: PushPermissionPrompt) {
    val visible by prompt.visible.collectAsState()
    if (!visible) return
    AlertDialog(
        onDismissRequest = prompt::notNow,
        title = { Text(stringResource(Res.string.push_prompt_title)) },
        text = { Text(stringResource(Res.string.push_prompt_body)) },
        confirmButton = { TextButton(onClick = prompt::allow) { Text(stringResource(Res.string.push_prompt_allow)) } },
        dismissButton = { TextButton(onClick = prompt::notNow) { Text(stringResource(Res.string.push_prompt_not_now)) } },
    )
}
