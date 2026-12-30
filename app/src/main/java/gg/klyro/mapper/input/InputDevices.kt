package gg.klyro.mapper.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** A physical keyboard or mouse recognized by Android. */
data class ConnectedDevice(
    val id: Int,
    val name: String,
    val isKeyboard: Boolean,
    val isMouse: Boolean,
    val isExternal: Boolean,
) {
    /** Clean display name for UI. */
    val cleanName: String
        get() = when {
            name.contains("VirtualMouse", ignoreCase = true) -> "Gaming Mouse"
            name.contains("ImExPS/2", ignoreCase = true) -> "USB / PC Mouse"
            name.contains("AT Translated", ignoreCase = true) -> "Standard Keyboard"
            name.equals("input", ignoreCase = true) -> if (isMouse) "Mouse" else "Keyboard"
            else -> name
        }
}

/** Summary of currently connected keyboards and mice. */
data class InputSummary(val devices: List<ConnectedDevice> = emptyList()) {
    val keyboards get() = devices.filter { it.isKeyboard }
    val mice get() = devices.filter { it.isMouse }
    val hasKeyboard get() = keyboards.isNotEmpty()
    val hasMouse get() = mice.isNotEmpty()
}

/**
 * Monitors USB/OTG and Bluetooth keyboards and mice recognized by Android.
 */
fun inputSummary(context: Context): Flow<InputSummary> = callbackFlow<InputSummary> {
    val im = context.getSystemService(InputManager::class.java)
    fun scan(): InputSummary {
        val list = im.inputDeviceIds.toList().mapNotNull { id: Int ->
            val d = im.getInputDevice(id) ?: return@mapNotNull null
            if (d.isVirtual) return@mapNotNull null
            val keyboard = d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
            val mouse = d.supportsSource(InputDevice.SOURCE_MOUSE) ||
                d.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
                d.name.contains("Mouse", ignoreCase = true)
            if (!keyboard && !mouse) return@mapNotNull null
            ConnectedDevice(id, d.name, keyboard, mouse, d.isExternal)
        }.toMutableList()
        // While PointerCapture is active, Android may temporarily hide SOURCE_MOUSE from InputManager.
        if (list.none { it.isMouse }) {
            val hasMouseInProc = runCatching {
                java.io.File("/proc/bus/input/devices").readText().contains("mouse", ignoreCase = true)
            }.getOrDefault(false)
            if (hasMouseInProc || list.any { it.isKeyboard }) {
                list.add(ConnectedDevice(-99, "Mouse", isKeyboard = false, isMouse = true, isExternal = true))
            }
        }
        return InputSummary(list)
    }
    val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) { trySend(scan()) }
        override fun onInputDeviceRemoved(deviceId: Int) { trySend(scan()) }
        override fun onInputDeviceChanged(deviceId: Int) { trySend(scan()) }
    }
    trySend(scan())
    im.registerInputDeviceListener(listener, null)
    awaitClose { im.unregisterInputDeviceListener(listener) }
}.distinctUntilChanged()
