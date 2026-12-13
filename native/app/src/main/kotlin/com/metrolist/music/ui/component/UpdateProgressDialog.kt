package com.metrolist.music.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metrolist.music.R
import com.metrolist.music.utils.UpdateInstaller

/** Shows the in-app update download and what to do next. */
@Composable
fun UpdateProgressDialog() {
    val context = LocalContext.current
    val state by UpdateInstaller.state.collectAsState()
    when (val s = state) {
        is UpdateInstaller.State.Downloading ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.jix_update_downloading)) },
                text = {
                    Column {
                        val progress = s.progress
                        if (progress != null) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            Text("${(progress * 100).toInt()}%")
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = UpdateInstaller::cancel) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        UpdateInstaller.State.NeedsPermission ->
            AlertDialog(
                onDismissRequest = UpdateInstaller::dismiss,
                title = { Text(stringResource(R.string.jix_update_permission_title)) },
                text = { Text(stringResource(R.string.jix_update_permission)) },
                confirmButton = {
                    TextButton(onClick = { UpdateInstaller.install(context) }) { Text(stringResource(R.string.jix_update_install)) }
                },
                dismissButton = {
                    TextButton(onClick = UpdateInstaller::dismiss) { Text(stringResource(R.string.not_now)) }
                },
            )
        is UpdateInstaller.State.Ready ->
            AlertDialog(
                onDismissRequest = UpdateInstaller::dismiss,
                title = { Text(stringResource(R.string.jix_update_ready)) },
                text = { Text(stringResource(R.string.jix_update_ready_desc)) },
                confirmButton = {
                    TextButton(onClick = { UpdateInstaller.install(context) }) { Text(stringResource(R.string.jix_update_install)) }
                },
                dismissButton = {
                    TextButton(onClick = UpdateInstaller::dismiss) { Text(stringResource(R.string.not_now)) }
                },
            )
        UpdateInstaller.State.Failed ->
            AlertDialog(
                onDismissRequest = UpdateInstaller::dismiss,
                title = { Text(stringResource(R.string.jix_update_failed)) },
                text = { Text(stringResource(R.string.jix_update_failed_desc)) },
                confirmButton = {
                    TextButton(onClick = { UpdateInstaller.retry(context) }) { Text(stringResource(R.string.try_again)) }
                },
                dismissButton = {
                    TextButton(onClick = UpdateInstaller::dismiss) { Text(stringResource(R.string.crash_close)) }
                },
            )
        UpdateInstaller.State.Idle -> Unit
    }
}
