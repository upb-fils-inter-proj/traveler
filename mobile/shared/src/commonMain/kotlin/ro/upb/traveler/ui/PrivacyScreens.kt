package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.privacy.ExportPhase
import ro.upb.traveler.privacy.ExportState
import ro.upb.traveler.privacy.DeleteState
import ro.upb.traveler.privacy.PrivacyMessage
import ro.upb.traveler.privacy.PrivacyModel
import ro.upb.traveler.privacy.formatDateUtc
import ro.upb.traveler.privacy.parseInstantMillis
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.account_deleted_body
import ro.upb.traveler.resources.account_deleted_cancel_hint
import ro.upb.traveler.resources.account_deleted_continue
import ro.upb.traveler.resources.account_deleted_title
import ro.upb.traveler.resources.privacy_delete_button
import ro.upb.traveler.resources.privacy_delete_cancel
import ro.upb.traveler.resources.privacy_delete_confirm
import ro.upb.traveler.resources.privacy_delete_deleting
import ro.upb.traveler.resources.privacy_delete_dialog_body
import ro.upb.traveler.resources.privacy_delete_dialog_title
import ro.upb.traveler.resources.privacy_delete_field_hint
import ro.upb.traveler.resources.privacy_delete_field_label
import ro.upb.traveler.resources.privacy_delete_title
import ro.upb.traveler.resources.privacy_delete_word
import ro.upb.traveler.resources.privacy_export_button
import ro.upb.traveler.resources.privacy_export_expired
import ro.upb.traveler.resources.privacy_export_failed
import ro.upb.traveler.resources.privacy_export_loading
import ro.upb.traveler.resources.privacy_export_new
import ro.upb.traveler.resources.privacy_export_queued
import ro.upb.traveler.resources.privacy_export_ready
import ro.upb.traveler.resources.privacy_export_ready_no_date
import ro.upb.traveler.resources.privacy_export_requesting
import ro.upb.traveler.resources.privacy_export_running
import ro.upb.traveler.resources.privacy_export_save
import ro.upb.traveler.resources.privacy_export_save_description
import ro.upb.traveler.resources.privacy_export_saving
import ro.upb.traveler.resources.privacy_export_title
import ro.upb.traveler.resources.privacy_info
import ro.upb.traveler.resources.privacy_msg_export_gone
import ro.upb.traveler.resources.privacy_msg_no_internet
import ro.upb.traveler.resources.privacy_msg_save_failed
import ro.upb.traveler.resources.privacy_msg_saved
import ro.upb.traveler.resources.privacy_msg_server_error
import ro.upb.traveler.resources.privacy_title

/**
 * "Your data" in the Profile tab: what the app stores, the export of the data and the deletion of the account.
 * The export status is a live region, so a screen reader announces "preparing" and "ready".
 */
@Composable
fun PrivacySection(model: PrivacyModel, modifier: Modifier = Modifier) {
    // The status is polled only while the screen is on screen (resumed): not in another tab, not in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(model, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> model.onVisible()
                Lifecycle.Event.ON_PAUSE -> model.onHidden()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            model.onHidden()
        }
    }
    val state by model.state.collectAsState()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider()
        Text(
            stringResource(Res.string.privacy_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(Res.string.privacy_info), style = MaterialTheme.typography.bodyMedium)
        ExportBlock(state.export, model)
        DeleteBlock(model)
    }
    if (state.delete.dialogOpen) DeleteDialog(state.delete, model)
}

@Composable
private fun ExportBlock(export: ExportState, model: PrivacyModel) {
    Text(
        stringResource(Res.string.privacy_export_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    // One live region for the status and the result: the screen reader reads each change once.
    Column(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val busy = export.phase == ExportPhase.Loading || export.phase == ExportPhase.Requesting ||
            export.phase == ExportPhase.Queued || export.phase == ExportPhase.Running || export.saving
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(exportStatusText(export), style = MaterialTheme.typography.bodyMedium)
        }
        export.message?.let { message ->
            val isError = message != PrivacyMessage.Saved
            Text(
                stringResource(message.text()),
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    when (export.phase) {
        ExportPhase.Ready -> {
            val saveLabel = stringResource(Res.string.privacy_export_save_description)
            Button(
                onClick = model::save,
                enabled = !export.saving,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = saveLabel },
            ) {
                Text(stringResource(if (export.saving) Res.string.privacy_export_saving else Res.string.privacy_export_save))
            }
        }
        ExportPhase.None ->
            OutlinedButton(onClick = model::requestExport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.privacy_export_button))
            }
        ExportPhase.Failed, ExportPhase.Expired ->
            OutlinedButton(onClick = model::requestExport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.privacy_export_new))
            }
        ExportPhase.Loading, ExportPhase.Requesting, ExportPhase.Queued, ExportPhase.Running -> Unit
    }
}

