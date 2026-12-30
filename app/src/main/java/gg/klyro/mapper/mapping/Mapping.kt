package gg.klyro.mapper.mapping

import android.view.KeyEvent

/** Control types that can be placed on the game screen. */
enum class MappingType {
    /** Key/button -> hold touch while pressed. */
    Button,

    /** Legacy repeat tap (disabled in BG-safe mode — never autoclicks). */
    RepeatTap,

    /** Four keys (default W A S D) -> 360° virtual movement joystick. */
    Dpad,

    /** Locked mouse -> drags on camera area (360° look). */
    Aim,

    /** Attack / Fire / Break block button (default left click). */
    FireButton,

    /** Key that locks/unlocks the mouse cursor (like BlueStacks / Sabiq AHK `~`). */
    MouseUnlock,

    /** Key that toggles an overlay control layer (e.g. Combat / Shop). */
    LayerSwitch,

    /** Mouse wheel cycles through a group of buttons in order (e.g. hotbar slots 1 -> 9). */
    WheelCycle,

    /** Resets every WheelCycle tracker back to slot 1 (default F8, from Sabiq AHK). */
    WheelReset,

    /** Single-shot, BG-safe multi-step macro (Tap / Swipe / Wait — no infinite loops or autoclicker). */
    Macro,
}

/** How a key triggers a button. */
enum class Trigger {
    /** Hold while pressed (default). */
    Press,
    /** Quick tap on release, if released before [MappingComponent.holdMs]. */
    Tap,
    /** Only presses after holding for [MappingComponent.holdMs]. */
    Hold,
    /** Quick tap on second press within 250 ms. */
    DoubleTap,
}

/** Mouse buttons that can be bound (including gaming mouse side buttons M4 / M5). */
enum class MouseButton { None, Left, Right, Middle, Side1, Side2, WheelUp, WheelDown }

/** Step types inside a BG-safe single-shot [MappingType.Macro]. */
enum class MacroStepType { Tap, Swipe, Wait }

/**
 * One step inside a BG-safe single-shot macro.
 * Coordinates [x]/[y]/[x2]/[y2] are **normalized (0.0 .. 1.0)** so macros automatically
 * adapt to every phone screen resolution and aspect ratio!
 */
data class MacroStep(
    val type: MacroStepType,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val x2: Float = 0.5f,
    val y2: Float = 0.5f,
    /** For Tap: touch hold duration (ms). For Swipe: swipe duration (ms). For Wait: pause (ms). */
    val durationMs: Int = when (type) {
        MacroStepType.Tap -> 40
        MacroStepType.Swipe -> 120
        MacroStepType.Wait -> 60
    },
    /** Delay after this step before running the next one (BG-safe floor: >= 25 ms). */
    val delayAfterMs: Int = MIN_MACRO_DELAY_MS,
)

/** Minimum enforced gap (ms) between macro steps so macros can never act as an autoclicker. */
const val MIN_MACRO_DELAY_MS = 25

/** Normalize left/right modifiers so Ctrl, Shift, and Alt work identically on both sides. */
fun normalizeKeyCode(code: Int): Int = when (code) {
    KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.KEYCODE_CTRL_LEFT
    KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.KEYCODE_SHIFT_LEFT
    KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.KEYCODE_ALT_LEFT
    KeyEvent.KEYCODE_META_RIGHT -> KeyEvent.KEYCODE_META_LEFT
    KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_ENTER
    else -> code
}

/**
 * What triggers a control: a key (optionally with Ctrl/Shift/Alt or a custom chord key like F9 + R)
 * or a mouse button (including Side1 / Side2 / Wheel).
 */
