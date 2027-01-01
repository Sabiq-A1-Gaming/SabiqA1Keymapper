package gg.klyro.mapper.adb

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.LocalServices
import io.github.muntashirakon.adb.android.AdbMdns
import io.github.muntashirakon.adb.android.AndroidUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** State of the built-in Wireless Debugging ADB connection (no Shizuku required). */
enum class AdbStatus { Disconnected, Connecting, Connected, PairingRequired }

/**
 * Singleton ADB repository for built-in Wireless Debugging (Android 11+ or TCP port 5555).
 */
class AdbRepository private constructor(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager by lazy { AdbConnectionManager.get(context) }
    private val shellLock = Mutex()
    private var shell: AdbStream? = null

    private val _status = MutableStateFlow(AdbStatus.Disconnected)
    val status: StateFlow<AdbStatus> = _status.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _shellOutput = MutableStateFlow("")
    val shellOutput: StateFlow<String> = _shellOutput.asStateFlow()

    /** Syncs [_status] with the actual underlying libadb socket state (fixes stale green checkmark!). */
    fun refreshStatus() {
        if (_status.value == AdbStatus.Connected && !isReallyConnected()) {
            _status.value = AdbStatus.Disconnected
            _lastError.value = "Wireless Debugging connection dropped. Tap Pair or Start to reconnect."
        }
    }

    private fun isReallyConnected(): Boolean =
        runCatching { manager.isConnected }.getOrDefault(false)

    /** Guarantees an active libadb TLS connection before opening a shell stream. */
    fun ensureConnected(timeoutMs: Long = 6_000L): Boolean {
        if (isReallyConnected()) {
            if (_status.value != AdbStatus.Connected) _status.value = AdbStatus.Connected
            return true
        }
        _status.value = AdbStatus.Connecting
        val isPreAndroid11 = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
        val ok = try {
            var connected = false
            if (!isPreAndroid11) {
                connected = try {
                    manager.autoConnect(context, timeoutMs)
                } catch (e: AdbPairingRequiredException) {
                    _lastError.value = "Pairing required. Tap Pair to enter your 6-digit code."
                    _status.value = AdbStatus.PairingRequired
                    return false
                } catch (t: Throwable) {
                    Log.w(TAG, "ensureConnected autoConnect", t)
                    _lastError.value = "${t.javaClass.simpleName}: ${t.message}"
                    false
                }
            }
            if (!connected) connected = runCatching { manager.connect("127.0.0.1", 5555) }.getOrDefault(false)
            if (!connected) connected = runCatching { manager.connect(5555) }.getOrDefault(false)
            connected
        } catch (t: Throwable) {
            Log.w(TAG, "ensureConnected", t)
            _lastError.value = "${t.javaClass.simpleName}: ${t.message}"
            false
        }
        if (ok && isReallyConnected()) {
            _lastError.value = null
            _status.value = AdbStatus.Connected
            return true
        }
        _status.value = AdbStatus.Disconnected
        if (_lastError.value.isNullOrBlank()) {
            _lastError.value = if (isPreAndroid11) {
                "Android ${Build.VERSION.RELEASE} has no built-in Wireless Debugging (Android 11+ only). Run 'adb tcpip 5555' once per reboot from a PC or a 2nd Android phone (Bugjaeger / webadb.com), or use the Shizuku tab."
            } else {
                "Could not connect. Keep Wireless Debugging ON and tap Pair again."
            }
        }
        return false
    }

    /** Automatically connects to already-paired Wireless Debugging (Android 11+) or port 5555. */
    fun autoConnect() {
        if (_status.value == AdbStatus.Connecting) return
        if (_status.value == AdbStatus.Connected && isReallyConnected()) return
        scope.launch {
            ensureConnected(6_000L)
        }
    }

    /** Connects directly to a specific port (tries host IP first, then 127.0.0.1). */
    fun connect(port: Int, host: String? = null) = scope.launch {
        _status.value = AdbStatus.Connecting
        _lastError.value = null
        val candidates = buildList {
            if (!host.isNullOrBlank()) add(host.trim())
            runCatching { AndroidUtils.getHostIpAddress(context) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it) }
            add("127.0.0.1")
        }.distinct()
        var ok = false
        for (ip in candidates) {
            ok = runCatching { manager.connect(ip, port) }
                .onFailure {
                    Log.w(TAG, "connect $ip:$port", it)
                    _lastError.value = "${it.javaClass.simpleName}: ${it.message}"
                }
                .getOrDefault(false)
            if (ok) break
        }
        if (ok) {
            _lastError.value = null
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && port == 5555) {
            _lastError.value = "Port 5555 not open yet. Turn ON USB Debugging, run 'adb tcpip 5555' from PC once per reboot, then tap Connect (Port 5555) again — or switch to the Shizuku tab."
        }
        _status.value = if (ok) AdbStatus.Connected else AdbStatus.Disconnected
    }

    fun disconnect() = scope.launch {
        runCatching { shell?.close() }
        shell = null
        runCatching { manager.disconnect() }.onFailure { Log.w(TAG, "disconnect", it) }
        _status.value = AdbStatus.Disconnected
    }

    /** Discovers the Wireless Debugging pairing port via mDNS (up to 60 seconds). */
    suspend fun findPairingPort(): Int? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(60_000) {
            suspendCancellableCoroutine { cont ->
                val mdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, port ->
                    if (cont.isActive) cont.resume(port)
                }
                mdns.start()
                cont.invokeOnCancellation { mdns.stop() }
            }
        }
    }

    /** Pairs using the 6-digit Wireless Debugging code (tries host IP first, then 127.0.0.1). */
    suspend fun pair(port: Int, code: String, host: String? = null): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            _lastError.value = "Wireless pairing requires Android 11+. On Android ${Build.VERSION.RELEASE}, run 'adb tcpip 5555' from PC once per reboot (then tap Connect Port 5555) or use the Shizuku tab."
            return@withContext false
        }
        _lastError.value = null
        val candidates = buildList {
            if (!host.isNullOrBlank()) add(host.trim())
            runCatching { AndroidUtils.getHostIpAddress(context) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it) }
            add("127.0.0.1")
        }.distinct()
        for (ip in candidates) {
            val ok = runCatching { manager.pair(ip, port, code.trim()) }
                .onFailure {
                    Log.w(TAG, "pair $ip:$port", it)
                    _lastError.value = "${it.javaClass.simpleName}: ${it.message}"
                }
                .getOrDefault(false)
            if (ok) {
                _lastError.value = null
                return@withContext true
            }
        }
        false
    }

    /**
     * Opens a dedicated long-lived ADB shell stream (kept open while the server runs so Android
     * never SIGHUP-kills `app_process`, and streams live stdout+stderr straight back to the app!).
     */
    fun openShellStream(command: String): AdbStream? {
        if (!ensureConnected(6_000L)) return null
        return try {
            manager.openStream("shell:$command")
        } catch (t: Throwable) {
            Log.w(TAG, "openShellStream failed: $command", t)
            _lastError.value = "${t.javaClass.simpleName}: ${t.message}"
            _status.value = AdbStatus.Disconnected
            runCatching { manager.disconnect() }
            if (!ensureConnected(6_000L)) return null
            runCatching { manager.openStream("shell:$command") }
                .onFailure { _lastError.value = "${it.javaClass.simpleName}: ${it.message}" }
                .getOrNull()
        }
    }

    /** Runs a one-shot shell command via a dedicated ADB stream, auto-reconnecting if the socket went stale. */
    fun executeSync(command: String, timeoutMs: Long = 5_000L): String {
        repeat(2) { attempt ->
            if (!ensureConnected(6_000L)) {
                return "ERROR: ${_lastError.value ?: "Wireless Debugging is disconnected"}"
            }
            try {
                val stream = manager.openStream("shell:$command")
                val sb = StringBuilder()
                val readerThread = Thread {
                    runCatching {
                        stream.openInputStream().bufferedReader().use { br ->
                            val buf = CharArray(1024)
                            while (true) {
                                val n = br.read(buf)
                                if (n < 0) break
                                synchronized(sb) {
                                    if (sb.length < 8000) sb.append(buf, 0, n)
                                }
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                readerThread.join(timeoutMs)
                runCatching { stream.close() }
                return synchronized(sb) { sb.toString().trim() }
            } catch (t: Throwable) {
                Log.w(TAG, "executeSync attempt $attempt failed: $command", t)
                _lastError.value = "${t.javaClass.simpleName}: ${t.message}"
                shell = null
                _status.value = AdbStatus.Disconnected
                if (attempt == 1) return "ERROR: ${t.javaClass.simpleName}: ${t.message}"
                // Force clean disconnect before retry
                runCatching { manager.disconnect() }
            }
        }
        return "ERROR: ${_lastError.value ?: "Failed to run ADB command"}"
    }

    /** Runs a shell command over ADB (shell privileges, no root). */
    fun execute(command: String) = scope.launch {
        shellLock.withLock {
            try {
                val stream = shell?.takeUnless { it.isClosed } ?: manager.openStream(LocalServices.SHELL).also {
                    shell = it
                    readShell(it)
                }
                if (command == "clear") _shellOutput.value = ""
                stream.openOutputStream().apply {
                    write("$command\n".toByteArray())
                    flush()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "execute", t)
                _lastError.value = t.message ?: t.javaClass.simpleName
                shell = null
            }
        }
    }

    private fun readShell(stream: AdbStream) = scope.launch {
        runCatching {
            stream.openInputStream().bufferedReader().useLines { lines ->
                lines.forEach { line -> _shellOutput.value = (_shellOutput.value + line + "\n").takeLast(MAX_OUTPUT) }
            }
        }
    }

    companion object {
        private const val TAG = "AdbRepository"
        private const val MAX_OUTPUT = 32_000

        @Volatile
        private var instance: AdbRepository? = null

        fun get(context: Context): AdbRepository =
            instance ?: synchronized(this) {
                instance ?: AdbRepository(context.applicationContext).also { instance = it }
            }
    }
}
