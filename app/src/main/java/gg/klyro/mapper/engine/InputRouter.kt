package gg.klyro.mapper.engine

import android.os.SystemClock
import android.view.KeyEvent
import gg.klyro.mapper.inject.RawInput
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.mapping.MouseButton
import gg.klyro.mapper.mapping.normalizeKeyCode
import gg.klyro.mapper.server.Evdev
import gg.klyro.mapper.server.LinuxKeys
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Key or mouse press delivered to the editor when listening for a binding. */
data class KeyPress(val keyCode: Int, val meta: Int, val mouse: MouseButton = MouseButton.None, val up: Boolean = false)

/**
 * Routes raw keyboard/mouse input (from shell server evdev & Android PointerCapture)
 * either to the editor (when assigning keys) or to [MappingEngine] (during gameplay).
 */
class InputRouter(private val engine: MappingEngine, private val injector: TouchInjector) {

    private val _editorKeys = MutableSharedFlow<KeyPress>(extraBufferCapacity = 32)
    val editorKeys: SharedFlow<KeyPress> = _editorKeys.asSharedFlow()

    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Zero-overhead raw floats for 1000Hz cursor hot path (no StateFlow CAS/allocation lag!). */
    @Volatile var cursorXVal: Float = 600f
    @Volatile var cursorYVal: Float = 400f

    /** Direct zero-lag callback driving native [VirtualCursorView] outside Compose! */
    @Volatile var onCursorPos: ((Float, Float) -> Unit)? = null

    /** Wheel dedup + fractional accumulator + source preference so 1 physical notch ALWAYS moves EXACTLY 1 hotbar slot! */
    @Volatile private var lastWheelTime = 0L
    @Volatile private var lastWheelDir = 0
    @Volatile private var lastAndroidWheelTime = 0L
    @Volatile private var hasSeenAndroidWheel = false
    @Volatile private var wheelAccum = 0f

    /** Tracks Inventory / Shop open state so Look Mode AND Inventory Scroll turn OFF automatically and restore when closed! */
    @Volatile private var inMenuMode = false
    @Volatile private var wasLockedBeforeMenu = false

    fun isMenuMode(): Boolean = inMenuMode

    fun resetCursorCenter() {
        val nx = engine.screenWidth / 2f
        val ny = engine.screenHeight / 2f
        cursorXVal = nx
        cursorYVal = ny
        onCursorPos?.invoke(nx, ny)
    }

    /** True while HUD editor is open (keys assign bindings instead of firing game touches). */
    @Volatile var editing = false
        set(value) {
            field = value
            if (value) setLocked(false)
            synchronized(keysDown) { keysDown.clear() }
        }

    /** Called when global toggle hotkey (e.g. F10 / F12) is pressed. */
    @Volatile var onToggleControls: (() -> Unit)? = null

    /** Called when optional overlay menu hotkey is pressed. */
    @Volatile var onToggleMenu: (() -> Unit)? = null

    /** Called when optional show/hide HUD hotkey is pressed. */
    @Volatile var onToggleHud: (() -> Unit)? = null

    /** Live interactive pull-up drawer progress (0f = hidden, 1f = fully open) following cursor/finger 1:1! */
    @Volatile var onSheetDragProgress: ((Float) -> Unit)? = null
    @Volatile var onSheetDragEnd: ((Float) -> Unit)? = null
    /** Called when user CLICKS (without swiping) inside the glow handle zone so clicks pass straight through to the game! */
    @Volatile var onPassThroughTap: ((Float, Float) -> Unit)? = null

    /** Called shortly after clicking the top-right Inventory/Shop X close button to restore Look Mode automatically! */
    @Volatile var onAutoRelockAfterCloseX: (() -> Unit)? = null

    /** Screen density (set by OverlayService) for accurate dp-based swipe handle hit zone. */
    @Volatile var screenDensity: Float = 2.75f
    /** Live swipe-handle configuration so turning it off or moving it never blocks the Home button! */
    @Volatile var handleEnabled: Boolean = true
    /** 0 = Bottom (above nav bar), 1 = Top, 2 = Left, 3 = Right. */
    @Volatile var handleEdge: Int = 0
    /** Real system navigation-bar inset in pixels (used when handleEdge == 0 so handle sits ABOVE Home/Back/Recents). */
    @Volatile var handleBottomInsetPx: Float = 0f

