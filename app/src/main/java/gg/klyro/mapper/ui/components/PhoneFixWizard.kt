package gg.klyro.mapper.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import gg.klyro.mapper.mapping.MappingRepository
import gg.klyro.mapper.ui.theme.KlyroColors
import gg.klyro.mapper.ui.tr

/**
 * Feature #3: Smart Brand-Aware "Fix My Phone" One-Click Setup Wizard.
 * Detects Realme/Oppo (ColorOS), Xiaomi/Redmi/Poco (HyperOS/MIUI), Vivo/iQOO (OriginOS/FuntouchOS),
 * Samsung (One UI), and Google Pixel / Stock Android — with live checkmarks & exact deep-links!
 */
@Composable
fun PhoneFixWizardCard(context: Context) {
    val brand = remember { Build.MANUFACTURER.lowercase() + " " + Build.BRAND.lowercase() }
    val brandInfo = remember(brand) { detectBrandTips(brand) }
    val overlayOk = remember { Settings.canDrawOverlays(context) }
    val batteryOk = remember {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    val notifOk = remember {
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    Column(
        Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    tr("Detected: ${brandInfo.name}", "Detectado: ${brandInfo.name}"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = KlyroColors.Gold,
                )
                Text(
                    "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MODEL}",
                    style = MaterialTheme.typography.labelSmall,
                    color = KlyroColors.TextMuted,
                )
            }
        }

        // Live system permission checklist
        WizardCheckRow(
            title = tr("Display over other apps", "Sobrepor outros apps"),
            subtitle = if (overlayOk) tr("Ready", "Pronto") else tr("Required for overlay & cursor", "Necessário para overlay e cursor"),
            ok = overlayOk,
            actionLabel = tr("Fix", "Abrir"),
        ) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        WizardCheckRow(
            title = tr("Battery: Unrestricted", "Bateria: Sem restrição"),
            subtitle = if (batteryOk) tr("Ready (won't kill overlay)", "Pronto") else tr("Prevents lag & background kills", "Evita travar em segundo plano"),
            ok = batteryOk,
            actionLabel = tr("Fix", "Abrir"),
        ) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        WizardCheckRow(
            title = tr("Notifications (for silent pairing)", "Notificações"),
            subtitle = if (notifOk) tr("Ready (overlay is silent)", "Pronto") else tr("Needed for Wireless Pairing code box", "Usado no pareamento sem fio"),
            ok = notifOk,
            actionLabel = tr("Fix", "Abrir"),
        ) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        val isPre11 = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
        WizardCheckRow(
            title = if (isPre11) tr("Developer Options / USB Debugging", "Opções do Desenvolvedor / Depuração USB") else tr("Developer Options / Wireless Debug", "Opções do Desenvolvedor"),
            subtitle = if (isPre11) tr("Android 8–10: USB Debugging + 'adb tcpip 5555' (via PC or 2nd phone)", "Android 8–10: Depuração USB + 'adb tcpip 5555' (PC ou 2º celular)") else tr("Turn ON Wireless Debugging (no PC needed)", "Ative a Depuração sem fio"),
            ok = false,
            showNeutral = true,
            actionLabel = tr("Open", "Abrir"),
        ) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        // Brand-specific hidden killer toggles
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF171E2E))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                tr("${brandInfo.name} Must-Check Tips:", "Dicas para ${brandInfo.name}:"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            brandInfo.tips.forEach { tip ->
                Text(
                    "• $tip",
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 15.sp),
                    color = KlyroColors.TextMuted,
                )
            }
        }

        // 1-tap diagnostics copy so viewers can easily share device info when asking for help
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF171E2E))
                .border(1.dp, KlyroColors.Border, RoundedCornerShape(10.dp))
                .clickable {
                    val repo = MappingRepository(context)
                    val s = repo.loadSettings()
                    gg.klyro.mapper.mapping.Hotkeys.load(context)
                    val injectorStatus = gg.klyro.mapper.inject.TouchInjector.get(context).status.value
                    val report = buildString {
                        appendLine("Sabiq A1 Keymapper v${gg.klyro.mapper.BuildConfig.VERSION_NAME} (${gg.klyro.mapper.BuildConfig.VERSION_CODE})")
                        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${brandInfo.name})")
                        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                        appendLine("OverlayPerm: $overlayOk | BatteryUnrestricted: $batteryOk | NotifPerm: $notifOk")
                        appendLine("Backend: ${injectorStatus.backend} | Ready: ${injectorStatus.ready} | ServiceRunning: ${gg.klyro.mapper.overlay.OverlayService.isRunning}")
                        if (!injectorStatus.error.isNullOrBlank()) appendLine("Error: ${injectorStatus.error}")
                        appendLine("GlowBar: ${s.bottomBarEnabled} (edge=${s.handleEdge}) | StreamerHUD: ${s.streamerHudEnabled} | Cursor: ${s.cursorStyle}")
                        appendLine("MenuKey: ${gg.klyro.mapper.mapping.Hotkeys.menuKey} | ToggleKey: ${gg.klyro.mapper.mapping.Hotkeys.toggleKey} | LockKey: ${gg.klyro.mapper.mapping.Hotkeys.lockKey}")
                    }
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Sabiq A1 Debug Info", report))
                    android.widget.Toast.makeText(context, "Debug info copied — paste it in your bug report!", android.widget.Toast.LENGTH_SHORT).show()
                }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                tr("Copy Debug Info (For Help / Comments)", "Copiar Diagnóstico"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = KlyroColors.Gold,
            )
        }
    }
}