data class InputBinding(
    val keyCode: Int = KeyEvent.KEYCODE_UNKNOWN,
    val modifiers: Int = 0,
    val mouse: MouseButton = MouseButton.None,
    /** Optional held chord/leader key (normalized Android keyCode, e.g. KEYCODE_F9 for `F9 + R`). */
    val chordKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN,
) {
    val isSet: Boolean get() = keyCode != KeyEvent.KEYCODE_UNKNOWN || mouse != MouseButton.None

    fun matchesKey(code: Int, meta: Int, heldKeys: Set<Int> = emptySet()): Boolean {
        if (mouse != MouseButton.None || keyCode == KeyEvent.KEYCODE_UNKNOWN) return false
        val norm = normalizeKeyCode(code)
        val keyNorm = normalizeKeyCode(keyCode)

        // 1) Order-independent explicit chord combo (e.g. F9+R OR R+F9, Alt+R OR R+Alt!)
        if (chordKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
            val chordNorm = normalizeKeyCode(chordKeyCode)
            val aThenB = (norm == keyNorm && chordNorm in heldKeys)
            val bThenA = (norm == chordNorm && keyNorm in heldKeys)
            return aThenB || bThenA
        }

        // 2) Order-independent modifier combo (e.g. Alt+R OR R+Alt, Ctrl+E OR E+Ctrl!)
        if (modifiers != 0 && !isModifierKey(keyNorm)) {
            if (norm == keyNorm) {
                return (meta and MODIFIER_MASK) == modifiers
            }
            if (isModifierKey(norm) && keyNorm in heldKeys) {
                val expectedBit = when (norm) {
                    KeyEvent.KEYCODE_CTRL_LEFT -> KeyEvent.META_CTRL_ON
                    KeyEvent.KEYCODE_SHIFT_LEFT -> KeyEvent.META_SHIFT_ON
                    KeyEvent.KEYCODE_ALT_LEFT -> KeyEvent.META_ALT_ON
                    else -> 0
                }
                return expectedBit != 0 && (modifiers and expectedBit) != 0 && (meta and MODIFIER_MASK) == modifiers
            }
            return false
        }

        // 3) Single key binding
        if (keyNorm != norm) return false
        return modifiers == 0 || isModifierKey(code) || (meta and MODIFIER_MASK) == modifiers
    }

    companion object {
        val NONE = InputBinding()
        fun key(code: Int, modifiers: Int = 0, chordKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN): InputBinding {
            val norm = normalizeKeyCode(code)
            val chordNorm = if (chordKeyCode != KeyEvent.KEYCODE_UNKNOWN) normalizeKeyCode(chordKeyCode) else KeyEvent.KEYCODE_UNKNOWN
            val cleanMods = if (isModifierKey(norm)) 0 else modifiers and MODIFIER_MASK
            return InputBinding(keyCode = norm, modifiers = cleanMods, chordKeyCode = if (chordNorm == norm) KeyEvent.KEYCODE_UNKNOWN else chordNorm)
        }
        fun mouse(button: MouseButton) = InputBinding(mouse = button)
        const val MODIFIER_MASK = KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON or KeyEvent.META_ALT_ON
    }
}

/** Directional bindings for the virtual joystick (Dpad). */
data class DpadKeys(
    val up: InputBinding = InputBinding.key(KeyEvent.KEYCODE_W),
    val left: InputBinding = InputBinding.key(KeyEvent.KEYCODE_A),
    val down: InputBinding = InputBinding.key(KeyEvent.KEYCODE_S),
    val right: InputBinding = InputBinding.key(KeyEvent.KEYCODE_D),
) {
    fun all() = listOf(up, left, down, right)
}

/** Default diameter (dp) for each control type on screen. */
fun MappingType.defaultSizeDp(): Int = when (this) {
    MappingType.Dpad -> 112
    MappingType.Aim -> 52
    MappingType.Macro -> 40
    MappingType.WheelCycle -> 42
    MappingType.WheelReset -> 38
    else -> 38
}

/**
 * One mapped control on screen. [x]/[y] are top-left pixels on screen; [size] is diameter in pixels
 * (0 = default size for type). Touch happens at center.
 */
data class MappingComponent(
    val id: Int,
    val type: MappingType,
    val binding: InputBinding = InputBinding.NONE,
    /** Friendly name (e.g. "Buy Fireball", "Jump", "Slot 1"). Shown in editor and macro list. */
    val label: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val size: Float = 0f,
    /** Legacy interval field (kept for profile compatibility). */
    val intervalMs: Int = 80,
    /** Aim: horizontal mouse sensitivity. Dpad: joystick reach fraction (0.3-1.0). */
    val sensitivity: Float = 1.2f,
    val dpad: DpadKeys = DpadKeys(),
    /** Aim: vertical mouse sensitivity. */
    val sensitivityY: Float = 1.2f,
    /** Aim: release touch when mouse stops moving (false by default for smooth Minecraft-style look). */
    val releaseIdle: Boolean = false,
    /** Legacy rapid-fire flag (forced off in BG-safe mode). */
    val rapidFire: Boolean = false,
    /** Custom ring color (ARGB); 0 = default color for type. */
    val color: Long = 0L,
    /** Trigger behavior (for Tap/Button/FireButton). */
    val trigger: Trigger = Trigger.Press,
    /** Hold time (ms) for [Trigger.Tap] and [Trigger.Hold]. */
    val holdMs: Int = 300,
    /** Control layer: 0 = always active; 1-3 = active only on that layer. */
    val layer: Int = 0,
    /** LayerSwitch: target layer (1-3). */
    val targetLayer: Int = 1,
    /** WheelCycle: ordered list of button IDs to cycle through (hotbar slots 1..9). */
    val cycleIds: List<Int> = emptyList(),
    /** Macro: ordered list of BG-safe single-shot steps (normalized coordinates). */
    val macroSteps: List<MacroStep> = emptyList(),
) {
    /** Control still missing a required key binding. */
    val needsBinding: Boolean
        get() = when (type) {
            MappingType.Dpad -> dpad.all().any { !it.isSet }
            MappingType.Aim -> false
            MappingType.WheelCycle -> cycleIds.isEmpty()
            else -> !binding.isSet
        }
}