    private var glowPendingDrag = false
    private var glowDragActive = false
    private var glowDragStartX = 0f
    private var glowDragStartY = 0f
    private var glowLastProgress = 0f

    /** Called on emergency stop (Shift + Esc + configured key). */
    @Volatile var onEmergency: (() -> Unit)? = null

    /** Optional live debug listener showing last received key/mouse label. */
    @Volatile var onLastInput: ((String) -> Unit)? = null
    /** Lightweight native callbacks for Streamer Overlay Mode key-press visualizer (zero overhead when null!). */
    @Volatile var onVisualizerKey: ((Int, Boolean) -> Unit)? = null
    @Volatile var onVisualizerMouse: ((MouseButton, Boolean) -> Unit)? = null
    @Volatile var onVisualizerWheel: ((Int) -> Unit)? = null
    /** Called after a left-click in Unlocked Mode so InjectServer runs ONE instant IME check (no periodic polling!). */
    @Volatile var onAfterUnlockClick: (() -> Unit)? = null

    /** Live counters for diagnostics (Android KeyEvents vs captured mouse moves). */
    @Volatile var keyEventCount = 0
    @Volatile var mouseMoveCount = 0

    @Volatile var controlsOn = false
        set(value) {
            if (field != value) injector.touchPassthrough(value)
            field = value
            if (!value) setLocked(false)
            engine.releaseAll()
            synchronized(keysDown) { keysDown.clear() }
        }

    private var meta = 0
    /** Currently held normalized key codes (used for custom chord combos like F9 + R). */
    private val keysDown = HashSet<Int>()
    @Volatile private var lastRawKeyTime = 0L
    @Volatile private var lastRawKeyCode = KeyEvent.KEYCODE_UNKNOWN
    @Volatile private var lastLockToggleTime = 0L
    @Volatile private var lastEvdevMoveTime = 0L
    @Volatile private var lastCapturedMoveTime = 0L
    /** Per-button debounce so simultaneous LMB + RMB + M4 presses NEVER drop each other! */
    private val lastMouseButtonTimes = HashMap<MouseButton, Long>()

    private fun heldSnapshot(): Set<Int> = synchronized(keysDown) { keysDown.toSet() }

    fun setLocked(on: Boolean) {
        if (_locked.value == on) return
        lastLockToggleTime = SystemClock.uptimeMillis()
        _locked.value = on
        // Keep held keyboard keys (like WASD / Shift) alive while toggling Look Mode!
        engine.releaseMouseAndAim()
        if (!on) resetCursorCenter()
        injector.grabMouse(on)
    }

    private fun toggleLock() {
        val now = SystemClock.uptimeMillis()
        if (now - lastLockToggleTime < 260L) return
        // Manual toggle always overrides auto inventory state
        inMenuMode = false
        wasLockedBeforeMenu = false
        setLocked(!_locked.value)
    }

    private fun handleInventoryToggle() {
        if (!inMenuMode) {
            wasLockedBeforeMenu = _locked.value
            inMenuMode = true
            if (_locked.value) setLocked(false)
        } else {
            inMenuMode = false
            if (wasLockedBeforeMenu) {
                wasLockedBeforeMenu = false
                setLocked(true)
            }
        }
    }

    fun onRaw(ev: RawInput) {
        when (ev.type) {
            Evdev.EV_KEY -> if (ev.code >= LinuxKeys.BTN_LEFT) onMouseButton(ev) else onKey(ev)
            Evdev.EV_REL -> if (ev.code == Evdev.REL_WHEEL) {
                val dir = ev.value.coerceIn(-1, 1)
                if (dir == 0) return
                val now = SystemClock.uptimeMillis()
                // Prefer Android MotionEvent scroll once seen (prevents duplicate evdev + PointerCapture double-fires!).
                if (hasSeenAndroidWheel && now - lastAndroidWheelTime < 1500L) return
                val minGap = if (dir == lastWheelDir) 65L else 35L
                if (now - lastWheelTime < minGap) return
                lastWheelTime = now
                lastWheelDir = dir
                if (editing) {
                    _editorKeys.tryEmit(KeyPress(KeyEvent.KEYCODE_UNKNOWN, meta, if (dir > 0) MouseButton.WheelUp else MouseButton.WheelDown))
                } else if (controlsOn) {
                    // Keep inventory hotbar scroll active even when Inventory/Shop is open!
                    onVisualizerWheel?.invoke(dir)
                    engine.onWheel(dir)
                }
            } else if (_locked.value && !editing && controlsOn) {
                val now = SystemClock.uptimeMillis()
                // Avoid double-adding deltas if PointerCapture is already delivering them (300ms stops post-pause bumps!).
                if (lastCapturedMoveTime > 0L && now - lastCapturedMoveTime < 300L) return
                lastEvdevMoveTime = now
                when (ev.code) {
                    Evdev.REL_X -> engine.onMouseMove(ev.value.toFloat(), 0f)
                    Evdev.REL_Y -> engine.onMouseMove(0f, ev.value.toFloat())
                }
            }
        }
    }

