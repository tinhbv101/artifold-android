package app.artifold.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.artifold.AppModel
import app.artifold.R

@Composable
fun SignInScreen(model: AppModel) {
    val ctx = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxSize().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Spacer(Modifier.weight(1f))
            Image(painterResource(R.drawable.logo), null, Modifier.size(96.dp))
            Text("Artifold", style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp))
            Text(
                "Pages your team publishes from Claude, in your pocket.",
                color = muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
            )
            ErrorText(model.error)
            if (model.canRetry) TextButton({ model.start() }) { Text("Try again") }
            Spacer(Modifier.weight(1f))
            if (!model.hasServer) {
                var server by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    server, { server = it }, Modifier.fillMaxWidth(),
                    label = { Text("Server address") }, placeholder = { Text("pages.example.com") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { model.chooseServer(server) }),
                )
                Button(onClick = { model.chooseServer(server) }, Modifier.fillMaxWidth().height(50.dp), enabled = server.isNotBlank()) {
                    Text("Continue", fontWeight = FontWeight.SemiBold)
                }
                Text("Ask your admin for your team's Artifold address.", color = muted, style = MaterialTheme.typography.bodySmall)
            } else {
                Button(onClick = { model.beginSignIn(ctx) }, Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Sign in with Google", fontWeight = FontWeight.SemiBold)
                }
                Text("Only members your admin has added can sign in.", color = muted, style = MaterialTheme.typography.bodySmall)
                if (!model.isMock) TextButton({ model.forgetServer() }) {
                    Text("Server: ${model.api.baseUrl.host} · Change", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