@Composable
private fun WizardCheckRow(
    title: String,
    subtitle: String,
    ok: Boolean,
    showNeutral: Boolean = false,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF131926))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (ok) KlyroColors.Green else if (showNeutral) Color(0xFF38BDF8) else KlyroColors.Red),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (ok) "✓" else if (showNeutral) "i" else "!",
                color = Color(0xFF0B101D),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Color.White, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = KlyroColors.TextMuted)
        }
        Text(
            if (ok) tr("Done", "OK") else actionLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) KlyroColors.Green else Color(0xFF0B101D),
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (ok) KlyroColors.Green.copy(alpha = 0.16f) else KlyroColors.Gold)
                .clickable(onClick = onAction)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

private data class BrandTips(val name: String, val tips: List<String>)

private fun detectBrandTips(brand: String): BrandTips = when {
    brand.contains("realme") || brand.contains("oppo") || brand.contains("oneplus") -> BrandTips(
        "ColorOS / Realme / Oppo / OnePlus",
        listOf(
            "Developer Options → turn ON 'Disable Permission Monitoring' (critical for touch injection!).",
            "Battery → set Sabiq A1 Keymapper to 'Allow background activity' & 'Don't optimize'.",
            "Recent apps → tap ⋮ on Sabiq A1 Keymapper → Lock it so it never closes in-game.",
        ),
    )
    brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> BrandTips(
        "HyperOS / MIUI (Xiaomi / Poco / Redmi)",
        listOf(
            "Developer Options → turn ON 'USB Debugging (Security Settings)' so touches inject.",
            "App Info → Battery Saver → 'No restrictions' & enable 'Autostart'.",
            "App Info → Other permissions → allow 'Display pop-up windows while running in background'.",
        ),
    )
    brand.contains("vivo") || brand.contains("iqoo") -> BrandTips(
        "OriginOS / FuntouchOS (Vivo / iQOO)",
        listOf(
            "Settings → Battery → High background power consumption → enable Sabiq A1.",
            "Developer Options → turn ON 'Wireless Debugging' (Android 11+) or run 'adb tcpip 5555' via PC on Android 8–10.",
            "Lock Sabiq A1 in Recents to prevent aggressive RAM cleanup.",
        ),
    )
    brand.contains("samsung") -> BrandTips(
        "Samsung One UI",
        listOf(
            "Battery → Background usage limits → add Sabiq A1 to 'Never sleeping apps'.",
            "Disable Game Booster 'Block navigation' conflicts if you want bottom bar access.",
        ),
    )
    else -> BrandTips(
        "Android Stock / Pixel",
        listOf(
            "Developer Options → turn ON 'Wireless Debugging' (Android 11+) & pair with 6-digit code. On Android 8–10, use 'adb tcpip 5555' via PC or Shizuku.",
            "Battery → set Sabiq A1 Keymapper to 'Unrestricted'.",
        ),
    )
}

/**
 * Feature #2 + #5 combined settings card:
 *  - Streamer Overlay Key-Press Visualizer toggle (`W A S D / Shift / Space / LMB / RMB / SCR`)
 *  - Custom Cursor Pack (`Android Black`, `Windows White`, `Minecraft Cross`, `Sabiq Gold`)
 *  - Cursor Size slider (`0.7x .. 1.8x`) & Quick Color Picker
 */
