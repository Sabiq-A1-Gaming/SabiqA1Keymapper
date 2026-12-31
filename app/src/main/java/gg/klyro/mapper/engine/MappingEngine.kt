package gg.klyro.mapper.engine

import android.os.SystemClock
import android.view.KeyEvent
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.mapping.ControlsSettings
import gg.klyro.mapper.mapping.HudMapping
import gg.klyro.mapper.mapping.MIN_MACRO_DELAY_MS
import gg.klyro.mapper.mapping.MacroStep
import gg.klyro.mapper.mapping.MacroStepType
import gg.klyro.mapper.mapping.MappingComponent
import gg.klyro.mapper.mapping.MappingType
import gg.klyro.mapper.mapping.MouseButton
import gg.klyro.mapper.mapping.Trigger
import gg.klyro.mapper.mapping.defaultSizeDp
import gg.klyro.mapper.mapping.normalizeKeyCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Sabiq A1 Keymapper Engine — transforms keyboard & mouse input into multi-touch events.
 *
 * BG-Safe guarantees:
 * - Macros execute **single-shot only** (no infinite loops, no autoclicker).
 * - Enforced minimum step delay floor ([MIN_MACRO_DELAY_MS] = 25 ms).
 * - Rapid-fire / repeat-tap autoclicking is disabled.
 * - WheelCycle stays in sync with manual hotbar key presses (just like Sabiq's AHK script).
 */
class MappingEngine(
    private val injector: TouchInjector,
    private val density: Float,
    @Volatile var screenWidth: Float = 1920f,
    @Volatile var screenHeight: Float = 1080f,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile var mapping: HudMapping = HudMapping()
        set(value) {
            releaseAll()
            cycleIndex.clear()
            field = value
        }

    @Volatile var settings: ControlsSettings = ControlsSettings()

    private val activeByKey = HashMap<Int, MutableList<Int>>()
    private val activeByMouse = HashMap<MouseButton, MutableList<Int>>()
    private val holdJobs = HashMap<Int, Job>()
    private val macroJobs = HashMap<Int, Job>()
    private val holding = HashSet<Int>()
    private val dpadPressed = HashMap<Int, MutableSet<Int>>()
    private val dpadDown = HashSet<Int>()
    private val dpadLastTarget = HashMap<Int, Pair<Float, Float>>()
    private var pulseFlip = false
    private var aimActive = false
    private var aimPointerId = 2002
    private var aimSlotToggle = false
    private var aimAnchorX = 0f
    private var aimAnchorY = 0f
    private var aimX = 0f
    private var aimY = 0f
    private var aimIdle: Job? = null
    /** Set after a click/macro in Look Mode so the next mouse move plants a fresh camera drag (fixes BG camera-freeze glitch). */
    @Volatile private var reanchorAim = false

    private fun sizePx(c: MappingComponent) = if (c.size > 0) c.size else c.type.defaultSizeDp() * density
    private fun cx(c: MappingComponent) = c.x + sizePx(c) / 2
    private fun cy(c: MappingComponent) = c.y + sizePx(c) / 2

    private fun pid(c: MappingComponent) = when (c.type) {
        MappingType.Dpad -> 1000 + c.id
        MappingType.Aim, MappingType.MouseUnlock -> 2000 + c.id
        MappingType.Macro -> 3000 + c.id
        else -> c.id
    }

    /** Check if a pressed key locks/unlocks the mouse cursor. */
    fun isLockKey(keyCode: Int, meta: Int, heldKeys: Set<Int> = emptySet()): Boolean {
        val norm = normalizeKeyCode(keyCode)
        // Global custom Look Mode shortcut from Settings overrides profile key when set!
        val globalLock = gg.klyro.mapper.mapping.Hotkeys.lockKey
        if (globalLock != 0) {
            return norm == normalizeKeyCode(globalLock)
        }
        val unlockControls = mapping.components.filter {
            it.type == MappingType.MouseUnlock &&
                it.binding.mouse == MouseButton.None &&
                it.binding.keyCode != KeyEvent.KEYCODE_UNKNOWN
        }
        if (unlockControls.isNotEmpty()) {
            return unlockControls.any { it.binding.matchesKey(keyCode, meta, heldKeys) }
        }
        val aimControls = mapping.components.filter {
            it.type == MappingType.Aim &&
                it.binding.mouse == MouseButton.None &&
                it.binding.keyCode != KeyEvent.KEYCODE_UNKNOWN
        }
        if (aimControls.isNotEmpty()) {
            return aimControls.any { it.binding.matchesKey(keyCode, meta, heldKeys) }
        }
        // Fallback: Ctrl locks/unlocks if user hasn't placed a MouseUnlock control.
        return norm == KeyEvent.KEYCODE_CTRL_LEFT
    }

    /** True if a key toggles an in-game menu like Inventory (E) or Shop (F9), for auto Look Mode off/on. */
    fun isInventoryMenuKey(keyCode: Int, meta: Int, heldKeys: Set<Int> = emptySet()): Boolean {
        val norm = normalizeKeyCode(keyCode)
        return mapping.components.any { c ->
            c.type == MappingType.Button &&
                c.binding.mouse == MouseButton.None &&
                c.binding.chordKeyCode == KeyEvent.KEYCODE_UNKNOWN &&
                c.binding.keyCode != KeyEvent.KEYCODE_UNKNOWN &&
                normalizeKeyCode(c.binding.keyCode) == norm &&
                c.binding.matchesKey(keyCode, meta, heldKeys) &&
                (c.label.contains("inv", ignoreCase = true) || c.label.contains("shop", ignoreCase = true))
        }
    }

    /** Virtual cursor touch injection (used in Unlocked Mode so raw mouse hover NEVER drops held keyboard keys!). */
    private var cursorPointerDown = false

    fun cursorTouchDown(x: Float, y: Float) {
        cursorPointerDown = true
        injector.down(CURSOR_POINTER_ID, x, y)
    }

    fun cursorTouchMove(x: Float, y: Float) {
        if (cursorPointerDown) injector.move(CURSOR_POINTER_ID, x, y)
    }

    fun cursorTouchUp() {
        if (cursorPointerDown) {
            cursorPointerDown = false
            injector.up(CURSOR_POINTER_ID)
        }
    }

    /** Clean single tap passed straight through the glow swipe zone to the game button underneath! */
    fun tapPassThrough(x: Float, y: Float) {
        scope.launch {
            injector.down(PASSTHROUGH_POINTER_ID, x, y)
            delay(42)
            injector.up(PASSTHROUGH_POINTER_ID)
        }
    }

    fun isLockButton(button: MouseButton): Boolean =
        button != MouseButton.Left && mapping.components.any {
            it.type == MappingType.MouseUnlock && it.binding.mouse == button
        }

    fun unlockPoint(): Pair<Float, Float>? =
        mapping.components.firstOrNull { it.type == MappingType.MouseUnlock }?.let { cx(it) to cy(it) }

    // ---------- Layers ----------
    private val _layer = MutableStateFlow(0)
    val activeLayer: StateFlow<Int> = _layer

    private fun visible(c: MappingComponent) = c.layer == 0 || c.layer == _layer.value

    private fun switchLayer(target: Int) {
        releaseAll()
        _layer.value = if (_layer.value == target) 0 else target
    }

    // ---------- Trigger helpers ----------
    private val keyDownAt = HashMap<Int, Long>()
    private val lastTapAt = HashMap<Int, Long>()

    private fun quickTap(c: MappingComponent) {
        scope.launch {
            injector.down(pid(c), cx(c), cy(c))
            delay(50) // 50ms reliably registers across 30-60fps game frames
            injector.up(pid(c))
        }
    }

    /** Queued hotbar scroll worker so EVERY physical notch taps cleanly in order (0 skipped, 0 lag!). */
    private val scrollTapQueue = java.util.concurrent.ConcurrentLinkedQueue<MappingComponent>()
    private var scrollWorkerJob: Job? = null

    private fun clearScrollQueue() {
        scrollTapQueue.clear()
    }

    private fun quickScrollTap(c: MappingComponent) {
        // Keep queue bounded so wild free-spin bursts stay snappy and never lag behind
        while (scrollTapQueue.size >= 8) scrollTapQueue.poll()
        scrollTapQueue.offer(c)
        if (scrollWorkerJob?.isActive == true) return
        scrollWorkerJob = scope.launch {
            while (true) {
                val target = scrollTapQueue.poll() ?: break
                val targetPid = pid(target)
                try {
                    injector.down(targetPid, cx(target), cy(target))
                    // 38ms hold registers cleanly on every 30-60fps game frame without skipping!
                    delay(38)
                } finally {
                    injector.up(targetPid)
                }
                // 22ms gap between queued notches prevents back-to-back taps merging in Blockman GO!
                if (scrollTapQueue.isNotEmpty()) delay(22)
            }
        }
    }

    // ---------- BG-Safe Single-Shot Macro Runner ----------

    /** Executes one single-shot macro sequence with BG-safe minimum step delays. */
    fun runMacro(c: MappingComponent) {
        if (c.macroSteps.isEmpty()) return
        val pointerId = pid(c)
        macroJobs.remove(c.id)?.cancel()
        macroJobs[c.id] = scope.launch {
            try {
                for (step in c.macroSteps) {
                    if (!isActive) break
                    executeMacroStep(pointerId, step)
                    val gap = step.delayAfterMs.coerceIn(MIN_MACRO_DELAY_MS, 5000).toLong()
                    if (step.type != MacroStepType.Wait) {
                        delay(gap)
                    }
                }
            } finally {
                injector.up(pointerId)
            }
        }
    }

    /** Convenience method for testing a macro right from the overlay editor. */
    fun runMacroPreview(steps: List<MacroStep>, previewId: Int = 4999) {
        if (steps.isEmpty()) return
        macroJobs.remove(previewId)?.cancel()
        macroJobs[previewId] = scope.launch {
            try {
                for (step in steps) {
                    if (!isActive) break
                    executeMacroStep(previewId, step)
                    if (step.type != MacroStepType.Wait) {
                        delay(step.delayAfterMs.coerceIn(MIN_MACRO_DELAY_MS, 5000).toLong())
                    }
                }
            } finally {
                injector.up(previewId)
            }
        }
    }

    private suspend fun executeMacroStep(pointerId: Int, step: MacroStep) {
        val w = screenWidth.coerceAtLeast(1f)
        val h = screenHeight.coerceAtLeast(1f)
        when (step.type) {
            MacroStepType.Wait -> {
                delay(step.durationMs.coerceIn(MIN_MACRO_DELAY_MS, 10000).toLong())
            }
            MacroStepType.Tap -> {
                val tx = (step.x.coerceIn(0f, 1f) * w)
                val ty = (step.y.coerceIn(0f, 1f) * h)
                injector.down(pointerId, tx, ty)
                delay(step.durationMs.coerceIn(MIN_MACRO_DELAY_MS, 2000).toLong())
                injector.up(pointerId)
            }
            MacroStepType.Swipe -> {
                val x1 = step.x.coerceIn(0f, 1f) * w
                val y1 = step.y.coerceIn(0f, 1f) * h
                val x2 = step.x2.coerceIn(0f, 1f) * w
                val y2 = step.y2.coerceIn(0f, 1f) * h
                val dur = step.durationMs.coerceIn(40, 3000)
                val steps = (dur / 16).coerceIn(4, 24)
                val stepDelay = (dur / steps).toLong().coerceAtLeast(8L)
                injector.down(pointerId, x1, y1)
                for (i in 1..steps) {
                    delay(stepDelay)
                    val t = i.toFloat() / steps.toFloat()
                    injector.move(pointerId, x1 + (x2 - x1) * t, y1 + (y2 - y1) * t)
                }
                delay(16)
                injector.up(pointerId)
            }
        }
    }

    // ---------- WheelCycle + Hotbar Sync (matches Sabiq AHK) ----------
    private val cycleIndex = HashMap<Int, Int>()
    private var lastWheelCycleAt = 0L
    private var lastWheelDir = 0

    /** Smooth vertical swipe inside Inventory/Shop UI so normal scrolling works while PointerCapture is active. */
    fun onMenuScroll(x: Float, y: Float, dir: Int) {
        if (dir == 0) return
        val h = screenHeight.coerceAtLeast(1f)
        val dist = (h * 0.14f).coerceIn(90f, 220f)
        val startY = y.coerceIn(dist * 0.6f, h - dist * 0.6f)
        // Wheel up (+1) scrolls list upward (finger drags down); wheel down (-1) drags finger up.
        val endY = (if (dir > 0) startY + dist else startY - dist).coerceIn(20f, h - 20f)
        val scrollPid = 7998
        scope.launch {
            val steps = 5
            injector.down(scrollPid, x, startY)
            for (i in 1..steps) {
                delay(12)
                val t = i.toFloat() / steps.toFloat()
                injector.move(scrollPid, x, startY + (endY - startY) * t)
            }
            delay(10)
            injector.up(scrollPid)
        }
    }

    /** Syncs every WheelCycle containing [buttonId] so scroll wheel always moves from current slot. */
    private fun syncWheelCyclesForButton(buttonId: Int) {
        clearScrollQueue()
        mapping.components.forEach { cyc ->
            if (cyc.type == MappingType.WheelCycle) {
                val idx = cyc.cycleIds.indexOf(buttonId)
                if (idx >= 0) cycleIndex[cyc.id] = idx
            }
        }
    }

    /** Resets all WheelCycle slot trackers back to index 0 (slot 1), matching F8 in Sabiq AHK. */
    private fun resetWheelCycles() {
        mapping.components.forEach { cyc ->
            if (cyc.type == MappingType.WheelCycle) {
                cycleIndex[cyc.id] = 0
                val firstTarget = cyc.cycleIds.firstOrNull()?.let { mapping[it] }
                if (firstTarget != null && visible(firstTarget)) {
                    quickTap(firstTarget)
                }
            }
        }
    }

    /** Mouse wheel: +1 = forward/up, -1 = backward/down. Snappy, instant 1-slot hotbar cycling! */
    @Synchronized
    fun onWheel(dir: Int) {
        if (dir == 0) return
        val now = SystemClock.uptimeMillis()
        // Dedup is handled cleanly in InputRouter (with fractional wheel accumulation); guard only tiny glitches here.
        val minGap = if (dir == lastWheelDir) 35L else 20L
        if (now - lastWheelCycleAt < minGap) return
        lastWheelCycleAt = now
        lastWheelDir = dir

        val button = if (dir > 0) MouseButton.WheelUp else MouseButton.WheelDown
        val directBound = mapping.components.filter {
            visible(it) && it.binding.mouse == button && it.type in TAP_TYPES
        }
        directBound.forEach {
            syncWheelCyclesForButton(it.id)
            quickScrollTap(it)
        }
        // Only cycle WheelCycle if no direct WheelUp/WheelDown button already handled this notch!
        if (directBound.isEmpty()) {
            mapping.components
                .filter { visible(it) && it.type == MappingType.WheelCycle && it.cycleIds.isNotEmpty() }
                .forEach { cyc ->
                    val targets = cyc.cycleIds.mapNotNull { mapping[it] }
                    if (targets.isEmpty()) return@forEach
                    val cur = cycleIndex[cyc.id] ?: 0
                    // Match Sabiq's AHK: WheelUp goes to previous slot (-1), WheelDown goes to next slot (+1)
                    val step = if (dir > 0) -1 else 1
                    val next = Math.floorMod(cur + step, targets.size)
                    cycleIndex[cyc.id] = next
                    quickScrollTap(targets[next])
                }
        }
    }

    // ---------- Key & Mouse Handling ----------

    private fun triggerDown(c: MappingComponent) {
        syncWheelCyclesForButton(c.id)
        when (c.type) {
            MappingType.Macro -> runMacro(c)
            MappingType.WheelReset -> { clearScrollQueue(); resetWheelCycles() }
            else -> when (c.trigger) {
                Trigger.Press -> press(c)
                Trigger.Tap -> keyDownAt[c.id] = SystemClock.uptimeMillis()
                Trigger.Hold -> {
                    holdJobs.remove(c.id)?.cancel()
                    holdJobs[c.id] = scope.launch {
                        delay(c.holdMs.toLong().coerceIn(100, 2000))
                        synchronized(this@MappingEngine) { holding.add(c.id); press(c) }
                    }
                }
                Trigger.DoubleTap -> {
                    val now = SystemClock.uptimeMillis()
                    val last = lastTapAt[c.id] ?: 0L
                    if (now - last < 250) {
                        lastTapAt.remove(c.id)
                        quickTap(c)
                    } else {
                        lastTapAt[c.id] = now
                    }
                }
            }
        }
    }

    private fun triggerUp(c: MappingComponent) {
        when (c.type) {
            MappingType.Macro, MappingType.WheelReset -> Unit // single-shot macros finish safely on their own
            else -> when (c.trigger) {
                Trigger.Press -> release(c)
                Trigger.Tap -> {
                    val at = keyDownAt.remove(c.id) ?: return
                    if (SystemClock.uptimeMillis() - at < c.holdMs) quickTap(c)
                }
                Trigger.Hold -> {
                    holdJobs.remove(c.id)?.cancel()
                    if (holding.remove(c.id)) release(c)
                }
                Trigger.DoubleTap -> Unit
            }
        }
    }

    /** Keyboard press/release. Returns true if consumed by the active profile. */
    @Synchronized
    fun onKey(keyCode: Int, meta: Int, down: Boolean, repeat: Boolean, heldKeys: Set<Int> = emptySet()): Boolean {
        val norm = normalizeKeyCode(keyCode)
        if (down) {
            if (repeat) return activeByKey.containsKey(norm) || dpadUses(keyCode, meta, heldKeys)
            val vis = mapping.components.filter { visible(it) }

            // 1) Check combo/chord bindings first (e.g. Alt+R / R+Alt, F9+E / E+F9) so they take priority over single keys!
            val chordMatches = vis.filter {
                (it.binding.chordKeyCode != KeyEvent.KEYCODE_UNKNOWN || it.binding.modifiers != 0) &&
                    it.binding.matchesKey(keyCode, meta, heldKeys) &&
                    it.type in ACTION_TYPES
            }
            if (chordMatches.isNotEmpty()) {
                chordMatches.forEach { c ->
                    triggerDown(c)
                    activeByKey.getOrPut(norm) { mutableListOf() }.add(c.id)
                }
                return true
            }

            // 2) Plain key / modifier bindings
            var used = false
            vis.forEach { c ->
                when (c.type) {
                    MappingType.Button, MappingType.RepeatTap, MappingType.FireButton,
                    MappingType.Macro, MappingType.WheelReset -> {
                        if (c.binding.chordKeyCode == KeyEvent.KEYCODE_UNKNOWN &&
                            c.binding.modifiers == 0 &&
                            c.binding.matchesKey(keyCode, meta, heldKeys)
                        ) {
                            used = true
                            triggerDown(c)
                            activeByKey.getOrPut(norm) { mutableListOf() }.add(c.id)
                        }
                    }
                    MappingType.LayerSwitch -> {
                        if (c.binding.matchesKey(keyCode, meta, heldKeys)) {
                            switchLayer(c.targetLayer)
                            return true
                        }
                    }
                    MappingType.Dpad -> c.dpad.all().forEachIndexed { dir, b ->
                        if (b.matchesKey(keyCode, meta, heldKeys)) {
                            used = true
                            dpadPressed.getOrPut(c.id) { mutableSetOf() }.add(dir)
                            activeByKey.getOrPut(norm) { mutableListOf() }.add(-(c.id * 10 + dir) - 1)
                            updateDpad(c)
                        }
                    }
                    MappingType.WheelCycle, MappingType.Aim, MappingType.MouseUnlock -> Unit
                }
            }
            return used
        }

        val ids = activeByKey.remove(norm) ?: return false
        ids.forEach { token ->
            if (token >= 0) {
                mapping[token]?.let { triggerUp(it) }
            } else {
                val v = -(token + 1)
                val id = v / 10
                val dir = v % 10
                dpadPressed[id]?.remove(dir)
                mapping[id]?.let { updateDpad(it) }
            }
        }
        return true
    }

    private fun dpadUses(keyCode: Int, meta: Int, heldKeys: Set<Int>) =
        mapping.components.any { it.type == MappingType.Dpad && it.dpad.all().any { b -> b.matchesKey(keyCode, meta, heldKeys) } }

    /** True if [keyCode] is used as either half of any mapped combo/chord binding in the active layer. */
    fun isComboPartnerKey(keyCode: Int): Boolean {
        val norm = normalizeKeyCode(keyCode)
        return mapping.components.any { c ->
            visible(c) && (
                (c.binding.chordKeyCode != KeyEvent.KEYCODE_UNKNOWN &&
                    (normalizeKeyCode(c.binding.chordKeyCode) == norm || normalizeKeyCode(c.binding.keyCode) == norm)) ||
                    (c.binding.modifiers != 0 && normalizeKeyCode(c.binding.keyCode) == norm)
                )
        }
    }

    /** Mouse button click (while mouse is locked). */
    @Synchronized
    fun onMouseButton(button: MouseButton, down: Boolean) {
        if (down) {
            val matched = mapping.components.filter {
                visible(it) && it.binding.mouse == button && it.type in ACTION_TYPES
            }
            val targets = if (matched.isNotEmpty()) matched
            else if (button == MouseButton.Left) mapping.components.filter { it.type == MappingType.FireButton }
            else emptyList()
            targets.forEach { c ->
                syncWheelCyclesForButton(c.id)
                if (c.type == MappingType.Macro) {
                    runMacro(c)
                    // Macros tap UI buttons, so refresh aim drag afterwards to prevent BG camera freeze.
                    reanchorAim = true
                } else if (c.type == MappingType.WheelReset) resetWheelCycles()
                else press(c)
                activeByMouse.getOrPut(button) { mutableListOf() }.add(c.id)
            }
            // BG Glitch workaround: clicking while aim finger is down can lock BG onto the wrong touch slot.
            // Lifting aim cleanly on click press lets the very next mouse move start a fresh camera drag!
            if (aimActive && (button == MouseButton.Left || button == MouseButton.Right)) {
                injector.up(aimPointerId)
                aimActive = false
                aimIdle?.cancel()
                reanchorAim = true
            }
        } else {
            activeByMouse.remove(button)?.forEach { id ->
                mapping[id]?.let {
                    if (it.type != MappingType.Macro && it.type != MappingType.WheelReset) release(it)
                }
            }
            // BG Glitch workaround: force a clean fresh camera drag on the next mouse move after releasing a click.
            if (button == MouseButton.Left || button == MouseButton.Right) {
                if (aimActive) {
                    injector.up(aimPointerId)
                    aimActive = false
                    aimIdle?.cancel()
                }
                reanchorAim = true
            }
        }
    }

    /** BG-safe press: always single touch hold (never rapid-fire / autoclicker). */
    private fun press(c: MappingComponent) {
        injector.down(pid(c), cx(c), cy(c))
    }

    private fun release(c: MappingComponent) {
        injector.up(pid(c))
    }

    private fun updateDpad(c: MappingComponent) {
        val dirs = dpadPressed[c.id].orEmpty()
        var dx = 0f
        var dy = 0f
        if (0 in dirs) dy -= 1
        if (1 in dirs) dx -= 1
        if (2 in dirs) dy += 1
        if (3 in dirs) dx += 1
        val id = pid(c)
        if (dx == 0f && dy == 0f) {
            dpadLastTarget.remove(c.id)
            if (dpadDown.remove(c.id)) injector.up(id)
            return
        }
        val len = hypot(dx, dy)
        val reach = sizePx(c) / 2 * c.sensitivity.coerceIn(0.3f, 1f)
        // CRITICAL FIX for 1-second Back (S) key delay:
        // Clamp joystick touch target safely clear of Android 15's bottom/side edge-gesture hold zone
        // (which waits ~1s to decide if a touch near y = screenHeight is a system gesture!).
        val edgePad = 18f * density
        val safeCx = cx(c).coerceIn(edgePad, (screenWidth - edgePad).coerceAtLeast(edgePad))
        val safeCy = cy(c).coerceIn(edgePad, (screenHeight - edgePad).coerceAtLeast(edgePad))
        val tx = (cx(c) + dx / len * reach).coerceIn(edgePad, (screenWidth - edgePad).coerceAtLeast(edgePad))
        val ty = (cy(c) + dy / len * reach).coerceIn(edgePad, (screenHeight - edgePad).coerceAtLeast(edgePad))
        dpadLastTarget[c.id] = tx to ty
        if (dpadDown.add(c.id)) {
            // Single atomic flushed packet: DOWN + MOVE instantly with zero queue gap!
            injector.aimHandoff(id, id, safeCx, safeCy, tx, ty)
        } else {
            injector.move(id, tx, ty)
        }
    }

    /** Tiny sub-pixel keep-alive pulse so moving Android's original hardware cursor never stalls held keyboard touches! */
    @Synchronized
    fun pulseHeldTouches() {
        if (dpadDown.isEmpty() && activeByKey.isEmpty()) return
        pulseFlip = !pulseFlip
        val jitter = if (pulseFlip) 0.35f else -0.35f
        for (dpadId in dpadDown) {
            val comp = mapping[dpadId] ?: continue
            val pos = dpadLastTarget[dpadId] ?: continue
            injector.move(pid(comp), pos.first + jitter, pos.second)
        }
        for (tokens in activeByKey.values) {
            for (token in tokens) {
                if (token >= 0) {
                    val comp = mapping[token] ?: continue
                    if (comp.type == MappingType.Button || comp.type == MappingType.FireButton) {
                        injector.move(pid(comp), cx(comp) + jitter, cy(comp))
                    }
                }
            }
        }
    }

    /** Re-asserts held touches cleanly if focus briefly blipped while using the original hardware cursor. */
    @Synchronized
    fun reassertHeldTouches() {
        for (dpadId in dpadDown) {
            val comp = mapping[dpadId] ?: continue
            val pos = dpadLastTarget[dpadId] ?: continue
            injector.aimWrap(pid(comp), cx(comp), cy(comp), pos.first, pos.second)
        }
    }

    /** Finds an open camera anchor point clear of mapped buttons so Blockman GO never eats the drag as a click. */
    private fun safeAimAnchor(rawX: Float, rawY: Float, minX: Float, maxX: Float, minY: Float, maxY: Float): Pair<Float, Float> {
        var ax = rawX.coerceIn(minX, maxX)
        var ay = rawY.coerceIn(minY, maxY)
        val blockers = mapping.components.filter {
            it.type == MappingType.Button || it.type == MappingType.FireButton ||
                it.type == MappingType.Macro || it.type == MappingType.RepeatTap
        }
        val isBlocked: (Float, Float) -> Boolean = { px, py ->
            blockers.any { b ->
                val r = sizePx(b) / 2f + 16f * density
                hypot(px - cx(b), py - cy(b)) < r
            }
        }
        if (!isBlocked(ax, ay)) return ax to ay
        val candidates = listOf(
            screenWidth * 0.56f to screenHeight * 0.42f,
            screenWidth * 0.65f to screenHeight * 0.35f,
            screenWidth * 0.46f to screenHeight * 0.38f,
            screenWidth * 0.72f to screenHeight * 0.50f,
            screenWidth * 0.52f to screenHeight * 0.28f,
        )
        for ((tx, ty) in candidates) {
            val cpx = tx.coerceIn(minX, maxX)
            val cpy = ty.coerceIn(minY, maxY)
            if (!isBlocked(cpx, cpy)) return cpx to cpy
        }
        return ax to ay
    }

    /**
     * High-speed Minecraft-smooth 360° camera look (dual-pointer handoff + generous centered zone + directional offset):
     * - Large centered safe box (never hits edges/notches/nav bar/joystick) means ~3-5x FEWER handoffs even on fast flicks!
     * - When handing off at a boundary, starts the NEW pointer ID (`2002 <-> 2003`) on the OPPOSITE side of center
     *   for maximum continuous runway in the same turn direction, and clamps single-frame spikes so one flick can
     *   NEVER trigger back-to-back handoff storms!
     */
    @Synchronized
    fun onMouseMove(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val aim = mapping.components.firstOrNull { it.type == MappingType.Aim }
            ?: mapping.components.firstOrNull { it.type == MappingType.MouseUnlock }
        val rawCenterX = aim?.let { cx(it) } ?: (screenWidth * 0.62f)
        val rawCenterY = aim?.let { cy(it) } ?: (screenHeight * 0.44f)
        val margin = 20f * density
        val safeMinX = (screenWidth * 0.28f).coerceAtLeast(margin)
        val safeMaxX = (screenWidth - margin).coerceAtLeast(safeMinX + 260f)
        val safeMinY = margin
        val safeMaxY = (screenHeight - margin).coerceAtLeast(safeMinY + 180f)

        // Generous centered virtual trackpad box inside safe open camera zone
        val boxHalfW = ((safeMaxX - safeMinX) * 0.47f).coerceAtLeast(140f * density)
        val boxHalfH = ((safeMaxY - safeMinY) * 0.45f).coerceAtLeast(95f * density)
        val midX = (safeMinX + safeMaxX) * 0.5f
        val midY = (safeMinY + safeMaxY) * 0.5f

        val sensX = (aim?.sensitivity ?: 1.25f) * settings.mouseSensitivity
        val sensY = (aim?.sensitivityY ?: 1.25f) * settings.mouseSensitivity

        if (reanchorAim && aimActive) {
            injector.up(aimPointerId)
            aimActive = false
        }
        if (!aimActive) {
            val (ax, ay) = safeAimAnchor(
                rawCenterX.coerceIn(midX - boxHalfW * 0.25f, midX + boxHalfW * 0.25f),
                rawCenterY.coerceIn(midY - boxHalfH * 0.25f, midY + boxHalfH * 0.25f),
                safeMinX + 24f * density,
                safeMaxX - 24f * density,
                safeMinY + 24f * density,
                safeMaxY - 24f * density,
            )
            aimSlotToggle = !aimSlotToggle
            aimPointerId = if (aimSlotToggle) AIM_ID_A else AIM_ID_B
            aimAnchorX = ax
            aimAnchorY = ay
            aimX = ax
            aimY = ay
            reanchorAim = false
            injector.down(aimPointerId, aimX, aimY)
            aimActive = true
        }

        // Clamp single-frame delta to prevent handoff storms on ultra-high-speed flicks
        val maxStepX = boxHalfW * 0.85f
        val maxStepY = boxHalfH * 0.85f
        val totalDx = (dx * sensX).coerceIn(-maxStepX, maxStepX)
        val totalDy = (dy * sensY).coerceIn(-maxStepY, maxStepY)
        val targetX = aimX + totalDx
        val targetY = aimY + totalDy

        val minX = safeMinX
        val maxX = safeMaxX
        val minY = safeMinY
        val maxY = safeMaxY

        if (targetX <= minX || targetX >= maxX || targetY <= minY || targetY >= maxY) {
            val oldId = aimPointerId
            aimSlotToggle = !aimSlotToggle
            val newId = if (aimSlotToggle) AIM_ID_A else AIM_ID_B
            aimPointerId = newId
            // Full-runway directional start: jump to opposite edge of the safe zone for ~1600px continuous spin!
            val pad = 28f * density
            val startX = when {
                targetX >= maxX -> (minX + pad).coerceIn(minX, maxX)
                targetX <= minX -> (maxX - pad).coerceIn(minX, maxX)
                else -> midX
            }
            val startY = when {
                targetY >= maxY -> (minY + pad).coerceIn(minY, maxY)
                targetY <= minY -> (maxY - pad).coerceIn(minY, maxY)
                else -> midY
            }
            aimX = (startX + totalDx).coerceIn(minX, maxX)
            aimY = (startY + totalDy).coerceIn(minY, maxY)
            // Single atomic velocity-ramped handoff: UP(oldId) + DOWN(newId) + 3x MOVE ramp!
            injector.aimHandoff(oldId, newId, startX, startY, aimX, aimY)
        } else {
            aimX = targetX
            aimY = targetY
            injector.move(aimPointerId, aimX, aimY)
        }

        aimIdle?.cancel()
        if (aim?.releaseIdle == true) {
            aimIdle = scope.launch {
                delay(AIM_IDLE_MS)
                releaseAim()
            }
        }
    }

    @Synchronized
    private fun releaseAim() {
        if (!aimActive) return
        injector.up(aimPointerId)
        aimActive = false
    }

    /** Releases only aim drag and mouse buttons (keeps held WASD/keyboard keys alive!). */
    @Synchronized
    fun releaseMouseAndAim() {
        activeByMouse.values.flatten().forEach { id ->
            mapping[id]?.let { injector.up(pid(it)) }
        }
        activeByMouse.clear()
        if (aimActive) injector.up(aimPointerId)
        aimActive = false
        aimIdle?.cancel()
        cursorTouchUp()
    }

    /** Release all held touches and cancel running jobs. */
    @Synchronized
    fun releaseAll() {
        holdJobs.values.forEach { it.cancel() }
        holdJobs.clear()
        macroJobs.values.forEach { it.cancel() }
        macroJobs.clear()
        holding.clear()
        keyDownAt.clear()
        activeByKey.clear()
        activeByMouse.clear()
        dpadPressed.clear()
        dpadDown.clear()
        dpadLastTarget.clear()
        if (aimActive) injector.up(aimPointerId)
        aimActive = false
        aimIdle?.cancel()
        injector.releaseAll()
    }

    fun usesMouseButtons(): Boolean = mapping.components.any { it.binding.mouse != MouseButton.None }

    private companion object {
        const val AIM_IDLE_MS = 2500L
        const val AIM_ID_A = 2002
        const val AIM_ID_B = 2003
        const val CURSOR_POINTER_ID = 7999
        const val PASSTHROUGH_POINTER_ID = 7997
        val TAP_TYPES = setOf(MappingType.Button, MappingType.RepeatTap, MappingType.FireButton)
        val ACTION_TYPES = setOf(
            MappingType.Button,
            MappingType.RepeatTap,
            MappingType.FireButton,
            MappingType.Macro,
            MappingType.WheelReset,
        )
    }
}
