package com.arter.hdcudid

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Minimal loopback HTTP server receiving the DevEco login callback (tempToken), the same way
 * DevEco Studio does on the desktop.
 */
class LoginCallbackServer(
    private val csrf: String,
    private val onToken: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    @Volatile private var done = false

    fun start() {
        thread(isDaemon = true, name = "login-callback") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(client) } }
            }
        }
    }

    fun stop() = runCatching { socket.close() }

    private fun handle(client: Socket) = client.use { s ->
        s.soTimeout = 10_000
        val input = BufferedInputStream(s.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = requestLine.split(' ')
        val method = parts.getOrElse(0) { "GET" }
        val target = parts.getOrElse(1) { "/" }
        val values = query(target.substringAfter('?', ""))
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len in 1..65536) {
            val body = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = input.read(body, read, len - read)
                if (n < 0) break
                read += n
            }
            values.putAll(decodeBody(String(body, 0, read), headers["content-type"].orEmpty()))
        }

        val cors = buildString {
            val origin = headers["origin"]
            append("Access-Control-Allow-Origin: ${origin ?: "*"}\r\n")
            if (origin != null) append("Access-Control-Allow-Credentials: true\r\nVary: Origin\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: ${headers["access-control-request-headers"] ?: "Content-Type"}\r\n")
            append("Access-Control-Allow-Private-Network: true\r\nCache-Control: no-store\r\n")
        }
        val out = s.getOutputStream()
        if (method == "OPTIONS") {
            out.write("HTTP/1.1 204 No Content\r\n${cors}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }

        var status = "200 OK"
        var extra = ""
        var message = "ok"
        val hasCallback = values.containsKey("tempToken") || values.containsKey("code") || method == "POST"
        if (hasCallback && !done) {
            val code = values["code"].orEmpty()
            val token = values["tempToken"].orEmpty()
            when {
                !MessageDigest.isEqual(csrf.toByteArray(), code.toByteArray()) -> { status = "400 Bad Request"; message = "invalid code" }
                token.isEmpty() -> {
                    status = "400 Bad Request"
                    message = if (values["quit"] in setOf("quit", "access_denied")) "用户取消了授权" else "缺少 tempToken"
                    done = true
                    onError(message)
                }
                else -> {
                    done = true
                    status = "302 Found"
                    extra = "Location: ${HwApi.BASE}/console/DevEcoIDE/loginSuccess\r\n"
                    message = "授权成功"
                    onToken(token)
                }
            }
        }
        val bytes = message.toByteArray()
        out.write(
            ("HTTP/1.1 $status\r\n$cors${extra}Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
        )
        out.write(bytes)
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString()
            if (b == '\n'.code) return buf.toString().trimEnd('\r')
            buf.write(b)
            if (buf.size() > 16_384) return null
        }
    }

    private fun query(text: String): MutableMap<String, String> {
        val m = mutableMapOf<String, String>()
        if (text.isEmpty()) return m
        for (pair in text.split('&')) {
            val kv = pair.split('=', limit = 2)
            m[URLDecoder.decode(kv[0], "UTF-8")] = if (kv.size == 2) URLDecoder.decode(kv[1], "UTF-8") else ""
        }
        return m
    }

    private fun decodeBody(body: String, type: String): Map<String, String> = when {
        type.contains("json", true) -> runCatching {
            var o = JSONObject(body)
            o.optJSONObject("data")?.let { o = it }
            o.keys().asSequence().associateWith { k ->
                val v = o.opt(k)
                if (v is org.json.JSONArray && v.length() > 0) v.opt(v.length() - 1)?.toString().orEmpty() else v?.toString().orEmpty()
            }
        }.getOrDefault(emptyMap())
        body.startsWith("--") -> {
            val boundary = body.lineSequence().first().trim()
            val name = Regex("""(?i)content-disposition:[^\r\n]*\bname="([^"]+)"""")
            body.split(boundary).mapNotNull { part ->
                val end = part.indexOf("\r\n\r\n")
                if (end < 0) return@mapNotNull null
                val n = name.find(part.substring(0, end))?.groupValues?.get(1) ?: return@mapNotNull null
                n to part.substring(end + 4).removeSuffix("\r\n")
            }.toMap()
        }
        else -> query(body)
    }
}
