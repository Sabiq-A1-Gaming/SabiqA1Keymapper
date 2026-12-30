package gg.klyro.mapper.overlay

import gg.klyro.mapper.mapping.Trigger
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import gg.klyro.mapper.ui.components.KlyroSlider
import androidx.compose.foundation.layout.widthIn
import gg.klyro.mapper.ui.tr
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloatAsState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gg.klyro.mapper.R
import gg.klyro.mapper.engine.KeyPress
import gg.klyro.mapper.input.InputSummary
import gg.klyro.mapper.input.inputSummary
import gg.klyro.mapper.mapping.GameProfiles
import gg.klyro.mapper.mapping.HudMapping
import gg.klyro.mapper.mapping.InputBinding
import gg.klyro.mapper.mapping.MIN_MACRO_DELAY_MS
import gg.klyro.mapper.mapping.MacroStep
import gg.klyro.mapper.mapping.MacroStepType
import gg.klyro.mapper.mapping.MappingComponent
import gg.klyro.mapper.mapping.MappingRepository
import gg.klyro.mapper.mapping.MappingType
import gg.klyro.mapper.mapping.MouseButton
import gg.klyro.mapper.mapping.Profile
import gg.klyro.mapper.mapping.defaultSizeDp
import gg.klyro.mapper.mapping.label
import gg.klyro.mapper.mapping.normalizeKeyCode
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import kotlin.math.roundToInt

/** Qual atribuição está esperando a próxima tecla: a do controle ou uma direção do analógico. */
private sealed interface Slot {
    data object Main : Slot
    data class Dpad(val dir: Int) : Slot // 0 cima, 1 esquerda, 2 baixo, 3 direita
}

/** Item in the editor palette (type, label resource, icon, optional preset action/binding). */
private data class PaletteItem(
    val type: MappingType,
    val name: Int,
    val icon: Int,
    val action: Int? = null,
    val presetBinding: InputBinding? = null,
    val presetLabel: String? = null,
)

private val PALETTE = listOf(
    PaletteItem(MappingType.Button, R.string.type_tap, R.drawable.gi_tap),
    PaletteItem(
        MappingType.Button,
        R.string.mouse_right,
        R.drawable.ic_mouse_right,
        presetBinding = InputBinding.mouse(MouseButton.Right),
        presetLabel = "Right Click",
    ),
    PaletteItem(MappingType.FireButton, R.string.type_fire, R.drawable.ic_mouse_left),
    PaletteItem(MappingType.Macro, R.string.type_macro, R.drawable.flash_on_24px),
    PaletteItem(MappingType.Dpad, R.string.type_dpad, R.drawable.gi_analog),
    PaletteItem(MappingType.Aim, R.string.type_aim, R.drawable.gi_aim),
    PaletteItem(MappingType.MouseUnlock, R.string.type_unlock, R.drawable.gi_unlock),
    PaletteItem(MappingType.WheelCycle, R.string.type_wheel_cycle, R.drawable.gi_repeat),
    PaletteItem(MappingType.WheelReset, R.string.type_wheel_reset, R.drawable.gi_reload),
    PaletteItem(MappingType.LayerSwitch, R.string.type_layer, R.drawable.gi_reload),
    PaletteItem(MappingType.Button, R.string.action_jump, R.drawable.gi_jump, R.string.action_jump),
    PaletteItem(MappingType.Button, R.string.action_crouch, R.drawable.gi_crouch, R.string.action_crouch),
    PaletteItem(MappingType.Button, R.string.action_reload, R.drawable.gi_reload, R.string.action_reload),
    PaletteItem(MappingType.Button, R.string.action_interact, R.drawable.gi_interact, R.string.action_interact),
)

/** Far / hard-to-reach system & modifier keys only (common letters/numbers removed — just press them on your keyboard!). */
private val QUICK_KEYS = listOf(
    "Esc" to AndroidKeyEvent.KEYCODE_ESCAPE,
    "`" to AndroidKeyEvent.KEYCODE_GRAVE,
    "Tab" to AndroidKeyEvent.KEYCODE_TAB,
    "Caps" to AndroidKeyEvent.KEYCODE_CAPS_LOCK,
    "Ctrl" to AndroidKeyEvent.KEYCODE_CTRL_LEFT,
    "Alt" to AndroidKeyEvent.KEYCODE_ALT_LEFT,
    "Shift" to AndroidKeyEvent.KEYCODE_SHIFT_LEFT,
    "Space" to AndroidKeyEvent.KEYCODE_SPACE,
    "F1" to AndroidKeyEvent.KEYCODE_F1,
    "F2" to AndroidKeyEvent.KEYCODE_F2,
    "F3" to AndroidKeyEvent.KEYCODE_F3,
    "F4" to AndroidKeyEvent.KEYCODE_F4,
    "F5" to AndroidKeyEvent.KEYCODE_F5,
    "F6" to AndroidKeyEvent.KEYCODE_F6,
    "F7" to AndroidKeyEvent.KEYCODE_F7,
    "F8" to AndroidKeyEvent.KEYCODE_F8,
    "F9" to AndroidKeyEvent.KEYCODE_F9,
    "F10" to AndroidKeyEvent.KEYCODE_F10,
    "F11" to AndroidKeyEvent.KEYCODE_F11,
    "F12" to AndroidKeyEvent.KEYCODE_F12,
    "Ins" to AndroidKeyEvent.KEYCODE_INSERT,
    "Del" to AndroidKeyEvent.KEYCODE_FORWARD_DEL,
    "Home" to AndroidKeyEvent.KEYCODE_MOVE_HOME,
    "End" to AndroidKeyEvent.KEYCODE_MOVE_END,
    "PgUp" to AndroidKeyEvent.KEYCODE_PAGE_UP,
    "PgDn" to AndroidKeyEvent.KEYCODE_PAGE_DOWN,
    "Pause" to AndroidKeyEvent.KEYCODE_BREAK,
    "ScrLk" to AndroidKeyEvent.KEYCODE_SCROLL_LOCK,
)

private const val PANEL_DP = 282

/**
 * Editor visual estilo GG Mouse Pro / Panda Mouse Pro / KeySync:
 * - Barra superior central flutuante (Sair | Desfocar | Adicionar | Configs | Resetar | Salvar).
 * - Duplo clique em qualquer lugar vazio da tela cria imediatamente um componente "Empty" já ouvindo a tecla.
 * - Linhas guia (mira azul em cruz vertical + horizontal) no componente selecionado + barra de telemetria no topo.
 * - Botão rápido (×) ao lado do componente selecionado para remover em 1 clique.
 * - Segurar e arrastar move o componente sem reabrir o painel lateral se ele estiver oculto; duplo clique no componente abre suas opções.
 * - Gerenciador completo de Configs (Criar nova, Preset FPS/Free Fire, Renomear, Duplicar, Exportar/Copiar código, Compartilhar, Importar/Colar, Salvar arquivo).
 */
