package app.artifold.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.artifold.AppModel
import app.artifold.core.ConfirmNeededException
import app.artifold.core.ApiClient
import app.artifold.core.OfflineEntry
import app.artifold.core.Page
import app.artifold.core.PageFilter
import app.artifold.core.PageTab
import app.artifold.core.Visibility
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesScreen(model: AppModel, nav: Nav) {
    var filter by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(PageFilter()) }
    var query by rememberSaveable { mutableStateOf(filter.q) }
    var pages by remember { mutableStateOf<List<Page>?>(null) }
    var offline by remember { mutableStateOf<List<OfflineEntry>>(emptyList()) }
    var facets by remember { mutableStateOf(Facets()) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf<Pair<String, ConfirmNeededException>?>(null) }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    val tab = filter.tab

    suspend fun load() {
        error = attempt {
            try {
                val list = model.api.pageList(filter.copy(q = query))
                pages = list.pages
                offline = emptyList()
                model.unread = list.unread
            } catch (e: IOException) {
                offline = model.offline.entries()
                throw e
            }
        }
        if (error == null && query.isBlank()) model.syncPins()
    }

    LaunchedEffect(filter, query) {
        if (query.isNotEmpty()) delay(300)
        load()
    }

    LaunchedEffect(Unit) {
        attempt { facets = Facets(model.api.tags(), model.api.folders(), model.api.views()) }
    }

    suspend fun restore(id: String, confirm: String? = null) {
        try {
            model.api.restore(id, confirm)
        } catch (e: ConfirmNeededException) {
            asked = id to e
        }
    }

    asked?.let { (id, e) ->
        ConfirmDialog("Restore this page?", "Restore", e, onDismiss = { asked = null }) { confirm ->
            asked = null
            scope.launch {
                val failed = attempt { restore(id, confirm) }
                load()
                error = failed ?: error
            }
        }
    }

    val heading = when (tab) {
        PageTab.Mine -> "Your pages"
        PageTab.Shared -> "Shared with you"
        PageTab.Team -> "Team pages"
        PageTab.All -> "All pages"
        PageTab.Trash -> "Trash"
    }

    Scaffold(
        topBar = {
            PaperTopBar(heading, actions = {
                IconButton(onClick = { nav.push(Screen.Activity) }) {
                    BadgedBox(badge = { if (model.unread > 0) Badge { Text(if (model.unread > 99) "99+" else "${model.unread}") } }) {
                        Icon(Icons.Outlined.Notifications, if (model.unread > 0) "Activity, ${model.unread} unread" else "Activity")
                    }
                }
                IconButton(onClick = { nav.push(Screen.Settings) }) { Icon(Icons.Outlined.AccountCircle, "Settings") }
                IconButton(onClick = { nav.push(Screen.Upload(null)) }) { Icon(Icons.Filled.Add, "New page") }
            })
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            OutlinedTextField(
                query, { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Search titles, content, comments, tags…") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = cardColor, focusedContainerColor = cardColor,
                ),
            )
            PrimaryScrollableTabRow(tab.ordinal, containerColor = MaterialTheme.colorScheme.background, edgePadding = 8.dp) {
                PageTab.entries.forEach { t ->
                    Tab(tab == t, { filter = filter.copy(tab = t); pages = null }, text = { Text(t.title) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FilterChips(filter, facets) { f ->
                filter = f
                query = f.q
                pages = null
            }
            PullToRefreshBox(
                refreshing,
                { scope.launch { refreshing = true; load(); refreshing = false } },
                Modifier.fillMaxSize(),
            ) {
                LazyVerticalGrid(
                    GridCells.Adaptive(160.dp),
                    Modifier.fillMaxSize(),
                    state = grid,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorText(error) }
                    if (pages == null && offline.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Saved for offline reading", style = MaterialTheme.typography.titleMedium)
                        }
                        items(offline, key = { "offline:" + it.id }, span = { GridItemSpan(maxLineSpan) }) { e ->
                            TextButton({ nav.push(Screen.Detail(e.id)) }, Modifier.fillMaxWidth()) {
                                Text(e.title, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    val list = pages
                    if (list != null && list.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Empty(tab, query) }
                    }
                    items(list.orEmpty(), key = { it.id }) { page ->
                        PageCard(page, model.api, onOpen = { nav.push(Screen.Detail(page.id)) }) { action ->
                            scope.launch {
                                error = attempt {
                                    when (action) {
                                        CardAction.Pin -> model.togglePin(page.id, !page.pinned)
                                        CardAction.Trash -> model.api.trash(page.id)
                                        CardAction.Restore -> restore(page.id)
                                    }
                                }
                                load()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(tab: PageTab, query: String) {
    val hint = when (tab) {
        PageTab.Mine -> "Publish from Claude Code, or tap + to upload."
        PageTab.Shared -> "Pages people share with you show up here."
        PageTab.Team -> "Pages shared with the whole team show up here."
        PageTab.All -> "Your pages, pages shared with you and team pages show up here."
        PageTab.Trash -> "Trashed pages show up here."
    }
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (query.isEmpty()) "No pages yet" else "No matches", style = MaterialTheme.typography.titleLarge)
        Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp))
    }
}

private enum class CardAction { Pin, Trash, Restore }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageCard(page: Page, api: ApiClient, onOpen: () -> Unit, onAction: (CardAction) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        Card(
            Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "More actions", onLongClick = { menu = true }, onClick = onOpen),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardColor),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Box {
                Thumbnail(page, api)
                page.kindLabel?.let {
                    Surface(Modifier.align(Alignment.TopStart).padding(6.dp), shape = RoundedCornerShape(6.dp), color = cardColor) {
                        Text(it, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = muted)
                    }
                }
                if (page.pinned) {
                    Surface(Modifier.align(Alignment.TopEnd).padding(6.dp), shape = CircleShape, color = cardColor) {
                        Icon(Icons.Filled.PushPin, "Pinned", Modifier.padding(5.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Column(Modifier.padding(10.dp)) {
                Text(page.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${page.owner.display} · ${relative(page.updatedAt)}",
                    style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, icon) = when (page.visibility) {
                        Visibility.Private -> "Only you" to Icons.Outlined.Lock
                        Visibility.Shared -> "Shared" to Icons.Outlined.Group
                        Visibility.Team -> "Team" to Icons.Outlined.Apartment
                    }
                    Icon(icon, null, Modifier.size(12.dp), tint = muted)
                    Text(" $label", style = MaterialTheme.typography.labelSmall, color = muted)
                }
                if (page.tags.isNotEmpty()) {
                    Text(
                        page.tags.joinToString(" ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DropdownMenu(menu, { menu = false }) {
            @Composable fun item(text: String, a: CardAction) = DropdownMenuItem({ Text(text) }, { menu = false; onAction(a) })
            if (page.deletedAt == null) {
                item(if (page.pinned) "Unpin" else "Pin", CardAction.Pin)
                if (page.isOwner) item("Move to Trash", CardAction.Trash)
            } else if (page.isOwner) {
                item("Restore", CardAction.Restore)
            }
        }
    }
}
