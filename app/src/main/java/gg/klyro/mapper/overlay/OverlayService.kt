package gg.klyro.mapper.overlay

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.collectAsState
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import gg.klyro.mapper.R
import gg.klyro.mapper.engine.InputRouter
import gg.klyro.mapper.engine.MappingEngine
import gg.klyro.mapper.inject.RawInput
import gg.klyro.mapper.inject.TouchInjector
import gg.klyro.mapper.input.InputSummary
import gg.klyro.mapper.input.inputSummary
import gg.klyro.mapper.mapping.ControlsSettings
import gg.klyro.mapper.mapping.GameProfiles
import gg.klyro.mapper.mapping.HudMapping
import gg.klyro.mapper.mapping.MappingRepository
import gg.klyro.mapper.mapping.MappingType
import gg.klyro.mapper.mapping.label
import gg.klyro.mapper.ui.MainActivity
import gg.klyro.mapper.ui.theme.KlyroTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Serviço em primeiro plano do overlay. Nenhuma janela pega o foco do jogo: o teclado e o mouse são
 * lidos pelo servidor shell e chegam aqui pelo [InputRouter]. Janelas, de baixo para cima:
 *  1. Controles desenhados por cima do jogo (sem toque).
 *  2. Painel lateral com as opções.
 *  3. Botão flutuante.
 *  4. Editor (só enquanto edita), também por cima do jogo, que continua aparecendo.
 */
