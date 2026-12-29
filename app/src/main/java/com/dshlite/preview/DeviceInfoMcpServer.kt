package com.dshlite.preview

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Locale

/**
 * Tiny MCP server over Streamable HTTP on 127.0.0.1.
 * It exposes exactly one read-only tool: device_info.
 */
class DeviceInfoMcpServer(
    private val context: Context,
    private val log: (String) -> Unit = {},
) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    val token: String = newToken()
    @Volatile var port: Int = 0
        private set

    fun start(): DeviceInfoMcpServer {
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        port = ss.localPort
        acceptThread = Thread({
            while (!ss.isClosed) {
                val socket = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    handle(socket)
                } catch (e: Exception) {
                    Log.w(TAG, "mcp request failed: ${e.message}")
                } finally {
                    runCatching { socket.close() }
                }
            }
        }, "device-mcp").apply {
            isDaemon = true
            start()
        }
        return this
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(" ")
        val method = parts.getOrElse(0) { "" }
        val path = parts.getOrElse(1) { "" }.substringBefore("?")
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val sep = line.indexOf(':')
            if (sep > 0) headers[line.substring(0, sep).trim().lowercase(Locale.US)] =
                line.substring(sep + 1).trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length > 1024 * 1024) {
            respond(output, 413, "Payload Too Large", null)
            return
        }
        val body = ByteArray(if (method == "POST") length else 0)
        readFully(input, body)

        if (path != "/mcp") {
            log("$method $path -> 404")
            respond(output, 404, "Not Found", null)
            return
        }
        if (headers["authorization"] != "Bearer $token") {
            log("$method $path -> 401")
            respond(output, 401, "Unauthorized", null)
            return
        }
        when (method) {
            "GET", "DELETE" -> {
                // Stateless server: no SSE stream and no sessions.
                log("$method /mcp -> 405")
                respond(output, 405, "Method Not Allowed", null)
                return
            }
            "POST" -> Unit
            else -> {
                respond(output, 405, "Method Not Allowed", null)
                return
            }
        }

        val request = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            respond(output, 400, "Bad Request", null)
            return
        }
        val methodName = request.optString("method")
        val hasId = request.has("id")
        if (!hasId) {
            // Notifications (including notifications/initialized) need no JSON-RPC response.
            log("POST $methodName (notification) -> 202")
            respond(output, 202, "Accepted", null)
            return
        }
        val id = request.get("id")
        val response = JSONObject().put("jsonrpc", "2.0").put("id", id)
        try {
            val result: JSONObject = when (methodName) {
                "initialize" -> JSONObject()
                    .put("protocolVersion", request.optJSONObject("params")?.optString("protocolVersion").orEmpty().ifEmpty { "2025-03-26" })
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "dsh-lite-device").put("version", "0.1.0"))
                    .put("instructions", "只读的基础 Android 设备信息工具。")
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", org.json.JSONArray().put(deviceInfoTool()))
                "tools/call" -> {
                    val name = request.optJSONObject("params")?.optString("name").orEmpty()
                    if (name != "device_info") throw IllegalArgumentException("Unknown tool: $name")
                    val text = DeviceInfo.collect(context)
                    JSONObject()
                        .put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                        .put("isError", false)
                }
                else -> throw IllegalArgumentException("Method not found: $methodName")
            }
            response.put("result", result)
            log("POST $methodName -> ok")
        } catch (e: Exception) {
            response.put("error", JSONObject().put("code", -32603).put("message", e.message ?: "error"))
            log("POST $methodName -> error: ${e.message}")
        }
        respond(output, 200, "OK", response.toString())
    }

    private fun deviceInfoTool(): JSONObject = JSONObject()
        .put("name", "device_info")
        .put("description", "读取这台 Android 设备的基础系统信息（品牌型号、Android 版本、屏幕、电量、存储、内存、网络、时间与亮屏状态等），仅只读。")
        .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()).put("additionalProperties", false))

    private fun respond(output: BufferedOutputStream, code: Int, reason: String, json: String?) {
        val data = json?.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            if (data != null) {
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ${data.size}\r\n")
            } else if (code == 202) {
                append("Content-Length: 0\r\n")
            }
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        output.write(head)
        if (data != null) output.write(data)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var byte = input.read()
        if (byte < 0) return null
        while (byte >= 0) {
            if (byte == '\n'.code) break
            if (byte != '\r'.code) out.write(byte)
            if (out.size() > 16 * 1024) throw IllegalArgumentException("HTTP header line too long")
            byte = input.read()
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val n = input.read(buffer, offset, buffer.size - offset)
            if (n < 0) break
            offset += n
        }
    }

    private fun newToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    companion object {
        private const val TAG = "DeviceMcp"
    }
}
