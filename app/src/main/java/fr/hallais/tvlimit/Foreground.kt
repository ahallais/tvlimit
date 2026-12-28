package fr.hallais.tvlimit

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock

/** Follows which app is on screen, from the system's usage events. */
class Foreground(context: Context) {

    private val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val state = State()
    private var lastPoll = 0L

    /** Package on screen, or null while nothing is resumed. */
    fun poll(): String? {
        val elapsed = SystemClock.elapsedRealtime()
        val window = if (lastPoll == 0L) 24 * 3600_000L else elapsed - lastPoll + OVERLAP
        lastPoll = elapsed
        val now = System.currentTimeMillis()
        val events = usage.queryEvents(now - window, now + 1000) ?: return state.pkg
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) state.onEvent(event.eventType, event.packageName, event.className)
        return state.pkg
    }

    /** Replaying recent events is harmless: the result only depends on the last ones. */
    class State {
        var pkg: String? = null
            private set
        private var cls: String? = null

        @Suppress("DEPRECATION") // Same values as ACTIVITY_RESUMED / ACTIVITY_PAUSED, which need API 29.
        fun onEvent(type: Int, eventPkg: String?, eventCls: String?) {
            when (type) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    pkg = eventPkg
                    cls = eventCls
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> if (pkg == eventPkg && cls == eventCls) {
                    pkg = null
                    cls = null
                }
            }
        }
    }

    private companion object {
        /** Events can show up slightly late, so each poll looks back a little further than the previous one. */
        const val OVERLAP = 10_000L
    }
}