    /** Accumulates fractional high-res wheel deltas so 1 physical notch ALWAYS moves EXACTLY 1 hotbar slot! */
    fun onAndroidWheelDelta(vScroll: Float) {
        if (vScroll == 0f) return
        val now = SystemClock.uptimeMillis()
        hasSeenAndroidWheel = true
        lastAndroidWheelTime = now
        // Reset accumulator if user reversed scroll direction or paused > 250ms
        if (wheelAccum != 0f && ((vScroll > 0f) != (wheelAccum > 0f) || now - lastWheelTime > 250L)) {
            wheelAccum = 0f
        }
        wheelAccum += vScroll
        if (kotlin.math.abs(wheelAccum) < 0.85f) return
        val dir = if (wheelAccum > 0f) 1 else -1
        wheelAccum = 0f
        val minGap = if (dir == lastWheelDir) 55L else 30L
        if (now - lastWheelTime < minGap) return
        lastWheelTime = now
        lastWheelDir = dir
        if (editing) {
            _editorKeys.tryEmit(KeyPress(KeyEvent.KEYCODE_UNKNOWN, meta, if (dir > 0) MouseButton.WheelUp else MouseButton.WheelDown))
        } else if (controlsOn) {
            onLastInput?.invoke(if (dir > 0) "Whl↑" else "Whl↓")
            onVisualizerWheel?.invoke(dir)
            engine.onWheel(dir)
        }
    }

    /** Legacy integer wheel entry point. */
    fun onAndroidWheel(dir: Int) {
        if (dir != 0) onAndroidWheelDelta(dir.toFloat())
    }

