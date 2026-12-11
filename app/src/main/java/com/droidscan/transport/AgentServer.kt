package com.droidscan.transport

import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.*
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

data class AgentCommand(val requestId: String, val cmd: String, val args: JSONObject? = null)
data class AgentResult(val requestId: String, val cmd: String, val ok: Boolean, val message: String?, val data: JSONObject?)
data class WebTestResult(val test: String, val metrics: JSONObject, val suggested: String?)

/**
 * Servidor HTTP/1.0 mínimo (sin dependencias) que escucha en el puerto 8765.
 * Solo acepta conexiones que llegan por la interfaz de Anclaje USB (rndis/ncm/usb) o loopback,
 * de modo que nadie en una red WiFi puede enviar datos al teléfono.
 */
class AgentServer(private val ctx: Context, private val scope: CoroutineScope) {
    companion object { const val PORT = 8765; private const val TAG = "AgentServer"; private const val MAX_BODY = 32 * 1024 * 1024 }

    private var server: ServerSocket? = null
    private val queue = ConcurrentLinkedQueue<AgentCommand>()
    private val lastPoll = AtomicLong(0)
    private var seq = 0

    private val _diagnostics = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val diagnostics: SharedFlow<String> = _diagnostics
    private val _results = MutableSharedFlow<AgentResult>(extraBufferCapacity = 16)
    val results: SharedFlow<AgentResult> = _results
    private val _webResults = MutableSharedFlow<WebTestResult>(extraBufferCapacity = 16)
    val webResults: SharedFlow<WebTestResult> = _webResults
    val webTest = MutableStateFlow<String?>(null)
    private val _agentAlive = MutableStateFlow(false)
    val agentAlive: StateFlow<Boolean> = _agentAlive
    val agentSession = MutableStateFlow<String?>(null)
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    fun start() {
        if (server != null) return
        scope.launch(Dispatchers.IO) {
            try {
                val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                server = ss; _running.value = true
                while (isActive) {
                    val s = try { ss.accept() } catch (e: SocketException) { break }
                    launch { handle(s) }
                }
            } catch (e: Exception) { Log.e(TAG, "server", e) } finally { _running.value = false; server = null }
        }
        scope.launch { while (isActive) { _agentAlive.value = System.currentTimeMillis() - lastPoll.get() < 7000; delay(1000) } }
    }

    fun stop() { try { server?.close() } catch (_: Exception) {} }

    fun send(cmd: String, args: JSONObject? = null): String {
        val id = "r${++seq}-${System.currentTimeMillis() % 100000}"
        queue.add(AgentCommand(id, cmd, args)); return id
    }

    private fun allowed(s: Socket): Boolean {
        val local = s.localAddress
        if (local.isLoopbackAddress) return true
        val ni = NetworkInterface.getByInetAddress(local) ?: return false
        return UsbLinkMonitor.isTetherInterface(ni.name)
    }

    private fun handle(s: Socket) {
        s.use { sock ->
            sock.soTimeout = 30000
            if (!allowed(sock)) { respond(sock, 403, "text/plain", "Forbidden".toByteArray()); return }
            val input = BufferedInputStream(sock.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]; val path = parts[1].substringBefore('?'); val query = parts[1].substringAfter('?', "")
            var length = 0
            while (true) { val h = readLine(input) ?: break; if (h.isEmpty()) break
                if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0 }
            if (length > MAX_BODY) { respond(sock, 413, "text/plain", "Too large".toByteArray()); return }
            val body = if (length > 0) readExact(input, length) else ByteArray(0)
            route(sock, method, path, query, String(body, Charsets.UTF_8))
        }
    }

