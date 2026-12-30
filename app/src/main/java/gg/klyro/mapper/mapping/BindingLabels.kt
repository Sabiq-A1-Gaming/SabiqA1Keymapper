package gg.klyro.mapper.mapping

import android.view.KeyEvent

/** Short human-readable label for a key (e.g. KEYCODE_GRAVE -> "`", KEYCODE_SPACE -> "Space"). */
fun keyLabel(keyCode: Int): String =
    KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").replace("_", " ").let {
        when (it) {
            "SPACE" -> "Space"
            "SHIFT LEFT", "SHIFT RIGHT" -> "Shift"
            "CTRL LEFT", "CTRL RIGHT" -> "Ctrl"
            "ALT LEFT", "ALT RIGHT" -> "Alt"
            "META LEFT", "META RIGHT" -> "Win"
            "DPAD UP" -> "↑"
            "DPAD DOWN" -> "↓"
            "DPAD LEFT" -> "←"
            "DPAD RIGHT" -> "→"
            "GRAVE" -> "`"
            "ENTER", "NUMPAD ENTER" -> "Enter"
            "TAB" -> "Tab"
            "ESCAPE" -> "Esc"
            "DEL" -> "⌫"
            "FORWARD DEL" -> "Del"
            "CAPS LOCK" -> "Caps"
            "NUM LOCK" -> "NumLk"
            "SCROLL LOCK" -> "ScrLk"
            "SYSRQ" -> "PrtSc"
            "BREAK" -> "Pause"
            "LEFT BRACKET" -> "["
            "RIGHT BRACKET" -> "]"
            "BACKSLASH" -> "\\"
            "SEMICOLON" -> ";"
            "APOSTROPHE" -> "'"
            "COMMA" -> ","
            "PERIOD" -> "."
            "SLASH" -> "/"
            "MINUS" -> "-"
            "EQUALS" -> "="
            else -> it.removePrefix("NUMPAD ").lowercase().replaceFirstChar { c -> c.uppercase() }.take(6)
        }
    }

/** Keys that are purely modifiers. */
fun isModifierKey(code: Int) = code in setOf(
    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
    KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
    KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
)

/** Display label for a binding: "W", "M4", "F9+R", "Ctrl+E", "Empty". */
fun InputBinding.label(): String {
    if (!isSet) return "Empty"
    return when (mouse) {
        MouseButton.Left -> "M-L"
        MouseButton.Right -> "M-R"
        MouseButton.Middle -> "M-M"
        MouseButton.Side1 -> "M4"
        MouseButton.Side2 -> "M5"
        MouseButton.WheelUp -> "Whl↑"
        MouseButton.WheelDown -> "Whl↓"
        MouseButton.None -> buildString {
            if (chordKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
                append(keyLabel(chordKeyCode))
                append("+")
            }
            if (modifiers and KeyEvent.META_CTRL_ON != 0) append("Ctrl+")
            if (modifiers and KeyEvent.META_SHIFT_ON != 0) append("Shift+")
            if (modifiers and KeyEvent.META_ALT_ON != 0) append("Alt+")
            append(keyLabel(keyCode))
        }
    }
}
