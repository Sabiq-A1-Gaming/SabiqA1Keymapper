package gg.klyro.mapper.server

import android.hardware.input.InputManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import gg.klyro.mapper.inject.PointerState
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Official Shizuku UserService (Binder IPC) — works reliably on Android 11, 12, 13, 14, 15, and 16
 * across ALL brands (Samsung, Xiaomi/HyperOS, Realme, Oppo, Vivo, Pixel, etc.)!
 *
 * Replaces the deprecated/broken `Shizuku.newProcess()` call. No UNIX socket, no `pkill`, no `/data/local/tmp` issues.
 */
class InjectUserService() : IInjectService.Stub() {

    private var inputManager: Any? = null
    private var injectMethod: Method? = null
    private val started = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val logBuf = StringBuilder()

    @Volatile private var callback: IInputCallback? = null
    @Volatile private var ignoredNames: Set<String> = emptySet()
    @Volatile private var mouseDeviceIds = IntArray(0)
    @Volatile private var mouseGrabbed = false
    @Volatile private var lastForegroundPkg = ""
    @Volatile private var passOn = false
    @Volatile private var passW = 0f
    @Volatile private var passH = 0f

    private val readers = HashMap<String, EvdevReader>()
    private val passScale = HashMap<String, FloatArray>()
    private val slotActive = BooleanArray(16)
    private val slotDown = BooleanArray(16)
    private val slotUp = BooleanArray(16)
    private val slotMoved = BooleanArray(16)
    private val slotX = FloatArray(16)
    private val slotY = FloatArray(16)
    private var curSlot = 0

    private val pointers = PointerState { event ->
        try {
            val im = inputManager ?: return@PointerState
            val m = injectMethod ?: return@PointerState
            m.invoke(im, event, 0)
        } catch (t: Throwable) {
            appendLog("inject err: ${t.cause?.message ?: t.message}")
        }
    }

    private fun appendLog(msg: String) {
        synchronized(logBuf) {
            if (logBuf.length > 4000) logBuf.delete(0, 2000)
            logBuf.append(msg).append('\n')
        }
    }

    override fun ping(): String = "PONG"

    override fun init(nativeLibDir: String?): String {
        if (started.get()) return "OK"
        return try {
            if (!nativeLibDir.isNullOrBlank()) {
                runCatching { System.load("$nativeLibDir/libklyroinput.so") }
                    .onSuccess { appendLog("[OK] libklyroinput.so loaded") }
                    .onFailure { appendLog("[WARN] libklyroinput.so: ${it.message}") }
            }
            val cls: Class<*> = try {
                Class.forName("android.hardware.input.InputManagerGlobal") // Android 14+
            } catch (_: ClassNotFoundException) {
                InputManager::class.java
            }
            val im = cls.getDeclaredMethod("getInstance").invoke(null)
                ?: return "ERROR: InputManager.getInstance() returned null"
            val m = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            inputManager = im
            injectMethod = m
            appendLog("[OK] InputManager ready (${cls.simpleName})")
            started.set(true)
            thread(name = "sabiq-evdev-scan", isDaemon = true) { scanLoop() }
            thread(name = "sabiq-fg-watch", isDaemon = true) { foregroundWatchLoop() }
            thread(name = "sabiq-fps", isDaemon = true) { fpsLoop() }
            "OK"
        } catch (t: Throwable) {
            val err = "ERROR: ${t.javaClass.simpleName}: ${t.cause?.message ?: t.message}"
            appendLog(err)
            err
        }
    }

    override fun registerCallback(cb: IInputCallback?) {
        callback = cb
    }

    override fun down(id: Int, x: Float, y: Float) {
        pointers.down(id, x, y)
    }

    override fun move(id: Int, x: Float, y: Float) {
        pointers.move(id, x, y)
    }

    override fun up(id: Int) {
        pointers.up(id)
    }

    override fun releaseAll() {
        pointers.releaseAll()
    }

    override fun grabMouse(on: Boolean) {
        mouseGrabbed = on
        if (on) {
            clearMouseHover(0f, 0f)
        } else {
            synchronized(readers) { readers.values.forEach { it.grab(false) } }
        }
    }

