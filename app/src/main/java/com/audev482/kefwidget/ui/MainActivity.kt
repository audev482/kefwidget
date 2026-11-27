package com.audev482.kefwidget.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import com.audev482.kefwidget.KefWidgetApp
import com.audev482.kefwidget.network.LocalNetworkAccessHelper
import com.audev482.kefwidget.network.LocalNetworkAccessPolicy
import com.audev482.kefwidget.widget.KefWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var hasLocalNetworkPermission by mutableStateOf(true)

    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasLocalNetworkPermission = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KefWidgetApp
        hasLocalNetworkPermission = LocalNetworkAccessHelper.hasLocalNetworkPermission(this)

        lifecycleScope.launch {
            app.repository.initialize()
            if (hasLocalNetworkPermission && app.repository.state.value.config.isConfigured) {
                app.repository.refreshState()
            }
        }

        setContent {
            val isDark = isSystemInDarkTheme()
            val colorScheme = if (isDark) {
                darkColorScheme(
                    primary = Color(0xFF60A5FA),
                    onPrimary = Color(0xFF0B1F3A),
                    background = Color(0xFF0B1120),
                    surface = Color(0xFF162033),
                    onBackground = Color(0xFFF1F5F9),
                    onSurface = Color(0xFFF1F5F9)
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF1D4ED8),
                    onPrimary = Color.White,
                    background = Color(0xFFF1F5F9),
                    surface = Color.White,
                    onBackground = Color(0xFF0F172A),
                    onSurface = Color(0xFF0F172A)
                )
            }

            val uiState by app.repository.state.collectAsState()
            val diagnostics by app.repository.diagnostics.collectAsState()

            MaterialTheme(colorScheme = colorScheme) {
                SetupScreen(
                    uiState = uiState,
                    diagnostics = diagnostics,
                    hasLocalNetworkPermission = hasLocalNetworkPermission,
                    onRequestLocalNetworkPermission = {
                        localNetworkPermissionLauncher.launch(
                            LocalNetworkAccessPolicy.PERMISSION_ACCESS_LOCAL_NETWORK
                        )
                    },
                    onOpenAppSettings = { LocalNetworkAccessHelper.openAppSettings(this) },
                    onDiscover = { app.repository.discoverSpeakers() },
                    onSaveSpeaker = { host, name, model ->
                        app.repository.saveSpeaker(host, name, model)
                    },
                    onRefresh = { app.repository.refreshState() },
                    onTestVolumeDelta = { delta -> app.repository.adjustVolume(delta) },
                    onClearDiagnostics = { app.repository.clearDiagnostics() },
                    onPinWidget = { requestPinWidget() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasLocalNetworkPermission = LocalNetworkAccessHelper.hasLocalNetworkPermission(this)
    }

    private fun requestPinWidget(): Boolean {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, KefWidgetProvider::class.java)
        return if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(provider, null, null)
            true
        } else {
            false
        }
    }
}
