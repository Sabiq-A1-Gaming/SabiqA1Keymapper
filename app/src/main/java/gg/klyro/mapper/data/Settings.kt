package gg.klyro.mapper.data

import android.content.Context

/** Default activation is Built-in Wireless Debugging (No Shizuku needed); Shizuku is optional. */
enum class ActivationMethod { WirelessDebugging, Shizuku }

/** General app preferences. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("main", Context.MODE_PRIVATE)

    var activationMethod: ActivationMethod
        get() = ActivationMethod.entries.getOrElse(prefs.getInt(KEY_ACTIVATION, 0)) { ActivationMethod.WirelessDebugging }
        set(value) = prefs.edit().putInt(KEY_ACTIVATION, value.ordinal).apply()

    private companion object {
        // Bumped key so existing installs switch cleanly to Built-in (No Shizuku) as the default.
        const val KEY_ACTIVATION = "activation_method_v2"
    }
}