    override fun moveCursor(x: Float, y: Float) {
        val im = inputManager ?: return
        val m = injectMethod ?: return
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
        for (action in intArrayOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE)) {
            val ev = MotionEvent.obtain(now, now, action, 1, props, coords, 0, 0, 1f, 1f, -2, 0, InputDevice.SOURCE_MOUSE, 0)
            try {
                m.invoke(im, ev, 0)
            } catch (_: Throwable) {
            } finally {
                ev.recycle()
            }
        }
    }

    override fun setTouchPass(on: Boolean, screenW: Float, screenH: Float) {
        passOn = on
        passW = screenW
        passH = screenH
        synchronized(readers) {
            for (r in readers.values) {
                if (!r.device.isTouch) continue
                if (on) {
                    if (passScale.containsKey(r.device.path)) continue
                    val mx = r.absMax(Evdev.ABS_MT_POSITION_X)
                    val my = r.absMax(Evdev.ABS_MT_POSITION_Y)
                    if (mx > 0 && my > 0 && (mx > my) == (screenW > screenH) && r.grab(true)) {
                        passScale[r.device.path] = floatArrayOf(screenW / (mx + 1), screenH / (my + 1))
                        appendLog("[OK] Touch pass ON: ${r.device.path}")
                    }
                } else if (passScale.remove(r.device.path) != null) {
                    r.grab(false)
                }
            }
        }
        if (!on) releasePassPointers()
    }

    override fun setIgnoredDevices(names: String?) {
        ignoredNames = names.orEmpty().split('\n').filter { it.isNotBlank() }.toSet()
    }

    override fun getDiagnostics(): String {
        val devCount = synchronized(readers) { readers.size }
        val devList = synchronized(readers) {
            readers.values.joinToString { "${it.device.name} (${if (it.device.isKeyboard) "K" else ""}${if (it.device.isMouse) "M" else ""})" }
        }
        return buildString {
            appendLine("Mode: Shizuku UserService (Binder IPC)")
            appendLine("Started: ${started.get()} | Active evdev: $devCount")
            if (devList.isNotBlank()) appendLine("Devices: $devList")
            synchronized(logBuf) {
                if (logBuf.isNotEmpty()) {
                    appendLine("--- Log ---")
                    append(logBuf.toString())
                }
            }
        }
    }

    override fun destroy() {
        stopped.set(true)
        pointers.releaseAll()
        synchronized(readers) {
            readers.values.forEach { it.stop() }
            readers.clear()
        }
        exitProcess(0)
    }

    // ---------- Background loops ----------

    private fun refreshMouseDevices() {
        val ids = runCatching {
            InputDevice.getDeviceIds().filter { id ->
                InputDevice.getDevice(id)?.supportsSource(InputDevice.SOURCE_MOUSE) == true
            }.toIntArray()
        }.getOrDefault(IntArray(0))
        if (!ids.contentEquals(mouseDeviceIds)) {
            mouseDeviceIds = ids
        }
    }

    private fun clearMouseHover(x: Float, y: Float) {
        val im = inputManager ?: return
        val m = injectMethod ?: return
        val now = SystemClock.uptimeMillis()
        for (id in mouseDeviceIds) {
            val props = arrayOf(MotionEvent.PointerProperties().apply { this.id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
            val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_EXIT, 1, props, coords, 0, 0, 1f, 1f, id, 0, InputDevice.SOURCE_MOUSE, 0)
            runCatching { m.invoke(im, ev, 0) }
            ev.recycle()
        }
    }

    private fun scanLoop() {
        while (!stopped.get()) {
            runCatching {
                val found = scanEvdevDevices()
                synchronized(readers) {
                    found.forEach { dev ->
                        if (dev.path !in readers) {
                            readers[dev.path] = EvdevReader(dev, ::onInput, onLog = ::appendLog).also {
                                it.start()
                                if (dev.isMouse && mouseGrabbed) it.grab(true)
                            }
                            appendLog("[DEV] ${dev.name} (${dev.path})")
                        }
                    }
                    val gone = readers.keys - found.map { it.path }.toSet()
                    gone.forEach { readers.remove(it)?.stop(); passScale.remove(it) }
                }
                refreshMouseDevices()
                if (passOn) setTouchPass(true, passW, passH)
            }
            val hasOpen = synchronized(readers) { readers.isNotEmpty() }
            Thread.sleep(if (hasOpen) 15000L else 3000L)
        }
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
                0x2f -> curSlot = value.coerceIn(0, 15)
                0x39 -> {
                    if (value < 0) slotUp[curSlot] = true
                    else if (!slotActive[curSlot]) slotDown[curSlot] = true
                }
                Evdev.ABS_MT_POSITION_X -> { slotX[curSlot] = value * scale[0]; slotMoved[curSlot] = true }
                Evdev.ABS_MT_POSITION_Y -> { slotY[curSlot] = value * scale[1]; slotMoved[curSlot] = true }
            }
            return
        }
        if (code != 0) return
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

    private fun onInput(dev: EvdevDevice, type: Int, code: Int, value: Int) {
        if (dev.name in ignoredNames && !dev.isTouch) return
        if (type == Evdev.EV_ABS || type == 0) {
            passScale[dev.path]?.let { onTouch(it, type, code, value) }
            return
        }
        if (type == Evdev.EV_KEY && code >= 0x118) return
        val cb = callback ?: return
        val source = if (dev.isMouse && type == Evdev.EV_REL || code >= LinuxKeys.BTN_LEFT) 1 else 0
        runCatching { cb.onInput(source, type, code, value) }
    }

    private fun sh(cmd: String): String {
        val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
        val t = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        return t
    }

    private fun foregroundWatchLoop() {
        val pkgRegex = Regex("""(?:mCurrentFocus|mFocusedApp|topResumedActivity|ResumedActivity)[^\n]*?\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
        while (!stopped.get()) {
            runCatching {
                val cb = callback
                if (cb != null) {
                    var text = sh("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'")
                    if (pkgRegex.find(text) == null) text = sh("dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp'")
                    val pkg = pkgRegex.find(text)?.groupValues?.getOrNull(1).orEmpty()
                    if (pkg.isNotEmpty() && pkg != lastForegroundPkg) {
                        lastForegroundPkg = pkg
                        cb.onForeground(pkg)
                    }
                }
            }
            Thread.sleep(4000L)
        }
    }

    private var fpsLayer = ""
    private var fpsLayerPkg = ""

    private fun findGameLayer(pkg: String): String {
        val layers = sh("dumpsys SurfaceFlinger --list").lines().map { it.trim() }.filter { it.contains(pkg) }
        return layers.firstOrNull { it.startsWith("SurfaceView") && !it.contains("Background") }
            ?: layers.firstOrNull { it.contains("SurfaceView") && !it.contains("Background") }
            ?: layers.lastOrNull().orEmpty()
    }

    private fun fpsLoop() {
        // FPS loop intentionally disabled to avoid periodic SurfaceFlinger IPC stalls during gameplay!
        if (stopped.get()) return
    }

    private companion object {
        const val PASS_ID = 8000
    }
}
