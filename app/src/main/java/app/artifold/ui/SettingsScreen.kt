package app.artifold.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.artifold.AppModel
import app.artifold.core.ApiKey
import app.artifold.core.Member
import kotlinx.coroutines.launch

@Composable
private fun Section(title: String?, footer: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        if (title != null) Text(title, Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = cardColor) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
        if (footer != null) {
            Text(footer, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Labeled(label: String, value: String) = Row {
    Text(label, Modifier.weight(1f))
    Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Link(label: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
private fun SettingsScaffold(title: String, nav: Nav, content: LazyListScope.() -> Unit) {
    Scaffold(topBar = { PaperTopBar(title, onBack = nav::pop) }) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize().padding(horizontal = 16.dp), content = content)
    }
}

@Composable
fun SettingsScreen(model: AppModel, nav: Nav) = SettingsScaffold("Settings", nav) {
    model.user?.let { u ->
        item { Section("Account") { Labeled("Name", u.name); Labeled("Email", u.email) } }
    }
    item {
        Section("Appearance") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(model.theme == m, { model.chooseTheme(m) }, SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size)) {
                        Text(m.name)
                    }
                }
            }
        }
    }
    item {
        Section(null) {
            Link("API keys") { nav.push(Screen.Keys) }
            if (model.user?.isAdmin == true) Link("Members") { nav.push(Screen.Members) }
        }
    }
    item {
        Section(null, footer = "Server: ${model.api.baseUrl.host}") {
            TextButton({ model.signOut() }) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
fun KeysScreen(model: AppModel, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var keys by remember { mutableStateOf<List<ApiKey>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var created by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() { error = attempt { keys = model.api.keys() } }
    fun act(block: suspend () -> Unit) = scope.launch { error = attempt(block); load() }
    LaunchedEffect(Unit) { load() }

    SettingsScaffold("API keys", nav) {
        item {
            Section(null, footer = "Keys let Claude Code publish pages as you over MCP.") {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("Work laptop") }, singleLine = true)
                Button({ act { created = model.api.createKey(name.trim()).key; name = "" } }, enabled = name.isNotBlank()) { Text("Create key") }
            }
        }
        created?.let { key ->
            item {
                Section("New key", footer = "Copy it now: it will not be shown again.") {
                    Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ copy(ctx, "API key", key) }) { Icon(Icons.Outlined.ContentCopy, null); Text("  Copy") }
                }
            }
        }
        item { Text("Your keys", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
        items(keys.filter { it.revokedAt == null }, key = { it.id }) { k ->
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(k.name)
                    Text(
                        "${k.prefix}… · ${k.lastUsedAt?.let { "used ${relative(it)}" } ?: "never used"}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton({ act { model.api.deleteKey(k.id) } }) { Icon(Icons.Outlined.Delete, "Revoke ${k.name}") }
            }
        }
        item { ErrorText(error) }
    }
}

@Composable
fun MembersScreen(model: AppModel, nav: Nav) {
    val scope = rememberCoroutineScope()
    var members by remember { mutableStateOf<List<Member>>(emptyList()) }
    var adminEmail by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        error = attempt { model.api.members().let { members = it.allowed; adminEmail = it.adminEmail } }
    }
    fun act(block: suspend () -> Unit) = scope.launch { error = attempt(block); load() }
    LaunchedEffect(Unit) { load() }

    SettingsScaffold("Members", nav) {
        item {
            Section(null, footer = "Only these Google accounts can sign in.") {
                OutlinedTextField(
                    email, { email = it }, Modifier.fillMaxWidth(), placeholder = { Text("name@company.com") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                Button({ act { model.api.addMember(email.trim()); email = "" } }, enabled = "@" in email) { Text("Add member") }
            }
        }
        item { Text("Members", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
        items(members, key = { it.email }) { m ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.email, Modifier.weight(1f))
                if (m.email != model.user?.email && m.email != adminEmail) {
                    IconButton({ act { model.api.removeMember(m.email) } }) { Icon(Icons.Outlined.Delete, "Remove ${m.email}") }
                }
            }
        }
        item { ErrorText(error) }
    }
}
