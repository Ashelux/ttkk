package io.github.acedroidx.frp.frpcontrol

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.acedroidx.frp.frpcontrol.ui.theme.FrpControlTheme
import java.text.SimpleDateFormat
import java.util.*

class DebugLogActivity : ComponentActivity() {

    companion object {
        val logLines = mutableStateListOf<String>()
        private val handler = Handler(Looper.getMainLooper())

        fun addLog(tag: String, msg: String) {
            val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
            val line = "$time [$tag] $msg"
            handler.post {
                logLines.add(line)
                if (logLines.size > 200) logLines.removeAt(0)
            }
        }

        fun clear() {
            handler.post { logLines.clear() }
        }
    }

    private val autoCloseHandler = Handler(Looper.getMainLooper())
    private var navigateRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val successInfo = intent.getStringExtra("success_info") ?: ""
        val errorInfo = intent.getStringExtra("error_info") ?: ""
        val delayMs = intent.getLongExtra("delay_ms", 3000L)

        addLog("DebugLog", "Activity started")
        if (successInfo.isNotEmpty()) addLog("Login", "SUCCESS: $successInfo")
        if (errorInfo.isNotEmpty()) addLog("Login", "ERROR: $errorInfo")

        if (delayMs > 0) {
            navigateRunnable = Runnable {
                addLog("DebugLog", "Auto-navigating in ${delayMs}ms")
                navigateNext()
            }
            autoCloseHandler.postDelayed(navigateRunnable!!, delayMs)
        }

        setContent {
            FrpControlTheme {
                DebugLogScreen(
                    onContinue = {
                        autoCloseHandler.removeCallbacks(navigateRunnable ?: Runnable {})
                        navigateNext()
                    },
                    onClearLogs = { clear() }
                )
            }
        }
    }

    private fun navigateNext() {
        // 检查是否已登录
        val prefs = getSharedPreferences("frp_control", Context.MODE_PRIVATE)
        val username = prefs.getString("username", null)
        if (username != null) {
            startActivity(Intent(this, StatusActivity::class.java))
        } else {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        autoCloseHandler.removeCallbacks(navigateRunnable ?: Runnable {})
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugLogScreen(
    onContinue: () -> Unit,
    onClearLogs: () -> Unit
) {
    val logs = DebugLogActivity.logLines
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("调试日志") },
                actions = {
                    TextButton(onClick = onClearLogs) {
                        Text("清日志", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onContinue) {
                        Text("继续 →")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Text(
                text = "所有日志会实时显示在此（最多200条，自动滚动）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(8.dp)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E1E))
                    .padding(8.dp)
            ) {
                LazyColumn(state = listState) {
                    items(logs.size) { index ->
                        val line = logs[index]
                        val isError = line.contains("ERROR", ignoreCase = true) || line.contains("error", ignoreCase = true)
                        val isWarn = line.contains("WARN", ignoreCase = true) || line.contains("warn", ignoreCase = true)
                        Text(
                            text = line,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                isError -> Color(0xFFFF6B6B)
                                isWarn -> Color(0xFFFFD93D)
                                else -> Color(0xFF4EC9B0)
                            }
                        )
                    }
                }
            }
        }
    }
}
