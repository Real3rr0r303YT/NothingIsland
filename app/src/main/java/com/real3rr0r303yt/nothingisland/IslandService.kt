package com.real3rr0r303yt.nothingisland

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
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
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import java.util.function.Consumer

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
    private var morph: ValueAnimator? = null
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { a -> view?.let { it.pulse = a.animatedValue as Float; it.invalidate() } }
    }

    private val active = mutableSetOf<Mode>()
    private val expiry = mutableMapOf<Mode, Runnable>()
    private var expanded = false
    private var alertIntent: PendingIntent? = null
    private var lastVolume = -1
    private var recordKey: String? = null
    private var recordByCallback = false

    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null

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

    private val recordingCallback = Consumer<Int> { state ->
        recordByCallback = state == WindowManager.SCREEN_RECORDING_STATE_VISIBLE
        setRecording(recordByCallback)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                VOLUME_CHANGED -> onVolumeChanged()
                Intent.ACTION_POWER_CONNECTED -> if (prefs.getBoolean(KEY_CHARGE, true)) {
                    view?.battery = getSystemService(BatteryManager::class.java)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    flash(Mode.CHARGE, 3000)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> onHeadset(i)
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
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BATTERY_LEVEL_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        audio.registerAudioPlaybackCallback(playbackCallback, main)

        val cn = ComponentName(this, IslandService::class.java)
        sessions = getSystemService(MediaSessionManager::class.java).also {
            it.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
            pickController(it.getActiveSessions(cn))
        }
        attach()
        // A recorder may already be running when we start.
        runCatching { activeNotifications?.forEach { checkRecording(it, posted = true) } }
    }

    override fun onListenerDisconnected() {
        runCatching { unregisterReceiver(receiver) }
        if (::audio.isInitialized) audio.unregisterAudioPlaybackCallback(playbackCallback)
        sessions?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(mediaCallback)
        controller = null
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(this)
        main.removeCallbacksAndMessages(null)
        detach()
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    // ---------- overlay ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun attach() {
        if (view != null || !Settings.canDrawOverlays(this) || !prefs.getBoolean(KEY_ENABLED, true)) return
        val v = IslandView(this).also { it.listener = this }
        val (w, h) = targetSize(Mode.IDLE)
        val params = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(prefs.getInt(KEY_Y, 10))
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(v, params)
            view = v
            lp = params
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
        view = null
        lp = null
    }

    private fun targetSize(mode: Mode): Pair<Int, Int> {
        val w0 = dp(prefs.getInt(KEY_WIDTH, 110))
        val h0 = dp(prefs.getInt(KEY_HEIGHT, 34))
        val full = (resources.displayMetrics.widthPixels - dp(20)).coerceAtMost(dp(420))
        return when (mode) {
            Mode.ALERT -> full to dp(74)
            Mode.BLUETOOTH -> full to dp(72)
            Mode.VOLUME, Mode.CHARGE -> (w0 + dp(170)).coerceAtMost(full) to h0
            Mode.RECORD -> (w0 + dp(110)).coerceAtMost(full) to h0
            Mode.MEDIA -> if (expanded) full to dp(196) else (w0 + dp(100)).coerceAtMost(full) to h0
            Mode.IDLE -> w0 to h0
        }
    }

    /** Recomputes the mode and morphs the pill to its new size with a springy overshoot. */
    private fun render() {
        val v = view ?: return
        val params = lp ?: return
        val mode = Island.pick(active)
        if (mode != Mode.MEDIA) expanded = false
        val changed = mode != v.mode || expanded != v.expanded
        v.mode = mode
        v.expanded = expanded
        val animated = mode == Mode.MEDIA || mode == Mode.BLUETOOTH || mode == Mode.RECORD
        if (animated) { if (!pulse.isStarted) pulse.start() } else pulse.cancel()

        val (tw, th) = targetSize(mode)
        if (params.width == tw && params.height == th) { v.contentAlpha = 1f; v.invalidate(); return }
        val sw = params.width
        val sh = params.height
        morph?.cancel()
        if (changed) v.contentAlpha = 0f
        morph = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val p = lp ?: return@addUpdateListener
                p.width = Island.lerp(sw, tw, f).coerceAtLeast(1)
                p.height = Island.lerp(sh, th, f).coerceAtLeast(1)
                view?.let {
                    it.contentAlpha = ((a.animatedFraction - 0.35f) / 0.65f).coerceIn(0f, 1f)
                    runCatching { wm.updateViewLayout(it, p) }
                    it.invalidate()
                }
            }
            start()
        }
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

    /** The playing session (Spotify, YouTube Music, ...), or a generic entry when audio plays without one. */
    private fun currentMedia(): Media? {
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
        if (!prefs.getBoolean(KEY_ALERTS, true)) return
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
        if (::prefs.isInitialized) checkRecording(sbn, posted = false)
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
            key == KEY_TEST -> showAlert(Alert(getString(R.string.app_name), "Hello from the island", "Tap to open · swipe up to hide"), null)
            !p.getBoolean(KEY_ENABLED, true) -> detach()
            view == null -> attach()
            else -> {
                lp?.y = dp(p.getInt(KEY_Y, 10))
                refreshMedia()
                render()
            }
        }
    }

    // ---------- touch ----------

    override fun onTap() {
        when (view?.mode) {
            Mode.ALERT -> {
                alertIntent?.let { send(it) }
                active -= Mode.ALERT
                render()
            }
            Mode.MEDIA -> { expanded = !expanded; refreshMedia(); render() }
            Mode.BLUETOOTH, Mode.VOLUME, Mode.CHARGE -> onSwipeUp()
            else -> Unit
        }
    }

    override fun onLongPress() {
        if (view?.mode == Mode.MEDIA && !expanded) { expanded = true; render() } else onSwipeUp()
    }

    override fun onSwipeUp() {
        active.removeAll(listOf(Mode.ALERT, Mode.VOLUME, Mode.CHARGE, Mode.BLUETOOTH))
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
        const val KEY_ENABLED = "enabled"
        const val KEY_ALERTS = "alerts"
        const val KEY_MEDIA = "media"
        const val KEY_VOLUME = "volume"
        const val KEY_CHARGE = "charge"
        const val KEY_BLUETOOTH = "bluetooth"
        const val KEY_RECORD = "record"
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
