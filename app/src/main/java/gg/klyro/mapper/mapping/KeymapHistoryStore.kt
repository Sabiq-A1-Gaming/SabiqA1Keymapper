package gg.klyro.mapper.mapping

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** One permanent keymapping history snapshot for Undo/Redo and Keymapping Logs. */
data class KeymapHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val action: String,
    val details: String,
    val profileName: String,
    val mapping: HudMapping,
) {
    fun formattedTime(): String {
        val fmt = SimpleDateFormat("MMM d, yyyy · HH:mm:ss", Locale.getDefault())
        return fmt.format(Date(timestampMs))
    }
}

/** In-memory + disk-persisted Undo/Redo timeline for a game. */
data class KeymapHistoryState(
    val entries: List<KeymapHistoryEntry> = emptyList(),
    /** Index pointing to the currently active entry (-1 if empty). */
    val cursor: Int = -1,
) {
    val canUndo: Boolean get() = cursor > 0 && entries.isNotEmpty()
    val canRedo: Boolean get() = cursor in 0 until entries.lastIndex
    val current: KeymapHistoryEntry? get() = entries.getOrNull(cursor)
}

/**
 * Permanent disk-backed Keymapping History & Undo/Redo Store.
 *
 * - Survives app closes, phone restarts, and APK updates (stored in `filesDir`).
 * - Stores up to [MAX_ENTRIES] snapshots (500 changes) with exact timestamps and human-readable
 *   before → after diffs so you can inspect or restore ANY past keymapping in 1 tap!
 */
class KeymapHistoryStore(context: Context) {
    private val appContext = context.applicationContext
    private val repo = MappingRepository(appContext)

    private fun fileFor(game: String?): File {
        val safe = (game ?: "default").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(appContext.filesDir, "keymap_history_$safe.json")
    }

