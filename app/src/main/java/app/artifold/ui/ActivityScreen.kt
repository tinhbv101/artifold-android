package app.artifold.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.AssignmentInd
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.artifold.AppModel
import app.artifold.core.ActivityPage
import app.artifold.core.Notification
import app.artifold.core.refFragment
import app.artifold.core.reloadFeed
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 50

/** "Hoạt động": mentions, replies, comments and shares; a tap opens the page where it happened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(model: AppModel, nav: Nav) {
    var feed by remember { mutableStateOf<ActivityPage?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE_SIZE) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load(want: Int = PAGE_SIZE) {
        error = attempt {
            val (page, unread) = reloadFeed(want, PAGE_SIZE) { model.api.notifications(before = it, limit = PAGE_SIZE) }
            feed = page
            shown = page.items.size
            model.unread = unread
        }
    }

    suspend fun more() {
        val cur = feed ?: return
        error = attempt {
            val next = model.api.notifications(before = cur.before, limit = PAGE_SIZE)
            if (feed === cur) feed = cur.plus(next.items, PAGE_SIZE).also { shown = it.items.size }
            model.unread = next.unread
        }
    }

    LaunchedEffect(Unit) { load(shown) }

    fun open(n: Notification) {
        nav.push(Screen.Detail(n.pageId, refFragment(n.ref)))
    }

    Scaffold(
        topBar = {
            PaperTopBar("Hoạt động", onBack = nav::pop, actions = {
                if (feed?.items.orEmpty().any { !it.read }) {
                    TextButton({
                        scope.launch {
                            val failed = attempt { model.unread = model.api.markAllRead() }
                            load(shown)
                            error = failed ?: error
                        }
                    }) {
                        Text("Đánh dấu đã đọc tất cả")
                    }
                }
            })
        },
    ) { inner ->
        PullToRefreshBox(
            refreshing,
            { scope.launch { refreshing = true; load(); refreshing = false } },
            Modifier.padding(inner).fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (error != null) item { ErrorText(error, Modifier.padding(16.dp)) }
                val list = feed?.items
                if (list != null && list.isEmpty()) item {
                    Text(
                        "Chưa có hoạt động nào.",
                        Modifier.fillMaxWidth().padding(top = 48.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                items(list.orEmpty(), key = { it.id }) { n ->
                    NoteRow(n) { open(n) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
                val shown = feed
                if (shown != null && shown.hasMore && error == null) item(key = "more") {
                    LaunchedEffect(shown) { more() }
                    Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = "Đang tải thêm" })
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteRow(n: Notification, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val label = if (n.read) n.line else "${n.line}, chưa đọc"
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)
            .clearAndSetSemantics { contentDescription = "$label, ${relative(n.createdAt)}" },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).background(if (n.read) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer, CircleShape),
            Alignment.Center,
        ) {
            val icon = noteIcon(n.kind)
            if (icon != null) Icon(icon, null, Modifier.size(20.dp))
            else Text(n.actorName.ifBlank { "Ai đó" }.take(1).uppercase(), style = MaterialTheme.typography.titleSmall)
        }
        Column(Modifier.weight(1f)) {
            Text(n.line, style = MaterialTheme.typography.bodyMedium, fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold)
            Text(relative(n.createdAt), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (!n.read) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

internal fun noteIcon(kind: String): ImageVector? = when (kind) {
    "assign" -> Icons.Outlined.AssignmentInd
    "due" -> Icons.Outlined.Event
    "review_request" -> Icons.Outlined.RateReview
    "review_decision" -> Icons.AutoMirrored.Outlined.FactCheck
    else -> null
}
