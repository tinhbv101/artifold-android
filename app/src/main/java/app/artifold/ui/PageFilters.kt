package app.artifold.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.artifold.core.Folder
import app.artifold.core.PAGE_KINDS
import app.artifold.core.PageFilter
import app.artifold.core.SavedView
import app.artifold.core.Tag
import app.artifold.core.childFolders

data class Facets(val tags: List<Tag> = emptyList(), val folders: List<Folder> = emptyList(), val views: List<SavedView> = emptyList())

val FilterSaver = Saver<PageFilter, String>({ it.encode() }, { PageFilter.parse(it) })

@Composable
fun FilterChips(filter: PageFilter, facets: Facets, onChange: (PageFilter) -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        ChipRow {
            if (filter.narrowed) {
                AssistChip({ onChange(PageFilter(filter.tab, filter.q)) }, { Text("Clear filters") },
                    leadingIcon = { Icon(Icons.Outlined.Close, null) })
            }
            facets.views.forEach { v ->
                AssistChip({ onChange(PageFilter.parse(v.query)) }, { Text(v.name) },
                    leadingIcon = { Icon(Icons.Outlined.Bookmark, "Saved view") })
            }
            PAGE_KINDS.forEach { (wire, label) ->
                FilterChip(filter.kind == wire, { onChange(filter.copy(kind = if (filter.kind == wire) null else wire)) }, { Text(label) })
            }
        }
        if (facets.folders.isNotEmpty() || facets.tags.isNotEmpty()) ChipRow {
            FolderChips(filter, facets.folders, onChange)
            facets.tags.forEach { t ->
                FilterChip(filter.tag == t.name, { onChange(filter.copy(tag = if (filter.tag == t.name) null else t.name)) },
                    { Text("#${t.name} · ${t.count}") })
            }
        }
    }
}

@Composable
private fun FolderChips(filter: PageFilter, folders: List<Folder>, onChange: (PageFilter) -> Unit) {
    val current = folders.firstOrNull { it.id == filter.folder }
    if (current != null) {
        AssistChip({ onChange(filter.copy(folder = current.parentId)) }, { Text("Up") },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Parent folder") })
        FilterChip(true, { onChange(filter.copy(folder = current.parentId)) }, { Text(current.name) },
            leadingIcon = { Icon(Icons.Outlined.Folder, null) })
    }
    childFolders(folders, current?.id).forEach { f ->
        FilterChip(false, { onChange(filter.copy(folder = f.id)) }, { Text(f.name) }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}
