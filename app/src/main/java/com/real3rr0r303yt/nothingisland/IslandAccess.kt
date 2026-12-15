package com.real3rr0r303yt.nothingisland

import android.accessibilityservice.AccessibilityService
import android.content.pm.ApplicationInfo
import android.view.inputmethod.InputMethodManager
import android.view.accessibility.AccessibilityEvent

/**
 * Only lends its window token: an accessibility overlay is drawn above the status bar,
 * so clock and icons no longer paint over the island. Reads no screen content, only which
 * app is in front, so gaming mode can hide the island while a game runs.
 */
class IslandAccess : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        poke()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        gaming = false
        poke()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // The shade, the keyboard and our own windows open over a game without leaving it.
        if (pkg == packageName || pkg == "com.android.systemui") return
        val ime = getSystemService(InputMethodManager::class.java)?.enabledInputMethodList.orEmpty()
        if (ime.any { it.packageName == pkg }) return
        val game = isGame(pkg)
        if (game != gaming) { gaming = game; onGame?.invoke() }
    }

    private fun isGame(pkg: String): Boolean = try {
        val ai = packageManager.getApplicationInfo(pkg, 0)
        @Suppress("DEPRECATION")
        ai.category == ApplicationInfo.CATEGORY_GAME || ai.flags and ApplicationInfo.FLAG_IS_GAME != 0
    } catch (e: Exception) {
        false
    }

    override fun onInterrupt() = Unit

    private fun poke() = getSharedPreferences(IslandService.PREFS, MODE_PRIVATE).edit()
        .putLong(IslandService.KEY_LAYER, System.nanoTime()).apply()

    companion object {
        @Volatile var instance: IslandAccess? = null
        /** True while a game is the app in front. */
        @Volatile var gaming = false
        var onGame: (() -> Unit)? = null
    }
}
