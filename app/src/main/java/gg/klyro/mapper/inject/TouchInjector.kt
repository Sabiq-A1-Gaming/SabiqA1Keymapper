package gg.klyro.mapper.inject

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import gg.klyro.mapper.BuildConfig
import gg.klyro.mapper.adb.AdbRepository
import gg.klyro.mapper.adb.AdbStatus
import gg.klyro.mapper.data.ActivationMethod
import gg.klyro.mapper.data.Settings
import gg.klyro.mapper.server.IInjectService
import gg.klyro.mapper.server.IInputCallback
import gg.klyro.mapper.server.InjectServer
import gg.klyro.mapper.server.InjectUserService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Backend currently powering touch injection and raw input reading. */
enum class Backend { None, Shizuku, Adb }

data class InjectStatus(
    val backend: Backend = Backend.None,
    val starting: Boolean = false,
    val error: String? = null,
) {
    val ready get() = backend != Backend.None
}

/** Raw Linux evdev keyboard/mouse event forwarded from the shell service. */
data class RawInput(val type: Int, val code: Int, val value: Int)

/**
 * Dual-mode touch & input engine:
 *  - **Shizuku**: Official `Shizuku.bindUserService()` Binder IPC (works reliably on Android 11–16!).
 *  - **Wireless Debugging (App-Only, NO Shizuku required)**: Built-in `libadb` launching `InjectServer`.
 */
