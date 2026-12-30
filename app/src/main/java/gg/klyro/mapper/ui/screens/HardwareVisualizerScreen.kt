package gg.klyro.mapper.ui.screens

import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gg.klyro.mapper.mapping.keyLabel
import gg.klyro.mapper.mapping.normalizeKeyCode
import gg.klyro.mapper.ui.components.KlyroCard
import gg.klyro.mapper.ui.components.KlyroTopBar
import gg.klyro.mapper.ui.theme.KlyroColors
import kotlinx.coroutines.delay

private data class DetectedHardware(
    val kbdName: String?,
    val kbdType: String,
    val mouseName: String?,
    val mouseType: String,
)

private fun detectHardware(): DetectedHardware {
    var kbd: InputDevice? = null
    var mouse: InputDevice? = null
    InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { !it.isVirtual }.forEach { d ->
        if (d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC && kbd == null) kbd = d
        if ((d.supportsSource(InputDevice.SOURCE_MOUSE) || d.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE)) && mouse == null) mouse = d
    }
    val kType = when {
        kbd == null -> "Not detected"
        kbd!!.name.contains("60", true) || kbd!!.name.contains("mini", true) -> "Compact 60% Keyboard"
        kbd!!.name.contains("TKL", true) || kbd!!.name.contains("87", true) -> "Tenkeyless (TKL) Keyboard"
        kbd!!.name.contains("bluetooth", true) || kbd!!.name.contains("BT", true) -> "Wireless Bluetooth Keyboard"
        kbd!!.isExternal -> "Full USB / OTG Gaming Keyboard"
        else -> "Standard Keyboard"
    }
    val mType = when {
        mouse == null -> "Not detected"
        mouse!!.name.contains("gaming", true) || mouse!!.name.contains("logitech", true) || mouse!!.name.contains("razer", true) ||
            mouse!!.name.contains("steelseries", true) || mouse!!.name.contains("redragon", true) || mouse!!.name.contains("corsair", true) ||
            mouse!!.name.contains("hyperx", true) || mouse!!.name.contains("glorious", true) -> "Gaming Mouse (M4/M5 Ready)"
        mouse!!.name.contains("wireless", true) || mouse!!.name.contains("2.4", true) || mouse!!.name.contains("receiver", true) -> "Wireless 2.4GHz / BT Mouse"
        mouse!!.isExternal -> "Optical USB / OTG Mouse"
        else -> "Standard Mouse"
    }
    return DetectedHardware(kbd?.name, kType, mouse?.name, mType)
}

private data class KeyCap(val label: String, val keyCode: Int, val weight: Float = 1f)

