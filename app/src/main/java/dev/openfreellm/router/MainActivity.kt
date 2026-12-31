package dev.openfreellm.router

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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

enum class AppTab(val label: String) {
    MODELS("Models"),
    PLAYGROUND("Playground"),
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
            var activeTab by remember { mutableStateOf(AppTab.MODELS) }
            val snackbarHostState = remember { SnackbarHostState() }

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
                        // Top horizontal navbar matching github.com/tashfeenahmed/freellmapi
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth().statusBarsPadding()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(if (gatewayState.running) EmeraldHealthy else MaterialTheme.colorScheme.onSurface)
                                        )
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            text = "FreeLLMAPI",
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
                                                modifier = Modifier.padding(end = 6.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                val next = if (settings.themeMode == "dark") "light" else "dark"
                                                viewModel.store.updateSettings { it.copy(themeMode = next) }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (settings.themeMode == "dark") Icons.Default.LightMode else Icons.Default.DarkMode,
                                                contentDescription = "Toggle Theme",
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                // Horizontal top nav tabs with sharp bottom underline indicator
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                                ) {
                                    AppTab.entries.forEach { tab ->
                                        val selected = activeTab == tab
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .clickable { activeTab = tab }
                                                .padding(top = 2.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = tab.label,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(bottom = 8.dp)
                                                )
                                                if (tab == AppTab.GATEWAY && gatewayState.running) {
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
                                                    .width(44.dp)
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
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding()) {
                        when (activeTab) {
                            AppTab.MODELS -> ModelsRoutingScreen(viewModel)
                            AppTab.PLAYGROUND -> PlaygroundScreen(viewModel)
                            AppTab.KEYS -> KeysVaultScreen(viewModel)
                            AppTab.ANALYTICS -> AnalyticsScreen(viewModel)
                            AppTab.GATEWAY -> GatewayScreen(viewModel)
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