class TouchInjector private constructor(private val context: Context) {

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "touch-injector").apply { priority = Thread.MAX_PRIORITY } }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(RawInput) -> Unit>()

    /** Coalesces rapid OP_MOVE events so 1000Hz mouse aim NEVER delays or starves OP_DOWN / OP_UP key presses! */
    private val pendingMoves = java.util.concurrent.ConcurrentHashMap<Int, Pair<Float, Float>>()
    private val moveFlushQueued = java.util.concurrent.atomic.AtomicBoolean(false)

    // Mode 1: Shizuku UserService (Binder IPC)
    @Volatile private var userService: IInjectService? = null
    @Volatile private var bindingShizuku = false

    // Mode 2: Wireless Debugging socket server (UNIX abstract OR 127.0.0.1 TCP loopback fallback)
    private var adbServerStream: io.github.muntashirakon.adb.AdbStream? = null
    private val adbLogBuf = StringBuilder()
    private var unixSocket: LocalSocket? = null
    private var tcpSocket: java.net.Socket? = null
    private var out: DataOutputStream? = null
    @Volatile private var tcpToken: String = ""

    @Volatile private var touchPassOn = false

    private val _status = MutableStateFlow(InjectStatus())
    val status: StateFlow<InjectStatus> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow("")
    val diagnostics: StateFlow<String> = _diagnostics.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val _gameFps = MutableStateFlow(-1)
    val gameFps: StateFlow<Int> = _gameFps.asStateFlow()

    /** True while an Android textbox / soft keyboard is open (auto-pauses keymapping so typing + Enter work!). */
    private val _imeShown = MutableStateFlow(false)
    val imeShown: StateFlow<Boolean> = _imeShown.asStateFlow()

    /** Live diagnostic counters (atomic ints + throttled StateFlow push so 1000Hz input never hammers Compose!). */
    private val rxCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val txCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val lastRxPushAt = java.util.concurrent.atomic.AtomicLong(0L)
    private val lastTxPushAt = java.util.concurrent.atomic.AtomicLong(0L)
    private val _rawRxCount = MutableStateFlow(0)
    val rawRxCount: StateFlow<Int> = _rawRxCount.asStateFlow()

    private val _injectTxCount = MutableStateFlow(0)
    val injectTxCount: StateFlow<Int> = _injectTxCount.asStateFlow()

    private fun bumpRx() {
        val v = rxCounter.incrementAndGet()
        val now = android.os.SystemClock.uptimeMillis()
        val prev = lastRxPushAt.get()
        if (v == 1 || (now - prev >= 250L && lastRxPushAt.compareAndSet(prev, now))) {
            _rawRxCount.value = v
        }
    }

    private fun bumpTx() {
        val v = txCounter.incrementAndGet()
        val now = android.os.SystemClock.uptimeMillis()
        val prev = lastTxPushAt.get()
        if (v == 1 || (now - prev >= 250L && lastTxPushAt.compareAndSet(prev, now))) {
            _injectTxCount.value = v
        }
    }

    fun addInputListener(l: (RawInput) -> Unit) { listeners.add(l) }
    fun removeInputListener(l: (RawInput) -> Unit) { listeners.remove(l) }

    private val shizukuCallback = object : IInputCallback.Stub() {
        override fun onInput(source: Int, type: Int, code: Int, value: Int) {
            bumpRx()
            val ev = RawInput(type, code, value)
            listeners.forEach { runCatching { it(ev) } }
        }

        override fun onForeground(pkg: String?) {
            if (!pkg.isNullOrEmpty()) _foregroundPackage.value = pkg
        }

        override fun onFps(fps: Int) {
            _gameFps.value = fps
        }
    }

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, InjectUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("sabiq_inject")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingShizuku = false
            if (binder == null || !binder.pingBinder()) {
                _status.value = InjectStatus(error = "Shizuku service binder is invalid. Restart Shizuku and try again.")
                _diagnostics.value = "onServiceConnected: null or dead binder"
                return
            }
            val svc = IInjectService.Stub.asInterface(binder)
            io.execute {
                val initRes = runCatching {
                    val res = svc.init(context.applicationInfo.nativeLibraryDir)
                    if (res == "OK") {
                        svc.registerCallback(shizukuCallback)
                        svc.setIgnoredDevices(gg.klyro.mapper.mapping.Hotkeys.ignoredDevices.joinToString("\n"))
                        if (touchPassOn) {
                            val dm = context.resources.displayMetrics
                            svc.setTouchPass(true, maxOf(dm.widthPixels, dm.heightPixels).toFloat(), minOf(dm.widthPixels, dm.heightPixels).toFloat())
                        }
                    }
                    res
                }.getOrElse { "ERROR: ${it.javaClass.simpleName}: ${it.message}" }

                if (initRes == "OK") {
                    userService = svc
                    _status.value = InjectStatus(backend = Backend.Shizuku)
                    _diagnostics.value = runCatching { svc.diagnostics }.getOrDefault("Shizuku UserService active")
                    Log.i(TAG, "Shizuku UserService connected and initialized!")
                } else {
                    userService = null
                    _status.value = InjectStatus(error = initRes)
                    _diagnostics.value = "Init failed: $initRes"
                    Log.e(TAG, "Shizuku UserService init failed: $initRes")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingShizuku = false
            userService = null
            if (_status.value.backend == Backend.Shizuku) {
                _status.value = InjectStatus(error = "Shizuku service disconnected. Tap Start to reconnect.")
            }
            Log.w(TAG, "Shizuku UserService disconnected")
        }
    }

    /** Starts the injection engine using the selected activation method. */
    fun start() = io.execute {
        if (userService != null || out != null) return@execute
        val method = Settings(context).activationMethod
        Log.i(TAG, "start: method=$method")
        _status.value = InjectStatus(starting = true)
        _diagnostics.value = "Starting via $method…"
        when (method) {
            ActivationMethod.Shizuku -> startShizukuService()
            ActivationMethod.WirelessDebugging -> startAdbServer()
        }
    }

    /** Stops and restarts the service (used when switching method or retrying). */
    fun restart() {
        stop()
        start()
    }

    private fun startShizukuService() {
        val state = ShizukuGate.state(context)
        if (state != ShizukuState.Ready) {
            val msg = when (state) {
                ShizukuState.NotInstalled -> "Shizuku is not installed (or switch to Wireless Debugging tab)."
                ShizukuState.NotRunning -> "Shizuku is not running. Open Shizuku and tap Start first."
                ShizukuState.NoPermission -> "Shizuku permission not granted. Tap Allow first."
                ShizukuState.Ready -> ""
            }
            _status.value = InjectStatus(error = msg)
            _diagnostics.value = "Shizuku state: $state"
            return
        }
        if (bindingShizuku) return
        bindingShizuku = true
        mainHandler.post {
            runCatching {
                // Bind official Shizuku UserService (works on Android 11–16!)
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
            }.onFailure { t ->
                bindingShizuku = false
                val msg = "Shizuku bind failed: ${t.javaClass.simpleName}: ${t.message}"
                Log.e(TAG, msg, t)
                _status.value = InjectStatus(error = msg)
                _diagnostics.value = msg
            }
        }
        // Timeout watchdog so UI never gets stuck on "Starting…" forever
        mainHandler.postDelayed({
            if (bindingShizuku && userService == null) {
                bindingShizuku = false
                _status.value = InjectStatus(
                    error = "Shizuku didn't respond. On Xiaomi/Oppo/Realme/Vivo, disable permission monitoring & battery optimization, or try the Wireless Debugging tab.",
                )
                _diagnostics.value = "Shizuku UserService bind timed out after 8s"
            }
        }, 8_000)
    }

    private fun installStamp(): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun killPattern(): String = InjectServer::class.java.name.replace(".InjectServer", ".[I]njectServer")

    private fun newToken(): String = java.util.UUID.randomUUID().toString().replace("-", "")

    private fun startAdbServer() {
        val adb = AdbRepository.get(context)
        if (!adb.ensureConnected(6_000L)) {
            val reason = adb.lastError.value ?: "Wireless Debugging is disconnected. Complete Step 1 (Pair) first."
            _status.value = InjectStatus(error = reason)
            _diagnostics.value = "ADB status: ${adb.status.value}\nLast ADB error: $reason"
            return
        }
        // Check if an existing compatible server is already running
        if (connectSocket()) return

        val ai = context.applicationInfo
        val token = newToken()
        tcpToken = token
        synchronized(adbLogBuf) { adbLogBuf.setLength(0) }

        // 1) Kill any old InjectServer in its OWN separate command so `pkill -f` can NEVER self-kill the launch command!
        adb.executeSync("pkill -f '${killPattern()}' 2>/dev/null; true", timeoutMs = 2_500L)
        runCatching { adbServerStream?.close() }
        adbServerStream = null
        Thread.sleep(200)

        // 2) Launch InjectServer directly in a dedicated live ADB stream (zero nohup/setsid quirks, live stdout+stderr!)
        val cmd = "CLASSPATH='${ai.sourceDir}' LD_LIBRARY_PATH='${ai.nativeLibraryDir}' " +
            "app_process / ${InjectServer::class.java.name} ${ai.uid} '${ai.nativeLibraryDir}' ${installStamp()} '$token' 2>&1"
        Log.i(TAG, "Launching InjectServer via live ADB stream")
        _diagnostics.value = "Launching InjectServer via Wireless Debugging…"

        val stream = adb.openShellStream(cmd)
        if (stream == null) {
            val reason = adb.lastError.value ?: "Could not open ADB shell stream."
            _status.value = InjectStatus(error = reason)
            _diagnostics.value = "openShellStream failed: $reason"
            return
        }
        adbServerStream = stream

        // Live log reader daemon thread (keeps stdout/stderr drained so app_process never blocks!)
        val streamExited = java.util.concurrent.atomic.AtomicBoolean(false)
        thread(name = "adb-server-log", isDaemon = true) {
            runCatching {
                stream.openInputStream().bufferedReader().use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        synchronized(adbLogBuf) {
                            if (adbLogBuf.length > 4000) adbLogBuf.delete(0, 2000)
                            adbLogBuf.append(line).append('\n')
                        }
                        Log.i(TAG, "[server] $line")
                    }
                }
            }
            streamExited.set(true)
        }

        // Poll up to 8s for UNIX or TCP loopback socket (stops early if server exits!)
        repeat(32) {
            Thread.sleep(250)
            if (connectSocket(token)) {
                val live = synchronized(adbLogBuf) { adbLogBuf.toString() }
                if (live.isNotBlank()) {
                    _diagnostics.value = "${_diagnostics.value}\n--- Server Log ---\n$live"
                }
                return
            }
            if (streamExited.get() && it >= 2) {
                val live = synchronized(adbLogBuf) { adbLogBuf.toString().trim() }
                _status.value = InjectStatus(
                    error = if (live.isNotBlank()) "Server exited: ${live.take(200)}"
                    else "Server exited immediately with no output. Open Diagnostics & Log.",
                )
                _diagnostics.value = "Mode: Wireless Debugging ADB (Exited)\n--- Live Server Log ---\n$live"
                return
            }
        }

        val live = synchronized(adbLogBuf) { adbLogBuf.toString().trim() }
        _status.value = InjectStatus(
            error = if (live.isNotBlank()) "Server didn't answer: ${live.take(200)}"
            else "Service didn't respond via Wireless Debugging. Open Diagnostics & Log below.",
        )
        _diagnostics.value = "Mode: Wireless Debugging ADB (Timeout)\n--- Live Server Log ---\n$live"
    }

    fun refreshDiagnostics() = io.execute {
        val svc = userService
        if (svc != null) {
            _diagnostics.value = runCatching { svc.diagnostics }.getOrElse { "Error reading diagnostics: ${it.message}" }
        } else {
            val live = synchronized(adbLogBuf) { adbLogBuf.toString().trim() }
            if (live.isNotBlank()) {
                _diagnostics.value = "Mode: Wireless Debugging ADB\nRX=${_rawRxCount.value} TX=${_injectTxCount.value}\n--- Live Server Log ---\n$live"
            }
        }
    }

    fun down(id: Int, x: Float, y: Float) {
        pendingMoves.remove(id)
        bumpTx()
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.down(id, x, y) } }
        } else {
            send(InjectServer.OP_DOWN) { writeInt(id); writeFloat(x); writeFloat(y) }
        }
    }

    fun move(id: Int, x: Float, y: Float) {
        pendingMoves[id] = x to y
        if (moveFlushQueued.compareAndSet(false, true)) {
            io.execute {
                moveFlushQueued.set(false)
                val keys = pendingMoves.keys.toList()
                val svc = userService
                for (pid in keys) {
                    val pos = pendingMoves.remove(pid) ?: continue
                    if (svc != null) {
                        runCatching { svc.move(pid, pos.first, pos.second) }
                    } else {
                        sendImmediate(InjectServer.OP_MOVE) { writeInt(pid); writeFloat(pos.first); writeFloat(pos.second) }
                    }
                }
            }
        }
    }

    /**
     * Velocity-smoothed atomic dual-pointer handoff for Minecraft-smooth 360° camera look:
     * - Lifts [oldId], starts [newId] at ([downX], [downY]), then sends a smooth 3-step micro-ramp
     *   to ([moveX], [moveY]) in ONE single flushed packet so Blockman GO's touch-slop deadzone and
     *   velocity estimator NEVER pause or bump during high-speed turns!
     */
    fun aimHandoff(oldId: Int, newId: Int, downX: Float, downY: Float, moveX: Float, moveY: Float) {
        pendingMoves.remove(oldId)
        pendingMoves.remove(newId)
        val m1x = downX + (moveX - downX) * 0.33f
        val m1y = downY + (moveY - downY) * 0.33f
        val m2x = downX + (moveX - downX) * 0.67f
        val m2y = downY + (moveY - downY) * 0.67f
        val svc = userService
        if (svc != null) {
            io.execute {
                runCatching {
                    svc.up(oldId)
                    svc.down(newId, downX, downY)
                    svc.move(newId, m1x, m1y)
                    svc.move(newId, m2x, m2y)
                    svc.move(newId, moveX, moveY)
                }
            }
        } else {
            io.execute {
                val o = out ?: return@execute
                try {
                    o.writeByte(InjectServer.OP_UP.toInt())
                    o.writeInt(oldId)
                    o.writeByte(InjectServer.OP_DOWN.toInt())
                    o.writeInt(newId); o.writeFloat(downX); o.writeFloat(downY)
                    o.writeByte(InjectServer.OP_MOVE.toInt())
                    o.writeInt(newId); o.writeFloat(m1x); o.writeFloat(m1y)
                    o.writeByte(InjectServer.OP_MOVE.toInt())
                    o.writeInt(newId); o.writeFloat(m2x); o.writeFloat(m2y)
                    o.writeByte(InjectServer.OP_MOVE.toInt())
                    o.writeInt(newId); o.writeFloat(moveX); o.writeFloat(moveY)
                    o.flush()
                } catch (e: Exception) {
                    Log.w(TAG, "Socket connection dropped during aimHandoff", e)
                    disconnectSocket()
                    _status.value = InjectStatus(error = "Connection to service dropped. Tap Start to reconnect.")
                }
            }
        }
    }

    fun aimWrap(id: Int, downX: Float, downY: Float, moveX: Float, moveY: Float) =
        aimHandoff(id, id, downX, downY, moveX, moveY)

    fun up(id: Int) {
        pendingMoves.remove(id)
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.up(id) } }
        } else {
            send(InjectServer.OP_UP) { writeInt(id) }
        }
    }

    fun releaseAll() {
        pendingMoves.clear()
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.releaseAll() } }
        } else {
            send(InjectServer.OP_RELEASE_ALL) {}
        }
    }

    fun cursor(x: Float, y: Float) {
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.moveCursor(x, y) } }
        } else {
            send(InjectServer.OP_CURSOR) { writeFloat(x); writeFloat(y) }
        }
    }

    fun grabMouse(on: Boolean) {
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.grabMouse(on) } }
        } else {
            send(InjectServer.OP_GRAB_MOUSE) { writeByte(if (on) 1 else 0) }
        }
    }

    /** Pause all periodic dumpsys polling during active gameplay (kills the ~1.5s cursor freeze!). */
    @Volatile private var lastActivePlay = false
    fun setActivePlay(active: Boolean) {
        if (lastActivePlay == active) return
        lastActivePlay = active
        if (userService == null) {
            send(InjectServer.OP_SET_PLAYING_POLL) { writeByte(if (active) 1 else 0) }
        }
    }

    /** Trigger a single instant foreground-app check (called on window focus loss). */
    fun checkForegroundNow() {
        if (userService == null) send(InjectServer.OP_CHECK_FG) {}
    }

    /** Trigger a single instant IME/textbox check (called briefly after unlocking click). */
    fun checkImeNow() {
        if (userService == null) send(InjectServer.OP_CHECK_IME) {}
    }

    fun sendIgnoredDevices() {
        val names = gg.klyro.mapper.mapping.Hotkeys.ignoredDevices.joinToString("\n")
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.setIgnoredDevices(names) } }
        } else {
            send(InjectServer.OP_IGNORE_DEVICES) { writeUTF(names) }
        }
    }

    fun touchPassthrough(on: Boolean) {
        touchPassOn = on
        sendTouchPass()
    }

    private fun sendTouchPass() {
        val dm = context.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val h = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val on = touchPassOn
        val svc = userService
        if (svc != null) {
            io.execute { runCatching { svc.setTouchPass(on, w, h) } }
        } else {
            send(InjectServer.OP_TOUCH_PASS) { writeByte(if (on) 1 else 0); writeFloat(w); writeFloat(h) }
        }
    }

    /** Stops all background services, disconnects ADB/Shizuku, and prepares the app to quit cleanly. */
    fun shutdownAll(context: Context) {
        runCatching { context.stopService(gg.klyro.mapper.overlay.OverlayService.intent(context, null)) }
        stop()
        AdbRepository.get(context).disconnect()
    }

    fun stop() = io.execute {
        bindingShizuku = false
        val svc = userService
        userService = null
        if (svc != null) {
            runCatching { svc.releaseAll() }
            mainHandler.post {
                runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
            }
        }
        runCatching { out?.apply { writeByte(InjectServer.OP_QUIT.toInt()); flush() } }
        disconnectSocket()
        runCatching { adbServerStream?.close() }
        adbServerStream = null
        _status.value = InjectStatus()
    }

    private fun sendImmediate(op: Byte, body: DataOutputStream.() -> Unit) {
        val o = out ?: return
        try {
            o.writeByte(op.toInt())
            o.body()
            o.flush()
        } catch (e: Exception) {
            Log.w(TAG, "Socket connection dropped", e)
            disconnectSocket()
            _status.value = InjectStatus(error = "Connection to service dropped. Tap Start to reconnect.")
        }
    }

    private fun send(op: Byte, body: DataOutputStream.() -> Unit) = io.execute {
        sendImmediate(op, body)
    }

    private fun connectSocket(token: String = tcpToken): Boolean {
        if (out != null) return true
        // 1) Try abstract UNIX socket first (fastest, UID-checked)
        runCatching {
            val s = LocalSocket().apply { connect(LocalSocketAddress(InjectServer.SOCKET_NAME)) }
            val o = DataOutputStream(s.outputStream.buffered())
            o.writeByte(InjectServer.OP_PING.toInt())
            o.flush()
            s.soTimeout = 2000
            val input = DataInputStream(s.inputStream.buffered())
            if (input.readByte() != InjectServer.MSG_PONG) error("invalid response")
            val serverStamp = input.readLong()
            if (serverStamp != installStamp()) {
                o.writeByte(InjectServer.OP_QUIT.toInt())
                o.flush()
                s.close()
                return@runCatching false
            }
            s.soTimeout = 0
            unixSocket = s
            out = o
            startReader(input, tag = s)
            _status.value = InjectStatus(backend = Backend.Adb)
            _diagnostics.value = "Mode: Wireless Debugging ADB (UNIX socket)\nConnected cleanly!"
            if (touchPassOn) sendTouchPass()
            sendIgnoredDevices()
            return true
        }
        // 2) Fallback: authenticated 127.0.0.1 TCP loopback (bypasses Android 13+ SELinux abstract socket blocks!)
        if (token.isNotBlank()) {
            runCatching {
                val ts = java.net.Socket()
                ts.tcpNoDelay = true // CRITICAL: eliminate 40-200ms Nagle lag for instant multi-key gaming!
                ts.connect(java.net.InetSocketAddress("127.0.0.1", InjectServer.TCP_PORT), 1200)
                ts.soTimeout = 2000
                val o = DataOutputStream(ts.outputStream.buffered())
                o.writeUTF(token)
                o.writeByte(InjectServer.OP_PING.toInt())
                o.flush()
                val input = DataInputStream(ts.inputStream.buffered())
                if (input.readByte() != InjectServer.MSG_PONG) error("invalid response")
                val serverStamp = input.readLong()
                if (serverStamp != installStamp()) {
                    o.writeByte(InjectServer.OP_QUIT.toInt())
                    o.flush()
                    ts.close()
                    return@runCatching false
                }
                ts.soTimeout = 0
                tcpSocket = ts
                out = o
                startReader(input, tag = ts)
                _status.value = InjectStatus(backend = Backend.Adb)
                _diagnostics.value = "Mode: Wireless Debugging ADB (TCP loopback 127.0.0.1:${InjectServer.TCP_PORT})\nConnected cleanly!"
                if (touchPassOn) sendTouchPass()
                sendIgnoredDevices()
                return true
            }
        }
        return false
    }

    private fun startReader(input: DataInputStream, tag: Any) = thread(name = "server-input", isDaemon = true) {
        try {
            while (true) {
                when (input.readByte()) {
                    InjectServer.MSG_INPUT -> {
                        input.readByte()
                        bumpRx()
                        val ev = RawInput(input.readShort().toInt() and 0xFFFF, input.readShort().toInt() and 0xFFFF, input.readInt())
                        listeners.forEach { runCatching { it(ev) } }
                    }
                    InjectServer.MSG_FOREGROUND -> {
                        val pkg = input.readUTF()
                        _foregroundPackage.value = pkg
                    }
                    InjectServer.MSG_FPS -> _gameFps.value = input.readInt()
                    InjectServer.MSG_IME -> _imeShown.value = input.readByte().toInt() != 0
                    InjectServer.MSG_PONG -> Unit
                }
            }
        } catch (_: Exception) {
            io.execute {
                if (unixSocket === tag || tcpSocket === tag) {
                    disconnectSocket()
                    _status.value = InjectStatus(error = "Service stopped. Tap Start to restart.")
                }
            }
        }
    }

    private fun disconnectSocket() {
        runCatching { unixSocket?.close() }
        runCatching { tcpSocket?.close() }
        unixSocket = null
        tcpSocket = null
        out = null
    }

    companion object {
        private const val TAG = "TouchInjector"
        private const val LOG_PATH = "/data/local/tmp/sabiqa1-server.log"

        @Volatile
        private var instance: TouchInjector? = null

        fun get(context: Context): TouchInjector =
            instance ?: synchronized(this) {
                instance ?: TouchInjector(context.applicationContext).also { instance = it }
            }
    }
}
