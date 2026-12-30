package gg.klyro.mapper.mapping

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.view.KeyEvent
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** General overlay settings shared across all games. */
data class ControlsSettings(
    /** Opacity of the controls rendered over the game (0..1). */
    val opacity: Float = 0.55f,
    /** Global mouse look sensitivity multiplier. */
    val mouseSensitivity: Float = 1f,
    /** Cursor speed multiplier in Unlocked Smooth K+M mode (default 1.6x to match Android native pointer speed). */
    val cursorSpeed: Float = 1.6f,
    /** Keep PointerCapture ON in Unlocked Mode so moving cursor NEVER cancels held keyboard keys! */
    val smoothCursor: Boolean = true,
    /** Show FPS, battery, and Wi-Fi pills over the game. */
    val showStats: Boolean = true,
    /** Status pill position style (0..4). */
    val statsStyle: Int = 0,
    /** Show the swipe handle bar to open the in-game overlay menu. Turn OFF to never overlap Home/nav buttons. */
    val bottomBarEnabled: Boolean = true,
    /** Edge where the swipe handle sits: 0 = Bottom (above nav bar), 1 = Top, 2 = Left, 3 = Right. */
    val handleEdge: Int = 0,
    /** Feature #2: Show live in-game keyboard/mouse visualizer pill (Streamer Overlay Mode). */
    val streamerHudEnabled: Boolean = false,
    /** Normalized X/Y position (0..1) of the movable live K+M visualizer HUD. */
    val streamerHudX: Float = 0.015f,
    val streamerHudY: Float = 0.14f,
    /** Feature #5: Custom cursor style: 0 = Android Black, 1 = Windows White, 2 = Minecraft Cross, 3 = Sabiq Gold. */
    val cursorStyle: Int = 0,
    /** Feature #5: Custom cursor scale multiplier (0.7 .. 1.8). */
    val cursorSize: Float = 1.0f,
    /** Feature #5: Optional ARGB tint override (0L = style default color). */
    val cursorTint: Long = 0L,
)

/**
 * Global app shortcuts & ignored devices. All shortcuts are user-editable in Settings!
 */
object Hotkeys {
    /** Pause/resume controls (Chat Mode). Default: F10. 0 = disabled. */
    @Volatile var toggleKey: Int = KeyEvent.KEYCODE_F10
    /** Override Look Mode (lock/unlock mouse) shortcut. Default: Ctrl. 0 = use profile's View/Look Mode key. */
    @Volatile var lockKey: Int = KeyEvent.KEYCODE_CTRL_LEFT
    /** Open/close the in-game overlay menu. Default: F11. 0 = disabled. */
    @Volatile var menuKey: Int = KeyEvent.KEYCODE_F11
    /** Show/hide the on-screen keymap circles (useful for clean recording). 0 = disabled. */
    @Volatile var hudKey: Int = 0
    /** Third key for Emergency Stop combo (Shift + Esc + <key>). Default: K. 0 = disabled. */
    @Volatile var emergencyKey: Int = KeyEvent.KEYCODE_K
    @Volatile var ignoredDevices: Set<String> = emptySet()

    fun load(context: Context) {
        val p = context.getSharedPreferences("main", Context.MODE_PRIVATE)
        toggleKey = p.getInt("toggleKey", KeyEvent.KEYCODE_F10)
        // Bumped key so existing installs switch cleanly to Ctrl for Look Mode!
        lockKey = p.getInt("lockKey_v2", KeyEvent.KEYCODE_CTRL_LEFT)
        menuKey = p.getInt("menuKey_v2", KeyEvent.KEYCODE_F11)
        hudKey = p.getInt("hudKey", 0)
        emergencyKey = p.getInt("emergencyKey", KeyEvent.KEYCODE_K)
        ignoredDevices = p.getStringSet("ignoredDevices", emptySet())?.toSet() ?: emptySet()
    }

    fun save(context: Context) {
        context.getSharedPreferences("main", Context.MODE_PRIVATE).edit()
            .putInt("toggleKey", toggleKey)
            .putInt("lockKey_v2", lockKey)
            .putInt("menuKey_v2", menuKey)
            .putInt("hudKey", hudKey)
            .putInt("emergencyKey", emergencyKey)
            .putStringSet("ignoredDevices", ignoredDevices)
            .apply()
    }

