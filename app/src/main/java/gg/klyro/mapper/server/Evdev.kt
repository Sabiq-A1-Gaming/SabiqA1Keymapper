package gg.klyro.mapper.server

import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** Native helpers (libklyroinput.so) for opening and grabbing evdev input devices. */
object Evdev {
    @JvmStatic external fun open(path: String): Int
    @JvmStatic external fun grab(fd: Int, on: Boolean): Boolean
    @JvmStatic external fun close(fd: Int)
    @JvmStatic external fun absMax(fd: Int, code: Int): Int

    const val EV_KEY = 1
    const val EV_REL = 2
    const val EV_ABS = 3
    const val REL_X = 0
    const val REL_Y = 1
    const val REL_HWHEEL = 6
    const val REL_WHEEL = 8
    const val ABS_X = 0
    const val ABS_Y = 1
    const val ABS_MT_POSITION_X = 0x35
    const val ABS_MT_POSITION_Y = 0x36
}

/** A keyboard, mouse, or touchscreen discovered in `/proc/bus/input/devices`. */
data class EvdevDevice(
    val name: String,
    val path: String,
    val isKeyboard: Boolean,
    val isMouse: Boolean,
    val isTouch: Boolean = false,
)

/** Reads `/proc/bus/input/devices`, falling back to `getevent -p` on Android 14/15+ if `/proc` is empty/restricted! */
fun scanEvdevDevices(): List<EvdevDevice> {
    val text = runCatching { File("/proc/bus/input/devices").readText() }.getOrDefault("")
    val fromProc = if (text.isNotBlank()) parseProcInputDevices(text) else emptyList()
    if (fromProc.isNotEmpty()) return fromProc
    // Android 15+ fallback: parse `getevent -p` directly via shell
    val geteventText = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", "getevent -p 2>/dev/null"))
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        out
    }.getOrDefault("")
    if (geteventText.isBlank()) return emptyList()
    return parseGeteventP(geteventText)
}

private fun parseGeteventP(text: String): List<EvdevDevice> {
    val result = mutableListOf<EvdevDevice>()
    val blocks = text.split(Regex("(?=add device \\d+:)"))
    for (block in blocks) {
        val path = Regex("""add device \d+:\s*(/dev/input/event\d+)""").find(block)?.groupValues?.getOrNull(1) ?: continue
        val name = Regex("""name:\s*"([^"]*)"""").find(block)?.groupValues?.getOrNull(1).orEmpty()
        val hasKey = block.contains("KEY (0001):")
        val hasRel = block.contains("REL (0002):")
        val hasAbs = block.contains("ABS (0003):")
        // Standard USB keyboard has KEY_A (001e), KEY_W (0011), KEY_SPACE (0039)
        val isKbd = hasKey && (block.contains("001e") && block.contains("0011") && block.contains("0039"))
        val isMouse = hasKey && block.contains("0110") && (hasRel || hasAbs) && !name.contains("Touch", ignoreCase = true)
        val isTouch = hasAbs && (block.contains("014a") || name.contains("Touch", ignoreCase = true))
        if (isKbd || isMouse) {
            result.add(EvdevDevice(name, path, isKbd, isMouse, isTouch))
        }
    }
    return result
}

private fun parseProcInputDevices(text: String): List<EvdevDevice> {
    val ws = Regex("\\s+")
    return text.split("\n\n").mapNotNull { block ->
        var name = ""
        var handlers = ""
        var event: String? = null
        var ev = 0L
        var key = emptyList<Long>()
        var rel = 0L
        var abs = 0L
        block.lines().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.startsWith("N: Name=") -> name = line.removePrefix("N: Name=").trim('"')
                line.startsWith("H: Handlers=") -> {
                    handlers = line.removePrefix("H: Handlers=")
                    event = handlers.split(ws).firstOrNull { it.startsWith("event") }
                }
                line.startsWith("B: EV=") -> ev = line.removePrefix("B: EV=").trim().toLongOrNull(16) ?: 0
                line.startsWith("B: KEY=") -> {
                    key = line.removePrefix("B: KEY=").trim().split(ws)
                        .filter { it.isNotEmpty() }
                        .map { it.toULongOrNull(16)?.toLong() ?: 0L }
                }
                line.startsWith("B: REL=") -> rel = line.removePrefix("B: REL=").trim().toLongOrNull(16) ?: 0
                line.startsWith("B: ABS=") -> abs = line.removePrefix("B: ABS=").trim().split(ws).firstOrNull()?.toULongOrNull(16)?.toLong() ?: 0
            }
        }
        val path = event?.let { "/dev/input/$it" } ?: return@mapNotNull null
        val bits = if (Process.is64Bit()) 64 else 32
        fun hasKey(code: Int): Boolean {
            val idx = key.size - 1 - code / bits
            return idx in key.indices && (key[idx] ushr (code % bits)) and 1L == 1L
        }
        val hasEvKey = ev and (1L shl Evdev.EV_KEY) != 0L
        val hasEvRel = ev and (1L shl Evdev.EV_REL) != 0L
        val hasEvAbs = ev and (1L shl Evdev.EV_ABS) != 0L
        val hasKbdHandler = handlers.contains("kbd")
        val keyboard = hasEvKey && ((hasKey(30) && hasKey(17) && hasKey(57)) || (hasKbdHandler && hasKey(57)))
        val isTouch = hasEvAbs && (hasKey(0x14a) || name.contains("Touch", ignoreCase = true) || name == "input")
        val mouse = hasEvKey && hasKey(LinuxKeys.BTN_LEFT) && !name.contains("Touch", ignoreCase = true) &&
            ((hasEvRel && rel != 0L) || hasEvAbs)
        if (!keyboard && !mouse) null else EvdevDevice(name, path, keyboard, mouse, isTouch)
    }
}