    /** Fallback for keys intercepted and delivered as Android [KeyEvent]. */
    fun onAndroidKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_UNKNOWN || code == KeyEvent.KEYCODE_BACK) return false
        val norm = normalizeKeyCode(code)
        val now = SystemClock.uptimeMillis()
        val down = event.action == KeyEvent.ACTION_DOWN
        val repeat = event.repeatCount > 0

        if (now - lastRawKeyTime < 120L && norm == normalizeKeyCode(lastRawKeyCode)) {
            return true
        }
        // CRITICAL FIX: Trust Android's repeatCount==0 instead of stale keysDown state,
        // so a missed ACTION_UP during focus/UI changes can NEVER permanently kill a key!
        val freshDown = down && !repeat
        synchronized(keysDown) {
            if (down) keysDown.add(norm) else keysDown.remove(norm)
        }
        updateMeta(code, down)

        if (editing) {
            if (!repeat) {
                _editorKeys.tryEmit(KeyPress(code, meta, up = !down))
            }
            return true
        }
        if (!repeat) onVisualizerKey?.invoke(norm, down)
        if (freshDown) {
            keyEventCount++
            onLastInput?.invoke(gg.klyro.mapper.mapping.keyLabel(code))
            // Emergency stop: Shift + Esc + configured key (default K)
            val emergKey = gg.klyro.mapper.mapping.Hotkeys.emergencyKey
            if (emergKey != 0 && synchronized(keysDown) {
                    keysDown.contains(KeyEvent.KEYCODE_SHIFT_LEFT) &&
                        keysDown.contains(KeyEvent.KEYCODE_ESCAPE) &&
                        keysDown.contains(normalizeKeyCode(emergKey))
                }
            ) {
                onEmergency?.invoke()
                return true
            }
        }
        // Global toggle key (F10 by default) works even when controls are off!
        val toggle = gg.klyro.mapper.mapping.Hotkeys.toggleKey
        if (toggle != 0 && norm == normalizeKeyCode(toggle)) {
            if (freshDown) onToggleControls?.invoke()
            return true
        }
        // Optional global menu & HUD visibility shortcuts
        val menuK = gg.klyro.mapper.mapping.Hotkeys.menuKey
        if (menuK != 0 && norm == normalizeKeyCode(menuK)) {
            if (freshDown) onToggleMenu?.invoke()
            return true
        }
        val hudK = gg.klyro.mapper.mapping.Hotkeys.hudKey
        if (hudK != 0 && norm == normalizeKeyCode(hudK)) {
            if (freshDown) onToggleHud?.invoke()
            return true
        }
        if (!controlsOn) return false
        val held = heldSnapshot()
        if (engine.isLockKey(code, meta, held)) {
            if (freshDown) toggleLock()
            return true
        }
        // Esc turns Look Mode OFF temporarily (and pressing Esc again restores it if it was ON before!)
        if (freshDown && norm == KeyEvent.KEYCODE_ESCAPE) {
            if (inMenuMode) {
                inMenuMode = false
                if (wasLockedBeforeMenu) {
                    wasLockedBeforeMenu = false
                    setLocked(true)
                }
            } else if (_locked.value) {
                wasLockedBeforeMenu = true
                inMenuMode = true
                setLocked(false)
            }
        }
        // Auto-toggle Look Mode OFF when opening Inventory/Shop (e.g. E / F9) and back ON when closing!
        if (freshDown && engine.isInventoryMenuKey(code, meta, held)) {
            handleInventoryToggle()
        }
        // Always consume mapped keys, modifiers (Alt/Ctrl/Meta), combo partner keys, & Tab/Arrows when controlsOn
        // so Android NEVER leaks Alt/Meta into a phantom center-screen click or steals focus while holding Alt!
        val handled = engine.onKey(code, meta, down, repeat, held)
        val isModifierOrNav = code == KeyEvent.KEYCODE_TAB ||
            code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT ||
            norm == KeyEvent.KEYCODE_ALT_LEFT ||
            norm == KeyEvent.KEYCODE_CTRL_LEFT ||
            norm == KeyEvent.KEYCODE_META_LEFT ||
            engine.isComboPartnerKey(code)
        return handled || isModifierOrNav
    }

    private fun onKey(ev: RawInput) {
        val code = LinuxKeys.toAndroid(ev.code)
        if (code == KeyEvent.KEYCODE_UNKNOWN) return
        val norm = normalizeKeyCode(code)
        val down = ev.value != 0
        val repeat = ev.value == 2
        lastRawKeyTime = SystemClock.uptimeMillis()
        lastRawKeyCode = code

        val freshDown = synchronized(keysDown) {
            if (down) {
                if (repeat) false else keysDown.add(norm)
            } else {
                keysDown.remove(norm)
                false
            }
        }
        updateMeta(code, down)

        if (editing) {
            if (!repeat) {
                _editorKeys.tryEmit(KeyPress(code, meta, up = !down))
            }
            return
        }
        if (down && !repeat && freshDown) {
            keyEventCount++
            onLastInput?.invoke(gg.klyro.mapper.mapping.keyLabel(code))
        }
        if (!repeat) onVisualizerKey?.invoke(norm, down)
        // Emergency stop: Shift + Esc + configured key (default K)
        val emergKey = gg.klyro.mapper.mapping.Hotkeys.emergencyKey
        if (emergKey != 0 && down && !repeat && synchronized(keysDown) {
                keysDown.contains(KeyEvent.KEYCODE_SHIFT_LEFT) &&
                    keysDown.contains(KeyEvent.KEYCODE_ESCAPE) &&
                    keysDown.contains(normalizeKeyCode(emergKey))
            }
        ) {
            onEmergency?.invoke()
            return
        }
        // Global controls toggle (e.g. F10 to type in game chat)
        val toggle = gg.klyro.mapper.mapping.Hotkeys.toggleKey
        if (toggle != 0 && norm == normalizeKeyCode(toggle)) {
            if (down && !repeat && freshDown) onToggleControls?.invoke()
            return
        }
        val menuK = gg.klyro.mapper.mapping.Hotkeys.menuKey
        if (menuK != 0 && norm == normalizeKeyCode(menuK)) {
            if (down && !repeat && freshDown) onToggleMenu?.invoke()
            return
        }
        val hudK = gg.klyro.mapper.mapping.Hotkeys.hudKey
        if (hudK != 0 && norm == normalizeKeyCode(hudK)) {
            if (down && !repeat && freshDown) onToggleHud?.invoke()
            return
        }
        if (!controlsOn) return
        val held = heldSnapshot()
        if (engine.isLockKey(code, meta, held)) {
            if (down && !repeat && freshDown) toggleLock()
            return
        }
        if (down && !repeat && freshDown && norm == KeyEvent.KEYCODE_ESCAPE) {
            if (inMenuMode) {
                inMenuMode = false
                if (wasLockedBeforeMenu) {
                    wasLockedBeforeMenu = false
                    setLocked(true)
                }
            } else if (_locked.value) {
                wasLockedBeforeMenu = true
                inMenuMode = true
                setLocked(false)
            }
        }
        if (down && !repeat && freshDown && engine.isInventoryMenuKey(code, meta, held)) {
            handleInventoryToggle()
        }
        engine.onKey(code, meta, down, repeat || (down && !freshDown), held)
    }

    private fun onMouseButton(ev: RawInput) {
        if (ev.code >= 0x118 || ev.value == 2) return
        val button = when (ev.code) {
            LinuxKeys.BTN_LEFT -> MouseButton.Left
            LinuxKeys.BTN_RIGHT -> MouseButton.Right
            LinuxKeys.BTN_MIDDLE -> MouseButton.Middle
            LinuxKeys.BTN_SIDE -> MouseButton.Side1
            LinuxKeys.BTN_EXTRA -> MouseButton.Side2
            else -> return
        }
        val down = ev.value != 0
        if (editing) {
            if (down) _editorKeys.tryEmit(KeyPress(KeyEvent.KEYCODE_UNKNOWN, meta, button))
            return
        }
        if (down) {
            onLastInput?.invoke(button.name)
            val now = SystemClock.uptimeMillis()
            val prev = synchronized(lastMouseButtonTimes) { lastMouseButtonTimes[button] ?: 0L }
            if (now - prev < 18L) return
            synchronized(lastMouseButtonTimes) { lastMouseButtonTimes[button] = now }
        }
        if (!controlsOn) return

        if (engine.isLockButton(button)) {
            if (down) toggleLock()
            return
        }
        // When Right Click / M4 / M5 is explicitly mapped, ALWAYS fire it at the keymap location!
        val allowUnlocked = button == MouseButton.Right || button == MouseButton.Side1 || button == MouseButton.Side2
        if (!_locked.value && !allowUnlocked) return
        engine.onMouseButton(button, down)
    }

    /** Relative motion from Android PointerCapture (handles BOTH 360° Look Mode AND native-feel Smooth K+M Cursor!). */
    fun onCapturedMove(dx: Float, dy: Float) {
        if (editing || !controlsOn) return
        mouseMoveCount++
        lastCapturedMoveTime = SystemClock.uptimeMillis()
        if (_locked.value) {
            engine.onMouseMove(dx, dy)
        } else {
            val w = engine.screenWidth.coerceAtLeast(1f)
            val h = engine.screenHeight.coerceAtLeast(1f)
            // Pure crisp 1:1 linear tracking — ZERO acceleration bump on batched/coalesced frames!
            val speed = engine.settings.cursorSpeed.coerceIn(0.4f, 4f)
            val nx = (cursorXVal + dx * speed).coerceIn(0f, w)
            val ny = (cursorYVal + dy * speed).coerceIn(0f, h)
            cursorXVal = nx
            cursorYVal = ny
            // Drive native GPU cursor sprite directly with ZERO StateFlow overhead!
            onCursorPos?.invoke(nx, ny)
            if (glowPendingDrag && !glowDragActive) {
                val slop = 14f * screenDensity
                val towardCenter = when (handleEdge) {
                    1 -> ny - glowDragStartY
                    2 -> nx - glowDragStartX
                    3 -> glowDragStartX - nx
                    else -> glowDragStartY - ny
                }
                val moved = kotlin.math.hypot(nx - glowDragStartX, ny - glowDragStartY)
                if (towardCenter >= slop) {
                    glowPendingDrag = false
                    glowDragActive = true
                } else if (moved >= slop) {
                    // User dragged sideways/away from edge -> pass drag straight through to the game!
                    glowPendingDrag = false
                    engine.cursorTouchDown(glowDragStartX, glowDragStartY)
                    engine.cursorTouchMove(nx, ny)
                    return
                } else {
                    return
                }
            }
            if (glowDragActive) {
                val dragDist = (170f * screenDensity).coerceAtLeast(160f)
                val progress = when (handleEdge) {
                    1 -> ((ny - glowDragStartY) / dragDist).coerceIn(0f, 1f)
                    2 -> ((nx - glowDragStartX) / dragDist).coerceIn(0f, 1f)
                    3 -> ((glowDragStartX - nx) / dragDist).coerceIn(0f, 1f)
                    else -> ((glowDragStartY - ny) / dragDist).coerceIn(0f, 1f)
                }
                glowLastProgress = progress
                onSheetDragProgress?.invoke(progress)
                return
            }
            engine.cursorTouchMove(nx, ny)
        }
    }

    /** Button click from Android PointerCapture (edge-triggered, zero debounce!). */
    fun onCapturedButton(button: MouseButton, down: Boolean) {
        if (editing) {
            if (down) _editorKeys.tryEmit(KeyPress(KeyEvent.KEYCODE_UNKNOWN, meta, button))
            return
        }
        if (down) onLastInput?.invoke(button.name)
        onVisualizerMouse?.invoke(button, down)
        if (!controlsOn) return

        if (engine.isLockButton(button)) {
            if (down) toggleLock()
            return
        }
        if (_locked.value) {
            engine.onMouseButton(button, down)
        } else {
            when (button) {
                MouseButton.Left -> {
                    val w = engine.screenWidth.coerceAtLeast(1f)
                    val h = engine.screenHeight.coerceAtLeast(1f)
                    val cx = cursorXVal
                    val cy = cursorYVal
                    val halfSpan = 68f * screenDensity
                    val depth = 24f * screenDensity
                    val inHandle = handleEnabled && when (handleEdge) {
                        1 -> cy <= depth && kotlin.math.abs(cx - w / 2f) <= halfSpan
                        2 -> cx <= depth && kotlin.math.abs(cy - h / 2f) <= halfSpan
                        3 -> cx >= w - depth && kotlin.math.abs(cy - h / 2f) <= halfSpan
                        else -> {
                            val bottomY = (h - handleBottomInsetPx).coerceAtLeast(depth)
                            cy in (bottomY - depth)..(bottomY + 12f * screenDensity) && kotlin.math.abs(cx - w / 2f) <= halfSpan
                        }
                    }
                    if (down && inHandle) {
                        // Wait for swipe slop before stealing input — plain clicks pass straight through to the game!
                        glowPendingDrag = true
                        glowDragActive = false
                        glowDragStartX = cx
                        glowDragStartY = cy
                        glowLastProgress = 0f
                        return
                    }
                    if (!down && glowPendingDrag) {
                        glowPendingDrag = false
                        val tx = glowDragStartX
                        val ty = glowDragStartY
                        onPassThroughTap?.invoke(tx, ty)
                        return
                    }
                    if (!down && glowDragActive) {
                        glowDragActive = false
                        val p = glowLastProgress
                        glowLastProgress = 0f
                        onSheetDragEnd?.invoke(p)
                        return
                    }
                    if (down) {
                        engine.cursorTouchDown(cx, cy)
                    } else {
                        engine.cursorTouchUp()
                        onAfterUnlockClick?.invoke()
                        // If user clicked Blockman GO's top-right Inventory/Shop X close button with the cursor,
                        // automatically restore Look Mode if it was ON before opening the menu!
                        if (inMenuMode && wasLockedBeforeMenu && cx >= w * 0.72f && cy <= h * 0.25f) {
                            inMenuMode = false
                            wasLockedBeforeMenu = false
                            onAutoRelockAfterCloseX?.invoke()
                        }
                    }
                }
                MouseButton.Right -> {
                    if (down) engine.cursorTouchDown(cursorXVal, cursorYVal)
                    else engine.cursorTouchUp()
                }
                else -> engine.onMouseButton(button, down)
            }
        }
    }

    private fun updateMeta(code: Int, down: Boolean) {
        val bit = when (code) {
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_ON
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_ON
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_ON
            else -> return
        }
        meta = if (down) meta or bit else meta and bit.inv()
    }
}