@Composable
fun CursorAndStreamerCard(context: Context) {
    val repo = remember { MappingRepository(context) }
    var cfg by remember { mutableStateOf(repo.loadSettings()) }
    var style by remember { mutableIntStateOf(cfg.cursorStyle) }
    var size by remember { mutableFloatStateOf(cfg.cursorSize) }
    var tint by remember { mutableStateOf(cfg.cursorTint) }
    var streamer by remember { mutableStateOf(cfg.streamerHudEnabled) }
    var barEnabled by remember { mutableStateOf(cfg.bottomBarEnabled) }
    var barEdge by remember { mutableIntStateOf(cfg.handleEdge) }

    fun save(
        newStyle: Int = style,
        newSize: Float = size,
        newTint: Long = tint,
        newStreamer: Boolean = streamer,
        newBarEnabled: Boolean? = null,
        newBarEdge: Int? = null,
    ) {
        val latest = repo.loadSettings()
        style = newStyle; size = newSize; tint = newTint; streamer = newStreamer
        val finalBarEnabled = newBarEnabled ?: latest.bottomBarEnabled
        val finalBarEdge = newBarEdge ?: latest.handleEdge
        barEnabled = finalBarEnabled; barEdge = finalBarEdge
        val updated = latest.copy(
            cursorStyle = newStyle,
            cursorSize = newSize,
            cursorTint = newTint,
            streamerHudEnabled = newStreamer,
            bottomBarEnabled = finalBarEnabled,
            handleEdge = finalBarEdge,
        )
        cfg = updated
        repo.saveSettings(updated)
        gg.klyro.mapper.overlay.OverlayService.reloadSettings(context)
    }

    Column(
        Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Feature #2 toggle
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    tr("Streamer Key Visualizer (On-Screen HUD)", "Visualizador de Teclas (Live)"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    tr("Shows live WASD, Shift, Space & Mouse clicks for videos", "Mostra teclas pressionadas ao vivo no vídeo"),
                    style = MaterialTheme.typography.labelSmall,
                    color = KlyroColors.TextMuted,
                )
            }
            Switch(checked = streamer, onCheckedChange = { save(newStreamer = it) })
        }

        // Overlay swipe bar recovery toggle (always reachable even if hidden in-game!)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    tr("Overlay Glow Swipe Bar", "Barra de Gesto do Overlay"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    tr("Turn OFF if it touches your Home button", "Desligue se cobrir o botão Início"),
                    style = MaterialTheme.typography.labelSmall,
                    color = KlyroColors.TextMuted,
                )
            }
            Switch(checked = barEnabled, onCheckedChange = {
                save(newBarEnabled = it)
                if (!it) {
                    val menuKey = gg.klyro.mapper.mapping.Hotkeys.menuKey
                    val keyText = if (menuKey != 0) gg.klyro.mapper.mapping.keyLabel(menuKey) else "notification Menu"
                    android.widget.Toast.makeText(
                        context,
                        "Glow bar hidden — press $keyText or tap Menu in notification to open overlay",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            })
        }
        if (!barEnabled) {
            val menuKey = remember(barEnabled) {
                gg.klyro.mapper.mapping.Hotkeys.load(context)
                gg.klyro.mapper.mapping.Hotkeys.menuKey
            }
            val openHint = if (menuKey != 0) gg.klyro.mapper.mapping.keyLabel(menuKey) else "Off"
            Text(
                tr(
                    "While hidden: press $openHint (change in App Shortcuts), tap Menu in the notification, or turn back ON above.",
                    "Enquanto oculta: pressione $openHint, toque em Menu na notificação, ou ative acima.",
                ),
                style = MaterialTheme.typography.labelSmall,
                color = KlyroColors.Gold,
            )
        }
        if (barEnabled) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Bottom", "Top", "Left", "Right").forEachIndexed { idx, name ->
                    val sel = barEdge == idx
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) KlyroColors.Gold else Color(0xFF171E2E))
                            .border(1.dp, if (sel) KlyroColors.Gold else KlyroColors.Border, RoundedCornerShape(8.dp))
                            .clickable { save(newBarEdge = idx) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (sel) Color(0xFF0B101D) else Color.White,
                        )
                    }
                }
            }
        }

        KlyroDivider()

        // Feature #5 cursor style picker
        Text(
            tr("Cursor Style", "Estilo do Cursor"),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Android", "Windows", "Cross", "Gold").forEachIndexed { idx, name ->
                val sel = style == idx
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sel) KlyroColors.Gold else Color(0xFF171E2E))
                        .border(1.dp, if (sel) KlyroColors.Gold else KlyroColors.Border, RoundedCornerShape(8.dp))
                        .clickable { save(newStyle = idx, newTint = 0L) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (sel) Color(0xFF0B101D) else Color.White,
                    )
                }
            }
        }

        // Cursor size slider
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("Cursor Size", "Tamanho do Cursor"), style = MaterialTheme.typography.labelSmall, color = Color.White)
                Text("%.1fx".format(size), style = MaterialTheme.typography.labelSmall, color = KlyroColors.Gold, fontWeight = FontWeight.Bold)
            }
            Slider(value = size, onValueChange = { save(newSize = it) }, valueRange = 0.7f..1.8f)
        }

        // Cursor color picker
        Text(
            tr("Cursor Color (Auto or Custom)", "Cor do Cursor"),
            style = MaterialTheme.typography.labelSmall,
            color = KlyroColors.TextMuted,
        )
        val palette = listOf(
            0L to "Auto",
            0xFF0A0A0AL to "Black",
            0xFFFFFFFFL to "White",
            0xFFFFD60AL to "Gold",
            0xFF38BDF8L to "Cyan",
            0xFF34D399L to "Green",
            0xFFFF4D6DL to "Red",
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            palette.forEach { (argb, _) ->
                val sel = tint == argb
                val fill = if (argb == 0L) Color(0xFF283249) else Color(argb.toInt())
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(fill)
                        .border(if (sel) 2.5.dp else 1.dp, if (sel) KlyroColors.Gold else Color.White.copy(alpha = 0.35f), CircleShape)
                        .clickable { save(newTint = argb) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (argb == 0L) Text("A", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
