package dev.openfreellm.router

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.screens.*
import dev.openfreellm.router.ui.theme.EmeraldHealthy
import dev.openfreellm.router.ui.theme.FreeLlmApiTheme

enum class SettingsSection(val label: String) {
    MODELS("Models"),
    KEYS("Keys"),
    ANALYTICS("Analytics"),
    GATEWAY("Gateway")
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission for Android 13+ foreground service */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        setContent {
            val settings by viewModel.settings.collectAsState()
            val gatewayState by viewModel.gatewayState.collectAsState()
            var showSettings by remember { mutableStateOf(false) }
            var activeSection by remember { mutableStateOf(SettingsSection.MODELS) }
            val snackbarHostState = remember { SnackbarHostState() }

            BackHandler(enabled = showSettings) {
                showSettings = false
            }

            LaunchedEffect(Unit) {
                viewModel.snackbarMessage.collect { msg ->
                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                }
            }

            FreeLlmApiTheme(themeMode = settings.themeMode) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        if (showSettings) {
                            // GitHub-matched Settings workspace header with top-left Back to Chat
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().statusBarsPadding()
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(onClick = { showSettings = false }) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.ArrowBack,
                                                    contentDescription = "Back to Chat",
                                                    tint = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(if (gatewayState.running) EmeraldHealthy else MaterialTheme.colorScheme.onSurface)
                                            )
                                            Spacer(Modifier.width(7.dp))
                                            Text(
                                                text = "FreeLLMAPI Settings",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (gatewayState.running) {
                                                Text(
                                                    text = ":${gatewayState.port}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = EmeraldHealthy,
                                                    modifier = Modifier.padding(end = 4.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    val next = if (settings.themeMode == "dark") "light" else "dark"
                                                    viewModel.store.updateSettings { it.copy(themeMode = next) }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = if (settings.themeMode == "dark") Icons.Default.LightMode else Icons.Default.DarkMode,
                                                    contentDescription = "Toggle Theme",
                                                    modifier = Modifier.size(19.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    // Horizontal Settings sections matching GitHub navbar
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(22.dp)
                                    ) {
                                        SettingsSection.entries.forEach { sec ->
                                            val selected = activeSection == sec
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                modifier = Modifier
                                                    .clickable { activeSection = sec }
                                                    .padding(top = 2.dp)
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = sec.label,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(bottom = 8.dp)
                                                    )
                                                    if (sec == SettingsSection.GATEWAY && gatewayState.running) {
                                                        Spacer(Modifier.width(4.dp))
                                                        Box(
                                                            Modifier
                                                                .padding(bottom = 8.dp)
                                                                .size(6.dp)
                                                                .clip(CircleShape)
                                                                .background(EmeraldHealthy)
                                                        )
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .width(46.dp)
                                                        .height(2.dp)
                                                        .background(
                                                            if (selected) MaterialTheme.colorScheme.onSurface
                                                            else MaterialTheme.colorScheme.surface
                                                        )
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding()) {
                        if (!showSettings) {
                            PlaygroundScreen(
                                vm = viewModel,
                                onOpenSettings = { showSettings = true }
                            )
                        } else {
                            when (activeSection) {
                                SettingsSection.MODELS -> ModelsRoutingScreen(viewModel)
                                SettingsSection.KEYS -> KeysVaultScreen(viewModel)
                                SettingsSection.ANALYTICS -> AnalyticsScreen(viewModel)
                                SettingsSection.GATEWAY -> GatewayScreen(viewModel)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
