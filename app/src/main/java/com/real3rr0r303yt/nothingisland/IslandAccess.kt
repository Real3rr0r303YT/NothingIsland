package com.real3rr0r303yt.nothingisland

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Only lends its window token: an accessibility overlay is drawn above the status bar,
 * so clock and icons no longer paint over the island. Reads no screen content.
 */
class IslandAccess : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        poke()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        poke()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun poke() = getSharedPreferences(IslandService.PREFS, MODE_PRIVATE).edit()
        .putLong(IslandService.KEY_LAYER, System.nanoTime()).apply()

    companion object {
        @Volatile var instance: IslandAccess? = null
    }
}
