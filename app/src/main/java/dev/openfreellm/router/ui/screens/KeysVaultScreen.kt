package dev.openfreellm.router.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.ApiKeyRecord
import dev.openfreellm.router.data.model.KeySelectionStrategy
import dev.openfreellm.router.data.model.KeyStatus
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class KeysSubTab(val label: String) {
    PROVIDERS("Providers"),
    UNIFIED("Unified API key"),
    ANTHROPIC("Anthropic")
}

private enum class KeysFilter(val label: String) {
    ALL("All"),
    HEALTHY("Healthy"),
    ISSUES("Issues"),
    DISABLED("Disabled")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysVaultScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val keys by vm.keys.collectAsState()
    val settings by vm.settings.collectAsState()
    val testingKeyId by vm.testingKeyId.collectAsState()

    var activeSubTab by remember { mutableStateOf(KeysSubTab.PROVIDERS) }
    var activeFilter by remember { mutableStateOf(KeysFilter.ALL) }
    var filterQuery by remember { mutableStateOf("") }
    var expandedPlatforms by remember { mutableStateOf(setOf<String>()) }
    var showAddKeyDialog by remember { mutableStateOf(false) }
    var showBulkImportDialog by remember { mutableStateOf(false) }
    var preselectedPlatform by remember { mutableStateOf("google") }

