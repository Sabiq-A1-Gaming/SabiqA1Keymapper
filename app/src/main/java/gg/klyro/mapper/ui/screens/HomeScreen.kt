package gg.klyro.mapper.ui.screens

import gg.klyro.mapper.ui.tr
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import gg.klyro.mapper.ui.theme.KlyroColors
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gg.klyro.mapper.R
import gg.klyro.mapper.adb.AdbRepository
import gg.klyro.mapper.data.ActivationMethod
import gg.klyro.mapper.data.Settings
import gg.klyro.mapper.game.Game
import gg.klyro.mapper.game.GameRepository
import gg.klyro.mapper.inject.Backend
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.input.InputSummary
import gg.klyro.mapper.input.inputSummary
import gg.klyro.mapper.mapping.MappingRepository
import gg.klyro.mapper.overlay.OverlayService
import gg.klyro.mapper.ui.components.AppIcon

// Cores minimalistas estilo monocromático escuro + detalhes precisos
private val MinimalBg = KlyroColors.Background
private val MinimalCard = KlyroColors.Card
private val MinimalCardElevated = KlyroColors.CardElevated
private val MinimalBorder = KlyroColors.Border
private val MinimalTextMuted = KlyroColors.TextMuted
private val MinimalGreen = KlyroColors.Green

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onAddGame: () -> Unit,
    onOpenActivation: () -> Unit,
    onOpenHardware3D: () -> Unit = {},
    onStopAllAndQuit: () -> Unit = {},
    externalNotice: String? = null,
    onDismissNotice: () -> Unit = {},
    onImportUri: (Uri) -> Unit = {},
) {
    val context = LocalContext.current
    val adb = remember { AdbRepository.get(context) }
    val games = remember { GameRepository.get(context) }
    val settings = remember { Settings(context) }
    val mappingRepo = remember { MappingRepository(context) }

    val injector = remember { TouchInjector.get(context) }
    val touch by injector.status.collectAsStateWithLifecycle()
    val gameList by games.games.collectAsStateWithLifecycle()
    val devices by remember { inputSummary(context) }.collectAsStateWithLifecycle(InputSummary())

    var toDelete by remember { mutableStateOf<Game?>(null) }
    var configGame by remember { mutableStateOf<Game?>(null) }
    var showCheatSheet by remember { mutableStateOf(false) }
    var showOverlayPermDialog by remember { mutableStateOf(false) }
    var localNotice by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var barEnabled by remember { mutableStateOf(mappingRepo.loadSettings().bottomBarEnabled) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                gg.klyro.mapper.mapping.Hotkeys.load(context)
                barEnabled = mappingRepo.loadSettings().bottomBarEnabled
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // Detect if Blockman Go is installed so we can offer a 1-tap Quick Add card!
    val bgInstalled = remember(gameList) {
        gg.klyro.mapper.mapping.SabiqBedwarsPreset.BLOCKMAN_GO_PACKAGES.firstNotNullOfOrNull { pkg ->
            if (gameList.any { it.packageName == pkg }) null
            else Game.load(context.packageManager, pkg)
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onImportUri(uri)
            refreshTick++
        }
    }

    LaunchedEffect(Unit) {
        games.load()
        if (settings.activationMethod == ActivationMethod.WirelessDebugging) adb.autoConnect()
        injector.start()
    }

    val connected = touch.ready
    val activeNotice = externalNotice ?: localNotice

    fun launchGame(pkg: String) {
        if (!AndroidSettings.canDrawOverlays(context)) {
            // Clearly explain the permission is for Sabiq A1 Keymapper — NOT Blockman GO!
            showOverlayPermDialog = true
        } else {
            ContextCompat.startForegroundService(context, OverlayService.intent(context, pkg))
            context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.startActivity(it) }
        }
    }

    Scaffold(
        containerColor = MinimalBg,
        topBar = {
            // TopBar minimalista com a estrela geométrica de 6 pontas
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MinimalCardElevated,
                    border = BorderStroke(1.dp, MinimalBorder),
                ) {
                    Image(
                        painter = painterResource(R.drawable.klyro_logo),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "Made By Sabiq A1 Gaming · " + when (touch.backend) {
                            Backend.Shizuku -> "Shizuku ON"
                            Backend.Adb -> "ADB ON"
                            Backend.None -> "Inactive"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (connected) KlyroColors.Gold else MinimalTextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Quick button to import .sabiqcfg / .krylogg / BlueStacks .cfg
                Surface(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(11.dp),
                    color = MinimalCardElevated,
                    border = BorderStroke(1.dp, MinimalBorder),
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_stat_klyro),
                            contentDescription = "Import config",
                            tint = KlyroColors.Gold,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            "Import",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }

                // Botão de Configurações / Ativação
                Surface(
                    onClick = onOpenActivation,
                    shape = RoundedCornerShape(11.dp),
                    color = MinimalCardElevated,
                    border = BorderStroke(1.dp, MinimalBorder),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(R.drawable.settings_24px),
                            contentDescription = stringResource(R.string.activation_title),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = 36.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Banner de aviso quando um arquivo .krylogg é aberto/importado
            if (activeNotice != null) {
                item {
                    Surface(
                        onClick = {
                            localNotice = null
                            onDismissNotice()
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF13221C),
                        border = BorderStroke(1.dp, MinimalGreen.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_stat_klyro),
                                contentDescription = null,
                                tint = MinimalGreen,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                activeNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                painterResource(R.drawable.close_24px),
                                contentDescription = tr("Close", "Fechar"),
                                tint = MinimalTextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // 1. Barra unificada minimalista de Status + Periféricos (inspirada no DualTopBar do KeySync)
            item {
                Surface(
                    onClick = onOpenActivation,
                    shape = RoundedCornerShape(16.dp),
                    color = MinimalCard,
                    border = BorderStroke(1.dp, MinimalBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(
                                    Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                connected -> MinimalGreen
                                                touch.starting -> KlyroColors.Gold
                                                else -> Color(0xFFF87171)
                                            },
                                        ),
                                )
                                Column {
                                    Text(
                                        when {
                                            touch.starting -> tr("Starting service…", "Iniciando serviço…")
                                            connected -> tr("Ready", "Motor de injeção pronto")
                                            else -> tr("Activation required", "Ativação necessária")
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                    )
                                    Text(
                                        when {
                                            touch.starting -> tr("Connecting to touch injection engine…", "Conectando ao motor…")
                                            connected -> {
                                                val mk = gg.klyro.mapper.mapping.Hotkeys.menuKey
                                                val mkText = if (mk != 0) gg.klyro.mapper.mapping.keyLabel(mk) else "notification Menu"
                                                if (barEnabled) {
                                                    tr("Swipe bottom glow bar or press $mkText in-game for menu", "Deslize a barra ou pressione $mkText no jogo")
                                                } else {
                                                    tr("Glow bar hidden — press $mkText or tap Menu in notification", "Barra oculta — pressione $mkText ou use a notificação")
                                                }
                                            }
                                            else -> tr("Tap here to activate (Built-in or Shizuku)", "Toque para ativar (Integrado ou Shizuku)")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MinimalTextMuted,
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MinimalCardElevated,
                                border = BorderStroke(1.dp, MinimalBorder),
                            ) {
                                Text(
                                    if (connected) "Settings" else tr("Activate", "Ativar"),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        HorizontalDivider(color = MinimalBorder)

                        // Compact Keyboard & Mouse status row
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MinimalDevicePill(
                                icon = R.drawable.keyboard_24px,
                                label = tr("Keyboard", "Teclado"),
                                status = if (devices.hasKeyboard) tr("Connected", "Conectado") else "Not found",
                                active = devices.hasKeyboard,
                                modifier = Modifier.weight(1f),
                            )
                            MinimalDevicePill(
                                icon = R.drawable.gi_unlock,
                                label = "Mouse",
                                status = if (devices.hasMouse) tr("Connected", "Conectado") else "Not found",
                                active = devices.hasMouse,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // Noticeable Stop All & Quit button — cleanly shuts down overlay, ADB/Shizuku, and exits app!
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                onClick = onOpenHardware3D,
                                shape = RoundedCornerShape(10.dp),
                                color = MinimalCardElevated,
                                border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                    Text("3D HW Test", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = KlyroColors.Gold)
                                }
                            }
                            Surface(
                                onClick = onStopAllAndQuit,
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF3A1014),
                                border = BorderStroke(1.dp, KlyroColors.Red.copy(alpha = 0.7f)),
                                modifier = Modifier.weight(1.3f),
                            ) {
                                Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                    Text("■ STOP ALL & QUIT", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, color = Color(0xFFFF6B6B))
                                }
                            }
                        }
                    }
                }
            }

            // Instant recovery banner whenever the overlay glow bar is hidden in Settings
            if (!barEnabled) {
                item {
                    Surface(
                        onClick = {
                            val updated = mappingRepo.loadSettings().copy(bottomBarEnabled = true)
                            mappingRepo.saveSettings(updated)
                            barEnabled = true
                            gg.klyro.mapper.overlay.OverlayService.reloadSettings(context)
                            localNotice = "Overlay glow bar turned back ON!"
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E1800),
                        border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val mk = gg.klyro.mapper.mapping.Hotkeys.menuKey
                            val mkText = if (mk != 0) gg.klyro.mapper.mapping.keyLabel(mk) else "Menu in notification"
                            Column(Modifier.weight(1f)) {
                                Text("Overlay Glow Bar is Hidden", style = MaterialTheme.typography.labelLarge, color = KlyroColors.Gold, fontWeight = FontWeight.Bold)
                                Text("Press $mkText in-game (or notification Menu), or tap here to show bar.", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = KlyroColors.Gold) {
                                Text("Show", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }

            // 1-tap Blockman Go Quick Add banner (when installed and not yet added)
            bgInstalled?.let { bg ->
                item {
                    Surface(
                        onClick = {
                            games.add(bg)
                            localNotice = "Blockman GO added with Sabiq A1 BedWars preset!"
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF1E1800),
                        border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppIcon(bg.icon, modifier = Modifier.size(40.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Add ${bg.name}", style = MaterialTheme.typography.titleSmall, color = KlyroColors.Gold)
                                Text("Sabiq A1 BedWars preset + 11 macros ready!", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = KlyroColors.Gold) {
                                Text("+ Add", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }

            // 2. Games List Header + Keybinds Cheat-Sheet button
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            tr("Games", "Jogos"),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Text(
                            "${gameList.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MinimalTextMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            onClick = { showCheatSheet = true },
                            shape = RoundedCornerShape(10.dp),
                            color = MinimalCardElevated,
                            border = BorderStroke(1.dp, MinimalBorder),
                        ) {
                            Text(
                                "Keybinds",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = KlyroColors.Gold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                        Surface(
                            onClick = onAddGame,
                            shape = RoundedCornerShape(10.dp),
                            color = KlyroColors.Blue,
                            contentColor = Color.White,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(painterResource(R.drawable.add_24px), null, modifier = Modifier.size(15.dp))
                                Text(
                                    tr("Add", "Adicionar"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Estado vazio minimalista
            if (gameList.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MinimalCard,
                        border = BorderStroke(1.dp, MinimalBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_stat_klyro),
                                contentDescription = null,
                                tint = MinimalTextMuted,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                stringResource(R.string.no_games),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MinimalTextMuted,
                            )
                            OutlinedButton(
                                onClick = onAddGame,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MinimalBorder),
                            ) {
                                Text(stringResource(R.string.add_game), color = Color.White)
                            }
                        }
                    }
                }
            }

            // Lista minimalista de jogos (cada jogo tem seu chip de config .krylogg e botão Jogar)
            items(gameList, key = { it.packageName }) { game ->
                val profiles = remember(game.packageName, refreshTick) { mappingRepo.loadProfiles(game.packageName) }
                val activeProfile = profiles.active

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = { if (connected) launchGame(game.packageName) else onOpenActivation() },
                            onLongClick = { toDelete = game },
                        ),
                    shape = RoundedCornerShape(16.dp),
                    color = MinimalCard,
                    border = BorderStroke(1.dp, MinimalBorder),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AppIcon(game.icon, modifier = Modifier.size(46.dp))

                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                game.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            // Chip clicável da config ativa (.krylogg) para exportar/compartilhar/trocar direto da Home
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MinimalCardElevated)
                                    .border(1.dp, MinimalBorder, RoundedCornerShape(6.dp))
                                    .clickable { configGame = game }
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_stat_klyro),
                                    contentDescription = null,
                                    tint = MinimalTextMuted,
                                    modifier = Modifier.size(10.dp),
                                )
                                Text(
                                    "${activeProfile.name} · ${activeProfile.mapping.components.size} keys",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                    color = MinimalTextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Configs button
                        IconButton(
                            onClick = { configGame = game },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.open_in_new_24px),
                                contentDescription = "Export / Import configs",
                                tint = MinimalTextMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }

                        // Botão de remover jogo
                        IconButton(
                            onClick = { toDelete = game },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.trash_24px),
                                contentDescription = stringResource(R.string.remove),
                                tint = MinimalTextMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }

                        // Botão Jogar minimalista
                        Surface(
                            onClick = { if (connected) launchGame(game.packageName) else onOpenActivation() },
                            shape = RoundedCornerShape(10.dp),
                            color = KlyroColors.Blue,
                            contentColor = Color.White,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(painterResource(R.drawable.play_arrow_24px), null, modifier = Modifier.size(15.dp))
                                Text(
                                    stringResource(R.string.play),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
            // Tasteful creator branding footer card with direct YouTube channel link
            item {
                Spacer(Modifier.height(4.dp))
                val openChannel = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/@SabiqA1Gaming"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        localNotice = "Channel: youtube.com/@SabiqA1Gaming"
                    }
                    Unit
                }
                Surface(
                    onClick = openChannel,
                    shape = RoundedCornerShape(14.dp),
                    color = MinimalCard,
                    border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.klyro_logo),
                            contentDescription = "Sabiq A1 Gaming",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(34.dp).clip(CircleShape),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Made By Sabiq A1 Gaming",
                                style = MaterialTheme.typography.labelLarge,
                                color = KlyroColors.Gold,
                            )
                            Text(
                                "v${gg.klyro.mapper.BuildConfig.VERSION_NAME} · BG-Safe (No Autoclicker)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MinimalTextMuted,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFFF0033).copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, Color(0xFFFF0033).copy(alpha = 0.55f)),
                        ) {
                            Text(
                                "YouTube ↗",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFF5C77),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // Quick config manager modal (.sabiqcfg / .krylogg / BlueStacks .cfg)
    configGame?.let { game ->
        var gp by remember(game.packageName, refreshTick) { mutableStateOf(mappingRepo.loadProfiles(game.packageName)) }
        var pasteCode by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { configGame = null },
            containerColor = MinimalCard,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(R.drawable.ic_stat_klyro), null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("Configs · ${game.name}", style = MaterialTheme.typography.titleMedium)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Share .sabiqcfg files with viewers — tapping the file opens and imports it automatically. BlueStacks .cfg files are also supported!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MinimalTextMuted,
                    )
                    gp.profiles.forEach { p ->
                        val isActive = p.id == gp.activeId
                        Surface(
                            onClick = {
                                gp = gp.copy(activeId = p.id)
                                mappingRepo.saveProfiles(game.packageName, gp)
                                refreshTick++
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isActive) MinimalCardElevated else MinimalBg,
                            border = BorderStroke(1.dp, if (isActive) Color.White else MinimalBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(p.name, fontWeight = FontWeight.Bold, color = Color.White)
                                    Text(tr("${p.mapping.components.size} controls", "${p.mapping.components.size} controles"), style = MaterialTheme.typography.labelSmall, color = MinimalTextMuted)
                                }
                                if (isActive) {
                                    Text(tr("Active", "Ativa"), style = MaterialTheme.typography.labelSmall, color = MinimalGreen, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                runCatching {
                                    mappingRepo.shareConfigFile(context, gp.active, game.packageName)
                                }.onFailure {
                                    val code = mappingRepo.export(gp.active, game.packageName)
                                    context.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Config", code))
                                    localNotice = "Config code copied!"
                                }
                                configGame = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = KlyroColors.Blue, contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Share .sabiqcfg", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        FilledTonalButton(
                            onClick = {
                                val file = mappingRepo.saveConfigFile(context, gp.active, game.packageName)
                                val code = mappingRepo.export(gp.active, game.packageName)
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("Sabiq A1 Config", code))
                                localNotice = "Saved: ${file.name} (and code copied)"
                                configGame = null
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Copy", fontSize = 12.sp)
                        }
                    }

                    HorizontalDivider(color = MinimalBorder)

                    OutlinedTextField(
                        value = pasteCode,
                        onValueChange = { pasteCode = it },
                        placeholder = { Text("Paste SABIQ-V1: or BlueStacks JSON...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val dm = context.resources.displayMetrics
                                val w = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
                                val h = minOf(dm.widthPixels, dm.heightPixels).toFloat()
                                val fresh = gg.klyro.mapper.mapping.Profile(
                                    gg.klyro.mapper.mapping.MappingRepository.newId(),
                                    "${gg.klyro.mapper.mapping.SabiqBedwarsPreset.PRESET_NAME} (Default)",
                                    mappingRepo.defaultPreset(w, h, dm.density),
                                )
                                gp = gp.copy(activeId = fresh.id, profiles = gp.profiles + fresh)
                                mappingRepo.saveProfiles(game.packageName, gp)
                                refreshTick++
                                localNotice = "Added fresh Sabiq A1 BedWars default profile!"
                                configGame = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, KlyroColors.Gold.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("+ Load Fresh Default BedWars Preset", fontSize = 12.sp, color = KlyroColors.Gold, fontWeight = FontWeight.Bold)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                configGame = null
                                filePicker.launch(arrayOf("*/*"))
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Open file (.cfg)", fontSize = 12.sp, color = Color.White)
                        }
                        FilledTonalButton(
                            onClick = {
                                val raw = pasteCode.ifBlank {
                                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                                    clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                }
                                val imported = mappingRepo.import(raw)
                                if (imported != null) {
                                    gp = gp.copy(activeId = imported.id, profiles = gp.profiles + imported)
                                    mappingRepo.saveProfiles(game.packageName, gp)
                                    refreshTick++
                                    localNotice = "Config '${imported.name}' imported!"
                                    configGame = null
                                } else {
                                    localNotice = "Invalid code or config file"
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Import", fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { configGame = null }) {
                    Text(tr("Close", "Fechar"), color = Color.White)
                }
            },
        )
    }

    if (showOverlayPermDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayPermDialog = false },
            containerColor = MinimalCard,
            title = {
                Text(
                    "Allow 'Display over other apps'",
                    color = KlyroColors.Gold,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    "Find and turn ON \"Sabiq A1 Keymapper\" in the next screen — NOT Blockman GO.\n\n(This permission lets Sabiq A1 Keymapper draw your keymap buttons over the game.)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPermDialog = false
                        runCatching {
                            context.startActivity(
                                Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure {
                            context.startActivity(
                                Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = KlyroColors.Blue, contentColor = Color.White),
                ) {
                    Text("Open Settings", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showOverlayPermDialog = false }) {
                    Text("Cancel", color = MinimalTextMuted)
                }
            },
        )
    }

    if (showCheatSheet) {
        val lockLbl = remember(showCheatSheet) {
            gg.klyro.mapper.mapping.Hotkeys.load(context)
            if (gg.klyro.mapper.mapping.Hotkeys.lockKey != 0) gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.lockKey) else "Ctrl"
        }
        val toggleLbl = remember(showCheatSheet) {
            if (gg.klyro.mapper.mapping.Hotkeys.toggleKey != 0) gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.toggleKey) else "Off"
        }
        val menuLbl = remember(showCheatSheet) {
            if (gg.klyro.mapper.mapping.Hotkeys.menuKey != 0) gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.menuKey) else "Swipe Glow Bar"
        }
        val hudLbl = remember(showCheatSheet) {
            if (gg.klyro.mapper.mapping.Hotkeys.hudKey != 0) gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.hudKey) else "Off"
        }
        val emergLbl = remember(showCheatSheet) {
            if (gg.klyro.mapper.mapping.Hotkeys.emergencyKey != 0) "Shift + Esc + ${gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.emergencyKey)}" else "Off"
        }
        AlertDialog(
            onDismissRequest = { showCheatSheet = false },
            containerColor = MinimalCard,
            title = { Text("App Shortcuts", color = KlyroColors.Gold, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        lockLbl to "Toggle Mouse Lock / Look Mode",
                        "F8" to "Reset Hotbar Tracker to Slot 1",
                        toggleLbl to "Toggle Controls ON / OFF (Chat Mode)",
                        menuLbl to "Open / Close Overlay Menu",
                        hudLbl to "Show / Hide On-Screen Keymaps",
                        emergLbl to "Emergency Stop (Release All)",
                    ).forEach { (k, desc) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MinimalTextMuted)
                        }
                    }
                    HorizontalDivider(color = MinimalBorder, modifier = Modifier.padding(top = 4.dp))
                    Text(
                        "Customize these anytime in Settings → App Shortcuts.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MinimalTextMuted,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showCheatSheet = false }) { Text("Close", color = Color.White) }
            },
        )
    }

    toDelete?.let { game ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            containerColor = MinimalCard,
            title = { Text(stringResource(R.string.remove_game_title), color = Color.White) },
            text = { Text(stringResource(R.string.remove_game_message, game.name), color = MinimalTextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    games.remove(game.packageName)
                    toDelete = null
                }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) {
                    Text(stringResource(android.R.string.cancel), color = Color.White)
                }
            },
        )
    }
}

@Composable
private fun MinimalDevicePill(
    icon: Int,
    label: String,
    status: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(11.dp))
            .background(MinimalCardElevated)
            .border(1.dp, MinimalBorder, RoundedCornerShape(11.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = if (active) Color.White else MinimalTextMuted,
            modifier = Modifier.size(17.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
            )
            Text(
                status,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) MinimalGreen else MinimalTextMuted,
            )
        }
    }
}