@Composable
fun OverlayEditor(
    gamePackage: String?,
    keys: SharedFlow<KeyPress>,
    onAndroidKey: (AndroidKeyEvent) -> Boolean = { false },
    onTyping: (Boolean) -> Unit,
    onScreenSize: (Float, Float) -> Unit = { _, _ -> },
    onTestMacro: (List<MacroStep>) -> Unit = {},
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val repo = remember { MappingRepository(context) }
    var profiles by remember { mutableStateOf(repo.loadProfiles(gamePackage)) }
    var mapping by remember { mutableStateOf(profiles.active.mapping) }
    var selectedId by remember { mutableStateOf<Int?>(null) }
    var slot by remember { mutableStateOf<Slot>(Slot.Main) }
    var notice by remember { mutableStateOf<String?>(null) }
    var ghost by remember { mutableStateOf<Pair<PaletteItem, Offset>?>(null) }
    // Por padrão, começa com a tela limpa estilo GG Mouse Pro (sem a barra lateral tapando a visão);
    // clicar em "Adicionar" ou dar duplo clique num botão abre o painel lateral.
    var paletteHidden by remember { mutableStateOf(true) }
    var showConfigsDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    /** Persistent permanent disk-backed Undo/Redo + Keymapping Logs store! */
    val historyStore = remember { gg.klyro.mapper.mapping.KeymapHistoryStore(context) }
    var historyState by remember {
        mutableStateOf(historyStore.ensureSeeded(gamePackage, profiles.active.name, profiles.active.mapping))
    }
    /** Movable panel drag offsets so users can drag the Macro/Control Editor anywhere on screen! */
    var panelOffsetX by remember { mutableStateOf(0f) }
    var panelOffsetY by remember { mutableStateOf(0f) }
    var lastDragDelta by remember { mutableStateOf(Offset.Zero) }
    var listening by remember { mutableStateOf(false) }
    var beforeListen by remember { mutableStateOf<MappingComponent?>(null) }
    val density = LocalDensity.current.density
    val devices by remember { inputSummary(context) }.collectAsStateWithLifecycle(InputSummary())

    val selected = selectedId?.let { mapping[it] }

    /** Mostrar as configurações completas do controle na gaveta (só depois de tocar nele). */
    var panelOpen by remember { mutableStateOf(false) }

    /** Screen-pick state for picking Macro Tap / Swipe coordinates right over the game!
     *  Triple(macroControlId, stepIndex, pickEnd). */
    var pickingMacroStep by remember { mutableStateOf<Triple<Int, Int, Boolean>?>(null) }

    /** Currently selected step index inside the selected Macro (highlights its pin & shows Quick Macro Bar actions). */
    var selectedMacroStepIdx by remember { mutableStateOf<Int?>(null) }

    /** One-level undo for accidentally removed macro steps: Pair(macroId, Pair(index, step)). */
    var lastDeletedStep by remember { mutableStateOf<Triple<Int, Int, MacroStep>?>(null) }

    /** Active pin being dragged on screen (for live X%/Y% tooltip). */
    var draggingMacroPin by remember { mutableStateOf<String?>(null) }

    fun select(id: Int?, autoListen: Boolean = true, openPanel: Boolean = true) {
        selectedId = id
        panelOpen = openPanel && id != null
        pickingMacroStep = null
        selectedMacroStepIdx = null
        draggingMacroPin = null
        val comp = id?.let { mapping[it] }
        slot = if (comp?.type == MappingType.Dpad) Slot.Dpad(0) else Slot.Main
        // Macros NEVER auto-listen for keys — only when the user explicitly taps the key row!
        listening = autoListen && id != null && comp?.type != MappingType.Aim && comp?.type != MappingType.Macro
        beforeListen = comp
    }

    fun startListening(s: Slot) {
        slot = s
        beforeListen = selectedId?.let { mapping[it] }
        listening = true
    }

    fun cancelListening() {
        listening = false
        beforeListen = null
    }

    fun commitToProfile(): GameProfiles =
        profiles.copy(profiles = profiles.profiles.map { if (it.id == profiles.activeId) it.copy(mapping = mapping) else it })

    /** Um controle da tela está sendo arrastado (deixa a gaveta transparente). */
    var draggingControl by remember { mutableStateOf(false) }
    val editorPrefs = remember { context.getSharedPreferences("main", android.content.Context.MODE_PRIVATE) }
    /** Gaveta do lado esquerdo (o usuário troca com um toque). */
    var drawerLeft by remember { mutableStateOf(editorPrefs.getBoolean("drawer_left", false)) }
    fun swapDrawerSide() {
        drawerLeft = !drawerLeft
        editorPrefs.edit().putBoolean("drawer_left", drawerLeft).apply()
    }
    var lastAssign by remember { mutableStateOf(0L to InputBinding.NONE) }

    fun assign(binding: InputBinding) {
        val c = selectedId?.let { mapping[it] } ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (lastAssign.second == binding && now - lastAssign.first < 200) return
        lastAssign = now to binding
        val s = if (c.type == MappingType.Dpad && slot == Slot.Main) Slot.Dpad(0) else slot
        mapping = mapping.update(c.id) { cur ->
            when (s) {
                Slot.Main -> cur.copy(
                    binding = if (binding.mouse == MouseButton.None && binding.keyCode != AndroidKeyEvent.KEYCODE_UNKNOWN && cur.binding.chordKeyCode != AndroidKeyEvent.KEYCODE_UNKNOWN) {
                        binding.copy(chordKeyCode = cur.binding.chordKeyCode)
                    } else binding,
                )
                is Slot.Dpad -> cur.copy(
                    dpad = when (s.dir) {
                        0 -> cur.dpad.copy(up = binding)
                        1 -> cur.dpad.copy(left = binding)
                        2 -> cur.dpad.copy(down = binding)
                        else -> cur.dpad.copy(right = binding)
                    },
                )
            }
        }
        if (s is Slot.Dpad && s.dir < 3) {
            slot = Slot.Dpad(s.dir + 1)
            listening = true
        } else {
            listening = false
            beforeListen = null
        }
    }

    val currentAssign by rememberUpdatedState(::assign)
    val currentSelect by rememberUpdatedState { id: Int? -> select(id) }
    val currentListening by rememberUpdatedState(listening)
    val currentSelectedId by rememberUpdatedState(selectedId)
    val currentMapping by rememberUpdatedState(mapping)

    LaunchedEffect(keys) {
        val heldForCombo = LinkedHashSet<Int>()
        val peakCombo = LinkedHashSet<Int>()
        var comboCommitted = false

        fun finalizeCombo(keysSet: Set<Int>) {
            val list = keysSet.toList().filter { it != AndroidKeyEvent.KEYCODE_UNKNOWN }
            if (list.isEmpty()) return
            if (list.size >= 2) {
                // Prefer regular key as main keyCode and modifier (Alt/Ctrl/Shift) or first key as chord!
                val a = gg.klyro.mapper.mapping.normalizeKeyCode(list[0])
                val b = gg.klyro.mapper.mapping.normalizeKeyCode(list[1])
                val aMod = gg.klyro.mapper.mapping.isModifierKey(a)
                val bMod = gg.klyro.mapper.mapping.isModifierKey(b)
                val mainKey: Int
                val chordKey: Int
                when {
                    aMod && !bMod -> { chordKey = a; mainKey = b }
                    bMod && !aMod -> { chordKey = b; mainKey = a }
                    else -> { chordKey = a; mainKey = b }
                }
                currentAssign(InputBinding.key(mainKey, chordKeyCode = chordKey))
            } else {
                currentAssign(InputBinding.key(list[0]))
            }
        }

        keys.collect { k ->
            val ctrl = k.meta and AndroidKeyEvent.META_CTRL_ON != 0
            val sel = currentSelectedId?.let { currentMapping[it] }
            if (!currentListening || sel == null) {
                heldForCombo.clear()
                peakCombo.clear()
                comboCommitted = false
                if (!k.up) {
                    when {
                        ctrl && k.keyCode == AndroidKeyEvent.KEYCODE_D && sel != null -> {
                            mapping = currentMapping.duplicate(sel.id, 16 * density)
                            currentSelect(mapping.components.last().id)
                        }
                        ctrl && (k.keyCode == AndroidKeyEvent.KEYCODE_FORWARD_DEL || k.keyCode == AndroidKeyEvent.KEYCODE_DEL) && sel != null -> {
                            mapping = currentMapping.remove(sel.id)
                            currentSelect(null)
                        }
                    }
                }
                return@collect
            }

            // Mouse button assigns directly (left click ignored because it taps the screen).
            if (k.mouse != MouseButton.None) {
                if (!k.up && k.mouse != MouseButton.Left) {
                    heldForCombo.clear(); peakCombo.clear(); comboCommitted = false
                    currentAssign(InputBinding.mouse(k.mouse))
                }
                return@collect
            }
            if (k.keyCode == AndroidKeyEvent.KEYCODE_UNKNOWN) return@collect
            val norm = gg.klyro.mapper.mapping.normalizeKeyCode(k.keyCode)

            if (!k.up) {
                if (heldForCombo.isEmpty()) {
                    peakCombo.clear()
                    comboCommitted = false
                }
                heldForCombo.add(norm)
                peakCombo.add(norm)
                if (peakCombo.size >= 2 && !comboCommitted) {
                    comboCommitted = true
                    finalizeCombo(peakCombo)
                    heldForCombo.clear()
                    peakCombo.clear()
                }
            } else {
                heldForCombo.remove(norm)
                if (!comboCommitted && peakCombo.isNotEmpty() && heldForCombo.isEmpty()) {
                    comboCommitted = true
                    finalizeCombo(peakCombo)
                    peakCombo.clear()
                }
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { onAndroidKey(it.nativeKeyEvent) }
            .background(Color.Black.copy(alpha = 0.22f)),
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val panelPx = PANEL_DP * density

        // Auto-scale loaded/rotated layout smoothly whenever real WindowManager size changes (landscape <-> portrait)!
        LaunchedEffect(w, h) {
            if (w > 1f && h > 1f) {
                onScreenSize(w, h)
                mapping = mapping.scaledTo(w, h, density)
            }
        }

        fun sizePx(c: MappingComponent) = if (c.size > 0) c.size else c.type.defaultSizeDp() * density

        fun addAt(item: PaletteItem, center: Offset, openPanel: Boolean = false) {
            val px = item.type.defaultSizeDp() * density
            val label = item.presetLabel ?: item.action?.let { context.getString(it) } ?: ""
            val x = (center.x - px / 2).coerceIn(0f, w - px)
            val y = (center.y - px / 2).coerceIn(0f, h - px)
            mapping = mapping.add(item.type, x = x, y = y, label = label)
            val added = mapping.components.last()
            if (item.presetBinding != null) {
                mapping = mapping.update(added.id) { it.copy(binding = item.presetBinding) }
            }
            if (openPanel) paletteHidden = false
            select(added.id, autoListen = item.presetBinding == null, openPanel = openPanel)
        }

        fun resize(c: MappingComponent, factor: Float) {
            mapping = mapping.update(c.id) { it.copy(size = (sizePx(it) * factor).coerceIn(22 * density, minOf(w, h) * 0.9f)) }
        }

        // Interactive background:
        // - If in Macro Screen-Pick mode, tapping anywhere sets that macro step's normalized coordinates!
        // - Otherwise: tap empty = deselect; double-tap empty = add Tap button right there.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(w, h, pickingMacroStep) {
                    detectTapGestures(
                        onTap = { pos ->
                            val pick = pickingMacroStep
                            if (pick != null) {
                                val (macroId, stepIdx, pickEnd) = pick
                                val nx = (pos.x / w).coerceIn(0f, 1f)
                                val ny = (pos.y / h).coerceIn(0f, 1f)
                                val targetMacro = mapping[macroId]
                                val targetStep = targetMacro?.macroSteps?.getOrNull(stepIdx)
                                if (targetMacro != null && targetStep != null) {
                                    val updatedSteps = targetMacro.macroSteps.toMutableList()
                                    updatedSteps[stepIdx] = if (pickEnd) {
                                        targetStep.copy(x2 = nx, y2 = ny)
                                    } else {
                                        targetStep.copy(x = nx, y = ny)
                                    }
                                    mapping = mapping.update(macroId) { it.copy(macroSteps = updatedSteps) }
                                    if (targetStep.type == MacroStepType.Swipe && !pickEnd) {
                                        pickingMacroStep = Triple(macroId, stepIdx, true)
                                        notice = "Step #${stepIdx + 1}: Now tap the SWIPE END point"
                                    } else {
                                        pickingMacroStep = null
                                        panelOpen = true
                                        notice = "Step #${stepIdx + 1} updated (${(nx * 100).toInt()}%, ${(ny * 100).toInt()}%)"
                                    }
                                } else {
                                    pickingMacroStep = null
                                    panelOpen = true
                                }
                            } else {
                                select(null)
                            }
                        },
                        onDoubleTap = { pos ->
                            if (pickingMacroStep == null) {
                                addAt(PALETTE.first(), pos, openPanel = false)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (!listening || e.type != PointerEventType.Press) continue
                            if (e.changes.none { it.type == PointerType.Mouse }) continue
                            val b = e.buttons
                            val button = when {
                                b.isSecondaryPressed -> MouseButton.Right
                                b.isTertiaryPressed -> MouseButton.Middle
                                else -> null
                            } ?: continue
                            assign(InputBinding.mouse(button))
                            e.changes.forEach { it.consume() }
                        }
                    }
                },
        )

        // Draw blue crosshair guides for selected control + numbered golden pins for selected Macro's steps!
        selected?.let { sel ->
            val cx = sel.x + sizePx(sel) / 2f
            val cy = sel.y + sizePx(sel) / 2f
            Canvas(Modifier.fillMaxSize()) {
                val crossColor = Color(0xFF3B82F6).copy(alpha = 0.75f)
                drawLine(crossColor, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.4f * density)
                drawLine(crossColor, Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.4f * density)

                // If a Macro is selected, draw arrows connecting swipe steps & sequence lines between taps!
                if (sel.type == MappingType.Macro) {
                    val pathPts = sel.macroSteps.filter { it.type != MacroStepType.Wait }
                    for (i in 0 until pathPts.lastIndex) {
                        val a = pathPts[i]
                        val b = pathPts[i + 1]
                        val ax = (if (a.type == MacroStepType.Swipe) a.x2 else a.x) * size.width
                        val ay = (if (a.type == MacroStepType.Swipe) a.y2 else a.y) * size.height
                        drawLine(
                            color = Color(0x66FFD60A),
                            start = Offset(ax, ay),
                            end = Offset(b.x * size.width, b.y * size.height),
                            strokeWidth = 1.4f * density,
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                        )
                    }
                    sel.macroSteps.forEach { st ->
                        if (st.type == MacroStepType.Swipe) {
                            val startPt = Offset(st.x * size.width, st.y * size.height)
                            val endPt = Offset(st.x2 * size.width, st.y2 * size.height)
                            drawLine(
                                color = Color(0xFFFFD60A),
                                start = startPt,
                                end = endPt,
                                strokeWidth = 3f * density,
                            )
                        }
                    }
                }
            }
            if (sel.type == MappingType.Macro) {
                val pinSizeDp = 28f
                val endPinDp = 22f
                sel.macroSteps.forEachIndexed { idx, st ->
                    if (st.type == MacroStepType.Wait) return@forEachIndexed
                    val isStepSel = selectedMacroStepIdx == idx
                    val px = (st.x * w - (pinSizeDp / 2f) * density).roundToInt()
                    val py = (st.y * h - (pinSizeDp / 2f) * density).roundToInt()
                    val latestMacro by rememberUpdatedState(sel)
                    Box(
                        Modifier
                            .offset { IntOffset(px, py) }
                            .zIndex(if (isStepSel) 4f else 2f)
                            .size(pinSizeDp.dp)
                            .background(if (isStepSel) Color(0xFFFF9F0A) else Color(0xEEFFD60A), CircleShape)
                            .border(if (isStepSel) 2.5.dp else 1.5.dp, if (isStepSel) Color.White else Color.Black, CircleShape)
                            .pointerInput(sel.id, idx, w, h) {
                                detectTapGestures {
                                    selectedMacroStepIdx = idx
                                    notice = "Step #${idx + 1} (${(st.x * 100).toInt()}%, ${(st.y * 100).toInt()}%) — drag to move"
                                }
                            }
                            .pointerInput(sel.id, idx, w, h) {
                                detectDragGestures(
                                    onDragStart = {
                                        selectedMacroStepIdx = idx
                                    },
                                    onDragEnd = {
                                        draggingMacroPin = null
                                    },
                                    onDragCancel = {
                                        draggingMacroPin = null
                                    },
                                ) { change, drag ->
                                    change.consume()
                                    val cur = latestMacro.macroSteps.getOrNull(idx) ?: return@detectDragGestures
                                    val nx = (cur.x + drag.x / w).coerceIn(0f, 1f)
                                    val ny = (cur.y + drag.y / h).coerceIn(0f, 1f)
                                    val list = latestMacro.macroSteps.toMutableList()
                                    list[idx] = cur.copy(x = nx, y = ny)
                                    mapping = mapping.update(latestMacro.id) { it.copy(macroSteps = list) }
                                    draggingMacroPin = "#${idx + 1}: ${(nx * 100).toInt()}%, ${(ny * 100).toInt()}%"
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${idx + 1}", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
                    }
                    if (st.type == MacroStepType.Swipe) {
                        val px2 = (st.x2 * w - (endPinDp / 2f) * density).roundToInt()
                        val py2 = (st.y2 * h - (endPinDp / 2f) * density).roundToInt()
                        Box(
                            Modifier
                                .offset { IntOffset(px2, py2) }
                                .zIndex(if (isStepSel) 4f else 2f)
                                .size(endPinDp.dp)
                                .background(Color(0xEEFF3B30), CircleShape)
                                .border(if (isStepSel) 2.dp else 1.5.dp, Color.White, CircleShape)
                                .pointerInput(sel.id, idx, w, h) {
                                    detectTapGestures {
                                        selectedMacroStepIdx = idx
                                        notice = "Step #${idx + 1} End (${(st.x2 * 100).toInt()}%, ${(st.y2 * 100).toInt()}%) — drag to move"
                                    }
                                }
                                .pointerInput(sel.id, idx, w, h) {
                                    detectDragGestures(
                                        onDragStart = { selectedMacroStepIdx = idx },
                                        onDragEnd = { draggingMacroPin = null },
                                        onDragCancel = { draggingMacroPin = null },
                                    ) { change, drag ->
                                        change.consume()
                                        val cur = latestMacro.macroSteps.getOrNull(idx) ?: return@detectDragGestures
                                        val nx2 = (cur.x2 + drag.x / w).coerceIn(0f, 1f)
                                        val ny2 = (cur.y2 + drag.y / h).coerceIn(0f, 1f)
                                        val list = latestMacro.macroSteps.toMutableList()
                                        list[idx] = cur.copy(x2 = nx2, y2 = ny2)
                                        mapping = mapping.update(latestMacro.id) { it.copy(macroSteps = list) }
                                        draggingMacroPin = "#${idx + 1} End: ${(nx2 * 100).toInt()}%, ${(ny2 * 100).toInt()}%"
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("E", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }

        // Live pin coordinate chip while dragging a macro step directly on screen
        draggingMacroPin?.let { txt ->
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 80.dp)
                    .zIndex(6f),
                shape = RoundedCornerShape(10.dp),
                color = Color(0xF01A1400),
                border = BorderStroke(1.2.dp, Color(0xFFFFD60A)),
            ) {
                Text(
                    txt,
                    color = Color(0xFFFFD60A),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }

        // Floating Quick Macro Bar when a Macro is selected (so you can drag pins & edit steps with the full game visible!)
        if (selected != null && selected.type == MappingType.Macro && !panelOpen && pickingMacroStep == null) {
            QuickMacroBar(
                macro = selected,
                selectedStepIdx = selectedMacroStepIdx,
                canUndo = lastDeletedStep?.first == selected.id,
                onUndo = {
                    val u = lastDeletedStep ?: return@QuickMacroBar
                    if (u.first == selected.id) {
                        val m = selected.macroSteps.toMutableList()
                        val pos = u.second.coerceIn(0, m.size)
                        m.add(pos, u.third)
                        mapping = mapping.update(selected.id) { it.copy(macroSteps = m) }
                        selectedMacroStepIdx = pos
                        lastDeletedStep = null
                        notice = "Restored Step #${pos + 1}"
                    }
                },
                onAddTap = {
                    val idx = selected.macroSteps.size
                    mapping = mapping.update(selected.id) {
                        it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Tap, 0.5f, 0.5f, durationMs = 40, delayAfterMs = 45))
                    }
                    selectedMacroStepIdx = idx
                    pickingMacroStep = Triple(selected.id, idx, false)
                    notice = "Tap game screen to place Step #${idx + 1}"
                },
                onAddSwipe = {
                    val idx = selected.macroSteps.size
                    mapping = mapping.update(selected.id) {
                        it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Swipe, 0.4f, 0.7f, 0.6f, 0.4f, durationMs = 100, delayAfterMs = 80))
                    }
                    selectedMacroStepIdx = idx
                    pickingMacroStep = Triple(selected.id, idx, false)
                    notice = "Tap game screen for Step #${idx + 1} SWIPE START"
                },
                onAddWait = {
                    val idx = selected.macroSteps.size
                    mapping = mapping.update(selected.id) {
                        it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Wait, durationMs = 100, delayAfterMs = MIN_MACRO_DELAY_MS))
                    }
                    selectedMacroStepIdx = idx
                    notice = "Added Wait step #${idx + 1} (100ms)"
                },
                onMoveSelected = { idx ->
                    pickingMacroStep = Triple(selected.id, idx, false)
                    notice = "Tap game screen to move Step #${idx + 1}"
                },
                onAdjustSelectedMs = { idx, delta ->
                    val cur = selected.macroSteps.getOrNull(idx) ?: return@QuickMacroBar
                    val m = selected.macroSteps.toMutableList()
                    m[idx] = if (cur.type == MacroStepType.Wait) {
                        cur.copy(durationMs = (cur.durationMs + delta).coerceIn(MIN_MACRO_DELAY_MS, 5000))
                    } else {
                        cur.copy(delayAfterMs = (cur.delayAfterMs + delta).coerceIn(MIN_MACRO_DELAY_MS, 5000))
                    }
                    mapping = mapping.update(selected.id) { it.copy(macroSteps = m) }
                },
                onDupSelected = { idx ->
                    val cur = selected.macroSteps.getOrNull(idx) ?: return@QuickMacroBar
                    val copyStep = if (cur.type == MacroStepType.Wait) cur else cur.copy(
                        x = (cur.x + 0.04f).coerceIn(0f, 1f),
                        y = (cur.y + 0.04f).coerceIn(0f, 1f),
                        x2 = (cur.x2 + 0.04f).coerceIn(0f, 1f),
                        y2 = (cur.y2 + 0.04f).coerceIn(0f, 1f),
                    )
                    val m = selected.macroSteps.toMutableList()
                    m.add(idx + 1, copyStep)
                    mapping = mapping.update(selected.id) { it.copy(macroSteps = m) }
                    selectedMacroStepIdx = idx + 1
                    notice = "Duplicated Step #${idx + 1} → #${idx + 2}"
                },
                onDeleteSelected = { idx ->
                    val cur = selected.macroSteps.getOrNull(idx) ?: return@QuickMacroBar
                    lastDeletedStep = Triple(selected.id, idx, cur)
                    val m = selected.macroSteps.toMutableList().apply { removeAt(idx) }
                    mapping = mapping.update(selected.id) { it.copy(macroSteps = m) }
                    selectedMacroStepIdx = if (m.isEmpty()) null else idx.coerceAtMost(m.lastIndex)
                    notice = "Removed Step #${idx + 1} (tap Undo to restore)"
                },
                onTest = {
                    // Always auto-save the latest moved pins/keys/delays BEFORE running Test so closeEditor()
                    // reloads the exact updated layout AND preview uses the newest coordinates!
                    val withRef = mapping.copy(refW = w, refH = h)
                    mapping = withRef
                    historyState = historyStore.record(gamePackage, profiles.active.name, withRef, action = "Auto-saved macro before Test")
                    val updated = profiles.copy(profiles = profiles.profiles.map { if (it.id == profiles.activeId) it.copy(mapping = withRef) else it })
                    profiles = updated
                    repo.saveProfiles(gamePackage, updated)
                    val latestSteps = withRef.components.firstOrNull { it.id == selected.id }?.macroSteps ?: selected.macroSteps
                    onTestMacro(latestSteps.toList())
                    notice = "Saved & testing macro '${selected.label}'…"
                },
                onOpenPanel = { panelOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, start = 12.dp, end = 12.dp)
                    .zIndex(5f),
            )
        }

        // Top pick-mode banner when choosing a macro step's screen coordinate
        pickingMacroStep?.let { (_, idx, pickEnd) ->
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 82.dp)
                    .zIndex(5f),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xF51A1300),
                border = BorderStroke(1.5.dp, Color(0xFFFFD60A)),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (pickEnd) "Tap game screen for Step #${idx + 1} SWIPE END"
                        else "Tap game screen for Step #${idx + 1} position",
                        color = Color(0xFFFFD60A),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        "Cancel",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF333333))
                            .clickable {
                                pickingMacroStep = null
                                panelOpen = true
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // Compact telemetry pill at bottom-left showing REAL overlay dimensions so you can verify full edge-to-edge coverage!
        TelemetryStrip(
            totalCount = mapping.components.size,
            selected = selected,
            lastDelta = lastDragDelta,
            screenW = w,
            screenH = h,
            density = density,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp, bottom = 8.dp),
        )

        // Controles na tela:
        // - Segurar e arrastar apenas move (NUNCA reabre a aba lateral se ela estiver oculta!)
        // - 1 clique seleciona e já escuta a tecla
        // - Duplo clique no controle abre o painel de opções detalhadas dele
        // - Roda do mouse altera o tamanho
        // Focused Macro Editing Mode: while editing a Macro, HIDE all other keymapping circles
        // so ONLY the numbered macro pins (+ movable Macro Editor panel) are visible!
        val focusMacroOnly = selected?.type == MappingType.Macro
        mapping.components.forEach { c ->
            if (focusMacroOnly && c.id != selectedId) return@forEach
            val isSel = c.id == selectedId
            ControlGlyph(
                c = c,
                selected = isSel,
                listening = isSel && listening,
                onDelete = {
                    mapping = mapping.remove(c.id)
                    if (selectedId == c.id) select(null)
                },
                onSettings = {
                    paletteHidden = true
                    panelOpen = true
                },
                onResizeDrag = { d ->
                    mapping = mapping.update(c.id) { it.copy(size = (sizePx(it) + d * 2f).coerceIn(22 * density, minOf(w, h) * 0.9f)) }
                },
                modifier = Modifier
                    .pointerInput(c.id) {
                        detectDragGestures(
                            onDragStart = {
                                lastDragDelta = Offset.Zero
                                draggingControl = true
                                if (selectedId != c.id) select(c.id, autoListen = false, openPanel = false)
                            },
                            onDragEnd = { draggingControl = false },
                            onDragCancel = { draggingControl = false },
                        ) { change, drag ->
                            change.consume()
                            lastDragDelta = drag
                            mapping = mapping.update(c.id) {
                                it.copy(x = (it.x + drag.x).coerceIn(0f, w - sizePx(it)), y = (it.y + drag.y).coerceIn(0f, h - sizePx(it)))
                            }
                        }
                    }
                    .pointerInput(c.id) {
                        detectTapGestures(
                            onTap = {
                                paletteHidden = true
                                select(c.id, autoListen = true, openPanel = false)
                            },
                            onDoubleTap = {
                                paletteHidden = true
                                select(c.id, autoListen = true, openPanel = true)
                            },
                        )
                    }
                    .pointerInput(c.id) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.type == PointerEventType.Scroll) {
                                    val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                    mapping[c.id]?.let { resize(it, if (dy < 0) 1.08f else 0.92f) }
                                    e.changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
            )
        }

        // Fantasma do item sendo arrastado da paleta.
        ghost?.let { (item, pos) ->
            val sizeDp = item.type.defaultSizeDp()
            val px = sizeDp * density
            Box(
                Modifier
                    .zIndex(3f)
                    .offset { IntOffset((pos.x - px / 2).roundToInt(), (pos.y - px / 2).roundToInt()) }
                    .size(sizeDp.dp)
                    .background(Color(0xFF5C7CFF).copy(alpha = 0.55f), CircleShape)
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(item.icon), null, tint = Color.White, modifier = Modifier.size(22.dp)) }
        }

        // Barra superior central estilo GG Mouse Pro: Exit | Unfocus | Add | Configs | Reset | Save
        GgTopToolbar(
            profileName = profiles.active.name,
            addActive = !paletteHidden,
            canUndo = historyState.canUndo,
            canRedo = historyState.canRedo,
            logCount = historyState.entries.size,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp),
            onExit = onClose,
            onUndo = {
                val (next, entry) = historyStore.undo(gamePackage)
                if (entry != null) {
                    historyState = next
                    mapping = entry.mapping
                    val updated = commitToProfile()
                    profiles = updated
                    repo.saveProfiles(gamePackage, updated)
                    select(null)
                    notice = "↶ Undone to: ${entry.action}"
                }
            },
            onRedo = {
                val (next, entry) = historyStore.redo(gamePackage)
                if (entry != null) {
                    historyState = next
                    mapping = entry.mapping
                    val updated = commitToProfile()
                    profiles = updated
                    repo.saveProfiles(gamePackage, updated)
                    select(null)
                    notice = "↷ Redone: ${entry.action}"
                }
            },
            onLogs = {
                select(null)
                showLogsDialog = true
            },
            onUnfocus = {
                select(null)
                paletteHidden = true
            },
            onAdd = {
                select(null)
                paletteHidden = !paletteHidden
            },
            onConfigs = {
                select(null)
                showConfigsDialog = true
            },
            onReset = {
                val preset = repo.defaultPreset(w, h, density)
                historyState = historyStore.record(gamePackage, profiles.active.name, preset, action = "Loaded Sabiq A1 BedWars preset")
                mapping = preset
                select(null)
                notice = "Sabiq A1 BedWars preset loaded (press Save to keep it)"
            },
            onSave = {
                val withRef = mapping.copy(refW = w, refH = h)
                mapping = withRef
                historyState = historyStore.record(gamePackage, profiles.active.name, withRef)
                val updated = profiles.copy(profiles = profiles.profiles.map { if (it.id == profiles.activeId) it.copy(mapping = withRef) else it })
                repo.saveProfiles(gamePackage, updated)
                onClose()
            },
        )

        // Dica estilo GG Mouse Pro na parte inferior central da tela
        if (selected == null && paletteHidden && !showConfigsDialog) {
            Text(
                tr("Double-tap the screen to add a button · Double-tap a button for its settings", "Toque duplo na tela para criar um botão · Toque duplo no botão para abrir configurações"),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleSmall.copy(
                    shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 6f),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp, start = 24.dp, end = 24.dp),
            )
        }

        // Avisos (perfil exportado, importado, teclado ausente...).
        val warning = notice ?: if (!devices.hasKeyboard) stringResource(R.string.editor_no_keyboard) else null
        warning?.let {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 14.dp, bottom = 14.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xF00A0A0D),
                contentColor = Color.White,
                border = BorderStroke(1.dp, Color(0xFF24242E)),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(it, color = Color.White, style = MaterialTheme.typography.labelMedium)
                    if (notice != null) {
                        Text(
                            "✕",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { notice = null },
                        )
                    }
                }
            }
        }

        // Janelas centralizadas: paleta (botão "+") e opções do controle (engrenagem). Ficam quase
        // transparentes enquanto um controle é arrastado, para ver onde ele vai cair.
        val popupAlpha by animateFloatAsState(if (draggingControl || ghost != null) 0.12f else 1f, label = "popupAlpha")
        val popupMaxH = (h / density * 0.86f).dp
        if (!paletteHidden && !(panelOpen && selected != null)) {
            EditorPopup(
                modifier = Modifier
                    .align(Alignment.Center)
                    .zIndex(1f)
                    .alpha(popupAlpha)
                    .widthIn(max = 440.dp)
                    .heightIn(max = popupMaxH),
            ) {
                Palette(
                    onHide = { paletteHidden = true },
                    drawerLeft = drawerLeft,
                    onSwapSide = { swapDrawerSide() },
                    onTap = { item ->
                        addAt(item, Offset(w / 2, h / 2), openPanel = false)
                        paletteHidden = true
                    },
                    onDragMove = { item, pos -> ghost = item to pos },
                    onDrop = { item, pos ->
                        ghost = null
                        addAt(item, pos, openPanel = false)
                        paletteHidden = true
                    },
                    onDragCancel = { ghost = null },
                    onClearAll = {
                        mapping = HudMapping()
                        select(null)
                    },
                    onLoadPreset = {
                        mapping = repo.defaultPreset(w, h, density)
                        select(null)
                    },
                )
            }
        }
        if (panelOpen && selected != null && pickingMacroStep == null) {
            // Freely MOVABLE side-docked panel (drag its header anywhere on screen!)
            EditorPopup(
                modifier = Modifier
                    .align(if (drawerLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset { IntOffset(panelOffsetX.roundToInt(), panelOffsetY.roundToInt()) }
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .zIndex(2f)
                    .alpha(popupAlpha)
                    .width(276.dp)
                    .heightIn(max = popupMaxH),
            ) {
                ControlPanel(
                    c = selected,
                    all = mapping.components,
                    slot = slot,
                    listening = listening,
                    drawerLeft = drawerLeft,
                    onSwapSide = {
                        panelOffsetX = 0f
                        panelOffsetY = 0f
                        swapDrawerSide()
                    },
                    onDragPanel = { dx, dy ->
                        panelOffsetX = (panelOffsetX + dx).coerceIn(-w * 0.65f, w * 0.65f)
                        panelOffsetY = (panelOffsetY + dy).coerceIn(-h * 0.42f, h * 0.42f)
                    },
                    selectedMacroStepIdx = selectedMacroStepIdx,
                    canUndoMacroDelete = lastDeletedStep?.first == selected.id,
                    onSelectMacroStep = { selectedMacroStepIdx = it },
                    onUndoMacroDelete = {
                        val u = lastDeletedStep ?: return@ControlPanel
                        if (u.first == selected.id) {
                            val m = selected.macroSteps.toMutableList()
                            val pos = u.second.coerceIn(0, m.size)
                            m.add(pos, u.third)
                            mapping = mapping.update(selected.id) { it.copy(macroSteps = m) }
                            selectedMacroStepIdx = pos
                            lastDeletedStep = null
                        }
                    },
                    onDeleteMacroStep = { idx, step ->
                        lastDeletedStep = Triple(selected.id, idx, step)
                        if (selectedMacroStepIdx == idx) selectedMacroStepIdx = null
                    },
                    onHide = { panelOpen = false },
                    onListen = { startListening(it) },
                    onCancelListen = { cancelListening() },
                    onQuickKey = { keyCode -> assign(InputBinding.key(keyCode)) },
                    onMouse = { assign(InputBinding.mouse(it)) },
                    onClear = { assign(InputBinding.NONE) },
                    onSize = { dp -> mapping = mapping.update(selected.id) { it.copy(size = dp * density) } },
                    onNudge = { dx, dy ->
                        mapping = mapping.update(selected.id) {
                            it.copy(x = (it.x + dx * density).coerceIn(0f, w - sizePx(it)), y = (it.y + dy * density).coerceIn(0f, h - sizePx(it)))
                        }
                    },
                    onInterval = { ms -> mapping = mapping.update(selected.id) { it.copy(intervalMs = ms) } },
                    onSensitivity = { v -> mapping = mapping.update(selected.id) { it.copy(sensitivity = v) } },
                    onUpdate = { change -> mapping = mapping.update(selected.id, change) },
                    onPickMacroStep = { stepIdx ->
                        panelOpen = false
                        pickingMacroStep = Triple(selected.id, stepIdx, false)
                        notice = "Tap game screen to place Step #${stepIdx + 1}"
                    },
                    onTestMacro = {
                        panelOpen = false
                        // Auto-save latest moved pins/keys/delays BEFORE closing editor & running Test!
                        val withRef = mapping.copy(refW = w, refH = h)
                        mapping = withRef
                        historyState = historyStore.record(gamePackage, profiles.active.name, withRef, action = "Auto-saved macro before Test")
                        val updated = profiles.copy(profiles = profiles.profiles.map { if (it.id == profiles.activeId) it.copy(mapping = withRef) else it })
                        profiles = updated
                        repo.saveProfiles(gamePackage, updated)
                        val latestSteps = withRef.components.firstOrNull { it.id == selected.id }?.macroSteps ?: selected.macroSteps
                        onTestMacro(latestSteps.toList())
                        notice = "Saved & testing macro '${selected.label}'..."
                    },
                    onDuplicate = { mapping = mapping.duplicate(selected.id, 16 * density); select(mapping.components.last().id) },
                    onDelete = { mapping = mapping.remove(selected.id); select(null) },
                    onDone = { select(null) },
                )
            }
        }

        // Permanent Keymapping Logs & Restore Modal
        if (showLogsDialog) {
            KeymapLogsModal(
                state = historyState,
                onDismiss = { showLogsDialog = false },
                onRestore = { entryId ->
                    val (updatedHist, restored) = historyStore.restore(gamePackage, entryId)
                    if (restored != null) {
                        historyState = updatedHist
                        mapping = restored.mapping
                        val updatedProf = commitToProfile()
                        profiles = updatedProf
                        repo.saveProfiles(gamePackage, updatedProf)
                        showLogsDialog = false
                        notice = "Restored: ${restored.action}"
                    }
                },
                onClearLogs = {
                    historyStore.clear(gamePackage)
                    historyState = historyStore.ensureSeeded(gamePackage, profiles.active.name, mapping)
                    notice = "History cleared (current mapping kept)"
                },
            )
        }

        // Modal completo de Gerenciamento de Configs (Criar, Renomear, Duplicar, Exportar, Compartilhar, Importar código, Salvar arquivo)
        if (showConfigsDialog) {
            ConfigManagerModal(
                profiles = commitToProfile(),
                onTyping = onTyping,
                onDismiss = {
                    onTyping(false)
                    showConfigsDialog = false
                },
                onSwitch = { id ->
                    val updated = commitToProfile().copy(activeId = id)
                    profiles = updated
                    mapping = updated.active.mapping
                    repo.saveProfiles(gamePackage, updated)
                    select(null)
                    notice = tr("Config '${updated.active.name}' loaded", "Config '${updated.active.name}' carregada")
                },
                onCreateNew = { name, usePreset ->
                    val initial = if (usePreset) repo.defaultPreset(w, h, density) else HudMapping()
                    val cleanName = name.ifBlank { "Config ${profiles.profiles.size + 1}" }.take(40)
                    val p = Profile(MappingRepository.newId(), cleanName, initial)
                    val updated = commitToProfile().let { it.copy(activeId = p.id, profiles = it.profiles + p) }
                    profiles = updated
                    mapping = p.mapping
                    repo.saveProfiles(gamePackage, updated)
                    select(null)
                    notice = tr("Config '$cleanName' created and saved", "Config '$cleanName' criada e salva")
                },
                onDuplicate = {
                    val base = commitToProfile()
                    val p = base.active.copy(
                        id = MappingRepository.newId(),
                        name = "${base.active.name} (cópia)".take(40),
                    )
                    val updated = base.copy(activeId = p.id, profiles = base.profiles + p)
                    profiles = updated
                    mapping = p.mapping
                    repo.saveProfiles(gamePackage, updated)
                    notice = tr("Config '${p.name}' duplicated", "Config '${p.name}' duplicada")
                },
                onRename = { newName ->
                    val clean = newName.trim().take(40)
                    if (clean.isNotEmpty()) {
                        val updated = commitToProfile().let { gp ->
                            gp.copy(profiles = gp.profiles.map { if (it.id == gp.activeId) it.copy(name = clean) else it })
                        }
                        profiles = updated
                        repo.saveProfiles(gamePackage, updated)
                        notice = tr("Renamed to '$clean'", "Renomeado para '$clean'")
                    }
                },
                onDelete = { id ->
                    val base = commitToProfile()
                    if (base.profiles.size > 1) {
                        val rest = base.profiles.filterNot { it.id == id }
                        val nextActive = if (base.activeId == id) rest.first().id else base.activeId
                        val updated = base.copy(activeId = nextActive, profiles = rest)
                        profiles = updated
                        mapping = updated.active.mapping
                        repo.saveProfiles(gamePackage, updated)
                        select(null)
                        notice = tr("Config removed", "Config removida")
                    }
                },
                onExportClipboard = {
                    val currentProfile = commitToProfile().active.copy(mapping = mapping)
                    val code = repo.export(currentProfile, gamePackage)
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Config", code))
                    notice = "Config code for '${currentProfile.name}' copied!"
                },
                onShareConfig = {
                    val currentProfile = commitToProfile().active.copy(mapping = mapping)
                    runCatching {
                        repo.shareConfigFile(context, currentProfile, gamePackage)
                        notice = "Sharing ${currentProfile.name}.sabiqcfg..."
                    }.onFailure {
                        val code = repo.export(currentProfile, gamePackage)
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Config", code))
                        notice = "Config code copied to share!"
                    }
                },
                onSaveFile = {
                    val currentProfile = commitToProfile().active.copy(mapping = mapping)
                    runCatching {
                        val file = repo.saveConfigFile(context, currentProfile, gamePackage)
                        val code = repo.export(currentProfile, gamePackage)
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Config", code))
                        notice = "Saved: ${file.name} (code copied too)"
                    }.onFailure {
                        notice = "Could not save file: ${it.message}"
                    }
                },
                onImportText = { rawText ->
                    val text = rawText.ifBlank {
                        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                        clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    }
                    val p = repo.import(text, w, h, density)
                    if (p == null) {
                        notice = "Rejected: not a Sabiq A1 / Klyro / BlueStacks .cfg"
                        false
                    } else {
                        val updated = commitToProfile().let { it.copy(activeId = p.id, profiles = it.profiles + p) }
                        profiles = updated
                        mapping = p.mapping
                        repo.saveProfiles(gamePackage, updated)
                        notice = "Config '${p.name}' imported (${p.mapping.components.size} controls)!"
                        true
                    }
                },
                exportCodeProvider = {
                    repo.export(commitToProfile().active.copy(mapping = mapping), gamePackage)
                },
            )
        }
    }
}

