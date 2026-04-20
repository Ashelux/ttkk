package io.github.acedroidx.frp.frpcontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.acedroidx.frp.frpcontrol.ui.theme.FrpControlTheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

class StatusActivity : ComponentActivity() {

    private val prefs by lazy { getSharedPreferences("frp_control", Context.MODE_PRIVATE) }
    private var connectionInfo by mutableStateOf(ConnectionInfo())
    private var isRefreshing by mutableStateOf(false)

    data class ConnectionInfo(
        val isConnected: Boolean = false,
        val serverAddr: String = "",
        val remotePort: Int = 0,
        val localPort: Int = 5555,
        val deviceId: String = "",
        val deviceName: String = "",
        val connectedSince: String = "",
        val errorMsg: String = ""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadConnectionInfo()

        setContent {
            FrpControlTheme {
                StatusScreen(
                    info = connectionInfo,
                    isRefreshing = isRefreshing,
                    onRefresh = { refreshStatus() },
                    onStop = { stopService() },
                    onLogout = { logout() },
                    onViewLogs = { viewDebugLogs() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loadConnectionInfo()
    }

    private fun loadConnectionInfo() {
        android.util.Log.d("StatusActivity", "loadConnectionInfo() called")
        val prefs = getSharedPreferences("frp_control", Context.MODE_PRIVATE)
        val username = prefs.getString("username", null)
        val password = prefs.getString("password", null)
        val serverAddr = prefs.getString("server_addr", null)
        val remotePort = prefs.getInt("remote_port", -1)

        android.util.Log.d("StatusActivity", "Prefs: username=$username server_addr=$serverAddr remote_port=$remotePort")

        if (username == null || password == null) {
            // Not logged in, go back to login
            finish()
            startActivity(Intent(this, LoginActivity::class.java))
            return
        }

        val isReallyConnected = remotePort > 0
        connectionInfo = ConnectionInfo(
            isConnected = isReallyConnected,
            serverAddr = serverAddr ?: "47.243.209.93",
            remotePort = if (remotePort > 0) remotePort else 0,
            localPort = prefs.getInt("local_port", 5555),
            deviceId = prefs.getString("device_id", "") ?: "",
            deviceName = prefs.getString("device_name", "${Build.MANUFACTURER} ${Build.MODEL}") ?: "",
            connectedSince = prefs.getString("connected_since", "") ?: ""
        )
        android.util.Log.d("StatusActivity", "connectionInfo updated: isConnected=${connectionInfo.isConnected} port=${connectionInfo.remotePort}")
    }

    private fun refreshStatus() {
        isRefreshing = true
        // Trigger DeviceService to update status
        val intent = Intent(this, DeviceService::class.java).apply {
            action = DeviceService.ACTION_START
        }
        startForegroundService(intent)
        isRefreshing = false
    }

    private fun stopService() {
        val intent = Intent(this, DeviceService::class.java).apply {
            action = DeviceService.ACTION_STOP
        }
        startService(intent)
        connectionInfo = connectionInfo.copy(isConnected = false)
    }

    private fun logout() {
        // Clear credentials
        getSharedPreferences("frp_control", Context.MODE_PRIVATE).edit().clear().apply()
        // Stop service
        val intent = Intent(this, DeviceService::class.java).apply {
            action = DeviceService.ACTION_STOP
        }
        startService(intent)
        // Go to login
        finish()
        startActivity(Intent(this, LoginActivity::class.java))
    }

    private fun viewDebugLogs() {
        startActivity(Intent(this, DebugLogActivity::class.java).apply {
            putExtra("delay_ms", 0L)
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(
    info: StatusActivity.ConnectionInfo,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onStop: () -> Unit,
    onLogout: () -> Unit,
    onViewLogs: () -> Unit
) {
    var showLogoutDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("端口暴露状态") },
                actions = {
                    TextButton(onClick = onViewLogs) {
                        Text("📋日志")
                    }
                    IconButton(onClick = onRefresh) {
                        Text("刷新")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // DEBUG: 显示 SharedPreferences 里的原始值
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Text("【调试信息】", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("serverAddr=${info.serverAddr}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text("remotePort=${info.remotePort}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text("localPort=${info.localPort}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text("deviceId=${info.deviceId}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text("isConnected=${info.isConnected}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }

            // Connection Status Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (info.isConnected)
                        MaterialTheme.colorScheme.primaryContainer
                    else
                        MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (info.isConnected) "● 已连接" else "○ 未连接",
                        fontSize = 24.sp,
                        color = if (info.isConnected)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.error
                    )
                    if (info.isConnected && info.remotePort > 0) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "公网地址: ${info.serverAddr}:${info.remotePort}",
                            fontSize = 16.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // Connection Details
            if (info.isConnected) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DetailRow("本地端口", "${info.localPort}")
                        DetailRow("远程端口", "${info.remotePort}")
                        DetailRow("设备ID", info.deviceId)
                        DetailRow("设备名称", info.deviceName)
                        if (info.connectedSince.isNotEmpty()) {
                            DetailRow("连接时间", info.connectedSince)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // ADB Connect hint
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "ADB 连接命令",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "adb connect ${info.serverAddr}:${info.remotePort}",
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Action Buttons
            if (info.isConnected) {
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("停止连接")
                }
            }

            TextButton(
                onClick = { showLogoutDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("退出登录")
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = { Text("确定退出登录？退出后将停止端口暴露服务。") },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    onLogout()
                }) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}
