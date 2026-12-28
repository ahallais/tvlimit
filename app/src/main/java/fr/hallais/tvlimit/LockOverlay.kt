package fr.hallais.tvlimit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout

/** Full-screen lock drawn over a blocked app. It takes all input until the code is typed or the user leaves. */
@SuppressLint("ViewConstructor")
class LockOverlay(
    context: Context,
    private val store: Store,
    val pkg: String,
    appName: CharSequence,
    private val onLeave: () -> Unit,
    private val onGranted: () -> Unit,
) : FrameLayout(context) {

    private val pad: PasscodeView

    init {
        setBackgroundColor(context.getColor(R.color.bg))
        val always = store.limit(pkg) == Store.ALWAYS_LOCKED
        val hours = store.activeBlockedHours(pkg)
        val title = when {
            hours != null -> R.string.lock_hours_title
            always -> R.string.lock_always_title
            else -> R.string.lock_limit_title
        }
        val hint = when {
            hours != null ->
                context.getString(R.string.lock_hours_hint, context.formatTime(hours.start), context.formatTime(hours.end))
            always -> context.getString(R.string.lock_always_hint)
            else -> context.getString(R.string.lock_limit_hint, formatDuration(store.used(pkg)))
        }
        pad = PasscodeView(
            context,
            context.getString(title, appName),
            hint,
            onLeave,
        ) { view, code -> if (view.verify(store, code)) askDuration() }
        addView(pad, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun show() {
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            MATCH_PARENT, MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        )
        params.title = "TvLimitLock"
        windowManager().addView(this, params)
        pad.focusPad()
    }

    fun dismiss() = windowManager().removeViewImmediate(this)

    private fun windowManager() = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun askDuration() {
        removeAllViews()
        val column = context.box(vertical = true)
        column.put(context.label(context.getString(R.string.grant_title), 26, bold = true), margin = 12)
        for (minutes in listOf(15, 30, 60, null)) {
            val text = if (minutes == null) {
                store.activeBlockedHours(pkg)?.let { context.getString(R.string.grant_until, context.formatTime(it.end)) }
                    ?: context.getString(R.string.grant_day)
            } else context.getString(R.string.grant_minutes, minutes)
            column.put(context.button(text, 18) {
                store.grant(pkg, minutes)
                onGranted()
            }, w = context.u(260), margin = 5)
        }
        addView(column, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        column.getChildAt(1).requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !(pad.isAttachedToWindow && pad.backspace())) onLeave()
            return true
        }
        if (pad.isAttachedToWindow && pad.handleKey(event)) return true
        // Media keys would otherwise reach the app playing underneath.
        return super.dispatchKeyEvent(event) || event.keyCode in MEDIA_KEYS
    }

    private companion object {
        val MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_HEADSETHOOK,
        )
    }
}
