package gg.klyro.mapper.server

import android.hardware.input.InputManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.view.InputEvent
import gg.klyro.mapper.inject.PointerState
import java.io.DataInputStream
import java.io.DataOutputStream
import java.lang.reflect.Method
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Servidor do Klyro. Roda num processo com permissão de shell, iniciado pelo app via
 * Shizuku ou Depuração sem fio:
 *
 *   CLASSPATH=<apk> app_process / gg.klyro.mapper.server.InjectServer <uid do app> <pasta das libs>
 *
 * - Injeta toques (multitoque) na tela.
 * - Lê teclado e mouse direto do /dev/input e manda para o app, sem nenhuma janela tomar o foco do jogo.
 * - Agarra o mouse quando a mira trava, para o cursor não mexer nem clicar no jogo.
 *
 * Só aceita conexões do app dono (confere o uid de quem conecta).
 * Baseado nas técnicas do XtMapper (GPL-3.0) e do scrcpy (Apache-2.0).
 */
object InjectServer {
    const val SOCKET_NAME = "sabiqa1_inject"
    /** Loopback TCP fallback port (protected by per-launch secret token). Bypasses Android 13+ SELinux UNIX socket blocks. */
    const val TCP_PORT = 17945

    // app → servidor
    const val OP_PING: Byte = 0
    const val OP_DOWN: Byte = 1
    const val OP_MOVE: Byte = 2
    const val OP_UP: Byte = 3
    const val OP_RELEASE_ALL: Byte = 4
    const val OP_GRAB_MOUSE: Byte = 5
    const val OP_CURSOR: Byte = 6
    const val OP_TOUCH_PASS: Byte = 7
    const val OP_IGNORE_DEVICES: Byte = 8
    const val OP_QUIT: Byte = 9
    /** Event-driven polling control: pauses ALL periodic dumpsys calls during active gameplay (kills 1.5s stutter!). */
    const val OP_SET_PLAYING_POLL: Byte = 10
    const val OP_CHECK_FG: Byte = 11
    const val OP_CHECK_IME: Byte = 12

    /** Ids dos toques repassados do touchscreen (separados dos ids dos controles). */
    private const val PASS_ID = 8000

    // servidor → app
    const val MSG_PONG: Byte = 1
    const val MSG_INPUT: Byte = 20
    const val MSG_FOREGROUND: Byte = 21
    const val MSG_FPS: Byte = 22
    /** True when a textbox / soft keyboard (IME) is open on screen so typing & Enter work natively! */
    const val MSG_IME: Byte = 23

    private lateinit var inputManager: Any
    private lateinit var injectMethod: Method
    private var rxCount = 0
    private var injectErrLogged = false

