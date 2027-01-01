package gg.klyro.mapper.ui.screens

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import gg.klyro.mapper.R
import gg.klyro.mapper.adb.AdbPairingDetector
import gg.klyro.mapper.adb.AdbRepository
import gg.klyro.mapper.adb.AdbStatus
import gg.klyro.mapper.pairing.PairingNotifications
import gg.klyro.mapper.ui.components.KlyroButton
import gg.klyro.mapper.ui.components.KlyroCard
import gg.klyro.mapper.ui.components.KlyroDivider
import gg.klyro.mapper.ui.components.KlyroStep
import gg.klyro.mapper.ui.components.KlyroTopBar
import gg.klyro.mapper.ui.theme.KlyroColors
import gg.klyro.mapper.ui.tr
import kotlinx.coroutines.launch

private fun notificationsAllowed(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 33) ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    else NotificationManagerCompat.from(context).areNotificationsEnabled()

@Composable
fun PairingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val adb = remember { AdbRepository.get(context) }
    val status by adb.status.collectAsStateWithLifecycle()
    val adbError by adb.lastError.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var notificationsOk by remember { mutableStateOf(notificationsAllowed(context)) }
    var detectorBound by remember { mutableStateOf(false) }

    // Manual pairing fallback (works even if mDNS notification doesn't show up on Xiaomi/Realme/Oppo/Vivo!)
    var manualPort by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    var manualBusy by remember { mutableStateOf(false) }
    var manualResult by remember { mutableStateOf<String?>(null) }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsOk = notificationsAllowed(context) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notificationsOk = notificationsAllowed(context) }

    val connection = remember {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                (service as? AdbPairingDetector.LocalBinder)?.service?.onPairingDetected = {
                    PairingNotifications.showEnterCode(context.applicationContext)
                }
            }
            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (detectorBound) runCatching { context.unbindService(connection) }
        }
    }

    val activated = stringResource(R.string.activated)
    LaunchedEffect(status) { if (status == AdbStatus.Connected) snackbar.showSnackbar(activated) }

    Box(
        Modifier
            .fillMaxSize()
            .background(KlyroColors.Background),
    ) {
        Column(Modifier.fillMaxSize()) {
            KlyroTopBar(stringResource(R.string.pairing_title), onBack)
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
                val isAndroid11Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                Text(
                    if (isAndroid11Plus) {
                        tr(
                            "No Shizuku needed! Pair once with Android's built-in Wireless Debugging (Android 11+).",
                            "Sem precisar do Shizuku! Pareie uma vez com a Depuração sem fio do Android (Android 11+).",
                        )
                    } else {
                        tr(
                            "Android ${Build.VERSION.RELEASE} detected — Wireless Debugging was added in Android 11. Use the one-time PC command below (or switch to the Shizuku tab).",
                            "Android ${Build.VERSION.RELEASE} detectado — Depuração sem fio exige Android 11+. Use o comando no PC abaixo (ou a aba Shizuku).",
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = KlyroColors.Gold,
                )

                if (!notificationsOk) {
                    KlyroCard {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(KlyroColors.Red))
                            Text(
                                stringResource(R.string.pairing_notifications_required),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            KlyroButton(stringResource(R.string.pairing_allow_notifications), primary = true, onClick = {
                                if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
                            })
                        }
                    }
                }

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    // Android 8–10 guide: built-in Wireless Debugging does not exist before Android 11!
                    KlyroCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                tr("Android 8–10 Setup (No Wireless Debugging Menu)", "Configuração Android 8–10"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                tr(
                                    "Google only added the Wireless Debugging toggle in Android 11+. On Android ${Build.VERSION.RELEASE}:\n\n" +
                                        "1. Check Settings → Software Update first (updating to Android 11+ unlocks no-PC pairing!).\n" +
                                        "2. Otherwise turn ON USB Debugging (on OPPO / Realme / OnePlus: also turn ON 'Disable permission monitoring').\n" +
                                        "3. Once per reboot, run:\n   adb tcpip 5555\n   • With PC: plug in via USB and run it in ADB.\n   • No PC: plug into a 2nd Android phone via USB/OTG and use Bugjaeger Mobile ADB or Chrome → webadb.com.\n" +
                                        "4. Unplug and tap Connect (Port 5555) below — or switch to the Shizuku (Optional) tab.",
                                    "O Google adicionou a Depuração sem fio apenas no Android 11+. No Android ${Build.VERSION.RELEASE}:\n\n" +
                                        "1. Veja se há atualização para Android 11+.\n" +
                                        "2. Ative Depuração USB (em OPPO / Realme / OnePlus: ative 'Desativar monitoramento de permissões').\n" +
                                        "3. Uma vez por reinício, rode 'adb tcpip 5555' via PC ou em outro celular Android (Bugjaeger / webadb.com).\n" +
                                        "4. Desconecte e toque em Conectar (Porta 5555) abaixo (ou use a aba Shizuku).",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = KlyroColors.TextMuted,
                            )
                            adbError?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = KlyroColors.Red)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                KlyroButton(stringResource(R.string.pairing_open_developer), onClick = {
                                    runCatching {
                                        context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }.onFailure {
                                        context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                })
                                KlyroButton(
                                    if (status == AdbStatus.Connecting) tr("Connecting…", "Conectando…") else tr("Connect (Port 5555)", "Conectar (Porta 5555)"),
                                    primary = true,
                                    enabled = status != AdbStatus.Connecting,
                                    onClick = { adb.connect(5555, "127.0.0.1") },
                                )
                            }
                        }
                    }
                } else {
                    // Method A: Auto notification pairing (Android 11+)
                    KlyroCard {
                        KlyroStep(1, stringResource(R.string.pairing_step1), done = false, note = stringResource(R.string.pairing_step1_note)) {
                            KlyroButton(stringResource(R.string.pairing_open_developer), onClick = {
                                val intent = Intent(context, AdbPairingDetector::class.java)
                                context.startService(intent)
                                detectorBound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                                runCatching {
                                    context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }.onFailure {
                                    context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            })
                        }
                        KlyroDivider()
                        KlyroStep(2, stringResource(R.string.pairing_step2), done = false)
                        KlyroDivider()
                        val connected = status == AdbStatus.Connected
                        KlyroStep(
                            3,
                            stringResource(R.string.pairing_step3),
                            done = connected,
                            note = if (connected) null else (adbError ?: stringResource(R.string.pairing_step3_note)),
                        ) {
                            if (!connected) {
                                KlyroButton(
                                    if (status == AdbStatus.Connecting) tr("Connecting…", "Conectando…") else stringResource(R.string.pairing_activate),
                                    primary = true,
                                    enabled = status != AdbStatus.Connecting,
                                    onClick = { adb.autoConnect() },
                                )
                            }
                        }
                    }

                    // Method B: Manual Port + 6-digit Code (for split-screen or phones where notification doesn't pop up!)
                    KlyroCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                tr("Manual Pairing (Split-Screen Fallback)", "Pareamento manual (Tela dividida)"),
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                            )
                            Text(
                                tr(
                                    "If the notification doesn't appear, open Wireless Debugging → Pair device with pairing code in split screen and type the Port (last 5 digits) & 6-digit Code here.",
                                    "Se a notificação não aparecer, abra Depuração sem fio → Parear com código em tela dividida e digite a Porta e o Código de 6 dígitos aqui.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = KlyroColors.TextMuted,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = manualPort,
                                    onValueChange = { manualPort = it.filter { ch -> ch.isDigit() }.take(5) },
                                    label = { Text(tr("Port", "Porta")) },
                                    placeholder = { Text("37483") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = manualCode,
                                    onValueChange = { manualCode = it.filter { ch -> ch.isDigit() }.take(6) },
                                    label = { Text(tr("6-digit Code", "Código")) },
                                    placeholder = { Text("123456") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            manualResult?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (it.startsWith("Paired")) KlyroColors.Green else KlyroColors.Red,
                                )
                            }
                            KlyroButton(
                                if (manualBusy) tr("Pairing…", "Pareando…") else tr("Pair Now", "Parear agora"),
                                primary = true,
                                enabled = !manualBusy && manualPort.length >= 4 && manualCode.length == 6,
                                onClick = {
                                    val p = manualPort.toIntOrNull() ?: return@KlyroButton
                                    manualBusy = true
                                    manualResult = null
                                    scope.launch {
                                        val ok = adb.pair(p, manualCode)
                                        manualBusy = false
                                        if (ok) {
                                            manualResult = "Paired successfully! Connecting…"
                                            adb.autoConnect()
                                        } else {
                                            manualResult = adb.lastError.value ?: "Pairing failed. Double-check the port & code (keep popup open)."
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
