package dev.pausa.mop.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
    val platformNameById = pluginNames.associate { it.id to it.displayName }

    Scaffold(
        topBar = { TopAppBar(title = { Text("MasterOfPuppets") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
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
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(conversations, key = { it.id }) { conv ->
                    ConversationRow(
                        conversation = conv,
                        platformName = platformNameById[conv.platformId] ?: conv.platformId,
                        unread = unreadCounts[conv.id] ?: 0,
                        onClick = { onOpenChat(conv) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: Conversation,
    platformName: String,
    unread: Int,
    onClick: () -> Unit,
) {
    ListItem(
        leadingContent = { Avatar(initial = conversation.title.firstOrNull()?.uppercase() ?: "?") },
        headlineContent = { Text(conversation.title) },
        supportingContent = {
            val last = conversation.lastMessage.orEmpty()
            Text(if (last.isBlank()) platformName else "$platformName · $last", maxLines = 1)
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                conversation.lastTimestamp?.let { Text(fmtListTime(it), style = MaterialTheme.typography.labelSmall) }
                if (unread > 0) { Badge { Text(unread.toString()) } }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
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
