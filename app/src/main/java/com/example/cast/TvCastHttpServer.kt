package com.example.cast

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Embedded LAN HTTP server used when casting to Google Cast / Chromecast / Google TV
 * via the Default Media Receiver (`CC1AD845`).
 *
 * Serves the latest rendered 1920x1080 JPEG frame of the École Horizon TV screen over local Wi-Fi
 * so the TV renders the live canteen welcome dashboard and check-in overlays instead of the idle
 * black Cast screen.
 */
class TvCastHttpServer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val currentFrame = AtomicReference(ByteArray(0))
    private val frameVersion = AtomicLong(0L)
    private val frameMonitor = Object()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var serverJob: Job? = null

    @Volatile
    var port: Int = DEFAULT_HTTP_PORT
        private set

    val isRunning: Boolean
        get() = serverJob?.isActive == true && serverSocket?.isClosed == false

    fun updateFrame(jpegBytes: ByteArray): Long {
        currentFrame.set(jpegBytes)
        val ver = frameVersion.incrementAndGet()
        synchronized(frameMonitor) {
            frameMonitor.notifyAll()
        }
        return ver
    }

    fun currentVersion(): Long = frameVersion.get()

    fun buildFrameUrl(hostIp: String, version: Long = frameVersion.get()): String {
        return "http://$hostIp:$port/horizon-tv-$version.jpg"
    }

    fun buildLiveStreamUrl(hostIp: String): String {
        return "http://$hostIp:$port/horizon-live-stream.mjpg"
    }

    fun ensureStarted(): Int {
        if (isRunning) return port
        synchronized(this) {
            if (isRunning) return port
            val ss = runCatching { ServerSocket(DEFAULT_HTTP_PORT) }
                .getOrElse { ServerSocket(0) }
            serverSocket = ss
            port = ss.localPort
            serverJob = scope.launch {
                try {
                    while (isActive && !ss.isClosed) {
                        val client = ss.accept()
                        launch { handleClient(client) }
                    }
                } catch (err: Throwable) {
                    if (isActive) {
                        Log.w("TvCastHttpServer", "HTTP server stopped: ${err.message}")
                    }
                }
            }
            return port
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.tcpNoDelay = true
                sock.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                val method = parts.getOrElse(0) { "GET" }.uppercase()
                val path = parts.getOrElse(1) { "/" }

                // Consume remaining HTTP request headers before responding
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) {
                    line = reader.readLine()
                }

                val out = sock.getOutputStream()

                if (method == "OPTIONS") {
                    val corsHeaders = buildString {
                        append("HTTP/1.1 204 No Content\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                        append("Access-Control-Allow-Headers: *\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(corsHeaders.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                if (path.startsWith("/status")) {
                    val body = "{\"status\":\"ok\",\"version\":${frameVersion.get()}}".toByteArray(Charsets.UTF_8)
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/json\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    if (method != "HEAD") {
                        out.write(body)
                    }
                    out.flush()
                    return
                }

                if (path.startsWith("/horizon-live-stream")) {
                    val streamHeaders = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: multipart/x-mixed-replace; boundary=$MJPEG_BOUNDARY\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n")
                        append("Pragma: no-cache\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(streamHeaders.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    if (method == "HEAD") return

                    var lastSentVersion = -1L
                    while (isRunning && !sock.isClosed) {
                        val bytes = currentFrame.get()
                        val ver = frameVersion.get()
                        if (bytes.isNotEmpty() && ver != lastSentVersion) {
                            lastSentVersion = ver
                            val partHeader = buildString {
                                append("--$MJPEG_BOUNDARY\r\n")
                                append("Content-Type: image/jpeg\r\n")
                                append("Content-Length: ${bytes.size}\r\n\r\n")
                            }.toByteArray(Charsets.US_ASCII)
                            out.write(partHeader)
                            out.write(bytes)
                            out.write("\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                        }
                        synchronized(frameMonitor) {
                            if (isRunning && frameVersion.get() == lastSentVersion) {
                                frameMonitor.wait(400L)
                            }
                        }
                    }
                    return
                }

                val bytes = currentFrame.get()
                if (bytes.isEmpty()) {
                    val emptyMsg = "Frame not ready".toByteArray(Charsets.UTF_8)
                    val headers = buildString {
                        append("HTTP/1.1 503 Service Unavailable\r\n")
                        append("Content-Type: text/plain\r\n")
                        append("Content-Length: ${emptyMsg.size}\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Retry-After: 1\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    if (method != "HEAD") out.write(emptyMsg)
                    out.flush()
                    return
                }

                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: image/jpeg\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                    append("Accept-Ranges: none\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n")
                    append("Pragma: no-cache\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                if (method != "HEAD") {
                    out.write(bytes)
                }
                out.flush()
            }
        }
    }

    fun stop() {
        synchronized(this) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            serverJob?.cancel()
            serverJob = null
        }
        synchronized(frameMonitor) {
            frameMonitor.notifyAll()
        }
    }

    companion object {
        const val DEFAULT_HTTP_PORT = 8943
        const val MJPEG_BOUNDARY = "horizonframe"
    }
}
