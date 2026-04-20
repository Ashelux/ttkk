package io.github.acedroidx.frp.frpcontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.acedroidx.frp.MainActivity
import io.github.acedroidx.frp.R
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.File

class DeviceService : Service() {
    private val TAG = "DeviceService"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var apiClient: ApiClient
    private var deviceId: String = ""
    private var isRunning = false
    private var heartbeatJob: Job? = null
    private var commandJob: Job? = null
    private var frpcProcess: Process? = null

    companion object {
        const val CHANNEL_ID = "device_service_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "io.github.acedroidx.frp.frpcontrol.START"
        const val ACTION_STOP = "io.github.acedroidx.frp.frpcontrol.STOP"
        const val FRPC_CONFIG_FILENAME = "frpc_control.toml"
    }

    override fun onCreate() {
        super.onCreate()
        apiClient = ApiClient(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startDeviceService()
            ACTION_STOP -> stopDeviceService()
        }
        return START_STICKY
    }

    private fun startDeviceService() {
        if (isRunning) return
        isRunning = true
        startForeground(NOTIFICATION_ID, createNotification("连接中..."))

        scope.launch {
            deviceId = getMyDeviceId()
            Log.d(TAG, "Device ID: $deviceId")

            val prefs = getSharedPreferences("frp_control", Context.MODE_PRIVATE)
            val username = prefs.getString("username", null)
            val password = prefs.getString("password", null)

            if (username == null || password == null) {
                Log.e(TAG, "No saved credentials")
                stopSelf()
                return@launch
            }

            // Login + get frpc config
            val loginResult = apiClient.login(username, password)
            if (!loginResult.success) {
                Log.e(TAG, "Login failed: ${loginResult.message}")
                stopSelf()
                return@launch
            }

            val fc = loginResult.frpcConfig
            if (fc == null) {
                Log.e(TAG, "No frpc config in login response: ${loginResult.message}")
                stopSelf()
                return@launch
            }

            Log.d(TAG, "Login OK, server=${fc.serverAddr}:${fc.serverPort} remote_port=${fc.remotePort} local_port=${fc.localPort}")

            // Save connection info for StatusActivity to display
            getSharedPreferences("frp_control", MODE_PRIVATE).edit()
                .putString("server_addr", fc.serverAddr)
                .putInt("remote_port", fc.remotePort)
                .putInt("local_port", fc.localPort)
                .putString("connected_since", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()))
                .apply()

            // Test server connectivity before starting frpc
            if (!testServerConnectivity(fc.serverAddr, fc.serverPort)) {
                Log.e(TAG, "Cannot reach server ${fc.serverAddr}:${fc.serverPort}, will retry in background")
            }

            setupFrpcConfig(fc)
            startFrpc()
            startHeartbeat()
            startCommandPolling()
            updateNotification("端口 ${fc.remotePort} 已暴露")
        }
    }

    private fun stopDeviceService() {
        isRunning = false
        heartbeatJob?.cancel()
        commandJob?.cancel()
        try {
            frpcProcess?.destroyForcibly()
            frpcProcess = null
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping frpc: ${e.message}")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startHeartbeat() {
        heartbeatJob = scope.launch {
            while (isActive && isRunning) {
                apiClient.heartbeat(deviceId)
                delay(60000)
            }
        }
    }

    private fun startCommandPolling() {
        commandJob = scope.launch {
            while (isActive && isRunning) {
                val commands = apiClient.getCommands(deviceId)
                for (cmd in commands) {
                    executeCommand(cmd)
                }
                delay(5000)
            }
        }
    }

    private suspend fun executeCommand(cmd: ApiClient.Command) {
        Log.d(TAG, "Executing cmd ${cmd.id}: ${cmd.command}")
        try {
            val result = execCommand(cmd.command)
            val status = if (result.startsWith("ERROR")) 3 else 2
            apiClient.reportResult(cmd.id, result, status)
        } catch (e: Exception) {
            apiClient.reportResult(cmd.id, "ERROR: ${e.message}", 3)
        }
    }

    private fun execCommand(command: String): String {
        return try {
            val parts = command.split(" ", limit = 2)
            val adbCmd = if (parts[0] == "shell") {
                "adb -s $deviceId shell ${parts[1]}"
            } else if (parts[0] == "install") {
                "adb -s $deviceId install -r ${parts[1]}"
            } else {
                "adb -s $deviceId $command"
            }
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", adbCmd))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val output = reader.readText()
            process.waitFor()
            output.ifEmpty { "OK" }
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
    }

    private fun setupFrpcConfig(fc: ApiClient.FrpcConfig) {
        Log.d(TAG, "Setting up frpc config: server=${fc.serverAddr}:${fc.serverPort} remotePort=${fc.remotePort}")
        val config = """
serverAddr = "${fc.serverAddr}"
serverPort = ${fc.serverPort}
auth.token = "${fc.token}"
loginFailExit = false

[[proxies]]
name = "${fc.proxyName}"
type = "tcp"
localIP = "127.0.0.1"
localPort = ${fc.localPort}
remotePort = ${fc.remotePort}
        """.trimIndent()
        Log.d(TAG, "frpc config content:\n$config")

        // 写到 filesDir，与原版 ShellService 保持一致
        val configFile = File(filesDir, FRPC_CONFIG_FILENAME)
        configFile.writeText(config)
        // 确保 filesDir 和配置文件对子进程可读
        filesDir.setReadable(true, false)
        filesDir.setExecutable(true, false)
        configFile.setReadable(true, false)
        Log.d(TAG, "Config written: ${configFile.absolutePath}, readable=${configFile.canRead()}")
        DebugLogActivity.addLog(TAG, "Config written: ${configFile.absolutePath}")
    }

    private fun startFrpc() {
        try {
            // 二进制：从 nativeLibraryDir 取完整路径（该目录有执行权限）
            val ainfo = packageManager.getApplicationInfo(
                packageName, android.content.pm.PackageManager.GET_SHARED_LIBRARY_FILES
            )
            val frpcBinary = File(ainfo.nativeLibraryDir, "libfrpc.so")
            val configFile = File(filesDir, FRPC_CONFIG_FILENAME)

            Log.d(TAG, "frpc binary: ${frpcBinary.absolutePath}, exists=${frpcBinary.exists()}, size=${frpcBinary.length()}")
            Log.d(TAG, "config file: ${configFile.absolutePath}, exists=${configFile.exists()}")
            DebugLogActivity.addLog(TAG, "frpc binary: ${frpcBinary.absolutePath} exists=${frpcBinary.exists()}")

            if (!frpcBinary.exists()) {
                Log.e(TAG, "libfrpc.so not found in nativeLibraryDir")
                DebugLogActivity.addLog(TAG, "ERROR: libfrpc.so not found")
                return
            }
            if (!configFile.exists()) {
                Log.e(TAG, "$FRPC_CONFIG_FILENAME not found")
                DebugLogActivity.addLog(TAG, "ERROR: config file not found")
                return
            }

            // 关键：-c 用相对文件名，workingDir 设为 filesDir
            // 这样 frpc 子进程继承 APP 的 UID，在 filesDir 下解析相对路径读取配置
            // 与原版 ShellService 的做法一致
            val command = listOf(frpcBinary.absolutePath, "-c", FRPC_CONFIG_FILENAME)
            Log.d(TAG, "Starting frpc: $command (workDir=${filesDir.absolutePath})")
            DebugLogActivity.addLog(TAG, "frpc cmd: $command")

            val processBuilder = ProcessBuilder(command)
            processBuilder.directory(filesDir)  // 工作目录 = 配置文件所在目录
            processBuilder.redirectErrorStream(true)
            frpcProcess = processBuilder.start()

            // 后台读取 frpc 输出
            scope.launch {
                try {
                    frpcProcess?.inputStream?.bufferedReader()?.use { reader ->
                        reader.lineSequence().forEach { line ->
                            Log.d(TAG, "[frpc] $line")
                            DebugLogActivity.addLog("frpc", line)
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "frpc stream closed: ${e.message}")
                }
                val exitCode = try { frpcProcess?.exitValue() } catch (e: Exception) { -1 }
                Log.d(TAG, "frpc exited with code: $exitCode")
                DebugLogActivity.addLog(TAG, "frpc exited with code: $exitCode")
            }

            Log.d(TAG, "frpc started, pid=${frpcProcess?.toString()}")
            DebugLogActivity.addLog(TAG, "frpc started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start frpc", e)
            DebugLogActivity.addLog(TAG, "Failed to start frpc: ${e.message}")
        }
    }

    private fun testServerConnectivity(host: String, port: Int): Boolean {
        return try {
            val sock = java.net.Socket()
            sock.connect(java.net.InetSocketAddress(host, port), 5000)
            sock.close()
            Log.d(TAG, "Server $host:$port is reachable")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Cannot reach $host:$port: ${e.message}")
            false
        }
    }

    private fun getMyDeviceId(): String {
        val prefs = getSharedPreferences("frp_control", Context.MODE_PRIVATE)
        var id = prefs.getString("device_id", null)
        if (id == null) {
            id = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
            prefs.edit().putString("device_id", id).apply()
        }
        return id
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "设备服务", NotificationManager.IMPORTANCE_LOW)
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, createNotification(text))
    }

    private fun createNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, DeviceService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FRP设备控制")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopPending)
            .build()
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        super.onDestroy()
        try {
            frpcProcess?.destroyForcibly()
            frpcProcess = null
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping frpc on destroy: ${e.message}")
        }
        scope.cancel()
    }
}
