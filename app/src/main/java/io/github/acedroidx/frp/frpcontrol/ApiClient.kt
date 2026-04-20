package io.github.acedroidx.frp.frpcontrol

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject
import org.json.JSONArray

class ApiClient(private val context: Context) {
    private val TAG = "ApiClient"
    private val prefs: SharedPreferences = context.getSharedPreferences("frp_control", Context.MODE_PRIVATE)
    private val baseUrl = "http://47.243.209.93:10086"

    data class LoginResult(
        val success: Boolean,
        val message: String,
        val token: String = "",
        val frpcConfig: FrpcConfig? = null
    )

    data class FrpcConfig(
        val serverAddr: String,
        val serverPort: Int,
        val token: String,
        val remotePort: Int,
        val localPort: Int,
        val proxyName: String
    )

    data class Command(val id: Int, val command: String, val status: Int)

    suspend fun login(username: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        try {
            val deviceId = getMyDeviceId()
            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
            val json = JSONObject().apply {
                put("username", username)
                put("password", password)
                put("device_id", deviceId)
                put("device_name", deviceName)
            }
            val response = postJson("$baseUrl/api/login", json.toString())
            Log.d(TAG, "login raw response: $response")

            val root = JSONObject(response)
            val code = root.optInt("code", -1)
            Log.d(TAG, "login code: $code")

            if (code == 200) {
                prefs.edit()
                    .putString("username", username)
                    .putString("token", root.optString("token", ""))
                    .apply()

                val fcJson = root.optJSONObject("frpc_config")
                val fc = if (fcJson != null) {
                    FrpcConfig(
                        serverAddr = fcJson.optString("server_addr", ""),
                        serverPort = fcJson.optInt("server_port", 7000),
                        token = fcJson.optString("token", ""),
                        remotePort = fcJson.optInt("remote_port", 0),
                        localPort = fcJson.optInt("local_port", 5555),
                        proxyName = fcJson.optString("proxy_name", "phone")
                    )
                } else null

                Log.d(TAG, "frpcConfig parsed: server=${fc?.serverAddr}:${fc?.serverPort} remotePort=${fc?.remotePort}")

                LoginResult(true, root.optString("msg", "OK"),
                    token = root.optString("token", ""),
                    frpcConfig = fc)
            } else {
                LoginResult(false, root.optString("msg", "登录失败"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "login error", e)
            LoginResult(false, "网络错误: ${e.message}")
        }
    }

    suspend fun heartbeat(deviceId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().put("device_id", deviceId)
            val response = postJson("$baseUrl/api/heartbeat", json.toString())
            val root = JSONObject(response)
            root.optInt("code", -1) == 200
        } catch (e: Exception) {
            Log.e(TAG, "heartbeat error", e)
            false
        }
    }

    suspend fun getCommands(deviceId: String): List<Command> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Command>()
        try {
            val url = "$baseUrl/api/commands?device_id=${URLEncoder.encode(deviceId, "UTF-8")}"
            val response = get(url)
            Log.d(TAG, "getCommands response: $response")
            val root = JSONObject(response)
            val data = root.optJSONArray("data") ?: JSONArray()
            for (i in 0 until data.length()) {
                val item = data.getJSONObject(i)
                result.add(Command(
                    id = item.optInt("id", 0),
                    command = item.optString("command", ""),
                    status = item.optInt("status", 0)
                ))
            }
        } catch (e: Exception) {
            Log.e(TAG, "getCommands error", e)
        }
        result
    }

    suspend fun reportResult(commandId: Int, result: String, status: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("command_id", commandId)
                put("result", result)
                put("status", status)
            }
            val response = postJson("$baseUrl/api/commands/report", json.toString())
            val root = JSONObject(response)
            root.optInt("code", -1) == 200
        } catch (e: Exception) {
            Log.e(TAG, "reportResult error", e)
            false
        }
    }

    private fun getMyDeviceId(): String {
        var id = prefs.getString("device_id", null)
        if (id == null) {
            id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            prefs.edit().putString("device_id", id).apply()
        }
        return id
    }

    private fun postJson(urlStr: String, json: String): String {
        val url = URL(urlStr)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.outputStream.write(json.toByteArray())
        conn.outputStream.flush()
        val reader = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8"))
        return reader.readText()
    }

    private fun get(urlStr: String): String {
        val url = URL(urlStr)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val reader = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8"))
        return reader.readText()
    }
}