    fun resetDefaults(context: Context) {
        toggleKey = KeyEvent.KEYCODE_F10
        lockKey = KeyEvent.KEYCODE_CTRL_LEFT
        menuKey = KeyEvent.KEYCODE_F11
        hudKey = 0
        emergencyKey = KeyEvent.KEYCODE_K
        save(context)
    }
}

/** One control profile for a game. */
data class Profile(val id: String, val name: String, val mapping: HudMapping)

/** All profiles for a game and which one is active. */
data class GameProfiles(val activeId: String, val profiles: List<Profile>) {
    val active: Profile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()
}

/**
 * Stores profiles & settings per game package in SharedPreferences JSON.
 * Automatically preloads Sabiq A1 Gaming's BedWars preset for Blockman Go!
 * Supports importing `.sabiqcfg`, `.krylogg`, AND BlueStacks `.cfg` files!
 */
class MappingRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("mappings", Context.MODE_PRIVATE)

    // ---------- Profiles ----------

    fun loadProfiles(game: String?): GameProfiles {
        prefs.getString(profilesKey(game), null)?.let { raw ->
            runCatching {
                val o = JSONObject(raw)
                val arr = o.getJSONArray("profiles")
                val list = List(arr.length()) { profileFromJson(arr.getJSONObject(it)) }
                if (list.isNotEmpty()) return GameProfiles(o.optString("active", list.first().id), list)
            }
        }
        val dm = appContext.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val h = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val isBlockmanGo = game != null && (game == SabiqBedwarsPreset.BLOCKMAN_GO_PACKAGE || game.contains("blockman", ignoreCase = true) || game.contains("sandboxol", ignoreCase = true))
        val initial = if (isBlockmanGo || game == null) {
            Profile(newId(), SabiqBedwarsPreset.PRESET_NAME, SabiqBedwarsPreset.build(w, h, dm.density))
        } else {
            Profile(newId(), DEFAULT_NAME, SabiqBedwarsPreset.build(w, h, dm.density))
        }
        return GameProfiles(initial.id, listOf(initial)).also { saveProfiles(game, it) }
    }

    fun saveProfiles(game: String?, data: GameProfiles) {
        val arr = JSONArray()
        data.profiles.forEach { arr.put(profileToJson(it)) }
        prefs.edit().putString(profilesKey(game), JSONObject().put("active", data.activeId).put("profiles", arr).toString()).apply()
    }

    fun load(game: String?): HudMapping = loadProfiles(game).active.mapping

    // ---------- Export / Import (.sabiqcfg + .krylogg + BlueStacks .cfg) ----------

    fun export(profile: Profile, gamePackage: String? = null): String {
        val json = profileToJson(profile)
            .put("app", EXPORT_TAG)
            .put("magic", CONFIG_MAGIC)
            .put("creator", "Sabiq A1 Gaming")
            .put("version", 2)
            .apply { if (!gamePackage.isNullOrBlank()) put("game", gamePackage) }
            .toString()
        val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "$CONFIG_HEADER$b64"
    }

    fun exportPrettyJson(profile: Profile, gamePackage: String? = null): String =
        profileToJson(profile)
            .put("app", EXPORT_TAG)
            .put("magic", CONFIG_MAGIC)
            .put("creator", "Sabiq A1 Gaming")
            .put("version", 2)
            .apply { if (!gamePackage.isNullOrBlank()) put("game", gamePackage) }
            .toString(2)

    /**
     * Imports `.sabiqcfg` / `SABIQ-V1:`, legacy `.krylogg` / `KLYRO-V1:`, OR a **BlueStacks `.cfg`** file!
     */
    fun importWithGame(text: String, screenWidth: Float? = null, screenHeight: Float? = null, density: Float? = null): Pair<Profile, String?>? = runCatching {
        val clean = text.trim()
        if (clean.isEmpty()) return null

        // Direct BlueStacks .cfg support!
        if (BlueStacksImporter.isBlueStacksCfg(clean)) {
            val dm = appContext.resources.displayMetrics
            val w = screenWidth ?: maxOf(dm.widthPixels, dm.heightPixels).toFloat()
            val h = screenHeight ?: minOf(dm.widthPixels, dm.heightPixels).toFloat()
            val d = density ?: dm.density
            val profile = BlueStacksImporter.parse(clean, w, h, d) ?: return null
            return profile to SabiqBedwarsPreset.BLOCKMAN_GO_PACKAGE
        }

        val jsonStr = when {
            HEADERS.any { clean.startsWith(it) } -> {
                val payload = clean.substringAfter(':').trim()
                String(Base64.decode(payload, Base64.DEFAULT), Charsets.UTF_8)
            }
            SCHEMES.any { clean.startsWith("$it://", ignoreCase = true) } -> {
                val payload = clean.substringAfter("data=", clean.substringAfterLast("/")).trim()
                String(Base64.decode(payload, Base64.URL_SAFE or Base64.DEFAULT), Charsets.UTF_8)
            }
            else -> clean
        }
        val o = JSONObject(jsonStr)
        if (o.optString("app") !in TAGS && o.optString("magic") !in MAGICS) return null
        val profile = profileFromJson(o).copy(id = newId())
        val gamePkg = o.optString("game").takeIf { it.isNotBlank() }
        profile to gamePkg
    }.getOrNull()

    fun import(text: String, screenWidth: Float? = null, screenHeight: Float? = null, density: Float? = null): Profile? =
        importWithGame(text, screenWidth, screenHeight, density)?.first

    fun saveConfigFile(context: Context, profile: Profile, gamePackage: String? = null): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "configs").apply { mkdirs() }
        val safeName = profile.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "config" }
        val file = File(dir, "$safeName$CONFIG_EXT")
        file.writeText(export(profile, gamePackage), Charsets.UTF_8)
        return file
    }

    fun shareConfigFile(context: Context, profile: Profile, gamePackage: String? = null) {
        val cacheDir = File(context.cacheDir, "shared_configs").apply { mkdirs() }
        val safeName = profile.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "config" }
        val file = File(cacheDir, "$safeName$CONFIG_EXT")
        file.writeText(export(profile, gamePackage), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_SUBJECT, "${profile.name}$CONFIG_EXT")
            putExtra(Intent.EXTRA_TEXT, "Made By Sabiq A1 Gaming — ${profile.name}$CONFIG_EXT")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(sendIntent, "Share ${profile.name}$CONFIG_EXT")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Returns Sabiq A1 Gaming's full Blockman GO BedWars preset scaled to the current screen. */
    fun defaultPreset(screenWidth: Float, screenHeight: Float, density: Float): HudMapping =
        SabiqBedwarsPreset.build(screenWidth, screenHeight, density)

    // ---------- Settings ----------

    fun loadSettings() = ControlsSettings(
        opacity = prefs.getFloat("opacity", 0.55f),
        mouseSensitivity = prefs.getFloat("mouseSensitivity", 1f),
        cursorSpeed = prefs.getFloat("cursorSpeed", 1.6f),
        // Permanently locked ON so the simultaneous K+M cursor fix can never be accidentally disabled!
        smoothCursor = true,
        showStats = prefs.getBoolean("showStats", true),
        statsStyle = prefs.getInt("statsStyle", 0),
        // Bumped keys so any install stuck with Bar:OFF or off-edge position immediately restores Bottom Glow!
        bottomBarEnabled = prefs.getBoolean("bottomBarEnabled_v5", true),
        handleEdge = prefs.getInt("handleEdge_v3", 0).coerceIn(0, 3),
        streamerHudEnabled = prefs.getBoolean("streamerHudEnabled", false),
        streamerHudX = prefs.getFloat("streamerHudX", 0.015f).coerceIn(0f, 1f),
        streamerHudY = prefs.getFloat("streamerHudY", 0.14f).coerceIn(0f, 1f),
        cursorStyle = prefs.getInt("cursorStyle", 0).coerceIn(0, 3),
        cursorSize = prefs.getFloat("cursorSize", 1.0f).coerceIn(0.7f, 1.8f),
        cursorTint = prefs.getLong("cursorTint", 0L),
    )

    fun saveSettings(s: ControlsSettings) {
        prefs.edit()
            .putFloat("opacity", s.opacity)
            .putFloat("mouseSensitivity", s.mouseSensitivity)
            .putFloat("cursorSpeed", s.cursorSpeed)
            .putBoolean("smoothCursor", true)
            .putBoolean("showStats", s.showStats)
            .putInt("statsStyle", s.statsStyle)
            .putBoolean("bottomBarEnabled_v5", s.bottomBarEnabled)
            .putInt("handleEdge_v3", s.handleEdge.coerceIn(0, 3))
            .putBoolean("streamerHudEnabled", s.streamerHudEnabled)
            .putFloat("streamerHudX", s.streamerHudX.coerceIn(0f, 1f))
            .putFloat("streamerHudY", s.streamerHudY.coerceIn(0f, 1f))
            .putInt("cursorStyle", s.cursorStyle.coerceIn(0, 3))
            .putFloat("cursorSize", s.cursorSize.coerceIn(0.7f, 1.8f))
            .putLong("cursorTint", s.cursorTint)
            .apply()
    }

    // ---------- JSON Serialization ----------

    fun mappingToJsonObject(m: HudMapping): JSONObject = JSONObject()
        .put("refW", m.refW.toDouble())
        .put("refH", m.refH.toDouble())
        .put("components", componentsToJson(m.components))

    fun mappingFromJsonObject(o: JSONObject): HudMapping = HudMapping(
        components = componentsFromJson(o.optJSONArray("components") ?: JSONArray()),
        refW = o.optDouble("refW", 0.0).toFloat(),
        refH = o.optDouble("refH", 0.0).toFloat(),
    )

    private fun profileToJson(p: Profile) = JSONObject()
        .put("id", p.id)
        .put("name", p.name)
        .put("refW", p.mapping.refW.toDouble())
        .put("refH", p.mapping.refH.toDouble())
        .put("components", componentsToJson(p.mapping.components))

    private fun profileFromJson(o: JSONObject) = Profile(
        id = o.optString("id").ifBlank { newId() },
        name = o.optString("name", DEFAULT_NAME).take(40),
        mapping = HudMapping(
            components = componentsFromJson(o.optJSONArray("components") ?: JSONArray()),
            refW = o.optDouble("refW", 0.0).toFloat(),
            refH = o.optDouble("refH", 0.0).toFloat(),
        ),
    )

    private fun componentsToJson(list: List<MappingComponent>) = JSONArray().apply {
        list.forEach { c ->
            put(
                JSONObject()
                    .put("id", c.id)
                    .put("type", c.type.name)
                    .put("binding", bindingToJson(c.binding))
                    .put("label", c.label)
                    .put("x", c.x.toDouble())
                    .put("y", c.y.toDouble())
                    .put("size", c.size.toDouble())
                    .put("intervalMs", c.intervalMs)
                    .put("sensitivity", c.sensitivity.toDouble())
                    .put("sensitivityY", c.sensitivityY.toDouble())
                    .put("releaseIdle", c.releaseIdle)
                    .put("rapidFire", false) // BG-safe enforcement
                    .put("color", c.color)
                    .put("trigger", c.trigger.name)
                    .put("holdMs", c.holdMs)
                    .put("layer", c.layer)
                    .put("targetLayer", c.targetLayer)
                    .put("cycleIds", JSONArray().apply { c.cycleIds.forEach { put(it) } })
                    .put("macroSteps", macroStepsToJson(c.macroSteps))
                    .put(
                        "dpad",
                        JSONObject()
                            .put("up", bindingToJson(c.dpad.up))
                            .put("left", bindingToJson(c.dpad.left))
                            .put("down", bindingToJson(c.dpad.down))
                            .put("right", bindingToJson(c.dpad.right)),
                    ),
            )
        }
    }

    private fun componentsFromJson(arr: JSONArray): List<MappingComponent> = List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val type = runCatching { MappingType.valueOf(o.getString("type")) }.getOrDefault(MappingType.Button)
        val binding = o.optJSONObject("binding")?.let(::bindingFromJson)
            ?: o.optInt("keyCode").takeIf { it != 0 }?.let { InputBinding.key(it) }
            ?: when (type) {
                MappingType.FireButton -> InputBinding.mouse(MouseButton.Left)
                MappingType.MouseUnlock -> InputBinding.key(KeyEvent.KEYCODE_CTRL_LEFT)
                else -> InputBinding.NONE
            }
        val safeBinding = when {
            type == MappingType.Aim -> InputBinding.NONE
            else -> binding
        }
        val d = o.optJSONObject("dpad")
        MappingComponent(
            id = o.getInt("id"),
            type = type,
            binding = safeBinding,
            label = o.optString("label").take(24),
            x = o.optDouble("x", 0.0).toFloat(),
            y = o.optDouble("y", 0.0).toFloat(),
            size = o.optDouble("size", 0.0).toFloat(),
            intervalMs = o.optInt("intervalMs", 80).coerceIn(30, 1000),
            sensitivity = o.optDouble("sensitivity", if (type == MappingType.Dpad) 1.0 else 1.2).toFloat(),
            sensitivityY = o.optDouble("sensitivityY", o.optDouble("sensitivity", 1.2)).toFloat(),
            releaseIdle = o.optBoolean("releaseIdle", true),
            rapidFire = false, // BG-safe enforcement
            color = o.optLong("color", 0L),
            trigger = runCatching { Trigger.valueOf(o.optString("trigger", "Press")) }.getOrDefault(Trigger.Press),
            holdMs = o.optInt("holdMs", 300),
            layer = o.optInt("layer", 0),
            targetLayer = o.optInt("targetLayer", 1),
            cycleIds = o.optJSONArray("cycleIds")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList(),
            macroSteps = o.optJSONArray("macroSteps")?.let(::macroStepsFromJson) ?: emptyList(),
            dpad = if (d == null) DpadKeys() else DpadKeys(
                up = d.optJSONObject("up")?.let(::bindingFromJson) ?: DpadKeys().up,
                left = d.optJSONObject("left")?.let(::bindingFromJson) ?: DpadKeys().left,
                down = d.optJSONObject("down")?.let(::bindingFromJson) ?: DpadKeys().down,
                right = d.optJSONObject("right")?.let(::bindingFromJson) ?: DpadKeys().right,
            ),
        )
    }

    private fun macroStepsToJson(steps: List<MacroStep>) = JSONArray().apply {
        steps.forEach { s ->
            put(
                JSONObject()
                    .put("type", s.type.name)
                    .put("x", s.x.toDouble())
                    .put("y", s.y.toDouble())
                    .put("x2", s.x2.toDouble())
                    .put("y2", s.y2.toDouble())
                    .put("dur", s.durationMs)
                    .put("delay", s.delayAfterMs.coerceAtLeast(MIN_MACRO_DELAY_MS)),
            )
        }
    }

    private fun macroStepsFromJson(arr: JSONArray): List<MacroStep> = List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val t = runCatching { MacroStepType.valueOf(o.optString("type", "Tap")) }.getOrDefault(MacroStepType.Tap)
        MacroStep(
            type = t,
            x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
            y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
            x2 = o.optDouble("x2", 0.5).toFloat().coerceIn(0f, 1f),
            y2 = o.optDouble("y2", 0.5).toFloat().coerceIn(0f, 1f),
            durationMs = o.optInt("dur", 40).coerceIn(MIN_MACRO_DELAY_MS, 10000),
            delayAfterMs = o.optInt("delay", 40).coerceIn(MIN_MACRO_DELAY_MS, 5000),
        )
    }

    private fun bindingToJson(b: InputBinding) = JSONObject()
        .put("key", b.keyCode)
        .put("mods", b.modifiers)
        .put("mouse", b.mouse.name)
        .put("chord", b.chordKeyCode)

    private fun bindingFromJson(o: JSONObject) = InputBinding(
        keyCode = o.optInt("key"),
        modifiers = o.optInt("mods") and InputBinding.MODIFIER_MASK,
        mouse = runCatching { MouseButton.valueOf(o.optString("mouse", "None")) }.getOrDefault(MouseButton.None),
        chordKeyCode = o.optInt("chord", KeyEvent.KEYCODE_UNKNOWN),
    )

    private fun profilesKey(game: String?) = "profiles:" + (game ?: "_default")

    companion object {
        const val DEFAULT_NAME = "Sabiq A1 Default"
        const val CONFIG_EXT = ".sabiqcfg"
        const val CONFIG_HEADER = "SABIQ-V1:"
        const val CONFIG_SCHEME = "sabiqa1"
        private const val CONFIG_MAGIC = "SABIQ_CFG"
        private const val EXPORT_TAG = "sabiq-profile"

        private val HEADERS = listOf(CONFIG_HEADER, "KLYRO-V1:")
        val SCHEMES = listOf(CONFIG_SCHEME, "klyro")
        private val TAGS = setOf(EXPORT_TAG, "klyro-profile")
        private val MAGICS = setOf(CONFIG_MAGIC, "KLYRO_CFG")
        fun newId(): String = UUID.randomUUID().toString().take(8)
    }
}
