package gg.klyro.mapper.overlay

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.heightIn
import gg.klyro.mapper.ui.tr
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import gg.klyro.mapper.ui.theme.KlyroColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gg.klyro.mapper.R
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.input.InputSummary
import gg.klyro.mapper.mapping.ControlsSettings
import gg.klyro.mapper.mapping.GameProfiles
import gg.klyro.mapper.mapping.MappingType
import gg.klyro.mapper.mapping.label

// Paleta minimalista ultra limpa idêntica à tela inicial (HomeScreen)
private val SheetBg = KlyroColors.Background.copy(alpha = 0.97f)
private val SheetCard = KlyroColors.Card
private val SheetCardElevated = KlyroColors.CardElevated
private val SheetBorder = KlyroColors.Border
private val SheetTextMuted = KlyroColors.TextMuted
private val SheetGreen = KlyroColors.Green
private val SheetRed = KlyroColors.Red

/**
 * Invisible compact swipe-UP-ONLY touch target flush at bottom-center.
 * Live interactive drag follows your finger pixel-for-pixel (drag halfway = overlay opens halfway!).
 */
@Composable
fun BottomGlowHandle(
    onDragProgress: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
) {
    val totalDragY = androidx.compose.runtime.remember { floatArrayOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val fullDist = (190f * density).coerceAtLeast(180f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = {
                        totalDragY[0] = 0f
                    },
                    onDragEnd = {
                        val p = (-totalDragY[0] / fullDist).coerceIn(0f, 1f)
                        totalDragY[0] = 0f
                        onDragEnd(p)
                    },
                    onDragCancel = {
                        totalDragY[0] = 0f
                        onDragEnd(0f)
                    },
                ) { change, dy ->
                    change.consume()
                    totalDragY[0] += dy
                    val p = (-totalDragY[0] / fullDist).coerceIn(0f, 1f)
                    onDragProgress(p)
                }
            },
    )
}

/** Legacy alias kept for compatibility. */
@Composable
fun KlyroBubble(onTap: () -> Unit, onDragY: (Float) -> Unit) =
    BottomGlowHandle(onDragProgress = { if (it > 0.12f) onTap() }, onDragEnd = { if (it > 0.25f) onTap() })

data class SheetState(
    val controlsOn: Boolean,
    val showControls: Boolean,
    val locked: Boolean,
    val settings: ControlsSettings,
    val buttonCount: Int,
    val profiles: GameProfiles?,
    val devices: InputSummary,
    val lastKey: String = "",
    val focusOk: Boolean = false,
    val captureOk: Boolean = false,
    val keyCount: Int = 0,
    val moveCount: Int = 0,
)

/**
 * Painel lateral dentro do jogo ("Controles do jogo") — minimalista, direto e bem organizado em 3 blocos limpos:
 *  1. Cabeçalho + barra compacta de status (Motor · Teclado · Mouse)
 *  2. Ações principais (Botão "Editar HUD no jogo", botão "Travar Mouse [Ctrl]" e seletor de config .krylogg)
 *  3. Ajustes unificados (Controles ativos, Mostrar HUD, Opacidade e Sensibilidade num único bloco limpo)
 */
