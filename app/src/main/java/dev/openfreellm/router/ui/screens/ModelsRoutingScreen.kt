package dev.openfreellm.router.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.model.LlmModel
import dev.openfreellm.router.data.model.RoutingProfile
import dev.openfreellm.router.data.model.RoutingStrategy
import dev.openfreellm.router.engine.BanditScorer
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.theme.*

private enum class ModelSubTab(val label: String) {
    CHAT("Chat models"),
    FUSION("Fusion"),
    PROFILES("Profiles")
}

@Composable
fun ModelsRoutingScreen(vm: MainViewModel) {
    val models by vm.models.collectAsState()
    val keys by vm.keys.collectAsState()
    val logs by vm.logs.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val settings by vm.settings.collectAsState()
    val isSyncing by vm.isSyncingCatalog.collectAsState()

    var activeSubTab by remember { mutableStateOf(ModelSubTab.CHAT) }
    var searchQuery by remember { mutableStateOf("") }
    var filterVision by remember { mutableStateOf(false) }
    var filterTools by remember { mutableStateOf(false) }
    var minContextK by remember { mutableStateOf(0) } // 0=Any, 32, 128, 1000
    var showAllBudgetModels by remember { mutableStateOf(false) }
    var showPressureDetails by remember { mutableStateOf(false) }
    var showAdvancedRouting by remember { mutableStateOf(false) }
    var showCreateProfileDialog by remember { mutableStateOf(false) }

    val activePlatforms = remember(keys) {
        keys.filter { it.enabled }.map { it.platform.lowercase() }.toSet()
    }
    val statsMap = remember(logs) { vm.store.getModelStatsMap() }
    val activeCooldowns = remember(logs) { vm.router.cooldownTracker.activeCooldowns() }
    val recentFailuresCount = remember(logs) {
        val cutoff = System.currentTimeMillis() - 30 * 60_000L
        logs.count { !it.success && it.timestampMs >= cutoff }
    }
    val pressureCount = activeCooldowns.size + recentFailuresCount

    val totalBudgetM = remember(activePlatforms) {
        activePlatforms.sumOf { ProviderCatalog.getProvider(it)?.monthlyTokenEstimateMillions ?: 0L }.coerceAtLeast(1L)
    }
    val usedTokensThisMonth = remember(logs) {
        val monthAgo = System.currentTimeMillis() - 30L * 86_400_000L
        logs.filter { it.timestampMs >= monthAgo }.sumOf { it.totalTokens.toLong() }
    }

    val filteredModels = remember(models, searchQuery, filterVision, filterTools, minContextK, settings, logs) {
        models.filter { m ->
            val qOk = searchQuery.isBlank() ||
                m.displayName.contains(searchQuery, ignoreCase = true) ||
                m.modelId.contains(searchQuery, ignoreCase = true) ||
                m.platform.contains(searchQuery, ignoreCase = true)
            val vOk = !filterVision || m.supportsVision
            val tOk = !filterTools || m.supportsTools
            val cOk = minContextK == 0 || m.contextWindow >= minContextK * 1000
            qOk && vOk && tOk && cOk
        }.sortedWith(
            if (settings.strategy == RoutingStrategy.PRIORITY) {
                compareBy<LlmModel> { it.priority }
            } else {
                compareByDescending<LlmModel> { vm.computeLiveScore(it) }.thenBy { it.priority }
            }
        )
    }

    val currentWeights = remember(settings) {
        BanditScorer.presetWeights(settings.strategy, settings.customWeights)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Page Header + Segmented Pill Switcher (matches models.png)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column {
                    Text("Models", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Pick a routing strategy. In Manual mode you set the order; the other strategies route by live score across reliability, speed and intelligence.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Bordered segmented pill bar: [Chat models | Fusion | Profiles]
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    ModelSubTab.entries.forEach { tab ->
                        val sel = activeSubTab == tab
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { activeSubTab = tab }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (activeSubTab == ModelSubTab.FUSION) {
            item {
                FusionControlCard(vm = vm)
            }
        }

        if (activeSubTab == ModelSubTab.PROFILES) {
            item {
                ProfilesPanelCard(
                    profiles = profiles,
                    onSelect = { p ->
                        vm.setSelectedModelSpec(if (p.name == "default") "auto" else "auto:${p.name}")
                        vm.emitMessage("Selected profile auto:${p.name} for Playground")
                    },
                    onCreateClick = { showCreateProfileDialog = true }
                )
            }
        }

        // 1. Monthly token budget card (exact replica of github-hero.png & models.png)
        item {
            EditorialCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Monthly token budget", style = MaterialTheme.typography.titleMedium)
                    val totalTok = totalBudgetM * 1_000_000L
                    val remTok = (totalTok - usedTokensThisMonth).coerceAtLeast(0L)
                    val remPct = ((remTok * 100.0) / totalTok.coerceAtLeast(1L)).toInt()
                    Text(
                        text = "${formatShortTokens(remTok)} remaining · $remPct% of ${formatShortTokens(totalTok)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Multi-color segmented progress bar
                val budgetModels = models.filter { it.enabled }
                val barEntries = budgetModels.take(18)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                        .clip(RoundedCornerShape(5.dp))
                ) {
                    drawRoundRect(
                        color = Color(0xFFE5E7EB),
                        size = size,
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                    if (barEntries.isNotEmpty()) {
                        var x = 0f
                        val segW = (size.width * 0.78f) / barEntries.size
                        barEntries.forEachIndexed { idx, _ ->
                            val c = BudgetSegmentColors[idx % BudgetSegmentColors.size]
                            drawRect(
                                color = c,
                                topLeft = Offset(x, 0f),
                                size = Size((segW - 1.5f).coerceAtLeast(2f), size.height)
                            )
                            x += segW
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 2-column colored-dot legend list
                val visibleBudgetList = if (showAllBudgetModels) budgetModels else budgetModels.take(8)
                visibleBudgetList.chunked(2).forEachIndexed { rowIdx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEachIndexed { colIdx, m ->
                            val colorIdx = rowIdx * 2 + colIdx
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(BudgetSegmentColors[colorIdx % BudgetSegmentColors.size])
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = m.displayName,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = m.monthlyTokenBudget.removePrefix("~"),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showAllBudgetModels) "Show fewer ▲" else "Show all ${budgetModels.size} models ⌄",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { showAllBudgetModels = !showAllBudgetModels }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { vm.discoverAllConfiguredProviders() },
                            enabled = !isSyncing,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(if (isSyncing) "Syncing..." else "Live Discover", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { vm.syncPublicOrCustomCatalog() },
                            enabled = !isSyncing,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Sync Feed", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 2. Routing strategy card (exact match to models.png)
        item {
            EditorialCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Routing strategy", style = MaterialTheme.typography.titleMedium)
                    val weightsLabel = if (currentWeights != null) {
                        "rel ${(currentWeights.reliability * 100).toInt()}% · spd ${(currentWeights.speed * 100).toInt()}% · int ${(currentWeights.intelligence * 100).toInt()}%"
                    } else {
                        "manual order"
                    }
                    Text(
                        text = weightsLabel,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Segmented strategy pills: [Manual | Balanced | Smartest | Fastest | Most reliable | Custom | Decision]
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val orderedStrategies = listOf(
                        RoutingStrategy.PRIORITY to "Manual",
                        RoutingStrategy.BALANCED to "Balanced",
                        RoutingStrategy.SMARTEST to "Smartest",
                        RoutingStrategy.FASTEST to "Fastest",
                        RoutingStrategy.RELIABLE to "Most reliable",
                        RoutingStrategy.CUSTOM to "Custom",
                        RoutingStrategy.DECISION to "Decision"
                    )
                    orderedStrategies.forEach { (strat, shortLabel) ->
                        val sel = settings.strategy == strat
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { vm.store.updateSettings { it.copy(strategy = strat) } }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = shortLabel,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Scores update from live traffic. Order below is live routing order.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (showAdvancedRouting) "Hide options" else "More options ⌄",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clickable { showAdvancedRouting = !showAdvancedRouting }
                    )
                }

                // Custom sliders when Custom strategy selected
                if (settings.strategy == RoutingStrategy.CUSTOM) {
                    Spacer(Modifier.height(10.dp))
                    val w = settings.customWeights
                    MiniWeightSlider("Reliability", w.reliability.toFloat(), ReliabilityGreen) { v ->
                        vm.store.updateSettings { it.copy(customWeights = it.customWeights.copy(reliability = v.toDouble()).normalized()) }
                    }
                    MiniWeightSlider("Speed", w.speed.toFloat(), SpeedBlue) { v ->
                        vm.store.updateSettings { it.copy(customWeights = it.customWeights.copy(speed = v.toDouble()).normalized()) }
                    }
                    MiniWeightSlider("Intelligence", w.intelligence.toFloat(), IntelPurple) { v ->
                        vm.store.updateSettings { it.copy(customWeights = it.customWeights.copy(intelligence = v.toDouble()).normalized()) }
                    }
                }

                AnimatedVisibility(visible = showAdvancedRouting) {
                    Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        CompactToggleRow("Thompson Sampling exploration", settings.exploreEnabled) { on ->
                            vm.store.updateSettings { it.copy(exploreEnabled = on) }
                        }
                        CompactToggleRow("Peak-hours reliability shift (18:00–06:00 UTC)", settings.peakHours.enabled) { on ->
                            vm.store.updateSettings { it.copy(peakHours = it.peakHours.copy(enabled = on)) }
                        }
                        CompactToggleRow("Sticky sessions + context handoff (${settings.stickySessionMinutes}m)", settings.contextHandoffEnabled) { on ->
                            vm.store.updateSettings { it.copy(contextHandoffEnabled = on) }
                        }
                        CompactToggleRow("Prompt compression pipeline", settings.compressionEnabled) { on ->
                            vm.store.updateSettings { it.copy(compressionEnabled = on) }
                        }
                    }
                }
            }
        }

        // 3. Router pressure card (exact match to models.png)
        item {
            EditorialCard(onClick = { showPressureDetails = !showPressureDetails }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = if (pressureCount > 0) AmberPressure else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Router pressure", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Penalties, cooldowns, and failures from the last 30 min",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "$pressureCount active",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        if (showPressureDetails) Icons.Default.ExpandLess else Icons.Default.ChevronRight,
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = showPressureDetails) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(8.dp))
                        if (activeCooldowns.isEmpty()) {
                            Text("No active cooldowns. All configured models are clear.", fontSize = 12.sp, color = EmeraldHealthy)
                        } else {
                            activeCooldowns.forEach { (k, state) ->
                                val remSec = ((state.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                                Text("• $k — ${state.reason} (${remSec}s left)", fontSize = 12.sp, color = RoseIssue)
                            }
                            TextButton(onClick = {
                                vm.router.cooldownTracker.clearAll()
                                vm.emitMessage("Cleared all active cooldowns")
                            }) { Text("Reset cooldowns") }
                        }
                    }
                }
            }
        }

        // 4. Search & Capability / Context filter row (exact match to models.png)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search models or providers...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TogglePill("Vision", filterVision) { filterVision = !filterVision }
                    TogglePill("Tools", filterTools) { filterTools = !filterTools }
                    Spacer(Modifier.width(4.dp))
                    Row(
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                            .padding(2.dp)
                    ) {
                        listOf(0 to "Any ctx", 32 to "32K+", 128 to "128K+", 1000 to "1M+").forEach { (k, lbl) ->
                            val sel = minContextK == k
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable { minContextK = k }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    lbl,
                                    fontSize = 11.sp,
                                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Ranked Model Rows with Reliability / Speed / Intelligence bars + Score + On toggle
        itemsIndexed(filteredModels, key = { _, m -> m.id }) { index, model ->
            val hasKey = model.platform.lowercase() in activePlatforms
            val score = vm.computeLiveScore(model)
            val st = statsMap[model.fullKey]
            val relPct = ((st?.successRate ?: 0.90) * 100).toInt().coerceIn(5, 100)
            val spdPct = ((1.0 - (model.speedRank.coerceIn(1, 12) - 1) / 11.0) * 100).toInt().coerceIn(12, 100)
            val intPct = ((1.0 - (model.intelligenceRank.coerceIn(1, 12) - 1) / 11.0) * 100).toInt().coerceIn(12, 100)

            ModelTableRowCard(
                rank = index + 1,
                model = model,
                hasKey = hasKey,
                relPct = relPct,
                spdPct = spdPct,
                intPct = intPct,
                score = score,
                manualMode = settings.strategy == RoutingStrategy.PRIORITY,
                onToggle = { vm.store.setModelEnabled(model.id, it) },
                onMoveUp = { vm.moveModelPriority(model.id, -1) },
                onMoveDown = { vm.moveModelPriority(model.id, +1) }
            )
        }
    }

    if (showCreateProfileDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var visionOnly by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateProfileDialog = false },
            title = { Text("New Routing Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile slug (e.g. coding)") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = visionOnly, onCheckedChange = { visionOnly = it })
                        Text("Vision models only")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val slug = name.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
                    if (slug.isNotBlank()) {
                        vm.store.saveProfile(
                            RoutingProfile(
                                name = slug,
                                description = desc.ifBlank { "Custom chain $slug" },
                                strategyOverride = RoutingStrategy.SMARTEST,
                                requireVision = visionOnly
                            )
                        )
                        vm.emitMessage("Created profile auto:$slug")
                        showCreateProfileDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateProfileDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ModelTableRowCard(
    rank: Int,
    model: LlmModel,
    hasKey: Boolean,
    relPct: Int,
    spdPct: Int,
    intPct: Int,
    score: Double,
    manualMode: Boolean,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    EditorialCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$rank",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!hasKey) {
                        Text("no key", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    MetaTag(model.platform)
                    MetaTag("${model.monthlyTokenBudget}/mo")
                    MetaTag("${model.contextWindow / 1000}K ctx")
                    if (model.supportsVision) {
                        ColorPill("Vision", VisionBadgeBg, VisionBadgeText)
                    }
                    if (model.supportsTools) {
                        ColorPill("Tools", ToolsBadgeBg, ToolsBadgeText)
                    }
                }
            }

            if (manualMode) {
                IconButton(onClick = onMoveUp, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, "Up", Modifier.size(18.dp))
                }
                IconButton(onClick = onMoveDown, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, "Down", Modifier.size(18.dp))
                }
            }

            Text(
                text = String.format("%.3f", score),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Switch(checked = model.enabled, onCheckedChange = onToggle)
        }

        Spacer(Modifier.height(8.dp))

        // Three inline horizontal metric bars matching models.png (Reliability / Speed / Intelligence)
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetricMiniBar("Rel", relPct, ReliabilityGreen, Modifier.weight(1f))
            MetricMiniBar("Spd", spdPct, SpeedBlue, Modifier.weight(1f))
            MetricMiniBar("Int", intPct, IntelPurple, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MetricMiniBar(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((value / 100f).coerceIn(0.05f, 1f))
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
        Spacer(Modifier.width(4.dp))
        Text("$value", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FusionControlCard(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    EditorialCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Fusion (Multi-Model Synthesis)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Fans your prompt out to ${settings.fusionPanelSize} diverse free models in parallel, then synthesizes one best answer via a judge model.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.fusionEnabled,
                onCheckedChange = { on -> vm.store.updateSettings { it.copy(fusionEnabled = on) } }
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Panel size:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf(2, 3, 4).forEach { n ->
                TogglePill("$n models", settings.fusionPanelSize == n) {
                    vm.store.updateSettings { it.copy(fusionPanelSize = n) }
                }
            }
        }
    }
}

@Composable
private fun ProfilesPanelCard(
    profiles: List<RoutingProfile>,
    onSelect: (RoutingProfile) -> Unit,
    onCreateClick: () -> Unit
) {
    EditorialCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Named Fallback Profiles", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(
                onClick = onCreateClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(30.dp)
            ) { Text("+ New profile", fontSize = 11.sp) }
        }
        Spacer(Modifier.height(8.dp))
        profiles.forEach { p ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(p) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("auto:${p.name}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text(p.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EditorialCard(
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val mod = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surface)
        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
        .let { if (onClick != null) it.clickable { onClick() } else it }
        .padding(14.dp)
    Column(modifier = mod, content = content)
}

@Composable
private fun TogglePill(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetaTag(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColorPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

@Composable
private fun MiniWeightSlider(label: String, value: Float, color: Color, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 11.sp)
            Text("${(value * 100).toInt()}%", fontSize = 11.sp, color = color, fontFamily = FontFamily.Monospace)
        }
        Slider(value = value.coerceIn(0.05f, 0.9f), onValueChange = onChange, valueRange = 0.05f..0.9f)
    }
}

@Composable
private fun CompactToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatShortTokens(n: Long): String = when {
    n >= 1_000_000_000L -> String.format("%.1fB", n / 1_000_000_000.0)
    n >= 1_000_000L -> String.format("%.1fM", n / 1_000_000.0)
    n >= 1_000L -> String.format("%.1fK", n / 1_000.0)
    else -> n.toString()
}
