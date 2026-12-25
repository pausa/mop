package dev.pausa.mop.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.ui.fmtListTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    viewModel: MessengerViewModel,
    onOpenSettings: () -> Unit,
    onOpenChat: (Conversation) -> Unit,
) {
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val unreadCounts by viewModel.unreadCounts.collectAsStateWithLifecycle()
    val pluginNames by viewModel.allPlugins.collectAsStateWithLifecycle()
    val barSettingsLeft by viewModel.barSettingsLeft.collectAsStateWithLifecycle()
    val platformNameById = pluginNames.associate { it.id to it.displayName }

    Scaffold(
        topBar = { TopAppBar(title = { Text("MasterOfPuppets") }) },
        bottomBar = {
            // One-handed: launcher icons inline (no expand step); order flips via the
            // "Settings entry at bottom-left" setting (default: Settings left, apps right).
            BottomAppBar {
                val settingsIcon: @Composable () -> Unit = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                }
                if (barSettingsLeft) {
                    settingsIcon()
                    Spacer(Modifier.weight(1f))
                    viewModel.sourceApps.forEach { app ->
                        SourceAppButton(app, viewModel::appIcon) { viewModel.launchSourceApp(app.pkg) }
                    }
                } else {
                    viewModel.sourceApps.forEach { app ->
                        SourceAppButton(app, viewModel::appIcon) { viewModel.launchSourceApp(app.pkg) }
                    }
                    Spacer(Modifier.weight(1f))
                    settingsIcon()
                }
            }
        },
    ) { padding ->
        if (conversations.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No conversations yet.")
                    Text("Tap the settings icon to enable a platform.")
                }
            }
        } else {
            // One-handed: most recent conversation at the bottom (thumb zone);
            // reverseLayout also keeps the list anchored to the newest row on updates.
            LazyColumn(Modifier.fillMaxSize().padding(padding), reverseLayout = true) {
                items(conversations, key = { it.id }) { conv ->
                    var menuOpen by remember(conv.id) { mutableStateOf(false) }
                    var deleteAsked by remember(conv.id) { mutableStateOf(false) }
                    ConversationRow(
                        conversation = conv,
                        // Show the real source app name when we know the package, else the plugin name
                        platformName = conv.sourcePackage?.let { viewModel.sourceAppName(it) }
                            ?: platformNameById[conv.platformId] ?: conv.platformId,
                        unread = unreadCounts[conv.id] ?: 0,
                        onClick = { onOpenChat(conv) },
                        menuOpen = menuOpen,
                        onMenuOpen = { menuOpen = true },
                        onMenuDismiss = { menuOpen = false },
                        onDelete = { menuOpen = false; deleteAsked = true },
                    )
                    HorizontalDivider()
                    if (deleteAsked) {
                        AlertDialog(
                            onDismissRequest = { deleteAsked = false },
                            title = { Text("Delete conversation") },
                            text = { Text("Delete \"${conv.title}\" and all its messages? New incoming messages will start the conversation again.") },
                            confirmButton = {
                                TextButton(onClick = {
                                    deleteAsked = false
                                    viewModel.deleteConversation(conv.id)
                                }) { Text("Delete") }
                            },
                            dismissButton = {
                                TextButton(onClick = { deleteAsked = false }) { Text("Cancel") }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conversation: Conversation,
    platformName: String,
    unread: Int,
    onClick: () -> Unit,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    ListItem(
        leadingContent = { Avatar(initial = conversation.title.firstOrNull()?.uppercase() ?: "?") },
        headlineContent = { Text(conversation.title) },
        supportingContent = {
            val last = conversation.lastMessage.orEmpty()
            Text(if (last.isBlank()) platformName else "$platformName · $last", maxLines = 1)
        },
        trailingContent = {
            Box {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    conversation.lastTimestamp?.let { Text(fmtListTime(it), style = MaterialTheme.typography.labelSmall) }
                    if (unread > 0) { Badge { Text(unread.toString()) } }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) {
                    DropdownMenuItem(text = { Text("Delete") }, onClick = onDelete)
                }
            }
        },
        modifier = Modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onMenuOpen,
            )
            .wrapContentHeight(),
    )
}

/** Bottom-bar button launching a source app; generic icon fallback when loading fails. */
@Composable
private fun SourceAppButton(
    app: SourceApp,
    iconLoader: (String) -> Drawable?,
    onLaunch: () -> Unit,
) {
    val bitmap = remember(app.pkg) { iconLoader(app.pkg)?.toBitmap()?.asImageBitmap() }
    IconButton(onClick = onLaunch) {
        if (bitmap == null) Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open ${app.name}")
        else Image(bitmap = bitmap, contentDescription = "Open ${app.name}")
    }
}

/** Circle with the conversation's initial, standing in for a contact/platform avatar. */
@Composable
private fun Avatar(initial: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(initial, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}
