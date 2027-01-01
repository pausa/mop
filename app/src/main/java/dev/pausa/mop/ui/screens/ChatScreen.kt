package dev.pausa.mop.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Info
import coil.compose.AsyncImage
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.LinkPreview
import dev.pausa.mop.core.LinkPreviews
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
    val sourcePkg = conversations.firstOrNull { it.id == conversationId }?.sourcePackage
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var sendFailure by remember { mutableStateOf<String?>(null) }
    var debugSheet by remember { mutableStateOf<String?>(null) }
    var gifSheet by remember { mutableStateOf(false) }
    // Read per composition (not a flow): a key typed in Settings appears on next navigation.
    val gifEnabled = viewModel.klipyKeySet()

    // Mark as read on entry AND whenever a message lands while the chat is open;
    // otherwise the new arrival would count as unread (timestamp > lastOpened).
    LaunchedEffect(conversationId, messages.size) { viewModel.markOpened(conversationId) }

    val listState = rememberLazyListState()
    // Jump to the newest message whenever one lands — but don't hijack the scroll
    // while the user reads older history (only their own send pulls them back down).
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && (listState.firstVisibleItemIndex == 0 || messages.last().direction == MessageDirection.OUTGOING)) {
            listState.animateScrollToItem(0)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                // Bridged chats only: the debug snapshot exists for the notification bridge.
                actions = {
                    if (sourcePkg != null) {
                        IconButton(onClick = {
                            debugSheet = viewModel.debugSnapshot(conversationId)
                                ?: run {
                                    Toast.makeText(context, "no debug info", Toast.LENGTH_SHORT).show()
                                    null
                                }
                        }) {
                            Icon(Icons.Filled.Info, contentDescription = "Debug info")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            // Newest message pinned at the bottom edge (next to the input bar): new
            // arrivals and IME resize keep it visible with no scroll hacks.
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                state = listState,
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(messages.asReversed(), key = { it.id }) { msg ->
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
                sourcePackage = sourcePkg,
                iconLoader = viewModel::appIcon,
                showGif = gifEnabled,
                onGif = { gifSheet = true },
                onDraftChange = { draft = it },
                onOpenInApp = { viewModel.openSourceApp(conversationId) },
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

    // GIF picker: picked URLs are appended to the draft (plain link for phase 1 —
    // the notification bridge carries text only); the user still hits send.
    if (gifSheet) {
        GifPickerSheet(
            viewModel = viewModel,
            onPick = { url ->
                draft = if (draft.isBlank()) url else "${draft.trimEnd()} $url"
                gifSheet = false
            },
            onDismiss = { gifSheet = false },
        )
    }

    // Send failures (stale/missing reply action after force-stop): offer opening the
    // source chat, where the user can reply from the notification/app directly.
    // Chat debug info (bug triage from the phone): notification-bridge state + copy-out.
    debugSheet?.let { snapshot ->
        ModalBottomSheet(
            onDismissRequest = { debugSheet = null },
            sheetState = rememberModalBottomSheetState(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Text("Debug info", style = MaterialTheme.typography.titleMedium)
                // Selectable, so long-press-native selection also works; Copy is one tap.
                SelectionContainer {
                    Text(
                        snapshot,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(snapshot))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }) { Text("Copy snapshot") }
            }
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

private const val URL_TAG = "URL"

/** Text with its URLs marked: underlined and annotated ("URL" → target) for tap-to-open. */
internal fun linkified(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val spanned = SpannableString(text).apply { Linkify.addLinks(this, Linkify.WEB_URLS) }
    spanned.getSpans(0, text.length, URLSpan::class.java).forEach { span ->
        val from = spanned.getSpanStart(span)
        val to = spanned.getSpanEnd(span)
        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), from, to)
        addStringAnnotation(URL_TAG, span.url, from, to)
    }
}

private fun openLink(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/**
 * Metadata card (link previews now; future attachment previews reuse it + add their
 * own item to the bubble's Column). Tap opens; long-press falls through to the
 * bubble's copy-to-clipboard.
 */
@Composable
private fun PreviewCard(
    title: String?,
    image: String?,
    hint: String,
    outgoing: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (outgoing) colors.onSecondary.copy(alpha = 0.08f) else colors.onSurfaceVariant.copy(alpha = 0.08f),
    ) {
        Column(
            Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            image?.let {
                AsyncImage(
                    model = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title ?: hint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (outgoing) colors.onSecondary else colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = "Open link",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: Message) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val outgoing = msg.direction == MessageDirection.OUTGOING
    val colors = MaterialTheme.colorScheme
    val text = remember(msg.text) { linkified(msg.text) }
    val url = text.getStringAnnotations(URL_TAG, 0, msg.text.length).firstOrNull()?.item
    var preview by remember(url) { mutableStateOf<LinkPreview?>(null) }
    LaunchedEffect(url) { if (url != null) preview = LinkPreviews.get(url) }
    var layout by remember {
        mutableStateOf<TextLayoutResult?>(null)
    }
    Surface(
        shape = bubbleShape(msg.direction),
        color = if (outgoing) colors.secondary else colors.surfaceVariant,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 320.dp)
            .pointerInput(msg.id) {
                detectTapGestures(
                    // Long-press copies the message (feedback via toast).
                    onLongPress = {
                        clipboard.setText(AnnotatedString(msg.text))
                        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                    },
                    // Tap on a link opens it (browser handles web URLs, apps their schemes).
                    onTap = { pos ->
                        val offset = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                        text.getStringAnnotations(URL_TAG, offset, offset).firstOrNull()?.item?.let { openLink(context, it) }
                    },
                )
            },
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            msg.attachment?.let {
                // Photo (etc.) captured from the source notification; the composer text is
                // often a localized placeholder ("Foto"), so the image is the real body.
                Spacer(Modifier.height(6.dp))
                AsyncImage(
                    model = it,
                    contentDescription = "Attachment",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            Text(
                text,
                onTextLayout = { layout = it },
                style = MaterialTheme.typography.bodyLarge,
                color = if (outgoing) colors.onSecondary else colors.onSurfaceVariant,
            )
            preview?.let { p ->
                url?.let { u ->
                    Spacer(Modifier.height(6.dp))
                    PreviewCard(p.title, p.imageUrl, u, outgoing) { openLink(context, u) }
                }
            }
            Text(
                fmtTime(msg.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = if (outgoing) colors.onSecondary.copy(alpha = 0.7f) else colors.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/**
 * Composer, Reddit/Teams-style: one rounded container (M3 search-bar anatomy) holding a
 * flat 2-line text field that grows while typing (max 5, then scrolls) with the action
 * row pinned below it. New compose actions join the bottom row's left side.
 *
 * "Open in app" is a conversation-level action, not a compose action — it stays in this
 * row anyway: one-handed rule = every interactive element below the top bar (ISSUES.org).
 */
@Composable
private fun InputBar(
    draft: String,
    sourcePackage: String?,
    iconLoader: (String) -> android.graphics.drawable.Drawable?,
    showGif: Boolean,
    onGif: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onOpenInApp: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                TextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Message") },
                    minLines = 1,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Secondary actions, thumb zone; the icon is the source app's own
                    // (generic fallback when it can't load).
                    Row {
                        if (sourcePackage != null) {
                            IconButton(onClick = onOpenInApp) {
                                AppIcon(sourcePackage, iconLoader, "Open in app") {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in app")
                                }
                            }
                        }
                        if (showGif) {
                            IconButton(onClick = onGif) {
                                Icon(Icons.Filled.Mood, contentDescription = "GIF")
                            }
                        }
                    }
                    // Primary action: filled tonal circle; accent (primary) only while a draft exists.
                    val defaultColors = IconButtonDefaults.filledTonalIconButtonColors()
                    FilledTonalIconButton(
                        onClick = onSend,
                        enabled = draft.isNotBlank(),
                        colors = if (draft.isNotBlank())
                            defaultColors.copy(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        else defaultColors,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        }
    }
}
