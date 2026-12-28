package fr.hallais.tvlimit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent

/** Counts the time spent in each app and covers an app with [LockOverlay] once its limit is reached. */
class MonitorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val store by lazy { Store(this) }
    private val foreground by lazy { Foreground(this) }
    private val power by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    private var overlay: LockOverlay? = null
    private var counting: String? = null
    private var pendingMs = 0L
    private var lastTick = 0L

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification())
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        save()
        hide()
        super.onDestroy()
    }

    private fun check() {
        val now = SystemClock.elapsedRealtime()
        val sinceLast = if (lastTick == 0L) 0 else now - lastTick
        lastTick = now

        val current = if (Permissions.allGranted(this)) foreground.poll() else null
        if (counting != current) {
            save()
            counting = current
        }
        if (current == null || !power.isInteractive) {
            save()
            return // Between two activities, or standby: leave the lock as it is.
        }

        // Time behind the lock screen is not watching time. A long gap means the TV was asleep.
        if (overlay == null && sinceLast < MAX_GAP_MS) {
            pendingMs += sinceLast
            if (pendingMs >= SAVE_MS) save()
        }

        if (store.limit(current) != null) save()
        if (store.hasCode && current != packageName && store.isBlocked(current)) block(current) else hide()
    }

    private fun save() {
        val pkg = counting ?: return
        if (pendingMs > 0) store.addUsed(pkg, pendingMs)
        pendingMs = 0
    }

    private fun block(pkg: String) {
        if (overlay?.pkg != pkg) {
            hide()
            overlay = LockOverlay(this, store, pkg, appName(pkg), ::goHome, ::hide).also { it.show() }
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        if (audio.isMusicActive) {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                audio.dispatchMediaKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PAUSE))
            }
        }
    }

    private fun hide() {
        val shown = overlay ?: return
        overlay = null
        shown.dismiss()
        @Suppress("DEPRECATION")
        audio.abandonAudioFocus(null)
    }

    /** The lock stays until the launcher is really in front, so the app is never visible in between. */
    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun appName(pkg: String): CharSequence = try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager)
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        pkg
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("limits", getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
            Notification.Builder(this, channel.id)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()
    }

    companion object {
        private const val TICK_MS = 1_000L
        private const val SAVE_MS = 15_000L
        private const val MAX_GAP_MS = 30_000L

        /** Starts monitoring if the app is set up. Safe to call when it already runs. */
        fun start(context: Context) {
            if (!Store(context).hasCode || !Permissions.allGranted(context)) return
            val intent = Intent(context, MonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}
