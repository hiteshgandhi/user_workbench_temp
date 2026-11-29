package com.hitesh.firetvremote

import android.os.Handler
import android.os.Looper
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Talks to a Fire TV over ADB-over-Wi-Fi (port 5555) using the dadb library.
 * All network work happens on one background thread so key presses stay in order.
 */
class FireTvConnection(private val keyDir: File) {

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicInteger(0)

    @Volatile private var dadb: Dadb? = null
    @Volatile var host: String? = null
        private set

    val isConnected: Boolean get() = dadb != null

    private fun keyPair(): AdbKeyPair {
        val priv = File(keyDir, "adbkey")
        val pub = File(keyDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            keyDir.mkdirs()
            AdbKeyPair.generate(priv, pub)
        }
        return AdbKeyPair.read(priv, pub)
    }

    private fun open(h: String): Dadb {
        val d = Dadb.create(h, PORT, keyPair())
        // Forces the handshake (and the "Allow USB debugging?" prompt on first use).
        d.shell("echo ok")
        return d
    }

    /** Connects and reports the TV's model name, or the error. */
    fun connect(h: String, done: (Result<String>) -> Unit) {
        worker.execute {
            val result = runCatching {
                closeQuietly()
                val d = open(h)
                dadb = d
                host = h
                val model = d.shell("getprop ro.product.model").output.trim()
                model.ifEmpty { "Fire TV" }
            }
            if (result.isFailure) dadb = null
            main.post { done(result) }
        }
    }

    /**
     * Runs a shell command on the TV. Drops the command if too many are already queued,
     * so holding a button never builds a long backlog.
     */
    fun shell(cmd: String, maxQueue: Int = 4, onError: (Throwable) -> Unit = {}) {
        if (pending.get() >= maxQueue) return
        pending.incrementAndGet()
        worker.execute {
            try {
                val d = dadb ?: host?.let { open(it).also { nd -> dadb = nd } }
                    ?: throw IllegalStateException("Not connected")
                try {
                    d.shell(cmd)
                } catch (e: Exception) {
                    // Connection dropped (TV slept, Wi-Fi blip): reconnect once and retry.
                    closeQuietly()
                    val h = host ?: throw e
                    val nd = open(h)
                    dadb = nd
                    nd.shell(cmd)
                }
            } catch (t: Throwable) {
                closeQuietly()
                main.post { onError(t) }
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    fun key(code: Int, maxQueue: Int = 4, onError: (Throwable) -> Unit = {}) =
        shell("input keyevent $code", maxQueue, onError)

    fun typeText(text: String, onError: (Throwable) -> Unit = {}) {
        if (text.isEmpty()) return
        // `input text` treats %s as a space; wrap in single quotes for the shell.
        val escaped = text.replace("%", "\\%").replace(" ", "%s").replace("'", "'\\''")
        shell("input text '$escaped'", maxQueue = 10, onError = onError)
    }

    private fun closeQuietly() {
        try { dadb?.close() } catch (_: Exception) {}
        dadb = null
    }

    fun shutdown() {
        worker.execute { closeQuietly() }
        worker.shutdown()
    }

    companion object {
        const val PORT = 5555
    }
}
