package dev.openfreellm.router.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openfreellm.router.data.model.ChatAttachment
import dev.openfreellm.router.data.model.ChatMessage
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.theme.*
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaygroundScreen(
    vm: MainViewModel,
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val chatState by vm.chatState.collectAsState()
    val settings by vm.settings.collectAsState()
    val gatewayState by vm.gatewayState.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val conversations by vm.conversations.collectAsState()
    val models by vm.models.collectAsState()
    val keys by vm.keys.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var showSystemPrompt by remember { mutableStateOf(false) }
    var showConversationsSheet by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val input = context.contentResolver.openInputStream(uri)
                val bmp = BitmapFactory.decodeStream(input)
                input?.close()
                if (bmp != null) {
                    val scale = minOf(1f, 1024f / maxOf(bmp.width, bmp.height))
                    val scaled = if (scale < 1f) {
                        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
                    } else bmp
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    vm.addAttachment(ChatAttachment("image.jpg", "image/jpeg", true, b64))
                    vm.emitMessage("Attached image (auto-routes to Vision model)")
                }
            }.onFailure { vm.emitMessage("Failed to load image: ${it.message}") }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val name = uri.lastPathSegment?.substringAfterLast("/") ?: "file.txt"
                vm.addAttachment(ChatAttachment(name, "text/plain", false, text.take(24_000)))
                vm.emitMessage("Attached $name")
            }.onFailure { vm.emitMessage("Failed to read file: ${it.message}") }
        }
    }

    LaunchedEffect(chatState.messages.size, chatState.streamingContent.length) {
        if (chatState.messages.isNotEmpty() || chatState.isGenerating) {
            val idx = (chatState.messages.size + if (chatState.isGenerating) 1 else 0 - 1).coerceAtLeast(0)
            listState.animateScrollToItem(idx)
        }
    }

    val selectorLabel = when {
        settings.fusionEnabled -> "Fusion (${settings.fusionPanelSize}x)"
        chatState.selectedModelSpec == "auto" -> "Auto (fallback chain)"
        else -> chatState.selectedModelSpec
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Dedicated Chat Header: Settings button on TOP-LEFT, Model Selector center, History + New Chat right
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Settings button in TOP-LEFT
                    Box {
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "Settings",
                                modifier = Modifier.size(21.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (gatewayState.running) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 6.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(EmeraldHealthy)
                            )
                        }
                    }

                    // Model / Fallback Chain Selector Pill in center
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
                            .clickable { showModelPicker = true }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = selectorLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            Icons.Default.UnfoldMore,
                            null,
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { showConversationsSheet = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.History,
                            contentDescription = "Chat History",
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { vm.startNewConversation() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.AddComment,
                            contentDescription = "New Chat",
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (chatState.errorBanner != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(RoseIssue.copy(alpha = 0.08f))
                        .border(1.dp, RoseIssue.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(10.dp)
                ) {
                    Text(chatState.errorBanner.orEmpty(), fontSize = 12.sp, color = RoseIssue)
                }
            }

            // Main clean bordered chat canvas (matching GitHub Playground chat aesthetic)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                if (chatState.messages.isEmpty() && !chatState.isGenerating) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "Send a message to get started.",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Using $selectorLabel. Tap Settings (top-left) to manage models, keys, analytics & gateway.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(chatState.messages, key = { it.id }) { msg ->
                            EditorialChatBubble(
                                message = msg,
                                onCopy = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Response", msg.content))
                                    vm.emitMessage("Copied to clipboard")
                                }
                            )
                        }
                        if (chatState.isGenerating) {
                            item(key = "streaming") {
                                EditorialStreamingBubble(
                                    chatState.streamingContent,
                                    chatState.streamingReasoning,
                                    settings.fusionEnabled
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Compact inline controls row: > System prompt + Fusion + Compress
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f).clickable { showSystemPrompt = !showSystemPrompt },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (showSystemPrompt) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                            null,
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (chatState.systemPrompt.isBlank()) "System prompt" else "System prompt (active)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (settings.fusionEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.store.updateSettings { it.copy(fusionEnabled = !it.fusionEnabled) } }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                "Fusion",
                                fontSize = 11.sp,
                                color = if (settings.fusionEnabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (settings.compressionEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.store.updateSettings { it.copy(compressionEnabled = !it.compressionEnabled) } }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                "Compress",
                                fontSize = 11.sp,
                                color = if (settings.compressionEnabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = showSystemPrompt) {
                    OutlinedTextField(
                        value = chatState.systemPrompt,
                        onValueChange = { vm.setSystemPrompt(it) },
                        placeholder = { Text("Optional system instructions...", fontSize = 12.sp) },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                }
            }

            if (chatState.pendingAttachments.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    chatState.pendingAttachments.forEachIndexed { idx, att ->
                        InputChip(
                            selected = true,
                            onClick = { vm.removeAttachment(idx) },
                            label = { Text(att.name, fontSize = 11.sp) },
                            trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Message Composer
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.AddPhotoAlternate, "Attach image", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { filePicker.launch(arrayOf("text/*", "application/json")) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.AttachFile, "Attach file", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Message FreeLLMAPI...", fontSize = 13.sp) },
                    maxLines = 4,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                )
                if (chatState.isGenerating) {
                    FilledIconButton(
                        onClick = { vm.stopGeneration() },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = RoseIssue),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Stop, "Stop")
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            val t = inputText
                            inputText = ""
                            vm.sendMessage(t)
                        },
                        enabled = inputText.isNotBlank() || chatState.pendingAttachments.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send")
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        ModalBottomSheet(onDismissRequest = { showModelPicker = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(max = 460.dp)) {
                Text("Select Model or Route", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                val activePlatforms = keys.filter { it.enabled }.map { it.platform.lowercase() }.toSet()
                val readyModels = models.filter { it.enabled && it.platform.lowercase() in activePlatforms }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val aliases = listOf(
                        "auto" to "Auto (fallback chain)",
                        "auto:smartest" to "Auto: Smartest",
                        "auto:fastest" to "Auto: Fastest",
                        "auto:balanced" to "Auto: Balanced",
                        "auto:reliable" to "Auto: Most reliable",
                        "auto:decision" to "Auto: Decision classifier"
                    ) + profiles.filter { it.name != "default" }.map { "auto:${it.name}" to "Profile: ${it.name}" }
                    items(aliases) { (spec, label) ->
                        ListItem(
                            headlineContent = { Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(spec, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            modifier = Modifier.clickable {
                                vm.store.updateSettings { it.copy(fusionEnabled = false) }
                                vm.setSelectedModelSpec(spec)
                                showModelPicker = false
                            }
                        )
                    }
                    items(readyModels) { m ->
                        ListItem(
                            headlineContent = { Text(m.displayName, fontSize = 13.sp) },
                            supportingContent = { Text("${m.platform} · ${m.modelId}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.clickable {
                                vm.store.updateSettings { it.copy(fusionEnabled = false) }
                                vm.setSelectedModelSpec(m.fullKey)
                                showModelPicker = false
                            }
                        )
                    }
                }
            }
        }
    }

    if (showConversationsSheet) {
        ModalBottomSheet(onDismissRequest = { showConversationsSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(max = 400.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Conversations", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { vm.startNewConversation(); showConversationsSheet = false }) { Text("+ New chat") }
                }
                LazyColumn {
                    items(conversations, key = { it.id }) { conv ->
                        ListItem(
                            headlineContent = { Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp) },
                            trailingContent = {
                                IconButton(onClick = { vm.deleteConversation(conv.id) }) {
                                    Icon(Icons.Default.DeleteOutline, "Delete", Modifier.size(18.dp))
                                }
                            },
                            modifier = Modifier.clickable {
                                vm.selectConversation(conv.id)
                                showConversationsSheet = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialChatBubble(message: ChatMessage, onCopy: () -> Unit) {
    val isUser = message.role == "user"
    var showThinking by remember { mutableStateOf(false) }
    var showDrafts by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                .padding(11.dp)
        ) {
            if (!message.reasoningContent.isNullOrBlank()) {
                Text(
                    if (showThinking) "▾ Hide reasoning" else "▸ Show reasoning",
                    fontSize = 11.sp,
                    color = AmberPressure,
                    modifier = Modifier.clickable { showThinking = !showThinking }.padding(bottom = 4.dp)
                )
                AnimatedVisibility(visible = showThinking) {
                    Text(
                        message.reasoningContent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }

            Text(
                text = message.content,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            )

            if (message.fusionDrafts.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (showDrafts) "▾ Hide ${message.fusionDrafts.size} Fusion drafts" else "▸ View ${message.fusionDrafts.size} Fusion drafts",
                    fontSize = 11.sp,
                    color = IntelPurple,
                    modifier = Modifier.clickable { showDrafts = !showDrafts }
                )
                AnimatedVisibility(visible = showDrafts) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        message.fusionDrafts.forEach { d ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                    .padding(6.dp)
                            ) {
                                Text("${d.displayName} · ${d.latencyMs}ms", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Text(d.error ?: d.content.take(300), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (!isUser && message.routedVia != null) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    val meta = buildString {
                        append(message.routedVia)
                        message.latencyMs?.let { append(" · ${it}ms") }
                        message.totalTokens?.let { append(" · $it tok") }
                        message.compressionSavedTokens?.let { append(" · -$it saved") }
                    }
                    Text(meta, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(
                        Icons.Default.ContentCopy,
                        "Copy",
                        Modifier.size(14.dp).clickable { onCopy() },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorialStreamingBubble(content: String, reasoning: String, isFusion: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                if (isFusion) "Running Fusion panel..." else "Routing & streaming...",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (reasoning.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(reasoning.takeLast(240), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = AmberPressure)
        }
        if (content.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(content, fontSize = 13.sp)
        }
    }
}
