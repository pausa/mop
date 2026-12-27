package dev.pausa.mop.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pausa.mop.plugins.notification.NotificationBusPlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: MessengerViewModel, onBack: () -> Unit) {
    val plugins by viewModel.allPlugins.collectAsStateWithLifecycle()
    val enabled by viewModel.enabledMap.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Platforms") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                val barLeft by viewModel.barSettingsLeft.collectAsStateWithLifecycle()
                ListItem(
                    headlineContent = { Text("Settings entry at bottom-left") },
                    supportingContent = { Text("Order of the main-screen bottom bar; source apps take the other side") },
                    trailingContent = {
                        Switch(checked = barLeft, onCheckedChange = { viewModel.setBarSettingsLeft(it) })
                    },
                    modifier = Modifier.clickable { viewModel.setBarSettingsLeft(!barLeft) },
                )
                HorizontalDivider()
            }
            item {
                // Battery-optimization exemption: Doze otherwise freezes the process and
                // captures land only when the device wakes. Recomputed (not remembered)
                // so the row refreshes when the user returns from the system dialog.
                val exempt = viewModel.isIgnoringBatteryOptimizations()
                val hint = if (exempt) {
                    "Exempt from battery optimization — messages are captured while the device sleeps"
                } else {
                    "Exempt from battery optimization so messages are captured while the device sleeps"
                }
                ListItem(
                    headlineContent = { Text("Run while device sleeps") },
                    supportingContent = { Text(hint) },
                    trailingContent = {
                        if (!exempt) {
                            Button(onClick = { viewModel.requestIgnoreBatteryOptimizations() }) {
                                Text("Exempt")
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
            if (plugins.any { it.id == NotificationBusPlugin.ID }) {
                item {
                    val context = LocalContext.current
                    var hasAccess by remember { mutableStateOf(viewModel.hasNotificationAccess()) }
                    ListItem(
                        headlineContent = { Text("System notification access") },
                        supportingContent = {
                            Text(
                                if (hasAccess) {
                                    "Granted — chats from enabled apps are captured"
                                } else {
                                    "Required to capture and reply to messages in other apps"
                                },
                            )
                        },
                        trailingContent = {
                            if (!hasAccess) {
                                Button(onClick = { viewModel.openNotificationAccessSettings() }) {
                                    Text("Grant")
                                }
                            }
                        },
                    )
                    HorizontalDivider()
                }
                item {
                    val hideSource by viewModel.hideSourceNotifications.collectAsStateWithLifecycle()
                    ListItem(
                        headlineContent = { Text("Hide captured notifications") },
                        supportingContent = { Text("Reduce clutter: remove the source app's notification once it is captured. Replies still work; the shade copy is gone until the app reposts.") },
                        trailingContent = {
                            Switch(checked = hideSource, onCheckedChange = { viewModel.setHideSourceNotifications(it) })
                        },
                        modifier = Modifier.clickable { viewModel.setHideSourceNotifications(!hideSource) },
                    )
                    HorizontalDivider()
                }
            }
            item {
                // KLIPY API key enables the GIF picker (fetched live per search).
                // Status-only row: the stored key never enters the UI (nothing to read
                // or copy); the masked Replace dialog is the only way to change it.
                var hasKey by remember { mutableStateOf(viewModel.klipyKeySet()) }
                var replaceDialog by remember { mutableStateOf(false) }
                ListItem(
                    headlineContent = { Text("KLIPY API key (GIF picker)") },
                    supportingContent = {
                        Text(
                            if (hasKey) "Set — stored encrypted on device" else "Not set — free key: partner.klipy.com (test = 100 req/h)",
                        )
                    },
                    trailingContent = {
                        Button(onClick = { replaceDialog = true }) { Text("Replace") }
                    },
                )
                HorizontalDivider()
                if (replaceDialog) {
                    ReplaceKlipyKeyDialog(
                        viewModel = viewModel,
                        onDone = {
                            hasKey = viewModel.klipyKeySet()
                            replaceDialog = false
                        },
                        onDismiss = { replaceDialog = false },
                    )
                }
            }
            item {
                Text(
                    "Enable a platform to surface its conversations. Credentials are stored in the Android Keystore.",
                    Modifier.padding(16.dp),
                )
            }
            items(plugins, key = { it.id }) { plugin ->
                ListItem(
                    headlineContent = { Text(plugin.displayName) },
                    supportingContent = { Text(plugin.id) },
                    trailingContent = {
                        Switch(
                            checked = enabled[plugin.id] == true,
                            onCheckedChange = { viewModel.setPluginEnabled(plugin.id, it) },
                        )
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

/** Masked replace-only dialog: the stored key is never shown, typed input is dots
 *  with no reveal. Confirm applies (empty = unset → picker disabled); Cancel = no-op. */
@Composable
private fun ReplaceKlipyKeyDialog(
    viewModel: MessengerViewModel,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    var newKey by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Replace KLIPY API key") },
        text = {
            Column {
                TextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    placeholder = { Text("paste new key") },
                    supportingText = { Text("Stored encrypted on device; never displayed.") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = newKey.isNotBlank(), onClick = {
                viewModel.setKlipyKey(newKey)
                onDone()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
