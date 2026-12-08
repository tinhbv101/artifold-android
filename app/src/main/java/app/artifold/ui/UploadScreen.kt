package app.artifold.ui

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import app.artifold.AppModel
import app.artifold.core.Page
import app.artifold.core.UploadFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** New page (page == null), or a new version of [page], from picked files or a folder. */
@Composable
fun UploadScreen(model: AppModel, nav: Nav, page: Page?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<UploadFile>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun pick(read: () -> List<UploadFile>) = scope.launch {
        error = attempt { files = withContext(Dispatchers.IO) { read() } }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) pick { uris.map { readFile(ctx, it) } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) pick { readTree(ctx, uri) }
    }

    Scaffold(topBar = {
        PaperTopBar(if (page == null) "New page" else "New version", onBack = nav::pop, actions = {
            if (busy) CircularProgressIndicator(Modifier.padding(12.dp)) else TextButton({
                busy = true
                scope.launch {
                    var created: Page? = null
                    error = attempt {
                        created = if (page == null) model.api.createPage(title.trim(), files)
                        else model.api.newVersion(page.id, page.version, title.trim(), files)
                    }
                    busy = false
                    created?.let { nav.replaceTop(Screen.Detail(it.id)) }
                }
            }, enabled = files.isNotEmpty() && (page != null || title.isNotBlank())) { Text("Upload") }
        })
    }) { inner ->
        LazyColumn(
            Modifier.padding(inner).fillMaxSize().imePadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                OutlinedTextField(
                    title, { title = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text(if (page == null) "Title" else "New title (optional)") },
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ pickFiles.launch(arrayOf("*/*")) }) { Icon(Icons.AutoMirrored.Outlined.NoteAdd, null); Text("  Choose files") }
                    OutlinedButton({ pickFolder.launch(null) }) { Icon(Icons.Outlined.CreateNewFolder, null); Text("  Choose a folder") }
                }
                Text(
                    "Include an index.html. Folders keep their structure.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (files.isNotEmpty()) item { Text("${files.size} files", style = MaterialTheme.typography.titleMedium) }
            items(files, key = { it.path }) { f ->
                Row {
                    Text(f.path, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Text(Formatter.formatShortFileSize(ctx, f.bytes.size.toLong()), style = MaterialTheme.typography.bodySmall)
                }
            }
            item { ErrorText(error) }
        }
    }
}

private fun readFile(ctx: Context, uri: Uri): UploadFile {
    val name = DocumentFile.fromSingleUri(ctx, uri)?.name ?: uri.lastPathSegment ?: "file"
    return UploadFile(name, ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
}

/** Every file under a picked folder, with its path relative to that folder. */
private fun readTree(ctx: Context, root: Uri): List<UploadFile> {
    val out = mutableListOf<UploadFile>()
    fun walk(dir: DocumentFile, prefix: String) {
        for (f in dir.listFiles()) {
            val name = f.name ?: continue
            if (name.startsWith(".")) continue
            if (f.isDirectory) walk(f, "$prefix$name/")
            else if (f.isFile) out += UploadFile(prefix + name, ctx.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() })
        }
    }
    DocumentFile.fromTreeUri(ctx, root)?.let { walk(it, "") }
    return out
}
