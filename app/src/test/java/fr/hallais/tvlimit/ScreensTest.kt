package fr.hallais.tvlimit

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Drives the pad and the lock. Pass -Pscreens=/some/dir to also save PNGs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScreensTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
    private val store = Store(activity)
    private var left = 0
    private var granted = 0

    private fun views(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun click(root: View, text: String) {
        views(root).first { it.isClickable && (it as? TextView)?.text.toString() == text }.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
    }

    private fun shot(name: String, of: Activity = activity) {
        val dir = System.getProperty("screens").orEmpty().ifEmpty { return }
        val root = of.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun settingsScreensOpen() {
        store.setCode("1A0B")
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        val root = main.window.decorView
        for (key in listOf("1", "A", "0", "B")) click(root, key)
        shot("permissions", main)
        assertTrue(views(root).any { (it as? TextView)?.text == main.getString(R.string.perm_title) })
        main.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        shot("apps", main)
        assertTrue(views(root).any { (it as? TextView)?.text == main.getString(R.string.apps_title) })
    }

    @Test fun appsWithRulesComeFirst() {
        val apps = listOf("Arte", "Disney", "Netflix", "Settings", "YouTube").map { App(it, it, ColorDrawable()) }
        fun names() = apps.limitedFirst(store).map { it.name }
        assertEquals(apps.map { it.name }, names())
        store.setLimit("YouTube", 60)
        store.setLimit("Settings", Store.ALWAYS_LOCKED)
        store.setBlockedHours("Disney", BlockedHours(21 * 60, 7 * 60))
        assertEquals(listOf("Disney", "Settings", "YouTube", "Arte", "Netflix"), names())
        store.setLimit("YouTube", null)
        assertEquals(listOf("Disney", "Settings", "Arte", "Netflix", "YouTube"), names())
    }

    private fun lock(): LockOverlay {
        store.setCode("1A0B")
        store.setLimit("app", 30)
        store.addUsed("app", 30 * 60_000L)
        val lock = LockOverlay(activity, store, "app", "YouTube", { left++ }, { granted++ })
        activity.setContentView(lock)
        shadowOf(Looper.getMainLooper()).idle()
        return lock
    }

    @Test fun padIsThreeByFour() {
        val keys = views(lock()).filter { it.isClickable }.map { (it as TextView).text.toString() }
        assertEquals("1 2 3 4 5 6 7 8 9 A 0 B".split(" "), keys.take(12))
    }

    @Test fun rightCodeOffersMoreTime() {
        val lock = lock()
        click(lock, "1"); click(lock, "A")
        shot("lock")
        click(lock, "0"); click(lock, "B")
        shot("grant")
        assertTrue(store.isBlocked("app"))
        click(lock, "+15 min")
        assertEquals(1, granted)
        assertFalse(store.isBlocked("app"))
    }

    @Test fun wrongCodeKeepsTheLock() {
        val lock = lock()
        repeat(4) { click(lock, "9") }
        assertTrue(views(lock).any { (it as? TextView)?.text == activity.getString(R.string.code_wrong) })
        assertTrue(store.isBlocked("app"))
        assertEquals(0, granted)
    }

    @Test fun numberKeysTypeAndBackErasesThenLeaves() {
        val lock = lock()
        fun press(code: Int) {
            lock.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            lock.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        press(KeyEvent.KEYCODE_1)
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(0, left)
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(1, left)
    }
}
