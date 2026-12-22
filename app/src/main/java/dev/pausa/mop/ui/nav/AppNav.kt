package dev.pausa.mop.ui.nav

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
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
import java.net.URLEncoder

object Routes {
    const val CONVERSATIONS = "conversations"
    const val SETTINGS = "settings"
    const val CHAT = "chat/{conversationId}/{title}"

    /** Implicit deep link, used by conversation notifications. */
    const val DEEP_LINK = "mop://chat/{conversationId}/{title}"

    fun chat(conversationId: String, title: String) =
        "chat/${URLEncoder.encode(conversationId, "UTF-8")}/${URLEncoder.encode(title, "UTF-8")}"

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
    val vm: MessengerViewModel = viewModel()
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