private val KB_ROWS = listOf(
    listOf(
        KeyCap("Esc", KeyEvent.KEYCODE_ESCAPE, 1.1f),
        KeyCap("F1", KeyEvent.KEYCODE_F1), KeyCap("F2", KeyEvent.KEYCODE_F2), KeyCap("F3", KeyEvent.KEYCODE_F3),
        KeyCap("F4", KeyEvent.KEYCODE_F4), KeyCap("F5", KeyEvent.KEYCODE_F5), KeyCap("F6", KeyEvent.KEYCODE_F6),
        KeyCap("F7", KeyEvent.KEYCODE_F7), KeyCap("F8", KeyEvent.KEYCODE_F8), KeyCap("F9", KeyEvent.KEYCODE_F9),
        KeyCap("F10", KeyEvent.KEYCODE_F10), KeyCap("F11", KeyEvent.KEYCODE_F11), KeyCap("F12", KeyEvent.KEYCODE_F12),
    ),
    listOf(
        KeyCap("`", KeyEvent.KEYCODE_GRAVE),
        KeyCap("1", KeyEvent.KEYCODE_1), KeyCap("2", KeyEvent.KEYCODE_2), KeyCap("3", KeyEvent.KEYCODE_3),
        KeyCap("4", KeyEvent.KEYCODE_4), KeyCap("5", KeyEvent.KEYCODE_5), KeyCap("6", KeyEvent.KEYCODE_6),
        KeyCap("7", KeyEvent.KEYCODE_7), KeyCap("8", KeyEvent.KEYCODE_8), KeyCap("9", KeyEvent.KEYCODE_9),
        KeyCap("0", KeyEvent.KEYCODE_0), KeyCap("-", KeyEvent.KEYCODE_MINUS), KeyCap("=", KeyEvent.KEYCODE_EQUALS),
        KeyCap("⌫", KeyEvent.KEYCODE_DEL, 1.5f),
    ),
    listOf(
        KeyCap("Tab", KeyEvent.KEYCODE_TAB, 1.4f),
        KeyCap("Q", KeyEvent.KEYCODE_Q), KeyCap("W", KeyEvent.KEYCODE_W), KeyCap("E", KeyEvent.KEYCODE_E),
        KeyCap("R", KeyEvent.KEYCODE_R), KeyCap("T", KeyEvent.KEYCODE_T), KeyCap("Y", KeyEvent.KEYCODE_Y),
        KeyCap("U", KeyEvent.KEYCODE_U), KeyCap("I", KeyEvent.KEYCODE_I), KeyCap("O", KeyEvent.KEYCODE_O),
        KeyCap("P", KeyEvent.KEYCODE_P), KeyCap("[", KeyEvent.KEYCODE_LEFT_BRACKET), KeyCap("]", KeyEvent.KEYCODE_RIGHT_BRACKET),
        KeyCap("\\", KeyEvent.KEYCODE_BACKSLASH, 1.1f),
    ),
    listOf(
        KeyCap("Caps", KeyEvent.KEYCODE_CAPS_LOCK, 1.6f),
        KeyCap("A", KeyEvent.KEYCODE_A), KeyCap("S", KeyEvent.KEYCODE_S), KeyCap("D", KeyEvent.KEYCODE_D),
        KeyCap("F", KeyEvent.KEYCODE_F), KeyCap("G", KeyEvent.KEYCODE_G), KeyCap("H", KeyEvent.KEYCODE_H),
        KeyCap("J", KeyEvent.KEYCODE_J), KeyCap("K", KeyEvent.KEYCODE_K), KeyCap("L", KeyEvent.KEYCODE_L),
        KeyCap(";", KeyEvent.KEYCODE_SEMICOLON), KeyCap("'", KeyEvent.KEYCODE_APOSTROPHE),
        KeyCap("Enter", KeyEvent.KEYCODE_ENTER, 1.8f),
    ),
    listOf(
        KeyCap("Shift", KeyEvent.KEYCODE_SHIFT_LEFT, 2.0f),
        KeyCap("Z", KeyEvent.KEYCODE_Z), KeyCap("X", KeyEvent.KEYCODE_X), KeyCap("C", KeyEvent.KEYCODE_C),
        KeyCap("V", KeyEvent.KEYCODE_V), KeyCap("B", KeyEvent.KEYCODE_B), KeyCap("N", KeyEvent.KEYCODE_N),
        KeyCap("M", KeyEvent.KEYCODE_M), KeyCap(",", KeyEvent.KEYCODE_COMMA), KeyCap(".", KeyEvent.KEYCODE_PERIOD),
        KeyCap("/", KeyEvent.KEYCODE_SLASH), KeyCap("Shift", KeyEvent.KEYCODE_SHIFT_LEFT, 2.0f),
    ),
    listOf(
        KeyCap("Ctrl", KeyEvent.KEYCODE_CTRL_LEFT, 1.3f),
        KeyCap("Win", KeyEvent.KEYCODE_META_LEFT, 1.2f),
        KeyCap("Alt", KeyEvent.KEYCODE_ALT_LEFT, 1.2f),
        KeyCap("SPACE", KeyEvent.KEYCODE_SPACE, 5.2f),
        KeyCap("Alt", KeyEvent.KEYCODE_ALT_LEFT, 1.2f),
        KeyCap("Ctrl", KeyEvent.KEYCODE_CTRL_LEFT, 1.3f),
        KeyCap("←", KeyEvent.KEYCODE_DPAD_LEFT),
        KeyCap("↑", KeyEvent.KEYCODE_DPAD_UP),
        KeyCap("↓", KeyEvent.KEYCODE_DPAD_DOWN),
        KeyCap("→", KeyEvent.KEYCODE_DPAD_RIGHT),
    ),
)

