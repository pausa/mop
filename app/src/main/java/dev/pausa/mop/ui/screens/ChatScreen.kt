package dev.pausa.mop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.MessageDirection
import dev.pausa.mop.ui.fmtTime
import dev.pausa.mop.ui.screens.MessengerViewModel

/** Tail corner: the one nearest the sender's edge is less rounded. */
private fun bubbleShape(direction: MessageDirection) = when (direction) {
    MessageDirection.OUTGOING -> RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 12.dp, bottomEnd = 4.dp)
    MessageDirection.INCOMING -> RoundedCornerShape(topStart = 12.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    conversationId: String,
    title: String,
    viewModel: MessengerViewModel,
    onBack: () -> Unit,
) {
    val messagesMap by viewModel.messagesByConv.collectAsStateWithLifecycle()
    val messages = messagesMap[conversationId].orEmpty()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    // Bridged conversations can always be opened in the app they came from.
    val inSourceApp = conversations.firstOrNull { it.id == conversationId }?.let { conv: Conversation -> conv.sourcePackage } != null
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var draft by remember { mutableStateOf("") }
    var sendFailure by remember { mutableStateOf<String?>(null) }

    // Mark as read on entry.
    LaunchedEffect(conversationId) { viewModel.markOpened(conversationId) }
    // Auto-scroll to the newest message on open and on new arrivals.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.size - 1)
    }

    // Keep the last message above the IME: the LazyColumn's anchor would
    // otherwise let it fall below the fold when the viewport shrinks.
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottom) {
        if (imeBottom > 0 && messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                actions = {
                    if (inSourceApp) {
                        IconButton(onClick = { viewModel.openSourceApp(conversationId) }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in app")
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    val outgoing = msg.direction == MessageDirection.OUTGOING
                    Box(
                        Modifier.fillMaxWidth(),
                        contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        MessageBubble(msg)
                    }
                }
            }
            InputBar(
                draft = draft,
                onDraftChange = { draft = it },
                onSend = {
                    val text = draft
                    if (text.isNotBlank()) {
                        viewModel.send(conversationId, text) { error ->
                            if (error == null) draft = ""
                            else {
                                clipboard.setText(AnnotatedString(text))
                                sendFailure = error
                            }
                        }
                    }
                },
            )
        }
    }

    // Send failures (stale/missing reply action after force-stop): offer opening the
    // source chat, where the user can reply from the notification/app directly.
    sendFailure?.let { error ->
        AlertDialog(
            onDismissRequest = { sendFailure = null },
            title = { Text("Reply failed") },
            text = { Text("$error\n\nYour text was copied to the clipboard, so you can paste it in the source app.") },
            confirmButton = {
                TextButton(onClick = {
                    sendFailure = null
                    viewModel.openSourceApp(conversationId)
                }) { Text("Open in app") }
            },
            dismissButton = {
                TextButton(onClick = { sendFailure = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun MessageBubble(msg: Message) {
    val outgoing = msg.direction == MessageDirection.OUTGOING
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = bubbleShape(msg.direction),
        color = if (outgoing) colors.primary else colors.surfaceVariant,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 320.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                msg.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (outgoing) colors.onPrimary else colors.onSurfaceVariant,
            )
            Text(
                fmtTime(msg.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = if (outgoing) colors.onPrimary.copy(alpha = 0.7f) else colors.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
private fun InputBar(draft: String, onDraftChange: (String) -> Unit, onSend: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("Message") },
        )
        IconButton(onClick = onSend, enabled = draft.isNotBlank()) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}
