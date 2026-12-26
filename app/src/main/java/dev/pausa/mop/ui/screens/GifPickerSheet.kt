package dev.pausa.mop.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.pausa.mop.core.Gif
import kotlinx.coroutines.delay

/**
 * KLIPY GIF picker as a bottom sheet. Search results render as a preview grid;
 * tapping one hands its content URL to [onPick] (phase 1: appended to the chat
 * draft as a plain link). Isolated from the send path by design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GifPickerSheet(
    viewModel: MessengerViewModel,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        var query by remember { mutableStateOf("") }
        var results by remember { mutableStateOf<List<Gif>?>(null) }

        LaunchedEffect(query) {
            delay(350) // debounce: don't encode a request per keystroke
            results = viewModel.searchGifs(query)
        }

        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            placeholder = { Text("Search KLIPY") }, // KLIPY attribution requirement — do not reword
            singleLine = true,
        )
        when {
            results == null -> SheetHint("Set a free KLIPY API key in Settings to browse GIFs.")
            results!!.isEmpty() -> SheetHint("No results — check the KLIPY API key in Settings.")
            // Fixed-width rows: a Lazy grid inside a bottom sheet lays out no items when the
            // sheet passes unbounded height constraints; plain row chunks always compose.
            else -> Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                results!!.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { gif ->
                            AsyncImage(
                                model = gif.previewUrl,
                                contentDescription = gif.description ?: "GIF",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).height(120.dp).clickable { onPick(gif.contentUrl) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetHint(text: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text)
    }
}
