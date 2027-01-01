package gg.klyro.mapper.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gg.klyro.mapper.R
import gg.klyro.mapper.adb.AdbRepository
import gg.klyro.mapper.adb.AdbStatus
import gg.klyro.mapper.data.ActivationMethod
import gg.klyro.mapper.data.Settings
import gg.klyro.mapper.inject.Backend
import gg.klyro.mapper.inject.ShizukuGate
import gg.klyro.mapper.inject.ShizukuState
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.mapping.Hotkeys
import gg.klyro.mapper.mapping.keyLabel
import gg.klyro.mapper.ui.Lang
import gg.klyro.mapper.ui.components.KlyroButton
import gg.klyro.mapper.ui.components.KlyroCard
import gg.klyro.mapper.ui.components.KlyroDivider
import gg.klyro.mapper.ui.components.KlyroSegmented
import gg.klyro.mapper.ui.components.KlyroStep
import gg.klyro.mapper.ui.components.KlyroTopBar
import gg.klyro.mapper.ui.theme.KlyroColors
import gg.klyro.mapper.ui.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TestResult { Idle, Running, Ok, Failed }

private fun ignoringBattery(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@SuppressLint("BatteryLife")
private fun askIgnoreBattery(context: Context) {
    val direct = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(direct) }
        .onFailure { context.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivationScreen(
    onBack: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenHardware3D: () -> Unit = {},
    onStopAllAndQuit: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val injector = remember { TouchInjector.get(context) }
    val adb = remember { AdbRepository.get(context) }
    val status by injector.status.collectAsStateWithLifecycle()
    val diagnostics by injector.diagnostics.collectAsStateWithLifecycle()
    val adbStatus by adb.status.collectAsStateWithLifecycle()
    val adbError by adb.lastError.collectAsStateWithLifecycle()

    // Tab 0 (DEFAULT) = Built-in Sabiq A1 (Wireless Debugging, No Shizuku needed!)
    // Tab 1 (Optional) = Shizuku
    var tab by remember { mutableIntStateOf(settings.activationMethod.ordinal) }
    var shizuku by remember { mutableStateOf(ShizukuGate.state(context)) }
    var battery by remember { mutableStateOf(ignoringBattery(context)) }
    var canOverlay by remember { mutableStateOf(AndroidSettings.canDrawOverlays(context)) }
    var test by remember { mutableStateOf(TestResult.Idle) }
    var testCenterOnScreen by remember { mutableStateOf<Offset?>(null) }
    var testHit by remember { mutableStateOf(false) }
    var testInfo by remember { mutableStateOf("") }
    var showDiag by remember { mutableStateOf(false) }
    var showBrandTips by remember { mutableStateOf(false) }
    var showLangMenu by remember { mutableStateOf(false) }
    var lastTesterEvent by remember { mutableStateOf("Press any key, mouse button, or scroll wheel here") }

    val scope = rememberCoroutineScope()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        shizuku = ShizukuGate.state(context)
        battery = ignoringBattery(context)
        canOverlay = AndroidSettings.canDrawOverlays(context)
        adb.refreshStatus()
    }
    LaunchedEffect(tab) {
        shizuku = ShizukuGate.state(context)
    }

    fun startWith(method: ActivationMethod) {
        settings.activationMethod = method
        test = TestResult.Idle
        testInfo = ""
        injector.restart()
    }

    fun runTest() {
        val target = testCenterOnScreen ?: return
        test = TestResult.Running
        testHit = false
        testInfo = ""
        scope.launch {
            // Exact physical screen pixels from Compose positionOnScreen() (works with edge-to-edge/cutouts!)
            injector.down(TEST_POINTER, target.x, target.y)
            delay(80)
            injector.up(TEST_POINTER)
            repeat(22) {
                if (testHit) {
                    test = TestResult.Ok
                    testInfo = "Injected at (${target.x.toInt()}, ${target.y.toInt()})"
                    return@launch
                }
                delay(100)
            }
            test = TestResult.Failed
            testInfo = "No touch received at (${target.x.toInt()}, ${target.y.toInt()}). Check OEM tips below."
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(KlyroColors.Background),
    ) {
        KlyroTopBar(stringResource(R.string.activation_title), onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Live Service Status + Exact-Coordinate Touch Test Card
            KlyroCard {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val dotColor = when {
                        status.ready -> KlyroColors.Green
                        status.starting -> KlyroColors.Gold
                        else -> KlyroColors.Red
                    }
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                status.starting -> tr("Starting service…", "Iniciando serviço…")
                                status.backend == Backend.Shizuku -> stringResource(R.string.act_status_shizuku)
                                status.backend == Backend.Adb -> stringResource(R.string.act_status_adb)
                                else -> stringResource(R.string.act_status_off)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        val sub = when {
                            status.starting -> tr("Connecting to privileged shell…", "Conectando ao serviço…")
                            status.ready -> tr("Ready! Tap Test below to confirm touch injection.", "Pronto! Toque em Testar abaixo.")
                            !status.error.isNullOrBlank() -> status.error!!
                            else -> tr("Choose a method below to activate.", "Escolha um método abaixo para ativar.")
                        }
                        Text(
                            sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!status.ready && !status.starting && !status.error.isNullOrBlank()) KlyroColors.Red else KlyroColors.TextMuted,
                        )
                    }
                }
                KlyroDivider()
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when (test) {
                                        TestResult.Ok -> KlyroColors.Green.copy(alpha = 0.16f)
                                        TestResult.Failed -> KlyroColors.Red.copy(alpha = 0.16f)
                                        TestResult.Running -> KlyroColors.Gold.copy(alpha = 0.14f)
                                        else -> KlyroColors.CardElevated
                                    },
                                )
                                .border(
                                    1.dp,
                                    when (test) {
                                        TestResult.Ok -> KlyroColors.Green
                                        TestResult.Failed -> KlyroColors.Red
                                        TestResult.Running -> KlyroColors.Gold
                                        else -> KlyroColors.Border
                                    },
                                    RoundedCornerShape(10.dp),
                                )
                                .onGloballyPositioned { coords ->
                                    val pos = coords.positionOnScreen()
                                    val sz = coords.size
                                    testCenterOnScreen = Offset(pos.x + sz.width / 2f, pos.y + sz.height / 2f)
                                }
                                .pointerInput(Unit) { detectTapGestures { testHit = true } },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                when {
                                    !status.ready -> tr("Activate service first", "Ative o serviço primeiro")
                                    test == TestResult.Idle -> stringResource(R.string.act_test_area)
                                    test == TestResult.Running -> stringResource(R.string.act_test_running)
                                    test == TestResult.Ok -> "✓ ${stringResource(R.string.act_test_ok)}"
                                    else -> "✕ ${stringResource(R.string.act_test_failed)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (test == TestResult.Ok) FontWeight.Bold else FontWeight.Normal,
                                color = when (test) {
                                    TestResult.Ok -> KlyroColors.Green
                                    TestResult.Failed -> KlyroColors.Red
                                    TestResult.Running -> KlyroColors.Gold
                                    else -> KlyroColors.TextMuted
                                },
                            )
                        }
                        KlyroButton(
                            stringResource(R.string.act_test),
                            onClick = { runTest() },
                            primary = true,
                            enabled = status.ready && test != TestResult.Running,
                        )
                    }
                    if (testInfo.isNotBlank()) {
                        Text(testInfo, style = MaterialTheme.typography.labelSmall, color = KlyroColors.TextMuted)
                    }
                }
            }

            // 2. Setup Steps Header WITH Inline Globe Language Icon (no big separate button!)
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    tr("Activation Steps (pick one)", "Passos de ativação (escolha um)"),
                    style = MaterialTheme.typography.labelLarge,
                    color = KlyroColors.TextMuted,
                )
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showLangMenu = true }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("🌐", fontSize = 14.sp)
                        Text(
                            if (Lang.current(context) == Lang.PT) "PT" else "EN",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = KlyroColors.TextMuted,
                        )
                    }
                    DropdownMenu(
                        expanded = showLangMenu,
                        onDismissRequest = { showLangMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("English") },
                            onClick = {
                                showLangMenu = false
                                if (Lang.current(context) != Lang.EN) {
                                    Lang.set(context, Lang.EN)
                                    (context as? android.app.Activity)?.recreate()
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Português (BR)") },
                            onClick = {
                                showLangMenu = false
                                if (Lang.current(context) != Lang.PT) {
                                    Lang.set(context, Lang.PT)
                                    (context as? android.app.Activity)?.recreate()
                                }
                            },
                        )
                    }
                }
            }

            // Tab selector: Built-in (No Shizuku) is DEFAULT; Shizuku is optional!
            KlyroSegmented(
                listOf(
                    tr("Sabiq A1 (Built-in)", "Sabiq A1 (Integrado)"),
                    tr("Shizuku (Optional)", "Shizuku (Opcional)"),
                ),
                selected = tab,
                onSelect = { tab = it },
            )

            KlyroCard {
                when (tab) {
                    0 -> {
                        val isAndroid11Plus = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
                        KlyroStep(
                            1,
                            if (isAndroid11Plus) stringResource(R.string.act_wireless_pair) else tr("Android 8–10: enable port 5555 via PC", "Android 8–10: ative a porta 5555 via PC"),
                            done = adbStatus == AdbStatus.Connected,
                            note = adbError ?: if (isAndroid11Plus) {
                                tr("Recommended! Only this app needed — no Shizuku required (Android 11+).", "Recomendado! Só este app — sem Shizuku (Android 11+).")
                            } else {
                                tr("Wireless Debugging requires Android 11+. Run 'adb tcpip 5555' from PC once per reboot, or use the Shizuku tab.", "Depuração sem fio exige Android 11+. Use 'adb tcpip 5555' via PC ou a aba Shizuku.")
                            },
                        ) {
                            KlyroButton(
                                if (isAndroid11Plus) stringResource(R.string.act_wireless_open) else tr("Guide", "Guia"),
                                onClick = onOpenPairing,
                            )
                        }
                        KlyroDivider()
                        KlyroStep(
                            2,
                            stringResource(R.string.act_start_service),
                            done = status.backend == Backend.Adb && settings.activationMethod == ActivationMethod.WirelessDebugging,
                        ) {
                            KlyroButton(
                                if (status.starting) tr("Starting…", "Iniciando…")
                                else if (status.backend == Backend.Adb) tr("Restart", "Reiniciar")
                                else stringResource(R.string.act_start),
                                primary = status.backend != Backend.Adb,
                                enabled = !status.starting,
                                onClick = { startWith(ActivationMethod.WirelessDebugging) },
                            )
                        }
                    }
                    else -> {
                        KlyroStep(1, stringResource(R.string.act_shizuku_installed), done = shizuku != ShizukuState.NotInstalled) {
                            if (shizuku == ShizukuState.NotInstalled) {
                                KlyroButton(stringResource(R.string.act_shizuku_get), onClick = {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                })
                            }
                        }
                        KlyroDivider()
                        val running = shizuku == ShizukuState.NoPermission || shizuku == ShizukuState.Ready
                        KlyroStep(2, stringResource(R.string.act_shizuku_running), done = running, note = if (running) null else stringResource(R.string.act_shizuku_running_note)) {
                            if (!running) {
                                KlyroButton(stringResource(R.string.act_shizuku_open), enabled = shizuku != ShizukuState.NotInstalled, onClick = {
                                    context.packageManager.getLaunchIntentForPackage(ShizukuGate.PACKAGE)
                                        ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                })
                            }
                        }
                        KlyroDivider()
                        KlyroStep(3, stringResource(R.string.act_shizuku_permission), done = shizuku == ShizukuState.Ready) {
                            if (shizuku != ShizukuState.Ready) {
                                KlyroButton(stringResource(R.string.act_shizuku_authorize), enabled = shizuku == ShizukuState.NoPermission, onClick = {
                                    ShizukuGate.requestPermission { shizuku = ShizukuGate.state(context) }
                                })
                            }
                        }
                        KlyroDivider()
                        KlyroStep(
                            4,
                            stringResource(R.string.act_start_service),
                            done = status.backend == Backend.Shizuku,
                            note = tr("Optional: uses official Shizuku Binder IPC (Android 8–16).", "Opcional: usa Shizuku UserService oficial (Android 8–16)."),
                        ) {
                            KlyroButton(
                                if (status.starting) tr("Starting…", "Iniciando…")
                                else if (status.backend == Backend.Shizuku) tr("Restart", "Reiniciar")
                                else stringResource(R.string.act_start),
                                primary = status.backend != Backend.Shizuku,
                                enabled = shizuku == ShizukuState.Ready && !status.starting,
                                onClick = { startWith(ActivationMethod.Shizuku) },
                            )
                        }
                    }
                }
            }

            // 3. Expandable Diagnostics + OEM Troubleshooting Tips (super helpful for viewers!)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Surface(
                    onClick = {
                        showDiag = !showDiag
                        if (showDiag) injector.refreshDiagnostics()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = KlyroColors.Card,
                    border = BorderStroke(1.dp, KlyroColors.Border),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (showDiag) "Hide Diagnostics ▲" else "Diagnostics & Log ▼",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
                Surface(
                    onClick = { showBrandTips = !showBrandTips },
                    shape = RoundedCornerShape(10.dp),
                    color = KlyroColors.Card,
                    border = BorderStroke(1.dp, KlyroColors.Border),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (showBrandTips) "Hide Phone Tips ▲" else "Phone Fix Tips ▼",
                        style = MaterialTheme.typography.labelMedium,
                        color = KlyroColors.Gold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            if (showDiag) {
                KlyroCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            diagnostics.ifBlank { "No diagnostics yet. Tap Start first." },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp),
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KlyroButton("Refresh", onClick = { injector.refreshDiagnostics() })
                            KlyroButton("Copy Log", onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Diagnostics", diagnostics))
                                Toast.makeText(context, "Log copied!", Toast.LENGTH_SHORT).show()
                            })
                        }
                    }
                }
            }

            if (showBrandTips) {
                KlyroCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Brand-Specific Fixes (if Start/Test fails)", style = MaterialTheme.typography.labelLarge, color = KlyroColors.Gold)
                        Text("• Xiaomi / POCO / HyperOS: In Developer Options turn ON \"USB debugging (Security settings)\" and disable MIUI Optimization.", style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Text("• Realme / Oppo / OnePlus: In Developer Options turn ON \"Disable permission monitoring\".", style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Text("• Vivo / iQOO / Samsung: Turn OFF battery optimization for both this app and Shizuku.", style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Text("• Power tip: Mechanical RGB keyboards draw extra power — turn off RGB or use a powered USB hub.", style = MaterialTheme.typography.bodySmall, color = KlyroColors.TextMuted)
                    }
                }
            }

            // 4. Interactive 3D Keyboard & Mouse Tester
            Text(
                tr("OTG Hardware Tester", "Testador de Teclado e Mouse"),
                style = MaterialTheme.typography.labelLarge,
                color = KlyroColors.TextMuted,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            Surface(
                onClick = onOpenHardware3D,
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF1A1500),
                border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Open 3D Keyboard & Mouse Tester →", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = KlyroColors.Gold)
                        Text("Detects your device type, tilts in 3D, and lights up every pressed key, M4/M5 & scroll wheel!", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f))
                    }
                }
            }

            // 5. Permissions
            Text(
                stringResource(R.string.perm_title),
                style = MaterialTheme.typography.labelLarge,
                color = KlyroColors.TextMuted,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            KlyroCard {
                KlyroStep(
                    1,
                    tr("Display over other apps", "Exibir sobre outros apps"),
                    done = canOverlay,
                    note = tr("Turn ON for \"Sabiq A1 Keymapper\" (not Blockman GO).", "Ative para \"Sabiq A1 Keymapper\" (não Blockman GO)."),
                ) {
                    if (!canOverlay) {
                        KlyroButton(stringResource(R.string.perm_allow), onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.onFailure {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        })
                    }
                }
                KlyroDivider()
                KlyroStep(2, stringResource(R.string.perm_background), done = battery, note = stringResource(R.string.perm_background_note)) {
                    if (!battery) KlyroButton(stringResource(R.string.perm_allow), onClick = { askIgnoreBattery(context) })
                }
            }

            // 6. Smart Brand-Aware "Fix My Phone" Wizard + Cursor Pack & Streamer Visualizer + App Shortcuts
            SettingsExpandableCard(
                title = tr("Fix My Phone (Auto-Setup Wizard)", "Corrigir Meu Celular"),
                initiallyExpanded = !battery,
            ) {
                gg.klyro.mapper.ui.components.PhoneFixWizardCard(context = context)
            }
            SettingsExpandableCard(
                title = tr("Cursor Style & Streamer Key HUD", "Cursor e Teclas ao Vivo"),
                initiallyExpanded = false,
            ) {
                gg.klyro.mapper.ui.components.CursorAndStreamerCard(context = context)
            }
            SettingsKeymapLogsCard(context = context)
            SettingsExpandableCard(
                title = tr("App Shortcuts", "Atalhos do App"),
                initiallyExpanded = false,
            ) {
                AppShortcutsEditorCard(context = context)
            }

            // 7. Connected Keyboards and Mice
            Text(
                tr("Keyboards and mice", "Teclados e mouses"),
                style = MaterialTheme.typography.labelLarge,
                color = KlyroColors.TextMuted,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            val devices = remember { inputDeviceNames() }
            var ignored by remember { mutableStateOf(Hotkeys.ignoredDevices) }
            KlyroCard {
                if (devices.isEmpty()) {
                    Text(
                        tr("No keyboard or mouse connected.", "Nenhum teclado ou mouse conectado."),
                        style = MaterialTheme.typography.bodySmall,
                        color = KlyroColors.TextMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                devices.forEachIndexed { i, (name, kind) ->
                    if (i > 0) KlyroDivider()
                    val used = name !in ignored
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text(kind, style = MaterialTheme.typography.bodySmall, color = KlyroColors.TextMuted)
                        }
                        Switch(
                            checked = used,
                            onCheckedChange = { on ->
                                ignored = if (on) ignored - name else ignored + name
                                Hotkeys.ignoredDevices = ignored
                                Hotkeys.save(context)
                                injector.sendIgnoredDevices()
                            },
                        )
                    }
                }
            }

            // 8. About & Creator Credits (GPL-3.0 open-source compliance)
            Text(
                "About",
                style = MaterialTheme.typography.labelLarge,
                color = KlyroColors.TextMuted,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            KlyroCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.klyro_logo),
                            contentDescription = "Sabiq A1 Gaming",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(44.dp).clip(CircleShape),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Sabiq A1 Keymapper v${gg.klyro.mapper.BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                "Made By Sabiq A1 Gaming · BG-Safe (No Autoclicker)",
                                style = MaterialTheme.typography.bodySmall,
                                color = KlyroColors.Gold,
                            )
                            Text(
                                "Built on open-source Klyro (GPL-3.0), XtMapper, keysync & Shizuku.",
                                style = MaterialTheme.typography.labelSmall,
                                color = KlyroColors.TextMuted,
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/@SabiqA1Gaming"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFF0033).copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, Color(0xFFFF0033).copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                            Text(
                                tr("Watch Tutorials · @SabiqA1Gaming on YouTube ↗", "Tutoriais · @SabiqA1Gaming no YouTube ↗"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFF6B81),
                            )
                        }
                    }
                }
            }
            // Noticeable Stop All & Quit button
            Surface(
                onClick = onStopAllAndQuit,
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF3A1014),
                border = BorderStroke(1.2.dp, KlyroColors.Red.copy(alpha = 0.75f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "■ STOP ALL PROCESSES & QUIT",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFFF6B6B),
                    )
                }
            }
        }
    }
}