    val keysByPlatform = remember(keys) { keys.groupBy { it.platform.lowercase() } }

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        vm.emitMessage("Copied $label")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Top action buttons (exact match to keys.png)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column {
                    Text("Keys", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Provider credentials and the unified API key your apps connect with.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // [Check all] [Import .env] [+ Add key]
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.checkAllKeys() },
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Check all", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { showBulkImportDialog = true },
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.FileUpload, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import .env", fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            preselectedPlatform = "google"
                            showAddKeyDialog = true
                        },
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("+ Add key", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Sub-tabs: [Providers | Unified API key | Anthropic]
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    KeysSubTab.entries.forEach { tab ->
                        val sel = activeSubTab == tab
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { activeSubTab = tab }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (activeSubTab == KeysSubTab.UNIFIED) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Unified API key", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Point any OpenAI-compatible client at http://127.0.0.1:${settings.gatewayPort}/v1 using this single Bearer token. Provider keys stay AES-256-GCM encrypted in Android Keystore.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            settings.unifiedApiKey,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { copyText("Unified API key", settings.unifiedApiKey) }) { Text("Copy key") }
                        OutlinedButton(onClick = {
                            vm.store.regenerateUnifiedApiKey()
                            vm.emitMessage("Rotated unified API key")
                        }) { Text("Rotate") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Text("Key rotation strategy", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KeySelectionStrategy.entries.forEach { ks ->
                            val sel = settings.keySelection == ks
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(7.dp))
                                    .clickable { vm.store.updateSettings { it.copy(keySelection = ks) } }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(ks.label, fontSize = 11.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else if (activeSubTab == KeysSubTab.ANTHROPIC) {
            item {
                val base = "http://127.0.0.1:${settings.gatewayPort}"
                val snippet = "export ANTHROPIC_BASE_URL=\"$base\"\nexport ANTHROPIC_API_KEY=\"${settings.unifiedApiKey}\"\nclaude"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Anthropic Messages Bridge (/v1/messages)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Start the Gateway tab server, then run Claude Code or any Anthropic SDK against your free pool:",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(snippet, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(10.dp))
                    }
                    Button(onClick = { copyText("Anthropic setup", snippet) }) { Text("Copy Claude Code env") }
                }
            }
        } else {
            // Providers Sub-Tab (exact match to keys.png!)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = { Text("Filter providers or keys", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            KeysFilter.entries.forEach { f ->
                                val sel = activeFilter == f
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                        .clickable { activeFilter = f }
                                        .padding(horizontal = 9.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        f.label,
                                        fontSize = 12.sp,
                                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Text(
                            "${keysByPlatform.size} active · ${keys.size} keys",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Provider rows sorted with configured providers first, matching keys.png
            val displayedProviders = ProviderCatalog.providers
                .filter { spec ->
                    val pKeys = keysByPlatform[spec.id].orEmpty()
                    val qOk = filterQuery.isBlank() ||
                        spec.displayName.contains(filterQuery, ignoreCase = true) ||
                        spec.id.contains(filterQuery, ignoreCase = true) ||
                        pKeys.any { it.label.contains(filterQuery, ignoreCase = true) }
                    val fOk = when (activeFilter) {
                        KeysFilter.ALL -> true
                        KeysFilter.HEALTHY -> pKeys.any { it.enabled && it.status == KeyStatus.HEALTHY }
                        KeysFilter.ISSUES -> pKeys.any { it.status == KeyStatus.INVALID || it.status == KeyStatus.ERROR || it.status == KeyStatus.RATE_LIMITED }
                        KeysFilter.DISABLED -> pKeys.any { !it.enabled }
                    }
                    qOk && fOk
                }
                .sortedByDescending { keysByPlatform[it.id]?.size ?: 0 }

            items(displayedProviders, key = { it.id }) { spec ->
                val pKeys = keysByPlatform[spec.id].orEmpty()
                val isExpanded = spec.id in expandedPlatforms
                val allEnabled = pKeys.isNotEmpty() && pKeys.any { it.enabled }
                val healthyCount = pKeys.count { it.status == KeyStatus.HEALTHY }
                val issueCount = pKeys.count { it.status == KeyStatus.INVALID || it.status == KeyStatus.ERROR || it.status == KeyStatus.RATE_LIMITED }

                Column(modifier = Modifier.fillMaxWidth()) {
                    // Collapsible Provider Header Row (matches keys.png exactly!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (pKeys.isEmpty()) {
                                    preselectedPlatform = spec.id
                                    showAddKeyDialog = true
                                } else {
                                    expandedPlatforms = if (isExpanded) expandedPlatforms - spec.id else expandedPlatforms + spec.id
                                }
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Switch(
                            checked = allEnabled,
                            onCheckedChange = { on ->
                                if (pKeys.isEmpty()) {
                                    preselectedPlatform = spec.id
                                    showAddKeyDialog = true
                                } else {
                                    pKeys.forEach { vm.store.setKeyEnabled(it.id, on) }
                                }
                            }
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (spec.keyless) "${spec.displayName} (no key needed)" else spec.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (pKeys.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                    ) {
                                        Text("${pKeys.size}", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                            if (pKeys.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (healthyCount > 0) {
                                        StatusDotText(EmeraldHealthy, "$healthyCount healthy")
                                    }
                                    if (issueCount > 0) {
                                        StatusDotText(RoseIssue, "$issueCount issue")
                                    }
                                    if (healthyCount == 0 && issueCount == 0) {
                                        StatusDotText(MaterialTheme.colorScheme.onSurfaceVariant, "${pKeys.size} unverified")
                                    }
                                }
                            } else {
                                Text(
                                    spec.freeTierSummary,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (spec.signupUrl.isNotBlank()) {
                            IconButton(
                                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.signupUrl))) } },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, "Get Free Key", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Icon(
                            if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Expanded individual key cards (matches Mistral expanded row in keys.png)
                    AnimatedVisibility(visible = isExpanded && pKeys.isNotEmpty()) {
                        Column(
                            modifier = Modifier.padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pKeys.forEach { keyRec ->
                                ExpandedKeyRowCard(
                                    record = keyRec,
                                    isTesting = testingKeyId == keyRec.id,
                                    onTest = { vm.testKeyHealth(keyRec) },
                                    onDiscover = { vm.discoverLiveModelsForKey(keyRec) },
                                    onDelete = {
                                        vm.store.deleteKey(keyRec.id)
                                        vm.emitMessage("Removed ${keyRec.label}")
                                    }
                                )
                            }
                            TextButton(
                                onClick = {
                                    preselectedPlatform = spec.id
                                    showAddKeyDialog = true
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("+ Add another ${spec.displayName} key", fontSize = 11.sp)
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                }
            }
        }
    }

    // Add Key Modal Dialog
    if (showAddKeyDialog) {
        var selectedPlatform by remember(preselectedPlatform) { mutableStateOf(preselectedPlatform) }
        var label by remember { mutableStateOf("") }
        var rawKey by remember { mutableStateOf("") }
        var customUrl by remember { mutableStateOf("") }
        var customModel by remember { mutableStateOf("") }
        var expandedDropdown by remember { mutableStateOf(false) }
        val spec = ProviderCatalog.getProvider(selectedPlatform)

        AlertDialog(
            onDismissRequest = { showAddKeyDialog = false },
            title = { Text("Add provider key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = expandedDropdown,
                        onExpandedChange = { expandedDropdown = !expandedDropdown }
                    ) {
                        OutlinedTextField(
                            value = spec?.displayName ?: selectedPlatform,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Provider") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedDropdown) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = expandedDropdown,
                            onDismissRequest = { expandedDropdown = false },
                            modifier = Modifier.heightIn(max = 260.dp)
                        ) {
                            ProviderCatalog.providers.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.displayName) },
                                    onClick = {
                                        selectedPlatform = p.id
                                        expandedDropdown = false
                                    }
                                )
                            }
                        }
                    }
                    if (spec != null && spec.freeTierSummary.isNotBlank()) {
                        Text(spec.freeTierSummary, fontSize = 11.sp, color = EmeraldHealthy)
                    }
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Label (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = rawKey,
                        onValueChange = { rawKey = it },
                        label = { Text(if (spec?.keyless == true) "API key (optional)" else "API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (selectedPlatform == "custom") {
                        OutlinedTextField(
                            value = customUrl,
                            onValueChange = { customUrl = it },
                            label = { Text("Base URL (e.g. http://192.168.1.5:11434/v1)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = customModel,
                            onValueChange = { customModel = it },
                            label = { Text("Model ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val isCustomValid = selectedPlatform != "custom" || customUrl.isNotBlank()
                    val isKeyValid = rawKey.isNotBlank() || spec?.keyless == true || selectedPlatform == "custom"
                    if (isCustomValid && isKeyValid) {
                        vm.addProviderKey(
                            platform = selectedPlatform,
                            label = label,
                            rawKey = rawKey,
                            baseUrl = customUrl.takeIf { selectedPlatform == "custom" },
                            customModelId = customModel.takeIf { selectedPlatform == "custom" }
                        )
                        showAddKeyDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddKeyDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBulkImportDialog) {
        var bulkText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBulkImportDialog = false },
            title = { Text("Bulk .env import") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste .env lines or raw keys (one per line). Platforms auto-detect from prefixes (AIza, gsk_, csk-, sk-or-, nvapi-, hf_) or variable names.",
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = bulkText,
                        onValueChange = { bulkText = it },
                        placeholder = { Text("GROQ_API_KEY=gsk_...\nGEMINI_API_KEY=AIza...") },
                        minLines = 5,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.bulkImportKeys(bulkText)
                    showBulkImportDialog = false
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showBulkImportDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StatusDotText(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExpandedKeyRowCard(
    record: ApiKeyRecord,
    isTesting: Boolean,
    onTest: () -> Unit,
    onDiscover: () -> Unit,
    onDelete: () -> Unit
) {
    val dotColor = when (record.status) {
        KeyStatus.HEALTHY -> EmeraldHealthy
        KeyStatus.RATE_LIMITED -> AmberPressure
        KeyStatus.INVALID, KeyStatus.ERROR -> RoseIssue
        KeyStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val checkedTime = record.lastCheckedAtMs?.let {
        SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(it))
    } ?: "never"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Text(
                record.maskedKey,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${record.platform} · ${record.status.name.lowercase()}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(checkedTime, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!record.lastError.isNullOrBlank()) {
            Text(record.lastError, fontSize = 11.sp, color = RoseIssue, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isTesting) "Checking..." else "Check",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(enabled = !isTesting) { onTest() }
            )
            Text("·", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Discover models",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onDiscover() }
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Remove",
                fontSize = 11.sp,
                color = RoseIssue,
                modifier = Modifier.clickable { onDelete() }
            )
        }
    }
}
