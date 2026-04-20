package io.github.acedroidx.frp.frpcontrol

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.acedroidx.frp.frpcontrol.ui.theme.FrpControlTheme
import kotlinx.coroutines.launch

class LoginActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("LoginActivity", "onCreate called")
        setContent {
            FrpControlTheme {
                LoginScreen(
                    onLoginSuccess = {
                        Log.d("LoginActivity", "Login success, starting MainActivity")
                        startActivity(Intent(this, io.github.acedroidx.frp.MainActivity::class.java))
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(onLoginSuccess: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apiClient = remember { ApiClient(context) }

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var rawResponse by remember { mutableStateOf<String?>(null) }
    var successFrpcInfo by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "FRP设备控制 v1.5.0",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "服务器: 47.243.209.93:10086",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(48.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it; errorMsg = null; rawResponse = null; successFrpcInfo = "" },
            label = { Text("用户名") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !isLoading
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it; errorMsg = null; rawResponse = null; successFrpcInfo = "" },
            label = { Text("密码") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !isLoading
        )

        if (errorMsg != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = errorMsg!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        // 显示服务器原始响应（调试用）
        if (rawResponse != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("服务器响应:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    Text(
                        text = rawResponse!!,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
            }
        }

        // 成功时显示解析出的配置
        if (successFrpcInfo.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("登录成功，解析配置:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = successFrpcInfo,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = {
                if (username.isBlank() || password.isBlank()) {
                    errorMsg = "请输入用户名和密码"
                    return@Button
                }
                errorMsg = null
                rawResponse = null
                isLoading = true
                Log.d("LoginActivity", "Attempting login for user: $username")
                scope.launch {
                    val result = apiClient.login(username, password)
                    Log.d("LoginActivity", "Login result: success=${result.success} message=${result.message}")
                    isLoading = false

                    // 跳转到调试日志页面，不直接跳转到状态页
                    val successInfo: String
                    val errorInfo: String

                    if (result.success) {
                        // 保存凭据
                        val prefs = context.getSharedPreferences("frp_control", android.content.Context.MODE_PRIVATE)
                        val editor = prefs.edit()
                            .putString("username", username)
                            .putString("password", password)

                        // 保存连接信息
                        result.frpcConfig?.let { fc ->
                            editor.putString("server_addr", fc.serverAddr)
                            editor.putInt("server_port", fc.serverPort)
                            editor.putString("token", fc.token)
                            editor.putInt("remote_port", fc.remotePort)
                            editor.putInt("local_port", fc.localPort)
                            editor.putString("proxy_name", fc.proxyName)
                            successFrpcInfo = "server=${fc.serverAddr}:${fc.serverPort} remotePort=${fc.remotePort}"
                            Log.d("LoginActivity", "Saved frpc config: $successFrpcInfo")
                        } ?: run {
                            successFrpcInfo = "ERROR: frpcConfig is null!"
                        }
                        editor.apply()
                        successInfo = successFrpcInfo
                        errorInfo = ""
                    } else {
                        successInfo = ""
                        errorInfo = result.message
                    }

                    // 跳转到调试日志页面，停留5秒让用户看日志
                    val intent = Intent(context, DebugLogActivity::class.java).apply {
                            putExtra("success_info", successInfo)
                            putExtra("error_info", errorInfo)
                            putExtra("delay_ms", 5000L)
                    }
                    context.startActivity(intent)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isLoading
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Text("登录")
            }
        }
    }
}
