package dev.pausa.mop.ui.nav

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import android.net.Uri
import android.content.Intent
import androidx.compose.runtime.DisposableEffect
import dev.pausa.mop.ui.screens.ChatScreen
import dev.pausa.mop.ui.screens.ConversationsScreen
import dev.pausa.mop.ui.screens.MessengerViewModel
import dev.pausa.mop.ui.screens.SettingsScreen

object Routes {
    const val CONVERSATIONS = "conversations"
    const val SETTINGS = "settings"
    const val CHAT = "chat/{conversationId}/{title}"

    /** Implicit deep link, used by conversation notifications. */
    const val DEEP_LINK = "mop://chat/{conversationId}/{title}"

    // Uri.encode (not URLEncoder): pathname args must not turn spaces into '+',
    // else conversation ids containing spaces (title-keyed chats) miss their args
    // and the chat screen opens with the wrong (empty) conversation.
    fun chat(conversationId: String, title: String) =
        "chat/${Uri.encode(conversationId)}/${Uri.encode(title)}"

    fun chatUri(conversationId: String, title: String): Uri =
        Uri.parse("mop://chat/${Uri.encode(conversationId)}/${Uri.encode(title)}")
}

@Composable
fun AppNav(registerDeepLinkHandler: ((Intent) -> Unit) -> Unit = {}) {
    val nav = rememberNavController()
    // Notification taps while the app is open arrive via onNewIntent; forward them.
    DisposableEffect(nav) {
        registerDeepLinkHandler { intent -> nav.handleDeepLink(intent) }
        onDispose { }
    }
    // Bind strictly to THIS activity's application: the default ViewModel factory is
    // process-singleton-cached on some paths, which leaks a previous app instance in
    // tests (Robolectric statics) — a fresh explicit factory avoids that entirely.
    val vm: MessengerViewModel = viewModel(factory = viewModelFactory {
        initializer { MessengerViewModel(checkNotNull(get(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY))) }
    })
    NavHost(nav, startDestination = Routes.CONVERSATIONS) {
        composable(Routes.CONVERSATIONS) {
            ConversationsScreen(
                viewModel = vm,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenChat = { conv -> nav.navigate(Routes.chat(conv.id, conv.title)) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(viewModel = vm, onBack = { nav.popBackStack() })
        }
        composable(
            route = Routes.CHAT,
            deepLinks = listOf(navDeepLink { uriPattern = Routes.DEEP_LINK }),
            arguments = listOf(
                navArgument("conversationId") { type = NavType.StringType },
                navArgument("title") { type = NavType.StringType },
            ),
        ) { entry ->
            val id = entry.arguments?.getString("conversationId").orEmpty()
            val title = entry.arguments?.getString("title").orEmpty()
            ChatScreen(conversationId = id, title = title, viewModel = vm, onBack = { nav.popBackStack() })
        }
    }
}
