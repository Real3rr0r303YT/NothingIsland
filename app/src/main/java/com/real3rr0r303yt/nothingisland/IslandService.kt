package com.real3rr0r303yt.nothingisland

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * The system keeps this listener bound while notification access is granted,
 * so it doubles as the host of the overlay: no extra foreground service needed.
 */
class IslandService : NotificationListenerService(), IslandView.Listener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager
    private var view: IslandView? = null
    private var lp: WindowManager.LayoutParams? = null
    // With the accessibility layer, touches go to an invisible pill-sized window and the drawn window
    // stays screen-wide, so a resize can't show the old frame at a new spot (the island jumped sideways).
    // A normal overlay can't do that (Android dims see-through overlays to 80 %), so it keeps one window.
    private var touch: View? = null
    private var tp: WindowManager.LayoutParams? = null
    private var morph: ValueAnimator? = null
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { a -> view?.let { it.pulse = a.animatedValue as Float; it.invalidate() } }
    }

    private val active = mutableSetOf<Mode>()
    /** Fake track while the preview runs, so every state can be seen without a player. */
    private var demoMedia: Media? = null
    private var ringing: Live? = null
    /** Running calls, timers and stopwatches; the newest one is shown. */
    private val running = LinkedHashMap<String, Live>()
    private val expiry = mutableMapOf<Mode, Runnable>()
    private var expanded = false
    private var alertIntent: PendingIntent? = null
    private var lastVolume = -1
    private var recordKey: String? = null
    /** Lasting state the user tapped in the bubble; it keeps the big pill while it lasts. */
    private var favor: Mode? = null
    private var split: ValueAnimator? = null
    private var splitTarget = 0f
    private var recordByCallback = false

    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null

    /** Advances the REC timer even when the system has animations turned off. */
    private val recordTick = object : Runnable {
        override fun run() {
            view?.invalidate()
            if (Mode.RECORD in active || Mode.LIVE in active || Mode.MIC in active) main.postDelayed(this, 1000)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshMedia()
            if (Mode.MEDIA in active) main.postDelayed(this, 1000)
        }
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshMedia()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshMedia()
        override fun onSessionDestroyed() = pickController(emptyList())
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        pickController(list ?: emptyList())
    }

    /** Catches audio without a media session (TikTok, Instagram, browsers). */
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = refreshMedia()
    }

    /** Any app recording from the microphone (voice memos, camera video), seen anonymously. */
    private val micCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) = checkMic(configs.orEmpty())
    }

    private val recordingCallback = Consumer<Int> { state ->
        recordByCallback = state == WindowManager.SCREEN_RECORDING_STATE_VISIBLE
        setRecording(recordByCallback)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                VOLUME_CHANGED -> onVolumeChanged()
                // Do Not Disturb also flips the ringer; then the island shows Do Not Disturb, not "Silent".
                AudioManager.RINGER_MODE_CHANGED_ACTION -> if (!isInitialStickyBroadcast && prefs.getBoolean(KEY_RINGER, true) && Mode.FOCUS !in active) {
                    view?.ringer = audio.ringerMode
                    flash(Mode.RINGER, 2000)
                }
                Intent.ACTION_USER_PRESENT -> if (prefs.getBoolean(KEY_UNLOCK, true)) {
                    unlocked()
                }
                Intent.ACTION_POWER_CONNECTED -> if (prefs.getBoolean(KEY_CHARGE, true)) {
                    view?.battery = getSystemService(BatteryManager::class.java)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    flash(Mode.CHARGE, 3000)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> onHeadset(i)
                Intent.ACTION_BATTERY_LOW -> if (prefs.getBoolean(KEY_LOW_BATTERY, true)) {
                    batteryLevel(registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))?.let { view?.battery = it }
                    flash(Mode.BATTERY, 3500)
                }
                // The warning can arrive before the new level; the next level update corrects the number.
                Intent.ACTION_BATTERY_CHANGED -> if (Mode.BATTERY in active) {
                    batteryLevel(i)?.let { view?.battery = it; view?.invalidate() }
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> if (prefs.getBoolean(KEY_FOCUS, true)) {
                    view?.focus = Island.focusOn(getSystemService(NotificationManager::class.java).currentInterruptionFilter)
                    active -= Mode.RINGER
                    flash(Mode.FOCUS, 2000)
                }
                BATTERY_LEVEL_CHANGED -> {
                    val level = i.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    val hs = view?.headset
                    if (level >= 0 && hs != null && Mode.BLUETOOTH in active) {
                        view?.headset = hs.copy(battery = level)
                        view?.invalidate()
                    }
                }
            }
        }
    }

    override fun onListenerConnected() {
        wm = getSystemService(WindowManager::class.java)
        audio = getSystemService(AudioManager::class.java)
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(this)
        lastVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

        val filter = IntentFilter().apply {
            addAction(VOLUME_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(BATTERY_LEVEL_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        audio.registerAudioPlaybackCallback(playbackCallback, main)
        audio.registerAudioRecordingCallback(micCallback, main)
        IslandAccess.onGame = { main.post { render() } }
        runCatching { cameras.registerTorchCallback(torchCallback, main) }

        val cn = ComponentName(this, IslandService::class.java)
        sessions = getSystemService(MediaSessionManager::class.java).also {
            it.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
            pickController(it.getActiveSessions(cn))
        }
        attach()
        // A recorder may already be running when we start.
        runCatching { activeNotifications?.forEach { if (!checkRecording(it, posted = true)) checkLive(it) } }
    }

    override fun onListenerDisconnected() {
        runCatching { unregisterReceiver(receiver) }
        IslandAccess.onGame = null
        runCatching { cameras.unregisterTorchCallback(torchCallback) }
        if (::audio.isInitialized) {
            audio.unregisterAudioPlaybackCallback(playbackCallback)
            audio.unregisterAudioRecordingCallback(micCallback)
        }
        sessions?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(mediaCallback)
        controller = null
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(this)
        main.removeCallbacksAndMessages(null)
        if (Glyphs.target != null) glyphs.release()
        detach()
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    /** Turning the phone hides the island or brings it back. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    // ---------- overlay ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun attach() {
        // Above the status bar when the accessibility layer is on, else a normal overlay below it.
        val host = IslandAccess.instance
        if (view != null || !prefs.getBoolean(KEY_ENABLED, true)) return
        if (host == null && !Settings.canDrawOverlays(this)) return
        wm = (host ?: this).getSystemService(WindowManager::class.java)
        val v = IslandView(host ?: this).also { it.listener = this; it.cameraWidth = dp(prefs.getInt(KEY_WIDTH, 110)) }
        val (w, h) = targetSize(Mode.IDLE)
        v.pillW = w.toFloat()
        v.pillH = h.toFloat()
        fun layout(width: Int, extra: Int) = WindowManager.LayoutParams(
            width, h + dp(8),
            if (host != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or extra,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(prefs.getInt(KEY_Y, 10))
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // As wide as the pill: beside it the status bar keeps its touches.
        val params = if (host != null) layout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        // The touchable window also hears a tap anywhere else: that switches a lit flashlight off.
        else layout(w, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        try {
            wm.addView(v, params)
            view = v
            lp = params
            if (host != null) {
                val tparams = layout(w, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
                val t = View(host).apply { setOnTouchListener { _, ev -> forwardTouch(ev) } }
                wm.addView(t, tparams)
                touch = t
                tp = tparams
            }
            // Android 15+: the system tells us when the screen (and so our pill) is being recorded.
            if (Build.VERSION.SDK_INT >= 35) {
                val state = wm.addScreenRecordingCallback(mainExecutor, recordingCallback)
                recordingCallback.accept(state)
            }
            render()
        } catch (e: RuntimeException) {
            // Overlay permission was revoked in between; MainActivity pokes us again later.
        }
    }

    private fun detach() {
        morph?.cancel()
        pulse.cancel()
        if (Build.VERSION.SDK_INT >= 35 && view != null) runCatching { wm.removeScreenRecordingCallback(recordingCallback) }
        view?.let { runCatching { wm.removeView(it) } }
        touch?.let { runCatching { wm.removeView(it) } }
        view = null
        lp = null
        touch = null
        tp = null
        if (::prefs.isInitialized) applyPopups()
    }

    private fun targetSize(mode: Mode): Pair<Int, Int> {
        val w0 = dp(prefs.getInt(KEY_WIDTH, 110))
        val h0 = dp(prefs.getInt(KEY_HEIGHT, 34))
        val full = (resources.displayMetrics.widthPixels - dp(20)).coerceAtMost(dp(420))
        return when (mode) {
            Mode.ALERT -> full to dp(74)
            Mode.BLUETOOTH -> full to dp(72)
            Mode.CALL -> full to dp(128)
            Mode.CONTROL -> full to dp(220)
            Mode.TORCH -> (w0 + dp(84)).coerceAtMost(full) to h0
            // Face ID: the island turns into a square while it checks, like on the iPhone.
            Mode.UNLOCK -> if (view?.faceUnlock == true) dp(112) to dp(112) else (w0 + dp(84)).coerceAtMost(full) to h0
            Mode.LIVE -> if (expanded) full to dp(128) else (w0 + dp(96)).coerceAtMost(full) to h0
            // Compact states keep the camera in the middle and add one "ear" on each side.
            Mode.VOLUME, Mode.CHARGE, Mode.RECORD -> (w0 + dp(84)).coerceAtMost(full) to h0
            Mode.RINGER -> (w0 + dp(130)).coerceAtMost(full) to h0
            Mode.FOCUS, Mode.BATTERY -> (w0 + dp(110)).coerceAtMost(full) to h0
            Mode.MIC -> (w0 + dp(140)).coerceAtMost(full) to h0
            Mode.MEDIA -> if (expanded) full to dp(196) else (w0 + dp(76)).coerceAtMost(full) to h0
            Mode.IDLE -> w0 to h0
        }
    }

    /** Recomputes the mode and morphs the pill to its new size with a springy overshoot. */
    private fun render() {
        val v = view ?: return
        val params = lp ?: return
        val mode = Island.pick(active, favor)
        if (mode != Mode.MEDIA && mode != Mode.LIVE) expanded = false
        val changed = mode != v.mode || expanded != v.expanded
        v.mode = mode
        v.expanded = expanded
        val animated = mode == Mode.MEDIA || mode == Mode.BLUETOOTH || mode == Mode.RECORD || mode == Mode.CALL || mode == Mode.UNLOCK ||
            mode == Mode.MIC || mode == Mode.RINGER
        v.live = if (mode == Mode.CALL) ringing else running.values.lastOrNull()
        if (animated) { if (!pulse.isStarted) pulse.start() } else pulse.cancel()

        // Rotation, not "landscape": a tablet whose normal position is landscape keeps its island.
        val rotation = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        val sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val hidden = Island.stepsAside(prefs.getBoolean(KEY_GAMING, true), mode, IslandAccess.gaming, sideways)
        v.visibility = if (hidden) View.GONE else View.VISIBLE
        val (tw, th) = targetSize(mode)
        splitTo(if (hidden || expanded) null else Island.second(active, mode))
        popupsHidden = hidden
        applyPopups()
        // The idle pill takes touches too (hold for the control card, pull for quick settings).
        val tv: View = touch ?: v
        val tl = tp ?: params
        val flags = if (hidden) tl.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else tl.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        val sw = v.pillW.toInt()
        val sh = v.pillH.toInt()
        // Hidden: shrink the screen-wide window too, so no strip of the game or video loses its touches.
        if (touch != null) {
            val vw = if (hidden) 1 else WindowManager.LayoutParams.MATCH_PARENT
            if (params.width != vw) { params.width = vw; runCatching { wm.updateViewLayout(v, params) } }
        }
        if (flags != tl.flags) { tl.flags = flags; runCatching { wm.updateViewLayout(tv, tl) } }
        if (sw == tw && sh == th) {
            fitWidth()
            v.contentAlpha = 1f; v.invalidate(); return
        }
        morph?.cancel()
        if (changed) v.contentAlpha = 0f
        // Only the height grows while morphing; the top stays put. A single overlay window grows to full width too.
        var relayout = false
        if (touch == null && params.width != WindowManager.LayoutParams.MATCH_PARENT) { params.width = WindowManager.LayoutParams.MATCH_PARENT; relayout = true }
        if (th + dp(8) > params.height) { params.height = th + dp(8); relayout = true }
        if (relayout) runCatching { wm.updateViewLayout(v, params) }
        morph = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                view?.let {
                    it.pillW = Island.lerp(sw, tw, f).coerceIn(1, resources.displayMetrics.widthPixels).toFloat()
                    it.pillH = Island.lerp(sh, th, f).coerceIn(1, params.height).toFloat()
                    it.contentAlpha = ((a.animatedFraction - 0.35f) / 0.65f).coerceIn(0f, 1f)
                    it.invalidate()
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (cancelled) return
                    val p = lp ?: return
                    val iv = view ?: return
                    iv.pillW = tw.toFloat()
                    iv.pillH = th.toFloat()
                    iv.contentAlpha = 1f
                    if (p.height != th + dp(8)) { p.height = th + dp(8); runCatching { wm.updateViewLayout(iv, p) } }
                    iv.invalidate()
                    fitWidth()
                }
            })
            start()
        }
    }

    /** The window is as wide as the pill, plus room on both sides (pill stays centred) while a bubble shows. */
    private fun fitWidth() {
        val t = touch ?: view ?: return
        val p = tp ?: lp ?: return
        if (morph?.isRunning == true) return
        val want = wantWidth()
        val tall = (view?.pillH?.toInt() ?: 0) + dp(8)
        if (p.width == want && p.height == tall) return
        p.width = want
        p.height = tall
        runCatching { wm.updateViewLayout(t, p) }
    }

    private var popupsHidden = false

    /**
     * Turns Android's heads-up pop-ups off while the island shows notifications itself, and back on
     * otherwise. Only possible after `adb shell pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS`.
     */
    private fun applyPopups() {
        val want = Island.hidePopups(
            prefs.getBoolean(KEY_ENABLED, true), prefs.getBoolean(KEY_ALERTS, true),
            prefs.getBoolean(KEY_NO_POPUPS, false), view != null, popupsHidden,
        )
        val state = getSharedPreferences(STATE, MODE_PRIVATE)
        // remember that we switched them off, so we only ever switch back what we changed
        if (want == state.getBoolean(KEY_POPUPS_OFF, false)) return
        val ok = runCatching { Settings.Global.putInt(contentResolver, HEADS_UP, if (want) 0 else 1) }.isSuccess
        if (ok) state.edit().putBoolean(KEY_POPUPS_OFF, want).apply()
    }

    /** Hands a touch from the invisible touch window to the island, in the island's own coordinates. */
    private fun forwardTouch(ev: MotionEvent): Boolean {
        val iv = view ?: return false
        val at = IntArray(2).also { iv.getLocationOnScreen(it) }
        val e = MotionEvent.obtain(ev)
        e.setLocation(ev.rawX - at[0], ev.rawY - at[1])
        val handled = iv.dispatchTouchEvent(e)
        e.recycle()
        return handled
    }

    private fun wantWidth(): Int {
        val v = view ?: return 0
        return v.pillW.toInt() + if (v.second != null) 2 * (v.pillH.toInt() + dp(6)) else 0
    }

    /** Pulls the bubble out of the pill, or melts it back in. */
    private fun splitTo(sec: Mode?) {
        val v = view ?: return
        val target = if (sec != null) 1f else 0f
        if (sec != null) v.second = sec
        if (target == splitTarget) return
        splitTarget = target
        fitWidth()
        split?.cancel()
        split = ValueAnimator.ofFloat(v.split, target).apply {
            duration = 520
            interpolator = OvershootInterpolator(0.8f)
            addUpdateListener { a -> view?.let { it.split = a.animatedValue as Float; it.invalidate() } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (splitTarget == 0f) { view?.second = null; fitWidth() }
                }
            })
            start()
        }
    }

    override fun onOutside() {
        if (!torchOn && Mode.CONTROL !in active) return
        if (torchOn) setTorch(0f)
        main.removeCallbacks(closeControl)
        active -= Mode.CONTROL
        render()
    }

    override fun onSecond() {
        favor = view?.second ?: return
        expanded = false
        render()
    }

    private fun checkMic(configs: List<AudioRecordingConfiguration>) {
        val on = prefs.getBoolean(KEY_MIC, true) && ringing == null && running.values.none { it.isCall } &&
            configs.any { Island.isUserRecording(it.clientAudioSource, Build.VERSION.SDK_INT >= 29 && it.isClientSilenced) }
        setMic(on)
    }

    private fun setMic(on: Boolean, since: Long = System.currentTimeMillis()) {
        if (on && Mode.MIC !in active) {
            view?.micSince = since
            active += Mode.MIC
            main.removeCallbacks(recordTick)
            main.post(recordTick)
            render()
        } else if (!on && active.remove(Mode.MIC)) {
            render()
        }
    }

    private fun batteryLevel(i: Intent?): Int? {
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (level < 0) null else level * 100 / scale.coerceAtLeast(1)
    }

    private fun flash(mode: Mode, ms: Long) {
        active += mode
        expiry.remove(mode)?.let { main.removeCallbacks(it) }
        val r = Runnable { active -= mode; expiry.remove(mode); render() }
        expiry[mode] = r
        main.postDelayed(r, ms)
        render()
    }

    // ---------- sources ----------

    private fun onVolumeChanged() {
        if (!prefs.getBoolean(KEY_VOLUME, true)) return
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur == lastVolume) return // the broadcast also fires for other streams
        lastVolume = cur
        view?.volume = cur
        view?.volumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        flash(Mode.VOLUME, 2000)
    }

    private fun onHeadset(i: Intent) {
        if (!prefs.getBoolean(KEY_BLUETOOTH, true)) return
        @Suppress("DEPRECATION")
        val device = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
        try {
            // Only headphones and speakers (AirPods, Nothing Ear/Buds, ...), not watches or cars.
            if (device.bluetoothClass?.majorDeviceClass != BluetoothClass.Device.Major.AUDIO_VIDEO) return
            view?.headset = Headset(device.name ?: "Headphones")
        } catch (e: SecurityException) {
            return // BLUETOOTH_CONNECT not granted yet
        }
        flash(Mode.BLUETOOTH, 4000)
    }

    private fun setRecording(on: Boolean, since: Long = System.currentTimeMillis()) {
        if (!prefs.getBoolean(KEY_RECORD, true)) return
        if (on && Mode.RECORD !in active) {
            view?.recordSince = since
            active += Mode.RECORD
            main.removeCallbacks(recordTick)
            main.post(recordTick)
            render()
        } else if (!on && active.remove(Mode.RECORD)) {
            render()
        }
    }

    private fun checkRecording(sbn: StatusBarNotification, posted: Boolean): Boolean {
        val n = sbn.notification
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        if (posted && Island.isScreenRecording(n.channelId, title, sbn.isOngoing)) {
            recordKey = sbn.key
            setRecording(true, sbn.postTime)
            return true
        }
        if (!posted && sbn.key == recordKey) {
            recordKey = null
            if (!recordByCallback) setRecording(false)
            return true
        }
        return false
    }

    private fun pickController(list: List<MediaController>) {
        val next = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (next?.sessionToken == controller?.sessionToken) return refreshMedia()
        controller?.unregisterCallback(mediaCallback)
        controller = next
        next?.registerCallback(mediaCallback, main)
        refreshMedia()
    }

    private fun refreshMedia() {
        if (!::prefs.isInitialized) return
        val media = currentMedia()
        if (media == null || !prefs.getBoolean(KEY_MEDIA, true)) {
            if (active.remove(Mode.MEDIA)) render()
            return
        }
        view?.media = media
        val added = active.add(Mode.MEDIA)
        main.removeCallbacks(tick)
        main.postDelayed(tick, 1000)
        if (added) render() else view?.invalidate()
    }

    private fun unlocked() {
        // Android often sends "unlocked" twice in a row; a second one would restart the animation mid-way.
        if (Mode.UNLOCK in active && System.currentTimeMillis() - (view?.unlockSince ?: 0L) < 2000) return
        view?.faceUnlock = Island.faceUnlock(
            // a biometric is set up but no fingerprint: that is the face
            hasFace = Build.VERSION.SDK_INT >= 30 && runCatching {
                getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                    ?.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                    android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            }.getOrDefault(false),
            // can't read the fingerprint list: assume one, so the plain padlock shows
            hasFingerprint = runCatching {
                @Suppress("DEPRECATION")
                getSystemService(android.hardware.fingerprint.FingerprintManager::class.java)?.hasEnrolledFingerprints() ?: false
            }.getOrDefault(true),
        )
        view?.unlockSince = System.currentTimeMillis()
        flash(Mode.UNLOCK, if (view?.faceUnlock == true) 1700 else 1500)
    }

    /** The playing session (Spotify, YouTube Music, ...), or a generic entry when audio plays without one. */
    /** Plays every state once: volume, charging, headphones, recording, music, player, notification. */
    private fun preview() {
        val steps = listOf<Pair<Long, () -> Unit>>(
            0L to { unlocked() },
            1700L to { view?.volume = 9; view?.volumeMax = 15; flash(Mode.VOLUME, 1800) },
            2600L to { view?.battery = 80; flash(Mode.CHARGE, 1800) },
            4400L to { view?.headset = Headset("AirPods 4", 80); flash(Mode.BLUETOOTH, 3000) },
            7800L to { setRecording(true, System.currentTimeMillis() - 4000) },
            11000L to { setRecording(false); demoMedia = Media("Midnight Drive", "Nova Lights", true, 29000, 104000, controllable = false); refreshMedia() },
            13500L to { expanded = true; render() },
            17000L to { expanded = false; render() },
            19000L to { demoMedia = null; refreshMedia() },
            19500L to { showAlert(Alert("Messages", "Alex", "Are you free tonight?"), null) },
            25000L to { show(Live("demo", false, "Timer", "Clock", base = System.currentTimeMillis() + 90_000, countDown = true), false) },
            28000L to { expanded = true; render() },
            31000L to { dropLive("demo"); show(Live("demo", true, "Alex", "Incoming call", choices = listOf(Choice("Decline", -1), Choice("Answer", 1))), true) },
            35000L to { dropLive("demo") },
            36000L to { view?.ringer = AudioManager.RINGER_MODE_SILENT; flash(Mode.RINGER, 2500) },
            39000L to { setMic(true, System.currentTimeMillis() - 74_000) },
            43000L to {
                setMic(false)
                demoMedia = Media("Glow", "Echo", true, 50000, 180000, controllable = false); refreshMedia()
                show(Live("demo", false, "Timer", "Clock", base = System.currentTimeMillis() + 300_000, countDown = true), false)
            },
            52000L to { dropLive("demo"); demoMedia = null; favor = null; refreshMedia() },
            53000L to { view?.focus = true; flash(Mode.FOCUS, 2000) },
            55500L to { view?.battery = 20; flash(Mode.BATTERY, 2500) },
        )
        steps.forEach { (at, step) -> main.postDelayed(step, at) }
    }

    private fun currentMedia(): Media? {
        demoMedia?.let { return it }
        val c = controller
        val state = c?.playbackState
        val meta = c?.metadata
        val playing = state?.state == PlaybackState.STATE_PLAYING
        if (c != null && meta != null && (playing || expanded)) {
            var pos = state?.position ?: 0L
            if (playing && state != null) {
                pos += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
            }
            val dur = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
            return Media(
                title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "",
                artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: appLabel(c.packageName),
                playing = playing,
                position = pos.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE),
                duration = dur,
                art = meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            )
        }
        if (audio.isMusicActive) return Media("Now playing", "Audio", playing = true, position = 0, duration = 0, controllable = false)
        return null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!::prefs.isInitialized) return
        if (checkRecording(sbn, posted = true)) return
        if (checkLive(sbn)) return
        if (!prefs.getBoolean(KEY_ALERTS, true)) return
        // Android's own low battery notice: the island already shows its red battery for it.
        if (sbn.packageName == "com.android.systemui" && sbn.tag == "low_battery" && prefs.getBoolean(KEY_LOW_BATTERY, true)) return
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing ||
            (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            n.extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
        ) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val avatar = n.getLargeIcon()?.let { bitmap(it) }
        val appIcon = runCatching { bitmap(packageManager.getApplicationIcon(sbn.packageName)) }.getOrNull()
        showAlert(Alert(appLabel(sbn.packageName), title, text, avatar, appIcon), n.contentIntent)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (!::prefs.isInitialized) return
        checkRecording(sbn, posted = false)
        dropLive(sbn.key)
    }

    /** Calls, timers, stopwatches and alarms stay in the island as long as their notification does. */
    private fun checkLive(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val x = n.extras
        if (sbn.packageName == packageName) return false
        val isCall = n.category == Notification.CATEGORY_CALL ||
            x.getString(Notification.EXTRA_TEMPLATE)?.contains("CallStyle") == true
        if (!isCall && !Island.isClock(n.category, sbn.packageName)) return false
        if (!prefs.getBoolean(if (isCall) KEY_CALL else KEY_CLOCK, true)) return false

        fun intent(name: String) = @Suppress("DEPRECATION") (x.getParcelable(name) as? PendingIntent)
        val actions = n.actions.orEmpty().map { Choice(it.title.toString(), Island.tone(it.title.toString()), it.actionIntent) }
        // CallStyle notifications carry their buttons as extras; others only have titled actions.
        val answer = intent("android.answerIntent") ?: actions.firstOrNull { it.tone == 1 }?.intent
        val end = intent("android.declineIntent") ?: intent("android.hangUpIntent")
            ?: actions.firstOrNull { it.tone == -1 }?.intent
        val chrono = x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val rings = if (isCall) answer != null else n.fullScreenIntent != null

        val choices = when {
            isCall -> listOfNotNull(
                end?.let { Choice(if (rings) "Decline" else "Hang up", -1, it) },
                answer?.takeIf { rings }?.let { Choice("Answer", 1, it) },
            )
            else -> actions.take(3)
        }
        // Clock apps draw the time themselves (custom views), so it is in none of the extras.
        val drawn = if (chrono || isCall) null else readViews(n)
        // Missed calls, reminders and the like are ordinary notifications. Running clock
        // notifications are not always flagged ongoing, but they draw a time.
        val ticking = chrono || drawn?.base != 0L || drawn.time.isNotEmpty()
        if (!rings && !sbn.isOngoing && !(ticking && !isCall)) { dropLive(sbn.key); return false }
        val app = appLabel(sbn.packageName)
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: drawn?.label ?: app
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val paused = !isCall && Island.isPaused(actions.map { it.label })
        val short = x.getCharSequence("android.shortCriticalText") ?: ""
        val fixed = listOf(short, drawn?.time ?: "", title, text).map { Island.timeIn(it) }.firstOrNull { it.isNotEmpty() } ?: ""
        val live = Live(
            key = sbn.key,
            isCall = isCall,
            title = title,
            text = text.ifEmpty { if (rings && isCall) "Incoming call" else app.takeIf { it != title } ?: "" },
            base = when {
                paused -> 0
                chrono -> n.`when`
                isCall && !rings -> sbn.postTime
                else -> drawn?.base ?: 0
            },
            countDown = if (chrono) x.getBoolean("android.chronometerCountDown") else drawn?.countDown == true,
            fixed = fixed,
            avatar = n.getLargeIcon()?.let { bitmap(it) },
            choices = choices,
            open = n.contentIntent,
        )
        dropLive(sbn.key, redraw = false)
        show(live, rings)
        return true
    }

    private class Drawn(var base: Long = 0, var countDown: Boolean = false, var time: String = "", var label: String? = null)

    /** Inflates the notification's own layout and picks the chronometer (or time text) out of it. */
    private fun readViews(n: Notification): Drawn? {
        @Suppress("DEPRECATION")
        val layouts = listOfNotNull(n.contentView, n.bigContentView, n.headsUpContentView)
        val out = Drawn()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            if (v is Chronometer && out.base == 0L) {
                // Chronometer counts on the uptime clock; we keep wall-clock time.
                out.base = System.currentTimeMillis() + (v.base - SystemClock.elapsedRealtime())
                out.countDown = v.isCountDown
            }
            if (v is TextView && v !is Button && v.text.isNotBlank()) {
                val t = Island.timeIn(v.text)
                if (t.isNotEmpty()) { if (out.time.isEmpty()) out.time = t }
                else if (out.label == null && v !is Chronometer) out.label = v.text.toString()
            }
        }
        for (rv in layouts) {
            runCatching { walk(rv.apply(this, FrameLayout(this))) }
            if (out.base != 0L) break
        }
        return out
    }

    private fun show(live: Live, rings: Boolean) {
        if (rings) { ringing = live; active += Mode.CALL } else { running[live.key] = live; active += Mode.LIVE }
        main.removeCallbacks(recordTick)
        main.post(recordTick)
        render()
    }

    private fun dropLive(key: String, redraw: Boolean = true) {
        var changed = false
        if (ringing?.key == key) { ringing = null; active -= Mode.CALL; changed = true }
        if (running.remove(key) != null) { if (running.isEmpty()) active -= Mode.LIVE; changed = true }
        if (changed && redraw) render()
    }

    override fun onChoice(index: Int) {
        view?.live?.choices?.getOrNull(index)?.intent?.let { send(it) }
    }

    private fun showAlert(alert: Alert, intent: PendingIntent?) {
        view?.alert = alert
        alertIntent = intent
        flash(Mode.ALERT, 5000)
    }

    private fun bitmap(icon: Icon): Bitmap? = runCatching { icon.loadDrawable(this)?.let { bitmap(it) } }.getOrNull()

    private fun bitmap(d: Drawable): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val size = dp(64)
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
        when {
            key == KEY_LAYER -> { detach(); attach() }
            key == KEY_TEST -> preview()
            key == KEY_GLYPH -> glyph(if (torchOn) torchValue() else 0f)
            !p.getBoolean(KEY_ENABLED, true) -> detach()
            view == null -> attach()
            else -> {
                view?.cameraWidth = dp(p.getInt(KEY_WIDTH, 110))
                lp?.let { params ->
                    params.y = dp(p.getInt(KEY_Y, 10))
                    view?.let { runCatching { wm.updateViewLayout(it, params) } }
                }
                tp?.let { params ->
                    params.y = dp(p.getInt(KEY_Y, 10))
                    touch?.let { runCatching { wm.updateViewLayout(it, params) } }
                }
                refreshMedia()
                render()
            }
        }
    }

    // ---------- touch ----------

    override fun onPullDown() {
        IslandAccess.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
    }

    override fun onTap() {
        when (view?.mode) {
            Mode.ALERT -> {
                alertIntent?.let { send(it) }
                active -= Mode.ALERT
                render()
            }
            Mode.MEDIA -> { expanded = !expanded; refreshMedia(); render() }
            Mode.LIVE -> { expanded = !expanded; render() }
            Mode.TORCH -> onLongPress()
            Mode.CALL -> ringing?.open?.let { send(it) }
            Mode.BLUETOOTH, Mode.VOLUME, Mode.CHARGE -> onSwipeUp()
            else -> Unit
        }
    }

    override fun onLongPress() {
        val v = view ?: return
        // Like iOS: holding music, a timer or anything else opens that; the flashlight only from the free island.
        if (v.mode != Mode.IDLE && v.mode != Mode.TORCH) {
            if (v.mode == Mode.MEDIA || v.mode == Mode.LIVE) { if (!expanded) onTap() }
            return
        }
        if (!prefs.getBoolean(KEY_TORCH, true)) return
        v.hasTorch = torchId != null
        v.control = if (torchOn) torchValue() else 0f
        active += Mode.CONTROL
        keepControl()
        render()
    }

    // ---------- long-press card: flashlight ----------

    private val closeControl = Runnable { active -= Mode.CONTROL; render() }

    private val cameras by lazy { getSystemService(android.hardware.camera2.CameraManager::class.java) }
    private val torchId: String? by lazy {
        runCatching {
            cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
    }
    private val torchMax: Int by lazy {
        val id = torchId
        if (Build.VERSION.SDK_INT < 33 || id == null) 1 else runCatching {
            cameras.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
        }.getOrDefault(1)
    }
    private var torchOn = false
    /** Strength the middle switch turns back on to. */
    private var torchLast = 1f
    private val torchCallback = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchId) return
            torchOn = enabled
            // Like iOS: a lit flashlight stays in the island, however it was switched on.
            view?.let { if (enabled && Mode.CONTROL !in active) it.control = torchValue() }
            if (enabled && prefs.getBoolean(KEY_TORCH, true)) active += Mode.TORCH else active -= Mode.TORCH
            glyph(if (enabled) torchValue() else 0f)
            render()
        }
    }

    private fun torchValue(): Float {
        val id = torchId ?: return 0f
        if (torchMax <= 1 || Build.VERSION.SDK_INT < 33) return 1f
        return runCatching { cameras.getTorchStrengthLevel(id).toFloat() / torchMax }.getOrDefault(1f)
    }

    private val glyphs by lazy { Glyphs(this) }

    /** The back Glyphs follow the flashlight when the switch is on (Nothing phones only). */
    private fun glyph(value: Float) {
        if (Glyphs.target == null) return
        glyphs.set(if (prefs.getBoolean(KEY_GLYPH, false)) value else 0f)
    }

    private fun setTorch(value: Float) {
        glyph(if (value < 0.04f) 0f else value)
        val id = torchId ?: return
        val level = Island.torchLevel(value, torchMax)
        runCatching {
            when {
                level == 0 -> cameras.setTorchMode(id, false)
                torchMax > 1 && Build.VERSION.SDK_INT >= 33 -> cameras.turnOnTorchWithStrengthLevel(id, level)
                else -> cameras.setTorchMode(id, true)
            }
        }
    }


    /** The card closes on its own a moment after the thumb lets go. */
    private fun keepControl() {
        main.removeCallbacks(closeControl)
        main.postDelayed(closeControl, 5000)
    }

    override fun onControlToggle() {
        onControl(if ((view?.control ?: 0f) >= 0.04f) 0f else torchLast)
    }

    override fun onControl(value: Float) {
        val v = view ?: return
        v.control = value
        if (value >= 0.04f) torchLast = value
        setTorch(value)
        keepControl()
        v.invalidate()
    }

    override fun onSwipeUp() {
        // A swiped-away ring keeps ringing; it only leaves the island.
        active.removeAll(listOf(Mode.CALL, Mode.ALERT, Mode.VOLUME, Mode.CHARGE, Mode.BLUETOOTH, Mode.CONTROL))
        expanded = false
        refreshMedia()
        render()
    }

    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun session() = controller?.takeIf { view?.media?.controllable == true }

    override fun onPrev() {
        session()?.transportControls?.skipToPrevious() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    override fun onPlayPause() {
        val c = session() ?: return mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    override fun onNext() {
        session()?.transportControls?.skipToNext() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    override fun onOpenApp() {
        session()?.sessionActivity?.let { send(it) }
        expanded = false
        render()
    }

    override fun onVolume() {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    private fun send(pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(this, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
        } catch (e: PendingIntent.CanceledException) {
            // The app withdrew it; nothing to open.
        }
    }

    companion object {
        const val PREFS = "island"
        const val KEY_LAYER = "layer"
        const val KEY_ENABLED = "enabled"
        const val KEY_ALERTS = "alerts"
        const val KEY_NO_POPUPS = "no_popups"
        private const val KEY_POPUPS_OFF = "popups_off"
        private const val STATE = "state"
        private const val HEADS_UP = "heads_up_notifications_enabled"
        const val KEY_MEDIA = "media"
        const val KEY_VOLUME = "volume"
        const val KEY_CHARGE = "charge"
        const val KEY_BLUETOOTH = "bluetooth"
        const val KEY_RECORD = "record"
        const val KEY_CALL = "call"
        const val KEY_CLOCK = "clock"
        const val KEY_GAMING = "gaming"
        const val KEY_UNLOCK = "unlock"
        const val KEY_TORCH = "torch"
        const val KEY_GLYPH = "glyph"
        const val KEY_RINGER = "ringer"
        const val KEY_FOCUS = "focus"
        const val KEY_LOW_BATTERY = "low_battery"
        const val KEY_MIC = "mic"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_Y = "y"
        const val KEY_TEST = "test"
        const val KEY_POKE = "poke"
        // shortcut: undocumented but long-standing system broadcasts; swap for public APIs if a ROM drops them.
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
    }
}