/** Complete immutable profile mapping. [refW]/[refH] record the screen size it was saved on so portrait/landscape and different phones auto-scale cleanly! */
data class HudMapping(
    val components: List<MappingComponent> = emptyList(),
    val refW: Float = 0f,
    val refH: Float = 0f,
) {
    /** Scales every control's center proportionally from ([refW], [refH]) to ([targetW], [targetH]), clamped safely on-screen. */
    fun scaledTo(targetW: Float, targetH: Float, density: Float): HudMapping {
        if (refW <= 1f || refH <= 1f || targetW <= 1f || targetH <= 1f) {
            return copy(refW = targetW, refH = targetH)
        }
        if (kotlin.math.abs(refW - targetW) < 2f && kotlin.math.abs(refH - targetH) < 2f) {
            return this
        }
        val sx = targetW / refW
        val sy = targetH / refH
        val scaled = components.map { c ->
            val sz = if (c.size > 0f) c.size else c.type.defaultSizeDp() * density
            val cx = (c.x + sz / 2f) * sx
            val cy = (c.y + sz / 2f) * sy
            c.copy(
                x = (cx - sz / 2f).coerceIn(0f, (targetW - sz).coerceAtLeast(0f)),
                y = (cy - sz / 2f).coerceIn(0f, (targetH - sz).coerceAtLeast(0f)),
            )
        }
        return copy(components = scaled, refW = targetW, refH = targetH)
    }

    private val nextId get() = (components.maxOfOrNull { it.id } ?: 0) + 1

    fun add(type: MappingType, x: Float = 0f, y: Float = 0f, label: String = ""): HudMapping {
        val base = MappingComponent(id = nextId, type = type, x = x, y = y, label = label)
        val c = when (type) {
            MappingType.Dpad -> base.copy(sensitivity = 1f)
            MappingType.Aim -> base.copy(binding = InputBinding.NONE, label = label.ifBlank { "View" })
            MappingType.MouseUnlock -> base.copy(binding = InputBinding.key(KeyEvent.KEYCODE_CTRL_LEFT), label = label.ifBlank { "Lock/Unlock" })
            MappingType.FireButton -> base.copy(binding = InputBinding.mouse(MouseButton.Left), label = label.ifBlank { "Attack" })
            MappingType.WheelReset -> base.copy(binding = InputBinding.key(KeyEvent.KEYCODE_F8), label = label.ifBlank { "Slot 1 Reset" })
            MappingType.Macro -> base.copy(
                label = label.ifBlank { "Macro" },
                color = 0xFFFFB703L,
                macroSteps = listOf(MacroStep(MacroStepType.Tap, 0.5f, 0.5f, durationMs = 45, delayAfterMs = 40)),
            )
            else -> base
        }
        return copy(components = components + c)
    }

    /** Duplicate a control, offset slightly and cleared of its key binding. */
    fun duplicate(id: Int, offsetPx: Float): HudMapping {
        val src = get(id) ?: return this
        val copyComp = src.copy(id = nextId, x = src.x + offsetPx, y = src.y + offsetPx, binding = InputBinding.NONE)
        return copy(components = components + copyComp)
    }

    fun remove(id: Int): HudMapping = copy(
        components = components
            .filterNot { it.id == id }
            .map { if (it.cycleIds.contains(id)) it.copy(cycleIds = it.cycleIds - id) else it },
    )

    fun update(id: Int, change: (MappingComponent) -> MappingComponent): HudMapping =
        copy(components = components.map { if (it.id == id) change(it) else it })

    operator fun get(id: Int): MappingComponent? = components.firstOrNull { it.id == id }
}
