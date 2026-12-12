package com.real3rr0r303yt.nothingisland

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.media.AudioManager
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
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator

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

    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null

    private val tick = object : Runnable {
        override fun run() {
            refreshMedia()
            if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) main.postDelayed(this, 1000)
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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                VOLUME_CHANGED -> onVolume()
                Intent.ACTION_POWER_CONNECTED -> if (prefs.getBoolean(KEY_CHARGE, true)) {
                    view?.battery = getSystemService(BatteryManager::class.java)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    flash(Mode.CHARGE, 3000)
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
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)

        val cn = ComponentName(this, IslandService::class.java)
        sessions = getSystemService(MediaSessionManager::class.java).also {
            it.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
            pickController(it.getActiveSessions(cn))
        }
        attach()
    }

    override fun onListenerDisconnected() {
        runCatching { unregisterReceiver(receiver) }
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
            render()
        } catch (e: RuntimeException) {
            // Overlay permission was revoked in between; MainActivity pokes us again later.
        }
    }

    private fun detach() {
        morph?.cancel()
        pulse.cancel()
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        lp = null
    }

    private fun targetSize(mode: Mode): Pair<Int, Int> {
        val w0 = dp(prefs.getInt(KEY_WIDTH, 110))
        val h0 = dp(prefs.getInt(KEY_HEIGHT, 34))
        val full = resources.displayMetrics.widthPixels - dp(24)
        return when (mode) {
            Mode.ALERT -> full to dp(80)
            Mode.VOLUME -> (w0 + dp(170)).coerceAtMost(full) to h0
            Mode.CHARGE -> (w0 + dp(170)).coerceAtMost(full) to h0
            Mode.MEDIA -> if (expanded) full to dp(172) else (w0 + dp(90)).coerceAtMost(full) to h0
            Mode.IDLE -> w0 to h0
        }
    }

    /** Recomputes the mode and morphs the pill to its new size. */
    private fun render() {
        val v = view ?: return
        val params = lp ?: return
        val mode = Island.pick(active)
        if (mode != Mode.MEDIA) expanded = false
        val changed = mode != v.mode || expanded != v.expanded
        v.mode = mode
        v.expanded = expanded
        if (mode == Mode.MEDIA && !expanded) { if (!pulse.isStarted) pulse.start() } else pulse.cancel()

        val (tw, th) = targetSize(mode)
        if (params.width == tw && params.height == th) { v.contentAlpha = 1f; v.invalidate(); return }
        val sw = params.width
        val sh = params.height
        morph?.cancel()
        if (changed) v.contentAlpha = 0f
        morph = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val p = lp ?: return@addUpdateListener
                p.width = Island.lerp(sw, tw, f).coerceAtLeast(1)
                p.height = Island.lerp(sh, th, f).coerceAtLeast(1)
                view?.let {
                    it.contentAlpha = ((a.animatedFraction - 0.4f) / 0.6f).coerceIn(0f, 1f)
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

    private fun onVolume() {
        if (!prefs.getBoolean(KEY_VOLUME, true)) return
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur == lastVolume) return // the broadcast also fires for other streams
        lastVolume = cur
        view?.volume = cur
        view?.volumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        flash(Mode.VOLUME, 2000)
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
        val c = controller
        val state = c?.playbackState
        val meta = c?.metadata
        val playing = state?.state == PlaybackState.STATE_PLAYING
        if (c == null || meta == null || !prefs.getBoolean(KEY_MEDIA, true) || (!playing && !expanded)) {
            if (active.remove(Mode.MEDIA)) render()
            return
        }
        var pos = state?.position ?: 0L
        if (playing && state != null) {
            pos += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        }
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val dur = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
        view?.media = Media(title, artist, playing, pos.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE), dur)
        val added = active.add(Mode.MEDIA)
        if (playing) { main.removeCallbacks(tick); main.postDelayed(tick, 1000) }
        if (added) render() else view?.invalidate()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!::prefs.isInitialized || !prefs.getBoolean(KEY_ALERTS, true)) return
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing ||
            (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            n.extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
        ) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        showAlert(Alert(appLabel(sbn.packageName), title, text), n.contentIntent)
    }

    private fun showAlert(alert: Alert, intent: PendingIntent?) {
        view?.alert = alert
        alertIntent = intent
        flash(Mode.ALERT, 4500)
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
        when {
            key == KEY_TEST -> showAlert(Alert(getString(R.string.app_name), "Hello from the island", "Tap to dismiss · long-press to hide"), null)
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
            Mode.MEDIA -> { expanded = !expanded; render() }
            else -> Unit
        }
    }

    override fun onLongPress() {
        active.removeAll(listOf(Mode.ALERT, Mode.VOLUME, Mode.CHARGE))
        expanded = false
        refreshMedia()
        render()
    }

    override fun onPrev() { controller?.transportControls?.skipToPrevious() }

    override fun onPlayPause() {
        val tc = controller?.transportControls ?: return
        if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
    }

    override fun onNext() { controller?.transportControls?.skipToNext() }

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
            // The app withdrew its notification; nothing to open.
        }
    }

    companion object {
        const val PREFS = "island"
        const val KEY_ENABLED = "enabled"
        const val KEY_ALERTS = "alerts"
        const val KEY_MEDIA = "media"
        const val KEY_VOLUME = "volume"
        const val KEY_CHARGE = "charge"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_Y = "y"
        const val KEY_TEST = "test"
        const val KEY_POKE = "poke"
        // shortcut: undocumented but long-standing system broadcast; swap for a ContentObserver if a ROM drops it.
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
