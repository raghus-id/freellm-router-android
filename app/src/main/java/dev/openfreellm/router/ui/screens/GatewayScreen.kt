package dev.openfreellm.router.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.theme.EmeraldHealthy
import dev.openfreellm.router.ui.theme.RoseIssue

@Composable
fun GatewayScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val gwState by vm.gatewayState.collectAsState()
    val settings by vm.settings.collectAsState()

    var portText by remember(settings.gatewayPort) { mutableStateOf(settings.gatewayPort.toString()) }
    var feedUrlText by remember(settings.customCatalogFeedUrl) { mutableStateOf(settings.customCatalogFeedUrl) }
    var remoteUrlText by remember(settings.remoteServerUrl) { mutableStateOf(settings.remoteServerUrl) }
    var remoteKeyText by remember(settings.remoteApiKey) { mutableStateOf(settings.remoteApiKey) }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        vm.emitMessage("Copied $label")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Text("Gateway & Settings", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Run FreeLLMAPI's local /v1 OpenAI & /v1/messages Anthropic server directly on Android.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Start/Stop Server Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (gwState.running) EmeraldHealthy else MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                if (gwState.running) "Server running" else "Server stopped",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                if (gwState.running) "${gwState.baseUrl} · ${gwState.requestsServed} req"
                                else "http://127.0.0.1:${settings.gatewayPort}/v1",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(
                        onClick = { vm.toggleGateway(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (gwState.running) RoseIssue else MaterialTheme.colorScheme.primary
                        ),
                        shape = RoundedCornerShape(9.dp)
                    ) {
                        Text(if (gwState.running) "Stop" else "Start", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                gwState.lastError?.let {
                    Text(it, fontSize = 11.sp, color = RoseIssue, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }

        // Quick Client Snippets
        item {
            val base = "http://127.0.0.1:${settings.gatewayPort}"
            val curlCmd = "curl $base/v1/chat/completions \\\n  -H \"Authorization: Bearer ${settings.unifiedApiKey}\" \\\n  -H \"Content-Type: application/json\" \\\n  -d '{\"model\":\"auto\",\"messages\":[{\"role\":\"user\",\"content\":\"Hello\"}]}'"
            val claudeCmd = "export ANTHROPIC_BASE_URL=\"$base\"\nexport ANTHROPIC_API_KEY=\"${settings.unifiedApiKey}\"\nclaude"

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Connect clients", style = MaterialTheme.typography.titleMedium)
                CodeSnippetCard("OpenAI / Termux curl", curlCmd) { copyToClipboard("curl", curlCmd) }
                CodeSnippetCard("Claude Code (Anthropic /v1/messages)", claudeCmd) { copyToClipboard("Claude env", claudeCmd) }
            }
        }

        // Server options + Catalog Feed + Remote Companion
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Configuration", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val p = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 3001
                            vm.store.updateSettings { it.copy(gatewayPort = p) }
                            vm.emitMessage("Saved port $p")
                        },
                        shape = RoundedCornerShape(9.dp)
                    ) { Text("Save") }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Bind LAN (0.0.0.0)", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Allow devices on your Wi-Fi to call this phone", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.gatewayBindLan, onCheckedChange = { on -> vm.store.updateSettings { it.copy(gatewayBindLan = on) } })
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep awake (WakeLock)", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Keep background server alive when screen turns off", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.gatewayWakeLock, onCheckedChange = { on -> vm.store.updateSettings { it.copy(gatewayWakeLock = on) } })
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                OutlinedTextField(
                    value = feedUrlText,
                    onValueChange = { feedUrlText = it },
                    label = { Text("Open / Community Catalog Feed URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        vm.store.updateSettings { it.copy(customCatalogFeedUrl = feedUrlText.trim()) }
                        vm.emitMessage("Saved feed URL")
                    },
                    shape = RoundedCornerShape(9.dp)
                ) { Text("Save feed URL", fontSize = 12.sp) }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Remote FreeLLMAPI Companion", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Route Playground via a Desktop/Docker FreeLLMAPI server", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.remoteServerMode, onCheckedChange = { on -> vm.store.updateSettings { it.copy(remoteServerMode = on) } })
                }
                if (settings.remoteServerMode) {
                    OutlinedTextField(value = remoteUrlText, onValueChange = { remoteUrlText = it }, label = { Text("Remote server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = remoteKeyText, onValueChange = { remoteKeyText = it }, label = { Text("Remote unified key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        vm.store.updateSettings { it.copy(remoteServerUrl = remoteUrlText.trim(), remoteApiKey = remoteKeyText.trim()) }
                        vm.emitMessage("Saved companion settings")
                    }) { Text("Save companion") }
                }
            }
        }
    }
}

@Composable
private fun CodeSnippetCard(title: String, code: String, onCopy: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Icon(Icons.Default.ContentCopy, null, Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy", fontSize = 11.sp)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
            Text(code, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(10.dp))
        }
    }
}
