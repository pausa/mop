package dev.pausa.mop.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