@Composable
fun OverlaySheet(
    gamePackage: String?,
    state: SheetState,
    onProfile: (String) -> Unit,
    onControlsOn: (Boolean) -> Unit,
    onShowControls: (Boolean) -> Unit,
    onOpacity: (Float) -> Unit,
    onShowStats: (Boolean) -> Unit,
    onStatsStyle: (Int) -> Unit,
    onSensitivity: (Float) -> Unit,
    onCursorSpeed: (Float) -> Unit = {},
    onSmoothCursor: (Boolean) -> Unit = {},
    onBottomBarEnabled: (Boolean) -> Unit = {},
    onHandleEdge: (Int) -> Unit = {},
    onStreamerHud: (Boolean) -> Unit = {},
    onMoveStreamerHud: () -> Unit = {},
    onSetCursorStyle: (Int) -> Unit = {},
    onCycleCursorStyle: () -> Unit = {},
    onLock: () -> Unit,
    onStartInjector: () -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val touch by remember { TouchInjector.get(context) }.status.collectAsStateWithLifecycle()
    val rxCount by remember { TouchInjector.get(context) }.rawRxCount.collectAsStateWithLifecycle()
    val txCount by remember { TouchInjector.get(context) }.injectTxCount.collectAsStateWithLifecycle()
    val touchReady = touch.ready
    val gameName = remember(gamePackage) {
        gamePackage?.let { pkg ->
            runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
        }
    }
    val aim = state.profiles?.active?.mapping?.components?.firstOrNull {
        (it.type == MappingType.MouseUnlock || it.type == MappingType.Aim) && it.binding.keyCode != android.view.KeyEvent.KEYCODE_UNKNOWN
    } ?: state.profiles?.active?.mapping?.components?.firstOrNull {
        it.type == MappingType.MouseUnlock && it.binding.isSet
    }
    val globalLock = gg.klyro.mapper.mapping.Hotkeys.lockKey
    val lockKey = if (globalLock != 0) gg.klyro.mapper.mapping.keyLabel(globalLock)
    else aim?.binding?.takeIf { it.isSet }?.label() ?: "Ctrl"

    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 16).dp
    val maxW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 16).dp.coerceAtMost(640.dp)
    val closeDrag = remember { floatArrayOf(0f) }
    val closeTriggered = remember { booleanArrayOf(false) }

    val swipeDownModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = {
                closeDrag[0] = 0f
                closeTriggered[0] = false
            },
            onDragEnd = {
                closeDrag[0] = 0f
                closeTriggered[0] = false
            },
            onDragCancel = {
                closeDrag[0] = 0f
                closeTriggered[0] = false
            },
        ) { change, dy ->
            change.consume()
            closeDrag[0] += dy
            if (!closeTriggered[0] && closeDrag[0] > 24f) {
                closeTriggered[0] = true
                onClose()
            }
        }
    }

    // Wide, ultra-compact landscape card: fits 100% on screen with ZERO top cutoff or scrolling!
    Surface(
        modifier = Modifier.width(maxW),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF101520),
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color(0xFFFFD60A).copy(alpha = 0.25f)),
    ) {
        Column(
            Modifier
                .heightIn(max = maxH)
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp, top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            // Swipe-down grabber handle (ALWAYS visible at top — swipe down anywhere on handle/header to close!)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .then(swipeDownModifier),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(48.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFFFFD60A).copy(alpha = 0.78f)),
                )
            }
            // Header: Logo, game title, live telemetry, close X
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(swipeDownModifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.klyro_logo),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        gameName ?: stringResource(R.string.overlay_controls_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        (if (state.controlsOn) "ON" else "PAUSED") +
                            " · RX:$rxCount TX:$txCount K:${state.keyCount} M:${state.moveCount}" +
                            " · F:${if (state.focusOk) "OK" else "NO"} C:${if (state.captureOk) "ON" else "OFF"}" +
                            " · B:${if (state.settings.bottomBarEnabled) "1" else "0"}E${state.settings.handleEdge}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                        color = if (state.captureOk) Color(0xFF38BDF8) else Color(0xFFFACC15),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(R.string.overlay_stop),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = SheetRed,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF281317))
                        .clickable(onClick = onStop)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.close_24px), stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }

            if (!touchReady) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF281317))
                        .clickable(onClick = onStartInjector)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(tr("Service stopped", "Serviço parado"), style = MaterialTheme.typography.labelSmall, color = SheetRed)
                    Text(tr("Reconnect →", "Reconectar →"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            // 2-column compact landscape body (ZERO vertical clipping!)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // LEFT COLUMN: Crisp readable controls — ZERO `...` truncation on any phone width!
                Column(Modifier.weight(1.18f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        MiniAction(R.drawable.ic_stat_klyro, tr("Edit HUD", "Editar"), highlighted = true, onClick = onEdit, modifier = Modifier.weight(1f))
                        MiniAction(
                            R.drawable.gi_unlock,
                            if (state.locked) tr("Unlock ($lockKey)", "Soltar ($lockKey)") else tr("Look ($lockKey)", "Mira ($lockKey)"),
                            highlighted = state.locked,
                            onClick = onLock,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                        MiniChip(tr("Controls", "Controles"), state.controlsOn, Modifier.weight(1f)) { onControlsOn(!state.controlsOn) }
                        MiniChip(tr("Buttons", "Botões"), state.showControls, Modifier.weight(1f)) { onShowControls(!state.showControls) }
                        MiniChip(tr("Status", "Status"), state.settings.showStats, Modifier.weight(1f)) { onShowStats(!state.settings.showStats) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                        MiniChip(
                            if (state.settings.streamerHudEnabled) tr("Keys: ON", "Teclas: ON") else tr("Keys: OFF", "Teclas: OFF"),
                            state.settings.streamerHudEnabled,
                            Modifier.weight(1f),
                        ) { onStreamerHud(!state.settings.streamerHudEnabled) }
                        if (state.settings.streamerHudEnabled) {
                            MiniChip(tr("Move Keys", "Mover"), false, Modifier.weight(1f)) { onMoveStreamerHud() }
                        }
                    }
                    // Direct Cursor Style row — crisp short names, zero `...`!
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("Black", "Win", "Cross", "Gold").forEachIndexed { idx, label ->
                            MiniChip(label, state.settings.cursorStyle == idx, Modifier.weight(1f)) { onSetCursorStyle(idx) }
                        }
                    }
                    if (state.settings.bottomBarEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                tr("Bottom", "Baixo"), tr("Top", "Topo"), tr("Left", "Esq"), tr("Right", "Dir"),
                            ).forEachIndexed { idx, label ->
                                MiniChip(label, state.settings.handleEdge == idx, Modifier.weight(1f)) { onHandleEdge(idx) }
                            }
                        }
                    }
                    if (state.settings.showStats) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                tr("Side", "Lado"), tr("Top", "Topo"), tr("L", "E"), tr("R", "D"), tr("Btm", "Bx"),
                            ).forEachIndexed { i, name ->
                                MiniChip(name, state.settings.statsStyle == i, Modifier.weight(1f)) { onStatsStyle(i) }
                            }
                        }
                    }
                    state.profiles?.let { gp ->
                        if (gp.profiles.size > 1) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                gp.profiles.forEach { p ->
                                    MiniChip(p.name, p.id == gp.activeId) { onProfile(p.id) }
                                }
                            }
                        }
                    }
                }

                // RIGHT COLUMN: Compact Sliders
                val sliderColors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = KlyroColors.Blue,
                    inactiveTrackColor = SheetCardElevated,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MiniSlider(tr("Opacity", "Opacidade"), "${(state.settings.opacity * 100).toInt()}%", state.settings.opacity, 0f..1f, onOpacity, sliderColors)
                    MiniSlider(tr("Aim speed", "Vel. mira"), "%.2f".format(state.settings.mouseSensitivity), state.settings.mouseSensitivity, 0.2f..4f, onSensitivity, sliderColors)
                    MiniSlider(tr("Cursor speed", "Vel. cursor"), "%.2fx".format(state.settings.cursorSpeed), state.settings.cursorSpeed, 0.5f..4f, onCursorSpeed, sliderColors)
                }
            }
        }
    }
}

@Composable
private fun MiniAction(icon: Int, text: String, highlighted: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlighted) KlyroColors.Blue else SheetCardElevated)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun MiniChip(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) Color.White else Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            fontWeight = FontWeight.Bold,
            color = if (on) Color(0xFF121722) else SheetTextMuted,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun MiniSlider(
    title: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    colors: androidx.compose.material3.SliderColors,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.labelSmall, color = SheetTextMuted)
        }
        gg.klyro.mapper.ui.components.KlyroSlider(value = v, range = range, onChange = onChange)
    }
}

@Composable
private fun ValuePill(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(SheetCardElevated)
            .border(1.dp, SheetBorder, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
            Text(summary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = SheetTextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = KlyroColors.Blue,
                uncheckedThumbColor = SheetTextMuted,
                uncheckedTrackColor = SheetCardElevated,
                uncheckedBorderColor = SheetBorder,
            ),
        )
    }
}