/** Barra de telemetria horizontal estilo GG Mouse Pro: P: i/N | dX | dY | Xv | Yv | Prs: 1.0 | Size */
@Composable
private fun TelemetryStrip(
    totalCount: Int,
    selected: MappingComponent?,
    lastDelta: Offset,
    screenW: Float,
    screenH: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val sizeScale = selected?.let {
        val px = if (it.size > 0) it.size else it.type.defaultSizeDp() * density
        px / (it.type.defaultSizeDp() * density)
    } ?: 1f
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = Color(0xCC0A0C12),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val txtStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
            Text("${screenW.toInt()}×${screenH.toInt()}", style = txtStyle, color = Color(0xFF34D399))
            Text("P: ${if (selected != null) 1 else 0}/$totalCount", style = txtStyle, color = Color(0xFFFFD60A))
            Text("X: ${(selected?.x ?: 0f).toInt()}", style = txtStyle, color = Color.White)
            Text("Y: ${(selected?.y ?: 0f).toInt()}", style = txtStyle, color = Color.White)
            Text("Sz: %.1f".format(sizeScale), style = txtStyle, color = Color(0xFF60A5FA))
        }
    }
}

/** Barra superior centralizada estilo GG Mouse Pro (Exit | Unfocus | Add | Configs | Reset | Save). */
@Composable
private fun GgTopToolbar(
    profileName: String,
    addActive: Boolean,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    logCount: Int = 0,
    modifier: Modifier = Modifier,
    onExit: () -> Unit,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onLogs: () -> Unit = {},
    onUnfocus: () -> Unit,
    onAdd: () -> Unit,
    onConfigs: () -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
        color = Color(0xEB0A0A0D),
        contentColor = Color.White,
        tonalElevation = 8.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.klyro_logo),
                contentDescription = "Sabiq A1 Gaming",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .padding(start = 2.dp, end = 3.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .border(1.dp, Color(0xFFFFD60A), CircleShape),
            )
            ToolbarAction(icon = R.drawable.arrow_back_24px, label = "Exit", onClick = onExit)
            ToolbarTextAction("↶", enabled = canUndo, onClick = onUndo)
            ToolbarTextAction("↷", enabled = canRedo, onClick = onRedo)
            ToolbarTextAction("Log", enabled = true, badge = if (logCount > 0) "$logCount" else null, onClick = onLogs)
            ToolbarAction(icon = R.drawable.gi_unlock, label = "Unfocus", onClick = onUnfocus)
            ToolbarAction(icon = R.drawable.add_24px, label = "Add", highlighted = addActive, onClick = onAdd)
            ToolbarAction(icon = R.drawable.settings_24px, label = "Configs ($profileName)", onClick = onConfigs)
            ToolbarAction(icon = R.drawable.gi_reload, label = "Reset", onClick = onReset)
            ToolbarAction(icon = R.drawable.check_circle_24px, label = "Save", highlighted = true, onClick = onSave)
        }
    }
}

