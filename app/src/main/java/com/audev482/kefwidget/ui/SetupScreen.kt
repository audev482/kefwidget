package com.audev482.kefwidget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.kef.lsxii.model.DiscoveredSpeaker
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(
    uiState: KefWidgetUiState,
    diagnostics: List<String>,
    hasLocalNetworkPermission: Boolean,
    onRequestLocalNetworkPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDiscover: suspend () -> Result<List<DiscoveredSpeaker>>,
    onSaveSpeaker: suspend (host: String, name: String, model: String) -> Result<KefWidgetUiState>,
    onRefresh: suspend () -> Result<KefWidgetUiState>,
    onTestVolumeDelta: suspend (Int) -> Result<KefWidgetUiState>,
    onClearDiagnostics: () -> Unit,
    onPinWidget: () -> Boolean
) {
    val scope = rememberCoroutineScope()
    var manualHost by remember(uiState.config.host) { mutableStateOf(uiState.config.host) }
    var isDiscovering by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredSpeaker>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "KEF Remote Widget",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Select your KEF LSX II speaker once, then control it directly from your home screen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!hasLocalNetworkPermission) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Local Network Access Required",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Allow local network access so the widget can discover and control your KEF speaker on Wi-Fi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRequestLocalNetworkPermission) {
                                Text("Grant Access")
                            }
                            OutlinedButton(onClick = onOpenAppSettings) {
                                Text("App Settings")
                            }
                        }
                    }
                }
            }

            if (uiState.config.isConfigured) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Active Speaker",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = uiState.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${uiState.config.host}  •  " +
                                if (uiState.live.isOnline) {
                                    "${KefWidgetDomain.formatSourceLabel(uiState.live.source)}  •  Vol ${uiState.live.volume}%"
                                } else {
                                    uiState.live.errorMessage ?: "Offline"
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val pinned = onPinWidget()
                                statusMessage = if (pinned) {
                                    "Widget pin request sent to launcher."
                                } else {
                                    "Long-press your home screen and add \"KEF Remote\"."
                                }
                            }) {
                                Text("Add Widget to Home")
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    isConnecting = true
                                    onRefresh()
                                    isConnecting = false
                                }
                            }) {
                                Text("Refresh")
                            }
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Discover on Wi-Fi",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                isDiscovering = true
                                statusMessage = null
                                onDiscover()
                                    .onSuccess { list ->
                                        discovered = list
                                        statusMessage = if (list.isEmpty()) {
                                            "No KEF speakers found. Try entering the IP below."
                                        } else {
                                            "Found ${list.size} speaker(s). Tap one to connect."
                                        }
                                    }
                                    .onFailure { err ->
                                        statusMessage = "Discovery failed: ${err.message}"
                                    }
                                isDiscovering = false
                            }
                        },
                        enabled = !isDiscovering,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isDiscovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.height(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("Scan Local Network")
                        }
                    }

                    discovered.forEach { speaker ->
                        val speakerName = speaker.deviceName.orEmpty()
                        val speakerModel = speaker.modelName.orEmpty()
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isConnecting = true
                                    manualHost = speaker.host
                                    onSaveSpeaker(speaker.host, speakerName, speakerModel)
                                        .onSuccess {
                                            statusMessage = "Connected to ${speakerName.ifBlank { speaker.host }} (${speaker.host})"
                                        }
                                        .onFailure { err ->
                                            statusMessage = "Saved ${speaker.host}, but refresh failed: ${err.message}"
                                        }
                                    isConnecting = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start
                            ) {
                                Text(
                                    text = speakerName.ifBlank { speaker.host },
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${speaker.host}  •  ${speakerModel.ifBlank { "KEF Speaker" }}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Manual Speaker IP",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = manualHost,
                        onValueChange = { manualHost = it },
                        label = { Text("IP Address (e.g. 192.168.68.59)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                isConnecting = true
                                statusMessage = null
                                onSaveSpeaker(manualHost.trim(), "", "")
                                    .onSuccess { state ->
                                        statusMessage = "Connected to ${state.displayName}"
                                    }
                                    .onFailure { err ->
                                        statusMessage = "Connection failed: ${err.message}"
                                    }
                                isConnecting = false
                            }
                        },
                        enabled = !isConnecting && manualHost.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isConnecting) "Connecting..." else "Save & Test Connection")
                    }
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scope.launch { onTestVolumeDelta(-1) } }) {
                            Text("Test -1")
                        }
                        OutlinedButton(onClick = { scope.launch { onTestVolumeDelta(+1) } }) {
                            Text("Test +1")
                        }
                        OutlinedButton(onClick = onClearDiagnostics) {
                            Text("Clear")
                        }
                    }
                    if (diagnostics.isEmpty()) {
                        Text(
                            text = "No events yet. Tap a widget button or Test -1/+1 above.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        diagnostics.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}