    private fun route(s: Socket, method: String, path: String, query: String, body: String) {
        when {
            path == "/api/ping" -> json(s, JSONObject().put("app", "DroidScan").put("version", 1))
            path == "/api/diagnostic" && method == "POST" -> {
                val ok = try { JSONObject(body).has("identity") } catch (e: Exception) { false }
                if (ok) { _diagnostics.tryEmit(body); lastPoll.set(System.currentTimeMillis()); json(s, JSONObject().put("ok", true)) }
                else respond(s, 400, "application/json", """{"ok":false}""".toByteArray())
            }
            path == "/api/agent/command" -> {
                lastPoll.set(System.currentTimeMillis())
                query.split('&').firstOrNull { it.startsWith("session=") }?.let { agentSession.value = URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                val c = queue.poll()
                json(s, if (c == null) JSONObject().put("cmd", "none") else JSONObject().put("requestId", c.requestId).put("cmd", c.cmd).put("args", c.args ?: JSONObject()))
            }
            path == "/api/agent/result" && method == "POST" -> {
                try { val j = JSONObject(body)
                    _results.tryEmit(AgentResult(j.optString("requestId"), j.optString("cmd"), j.optBoolean("ok", true),
                        if (j.isNull("message")) null else j.optString("message"), j.optJSONObject("data")))
                } catch (_: Exception) {}
                json(s, JSONObject().put("ok", true))
            }
            path == "/api/tests/state" -> json(s, JSONObject().put("test", webTest.value ?: JSONObject.NULL))
            path == "/api/tests/result" && method == "POST" -> {
                try { val j = JSONObject(body); _webResults.tryEmit(WebTestResult(j.optString("test"), j.optJSONObject("metrics") ?: JSONObject(), j.optString("suggested").takeIf { it.isNotEmpty() && it != "null" })) } catch (_: Exception) {}
                json(s, JSONObject().put("ok", true))
            }
            path == "/tests" || path == "/tests/" -> asset(s, "web/tests.html", "text/html; charset=utf-8")
            path == "/agent/DroidScan.cmd" -> asset(s, "agent/DroidScan.cmd", "application/octet-stream", "attachment; filename=\"DroidScan.cmd\"")
            path == "/" -> respond(s, 200, "text/html; charset=utf-8", """<!DOCTYPE html><html lang="es"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
                <title>DroidScan</title><body style="background:#0F172A;color:#E2E8F0;font-family:Segoe UI,sans-serif;padding:40px">
                <h1>DroidScan</h1><p>Descargue y ejecute el agente portátil (no se instala):</p>
                <p><a style="color:#60A5FA;font-size:20px" href="/agent/DroidScan.cmd">DroidScan.cmd</a></p></body></html>""".trimIndent().toByteArray())
            else -> respond(s, 404, "text/plain", "Not found".toByteArray())
        }
    }

    private fun asset(s: Socket, name: String, type: String, disposition: String? = null) =
        respond(s, 200, type, ctx.assets.open(name).use { it.readBytes() }, disposition)
    private fun json(s: Socket, o: JSONObject) = respond(s, 200, "application/json; charset=utf-8", o.toString().toByteArray())

    private fun respond(s: Socket, code: Int, type: String, body: ByteArray, disposition: String? = null) {
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 413 -> "Payload Too Large"; else -> "Error" }
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n")
            if (disposition != null) append("Content-Disposition: $disposition\r\n")
            append("\r\n")
        }
        try { val o = s.getOutputStream(); o.write(head.toByteArray()); o.write(body); o.flush() } catch (_: Exception) {}
    }

    private fun readLine(i: InputStream): String? {
        val b = ByteArrayOutputStream(); var c: Int
        while (true) { c = i.read(); if (c == -1) return if (b.size() == 0) null else b.toString("UTF-8")
            if (c == '\n'.code) break; if (c != '\r'.code) b.write(c); if (b.size() > 16384) return null }
        return b.toString("UTF-8")
    }
    private fun readExact(i: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n); var off = 0
        while (off < n) { val r = i.read(buf, off, n - off); if (r < 0) break; off += r }
        return if (off == n) buf else buf.copyOf(off)
    }
}