    private val pointers = PointerState { event ->
        try {
            // NOTE: Don't call clearMouseHover on every ACTION_DOWN — that added extra latency and dropped rapid multi-touches!
            val ok = injectMethod.invoke(inputManager, event, 0) // 0 = async
            if (ok == false && !injectErrLogged) {
                injectErrLogged = true
                log("[INJ-ERR] injectInputEvent returned false! Check USB Debugging (Security Settings) on Xiaomi/HyperOS or permission monitoring on Realme/Oppo.")
            }
        } catch (e: Throwable) {
            if (!injectErrLogged) {
                injectErrLogged = true
                log("[INJ-ERR] ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
            }
        }
    }

    /** Aparelhos de mouse do Android (inclui os virtuais, como o VirtualMouse do LDPlayer). */
    @Volatile private var mouseDeviceIds = IntArray(0)

    private fun refreshMouseDevices() {
        val ids = runCatching {
            android.view.InputDevice.getDeviceIds().filter { id ->
                android.view.InputDevice.getDevice(id)?.supportsSource(android.view.InputDevice.SOURCE_MOUSE) == true
            }.toIntArray()
        }.getOrDefault(IntArray(0))
        if (!ids.contentEquals(mouseDeviceIds)) {
            mouseDeviceIds = ids
            log("[MOUSE-IDS] " + ids.joinToString())
        }
    }

    private fun clearMouseHover(x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        for (id in mouseDeviceIds) {
            val props = arrayOf(android.view.MotionEvent.PointerProperties().apply { this.id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE })
            val coords = arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
            val ev = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_HOVER_EXIT, 1, props, coords, 0, 0, 1f, 1f, id, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
            runCatching { injectMethod.invoke(inputManager, ev, 0) }
            ev.recycle()
        }
    }

    private val readers = HashMap<String, EvdevReader>()
    private val writeLock = Any()
    @Volatile private var client: DataOutputStream? = null
    @Volatile private var mouseGrabbed = false
    /** Identifica a instalação do app que iniciou este servidor (o app reinicia o servidor se mudar). */
    private var stamp = 0L

    /** Per-launch secret token passed via args[3] to authenticate TCP loopback connections. */
    @Volatile private var authToken = ""

    private fun log(msg: String) {
        println(msg)
        System.out.flush()
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val allowedUid = args.getOrNull(0)?.toIntOrNull() ?: run {
            System.err.println("usage: InjectServer <uid> <nativeLibDir> <stamp> [token]")
            System.err.flush()
            exitProcess(2)
        }
        stamp = args.getOrNull(2)?.toLongOrNull() ?: 0L
        authToken = args.getOrNull(3).orEmpty()
        log("[INIT] InjectServer starting pid=${android.os.Process.myPid()} uid=${android.os.Process.myUid()} allowedUid=$allowedUid sdk=${android.os.Build.VERSION.SDK_INT}")
        args.getOrNull(1)?.let { dir ->
            runCatching { System.load("$dir/libklyroinput.so") }
                .onSuccess { log("[OK] libklyroinput.so loaded from $dir") }
                .onFailure { log("[WARN] libklyroinput.so failed: ${it.message}") }
        }

        val cls: Class<*> = try {
            Class.forName("android.hardware.input.InputManagerGlobal") // Android 14+
        } catch (_: ClassNotFoundException) {
            InputManager::class.java
        }
        try {
            inputManager = cls.getDeclaredMethod("getInstance").invoke(null)!!
            injectMethod = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            log("[OK] InputManager ready (${cls.simpleName})")
        } catch (t: Throwable) {
            System.err.println("[FATAL] InputManager init failed: ${t.javaClass.simpleName}: ${t.cause?.message ?: t.message}")
            System.err.flush()
            exitProcess(3)
        }

        var listeningAny = false

        // 1) Abstract UNIX domain socket (peer UID verified)
        val unixServer = runCatching { LocalServerSocket(SOCKET_NAME) }
            .onSuccess {
                listeningAny = true
                log("[OK] UNIX socket listening: $SOCKET_NAME")
            }
            .onFailure {
                log("[WARN] UNIX socket failed: ${it.javaClass.simpleName}: ${it.message}")
            }
            .getOrNull()

        // 2) Loopback TCP socket on 127.0.0.1 (authenticated with secret token) — bypasses SELinux abstract socket blocks!
        val tcpServer = if (authToken.isNotBlank()) {
            runCatching {
                java.net.ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress("127.0.0.1", TCP_PORT))
                }
            }.onSuccess {
                listeningAny = true
                log("[OK] TCP loopback listening: 127.0.0.1:$TCP_PORT")
            }.onFailure {
                log("[WARN] TCP loopback failed: ${it.javaClass.simpleName}: ${it.message}")
            }.getOrNull()
        } else null

        if (!listeningAny) {
            System.err.println("[FATAL] Neither UNIX nor TCP socket could bind")
            System.err.flush()
            exitProcess(4)
        }

        thread(name = "evdev-scan", isDaemon = true) { scanLoop() }
        thread(name = "fg-watch", isDaemon = true) { foregroundWatchLoop() }
        // FPS polling disabled: `dumpsys SurfaceFlinger --latency` every 1s stalls SurfaceFlinger during gameplay!
        log("[READY] sabiqa1 server ready")

        if (unixServer != null) {
            thread(name = "accept-unix") {
                while (true) {
                    val socket = runCatching { unixServer.accept() }.getOrNull() ?: break
                    if (socket.peerCredentials.uid != allowedUid) {
                        runCatching { socket.close() }
                        continue
                    }
                    thread(name = "client-unix") { serveStreams(socket.inputStream, socket.outputStream) { runCatching { socket.close() } } }
                }
            }
        }

