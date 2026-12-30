package gg.klyro.mapper.mapping

import android.view.KeyEvent
import org.json.JSONObject

/**
 * Parses BlueStacks `.cfg` control schemes into Sabiq A1 Keymapper profiles!
 *
 * - Converts `%` coordinates (0..100) into exact phone pixels (for buttons) and normalized (0..1) steps (for macros).
 * - Safely converts BlueStacks `Script` macros (including `tap`, `swipe`, `wait`) into BG-safe single-shot sequences.
 * - Converts `loop ... loopEnd` / `onRelease` / `abort` into ONE safe single-purchase pass so macros never act as an autoclicker.
 * - Converts `TapRepeat` (autoclickers) into a safe single `Tap` button.
 * - Supports BlueStacks chord syntax like `"F9 + R"`.
 */
object BlueStacksImporter {

    fun isBlueStacksCfg(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"ControlSchemes\"") && trimmed.contains("\"GameControls\"")
    }

    fun parse(raw: String, screenWidth: Float, screenHeight: Float, density: Float): Profile? = runCatching {
        val w = maxOf(screenWidth, screenHeight).coerceAtLeast(1f)
        val h = minOf(screenWidth, screenHeight).coerceAtLeast(1f)
        val root = JSONObject(raw)
        val schemes = root.optJSONArray("ControlSchemes") ?: return null
        if (schemes.length() == 0) return null
        val scheme = schemes.getJSONObject(0)
        val name = scheme.optString("Name", "Imported BlueStacks").take(40)
        val controls = scheme.optJSONArray("GameControls") ?: return null

        val out = mutableListOf<MappingComponent>()
        var nextId = 1

        // Collect W/A/S/D if present to combine them into a clean 360° Dpad
        val wasd = mutableMapOf<String, Pair<Float, Float>>()

        for (i in 0 until controls.length()) {
            val o = controls.optJSONObject(i) ?: continue
            val type = o.optString("Type")
            val xPct = o.optDouble("X", 50.0).toFloat()
            val yPct = o.optDouble("Y", 50.0).toFloat()
            val keyStr = o.optString("Key").trim()

            if (type == "Tap" && keyStr in setOf("W", "A", "S", "D")) {
                wasd[keyStr] = xPct to yPct
                continue
            }

            val binding = parseKeyString(keyStr)
            when (type) {
                "Tap", "TapRepeat" -> {
                    val px = 38f * density
                    val cx = (xPct / 100f) * w - px / 2f
                    val cy = (yPct / 100f) * h - px / 2f
                    val lbl = if (type == "TapRepeat") "${keyLabelFromStr(keyStr)} (1x)" else keyLabelFromStr(keyStr)
                    out.add(
                        MappingComponent(
                            id = nextId++,
                            type = MappingType.Button,
                            binding = binding,
                            label = lbl.take(24),
                            x = cx.coerceIn(0f, (w - px).coerceAtLeast(0f)),
                            y = cy.coerceIn(0f, (h - px).coerceAtLeast(0f)),
                            size = px,
                        ),
                    )
                }
                "Script" -> {
                    val cmds = o.optJSONArray("Commands") ?: continue
                    val lines = List(cmds.length()) { cmds.optString(it) }
                    val (macroLabel, steps) = parseScriptCommands(lines)
                    if (steps.isEmpty()) continue
                    val px = 40f * density
                    val cx = (xPct / 100f) * w - px / 2f
                    val cy = (yPct / 100f) * h - px / 2f
                    out.add(
                        MappingComponent(
                            id = nextId++,
                            type = MappingType.Macro,
                            binding = binding,
                            label = macroLabel.ifBlank { "Macro ${nextId - 1}" }.take(24),
                            x = cx.coerceIn(0f, (w - px).coerceAtLeast(0f)),
                            y = cy.coerceIn(0f, (h - px).coerceAtLeast(0f)),
                            size = px,
                            color = 0xFFFFB703L,
                            macroSteps = steps,
                        ),
                    )
                }
            }
        }

        // Build unified 360° Dpad if WASD controls were found
        if (wasd.isNotEmpty()) {
            val avgX = wasd.values.map { it.first }.average().toFloat() / 100f
            val avgY = wasd.values.map { it.second }.average().toFloat() / 100f
            val px = 114f * density
            out.add(
                0,
                MappingComponent(
                    id = nextId++,
                    type = MappingType.Dpad,
                    label = "Move (WASD)",
                    x = (avgX * w - px / 2f).coerceIn(0f, (w - px).coerceAtLeast(0f)),
                    y = (avgY * h - px / 2f).coerceIn(0f, (h - px).coerceAtLeast(0f)),
                    size = px,
                    sensitivity = 1f,
                ),
            )
        }

        // Add default Aim & Lock/Unlock controls if absent
        val aimPx = 52f * density
        out.add(
            MappingComponent(
                id = nextId++,
                type = MappingType.Aim,
                label = "View",
                x = (0.64f * w - aimPx / 2f).coerceIn(0f, w - aimPx),
                y = (0.42f * h - aimPx / 2f).coerceIn(0f, h - aimPx),
                size = aimPx,
                sensitivity = 1.25f,
                sensitivityY = 1.25f,
            ),
        )
        val lockPx = 40f * density
        out.add(
            MappingComponent(
                id = nextId++,
                type = MappingType.MouseUnlock,
                binding = InputBinding.key(KeyEvent.KEYCODE_CTRL_LEFT),
                label = "Look Mode",
                x = (0.50f * w - lockPx / 2f).coerceIn(0f, w - lockPx),
                y = (0.50f * h - lockPx / 2f).coerceIn(0f, h - lockPx),
                size = lockPx,
            ),
        )

        // Add Left Click Attack button
        val firePx = 42f * density
        out.add(
            MappingComponent(
                id = nextId++,
                type = MappingType.FireButton,
                binding = InputBinding.mouse(MouseButton.Left),
                label = "Attack",
                x = (0.87f * w - firePx / 2f).coerceIn(0f, w - firePx),
                y = (0.72f * h - firePx / 2f).coerceIn(0f, h - firePx),
                size = firePx,
            ),
        )

        Profile(MappingRepository.newId(), name, HudMapping(out))
    }.getOrNull()

    /** Parses BlueStacks macro script commands into a BG-safe single-shot list of [MacroStep]. */
    private fun parseScriptCommands(lines: List<String>): Pair<String, List<MacroStep>> {
        var name = ""
        val steps = mutableListOf<MacroStep>()
        var inLoop = false
        var inOnRelease = false

        val numRegex = Regex("""[-+]?\d*\.?\d+""")

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                if (line.startsWith("# Macro:")) {
                    name = line.removePrefix("# Macro:").trim()
                        .removePrefix("SabiqA1_")
                        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
                        .trim()
                }
                continue
            }
            val lower = line.lowercase()
            when {
                lower == "loop" -> { inLoop = true; continue }
                lower == "loopend" -> { inLoop = false; continue }
                lower == "onrelease" -> { inOnRelease = true; continue }
                lower == "abort" -> continue
                // Skip duplicate actions that were already inside `loop` — we keep just ONE safe pass!
                inLoop -> {
                    val nums = numRegex.findAll(line).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (lower.startsWith("tap") && nums.size >= 2) {
                        steps.add(MacroStep(MacroStepType.Tap, (nums[0] / 100f).coerceIn(0f, 1f), (nums[1] / 100f).coerceIn(0f, 1f), durationMs = 40, delayAfterMs = 45))
                    }
                    continue
                }
                inOnRelease -> {
                    // Only keep the closing shop tap if it's near top-right (x > 80%, y < 20%)
                    val nums = numRegex.findAll(line).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (lower.startsWith("tap") && nums.size >= 2 && nums[0] > 80f && nums[1] < 20f) {
                        steps.add(MacroStep(MacroStepType.Wait, durationMs = 80, delayAfterMs = 0))
                        steps.add(MacroStep(MacroStepType.Tap, (nums[0] / 100f).coerceIn(0f, 1f), (nums[1] / 100f).coerceIn(0f, 1f), durationMs = 40, delayAfterMs = MIN_MACRO_DELAY_MS))
                    }
                    continue
                }
                lower.startsWith("tap") -> {
                    val nums = numRegex.findAll(line).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (nums.size >= 2) {
                        steps.add(
                            MacroStep(
                                MacroStepType.Tap,
                                x = (nums[0] / 100f).coerceIn(0f, 1f),
                                y = (nums[1] / 100f).coerceIn(0f, 1f),
                                durationMs = 40,
                                delayAfterMs = 40,
                            ),
                        )
                    }
                }
                lower.startsWith("swipe") -> {
                    val nums = numRegex.findAll(line).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (nums.size >= 4) {
                        val dur = nums.getOrNull(4)?.toInt()?.coerceIn(60, 2000) ?: 120
                        steps.add(
                            MacroStep(
                                MacroStepType.Swipe,
                                x = (nums[0] / 100f).coerceIn(0f, 1f),
                                y = (nums[1] / 100f).coerceIn(0f, 1f),
                                x2 = (nums[2] / 100f).coerceIn(0f, 1f),
                                y2 = (nums[3] / 100f).coerceIn(0f, 1f),
                                durationMs = dur,
                                delayAfterMs = 60,
                            ),
                        )
                    }
                }
                lower.startsWith("wait") -> {
                    val nums = numRegex.findAll(line).mapNotNull { it.value.toFloatOrNull() }.toList()
                    val ms = nums.firstOrNull()?.toInt()?.coerceIn(MIN_MACRO_DELAY_MS, 5000) ?: 50
                    steps.add(MacroStep(MacroStepType.Wait, durationMs = ms, delayAfterMs = 0))
                }
            }
        }
        return name to steps
    }

    private fun keyLabelFromStr(s: String): String = when (s) {
        "MouseXButton1" -> "Slot 1"
        "MouseXButton2" -> "M5"
        "MouseRButton" -> "Use"
        "MouseLButton" -> "Attack"
        "OemComma" -> ","
        else -> s.replace(" ", "")
    }

    fun parseKeyString(raw: String): InputBinding {
        val clean = raw.trim()
        if (clean.isEmpty()) return InputBinding.NONE
        if (clean.contains("+")) {
            val parts = clean.split("+").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size == 2) {
                val lead = singleKeyCode(parts[0])
                val main = singleKeyCode(parts[1])
                return when (lead) {
                    KeyEvent.KEYCODE_CTRL_LEFT -> InputBinding.key(main, KeyEvent.META_CTRL_ON)
                    KeyEvent.KEYCODE_SHIFT_LEFT -> InputBinding.key(main, KeyEvent.META_SHIFT_ON)
                    KeyEvent.KEYCODE_ALT_LEFT -> InputBinding.key(main, KeyEvent.META_ALT_ON)
                    else -> InputBinding.key(main, chordKeyCode = lead)
                }
            }
        }
        return when (clean) {
            "MouseLButton" -> InputBinding.mouse(MouseButton.Left)
            "MouseRButton" -> InputBinding.mouse(MouseButton.Right)
            "MouseMButton" -> InputBinding.mouse(MouseButton.Middle)
            "MouseXButton1" -> InputBinding.mouse(MouseButton.Side1)
            "MouseXButton2" -> InputBinding.mouse(MouseButton.Side2)
            else -> {
                val code = singleKeyCode(clean)
                if (code != KeyEvent.KEYCODE_UNKNOWN) InputBinding.key(code) else InputBinding.NONE
            }
        }
    }

    private fun singleKeyCode(token: String): Int {
        val up = token.uppercase()
        return when (up) {
            "SHIFT", "LSHIFT", "RSHIFT" -> KeyEvent.KEYCODE_SHIFT_LEFT
            "CTRL", "CONTROL", "LCTRL", "RCTRL" -> KeyEvent.KEYCODE_CTRL_LEFT
            "ALT", "LALT", "RALT" -> KeyEvent.KEYCODE_ALT_LEFT
            "SPACE" -> KeyEvent.KEYCODE_SPACE
            "ENTER", "RETURN" -> KeyEvent.KEYCODE_ENTER
            "TAB" -> KeyEvent.KEYCODE_TAB
            "ESC", "ESCAPE" -> KeyEvent.KEYCODE_ESCAPE
            "OEMCOMMA", "," -> KeyEvent.KEYCODE_COMMA
            "OEMPERIOD", "." -> KeyEvent.KEYCODE_PERIOD
            "OEMMINUS", "-" -> KeyEvent.KEYCODE_MINUS
            "OEMPLUS", "=" -> KeyEvent.KEYCODE_EQUALS
            "OEM3", "`", "~" -> KeyEvent.KEYCODE_GRAVE
            "F1" -> KeyEvent.KEYCODE_F1
            "F2" -> KeyEvent.KEYCODE_F2
            "F3" -> KeyEvent.KEYCODE_F3
            "F4" -> KeyEvent.KEYCODE_F4
            "F5" -> KeyEvent.KEYCODE_F5
            "F6" -> KeyEvent.KEYCODE_F6
            "F7" -> KeyEvent.KEYCODE_F7
            "F8" -> KeyEvent.KEYCODE_F8
            "F9" -> KeyEvent.KEYCODE_F9
            "F10" -> KeyEvent.KEYCODE_F10
            "F11" -> KeyEvent.KEYCODE_F11
            "F12" -> KeyEvent.KEYCODE_F12
            else -> {
                if (up.length == 1 && up[0] in 'A'..'Z') KeyEvent.KEYCODE_A + (up[0] - 'A')
                else if (up.length == 1 && up[0] in '0'..'9') KeyEvent.KEYCODE_0 + (up[0] - '0')
                else KeyEvent.KEYCODE_UNKNOWN
            }
        }
    }
}
