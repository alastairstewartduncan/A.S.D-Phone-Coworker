package com.asd.coworker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.asd.coworker.agent.WebKeys
import com.asd.coworker.agent.WebSearch
import com.asd.coworker.app
import kotlinx.coroutines.launch

/** Settings → Web search: optional keys; without them, search uses Google through your Gemini key. */
@Composable
fun WebSearchKeysCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var brave by remember { mutableStateOf("") }
    var tavily by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        brave = context.app.settings.secret(WebKeys.BRAVE)
        tavily = context.app.settings.secret(WebKeys.TAVILY)
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("🔎 Web search", style = MaterialTheme.typography.titleSmall)
            Text("Lets agents search the web and do cited research. Uses Brave or Tavily if you add a key (both have free plans: " +
                "brave.com/search/api, tavily.com); otherwise Google Search through your Gemini key.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(brave, { brave = it }, label = { Text("Brave Search API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(tavily, { tavily = it }, label = { Text("Tavily API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            TextButton(onClick = {
                scope.launch {
                    context.app.settings.setSecret(WebKeys.BRAVE, brave)
                    context.app.settings.setSecret(WebKeys.TAVILY, tavily)
                    status = "Testing…"
                    status = runCatching { WebSearch.search(context.app, "Business Central latest release", 3) }
                        .fold({ (r, a) -> "✅ Search works (${r.size} results${if (a != null) " + summary" else ""})" }, { "⚠️ ${it.message}" })
                }
            }) { Text("Save and test") }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
