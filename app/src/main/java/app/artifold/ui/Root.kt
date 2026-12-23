package app.artifold.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.artifold.AppModel
import app.artifold.core.Page
import app.artifold.core.Version

sealed interface Screen {
    data object Pages : Screen
    /** [fragment] is handed to the page content, e.g. `thread=…`; `comments` opens the comments sheet. */
    data class Detail(val id: String, val fragment: String? = null) : Screen
    data object Activity : Screen
    data class Upload(val page: Page?) : Screen
    data class VersionPreview(val page: Page, val version: Version) : Screen
    data object Settings : Screen
    data object Keys : Screen
    data object Members : Screen
}

/** A plain back stack; screens below the top keep their saveable state (tab, search, scroll). */
class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Pages)
    val top get() = stack.last()
    fun push(s: Screen) = stack.add(s)
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replaceTop(s: Screen) { stack[stack.lastIndex] = s }
    fun open(ctx: Context, model: AppModel, pageId: String, fragment: String?) {
        if (pageId.isBlank()) openInBrowser(ctx, model.api.securityUrl) else push(Screen.Detail(pageId, fragment))
    }
}

@Composable
fun Root(model: AppModel) {
    when {
        model.starting -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.Center) {
            CircularProgressIndicator()
        }
        model.user == null -> SignInScreen(model)
        else -> SignedIn(model)
    }
}

@Composable
private fun SignedIn(model: AppModel) {
    val nav = remember { Nav() }
    val ctx = LocalContext.current
    val holder = rememberSaveableStateHolder()
    BackHandler(nav.stack.size > 1) { nav.pop() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(model.user) {
        if (model.takeNotificationAsk()) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(model.pendingPage) {
        model.pendingPage?.let { (id, fragment) ->
            model.pendingPage = null
            nav.open(ctx, model, id, fragment)
        }
    }
    val top = nav.top
    holder.SaveableStateProvider(top.toString()) {
        when (top) {
            Screen.Pages -> PagesScreen(model, nav)
            is Screen.Detail -> PageScreen(model, nav, top.id, top.fragment)
            Screen.Activity -> ActivityScreen(model, nav)
            is Screen.Upload -> UploadScreen(model, nav, top.page)
            is Screen.VersionPreview -> VersionPreviewScreen(model, nav, top.page, top.version)
            Screen.Settings -> SettingsScreen(model, nav)
            Screen.Keys -> KeysScreen(model, nav)
            Screen.Members -> MembersScreen(model, nav)
        }
    }
}