private const val TEST_POINTER = 9001

private fun inputDeviceNames(): List<Pair<String, String>> =
    InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
        .filter { !it.isVirtual }
        .mapNotNull { d ->
            val keyboard = d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
            val mouse = d.supportsSource(InputDevice.SOURCE_MOUSE)
            when {
                keyboard && mouse -> d.name to tr("Keyboard + mouse", "Teclado + mouse")
                keyboard -> d.name to tr("Keyboard", "Teclado")
                mouse -> d.name to "Mouse"
                else -> null
            }
        }
        .distinctBy { it.first }

@Composable
private fun SettingsExpandableCard(
    title: String,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(KlyroColors.Card)
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.Bold)
            Text(if (expanded) "▾" else "▸", color = Color(0xFFFFD60A), fontWeight = FontWeight.Bold)
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            content()
        }
    }
}

@Composable
private fun SettingsKeymapLogsCard(context: Context) {
    val game = gg.klyro.mapper.mapping.SabiqBedwarsPreset.BLOCKMAN_GO_PACKAGE
    val store = remember { gg.klyro.mapper.mapping.KeymapHistoryStore(context) }
    val repo = remember { gg.klyro.mapper.mapping.MappingRepository(context) }
    var state by remember { mutableStateOf(store.load(game)) }
    var notice by remember { mutableStateOf<String?>(null) }

    SettingsExpandableCard(
        title = tr("Keymapping Logs (${state.entries.size})", "Histórico de Keymaps (${state.entries.size})"),
        initiallyExpanded = false,
    ) {
        KlyroCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    notice ?: tr("Permanent history of every keymap edit. Tap Restore to activate any past version.", "Histórico permanente de edições. Toque em Restaurar."),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (notice != null) Color(0xFF34D399) else KlyroColors.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        KlyroButton("↶ Undo", enabled = state.canUndo, onClick = {
                            val (next, entry) = store.undo(game)
                            if (entry != null) {
                                state = next
                                val gp = repo.loadProfiles(game)
                                repo.saveProfiles(game, gp.copy(profiles = gp.profiles.map { if (it.id == gp.activeId) it.copy(mapping = entry.mapping) else it }))
                                notice = "Undone: ${entry.action}"
                            }
                        })
                    }
                    Box(Modifier.weight(1f)) {
                        KlyroButton("↷ Redo", enabled = state.canRedo, onClick = {
                            val (next, entry) = store.redo(game)
                            if (entry != null) {
                                state = next
                                val gp = repo.loadProfiles(game)
                                repo.saveProfiles(game, gp.copy(profiles = gp.profiles.map { if (it.id == gp.activeId) it.copy(mapping = entry.mapping) else it }))
                                notice = "Redone: ${entry.action}"
                            }
                        })
                    }
                }
                if (state.entries.isEmpty()) {
                    Text(
                        tr("No saved edits yet. Edit & save your HUD in Blockman GO to start logging.", "Nenhuma edição salva ainda."),
                        style = MaterialTheme.typography.bodySmall,
                        color = KlyroColors.TextMuted,
                    )
                } else {
                    state.entries.asReversed().take(30).forEachIndexed { revIdx, entry ->
                        val realIdx = state.entries.lastIndex - revIdx
                        val isCurrent = realIdx == state.cursor
                        if (revIdx > 0) KlyroDivider()
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (if (isCurrent) "● " else "") + entry.action,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCurrent) Color(0xFF38BDF8) else Color.White,
                                )
                                if (entry.details.isNotBlank()) {
                                    Text(entry.details, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD60A))
                                }
                                Text(
                                    "${entry.formattedTime()} · ${entry.mapping.components.size} controls",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KlyroColors.TextMuted,
                                )
                            }
                            if (!isCurrent) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(KlyroColors.Blue)
                                        .clickable {
                                            val (next, restored) = store.restore(game, entry.id)
                                            if (restored != null) {
                                                state = next
                                                val gp = repo.loadProfiles(game)
                                                repo.saveProfiles(game, gp.copy(profiles = gp.profiles.map { if (it.id == gp.activeId) it.copy(mapping = restored.mapping) else it }))
                                                notice = "Restored: ${restored.action}"
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text("Restore", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppShortcutsEditorCard(context: Context) {
    var toggleKey by remember { mutableIntStateOf(Hotkeys.toggleKey) }
    var lockKey by remember { mutableIntStateOf(Hotkeys.lockKey) }
    var menuKey by remember { mutableIntStateOf(Hotkeys.menuKey) }
    var hudKey by remember { mutableIntStateOf(Hotkeys.hudKey) }
    var emergencyKey by remember { mutableIntStateOf(Hotkeys.emergencyKey) }
    var listeningId by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }

    LaunchedEffect(listeningId) {
        if (listeningId != null) runCatching { focusRequester.requestFocus() }
    }

    fun applyKey(slot: String, code: Int) {
        when (slot) {
            "toggle" -> { toggleKey = code; Hotkeys.toggleKey = code }
            "lock" -> { lockKey = code; Hotkeys.lockKey = code }
            "menu" -> { menuKey = code; Hotkeys.menuKey = code }
            "hud" -> { hudKey = code; Hotkeys.hudKey = code }
            "emergency" -> { emergencyKey = code; Hotkeys.emergencyKey = code }
        }
        Hotkeys.save(context)
        gg.klyro.mapper.overlay.OverlayService.reloadSettings(context)
        listeningId = null
    }

    fun keyText(code: Int, zeroLabel: String): String =
        if (code == 0) zeroLabel else gg.klyro.mapper.mapping.keyLabel(code)

    KlyroCard {
        Column(
            Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    val slot = listeningId ?: return@onPreviewKeyEvent false
                    val native = ev.nativeKeyEvent
                    if (native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                        val code = native.keyCode
                        if (code != KeyEvent.KEYCODE_UNKNOWN && code != KeyEvent.KEYCODE_BACK) {
                            applyKey(slot, code)
                            return@onPreviewKeyEvent true
                        }
                    }
                    true
                }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (listeningId != null) tr("Press any keyboard key now…", "Pressione qualquer tecla agora…")
                    else tr("Tap a shortcut to rebind with any key or quick chip.", "Toque em um atalho para mudar a tecla."),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (listeningId != null) Color(0xFFFFD60A) else KlyroColors.TextMuted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    tr("Reset", "Restaurar"),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            Hotkeys.resetDefaults(context)
                            gg.klyro.mapper.overlay.OverlayService.reloadSettings(context)
                            toggleKey = Hotkeys.toggleKey
                            lockKey = Hotkeys.lockKey
                            menuKey = Hotkeys.menuKey
                            hudKey = Hotkeys.hudKey
                            emergencyKey = Hotkeys.emergencyKey
                            listeningId = null
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            data class ShortcutSpec(
                val id: String,
                val title: String,
                val desc: String,
                val code: Int,
                val zeroLabel: String,
                val quick: List<Pair<Int, String>>,
            )
            val specs = listOf(
                ShortcutSpec(
                    "toggle",
                    tr("Pause / Chat Mode", "Pausar / Modo Chat"),
                    tr("Toggles controls ON/OFF in-game", "Liga/desliga os controles no jogo"),
                    toggleKey,
                    tr("Off", "Desl."),
                    listOf(0 to "Off", KeyEvent.KEYCODE_F10 to "F10", KeyEvent.KEYCODE_F9 to "F9", KeyEvent.KEYCODE_F11 to "F11", KeyEvent.KEYCODE_F12 to "F12"),
                ),
                ShortcutSpec(
                    "lock",
                    tr("Look Mode (K+M Together)", "Modo Mira (Teclado+Mouse)"),
                    tr("Locks mouse for 360° look + simultaneous keyboard", "Trava o mouse para mira 360°"),
                    lockKey,
                    tr("Profile (`)", "Perfil (`)"),
                    listOf(0 to "Profile", KeyEvent.KEYCODE_GRAVE to "`", KeyEvent.KEYCODE_CTRL_LEFT to "Ctrl", KeyEvent.KEYCODE_ALT_LEFT to "Alt", KeyEvent.KEYCODE_F2 to "F2"),
                ),
                ShortcutSpec(
                    "menu",
                    tr("Open Overlay Menu", "Abrir Menu do Overlay"),
                    tr("Opens/closes the in-game settings sheet", "Abre/fecha o menu dentro do jogo"),
                    menuKey,
                    tr("Off", "Desl."),
                    listOf(0 to "Off", KeyEvent.KEYCODE_F11 to "F11", KeyEvent.KEYCODE_INSERT to "Ins", KeyEvent.KEYCODE_F7 to "F7"),
                ),
                ShortcutSpec(
                    "hud",
                    tr("Show / Hide Keymaps", "Mostrar / Esconder Botões"),
                    tr("Great for recording clean gameplay videos", "Ideal para gravar tela limpa"),
                    hudKey,
                    tr("Off", "Desl."),
                    listOf(0 to "Off", KeyEvent.KEYCODE_F6 to "F6", KeyEvent.KEYCODE_F4 to "F4", KeyEvent.KEYCODE_H to "H"),
                ),
                ShortcutSpec(
                    "emergency",
                    tr("Emergency Stop (+ Shift + Esc)", "Parada Emergência (+ Shift + Esc)"),
                    tr("Force-releases all touches immediately", "Solta todos os toques na hora"),
                    emergencyKey,
                    tr("Off", "Desl."),
                    listOf(0 to "Off", KeyEvent.KEYCODE_K to "K", KeyEvent.KEYCODE_MOVE_END to "End", KeyEvent.KEYCODE_BREAK to "Pause"),
                ),
            )

            specs.forEachIndexed { idx, spec ->
                if (idx > 0) KlyroDivider()
                val isListen = listeningId == spec.id
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(spec.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(spec.desc, style = MaterialTheme.typography.labelSmall, color = KlyroColors.TextMuted)
                        }
                        Surface(
                            onClick = { listeningId = if (isListen) null else spec.id },
                            shape = RoundedCornerShape(8.dp),
                            color = if (isListen) Color(0xFF332600) else KlyroColors.CardElevated,
                            border = BorderStroke(1.dp, if (isListen) Color(0xFFFFD60A) else KlyroColors.Border),
                        ) {
                            Text(
                                if (isListen) tr("Press key…", "Tecla…") else keyText(spec.code, spec.zeroLabel),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isListen) Color(0xFFFFD60A) else Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        spec.quick.forEach { (qCode, qLabel) ->
                            val selected = spec.code == qCode
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) KlyroColors.Blue else Color(0xFF1E2230))
                                    .clickable { applyKey(spec.id, qCode) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Text(qLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}
