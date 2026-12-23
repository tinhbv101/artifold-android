package app.artifold.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.artifold.AppModel
import app.artifold.core.Comment
import app.artifold.core.ConfirmNeededException
import app.artifold.core.Page
import app.artifold.core.Sharing
import app.artifold.core.Version
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaperSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Text(title, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
fun CommentsSheet(model: AppModel, page: Page, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page.id) { error = attempt { comments = model.api.comments(page.id) } }

    PaperSheet("Comments", onDismiss) {
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 16.dp)) {
            if (comments.isEmpty()) item { Text("No comments yet.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(comments, key = { it.id }) { c ->
                Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(12.dp), color = cardColor) {
                    Row(Modifier.padding(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Row {
                                Text(c.author.display, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(relative(c.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(c.body, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (c.canDelete) IconButton({
                            scope.launch {
                                error = attempt { model.api.deleteComment(page.id, c.id); comments = model.api.comments(page.id) }
                            }
                        }) { Icon(Icons.Outlined.Delete, "Delete comment") }
                    }
                }
            }
            item { ErrorText(error) }
        }
        if (page.deletedAt == null) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Add a comment") }, maxLines = 4)
            TextButton({
                val body = draft.trim()
                scope.launch { error = attempt { comments = comments + model.api.addComment(page.id, body); draft = "" } }
            }, enabled = draft.isNotBlank()) { Text("Post") }
        }
    }
}

@Composable
fun VersionsSheet(model: AppModel, page: Page, onOpen: (Version) -> Unit, onDismiss: () -> Unit) {
    var versions by remember { mutableStateOf<List<Version>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page.id) { error = attempt { versions = model.api.versions(page.id) } }

    PaperSheet("Versions", onDismiss) {
        LazyColumn(Modifier.padding(horizontal = 8.dp)) {
            items(versions, key = { it.version }) { v ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(v) }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Version ${v.version}", style = MaterialTheme.typography.titleMedium)
                        if (v.version == page.version) {
                            Surface(Modifier.padding(start = 8.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                                Text("Current", Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Text("${v.createdBy} · ${dateTime(v.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
            item { ErrorText(error, Modifier.padding(12.dp)) }
        }
    }
}

@Composable
fun VersionPreviewScreen(model: AppModel, nav: Nav, page: Page, version: Version) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = {
        PaperTopBar("Version ${version.version}", onBack = nav::pop, actions = {
            if (page.canEdit && version.version != page.version) TextButton({
                scope.launch { error = attempt { model.api.restoreVersion(page.id, version.version); nav.pop() } }
            }) { Text("Restore") }
        })
    }) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
            ContentWebView(version.frameUrl, Modifier.fillMaxSize())
            ErrorText(error, Modifier.align(Alignment.TopCenter).padding(8.dp))
        }
    }
}

private val roles = listOf("viewer" to "Can view", "editor" to "Can edit")
private val teamRoles = listOf("none" to "No access") + roles

@Composable
private fun RolePicker(value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text(options.firstOrNull { it.first == value }?.second ?: value) }
        DropdownMenu(open, { open = false }) {
            options.forEach { (k, label) -> DropdownMenuItem({ Text(label) }, { open = false; if (k != value) onPick(k) }) }
        }
    }
}

@Composable
fun ShareSheet(model: AppModel, page: Page, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // The server lets only the owner read or change sharing.
    val canShare = page.isOwner && page.deletedAt == null
    var sharing by remember { mutableStateOf<Sharing?>(null) }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("viewer") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf<ConfirmNeededException?>(null) }
    val appLink = model.api.baseUrl.newBuilder().addPathSegment("a").addPathSegment(page.id).build().toString()

    suspend fun load() { error = attempt { sharing = model.api.sharing(page.id) } }
    fun act(block: suspend () -> Unit) = scope.launch { error = attempt(block); load() }
    fun publicLink(on: Boolean, confirm: String? = null) = act {
        try {
            model.api.setPublicLink(page.id, on, confirm)
        } catch (e: ConfirmNeededException) {
            asked = e
        }
    }

    asked?.let { e ->
        ConfirmDialog("Show data to anyone with the link?", "Continue", e, onDismiss = { asked = null }) { confirm ->
            asked = null
            publicLink(true, confirm)
        }
    }

    LaunchedEffect(Unit) { if (canShare) load() }
    LaunchedEffect(email) {
        if (!canShare || email.length < 2) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        attempt { suggestions = model.api.emails(email) }
    }

    PaperSheet("Share", onDismiss) {
        LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canShare) {
                item {
                    OutlinedTextField(
                        email, { email = it }, Modifier.fillMaxWidth(),
                        placeholder = { Text("Add people by email") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    )
                }
                items(suggestions.filter { it != email }.take(4)) { s ->
                    Text(s, Modifier.fillMaxWidth().clickable { email = s }.padding(8.dp))
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RolePicker(role, roles) { role = it }
                        Box(Modifier.weight(1f))
                        Button({ act { model.api.share(page.id, email.trim(), role); email = "" } }, enabled = "@" in email) { Text("Invite") }
                    }
                }
            }
            sharing?.let { s ->
                item { Text("People with access", style = MaterialTheme.typography.titleMedium) }
                item { Row { Text(page.owner.display, Modifier.weight(1f)); Text("Owner", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                items(s.shares, key = { it.email }) { sh ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sh.email, Modifier.weight(1f), maxLines = 1)
                        RolePicker(sh.role, roles) { r -> act { model.api.share(page.id, sh.email, r) } }
                        IconButton({ act { model.api.unshare(page.id, sh.email) } }) { Icon(Icons.Outlined.Close, "Remove ${sh.email}") }
                    }
                }
                item { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Everyone on the team", Modifier.weight(1f))
                        RolePicker(s.teamRole, teamRoles) { r -> act { model.api.setTeamAccess(page.id, r) } }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Public link", Modifier.weight(1f))
                        Switch(s.publicUrl != null, { on -> publicLink(on) })
                    }
                }
                s.publicUrl?.let { url ->
                    item {
                        Text(url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton({ copy(ctx, "Public link", url) }) {
                            Icon(Icons.Outlined.ContentCopy, null); Text("  Copy link")
                        }
                    }
                }
                item {
                    Text(
                        "Anyone with the public link can view the current version without signing in.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!canShare) item {
                Text("Only the owner can change who has access.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                TextButton({ shareText(ctx, page.title, sharing?.publicUrl ?: appLink) }) {
                    Icon(Icons.Outlined.Share, null); Text("  Share via…")
                }
            }
            item { ErrorText(error) }
        }
    }
}