/**
 * Reads raw Linux input events from `/dev/input/eventN`.
 *
 * CRITICAL FIXES:
 * 1. Keeps strong reference to `ParcelFileDescriptor` inside `use {}` so GC can never close the fd!
 * 2. Falls back to `FileInputStream(device.path)` if native `Evdev.open()` returns `< 0` or fails!
 * 3. Reports exact open status & errors via [onLog] for diagnostics!
 */
class EvdevReader(
    val device: EvdevDevice,
    private val onEvent: (EvdevDevice, Int, Int, Int) -> Unit,
    private val onLog: (String) -> Unit = {},
) {
    @Volatile private var fd = -1
    @Volatile private var stopped = false

    fun start() = thread(name = "evdev-${device.path}") {
        val size = if (Process.is64Bit()) 24 else 16
        val buf = ByteArray(size)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)

        // Try native open first (needed for grab/absMax); keep ParcelFileDescriptor alive!
        var pfd: ParcelFileDescriptor? = null
        val nativeFd = try {
            Evdev.open(device.path)
        } catch (t: Throwable) {
            onLog("[WARN] Evdev.open(${device.path}) JNI error: ${t.message}")
            -1
        }
        val input: FileInputStream? = if (nativeFd >= 0) {
            fd = nativeFd
            pfd = ParcelFileDescriptor.adoptFd(nativeFd)
            onLog("[OPEN] ${device.name} (${device.path}) via native fd=$nativeFd")
            FileInputStream(pfd.fileDescriptor)
        } else {
            runCatching {
                val fis = FileInputStream(device.path)
                onLog("[OPEN] ${device.name} (${device.path}) via FileInputStream")
                fis
            }.onFailure {
                onLog("[ERR] Cannot open ${device.path} (${device.name}): ${it.message}")
            }.getOrNull()
        }

        if (input == null) return@thread

        try {
            while (!stopped) {
                var off = 0
                while (off < size) {
                    val n = input.read(buf, off, size - off)
                    if (n < 0) {
                        onLog("[EOF] ${device.path} disconnected")
                        return@thread
                    }
                    off += n
                }
                val base = size - 8
                val type = bb.getShort(base).toInt() and 0xFFFF
                val code = bb.getShort(base + 2).toInt() and 0xFFFF
                val value = bb.getInt(base + 4)
                if (type == Evdev.EV_KEY || type == Evdev.EV_REL ||
                    (device.isTouch && (type == Evdev.EV_ABS || type == 0))
                ) {
                    onEvent(device, type, code, value)
                }
            }
        } catch (e: Exception) {
            if (!stopped) onLog("[ERR] Read failed ${device.path}: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { input.close() }
            runCatching { pfd?.close() }
            fd = -1
        }
    }

    fun grab(on: Boolean): Boolean = fd >= 0 && runCatching { Evdev.grab(fd, on) }.getOrDefault(false)

    fun absMax(code: Int): Int = if (fd >= 0) runCatching { Evdev.absMax(fd, code) }.getOrDefault(-1) else -1

    fun stop() {
        stopped = true
        grab(false)
    }
}