class OverlayService : LifecycleService(), SavedStateRegistryOwner {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(gg.klyro.mapper.ui.Lang.wrap(newBase))
    }


    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var wm: WindowManager
    private lateinit var mappings: MappingRepository
    private lateinit var injector: TouchInjector
    private lateinit var engine: MappingEngine
    private lateinit var router: InputRouter
    private val inputListener: (RawInput) -> Unit = { router.onRaw(it) }

    private lateinit var overlayRootParams: WindowManager.LayoutParams
    private var overlayRoot: android.widget.FrameLayout? = null
    private var controls: ComposeView? = null
    private var streamerHudView: StreamerHudView? = null
    private var streamerDragOverlay: android.widget.FrameLayout? = null
    private var cursorView: VirtualCursorView? = null
    private var bubble: android.widget.FrameLayout? = null
    private var sheet: ComposeView? = null
    private var editor: ComposeView? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var sheetParams: WindowManager.LayoutParams
    private var editorParams: WindowManager.LayoutParams? = null
    private var sheetOpen = false
    private val sheetOpenState = mutableStateOf(false)
    private val isMovingKeys = mutableStateOf(false)
    private val editorOpenState = mutableStateOf(false)
    private val handleBottomInsetState = mutableStateOf(0)
    @Volatile private var suppressFgCheckUntil = 0L
    /** Live interactive drawer progress (0f = hidden below bottom, 1f = fully visible). */
    private val sheetProgress = mutableStateOf(0f)
    private var sheetAnimating = false
    private var gamePackage: String? = null

    // Estado lido pelas telas em Compose.
    private val mapping = mutableStateOf(HudMapping())
    private val settings = mutableStateOf(ControlsSettings())
    private val controlsOn = mutableStateOf(true)
    private val battery = mutableStateOf(0)
    private val charging = mutableStateOf(false)
    private val wifiBars = mutableStateOf(0)

    private val batteryReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            i ?: return
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level >= 0) battery.value = level * 100 / scale
            val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            charging.value = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
        }
    }

    /** Wi-Fi & battery poll strictly on Dispatchers.IO so Binder IPC NEVER stalls the main thread / cursor! */
    private fun startWifiWatch() = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val wifi = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        val bm = applicationContext.getSystemService(android.os.BatteryManager::class.java)
        while (true) {
            if (settings.value.showStats && inGame.value) {
                val bars = runCatching {
                    @Suppress("DEPRECATION")
                    val rssi = wifi.connectionInfo.rssi
                    @Suppress("DEPRECATION")
                    if (rssi <= -127) 0 else android.net.wifi.WifiManager.calculateSignalLevel(rssi, 5)
                }.getOrDefault(0)
                val cap = runCatching { bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrDefault(-1)
                if (wifiBars.value != bars) wifiBars.value = bars
                if (cap in 1..100 && battery.value != cap) battery.value = cap
            }
            kotlinx.coroutines.delay(5000)
        }
    }
    private val showControls = mutableStateOf(true)
    private val locked = mutableStateOf(false)
    private val profiles = mutableStateOf<GameProfiles?>(null)
    private val devices = mutableStateOf(InputSummary())
    private val inGame = mutableStateOf(true)
    private val lastInputLabel = mutableStateOf("")
    private val hostHasFocus = mutableStateOf(false)
    private val hostHasCapture = mutableStateOf(false)
    private var lastScreenW = 0
    private var lastScreenH = 0
    /** Immutable source profile loaded from disk — ALWAYS scale from this so keys never drift! */
    private var rawProfileMapping = HudMapping()

    /** Called by the laid-out Compose BoxWithConstraints so engine ALWAYS has exact real rendered screen bounds! */
    private fun onRealOverlaySize(w: Float, h: Float) {
        if (w <= 1f || h <= 1f) return
        val wi = w.roundToInt()
        val hi = h.roundToInt()
        engine.screenWidth = w
        engine.screenHeight = h
        if (wi != lastScreenW || hi != lastScreenH) {
            lastScreenW = wi
            lastScreenH = hi
            val source = if (rawProfileMapping.components.isNotEmpty()) rawProfileMapping else mapping.value
            val scaled = source.scaledTo(w, h, resources.displayMetrics.density)
            mapping.value = scaled
            engine.mapping = scaled
            syncHandleLayout()
        }
    }

    override fun onCreate() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        super.onCreate()
        isRunning = true
        // Prioritize cursor & input dispatch alongside the 3D game so the kernel scheduler never stalls the cursor!
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        androidx.core.content.ContextCompat.registerReceiver(
            this, batteryReceiver, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        startWifiWatch()
        startPointerCaptureWatchdog()
        startHeldTouchHeartbeat()
        wm = getSystemService(WindowManager::class.java)
        mappings = MappingRepository(this)
        injector = TouchInjector.get(this)
        val dm = resources.displayMetrics
        val initW = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val initH = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        engine = MappingEngine(injector, dm.density, initW, initH)
        router = InputRouter(engine, injector)
        // CRITICAL FIX: Start with controls ON immediately so keyboard/mouse work even before foregroundWatch emits!
        router.controlsOn = controlsOn.value
        router.screenDensity = dm.density
        router.onSheetDragProgress = { p ->
            lifecycleScope.launch {
                if (editor != null) return@launch
                sheetAnimating = false
                val v = sheet ?: return@launch
                if (v.visibility != View.VISIBLE) {
                    v.visibility = View.VISIBLE
                    syncOverlayAlphas(modalOpen = true)
                }
                sheetProgress.value = p.coerceIn(0f, 1f)
            }
        }
        router.onSheetDragEnd = { p ->
            lifecycleScope.launch {
                if (editor != null) return@launch
                if (p >= 0.28f) setSheetOpen(true) else setSheetOpen(false)
            }
        }
        router.onPassThroughTap = { tx, ty ->
            passTapThroughGlow(tx, ty)
        }
        router.onAutoRelockAfterCloseX = {
            lifecycleScope.launch {
                kotlinx.coroutines.delay(90L)
                if (inGame.value && controlsOn.value && !sheetOpen && editor == null && !locked.value) {
                    router.setLocked(true)
                }
            }
        }
        router.onCursorPos = { x, y -> cursorView?.updatePos(x, y) }
        router.onVisualizerKey = { code, down -> streamerHudView?.onKey(code, down) }
        router.onVisualizerMouse = { btn, down -> streamerHudView?.onMouse(btn, down) }
        router.onVisualizerWheel = { dir -> streamerHudView?.onWheel(dir) }
        router.onAfterUnlockClick = {
            bubble?.postDelayed({
                if (inGame.value && controlsOn.value && !locked.value && !sheetOpen && editor == null) {
                    injector.checkImeNow()
                }
            }, 280L)
        }
        router.onLastInput = { lbl ->
            lifecycleScope.launch { lastInputLabel.value = lbl }
        }
        injector.addInputListener(inputListener)
        gg.klyro.mapper.mapping.Hotkeys.load(this)
        injector.sendIgnoredDevices()
        // Tecla de liga/desliga e parada de emergência chegam pela thread do servidor: volta pra principal.
        router.onToggleControls = {
            lifecycleScope.launch {
                controlsOn.value = !controlsOn.value
                router.controlsOn = controlsOn.value && inGame.value
                syncBubbleFocusMode()
                val toggleLbl = if (gg.klyro.mapper.mapping.Hotkeys.toggleKey != 0) gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.toggleKey) else "Menu"
                android.widget.Toast.makeText(
                    this@OverlayService,
                    if (controlsOn.value) "Controls ON" else "Chat mode (Controls paused) — press $toggleLbl or open Menu to resume",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
        router.onToggleMenu = {
            lifecycleScope.launch {
                setSheetOpen(!sheetOpen)
            }
        }
        router.onToggleHud = {
            lifecycleScope.launch {
                showControls.value = !showControls.value
            }
        }
        router.onEmergency = {
            lifecycleScope.launch {
                router.setLocked(false)
                engine.releaseAll()
                controlsOn.value = false
                router.controlsOn = false
                syncBubbleFocusMode()
                android.widget.Toast.makeText(this@OverlayService, "Emergency stop: controls off", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        lifecycleScope.launch {
            router.locked.collect { isLocked ->
                locked.value = isLocked
                // Immediately hide VirtualCursorView when entering Look Mode (even if PointerCapture was already ON!)
                if (isLocked) cursorView?.setShown(false)
                setPointerCapture(isLocked)
                syncCursorVisibility()
            }
        }
        // Teclado/mouse entrando e saindo: mostra aviso sem mexer no perfil salvo.
        lifecycleScope.launch { inputSummary(this@OverlayService).collect { devices.value = it } }
        // Detecta em tempo real se o usuário está dentro do jogo: se sair do jogo (Home, outro app, etc.),
        // esconde automaticamente os controles e destrava o mouse; ao voltar pro jogo, reaparece sozinho!
        lifecycleScope.launch {
            injector.foregroundPackage.collect { fg ->
                updateInGameVisibility(fg)
            }
        }
        // Auto-detect open textbox / chat keyboard so normal typing & Enter to send work seamlessly!
        lifecycleScope.launch {
            var wasControlsOnBeforeIme = false
            var wasLockedBeforeIme = false
            injector.imeShown.collect { shown ->
                if (!inGame.value || editor != null) return@collect
                if (shown) {
                    wasControlsOnBeforeIme = controlsOn.value
                    wasLockedBeforeIme = locked.value
                    if (locked.value) router.setLocked(false)
                    if (controlsOn.value) {
                        controlsOn.value = false
                        router.controlsOn = false
                        syncBubbleFocusMode()
                    }
                } else {
                    if (wasControlsOnBeforeIme) {
                        controlsOn.value = true
                        router.controlsOn = true
                        syncBubbleFocusMode()
                        if (wasLockedBeforeIme) router.setLocked(true)
                        kickStartupCaptureBurst()
                    }
                    wasControlsOnBeforeIme = false
                    wasLockedBeforeIme = false
                }
            }
        }
    }

    private fun syncCursorVisibility() {
        val show = settings.value.smoothCursor &&
            !locked.value &&
            hostHasCapture.value &&
            controlsOn.value &&
            inGame.value &&
            !sheetOpen &&
            editor == null &&
            !captureUnsupported
        cursorView?.let {
            if (show) it.applyAppearance(settings.value.cursorStyle, settings.value.cursorSize, settings.value.cursorTint)
            it.setShown(show)
        }
    }

    private var lastFocusBounceAt = 0L
    private var missingFocusPolls = 0

    /**
     * Exact same WindowManager focus-stack reset that minimizing & reopening Blockman GO triggers:
     * briefly sets FLAG_NOT_FOCUSABLE then restores FLAG_NOT_TOUCH_MODAL + requests PointerCapture
     * so tapping "Play" from Sabiq A1 Keymapper grabs the Material black cursor AUTOMATICALLY!
     */
    private fun bounceFocusForCapture() {
        val b = bubble ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastFocusBounceAt < 1800L) return
        if (!b.isAttachedToWindow || sheetOpen || editor != null || !controlsOn.value || !inGame.value) return
        val wantCapture = (locked.value || settings.value.smoothCursor) && !captureUnsupported
        if (!wantCapture || b.hasPointerCapture()) return
        lastFocusBounceAt = now
        missingFocusPolls = 0
        bubbleParams.flags = bubbleParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { wm.updateViewLayout(b, bubbleParams) }
        b.postDelayed({
            if (!b.isAttachedToWindow || sheetOpen || editor != null || !controlsOn.value || !inGame.value) return@postDelayed
            bubbleParams.flags = (bubbleParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            runCatching { wm.updateViewLayout(b, bubbleParams) }
            b.post {
                runCatching {
                    b.requestFocus()
                    b.requestPointerCapture()
                }
                syncCursorVisibility()
            }
        }, 60L)
    }

    /** Rapid startup capture burst so tapping "Play" from Sabiq A1 immediately grabs the black cursor with zero restart! */
    private fun kickStartupCaptureBurst() {
        val b = bubble ?: return
        for (delayMs in longArrayOf(60L, 180L, 350L, 600L, 950L, 1400L, 2000L)) {
            b.postDelayed({
                if (controlsOn.value && inGame.value && !sheetOpen && editor == null && b.isAttachedToWindow) {
                    val wantCapture = (locked.value || settings.value.smoothCursor) && !captureUnsupported
                    if (wantCapture && !b.hasPointerCapture()) {
                        if (delayMs == 950L || (delayMs >= 1400L && !b.hasWindowFocus())) {
                            bounceFocusForCapture()
                        } else {
                            runCatching {
                                b.requestFocus()
                                if (b.hasWindowFocus()) b.requestPointerCapture()
                            }
                        }
                    }
                    syncCursorVisibility()
                }
            }, delayMs)
        }
    }

    /** Keeps keyboard focus AND PointerCapture alive during gameplay so moving the mouse never kills keyboard input! */
    private fun startPointerCaptureWatchdog() = lifecycleScope.launch {
        while (true) {
            val needFastPoll = controlsOn.value && inGame.value && !sheetOpen && editor == null && !hostHasCapture.value && (locked.value || settings.value.smoothCursor)
            val healthy = controlsOn.value && inGame.value && !sheetOpen && editor == null && hostHasFocus.value && hostHasCapture.value
            // Event-driven callbacks (onPointerCaptureChange / onWindowFocusChanged) handle recovery immediately!
            // When healthy, sleep 8s so watchdog runnables never disturb the cursor.
            kotlinx.coroutines.delay(if (needFastPoll) 220L else if (healthy) 8000L else 600L)
            val b = bubble ?: continue
            if (!b.isAttachedToWindow) continue
            val active = controlsOn.value && inGame.value && !sheetOpen && editor == null
            if (!active) {
                hostHasFocus.value = runCatching { b.hasWindowFocus() }.getOrDefault(false)
                hostHasCapture.value = runCatching { b.hasPointerCapture() }.getOrDefault(false)
                continue
            }
            b.post {
                if (!b.isAttachedToWindow) return@post
                // Self-healing visibility guard: ensures overlay & glow handle can NEVER get permanently stuck hidden!
                if (!sheetOpen && editor == null && streamerDragOverlay == null && inGame.value) {
                    if (sheetOpenState.value) sheetOpenState.value = false
                    if (isMovingKeys.value) isMovingKeys.value = false
                    if (editorOpenState.value) editorOpenState.value = false
                    if (sheetProgress.value > 0f) sheetProgress.value = 0f
                    if (overlayRoot?.visibility != View.VISIBLE) overlayRoot?.visibility = View.VISIBLE
                    if (controls?.visibility != View.VISIBLE) controls?.visibility = View.VISIBLE
                    if (b.visibility != View.VISIBLE) b.visibility = View.VISIBLE
                }
                val winFocus = runCatching { b.hasWindowFocus() }.getOrDefault(false)
                val cap = runCatching { b.hasPointerCapture() }.getOrDefault(false)
                if (hostHasFocus.value != winFocus) hostHasFocus.value = winFocus
                if (hostHasCapture.value != cap) {
                    hostHasCapture.value = cap
                    syncCursorVisibility()
                }
                if (!b.hasFocus()) runCatching { b.requestFocus() }
                val wantCapture = (locked.value || settings.value.smoothCursor) && !captureUnsupported
                if (wantCapture && !cap && winFocus) {
                    missingFocusPolls = 0
                    runCatching { b.requestPointerCapture() }
                } else if (wantCapture && !cap && !winFocus) {
                    missingFocusPolls++
                    if (missingFocusPolls >= 3) {
                        bounceFocusForCapture()
                    }
                } else if (!wantCapture && cap) {
                    missingFocusPolls = 0
                    runCatching { b.releasePointerCapture() }
                } else {
                    missingFocusPolls = 0
                }
            }
        }
    }

    /** Gently keeps held keyboard touches alive while moving Android's original hardware mouse cursor in Unlocked Mode. */
    private fun startHeldTouchHeartbeat() = lifecycleScope.launch {
        while (true) {
            kotlinx.coroutines.delay(55)
            if (controlsOn.value && inGame.value && !locked.value && !settings.value.smoothCursor && !sheetOpen && editor == null) {
                engine.pulseHeldTouches()
            }
        }
    }

    private fun isTransientSystemPkg(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p == "com.android.systemui" ||
            p == "android" ||
            p.startsWith("com.google.android.inputmethod") ||
            p.startsWith("com.android.inputmethod") ||
            p.contains("permissioncontroller") ||
            p.contains("honeyboard") ||
            p.contains("gboard") ||
            p.contains("screenshot") ||
            p.contains("smartcapture") ||
            p.contains("screenrecorder") ||
            p.contains("screencapture") ||
            p.contains("screen_capture") ||
            p.contains("capture") ||
            p.contains("volume") ||
            p.contains("biometric") ||
            p.contains("smartsidebar") ||
            p.contains("gamespace") ||
            p.contains("gameassistant") ||
            p.contains("gamecenter") ||
            p.contains("gametools") ||
            p.contains("gameturbo") ||
            p.contains("floatingwindow") ||
            p.contains("coloros.float") ||
            p.contains("oplus.float") ||
            p.contains("oplus.notification") ||
            p.contains("oplus.uiengine") ||
            p.contains("oplus.gesture") ||
            p.contains("oplus.atlas") ||
            p.contains("coloros.gesture") ||
            p.contains("coloros.oshare") ||
            p.contains("intentresolver") ||
            p.contains("chooser") ||
            p.contains("telecom") ||
            p.contains("incallui") ||
            p.contains("securitycenter") ||
            p.contains("multiwindow")
    }

    private fun updateInGameVisibility(fg: String) {
        val target = gamePackage
        if (fg.isBlank() || target.isNullOrBlank()) return
        // Ignore transient system UI (volume slider, notification shade, keyboard) so overlay NEVER vanishes randomly!
        if (isTransientSystemPkg(fg)) return
        val visible = fg == target || (fg == packageName && (editor != null || sheetOpen || locked.value || streamerDragOverlay != null))
        if (!visible && android.os.SystemClock.uptimeMillis() < suppressFgCheckUntil) return
        // Even if inGame was ALREADY true (fresh launch from Play button!), once the game actually takes
        // foreground without PointerCapture granted, bounce our window focus stack automatically!
        if (fg == target && !sheetOpen && editor == null && controlsOn.value) {
            bubble?.let { b ->
                if ((locked.value || settings.value.smoothCursor) && !captureUnsupported && !b.hasPointerCapture()) {
                    b.postDelayed({ bounceFocusForCapture() }, 250L)
                }
            }
        }
        if (inGame.value == visible) return
        inGame.value = visible
        router.controlsOn = controlsOn.value && visible
        if (!visible) {
            if (locked.value) router.setLocked(false)
            if (sheetOpen) setSheetOpen(false)
            if (editor != null) closeEditor()
        }
        if (editor == null) {
            val vis = if (visible) View.VISIBLE else View.GONE
            overlayRoot?.visibility = vis
            controls?.visibility = vis
            bubble?.visibility = vis
            // CRITICAL FIX: NEVER force the settings sheet open when returning to Blockman GO!
            sheet?.visibility = if (visible && sheetOpen) View.VISIBLE else View.GONE
            syncBubbleFocusMode()
            syncHandleLayout()
            syncCursorVisibility()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_MENU) {
            if (bubble != null) setSheetOpen(!sheetOpen)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD_SETTINGS) {
            gg.klyro.mapper.mapping.Hotkeys.load(this)
            val s = mappings.loadSettings()
            settings.value = s
            engine.settings = s
            cursorView?.applyAppearance(s.cursorStyle, s.cursorSize, s.cursorTint)
            streamerHudView?.setPosition(s.streamerHudX, s.streamerHudY)
            streamerHudView?.setHudEnabled(s.streamerHudEnabled && inGame.value && controlsOn.value && editor == null)
            syncHandleLayout()
            syncCursorVisibility()
            return START_NOT_STICKY
        }
        gamePackage = intent?.getStringExtra(EXTRA_GAME) ?: gamePackage
        startInForeground()
        reloadMapping()
        settings.value = mappings.loadSettings()
        engine.settings = settings.value
        // CRITICAL FIX: Always restore visibility, capture flag & armed state on reopen!
        inGame.value = true
        controlsOn.value = true
        sheetOpen = false
        sheetOpenState.value = false
        isMovingKeys.value = false
        editorOpenState.value = false
        captureUnsupported = false
        router.controlsOn = true
        injector.start()
        val detached = bubble == null || bubble?.isAttachedToWindow != true || overlayRoot?.isAttachedToWindow != true
        if (detached) {
            listOfNotNull<View>(editor, bubble, sheet, overlayRoot).forEach { v -> runCatching { wm.removeView(v) } }
            editor = null; bubble = null; sheet = null; overlayRoot = null; streamerHudView = null; cursorView = null; controls = null
            show()
        } else if (editor == null) {
            cursorView?.applyAppearance(settings.value.cursorStyle, settings.value.cursorSize, settings.value.cursorTint)
            streamerHudView?.setPosition(settings.value.streamerHudX, settings.value.streamerHudY)
            overlayRoot?.visibility = View.VISIBLE
            controls?.visibility = View.VISIBLE
            bubble?.visibility = View.VISIBLE
            sheet?.visibility = if (sheetOpen) View.VISIBLE else View.GONE
            syncBubbleFocusMode()
            syncHandleLayout()
            syncCursorVisibility()
        }
        // Immediately grab focus & capture as soon as Blockman GO launches from tapping Play!
        kickStartupCaptureBurst()
        return START_NOT_STICKY
    }

    private fun reloadMapping() {
        val gp = mappings.loadProfiles(gamePackage)
        rawProfileMapping = gp.active.mapping
        val m = if (lastScreenW > 1 && lastScreenH > 1) {
            rawProfileMapping.scaledTo(lastScreenW.toFloat(), lastScreenH.toFloat(), resources.displayMetrics.density)
        } else rawProfileMapping
        profiles.value = gp
        mapping.value = m
        engine.mapping = m
    }

    private fun switchProfile(id: String) {
        val gp = profiles.value ?: return
        mappings.saveProfiles(gamePackage, gp.copy(activeId = id))
        reloadMapping()
    }

    private var foregroundStarted = false

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        // Delete legacy channel so Android permanently clears any old sound/vibration settings!
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL) }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_overlay), NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
        if (foregroundStarted) return
        foregroundStarted = true
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val menu = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_MENU), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_klyro)
            .setContentTitle(getString(R.string.overlay_running))
            .setContentText(getString(R.string.overlay_running_summary))
            .setContentIntent(open)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setSound(null)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .addAction(0, "Menu", menu)
            .addAction(0, getString(R.string.overlay_stop), stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun composeView(content: @Composable () -> Unit) = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@OverlayService)
        setViewTreeSavedStateRegistryOwner(this@OverlayService)
        setContent { KlyroTheme { content() } }
    }

    private fun show() {
        val density = resources.displayMetrics.density
        val bubbleW = (BUBBLE_W_DP * density).roundToInt()
        val bubbleH = (BUBBLE_H_DP * density).roundToInt()
        val sheetWidth = (SHEET_DP * density).roundToInt()

        // 1. SINGLE merged full-screen HARDWARE-ACCELERATED overlay window (`alpha = 0.78f` strictly under
        //    Android 12-15's 0.8f cap -> ZERO ColorOS popup!) with TRUE GPU rendering (60/90/120 FPS cursor!).
        //    PlayControls has ZERO infinite animations and ZERO per-second FPS listeners -> 0 frames/sec idle cost!
        val playControlsView = composeView {
            PlayControls(
                mapping = mapping.value,
                opacity = settings.value.opacity,
                show = showControls.value && controlsOn.value,
                locked = locked.value,
                lockLabel = if (gg.klyro.mapper.mapping.Hotkeys.lockKey != 0) {
                    gg.klyro.mapper.mapping.keyLabel(gg.klyro.mapper.mapping.Hotkeys.lockKey)
                } else mapping.value.components.firstOrNull {
                    (it.type == MappingType.MouseUnlock || it.type == MappingType.Aim) && it.binding.keyCode != android.view.KeyEvent.KEYCODE_UNKNOWN
                }?.binding?.label() ?: "Ctrl",
                devices = devices.value,
                stats = if (settings.value.showStats) GameStats(
                    fps = -1,
                    battery = battery.value,
                    charging = charging.value,
                    wifiBars = wifiBars.value,
                    style = settings.value.statsStyle,
                ) else null,
                layer = engine.activeLayer.collectAsState().value,
                showBottomGlow = settings.value.bottomBarEnabled && !sheetOpenState.value && !isMovingKeys.value && !editorOpenState.value,
                handleEdge = settings.value.handleEdge,
                handleBottomInsetPx = handleBottomInsetState.value,
                onScreenSize = { w, h -> onRealOverlaySize(w, h) },
            )
        }
        val gpuStreamer = StreamerHudView(this).apply {
            setPosition(settings.value.streamerHudX, settings.value.streamerHudY)
        }
        val gpuCursor = VirtualCursorView(this).apply {
            applyAppearance(settings.value.cursorStyle, settings.value.cursorSize, settings.value.cursorTint)
        }
        controls = playControlsView
        streamerHudView = gpuStreamer
        cursorView = gpuCursor
        overlayRootParams = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        ).apply { alpha = ALPHA_PLAY }
        overlayRoot = android.widget.FrameLayout(this).apply {
            setViewTreeLifecycleOwner(this@OverlayService)
            setViewTreeSavedStateRegistryOwner(this@OverlayService)
            isClickable = false
            isFocusable = false
            setLayerType(View.LAYER_TYPE_NONE, null)
            @Suppress("DEPRECATION")
            systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            addView(
                playControlsView,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                gpuStreamer,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                gpuCursor,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }.also {
            wm.addView(it, overlayRootParams)
        }

        // 2. Fixed MATCH_PARENT overlay sheet container so closing ALWAYS slides straight down at dead center
        //    (never drifts bottom-right!) AND clicking anywhere outside the card immediately closes it!
        sheetParams = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = ALPHA_SHEET
        }
        sheet = composeView {
            val targetProgress = sheetProgress.value
            val isVisible = sheetOpenState.value || targetProgress > 0.001f
            if (!isVisible) return@composeView
            val anim = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
            androidx.compose.runtime.LaunchedEffect(targetProgress, sheetAnimating) {
                if (sheetAnimating) {
                    anim.animateTo(
                        targetValue = targetProgress,
                        animationSpec = androidx.compose.animation.core.spring(
                            dampingRatio = 0.88f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
                        ),
                    )
                } else {
                    anim.snapTo(targetProgress)
                }
            }
            val p = anim.value.coerceIn(0f, 1f)
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
            ) {
                // Transparent outside-tap catcher -> clicking anywhere outside closes the overlay!
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { setSheetOpen(false) }
                        },
                )
                // Strictly bottom-centered straight-down vertical slide (ZERO bottom-right drift!)
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .align(androidx.compose.ui.Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .graphicsLayer {
                            alpha = (p * 1.35f).coerceIn(0f, 1f)
                            translationY = (1f - p) * (size.height.coerceAtLeast(260f * density) + 48f * density)
                        },
                ) {
                    OverlaySheet(
                    gamePackage = gamePackage,
                    state = SheetState(
                        controlsOn = controlsOn.value,
                        showControls = showControls.value,
                        locked = locked.value,
                        settings = settings.value,
                        buttonCount = mapping.value.components.size,
                        profiles = profiles.value,
                        devices = devices.value,
                        lastKey = lastInputLabel.value,
                        focusOk = hostHasFocus.value,
                        captureOk = hostHasCapture.value,
                        keyCount = router.keyEventCount,
                        moveCount = router.mouseMoveCount,
                    ),
                    onProfile = { switchProfile(it) },
                    onControlsOn = {
                        controlsOn.value = it
                        router.controlsOn = it && inGame.value
                        syncBubbleFocusMode()
                        syncHandleLayout()
                    },
                    onShowControls = { showControls.value = it },
                    onOpacity = { updateSettings(settings.value.copy(opacity = it)) },
                    onShowStats = { updateSettings(settings.value.copy(showStats = it)) },
                    onStatsStyle = { updateSettings(settings.value.copy(statsStyle = it)) },
                    onSensitivity = { updateSettings(settings.value.copy(mouseSensitivity = it)) },
                    onCursorSpeed = { updateSettings(settings.value.copy(cursorSpeed = it)) },
                    onSmoothCursor = { /* Permanently enabled to prevent key drops */ },
                    onBottomBarEnabled = { on ->
                        updateSettings(settings.value.copy(bottomBarEnabled = on))
                        if (!on) {
                            android.widget.Toast.makeText(
                                this@OverlayService,
                                "Swipe bar hidden — tap 'Menu' in notification or Settings to bring it back",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    },
                    onHandleEdge = { updateSettings(settings.value.copy(handleEdge = it)) },
                    onStreamerHud = { updateSettings(settings.value.copy(streamerHudEnabled = it)) },
                    onMoveStreamerHud = { openStreamerMoveMode() },
                    onSetCursorStyle = { updateSettings(settings.value.copy(cursorStyle = it, cursorTint = 0L)) },
                    onCycleCursorStyle = { updateSettings(settings.value.copy(cursorStyle = (settings.value.cursorStyle + 1) % 4, cursorTint = 0L)) },
                    onLock = {
                        setSheetOpen(false)
                        router.setLocked(true)
                    },
                    onStartInjector = { injector.start() },
                    onEdit = { openEditor() },
                    onClose = { setSheetOpen(false) },
                    onStop = { stopSelf() },
                    )
                }
            }
        }.also {
            it.visibility = View.GONE
            wm.addView(it, sheetParams)
        }

        // 3. Lightweight native FrameLayout host (NO 3rd Compose runtime!) overriding dispatchKeyEvent
        //    and dispatchCapturedPointerEvent + native swipe handle positioned safely ABOVE Home/nav buttons!
        bubbleParams = overlayParams(
            (HANDLE_W_DP * density).roundToInt(),
            (HANDLE_H_DP * density).roundToInt(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = navBarBottomInsetPx()
            // Invisible touch/key host (`0.01f`) so bubble NEVER stacks opacity on top of overlayRoot or sheet!
            // (The golden glow is already rendered inside overlayRoot by HandleGlowView.)
            alpha = ALPHA_HOST
        }
        val host = object : android.widget.FrameLayout(this) {
            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                if (router.onAndroidKey(event)) return true
                return super.dispatchKeyEvent(event)
            }

            override fun dispatchCapturedPointerEvent(event: android.view.MotionEvent): Boolean {
                return handleCapturedPointer(event)
            }

            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
                if (event.actionMasked == android.view.MotionEvent.ACTION_SCROLL) {
                    // When PointerCapture is active, dispatchCapturedPointerEvent already delivers ACTION_SCROLL!
                    if (hasPointerCapture()) return true
                    val vScroll = event.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL)
                    if (vScroll != 0f) {
                        router.onAndroidWheelDelta(vScroll)
                        return true
                    }
                }
                return super.dispatchGenericMotionEvent(event)
            }

            override fun onPointerCaptureChange(hasCapture: Boolean) {
                super.onPointerCaptureChange(hasCapture)
                hostHasCapture.value = hasCapture
                if (hasCapture) captureUnsupported = false
                syncCursorVisibility()
            }

            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                hostHasFocus.value = hasWindowFocus
                if (!isAttachedToWindow) return
                // On focus loss, trigger ONE instant foreground check instead of polling dumpsys every 1s!
                if (!hasWindowFocus) {
                    injector.setActivePlay(false)
                    if (android.os.SystemClock.uptimeMillis() >= suppressFgCheckUntil) {
                        injector.checkForegroundNow()
                    }
                    return
                }
                val wantCapture = (locked.value || settings.value.smoothCursor) && !captureUnsupported
                if (controlsOn.value && inGame.value && !sheetOpen && editor == null) {
                    injector.setActivePlay(true)
                    if (wantCapture && !hasPointerCapture()) {
                        runCatching {
                            requestFocus()
                            requestPointerCapture()
                        }
                    } else if (!locked.value && !wantCapture) {
                        engine.reassertHeldTouches()
                    }
                }
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            pointerIcon = android.view.PointerIcon.getSystemIcon(this@OverlayService, android.view.PointerIcon.TYPE_NULL)
            val fullDist = (170f * density).coerceAtLeast(160f)
            val slop = 14f * density
            var startX = 0f
            var startY = 0f
            var dragging = false
            var swiped = false
            setOnTouchListener { _, ev ->
                if (!settings.value.bottomBarEnabled || editor != null) return@setOnTouchListener false
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        startX = ev.rawX
                        startY = ev.rawY
                        dragging = true
                        swiped = false
                        sheetAnimating = false
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (!dragging) return@setOnTouchListener false
                        val towardCenter = when (settings.value.handleEdge) {
                            1 -> ev.rawY - startY
                            2 -> ev.rawX - startX
                            3 -> startX - ev.rawX
                            else -> startY - ev.rawY
                        }
                        if (!swiped && towardCenter >= slop) swiped = true
                        if (swiped) {
                            val p = (towardCenter / fullDist).coerceIn(0f, 1f)
                            if (p > 0.02f) {
                                sheet?.let { v ->
                                    if (v.visibility != View.VISIBLE) {
                                        v.visibility = View.VISIBLE
                                        syncOverlayAlphas(modalOpen = true)
                                    }
                                }
                                sheetProgress.value = p
                            }
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!dragging) return@setOnTouchListener false
                        dragging = false
                        if (!swiped) {
                            // Plain tap on the glow pill -> pass straight through to the game button underneath!
                            passTapThroughGlow(startX, startY)
                            return@setOnTouchListener true
                        }
                        swiped = false
                        val p = when (settings.value.handleEdge) {
                            1 -> ((ev.rawY - startY) / fullDist).coerceIn(0f, 1f)
                            2 -> ((ev.rawX - startX) / fullDist).coerceIn(0f, 1f)
                            3 -> ((startX - ev.rawX) / fullDist).coerceIn(0f, 1f)
                            else -> ((startY - ev.rawY) / fullDist).coerceIn(0f, 1f)
                        }
                        if (p >= 0.28f) setSheetOpen(true) else setSheetOpen(false)
                        true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        swiped = false
                        false
                    }
                    else -> false
                }
            }
        }
        bubble = host.also {
            wm.addView(it, bubbleParams)
            syncBubbleFocusMode()
            syncHandleLayout()
        }
    }

    private var capture: PointerCaptureView? = null
    private var lastCapturedButtons = 0
    private var lastCapturedAbsX = Float.NaN
    private var lastCapturedAbsY = Float.NaN

    /** Último evento de mouse recebido pela captura (para saber se o aparelho entrega o mouse). */
    private var lastCapturedEventAt = 0L

    private fun handleCapturedPointer(event: android.view.MotionEvent): Boolean {
        lastCapturedEventAt = android.os.SystemClock.uptimeMillis()
        if (!hostHasCapture.value) {
            hostHasCapture.value = true
            syncCursorVisibility()
        }
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> {
                // Drain ALL historical motion samples cleanly (even if the latest sample happens to be 0,0!)
                var totalDx = 0f
                var totalDy = 0f
                val relX = event.getAxisValue(android.view.MotionEvent.AXIS_RELATIVE_X)
                val relY = event.getAxisValue(android.view.MotionEvent.AXIS_RELATIVE_Y)
                var hasRel = relX != 0f || relY != 0f
                for (h in 0 until event.historySize) {
                    val hx = event.getHistoricalAxisValue(android.view.MotionEvent.AXIS_RELATIVE_X, h)
                    val hy = event.getHistoricalAxisValue(android.view.MotionEvent.AXIS_RELATIVE_Y, h)
                    if (hx != 0f || hy != 0f) hasRel = true
                    totalDx += hx
                    totalDy += hy
                }
                if (hasRel) {
                    totalDx += relX
                    totalDy += relY
                } else {
                    totalDx = 0f
                    totalDy = 0f
                    val x = event.x
                    val y = event.y
                    val isRelSource = (event.source and android.view.InputDevice.SOURCE_MOUSE_RELATIVE) == android.view.InputDevice.SOURCE_MOUSE_RELATIVE
                    if (isRelSource || (kotlin.math.abs(x) < 350f && kotlin.math.abs(y) < 350f && (x != 0f || y != 0f || event.historySize > 0))) {
                        for (h in 0 until event.historySize) {
                            totalDx += event.getHistoricalX(h)
                            totalDy += event.getHistoricalY(h)
                        }
                        totalDx += x
                        totalDy += y
                    } else {
                        val rx = event.rawX
                        val ry = event.rawY
                        if (!lastCapturedAbsX.isNaN() && !lastCapturedAbsY.isNaN()) {
                            val ddx = rx - lastCapturedAbsX
                            val ddy = ry - lastCapturedAbsY
                            // Guard against sudden absolute-coordinate reset / spike teleports!
                            if (kotlin.math.abs(ddx) < 420f && kotlin.math.abs(ddy) < 420f) {
                                totalDx = ddx
                                totalDy = ddy
                            }
                        }
                        lastCapturedAbsX = rx
                        lastCapturedAbsY = ry
                    }
                }
                if (totalDx != 0f || totalDy != 0f) router.onCapturedMove(totalDx, totalDy)
                syncCapturedButtons(event.buttonState)
            }
            android.view.MotionEvent.ACTION_BUTTON_PRESS -> {
                val btn = capturedButton(event.actionButton)
                val mask = event.actionButton
                if (btn != null && (lastCapturedButtons and mask) == 0) {
                    lastCapturedButtons = lastCapturedButtons or mask
                    router.onCapturedButton(btn, true)
                }
                syncCapturedButtons(event.buttonState)
            }
            android.view.MotionEvent.ACTION_BUTTON_RELEASE -> {
                val btn = capturedButton(event.actionButton)
                val mask = event.actionButton
                if (btn != null && (lastCapturedButtons and mask) != 0) {
                    lastCapturedButtons = lastCapturedButtons and mask.inv()
                    router.onCapturedButton(btn, false)
                }
                syncCapturedButtons(event.buttonState)
            }
            android.view.MotionEvent.ACTION_DOWN -> {
                if (event.buttonState != 0) syncCapturedButtons(event.buttonState)
                else router.onCapturedButton(gg.klyro.mapper.mapping.MouseButton.Left, true)
            }
            android.view.MotionEvent.ACTION_SCROLL -> {
                val vScroll = event.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL)
                if (vScroll != 0f) router.onAndroidWheelDelta(vScroll)
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (lastCapturedButtons != 0) syncCapturedButtons(0)
                else router.onCapturedButton(gg.klyro.mapper.mapping.MouseButton.Left, false)
            }
        }
        return true
    }

    private fun syncCapturedButtons(state: Int) {
        val changed = state xor lastCapturedButtons
        if (changed == 0) return
        lastCapturedButtons = state
        val checks = listOf(
            android.view.MotionEvent.BUTTON_PRIMARY to gg.klyro.mapper.mapping.MouseButton.Left,
            android.view.MotionEvent.BUTTON_SECONDARY to gg.klyro.mapper.mapping.MouseButton.Right,
            android.view.MotionEvent.BUTTON_TERTIARY to gg.klyro.mapper.mapping.MouseButton.Middle,
            android.view.MotionEvent.BUTTON_BACK to gg.klyro.mapper.mapping.MouseButton.Side1,
            android.view.MotionEvent.BUTTON_FORWARD to gg.klyro.mapper.mapping.MouseButton.Side2,
        )
        for ((mask, btn) in checks) {
            if (changed and mask != 0) {
                router.onCapturedButton(btn, state and mask != 0)
            }
        }
    }

    private fun capturedButton(b: Int) = when (b) {
        android.view.MotionEvent.BUTTON_PRIMARY -> gg.klyro.mapper.mapping.MouseButton.Left
        android.view.MotionEvent.BUTTON_SECONDARY -> gg.klyro.mapper.mapping.MouseButton.Right
        android.view.MotionEvent.BUTTON_TERTIARY -> gg.klyro.mapper.mapping.MouseButton.Middle
        android.view.MotionEvent.BUTTON_BACK -> gg.klyro.mapper.mapping.MouseButton.Side1
        android.view.MotionEvent.BUTTON_FORWARD -> gg.klyro.mapper.mapping.MouseButton.Side2
        else -> null
    }

    /**
     * Mouse travado (estilo BlueStacks / Panda Mouse Pro / KeySync):
     * Tira o FLAG_NOT_FOCUSABLE do botão flutuante para ele receber o foco da janela e chama `requestPointerCapture()`,
     * que faz o cursor do mouse do Android sumir e entrega todo o movimento (dx, dy) para girar a câmera 360°.
     */
    /** O aparelho não entrega o mouse para apps (ex.: LDPlayer): travar não pega mais o foco do jogo. */
    private var captureUnsupported = false

    /**
     * ANDROID 15+ CRITICAL FIX:
     * When `/proc/bus/input/devices` / `/dev/input` is blocked by SELinux (so RX=0), keeping the tiny
     * 44×44 dp `bubble` focusable (with FLAG_NOT_TOUCH_MODAL) lets ALL keyboard presses (`WASD`, `Space`,
     * `Q`, `3–9`, ALL 11 macros, `Ctrl`, `F8`, `F10`) route directly to `Sabiq A1 Keymapper` even when
     * Aim Mode / PointerCapture is OFF — while ALL screen touches & mouse clicks still pass straight
     * through to Blockman GO!
     *
     * When controls are paused (F10 chat mode), sheet is open, editor is open, or user left the game,
     * we restore FLAG_NOT_FOCUSABLE so normal typing works cleanly.
     */
    private fun syncBubbleFocusMode() {
        val b = bubble ?: return
        val shouldCaptureKeys = controlsOn.value && inGame.value && !sheetOpen && editor == null
        val oldFlags = bubbleParams.flags
        val newFlags = if (shouldCaptureKeys) {
            (oldFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            oldFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (!shouldCaptureKeys) {
            runCatching { if (b.hasPointerCapture()) b.releasePointerCapture() }
            cursorView?.setShown(false)
        }
        // CRITICAL FIX: Skip redundant updateViewLayout() so Android doesn't drop held keyboard keys!
        if (newFlags != oldFlags) {
            bubbleParams.flags = newFlags
            runCatching { wm.updateViewLayout(b, bubbleParams) }
        }
        if (shouldCaptureKeys) {
            val wantCapture = (locked.value || settings.value.smoothCursor) && !captureUnsupported
            b.post {
                if (controlsOn.value && inGame.value && !sheetOpen && editor == null && b.isAttachedToWindow) {
                    if (!b.hasFocus()) runCatching { b.requestFocus() }
                    if (wantCapture && b.hasWindowFocus() && !b.hasPointerCapture()) {
                        runCatching { b.requestPointerCapture() }
                    } else if (!wantCapture && b.hasPointerCapture()) {
                        runCatching { b.releasePointerCapture() }
                    }
                }
            }
        }
    }

    private fun setPointerCapture(on: Boolean) {
        val b = bubble ?: return
        lastCapturedAbsX = Float.NaN
        lastCapturedAbsY = Float.NaN
        lastCapturedButtons = 0
        if (on && captureUnsupported) {
            cursorView?.setShown(false)
            setSheetOpen(false)
            syncBubbleFocusMode()
        } else if (on) {
            cursorView?.setShown(false)
            setSheetOpen(false)
            val oldFlags = bubbleParams.flags
            val newFlags = (oldFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            if (newFlags != oldFlags) {
                bubbleParams.flags = newFlags
                runCatching { wm.updateViewLayout(b, bubbleParams) }
            }
            fun retry(left: Int) {
                if ((!locked.value && !settings.value.smoothCursor) || b.hasPointerCapture()) return
                b.requestFocus()
                if (b.hasWindowFocus()) runCatching { b.requestPointerCapture() }
                if (left > 0) b.postDelayed({ retry(left - 1) }, 120)
            }
            b.post { retry(12) }
            // CRITICAL FIX: Only treat capture as unsupported if Android ACTUALLY refused PointerCapture!
            // Previously, merely sitting still with the mouse for 1.2s permanently set captureUnsupported=true
            // and killed Smooth K+M cursor for the whole session (bringing back the key-drop bug!).
            val lockedAt = android.os.SystemClock.uptimeMillis()
            b.postDelayed({
                if (locked.value && !b.hasPointerCapture() && lastCapturedEventAt < lockedAt) {
                    captureUnsupported = true
                    syncBubbleFocusMode()
                    android.widget.Toast.makeText(this, R.string.lock_no_mouse, android.widget.Toast.LENGTH_LONG).show()
                }
            }, 1500)
        } else {
            syncBubbleFocusMode()
            if (settings.value.smoothCursor && !captureUnsupported) {
                router.resetCursorCenter()
            } else {
                runCatching { if (b.hasPointerCapture()) b.releasePointerCapture() }
                engine.unlockPoint()?.let { (x, y) -> injector.cursor(x, y) }
            }
        }
    }

    private fun updateSettings(s: ControlsSettings) {
        val handleChanged = s.bottomBarEnabled != settings.value.bottomBarEnabled || s.handleEdge != settings.value.handleEdge
        settings.value = s
        engine.settings = s
        mappings.saveSettings(s)
        cursorView?.applyAppearance(s.cursorStyle, s.cursorSize, s.cursorTint)
        streamerHudView?.setPosition(s.streamerHudX, s.streamerHudY)
        streamerHudView?.setHudEnabled(s.streamerHudEnabled && inGame.value && controlsOn.value && editor == null)
        if (handleChanged) syncHandleLayout()
    }

    /**
     * Keeps COMBINED window opacity of all visible `TYPE_APPLICATION_OVERLAY` windows strictly < 0.80f
     * (`1 - (1 - a1)*(1 - a2) < 0.80`) so Android 12-15 / ColorOS NEVER shows the obstructing-overlay popup,
     * while keeping View alpha at 1.0f so keybinds stay crisp and readable!
     */
    private fun syncOverlayAlphas(modalOpen: Boolean) {
        val root = overlayRoot ?: return
        val target = if (modalOpen) ALPHA_ROOT_WITH_MODAL else ALPHA_PLAY
        if (root.alpha != 1f) root.alpha = 1f
        if (overlayRootParams.alpha != target) {
            overlayRootParams.alpha = target
            if (root.isAttachedToWindow) runCatching { wm.updateViewLayout(root, overlayRootParams) }
        }
    }

    /** Temporary full-screen touch layer to drag the Live K+M Visualizer HUD anywhere on screen & save! */
    private fun openStreamerMoveMode() {
        if (streamerDragOverlay != null) return
        setSheetOpen(false)
        // Release PointerCapture & hide bubble while repositioning so BOTH finger AND mouse click "Done" cleanly!
        bubble?.let { b ->
            runCatching { if (b.hasPointerCapture()) b.releasePointerCapture() }
            b.visibility = View.GONE
        }
        cursorView?.setShown(false)
        val hud = streamerHudView ?: return
        hud.setMoveHighlight(true)
        val d = resources.displayMetrics.density
        var dragOffX = 0f
        var dragOffY = 0f
        var draggingHud = false
        var curFx = settings.value.streamerHudX
        var curFy = settings.value.streamerHudY

        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.argb(40, 0, 0, 0))
            val dragArea = View(this@OverlayService).apply {
                setOnTouchListener { v, ev ->
                    val maxOx = (v.width - hud.panelW).coerceAtLeast(1f)
                    val maxOy = (v.height - hud.panelH).coerceAtLeast(1f)
                    when (ev.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            val ox = curFx * maxOx
                            val oy = curFy * maxOy
                            dragOffX = ev.rawX - ox
                            dragOffY = ev.rawY - oy
                            if (ev.rawX !in ox..(ox + hud.panelW) || ev.rawY !in oy..(oy + hud.panelH)) {
                                dragOffX = hud.panelW / 2f
                                dragOffY = hud.panelH / 2f
                                curFx = ((ev.rawX - dragOffX) / maxOx).coerceIn(0f, 1f)
                                curFy = ((ev.rawY - dragOffY) / maxOy).coerceIn(0f, 1f)
                                hud.setPosition(curFx, curFy)
                            }
                            draggingHud = true
                            true
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            if (!draggingHud) return@setOnTouchListener false
                            curFx = ((ev.rawX - dragOffX) / maxOx).coerceIn(0f, 1f)
                            curFy = ((ev.rawY - dragOffY) / maxOy).coerceIn(0f, 1f)
                            hud.setPosition(curFx, curFy)
                            true
                        }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                            draggingHud = false
                            true
                        }
                        else -> false
                    }
                }
            }
            addView(
                dragArea,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            // Dock Done button at TOP-CENTER so it is 100% clear of nav bar, swipe handle, & hotbar!
            val doneBtn = android.widget.TextView(this@OverlayService).apply {
                text = "✓ Done Moving Keys"
                setTextColor(android.graphics.Color.parseColor("#0B101D"))
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                isClickable = true
                isFocusable = true
                setPadding((22 * d).roundToInt(), (10 * d).roundToInt(), (22 * d).roundToInt(), (10 * d).roundToInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.parseColor("#FFD60A"))
                    cornerRadius = 22f * d
                }
                // Post window teardown cleanly outside the child TextView's click dispatch!
                setOnClickListener { post { closeStreamerMoveMode(curFx, curFy) } }
            }
            addView(
                doneBtn,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ).apply { topMargin = (20 * d).roundToInt() },
            )
            doneBtn.bringToFront()
        }
        streamerDragOverlay = root
        isMovingKeys.value = true
        syncOverlayAlphas(modalOpen = true)
        wm.addView(
            root,
            overlayParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            ).apply { alpha = ALPHA_SHEET },
        )
    }

    private fun closeStreamerMoveMode(fx: Float, fy: Float) {
        // Suppress foreground checks briefly while the move overlay window tears down so OEM transitions
        // can NEVER falsely flip inGame = false!
        suppressFgCheckUntil = android.os.SystemClock.uptimeMillis() + 600L
        streamerDragOverlay?.let { runCatching { wm.removeView(it) } }
        streamerDragOverlay = null
        isMovingKeys.value = false
        sheetOpen = false
        sheetOpenState.value = false
        editorOpenState.value = false
        streamerHudView?.setMoveHighlight(false)
        inGame.value = true
        router.controlsOn = controlsOn.value
        overlayRoot?.visibility = View.VISIBLE
        overlayRoot?.alpha = 1f
        controls?.visibility = View.VISIBLE
        bubble?.visibility = View.VISIBLE
        syncOverlayAlphas(modalOpen = false)
        updateSettings(settings.value.copy(streamerHudX = fx.coerceIn(0f, 1f), streamerHudY = fy.coerceIn(0f, 1f)))
        syncBubbleFocusMode()
        syncHandleLayout()
        overlayRoot?.postDelayed({
            if (editor == null && !sheetOpenState.value && streamerDragOverlay == null) {
                inGame.value = true
                isMovingKeys.value = false
                editorOpenState.value = false
                overlayRoot?.visibility = View.VISIBLE
                controls?.visibility = View.VISIBLE
                bubble?.visibility = View.VISIBLE
                syncHandleLayout()
            }
        }, 250L)
        kickStartupCaptureBurst()
    }

    /** Real bottom navigation-bar height so the bottom swipe bar sits ABOVE Home / Back / Recents! */
    private fun navBarBottomInsetPx(): Int = runCatching {
        // Always compute bottom nav inset safely for current orientation (never use stale portrait height in landscape!)
        val navBottom = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wm.currentWindowMetrics.windowInsets
                    .getInsets(android.view.WindowInsets.Type.navigationBars())
                    .bottom
            } else 0
        }.getOrDefault(0)
        // Guard against any impossible oversized inset (> 56dp)
        val maxReasonable = (56f * resources.displayMetrics.density).roundToInt()
        return navBottom.coerceIn(0, maxReasonable)
    }.getOrDefault(0)

    /** Keeps the swipe handle + native golden glow positioned safely clear of Home/nav buttons (or hidden 1×1 px!). */
    private fun syncHandleLayout() {
        val enabled = settings.value.bottomBarEnabled
        val edge = settings.value.handleEdge.coerceIn(0, 3)
        val density = resources.displayMetrics.density
        val navBottom = navBarBottomInsetPx()
        // Add small extra clearance above 3-button Home bar / gesture pill
        val bottomInset = if (navBottom > 0) navBottom + (4f * density).roundToInt() else 0

        router.handleEnabled = enabled
        router.handleEdge = edge
        router.handleBottomInsetPx = bottomInset.toFloat()
        handleBottomInsetState.value = bottomInset

        // Keep the glowing swipe handle ALWAYS visible inside PlayControls reactive state (ZERO sibling view bugs!)
        if (inGame.value && editor == null) {
            overlayRoot?.visibility = View.VISIBLE
            controls?.visibility = View.VISIBLE
        }
        if (!sheetOpenState.value) overlayRoot?.alpha = 1f
        streamerHudView?.setHudEnabled(settings.value.streamerHudEnabled && controlsOn.value && inGame.value && editor == null)
        injector.setActivePlay(controlsOn.value && inGame.value && !sheetOpenState.value && editor == null)

        val b = bubble ?: return
        if (inGame.value && editor == null && !sheetOpenState.value && streamerDragOverlay == null && b.visibility != View.VISIBLE) {
            b.visibility = View.VISIBLE
        }
        if (!enabled) {
            // Keep focus host attached as an invisible 1x1 px corner pixel so keyboard + mouse NEVER stop working!
            bubbleParams.width = 1
            bubbleParams.height = 1
            bubbleParams.gravity = Gravity.TOP or Gravity.START
            bubbleParams.x = 0
            bubbleParams.y = 0
        } else {
            val span = (HANDLE_W_DP * density).roundToInt()
            val thick = (HANDLE_H_DP * density).roundToInt()
            when (edge) {
                1 -> { // Top
                    bubbleParams.width = span
                    bubbleParams.height = thick
                    bubbleParams.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    bubbleParams.x = 0
                    bubbleParams.y = 0
                }
                2 -> { // Left
                    bubbleParams.width = thick
                    bubbleParams.height = span
                    bubbleParams.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    bubbleParams.x = 0
                    bubbleParams.y = 0
                }
                3 -> { // Right
                    bubbleParams.width = thick
                    bubbleParams.height = span
                    bubbleParams.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    bubbleParams.x = 0
                    bubbleParams.y = 0
                }
                else -> { // Bottom (clears Home / Back / Recents!)
                    bubbleParams.width = span
                    bubbleParams.height = thick
                    bubbleParams.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    bubbleParams.x = 0
                    bubbleParams.y = bottomInset
                }
            }
        }
        if (b.isAttachedToWindow) runCatching { wm.updateViewLayout(b, bubbleParams) }
    }

    @Volatile private var editorTyping = false

    /**
     * Abre o editor por cima do jogo. Recebe teclas tanto pelo servidor (/dev/input) quanto pelo
     * KeyEvent do Android (importante em emuladores como o BlueStacks, que repassam Ctrl/F1/Esc via janela).
     */
    private fun openEditor() {
        if (editor != null) return
        setSheetOpen(false)
        router.editing = true
        editorOpenState.value = true
        editorTyping = false
        engine.releaseAll()
        // MATCH_PARENT + fitInsetsTypes=0 + fitInsetsSides=0 + LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // ALWAYS matches the real active game rotation (unlike Service display metrics!) AND covers behind nav bar & cutout!
        val params = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0)
        editorParams = params
        editor = composeView {
            OverlayEditor(
                gamePackage = gamePackage,
                keys = router.editorKeys,
                onAndroidKey = { ev -> !editorTyping && router.onAndroidKey(ev) },
                onTyping = { typing ->
                    editorTyping = typing
                    setEditorFocusable(true)
                },
                onScreenSize = { w, h -> onRealOverlaySize(w, h) },
                onTestMacro = { steps ->
                    val copy = steps.toList()
                    closeEditor()
                    bubble?.postDelayed({ engine.runMacroPreview(copy) }, 220L)
                },
                onClose = { closeEditor() },
            )
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            @Suppress("DEPRECATION")
            systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            setOnKeyListener { _, _, event -> !editorTyping && router.onAndroidKey(event) }
        }.also {
            wm.addView(it, params)
            it.requestFocus()
        }
        overlayRoot?.visibility = View.GONE
        controls?.visibility = View.GONE
        bubble?.visibility = View.GONE
        streamerHudView?.setHudEnabled(false)
        cursorView?.setShown(false)
    }

    private fun setEditorFocusable(focusable: Boolean) {
        val view = editor ?: return
        val params = editorParams ?: return
        params.flags = if (focusable) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        wm.updateViewLayout(view, params)
    }

    private fun closeEditor() {
        editor?.let { runCatching { wm.removeView(it) } }
        editor = null
        editorParams = null
        editorOpenState.value = false
        router.editing = false
        reloadMapping()
        // Ensure controls re-arm immediately AND bubble recaptures keyboard when returning to the game!
        router.controlsOn = controlsOn.value && inGame.value
        overlayRoot?.visibility = View.VISIBLE
        controls?.visibility = View.VISIBLE
        bubble?.visibility = View.VISIBLE
        syncBubbleFocusMode()
        syncHandleLayout()
        syncCursorVisibility()
        kickStartupCaptureBurst()
    }

    /**
     * Posição do botão como fração da altura livre. Os jogos rodam deitados, então a altura é o menor lado
     * da tela (antes usava a altura da tela em pé e o botão caía no canto de baixo do jogo).
     * Padrão: perto do topo, um pouco abaixo.
     */
    private var bubbleFrac = 0.18f

    private fun landscapeHeight(): Int = resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }

    private fun bubbleY(h: Int): Int = (bubbleFrac * (landscapeHeight() - h).coerceAtLeast(0)).roundToInt()

    private fun moveBubble(dy: Float) {
        val view = bubble ?: return
        val free = (landscapeHeight() - view.height).coerceAtLeast(1)
        bubbleParams.y = (bubbleParams.y + dy.roundToInt()).coerceIn(0, free)
        bubbleFrac = bubbleParams.y.toFloat() / free
        wm.updateViewLayout(view, bubbleParams)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        syncHandleLayout()
    }

    private fun setSheetOpen(open: Boolean) {
        val view = sheet ?: return
        val changed = sheetOpen != open
        sheetOpen = open
        sheetOpenState.value = open
        sheetAnimating = true
        sheetProgress.value = if (open) 1f else 0f
        if (open) {
            // Hide invisible bubble while sheet is open so 2 interactive overlays never stack!
            // Keep overlayRoot View.alpha = 1f (crisp keybinds) while balancing WindowManager alpha < 0.80f combined.
            bubble?.visibility = View.GONE
            syncOverlayAlphas(modalOpen = true)
            view.visibility = View.VISIBLE
        } else {
            // Immediately restore bubble & glow handle on close (don't wait 260ms!) so overlay is never unreachable.
            syncOverlayAlphas(modalOpen = false)
            if (inGame.value && editor == null && streamerDragOverlay == null) {
                overlayRoot?.visibility = View.VISIBLE
                bubble?.visibility = View.VISIBLE
            }
            view.postDelayed({
                if (!sheetOpen && sheetProgress.value <= 0.01f) {
                    view.visibility = View.GONE
                    // Ensure handle is always visible & touchable after sheet hides!
                    if (inGame.value && editor == null && streamerDragOverlay == null) {
                        sheetOpenState.value = false
                        isMovingKeys.value = false
                        overlayRoot?.visibility = View.VISIBLE
                        controls?.visibility = View.VISIBLE
                        bubble?.visibility = View.VISIBLE
                    }
                }
            }, 260)
        }
        if (changed) {
            syncBubbleFocusMode()
            syncHandleLayout()
        }
    }

    /**
     * Passes a plain click/tap through the thin glow swipe handle directly onto the game button underneath.
     * Temporarily marks `bubble` non-touchable ONLY when the coordinate actually hits `bubble`'s thin rect,
     * so game buttons underneath receive the tap cleanly without ever interfering with keyboard focus.
     */
    private fun passTapThroughGlow(x: Float, y: Float) {
        val b = bubble
        val d = resources.displayMetrics.density
        val w = engine.screenWidth.coerceAtLeast(1f)
        val h = engine.screenHeight.coerceAtLeast(1f)
        val edge = settings.value.handleEdge.coerceIn(0, 3)
        val halfSpan = (HANDLE_W_DP / 2f + 4f) * d
        val thick = (HANDLE_H_DP + 4f) * d
        val hitsBubble = b != null && b.isAttachedToWindow && settings.value.bottomBarEnabled && when (edge) {
            1 -> y <= thick && kotlin.math.abs(x - w / 2f) <= halfSpan
            2 -> x <= thick && kotlin.math.abs(y - h / 2f) <= halfSpan
            3 -> x >= w - thick && kotlin.math.abs(y - h / 2f) <= halfSpan
            else -> {
                val bottomY = (h - handleBottomInsetState.value).coerceAtLeast(thick)
                y in (bottomY - thick)..(bottomY + 8f * d) && kotlin.math.abs(x - w / 2f) <= halfSpan
            }
        }
        if (!hitsBubble || b == null) {
            engine.tapPassThrough(x, y)
            return
        }
        bubbleParams.flags = bubbleParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(b, bubbleParams) }
        b.post {
            engine.tapPassThrough(x, y)
            b.postDelayed({
                if (b.isAttachedToWindow) {
                    bubbleParams.flags = bubbleParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    runCatching { wm.updateViewLayout(b, bubbleParams) }
                }
            }, 95L)
        }
    }

    private fun bestDisplayMode(): android.view.Display.Mode? = runCatching {
        val d = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") wm.defaultDisplay
        val cur = d?.mode ?: return@runCatching null
        d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate }
            ?: d.supportedModes.maxByOrNull { it.refreshRate }
    }.getOrNull()

    private fun maxDisplayRefreshRate(): Float = bestDisplayMode()?.refreshRate ?: 60f

    private fun overlayParams(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or BASE_FLAGS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
        // Do NOT force preferredDisplayModeId — let the overlay stay seamlessly locked to the game's
        // current refresh rate so ColorOS LTPO/VRR never stalls/bumps switching 60↔120 Hz on mouse move!
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fitInsetsTypes = 0
            fitInsetsSides = 0
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(batteryReceiver) }
        router.controlsOn = false
        router.setLocked(false)
        engine.releaseAll()
        injector.removeInputListener(inputListener)
        setPointerCapture(false)
        listOfNotNull<View>(streamerDragOverlay, editor, bubble, sheet, overlayRoot).forEach { v -> runCatching { wm.removeView(v) } }
        streamerDragOverlay = null
        editor = null
        bubble = null
        sheet = null
        overlayRoot = null
        streamerHudView = null
        cursorView = null
        controls = null
        super.onDestroy()
        isRunning = false
    }

    companion object {
        private const val LEGACY_CHANNEL = "overlay"
        private const val CHANNEL = "overlay_silent_v2"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "com.sabiqa1.keymapper.overlay.STOP"
        private const val ACTION_MENU = "com.sabiqa1.keymapper.overlay.MENU"
        private const val ACTION_RELOAD_SETTINGS = "com.sabiqa1.keymapper.overlay.RELOAD_SETTINGS"
        @Volatile var isRunning: Boolean = false
        private const val EXTRA_GAME = "game"
        private const val BUBBLE_W_DP = 44
        private const val BUBBLE_H_DP = 44 // Legacy constant
        private const val HANDLE_W_DP = 116
        private const val HANDLE_H_DP = 10 // Thin edge strip strictly BELOW hotbar slots (3..9) so it never swallows hotbar taps!
        private const val SHEET_DP = 320
        // Keep EVERY button, K+M visualizer, and the overlay sheet itself crisp & consistent (ZERO opacity drop!)
        private const val ALPHA_PLAY = 0.79f
        private const val ALPHA_HOST = 0.01f
        private const val ALPHA_ROOT_WITH_MODAL = 0.79f
        private const val ALPHA_SHEET = 0.79f
        private const val BASE_FLAGS = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        fun intent(context: Context, gamePackage: String?) =
            Intent(context, OverlayService::class.java).putExtra(EXTRA_GAME, gamePackage)

        /** Pushes updated app settings (bar toggle, edge, cursor, shortcuts) live into the running overlay. */
        fun reloadSettings(context: Context) {
            if (!isRunning) return
            runCatching {
                context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_RELOAD_SETTINGS))
            }
        }
    }
}