        if (tcpServer != null) {
            while (true) {
                val sock = runCatching { tcpServer.accept() }.getOrNull() ?: break
                thread(name = "client-tcp") {
                    runCatching {
                        sock.tcpNoDelay = true // CRITICAL: instant low-latency touch injection!
                        sock.soTimeout = 3000
                        val input = DataInputStream(sock.inputStream.buffered())
                        val presented = input.readUTF()
                        if (presented != authToken) {
                            log("[WARN] Rejected TCP client (bad token)")
                            sock.close()
                            return@runCatching
                        }
                        sock.soTimeout = 0
                        serveStreams(input, sock.outputStream) { runCatching { sock.close() } }
                    }.onFailure {
                        runCatching { sock.close() }
                    }
                }
            }
        } else {
            // Keep main thread alive when running UNIX-only
            Thread.sleep(Long.MAX_VALUE)
        }
    }

    /** Procura teclados e mouses a cada 2 s (pega os que forem conectados depois). */
    private fun scanLoop() {
        while (true) {
            runCatching {
                val found = scanEvdevDevices()
                if (found.map { it.path }.toSet() != synchronized(readers) { readers.keys.toSet() }) {
                    log("[DEV] " + found.joinToString { "${it.name} (${it.path}${if (it.isKeyboard) " K" else ""}${if (it.isMouse) " M" else ""})" })
                }
                synchronized(readers) {
                    found.forEach { dev ->
                        if (dev.path !in readers) {
                            readers[dev.path] = EvdevReader(dev, ::onInput, onLog = ::log).also {
                                it.start()
                                if (dev.isMouse && mouseGrabbed) it.grab(true)
                            }
                        }
                    }
                    val gone = readers.keys - found.map { it.path }.toSet()
                    gone.forEach { readers.remove(it)?.stop(); passScale.remove(it) }
                }
                refreshMouseDevices()
                // Touch que apareceu (ou abriu) depois do pedido de repasse.
                if (passOn) setTouchPass(true, passW, passH)
            }
            val hasOpen = synchronized(readers) { readers.isNotEmpty() }
            Thread.sleep(if (hasOpen) 15000L else 3000L)
        }
    }

    @Volatile private var lastForegroundPkg = ""
    @Volatile private var lastImeShown = false
    @Volatile private var activePlay = false
    @Volatile private var pendingFgCheck = false
    @Volatile private var pendingImeCheck = false
    private val watchLock = Object()
    private val pkgRegex = Regex("""(?:mCurrentFocus|mFocusedApp|topResumedActivity|ResumedActivity)[^\n]*?\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")

    private fun wakeWatch(fg: Boolean = false, ime: Boolean = false) {
        if (fg) pendingFgCheck = true
        if (ime) pendingImeCheck = true
        synchronized(watchLock) { watchLock.notifyAll() }
    }

    private fun checkForegroundOnce(out: DataOutputStream) {
        // Android 10+: "displays"; Android 9 (ex.: BlueStacks) só mostra o foco em "windows".
        var text = sh("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'")
        if (pkgRegex.find(text) == null) text = sh("dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp'")
        val pkg = pkgRegex.find(text)?.groupValues?.getOrNull(1).orEmpty()
        if (pkg.isNotEmpty() && pkg != lastForegroundPkg) {
            lastForegroundPkg = pkg
            synchronized(writeLock) {
                out.writeByte(MSG_FOREGROUND.toInt())
                out.writeUTF(pkg)
                out.flush()
            }
        }
    }

    private fun checkImeOnce(out: DataOutputStream) {
        val imeDump = sh("dumpsys input_method | grep -m 2 -E 'mInputShown=|mIsInputViewShown='")
        val imeShown = imeDump.contains("mInputShown=true") || imeDump.contains("mIsInputViewShown=true")
        if (imeShown != lastImeShown) {
            lastImeShown = imeShown
            synchronized(writeLock) {
                out.writeByte(MSG_IME.toInt())
                out.writeByte(if (imeShown) 1 else 0)
                out.flush()
            }
        }
    }

    /**
     * EVENT-DRIVEN foreground & IME monitor — ZERO periodic `dumpsys` calls during active gameplay!
     * Eliminates the recurring ~1.5s `WindowManagerGlobalLock` micro-freeze completely:
     * - While `activePlay == true` and IME is closed: sleeps peacefully (0 CPU, 0 system_server locks!).
     * - Runs ONE instant foreground check only when woken by `OP_CHECK_FG` (e.g. window focus lost).
     * - Runs ONE instant IME check only when woken by `OP_CHECK_IME` (e.g. after clicking in Unlocked Mode).
     * - Only polls IME every 500ms while a textbox keyboard IS actually open, stopping the instant it closes.
     */
    private fun foregroundWatchLoop() {
        while (true) {
            runCatching {
                val out = client
                if (out == null) {
                    lastForegroundPkg = ""
                    lastImeShown = false
                    synchronized(watchLock) { watchLock.wait(1000L) }
                    return@runCatching
                }
                val doFg = pendingFgCheck || (!activePlay && !lastImeShown)
                val doIme = pendingImeCheck || lastImeShown
                pendingFgCheck = false
                pendingImeCheck = false
                if (doFg) checkForegroundOnce(out)
                if (doIme) checkImeOnce(out)
                val waitMs = when {
                    lastImeShown -> 500L       // Keyboard open -> detect close fast
                    activePlay -> 30_000L      // Actively playing -> ZERO periodic dumpsys stalls!
                    else -> 1_000L             // Outside game / menu open -> fast return to game!
                }
                synchronized(watchLock) {
                    if (!pendingFgCheck && !pendingImeCheck) watchLock.wait(waitMs)
                }
            }
        }
    }

    // ---------- FPS do jogo ----------
    // Conta quantos quadros a camada do jogo apresentou no último segundo (dumpsys SurfaceFlinger --latency).
    private var fpsLayer = ""
    private var fpsLayerPkg = ""

    private fun sh(cmd: String): String {
        val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
        val t = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        return t
    }

    private fun findGameLayer(pkg: String): String {
        val layers = sh("dumpsys SurfaceFlinger --list").lines().map { it.trim() }.filter { it.contains(pkg) }
        return layers.firstOrNull { it.startsWith("SurfaceView") && !it.contains("Background") }
            ?: layers.firstOrNull { it.contains("SurfaceView") && !it.contains("Background") }
            ?: layers.lastOrNull().orEmpty()
    }

    private fun fpsLoop() {
        while (true) {
            Thread.sleep(1000)
            val out = client ?: continue
            val pkg = lastForegroundPkg
            if (pkg.isEmpty()) continue
            val fps = runCatching {
                if (pkg != fpsLayerPkg || fpsLayer.isEmpty()) {
                    fpsLayer = findGameLayer(pkg)
                    fpsLayerPkg = pkg
                }
                if (fpsLayer.isEmpty()) return@runCatching -1
                val lines = sh("dumpsys SurfaceFlinger --latency '" + fpsLayer.replace("'", "'\\''") + "'").lines()
                val now = System.nanoTime()
                var count = 0
                for (line in lines.drop(1)) {
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size < 3) continue
                    val present = parts[1].toLongOrNull() ?: continue
                    if (present <= 0 || present == Long.MAX_VALUE) continue
                    if (now - present in 0..1_000_000_000L) count++
                }
                if (count == 0 && lines.size <= 2) { fpsLayer = ""; -1 } else count
            }.getOrDefault(-1)
            runCatching {
                synchronized(writeLock) {
                    out.writeByte(MSG_FPS.toInt())
                    out.writeInt(fps)
                    out.flush()
                }
            }
        }
    }

    // ---------- Repasse do touch ----------
    // O Android não aceita dois aparelhos tocando a tela ao mesmo tempo: o toque do usuário (no LDPlayer,
    // o clique do mouse vira toque) e os toques injetados se derrubavam. Com os controles ligados, o servidor
    // segura (EVIOCGRAB) o touchscreen e injeta os toques dele junto com os do Klyro, como um único aparelho.
    private val passScale = HashMap<String, FloatArray>()
    private val slotActive = BooleanArray(16)
    private val slotDown = BooleanArray(16)
    private val slotUp = BooleanArray(16)
    private val slotMoved = BooleanArray(16)
    private val slotX = FloatArray(16)
    private val slotY = FloatArray(16)
    private var curSlot = 0

    @Volatile private var passOn = false
    @Volatile private var passW = 0f
    @Volatile private var passH = 0f

    private fun setTouchPass(on: Boolean, screenW: Float, screenH: Float) {
        passOn = on; passW = screenW; passH = screenH
        synchronized(readers) {
            for (r in readers.values) {
                if (!r.device.isTouch) continue
                if (on) {
                    if (passScale.containsKey(r.device.path)) continue
                    val mx = r.absMax(Evdev.ABS_MT_POSITION_X)
                    val my = r.absMax(Evdev.ABS_MT_POSITION_Y)
                    // Só quando o touch já está na mesma orientação da tela (ex.: LDPlayer deitado).
                    if (mx > 0 && my > 0 && (mx > my) == (screenW > screenH) && r.grab(true)) {
                        passScale[r.device.path] = floatArrayOf(screenW / (mx + 1), screenH / (my + 1))
                        println("repasse do touch ligado: " + r.device.path + " (" + (mx + 1) + "x" + (my + 1) + ")")
                    }
                } else if (passScale.remove(r.device.path) != null) {
                    r.grab(false)
                    println("repasse do touch desligado: " + r.device.path)
                }
            }
        }
        if (!on) releasePassPointers()
    }

    private fun releasePassPointers() {
        for (i in 0 until 16) {
            if (slotActive[i]) pointers.up(PASS_ID + i)
            slotActive[i] = false; slotDown[i] = false; slotUp[i] = false; slotMoved[i] = false
        }
    }

    private fun onTouch(scale: FloatArray, type: Int, code: Int, value: Int) {
        if (type == Evdev.EV_ABS) {
            when (code) {
                0x2f -> curSlot = value.coerceIn(0, 15) // ABS_MT_SLOT
                0x39 -> { // ABS_MT_TRACKING_ID: -1 = dedo saiu
                    if (value < 0) slotUp[curSlot] = true
                    else if (!slotActive[curSlot]) slotDown[curSlot] = true
                }
                Evdev.ABS_MT_POSITION_X -> { slotX[curSlot] = value * scale[0]; slotMoved[curSlot] = true }
                Evdev.ABS_MT_POSITION_Y -> { slotY[curSlot] = value * scale[1]; slotMoved[curSlot] = true }
            }
            return
        }
        if (code != 0) return // só o SYN_REPORT aplica o quadro
        for (i in 0 until 16) {
            when {
                slotUp[i] -> {
                    if (slotActive[i]) pointers.up(PASS_ID + i)
                    slotActive[i] = false
                }
                slotDown[i] -> {
                    pointers.down(PASS_ID + i, slotX[i], slotY[i])
                    slotActive[i] = true
                }
                slotMoved[i] && slotActive[i] -> pointers.move(PASS_ID + i, slotX[i], slotY[i])
            }
            slotUp[i] = false; slotDown[i] = false; slotMoved[i] = false
        }
    }

    /** Teclados/mouses que o usuário mandou ignorar (por nome). */
    @Volatile private var ignoredNames: Set<String> = emptySet()

    private fun onInput(dev: EvdevDevice, type: Int, code: Int, value: Int) {
        if (dev.name in ignoredNames && !dev.isTouch) return
        if (type == Evdev.EV_ABS || type == 0) {
            passScale[dev.path]?.let { onTouch(it, type, code, value) }
            return
        }
        // Ignora códigos de touchscreen (ex.: BTN_TOUCH = 330) que não são teclas de teclado nem botões de mouse
        if (type == Evdev.EV_KEY && code >= 0x118) return
        // Avoid flooding 1000Hz EV_REL X/Y packets over IPC when Unlocked (PointerCapture handles cursor!).
        // Always keep REL_WHEEL, keys, and mouse buttons flowing at full speed.
        if (type == Evdev.EV_REL && code != Evdev.REL_WHEEL && !mouseGrabbed) return
        rxCount++
        if (rxCount == 1) log("[RX] First raw input received: type=$type code=$code val=$value dev=${dev.name}")
        val out = client ?: return
        try {
            synchronized(writeLock) {
                out.writeByte(MSG_INPUT.toInt())
                out.writeByte(if (dev.isMouse && type == Evdev.EV_REL || code >= LinuxKeys.BTN_LEFT) 1 else 0)
                out.writeShort(type)
                out.writeShort(code)
                out.writeInt(value)
                out.flush()
            }
        } catch (_: Exception) {
            // app desconectado
        }
    }

    /**
     * Leva o cursor do mouse até (x, y) e encerra o hover (ACTION_HOVER_EXIT) imediatamente
     * para não deixar o InputDispatcher do Android em estado "hovering" (o que bloquearia toques).
     */
    private fun moveCursor(x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        val props = arrayOf(android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
        // Keep the hardware mouse cursor visible on unlock (do NOT emit ACTION_HOVER_EXIT here —
        // clearMouseHover() runs cleanly when Look Mode is turned back ON).
        for (action in intArrayOf(android.view.MotionEvent.ACTION_HOVER_ENTER, android.view.MotionEvent.ACTION_HOVER_MOVE)) {
            val ev = android.view.MotionEvent.obtain(now, now, action, 1, props, coords, 0, 0, 1f, 1f, -2, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
            try {
                injectMethod.invoke(inputManager, ev, 0)
            } catch (e: Exception) {
                System.err.println("cursor: ${e.message}")
            } finally {
                ev.recycle()
            }
        }
    }

    private fun setMouseGrab(on: Boolean) {
        mouseGrabbed = on
        // Usa exclusivamente o PointerCapture nativo do Android (igual ao KeySync) para esconder o cursor
        // e receber os movimentos relativos. Não usa EVIOCGRAB no /dev/input para nunca bloquear o InputReader
        // ou congelar os toques/teclas da tela em emuladores e celulares.
        if (!on) {
            synchronized(readers) {
                readers.values.forEach { it.grab(false) }
            }
        }
    }

    private fun serveStreams(rawIn: java.io.InputStream, rawOut: java.io.OutputStream, closeFn: () -> Unit) {
        val output = DataOutputStream(rawOut.buffered())
        client = output
        try {
            val input = if (rawIn is DataInputStream) rawIn else DataInputStream(rawIn.buffered())
            while (true) {
                when (input.readByte()) {
                    OP_PING -> synchronized(writeLock) { output.writeByte(MSG_PONG.toInt()); output.writeLong(stamp); output.flush() }
                    OP_DOWN -> pointers.down(input.readInt(), input.readFloat(), input.readFloat())
                    OP_MOVE -> pointers.move(input.readInt(), input.readFloat(), input.readFloat())
                    OP_UP -> pointers.up(input.readInt())
                    OP_RELEASE_ALL -> pointers.releaseAll()
                    OP_GRAB_MOUSE -> {
                        val on = input.readByte().toInt() != 0
                        setMouseGrab(on)
                        if (on) clearMouseHover(0f, 0f)
                    }
                    OP_CURSOR -> moveCursor(input.readFloat(), input.readFloat())
                    OP_TOUCH_PASS -> setTouchPass(input.readByte().toInt() != 0, input.readFloat(), input.readFloat())
                    OP_IGNORE_DEVICES -> {
                        ignoredNames = input.readUTF().split('\n').filter { it.isNotBlank() }.toSet()
                    }
                    OP_SET_PLAYING_POLL -> {
                        activePlay = input.readByte().toInt() != 0
                        wakeWatch(fg = false, ime = false)
                    }
                    OP_CHECK_FG -> wakeWatch(fg = true, ime = false)
                    OP_CHECK_IME -> wakeWatch(fg = false, ime = true)
                    OP_QUIT -> {
                        pointers.releaseAll()
                        setMouseGrab(false)
                        exitProcess(0)
                    }
                }
            }
        } catch (_: Exception) {
            pointers.releaseAll()
            setMouseGrab(false)
        } finally {
            if (client === output) client = null
            closeFn()
        }
    }
}