@Composable
private fun exportStatusText(export: ExportState): String =
    when (export.phase) {
        ExportPhase.Loading -> stringResource(Res.string.privacy_export_loading)
        ExportPhase.None -> ""
        ExportPhase.Requesting -> stringResource(Res.string.privacy_export_requesting)
        ExportPhase.Queued -> stringResource(Res.string.privacy_export_queued)
        ExportPhase.Running -> stringResource(Res.string.privacy_export_running)
        ExportPhase.Ready ->
            if (export.availableUntil != null) stringResource(Res.string.privacy_export_ready, export.availableUntil)
            else stringResource(Res.string.privacy_export_ready_no_date)
        ExportPhase.Failed -> stringResource(Res.string.privacy_export_failed)
        ExportPhase.Expired -> stringResource(Res.string.privacy_export_expired)
    }

private fun PrivacyMessage.text() =
    when (this) {
        PrivacyMessage.NoInternet -> Res.string.privacy_msg_no_internet
        PrivacyMessage.ServerError -> Res.string.privacy_msg_server_error
        PrivacyMessage.Saved -> Res.string.privacy_msg_saved
        PrivacyMessage.SaveFailed -> Res.string.privacy_msg_save_failed
        PrivacyMessage.ExportGone -> Res.string.privacy_msg_export_gone
    }

@Composable
private fun DeleteBlock(model: PrivacyModel) {
    val word = stringResource(Res.string.privacy_delete_word)
    Text(
        stringResource(Res.string.privacy_delete_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    OutlinedButton(
        onClick = { model.openDeleteDialog(word) },
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(stringResource(Res.string.privacy_delete_button))
    }
}

/**
 * The confirmation of the deletion. The user must type the word (the button stays off until then), and the safe
 * choice ("Keep my account") is the first button in reading order. The dialog is a system dialog: a screen reader
 * announces its title and focuses it.
 */
@Composable
private fun DeleteDialog(delete: DeleteState, model: PrivacyModel) {
    AlertDialog(
        onDismissRequest = model::closeDeleteDialog,
        title = { Text(stringResource(Res.string.privacy_delete_dialog_title), modifier = Modifier.semantics { heading() }) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(Res.string.privacy_delete_dialog_body))
                OutlinedTextField(
                    value = delete.confirmText,
                    onValueChange = model::onConfirmText,
                    label = { Text(stringResource(Res.string.privacy_delete_field_label, delete.expectedWord)) },
                    supportingText = { Text(stringResource(Res.string.privacy_delete_field_hint)) },
                    singleLine = true,
                    enabled = !delete.deleting,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { model.confirmDelete() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) {
                    if (delete.deleting) Text(stringResource(Res.string.privacy_delete_deleting))
                    delete.message?.let { Text(stringResource(it.text()), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = model::closeDeleteDialog, enabled = !delete.deleting, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.privacy_delete_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = model::confirmDelete,
                enabled = delete.confirmed && !delete.deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(Res.string.privacy_delete_confirm))
            }
        },
    )
}

/** The last screen after the deletion: the date of the purge and the way to cancel (if the backend allows it). */
@Composable
fun AccountDeletedScreen(scheduledFor: String, onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val date = parseInstantMillis(scheduledFor)?.let(::formatDateUtc) ?: scheduledFor
    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(Res.string.account_deleted_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.size(16.dp))
        Text(stringResource(Res.string.account_deleted_body, date), textAlign = TextAlign.Center)
        Spacer(Modifier.size(12.dp))
        Text(stringResource(Res.string.account_deleted_cancel_hint), textAlign = TextAlign.Center)
        Spacer(Modifier.size(24.dp))
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(Res.string.account_deleted_continue))
        }
    }
}