    fun load(game: String?): KeymapHistoryState = runCatching {
        val f = fileFor(game)
        if (!f.exists()) return KeymapHistoryState()
        val root = JSONObject(f.readText(Charsets.UTF_8))
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val list = mutableListOf<KeymapHistoryEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mObj = o.optJSONObject("mapping") ?: continue
            list.add(
                KeymapHistoryEntry(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                    action = o.optString("action", "Keymap updated"),
                    details = o.optString("details", ""),
                    profileName = o.optString("profileName", "Default"),
                    mapping = repo.mappingFromJsonObject(mObj),
                ),
            )
        }
        val rawCursor = root.optInt("cursor", list.lastIndex)
        val cursor = if (list.isEmpty()) -1 else rawCursor.coerceIn(0, list.lastIndex)
        KeymapHistoryState(list, cursor)
    }.getOrDefault(KeymapHistoryState())

    fun save(game: String?, state: KeymapHistoryState) {
        runCatching {
            val arr = JSONArray()
            state.entries.forEach { e ->
                arr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("timestampMs", e.timestampMs)
                        .put("action", e.action)
                        .put("details", e.details)
                        .put("profileName", e.profileName)
                        .put("mapping", repo.mappingToJsonObject(e.mapping)),
                )
            }
            val root = JSONObject()
                .put("cursor", state.cursor)
                .put("entries", arr)
            fileFor(game).writeText(root.toString(), Charsets.UTF_8)
        }
    }

    /** Seeds the initial snapshot if the game has no history yet (so the very first edit is undoable!). */
    fun ensureSeeded(game: String?, profileName: String, mapping: HudMapping): KeymapHistoryState {
        val existing = load(game)
        if (existing.entries.isNotEmpty()) return existing
        val entry = KeymapHistoryEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            action = "Initial keymapping",
            details = "${mapping.components.size} controls saved",
            profileName = profileName,
            mapping = mapping,
        )
        return KeymapHistoryState(listOf(entry), 0).also { save(game, it) }
    }

    /** Records a new change (truncates redo branch if undoing earlier, caps at [MAX_ENTRIES]). */
    fun record(
        game: String?,
        profileName: String,
        newMapping: HudMapping,
        action: String? = null,
        explicitDetails: String? = null,
    ): KeymapHistoryState {
        val cur = load(game)
        val prev = cur.current?.mapping
        val (autoTitle, autoDetails) = if (prev != null) {
            describeDiff(prev, newMapping)
        } else {
            "Initial keymapping" to "${newMapping.components.size} controls"
        }
        val title = action ?: autoTitle
        val details = explicitDetails ?: autoDetails
        if (action == null && prev != null && autoTitle == "No changes") return cur

        // Keep full history intact (append after current cursor; preserve previous entries permanently!)
        val base = if (cur.cursor >= 0 && cur.cursor < cur.entries.lastIndex) {
            cur.entries.subList(0, cur.cursor + 1).toMutableList()
        } else {
            cur.entries.toMutableList()
        }
        val entry = KeymapHistoryEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            action = title,
            details = details,
            profileName = profileName,
            mapping = newMapping,
        )
        base.add(entry)
        val trimmed = if (base.size > MAX_ENTRIES) base.takeLast(MAX_ENTRIES) else base
        return KeymapHistoryState(trimmed, trimmed.lastIndex).also { save(game, it) }
    }

    /** Moves cursor back by 1 step and persists to disk immediately. */
    fun undo(game: String?): Pair<KeymapHistoryState, KeymapHistoryEntry?> {
        val cur = load(game)
        if (!cur.canUndo) return cur to null
        val next = cur.copy(cursor = cur.cursor - 1)
        save(game, next)
        return next to next.current
    }

    /** Moves cursor forward by 1 step and persists to disk immediately. */
    fun redo(game: String?): Pair<KeymapHistoryState, KeymapHistoryEntry?> {
        val cur = load(game)
        if (!cur.canRedo) return cur to null
        val next = cur.copy(cursor = cur.cursor + 1)
        save(game, next)
        return next to next.current
    }

    /** Jumps to and activates ANY historical log entry (recording a non-destructive restore point). */
    fun restore(game: String?, entryId: String): Pair<KeymapHistoryState, KeymapHistoryEntry?> {
        val cur = load(game)
        val target = cur.entries.firstOrNull { it.id == entryId } ?: return cur to null
        val updated = record(
            game = game,
            profileName = target.profileName,
            newMapping = target.mapping,
            action = "Restored: ${target.action}",
            explicitDetails = "From ${target.formattedTime()} (${target.mapping.components.size} controls)",
        )
        return updated to target
    }

    fun clear(game: String?) {
        runCatching { fileFor(game).delete() }
    }

    companion object {
        const val MAX_ENTRIES = 500

        /** Computes a concise, readable diff summary comparing [old] vs [new]. */
        fun describeDiff(old: HudMapping, new: HudMapping): Pair<String, String> {
            val oldMap = old.components.associateBy { it.id }
            val newMap = new.components.associateBy { it.id }
            val added = new.components.filter { it.id !in oldMap }
            val removed = old.components.filter { it.id !in newMap }
            val notes = mutableListOf<String>()
            var title: String? = null

            if (added.isNotEmpty()) {
                val names = added.joinToString(", ") { compName(it) }
                title = title ?: if (added.size == 1) "Added $names" else "Added ${added.size} controls"
                notes.add("+ $names")
            }
            if (removed.isNotEmpty()) {
                val names = removed.joinToString(", ") { compName(it) }
                title = title ?: if (removed.size == 1) "Removed $names" else "Removed ${removed.size} controls"
                notes.add("- $names")
            }
            for (nc in new.components) {
                val oc = oldMap[nc.id] ?: continue
                val n = compName(nc)
                if (oc.binding != nc.binding) {
                    val ob = if (oc.binding.isSet) oc.binding.label() else "Unbound"
                    val nb = if (nc.binding.isSet) nc.binding.label() else "Unbound"
                    title = title ?: "Rebound $n ($ob → $nb)"
                    notes.add("Key $n: $ob → $nb")
                }
                if (oc.label != nc.label) {
                    title = title ?: "Renamed ${oc.label.ifBlank { oc.type.name }} → ${nc.label}"
                    notes.add("Label: '${oc.label}' → '${nc.label}'")
                }
                if (oc.macroSteps != nc.macroSteps) {
                    title = title ?: "Edited Macro: $n"
                    notes.add("Macro $n steps: ${oc.macroSteps.size} → ${nc.macroSteps.size}")
                }
                val dx = kotlin.math.abs(oc.x - nc.x)
                val dy = kotlin.math.abs(oc.y - nc.y)
                if (dx > 2f || dy > 2f) {
                    title = title ?: "Moved $n"
                    notes.add("Pos $n: (${oc.x.toInt()},${oc.y.toInt()}) → (${nc.x.toInt()},${nc.y.toInt()})")
                }
                if (kotlin.math.abs(oc.size - nc.size) > 2f) {
                    title = title ?: "Resized $n"
                    notes.add("Size $n: ${oc.size.toInt()} → ${nc.size.toInt()}px")
                }
                if (oc.sensitivity != nc.sensitivity || oc.sensitivityY != nc.sensitivityY || oc.releaseIdle != nc.releaseIdle || oc.trigger != nc.trigger) {
                    title = title ?: "Updated settings: $n"
                    notes.add("Tweaked $n")
                }
                if (oc.dpad != nc.dpad) {
                    title = title ?: "Updated Dpad keys"
                    notes.add("Dpad keys changed")
                }
                if (oc.cycleIds != nc.cycleIds) {
                    title = title ?: "Updated Wheel Cycle"
                    notes.add("Cycle slots: ${oc.cycleIds.size} → ${nc.cycleIds.size}")
                }
            }
            if (notes.isEmpty()) return "No changes" to ""
            val summary = if (notes.size <= 3) notes.joinToString(" · ")
            else notes.take(3).joinToString(" · ") + " (+${notes.size - 3} more)"
            return (title ?: "Updated keymapping") to summary
        }

        private fun compName(c: MappingComponent): String =
            c.label.ifBlank { if (c.binding.isSet) c.binding.label() else c.type.name }
    }
}
