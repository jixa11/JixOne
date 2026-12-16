package com.metrolist.music.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.constants.UnblockModeKey
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.ui.utils.backToMain
import com.metrolist.music.unblock.Unblocker
import com.metrolist.music.utils.rememberPreference

/** One-line status of the connect-without-filter feature. */
@Composable
fun unblockStatusText(state: Unblocker.State): String =
    when (state) {
        Unblocker.State.Off -> stringResource(R.string.jix_unblock_off)
        Unblocker.State.Checking -> stringResource(R.string.jix_unblock_checking)
        Unblocker.State.Direct -> stringResource(R.string.jix_unblock_direct)
        is Unblocker.State.Searching -> stringResource(R.string.jix_unblock_searching, state.tested, state.total)
        is Unblocker.State.Connected -> stringResource(R.string.jix_unblock_connected, state.server.name.ifBlank { "—" })
        Unblocker.State.Failed -> stringResource(R.string.jix_unblock_failed)
        Unblocker.State.Unavailable -> stringResource(R.string.jix_unblock_unavailable)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnblockSettings(navController: NavController) {
    val (modeName, onModeChange) = rememberPreference(UnblockModeKey, Unblocker.Mode.AUTO.name)
    val mode = Unblocker.Mode.entries.find { it.name == modeName } ?: Unblocker.Mode.AUTO
    val state by Unblocker.state.collectAsState()
    val uriHandler = LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current

    fun choose(newMode: Unblocker.Mode) {
        onModeChange(newMode.name)
        Unblocker.setMode(newMode)
    }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Top)))
        Spacer(Modifier.height(4.dp))

        Text(
            text = stringResource(R.string.jix_unblock_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )

        Material3SettingsGroup(
            title = stringResource(R.string.jix_unblock_status),
            items =
                buildList {
                    add(
                        Material3SettingsItem(
                            icon = painterResource(if (state is Unblocker.State.Connected) R.drawable.lock else R.drawable.wifi_proxy),
                            title = { Text(unblockStatusText(state)) },
                            description =
                                (state as? Unblocker.State.Connected)?.takeIf { it.pingMs > 0 }?.let { connected ->
                                    { Text(stringResource(R.string.jix_unblock_ping, connected.pingMs)) }
                                },
                        ),
                    )
                    // Exactly what happened, to send to the developer.
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.share),
                            title = { Text(stringResource(R.string.jix_unblock_report)) },
                            description = { Text(stringResource(R.string.jix_unblock_report_desc)) },
                            onClick = {
                                val text =
                                    com.metrolist.music.unblock.Diag.report(
                                        "JixOne ${com.metrolist.music.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · " +
                                            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · mode=$mode · state=$state",
                                    )
                                val send =
                                    android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, text)
                                    }
                                context.startActivity(android.content.Intent.createChooser(send, null))
                            },
                        ),
                    )
                    if (mode != Unblocker.Mode.OFF && state !is Unblocker.State.Searching && state !is Unblocker.State.Checking) {
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.refresh),
                                title = { Text(stringResource(R.string.jix_unblock_other_server)) },
                                onClick = { Unblocker.restart(skipCurrent = true) },
                            ),
                        )
                    }
                },
        )

        Spacer(Modifier.height(16.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.jix_unblock_mode),
            items =
                listOf(
                    Unblocker.Mode.AUTO to (R.string.jix_unblock_auto to R.string.jix_unblock_auto_desc),
                    Unblocker.Mode.ON to (R.string.jix_unblock_on to R.string.jix_unblock_on_desc),
                    Unblocker.Mode.OFF to (R.string.jix_unblock_mode_off to R.string.jix_unblock_mode_off_desc),
                ).map { (option, texts) ->
                    Material3SettingsItem(
                        icon = painterResource(if (mode == option) R.drawable.radio_button_checked else R.drawable.radio_button_unchecked),
                        title = { Text(stringResource(texts.first)) },
                        description = { Text(stringResource(texts.second)) },
                        onClick = { choose(option) },
                    )
                },
        )

        Spacer(Modifier.height(16.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.jix_unblock_credits),
            items =
                listOf(
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.link),
                        title = { Text(stringResource(R.string.jix_unblock_credit_derafsh)) },
                        description = { Text("github.com/Mehinator/Derafsh") },
                        onClick = { uriHandler.openUri("https://github.com/Mehinator/Derafsh") },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.link),
                        title = { Text(stringResource(R.string.jix_unblock_credit_xray)) },
                        description = { Text("github.com/XTLS/Xray-core") },
                        onClick = { uriHandler.openUri("https://github.com/XTLS/Xray-core") },
                    ),
                ),
        )

        Spacer(Modifier.height(32.dp))
    }

    TopAppBar(
        title = { Text(stringResource(R.string.jix_unblock_title)) },
        navigationIcon = {
            IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
            }
        },
    )
}