/**
 * Interactive 3D-perspective Hardware Visualizer for Keyboard & Mouse!
 * - Auto-detects connected keyboard/mouse model & type.
 * - Drag either 3D deck to orbit/tilt the camera angle.
 * - Every pressed key physically depresses downward in 3D and lights up in glowing gold/crimson!
 * - Mouse highlights LMB, RMB, Middle, M4, M5, Scroll Wheel (↑/↓), and live movement delta!
 */
@Composable
fun HardwareVisualizerScreen(onBack: () -> Unit) {
    val hw = remember { detectHardware() }
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current.density

    var pressedKeys by remember { mutableStateOf(emptySet<Int>()) }
    var lastEventText by remember { mutableStateOf("Press any key, click M-L / M-R / M4 / M5, or scroll!") }

    var mLeft by remember { mutableStateOf(false) }
    var mRight by remember { mutableStateOf(false) }
    var mMiddle by remember { mutableStateOf(false) }
    var mSide1 by remember { mutableStateOf(false) }
    var mSide2 by remember { mutableStateOf(false) }
    var wheelDir by remember { mutableIntStateOf(0) } // +1 up, -1 down
    var mouseDelta by remember { mutableStateOf(Offset.Zero) }

    // 3D tilt controls (drag to rotate!)
    var kbRotX by remember { mutableFloatStateOf(22f) }
    var kbRotY by remember { mutableFloatStateOf(-4f) }
    var msRotX by remember { mutableFloatStateOf(16f) }
    var msRotY by remember { mutableFloatStateOf(-12f) }

    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(wheelDir) {
        if (wheelDir != 0) {
            delay(260)
            wheelDir = 0
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(KlyroColors.Background)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val ne = ev.nativeKeyEvent
                val norm = normalizeKeyCode(ne.keyCode)
                if (ne.action == KeyEvent.ACTION_DOWN) {
                    pressedKeys = pressedKeys + norm
                    lastEventText = "Key DOWN: ${keyLabel(ne.keyCode)} (code ${ne.keyCode})"
                } else if (ne.action == KeyEvent.ACTION_UP) {
                    pressedKeys = pressedKeys - norm
                }
                ne.keyCode != KeyEvent.KEYCODE_BACK
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        val b = e.buttons
                        mLeft = b.isPrimaryPressed
                        mRight = b.isSecondaryPressed
                        mMiddle = b.isTertiaryPressed
                        mSide1 = b.isBackPressed
                        mSide2 = b.isForwardPressed
                        when (e.type) {
                            PointerEventType.Scroll -> {
                                val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (dy != 0f) {
                                    wheelDir = if (dy < 0) 1 else -1
                                    lastEventText = if (wheelDir > 0) "Scroll Wheel: UP ↑" else "Scroll Wheel: DOWN ↓"
                                }
                            }
                            PointerEventType.Press -> {
                                lastEventText = when {
                                    mSide1 -> "Mouse: M4 (Side 1 / Back)"
                                    mSide2 -> "Mouse: M5 (Side 2 / Forward)"
                                    mRight -> "Mouse: Right Click (M-R)"
                                    mMiddle -> "Mouse: Middle Click (M-M)"
                                    mLeft -> "Mouse: Left Click (M-L)"
                                    else -> lastEventText
                                }
                            }
                            PointerEventType.Move -> {
                                val c = e.changes.firstOrNull()
                                if (c != null) {
                                    val d = c.position - c.previousPosition
                                    if (d.getDistance() > 0.5f) mouseDelta = Offset(d.x.coerceIn(-40f, 40f), d.y.coerceIn(-40f, 40f))
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        KlyroTopBar("3D Hardware Tester", onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Live Event Banner
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF1A1500),
                border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (pressedKeys.isNotEmpty() || mLeft || mRight || mSide1 || mSide2) KlyroColors.Green else KlyroColors.Gold))
                    Text(
                        lastEventText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = KlyroColors.Gold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Detected Device Specs Card
            KlyroCard {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("KEYBOARD", style = MaterialTheme.typography.labelSmall, color = KlyroColors.Gold, fontWeight = FontWeight.Bold)
                        Text(hw.kbdType, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(hw.kbdName ?: "Plug in via OTG hub", style = MaterialTheme.typography.labelSmall, color = KlyroColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("MOUSE", style = MaterialTheme.typography.labelSmall, color = KlyroColors.Gold, fontWeight = FontWeight.Bold)
                        Text(hw.mouseType, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(hw.mouseName ?: "Plug in via OTG hub", style = MaterialTheme.typography.labelSmall, color = KlyroColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // 3D Interactive Keyboard Model (drag to tilt!)
            Text("3D Keyboard Model (drag to rotate)", style = MaterialTheme.typography.labelMedium, color = KlyroColors.TextMuted)
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            kbRotY = (kbRotY + drag.x * 0.12f).coerceIn(-24f, 24f)
                            kbRotX = (kbRotX - drag.y * 0.12f).coerceIn(4f, 40f)
                        }
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF141722),
                    border = BorderStroke(1.5.dp, Color(0xFF33394D)),
                    shadowElevation = 18.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            rotationX = kbRotX
                            rotationY = kbRotY
                            cameraDistance = 14f * density
                        },
                ) {
                    Column(
                        Modifier
                            .background(Brush.verticalGradient(listOf(Color(0xFF1D2233), Color(0xFF0E1018))))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        KB_ROWS.forEach { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                row.forEach { cap ->
                                    val isDown = pressedKeys.contains(cap.keyCode)
                                    val bg by animateColorAsState(
                                        if (isDown) KlyroColors.Gold else Color(0xFF23283A),
                                        animationSpec = tween(70),
                                        label = "kbBg",
                                    )
                                    val pressOffset by animateDpAsState(
                                        if (isDown) 3.dp else 0.dp,
                                        animationSpec = tween(60),
                                        label = "kbOff",
                                    )
                                    Box(
                                        Modifier
                                            .weight(cap.weight)
                                            .height(26.dp)
                                            .offset(y = pressOffset)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(bg)
                                            .border(
                                                width = if (isDown) 1.5.dp else 1.dp,
                                                color = if (isDown) Color(0xFFFF3B30) else Color(0xFF3A4158),
                                                shape = RoundedCornerShape(5.dp),
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            cap.label,
                                            fontSize = if (cap.label.length > 2) 7.sp else 8.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDown) Color.Black else Color.White.copy(alpha = 0.9f),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3D Interactive Gaming Mouse Model (drag to tilt!)
            Text("3D Mouse Model (drag to rotate)", style = MaterialTheme.typography.labelMedium, color = KlyroColors.TextMuted)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            msRotY = (msRotY + drag.x * 0.16f).coerceIn(-30f, 30f)
                            msRotX = (msRotX - drag.y * 0.16f).coerceIn(-12f, 35f)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 164.dp, height = 200.dp)
                        .graphicsLayer {
                            rotationX = msRotX
                            rotationY = msRotY
                            cameraDistance = 12f * density
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        // Outer 3D chassis shadow / depth edge
                        drawRoundRect(
                            color = Color(0xFF06070B),
                            topLeft = Offset(10f, 12f),
                            size = Size(w - 16f, h - 14f),
                            cornerRadius = CornerRadius(68f, 68f),
                        )
                        // Main sculpted body
                        drawRoundRect(
                            brush = Brush.verticalGradient(listOf(Color(0xFF202535), Color(0xFF0F121B))),
                            topLeft = Offset(12f, 6f),
                            size = Size(w - 24f, h - 16f),
                            cornerRadius = CornerRadius(64f, 64f),
                        )
                        // Subtle gold RGB contour ring
                        drawRoundRect(
                            color = KlyroColors.Gold.copy(alpha = 0.35f),
                            topLeft = Offset(12f, 6f),
                            size = Size(w - 24f, h - 16f),
                            cornerRadius = CornerRadius(64f, 64f),
                            style = Stroke(width = 2.5f),
                        )
                        // Left Click Button (M-L)
                        drawRoundRect(
                            color = if (mLeft) KlyroColors.Gold else Color(0xFF293044),
                            topLeft = Offset(18f, 12f),
                            size = Size(w / 2f - 24f, h * 0.37f),
                            cornerRadius = CornerRadius(42f, 18f),
                        )
                        // Right Click Button (M-R)
                        drawRoundRect(
                            color = if (mRight) Color(0xFFFF3B30) else Color(0xFF293044),
                            topLeft = Offset(w / 2f + 6f, 12f),
                            size = Size(w / 2f - 24f, h * 0.37f),
                            cornerRadius = CornerRadius(18f, 42f),
                        )
                        // Scroll Wheel
                        val wheelColor = when {
                            mMiddle -> KlyroColors.Green
                            wheelDir != 0 -> KlyroColors.Gold
                            else -> Color(0xFF47506B)
                        }
                        drawRoundRect(
                            color = wheelColor,
                            topLeft = Offset(w / 2f - 10f, 24f + (if (wheelDir > 0) -6f else if (wheelDir < 0) 6f else 0f)),
                            size = Size(20f, 44f),
                            cornerRadius = CornerRadius(10f, 10f),
                        )
                        // Side Button M5 (Front / Forward)
                        drawRoundRect(
                            color = if (mSide2) KlyroColors.Gold else Color(0xFF39415A),
                            topLeft = Offset(2f, h * 0.38f),
                            size = Size(12f, 34f),
                            cornerRadius = CornerRadius(6f, 6f),
                        )
                        // Side Button M4 (Back)
                        drawRoundRect(
                            color = if (mSide1) Color(0xFFFF3B30) else Color(0xFF39415A),
                            topLeft = Offset(2f, h * 0.56f),
                            size = Size(12f, 34f),
                            cornerRadius = CornerRadius(6f, 6f),
                        )
                        // Palm LED dot + live movement vector
                        val cx = w / 2f
                        val cy = h * 0.72f
                        drawCircle(Color(0xFF151822), radius = 26f, center = Offset(cx, cy))
                        drawCircle(KlyroColors.Gold.copy(alpha = 0.7f), radius = 26f, center = Offset(cx, cy), style = Stroke(2f))
                        drawLine(
                            color = KlyroColors.Green,
                            start = Offset(cx, cy),
                            end = Offset(cx + mouseDelta.x * 0.5f, cy + mouseDelta.y * 0.5f),
                            strokeWidth = 3f,
                        )
                    }
                    // Tiny crisp labels
                    Row(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Text("L", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = if (mLeft) Color.Black else Color.White.copy(alpha = 0.7f))
                        Spacer(Modifier.width(12.dp))
                        Text("R", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = if (mRight) Color.White else Color.White.copy(alpha = 0.7f))
                    }
                    Text("A1", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = KlyroColors.Gold, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 42.dp))
                }
            }

            // Legend pills
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip("M-L", mLeft, Modifier.weight(1f))
                StatusChip("M-R", mRight, Modifier.weight(1f))
                StatusChip("M-M", mMiddle, Modifier.weight(1f))
                StatusChip("M4", mSide1, Modifier.weight(1f))
                StatusChip("M5", mSide2, Modifier.weight(1f))
                StatusChip(if (wheelDir > 0) "Whl↑" else if (wheelDir < 0) "Whl↓" else "Whl", wheelDir != 0, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatusChip(label: String, active: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = if (active) KlyroColors.Gold else KlyroColors.Card,
        border = BorderStroke(1.dp, if (active) Color(0xFFFF3B30) else KlyroColors.Border),
    ) {
        Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (active) Color.Black else KlyroColors.TextMuted, maxLines = 1)
        }
    }
}