@Composable
private fun ToolbarTextAction(label: String, enabled: Boolean, badge: String? = null, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (badge != null) "$label($badge)" else label,
            fontSize = if (label.length > 1) 10.5.sp else 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (enabled) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.25f),
        )
    }
}

/** Permanent Keymapping Logs viewer modal: inspect every timestamped change & restore any snapshot in 1 tap! */
@Composable
private fun KeymapLogsModal(
    state: gg.klyro.mapper.mapping.KeymapHistoryState,
    onDismiss: () -> Unit,
    onRestore: (String) -> Unit,
    onClearLogs: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .heightIn(max = 360.dp)
                .padding(16.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFA111520),
            border = BorderStroke(1.dp, Color(0xFFFFD60A).copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keymapping Logs (${state.entries.size})", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text("Permanent history · Tap Restore to switch back to any version", fontSize = 10.sp, color = Color.White.copy(alpha = 0.65f))
                    }
                    Text(
                        "Clear",
                        fontSize = 10.5.sp,
                        color = Color(0xFFFF6B6B),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClearLogs).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        "✕",
                        fontSize = 15.sp,
                        color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onDismiss).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.entries.isEmpty()) {
                        Text("No history recorded yet.", fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f))
                    } else {
                        state.entries.asReversed().forEachIndexed { revIdx, entry ->
                            val realIdx = state.entries.lastIndex - revIdx
                            val isCurrent = realIdx == state.cursor
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurrent) Color(0xFF1F273B) else Color(0xFF171B26),
                                border = BorderStroke(1.dp, if (isCurrent) Color(0xFF38BDF8) else Color(0xFF282E40)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            (if (isCurrent) "● CURRENT · " else "") + entry.action,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isCurrent) Color(0xFF38BDF8) else Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (entry.details.isNotBlank()) {
                                            Text(entry.details, fontSize = 9.5.sp, color = Color(0xFFFFD60A).copy(alpha = 0.9f), maxLines = 2)
                                        }
                                        Text(
                                            "${entry.formattedTime()} · ${entry.profileName} · ${entry.mapping.components.size} controls",
                                            fontSize = 9.sp,
                                            color = Color.White.copy(alpha = 0.55f),
                                        )
                                    }
                                    if (!isCurrent) {
                                        Surface(
                                            onClick = { onRestore(entry.id) },
                                            shape = RoundedCornerShape(7.dp),
                                            color = Color(0xFF263B70),
                                        ) {
                                            Text("Restore", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarAction(
    icon: Int,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (highlighted) Color(0xFF60A5FA) else Color.White
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Modal completo de Gerenciamento de Configs (Criar, Exportar, Enviar/Compartilhar, Importar/Colar, Duplicar, Renomear, Excluir). */
@Composable
private fun ConfigManagerModal(
    profiles: GameProfiles,
    onTyping: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSwitch: (String) -> Unit,
    onCreateNew: (String, Boolean) -> Unit,
    onDuplicate: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit,
    onExportClipboard: () -> Unit,
    onShareConfig: () -> Unit,
    onSaveFile: () -> Unit,
    onImportText: (String) -> Boolean,
    exportCodeProvider: () -> String,
) {
    var newConfigName by remember { mutableStateOf("") }
    var useFpsPreset by remember { mutableStateOf(true) }
    var renameText by remember(profiles.activeId) { mutableStateOf(profiles.active.name) }
    var importCode by remember { mutableStateOf("") }
    var showExportPreview by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { onTyping(true) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .width(560.dp)
                .heightIn(max = 430.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFA0A0A0D),
            contentColor = Color.White,
            border = BorderStroke(1.dp, Color(0xFF24242E)),
            tonalElevation = 12.dp,
        ) {
            Column(
                Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Cabeçalho
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Text(
                            "Configs & Profiles",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            "Made By Sabiq A1 Gaming · Share .sabiqcfg or import BlueStacks .cfg",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFFD60A),
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(painterResource(R.drawable.close_24px), contentDescription = tr("Close", "Fechar"), tint = Color.White)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // 1. Lista de Configs salvas
                Text(tr("Saved configs (${profiles.profiles.size})", "Suas Configs salvas (${profiles.profiles.size})"), style = MaterialTheme.typography.labelLarge, color = Color.White)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    profiles.profiles.forEach { p ->
                        val isActive = p.id == profiles.activeId
                        Surface(
                            onClick = { onSwitch(p.id) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
                            border = BorderStroke(1.dp, if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column {
                                    Text(p.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                    Text(tr("${p.mapping.components.size} buttons", "${p.mapping.components.size} botões"), style = MaterialTheme.typography.labelSmall)
                                }
                                if (profiles.profiles.size > 1) {
                                    Icon(
                                        painterResource(R.drawable.trash_24px),
                                        contentDescription = tr("Delete", "Excluir"),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onDelete(p.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Ações da Config Ativa (Renomear, Duplicar, Exportar, Compartilhar, Salvar Arquivo)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Active config: ${profiles.active.name}", "Config ativa: ${profiles.active.name}"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = renameText,
                                onValueChange = { renameText = it.take(40) },
                                label = { Text(tr("Config name", "Nome da config")) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(onClick = { onRename(renameText) }, shape = RoundedCornerShape(12.dp)) {
                                Text(tr("Rename", "Renomear"))
                            }
                            OutlinedButton(onClick = onDuplicate, shape = RoundedCornerShape(12.dp)) {
                                Text(tr("Duplicate", "Duplicar"))
                            }
                        }

                        // Botões de Exportar / Enviar / Compartilhar / Salvar
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = onExportClipboard,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(tr("Copy code", "Copiar Código"), fontWeight = FontWeight.Bold)
                            }
                            FilledTonalButton(
                                onClick = onShareConfig,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(painterResource(R.drawable.open_in_new_24px), null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share .sabiqcfg", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onSaveFile,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Save file")
                            }
                        }

                        TextButton(onClick = { showExportPreview = !showExportPreview }) {
                            Text(if (showExportPreview) "Hide code ▲" else "Show code ▼")
                        }
                        if (showExportPreview) {
                            OutlinedTextField(
                                value = exportCodeProvider(),
                                onValueChange = {},
                                readOnly = true,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // 3. Criar Nova Config
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("New config", "Criar Nova Config"), style = MaterialTheme.typography.labelLarge, color = Color.White)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newConfigName,
                                onValueChange = { newConfigName = it.take(40) },
                                placeholder = { Text("e.g. BedWars 1v1, Skywars...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = useFpsPreset,
                                onClick = { useFpsPreset = !useFpsPreset },
                                label = { Text(if (useFpsPreset) "BedWars preset" else "Blank") },
                            )
                            Button(
                                onClick = {
                                    onCreateNew(newConfigName, useFpsPreset)
                                    newConfigName = ""
                                },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(painterResource(R.drawable.add_24px), null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("Create", "Criar"))
                            }
                        }
                    }
                }

                // 4. Importar Config (Colar código JSON)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Import a config", "Importar Config recebida"), style = MaterialTheme.typography.labelLarge, color = Color.White)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = importCode,
                                onValueChange = { importCode = it },
                                placeholder = { Text("Paste SABIQ-V1: code or BlueStacks .cfg JSON...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(
                                onClick = {
                                    if (onImportText(importCode)) importCode = ""
                                },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(tr("Import", "Importar"))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Paleta de controles: arrastar até o jogo (ou tocar para pôr no centro). */
@Composable
private fun Palette(
    onHide: () -> Unit,
    drawerLeft: Boolean,
    onSwapSide: () -> Unit,
    onTap: (PaletteItem) -> Unit,
    onDragMove: (PaletteItem, Offset) -> Unit,
    onDrop: (PaletteItem, Offset) -> Unit,
    onDragCancel: () -> Unit,
    onClearAll: () -> Unit,
    onLoadPreset: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.palette_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    tr("Double-tap the screen or drag from here", "Toque duplo na tela ou arraste daqui"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FilledTonalButton(
                onClick = onHide,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text("✕", style = MaterialTheme.typography.labelMedium)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FilledTonalButton(
                onClick = onLoadPreset,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text("BedWars preset", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onClearAll,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(tr("Clear", "Limpar tela"), style = MaterialTheme.typography.labelMedium)
            }
        }

        PALETTE.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { item ->
                    var origin by remember { mutableStateOf(Offset.Zero) }
                    var pos by remember { mutableStateOf(Offset.Zero) }
                    Column(
                        Modifier
                            .weight(1f)
                            .height(82.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
                            .onGloballyPositioned { origin = it.positionInRoot() }
                            .pointerInput(item) { detectTapGestures { onTap(item) } }
                            .pointerInput(item) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                        ?: return@awaitEachGesture
                                    pos = origin + first.position
                                    onDragMove(item, pos)
                                    val ended = drag(first.id) { change ->
                                        change.consume()
                                        pos = origin + change.position
                                        onDragMove(item, pos)
                                    }
                                    if (ended) onDrop(item, pos) else onDragCancel()
                                }
                            }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(item.icon),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            stringResource(item.name),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                        )
                    }
                }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlPanel(
    c: MappingComponent,
    all: List<MappingComponent>,
    slot: Slot,
    listening: Boolean,
    drawerLeft: Boolean = false,
    onSwapSide: () -> Unit = {},
    onDragPanel: (Float, Float) -> Unit = { _, _ -> },
    selectedMacroStepIdx: Int? = null,
    canUndoMacroDelete: Boolean = false,
    onSelectMacroStep: (Int) -> Unit = {},
    onUndoMacroDelete: () -> Unit = {},
    onDeleteMacroStep: (Int, MacroStep) -> Unit = { _, _ -> },
    onHide: () -> Unit,
    onListen: (Slot) -> Unit,
    onCancelListen: () -> Unit,
    onQuickKey: (Int) -> Unit,
    onMouse: (MouseButton) -> Unit,
    onClear: () -> Unit,
    onSize: (Float) -> Unit,
    onNudge: (Float, Float) -> Unit,
    onInterval: (Int) -> Unit,
    onSensitivity: (Float) -> Unit,
    onUpdate: ((MappingComponent) -> MappingComponent) -> Unit,
    onPickMacroStep: (Int) -> Unit,
    onTestMacro: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    val density = LocalDensity.current.density
    Column(
        Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Draggable header bar — drag anywhere on it to move the Macro / Control Editor panel freely!
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onDragPanel(drag.x, drag.y)
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("⋮⋮", fontSize = 13.sp, color = Color(0xFFFFD60A).copy(alpha = 0.8f), fontWeight = FontWeight.Bold)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(typeName(c.type)) + if (c.label.isNotBlank()) " · ${c.label}" else "",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (listening) tr("Waiting for a key…", "Aguardando tecla…") else tr("Drag header to move panel", "Arraste para mover"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onSwapSide,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(28.dp),
            ) {
                Text(if (drawerLeft) "→" else "←", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            FilledTonalButton(
                onClick = onHide,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text("✕", style = MaterialTheme.typography.labelMedium)
            }
        }

        // Show Macro Step Editor RIGHT AT THE TOP when editing an existing Macro!
        if (c.type == MappingType.Macro) {
            MacroStepEditorSection(
                c = c,
                selectedStepIdx = selectedMacroStepIdx,
                canUndo = canUndoMacroDelete,
                onSelectStep = onSelectMacroStep,
                onUndo = onUndoMacroDelete,
                onDeleteNotify = onDeleteMacroStep,
                onUpdate = onUpdate,
                onPickStep = onPickMacroStep,
                onTest = onTestMacro,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }

        // Atribuição de tecla
        if (c.type == MappingType.Dpad) {
            Text(stringResource(R.string.panel_dpad_keys), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            val names = listOf(R.string.dir_up, R.string.dir_left, R.string.dir_down, R.string.dir_right)
            c.dpad.all().forEachIndexed { i, b ->
                BindingRow(
                    title = stringResource(names[i]),
                    binding = b,
                    listening = listening && slot == Slot.Dpad(i),
                    onDefine = { onListen(Slot.Dpad(i)) },
                )
            }
            if (listening) {
                TextButton(onClick = onCancelListen, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(R.string.panel_cancel_listen))
                }
            }
        } else if (c.type == MappingType.WheelCycle) {
            PanelLabel(tr("Buttons in the cycle", "Botões do ciclo"), null)
            Text(
                tr("Tap the buttons in order. Wheel forward goes to the next, back goes to the previous.", "Toque nos botões na ordem. Rodinha pra frente vai pro próximo, pra trás volta um."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val options = all.filter { it.id != c.id && it.type in setOf(MappingType.Button, MappingType.FireButton, MappingType.RepeatTap) }
            if (options.isEmpty()) {
                Text(tr("Add some tap buttons first.", "Adicione botões de toque primeiro."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                options.forEach { o ->
                    val pos = c.cycleIds.indexOf(o.id)
                    val on = pos >= 0
                    Surface(
                        onClick = {
                            onUpdate { it.copy(cycleIds = if (on) it.cycleIds - o.id else it.cycleIds + o.id) }
                        },
                        shape = RoundedCornerShape(6.dp),
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            (if (on) "${pos + 1}. " else "") + (if (o.binding.isSet) o.binding.label() else (o.label.ifBlank { "…" })),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        } else if (c.type == MappingType.Aim) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                contentColor = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    tr("View control (360° aim): place it on a free part of the camera area (right side). While the mouse is locked (Ctrl), moving the mouse turns the camera from this point.", "Controle View (Mira 360°): coloque na área livre da câmera (lado direito da tela). Quando o mouse estiver travado (Ctrl), mexer o mouse gira a visão do jogo a partir deste ponto."),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    modifier = Modifier.padding(10.dp),
                )
            }
        } else {
            Text(
                stringResource(
                    when (c.type) {
                        MappingType.MouseUnlock -> R.string.panel_unlock_key
                        else -> R.string.panel_binding
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            BindingRow(
                title = stringResource(R.string.panel_key),
                binding = c.binding,
                listening = listening,
                onDefine = { if (listening) onCancelListen() else onListen(Slot.Main) },
            )

            CollapsibleSection(
                title = tr("Far / System Keys", "Teclas especiais"),
                initiallyExpanded = false,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    QUICK_KEYS.forEach { (label, code) ->
                        val selectedKey = c.binding.mouse == MouseButton.None &&
                            c.binding.keyCode != AndroidKeyEvent.KEYCODE_UNKNOWN &&
                            normalizeKeyCode(c.binding.keyCode) == normalizeKeyCode(code)
                        Surface(
                            onClick = { onQuickKey(code) },
                            shape = RoundedCornerShape(6.dp),
                            color = if (selectedKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (selectedKey) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(
                                1.dp,
                                if (selectedKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            CollapsibleSection(
                title = "Mouse Buttons",
                initiallyExpanded = false,
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    val allowedMouse = if (c.type == MappingType.MouseUnlock) {
                        listOf(MouseButton.Right to "M-R", MouseButton.Middle to "M-M", MouseButton.Side1 to "M4", MouseButton.Side2 to "M5")
                    } else {
                        listOf(
                            MouseButton.Left to "M-L",
                            MouseButton.Right to "M-R",
                            MouseButton.Middle to "M-M",
                            MouseButton.Side1 to "M4",
                            MouseButton.Side2 to "M5",
                            MouseButton.WheelUp to "Whl↑",
                            MouseButton.WheelDown to "Whl↓",
                        )
                    }
                    allowedMouse.forEach { (b, name) ->
                        val isSel = c.binding.mouse == b
                        FilterChip(
                            selected = isSel,
                            onClick = { onMouse(b) },
                            label = { Text(name, fontSize = 11.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal) },
                            shape = RoundedCornerShape(10.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
                    }
                }
            }

            // Optional chord / leader key (like BlueStacks `F9 + R`, `F9 + E`, `F9 + L`)!
            if (c.binding.mouse == MouseButton.None && c.binding.keyCode != AndroidKeyEvent.KEYCODE_UNKNOWN && c.type != MappingType.MouseUnlock) {
                CollapsibleSection(
                    title = "Hold Combo Key (Optional)",
                    initiallyExpanded = c.binding.chordKeyCode != AndroidKeyEvent.KEYCODE_UNKNOWN,
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(
                            AndroidKeyEvent.KEYCODE_UNKNOWN to "None",
                            AndroidKeyEvent.KEYCODE_F9 to "F9+",
                            AndroidKeyEvent.KEYCODE_F8 to "F8+",
                            AndroidKeyEvent.KEYCODE_CTRL_LEFT to "Ctrl+",
                            AndroidKeyEvent.KEYCODE_SHIFT_LEFT to "Shift+",
                            AndroidKeyEvent.KEYCODE_ALT_LEFT to "Alt+",
                        ).forEach { (code, name) ->
                            val active = c.binding.chordKeyCode == code
                            Surface(
                                onClick = {
                                    onUpdate { it.copy(binding = it.binding.copy(chordKeyCode = code)) }
                                },
                                shape = RoundedCornerShape(6.dp),
                                color = if (active) Color(0xFFFFD60A) else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    name,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color.Black else Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onClear, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(R.string.panel_clear_binding))
                }
                if (listening) {
                    TextButton(onClick = onCancelListen, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.panel_cancel_listen))
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        val sizeDp = if (c.size > 0) c.size / density else c.type.defaultSizeDp().toFloat()
        Text(stringResource(R.string.panel_size, sizeDp.toInt()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        KlyroSlider(value = sizeDp.coerceIn(22f, 260f), range = 22f..260f, onChange = onSize)

        Text(stringResource(R.string.panel_position), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NudgeButton("←") { onNudge(-1f, 0f) }
            NudgeButton("↑") { onNudge(0f, -1f) }
            NudgeButton("↓") { onNudge(0f, 1f) }
            NudgeButton("→") { onNudge(1f, 0f) }
        }

        when (c.type) {
            MappingType.Macro -> Unit // Shown at top of panel for instant access!
            MappingType.WheelReset -> {
                Text(
                    "Resets all Wheel Cycle slot trackers back to Slot 1 (just like F8 in Sabiq's AHK script).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MappingType.RepeatTap -> {
                Text(
                    "Repeat Tap / Autoclicker is disabled in BG-Safe mode (Blockman GO policy).",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFFD60A),
                )
            }
            MappingType.Aim -> {
                PanelLabel("Horizontal speed (X)", "%.2f".format(c.sensitivity))
                KlyroSlider(value = c.sensitivity, range = 0.2f..4f, onChange = onSensitivity)
                PanelLabel("Vertical speed (Y)", "%.2f".format(c.sensitivityY))
                KlyroSlider(value = c.sensitivityY, range = 0.2f..4f, onChange = { v -> onUpdate { it.copy(sensitivityY = v) } })
                PanelSwitch(
                    "Release when mouse stops",
                    "Lifts finger briefly after stopping mouse movement",
                    c.releaseIdle,
                ) { on -> onUpdate { it.copy(releaseIdle = on) } }
            }
            MappingType.FireButton -> {
                Text(
                    "BG-Safe: Rapid-fire / autoclicker is disabled to keep your Blockman GO account safe.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFD60A),
                )
            }
            MappingType.Dpad -> {
                Text(
                    stringResource(R.string.panel_dpad_reach, (c.sensitivity * 100).toInt()),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                KlyroSlider(value = c.sensitivity, range = 0.3f..1f, onChange = onSensitivity)
            }
            else -> Unit
        }

        if (c.type in setOf(MappingType.Button, MappingType.FireButton, MappingType.RepeatTap)) {
            PanelLabel(tr("Trigger", "Disparo"), null)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    Trigger.Press to tr("Hold", "Segurar"),
                    Trigger.Tap to tr("Tap", "Toque"),
                    Trigger.Hold to tr("Long", "Longo"),
                    Trigger.DoubleTap to tr("Double", "Duplo"),
                ).forEach { (t, name) ->
                    PanelChip(name, c.trigger == t, Modifier.weight(1f)) { onUpdate { it.copy(trigger = t) } }
                }
            }
            if (c.trigger == Trigger.Tap || c.trigger == Trigger.Hold) {
                PanelLabel(tr("Hold time", "Tempo de segurar"), "${c.holdMs} ms")
                KlyroSlider(value = c.holdMs.toFloat(), range = 150f..1000f, onChange = { v -> onUpdate { it.copy(holdMs = v.toInt()) } })
            }
        }
        if (c.type == MappingType.LayerSwitch) {
            PanelLabel(tr("Turns on layer", "Liga a camada"), null)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                (1..3).forEach { l -> PanelChip("L$l", c.targetLayer == l, Modifier.weight(1f)) { onUpdate { it.copy(targetLayer = l) } } }
            }
        } else {
            PanelLabel(tr("Layer", "Camada"), null)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                PanelChip(tr("Always", "Sempre"), c.layer == 0, Modifier.weight(1.4f)) { onUpdate { it.copy(layer = 0) } }
                (1..3).forEach { l -> PanelChip("L$l", c.layer == l, Modifier.weight(1f)) { onUpdate { it.copy(layer = l) } } }
            }
        }

        PanelLabel(tr("Color", "Cor"), null)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BUTTON_COLORS.forEach { argb ->
                val sel = c.color == argb
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (argb == 0L) Color(0xFF1B2333) else Color(argb.toInt()))
                        .border(if (sel) 2.dp else 1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.25f), CircleShape)
                        .clickable { onUpdate { it.copy(color = argb) } },
                    contentAlignment = Alignment.Center,
                ) { if (argb == 0L) Text("A", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onDuplicate, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                Text(stringResource(R.string.panel_duplicate))
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(painterResource(R.drawable.trash_24px), null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.remove))
            }
        }
        Button(onClick = onHide, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Icon(painterResource(R.drawable.check_24px), null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.panel_done), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun BindingRow(title: String, binding: InputBinding, listening: Boolean, onDefine: () -> Unit) {
    Surface(
        onClick = onDefine,
        shape = RoundedCornerShape(14.dp),
        color = if (listening) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            if (listening) 2.dp else 1.dp,
            if (listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (listening) stringResource(R.string.panel_waiting) else binding.label(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        listening -> MaterialTheme.colorScheme.primary
                        !binding.isSet -> Color(0xFFFF6B6B)
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            FilledTonalButton(
                onClick = onDefine,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(if (listening) tr("Listening…", "Ouvindo…") else stringResource(R.string.panel_define_key), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun NudgeButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.size(44.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun typeName(t: MappingType) = when (t) {
    MappingType.Button -> R.string.type_tap
    MappingType.RepeatTap -> R.string.type_repeat
    MappingType.Dpad -> R.string.type_dpad
    MappingType.Aim -> R.string.type_aim
    MappingType.FireButton -> R.string.type_fire
    MappingType.MouseUnlock -> R.string.type_unlock
    MappingType.LayerSwitch -> R.string.type_layer
    MappingType.WheelCycle -> R.string.type_wheel_cycle
    MappingType.WheelReset -> R.string.type_wheel_reset
    MappingType.Macro -> R.string.type_macro
}

/** Sleek floating bar shown over Blockman GO when a Macro is selected (panel closed) so pins stay draggable! */
@Composable
private fun QuickMacroBar(
    macro: MappingComponent,
    selectedStepIdx: Int?,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onAddTap: () -> Unit,
    onAddSwipe: () -> Unit,
    onAddWait: () -> Unit,
    onMoveSelected: (Int) -> Unit,
    onAdjustSelectedMs: (Int, Int) -> Unit,
    onDupSelected: (Int) -> Unit,
    onDeleteSelected: (Int) -> Unit,
    onTest: () -> Unit,
    onOpenPanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selStep = selectedStepIdx?.let { macro.macroSteps.getOrNull(it) }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xF012141E),
        border = BorderStroke(1.2.dp, Color(0xFFFFD60A).copy(alpha = 0.7f)),
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                Text(
                    "⚡ ${macro.label.ifBlank { "Macro" }} (${macro.macroSteps.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFFFFD60A),
                )
                QuickMacroChip("+ Tap", Color(0xFF2B2200), Color(0xFFFFD60A), onAddTap)
                QuickMacroChip("+ Swipe", Color(0xFF2B2200), Color(0xFFFFD60A), onAddSwipe)
                QuickMacroChip("+ Wait", Color(0xFF242838), Color.White, onAddWait)
                QuickMacroChip("▶ Test", Color(0xFF103828), Color(0xFF34D399), onTest)
                if (canUndo) {
                    QuickMacroChip("↶ Undo", Color(0xFF332610), Color(0xFFFACC15), onUndo)
                }
                QuickMacroChip("Steps ⚙", Color(0xFF263B70), Color.White, onOpenPanel)
            }
            if (selStep != null && selectedStepIdx != null) {
                val msVal = if (selStep.type == MacroStepType.Wait) selStep.durationMs else selStep.delayAfterMs
                val info = when (selStep.type) {
                    MacroStepType.Tap -> "#${selectedStepIdx + 1} Tap (${(selStep.x * 100).toInt()}%,${(selStep.y * 100).toInt()}%)"
                    MacroStepType.Swipe -> "#${selectedStepIdx + 1} Swipe (${(selStep.x * 100).toInt()},${(selStep.y * 100).toInt()})→(${(selStep.x2 * 100).toInt()},${(selStep.y2 * 100).toInt()})"
                    MacroStepType.Wait -> "#${selectedStepIdx + 1} Wait ${msVal}ms"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Text(info, fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    if (selStep.type != MacroStepType.Wait) {
                        QuickMacroChip("Pick spot", Color(0xFF2B2200), Color(0xFFFFD60A)) { onMoveSelected(selectedStepIdx) }
                        Text("${msVal}ms", fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.75f))
                    }
                    QuickMacroChip("−25", Color(0xFF2A2E3E), Color.White) { onAdjustSelectedMs(selectedStepIdx, -25) }
                    QuickMacroChip("+25", Color(0xFF2A2E3E), Color.White) { onAdjustSelectedMs(selectedStepIdx, 25) }
                    QuickMacroChip("Dup", Color(0xFF2A2E3E), Color.White) { onDupSelected(selectedStepIdx) }
                    QuickMacroChip("✕", Color(0xFF3A161A), Color(0xFFFF6B6B)) { onDeleteSelected(selectedStepIdx) }
                }
            } else {
                Text(
                    "Drag any numbered pin on screen to change click spot · Tap pin for step options",
                    fontSize = 9.sp,
                    color = Color.White.copy(alpha = 0.65f),
                )
            }
        }
    }
}

@Composable
private fun QuickMacroChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(7.dp),
        color = bg,
        border = BorderStroke(0.8.dp, fg.copy(alpha = 0.4f)),
    ) {
        Text(
            label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Visual BG-Safe Single-Shot Macro Step Editor inside the overlay panel. */
@Composable
private fun MacroStepEditorSection(
    c: MappingComponent,
    selectedStepIdx: Int?,
    canUndo: Boolean,
    onSelectStep: (Int) -> Unit,
    onUndo: () -> Unit,
    onDeleteNotify: (Int, MacroStep) -> Unit,
    onUpdate: ((MappingComponent) -> MappingComponent) -> Unit,
    onPickStep: (Int) -> Unit,
    onTest: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        // BG-Safe badge
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF2B2200),
            border = BorderStroke(1.dp, Color(0xFFFFD60A).copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("BG-Safe Single-Shot Macro", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD60A))
                    Text("Drag pins on screen · Min ${MIN_MACRO_DELAY_MS}ms · No loops", fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.75f))
                }
                FilledTonalButton(
                    onClick = onTest,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text("Test ▶", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Rename macro
        OutlinedTextField(
            value = c.label,
            onValueChange = { txt -> onUpdate { it.copy(label = txt.take(24)) } },
            label = { Text("Macro name", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Add step buttons
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            FilledTonalButton(
                onClick = {
                    val idx = c.macroSteps.size
                    onUpdate { it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Tap, 0.5f, 0.5f, durationMs = 40, delayAfterMs = 45)) }
                    onSelectStep(idx)
                    onPickStep(idx)
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            ) { Text("+ Tap", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            FilledTonalButton(
                onClick = {
                    val idx = c.macroSteps.size
                    onUpdate { it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Swipe, 0.4f, 0.7f, 0.4f, 0.3f, durationMs = 100, delayAfterMs = 100)) }
                    onSelectStep(idx)
                    onPickStep(idx)
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            ) { Text("+ Swipe", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = {
                    val idx = c.macroSteps.size
                    onUpdate { it.copy(macroSteps = it.macroSteps + MacroStep(MacroStepType.Wait, durationMs = 100, delayAfterMs = MIN_MACRO_DELAY_MS)) }
                    onSelectStep(idx)
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            ) { Text("+ Wait", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }

        if (canUndo) {
            Surface(
                onClick = onUndo,
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF332610),
                border = BorderStroke(1.dp, Color(0xFFFACC15).copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "↶ Undo last deleted step",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFACC15),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 5.dp),
                )
            }
        }

        // Steps list
        if (c.macroSteps.isEmpty()) {
            Text("No steps yet. Tap + Tap to pick a spot on screen.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            c.macroSteps.forEachIndexed { idx, step ->
                val isSel = selectedStepIdx == idx
                Surface(
                    onClick = { onSelectStep(idx) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSel) Color(0xFF241E0A) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        if (isSel) 1.5.dp else 1.dp,
                        if (isSel) Color(0xFFFFD60A) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                Modifier
                                    .size(19.dp)
                                    .background(if (isSel) Color(0xFFFF9F0A) else Color(0xFFFFD60A), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${idx + 1}", fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
                            }
                            val summary = when (step.type) {
                                MacroStepType.Tap -> "Tap (${(step.x * 100).toInt()}%, ${(step.y * 100).toInt()}%)"
                                MacroStepType.Swipe -> "Swipe (${(step.x * 100).toInt()},${(step.y * 100).toInt()})→(${(step.x2 * 100).toInt()},${(step.y2 * 100).toInt()})"
                                MacroStepType.Wait -> "Wait ${step.durationMs} ms"
                            }
                            Text(summary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (idx > 0) {
                                Text(
                                    "↑",
                                    fontSize = 12.sp,
                                    color = Color.White,
                                    modifier = Modifier.clickable {
                                        val m = c.macroSteps.toMutableList()
                                        val tmp = m[idx - 1]; m[idx - 1] = m[idx]; m[idx] = tmp
                                        onUpdate { it.copy(macroSteps = m) }
                                        onSelectStep(idx - 1)
                                    }.padding(horizontal = 3.dp),
                                )
                            }
                            if (idx < c.macroSteps.lastIndex) {
                                Text(
                                    "↓",
                                    fontSize = 12.sp,
                                    color = Color.White,
                                    modifier = Modifier.clickable {
                                        val m = c.macroSteps.toMutableList()
                                        val tmp = m[idx + 1]; m[idx + 1] = m[idx]; m[idx] = tmp
                                        onUpdate { it.copy(macroSteps = m) }
                                        onSelectStep(idx + 1)
                                    }.padding(horizontal = 3.dp),
                                )
                            }
                            Text(
                                "⧉",
                                fontSize = 12.sp,
                                color = Color(0xFF93C5FD),
                                modifier = Modifier.clickable {
                                    val copyStep = if (step.type == MacroStepType.Wait) step else step.copy(
                                        x = (step.x + 0.04f).coerceIn(0f, 1f),
                                        y = (step.y + 0.04f).coerceIn(0f, 1f),
                                        x2 = (step.x2 + 0.04f).coerceIn(0f, 1f),
                                        y2 = (step.y2 + 0.04f).coerceIn(0f, 1f),
                                    )
                                    val m = c.macroSteps.toMutableList().apply { add(idx + 1, copyStep) }
                                    onUpdate { it.copy(macroSteps = m) }
                                    onSelectStep(idx + 1)
                                }.padding(horizontal = 3.dp),
                            )
                            Text(
                                "✕",
                                fontSize = 11.sp,
                                color = Color(0xFFFF6B6B),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    onDeleteNotify(idx, step)
                                    val m = c.macroSteps.toMutableList().apply { removeAt(idx) }
                                    onUpdate { it.copy(macroSteps = m) }
                                }.padding(horizontal = 3.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (step.type != MacroStepType.Wait) {
                                Surface(
                                    onClick = { onPickStep(idx) },
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF2B2200),
                                    border = BorderStroke(1.dp, Color(0xFFFFD60A).copy(alpha = 0.6f)),
                                ) {
                                    Text("Edit spot", fontSize = 9.5.sp, color = Color(0xFFFFD60A), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                                }
                            }
                            val msVal = if (step.type == MacroStepType.Wait) step.durationMs else step.delayAfterMs
                            val lbl = if (step.type == MacroStepType.Wait) "wait" else "after"
                            Text("$lbl: ${msVal}ms", fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.75f))
                            Spacer(Modifier.weight(1f))
                            Text(
                                "−",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF2A2E3E))
                                    .clickable {
                                        val m = c.macroSteps.toMutableList()
                                        val next = (msVal - 25).coerceAtLeast(MIN_MACRO_DELAY_MS)
                                        m[idx] = if (step.type == MacroStepType.Wait) step.copy(durationMs = next) else step.copy(delayAfterMs = next)
                                        onUpdate { it.copy(macroSteps = m) }
                                    }
                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                            Text(
                                "+",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF2A2E3E))
                                    .clickable {
                                        val m = c.macroSteps.toMutableList()
                                        val next = (msVal + 25).coerceAtMost(5000)
                                        m[idx] = if (step.type == MacroStepType.Wait) step.copy(durationMs = next) else step.copy(delayAfterMs = next)
                                        onUpdate { it.copy(macroSteps = m) }
                                    }
                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                        }
                        if (step.type != MacroStepType.Wait) {
                            val durLabel = if (step.type == MacroStepType.Swipe) "swipe" else "hold"
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("$durLabel: ${step.durationMs}ms", fontSize = 9.sp, color = Color.White.copy(alpha = 0.65f))
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "−",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF222634))
                                        .clickable {
                                            val m = c.macroSteps.toMutableList()
                                            val minD = if (step.type == MacroStepType.Swipe) 40 else MIN_MACRO_DELAY_MS
                                            m[idx] = step.copy(durationMs = (step.durationMs - 15).coerceAtLeast(minD))
                                            onUpdate { it.copy(macroSteps = m) }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                                Text(
                                    "+",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF222634))
                                        .clickable {
                                            val m = c.macroSteps.toMutableList()
                                            m[idx] = step.copy(durationMs = (step.durationMs + 15).coerceAtMost(3000))
                                            onUpdate { it.copy(macroSteps = m) }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Cores que o usuário pode dar a um botão (0 = automática pelo tipo). */
private val BUTTON_COLORS = listOf(0L, 0xFF2F7BFF, 0xFF22B8F0, 0xFF34D399, 0xFFFACC15, 0xFFF97316, 0xFFEF4444, 0xFFA855F7, 0xFFFFFFFF)

/** Janela centralizada do editor (paleta e opções do controle). */
@Composable
private fun EditorPopup(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color(0xF20B0E16),
        contentColor = Color.White,
        tonalElevation = 8.dp,
    ) { content() }
}

@Composable
private fun PanelLabel(title: String, value: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PanelSwitch(title: String, note: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CollapsibleSection(
    title: String,
    initiallyExpanded: Boolean = true,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1A1F2E))
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color(0xFFFFD60A))
            Text(if (expanded) "▾" else "▸", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f), fontWeight = FontWeight.Bold)
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun PanelChip(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(6.dp),
        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(vertical = 5.dp),
        )
    }
}
