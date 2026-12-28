package fr.hallais.tvlimit

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Toast
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** Settings of the app: passcode, permissions and one limit per app. Asks for the passcode each time it is opened. */
class MainActivity : Activity() {

    private val store by lazy { Store(this) }

    private var pad: PasscodeView? = null
    private var onBack: () -> Unit = ::finish
    private var dialog: AlertDialog? = null

    /** Result of the last automatic grant, shown on the permissions screen. */
    private var adbStatus: String? = null
    private var adbRunning = false
    private var onPermissionsScreen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.app_name)
    }

    override fun onStart() {
        super.onStart()
        MonitorService.start(this)
        if (store.hasCode) showUnlock() else showChooseCode(::showHome)
    }

    override fun onStop() {
        dialog?.dismiss()
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pad?.backspace() != true) onBack()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        pad?.handleKey(event) == true || super.dispatchKeyEvent(event)

    private fun show(view: View, back: () -> Unit = ::finish) {
        pad = view as? PasscodeView
        onBack = back
        onPermissionsScreen = false
        setContentView(view)
        pad?.focusPad()
    }

    // --- Passcode ---

    private fun showUnlock() = show(
        PasscodeView(this, getString(R.string.code_enter), getString(R.string.app_name), null) { view, code ->
            if (view.verify(store, code)) showHome()
        }
    )

    private fun showChooseCode(next: () -> Unit) {
        var first: String? = null
        val back = if (store.hasCode) ::showApps else ::finish
        show(PasscodeView(this, getString(R.string.code_choose), getString(R.string.code_choose_hint), null) { view, code ->
            when (first) {
                null -> {
                    first = code
                    view.prompt(getString(R.string.code_confirm), getString(R.string.code_choose_hint))
                }
                code -> {
                    store.setCode(code)
                    Toast.makeText(this, R.string.code_changed, Toast.LENGTH_SHORT).show()
                    MonitorService.start(this)
                    next()
                }
                else -> {
                    first = null
                    view.prompt(getString(R.string.code_choose), "")
                    view.error(getString(R.string.code_mismatch))
                }
            }
        }, back)
    }

    private fun showHome() = if (Permissions.allGranted(this)) showApps() else showPermissions()

    // --- Apps ---

    private fun showApps() {
        val apps = listApps(this).limitedFirst(store).toMutableList()
        val root = page()
        val header = box(vertical = false, gravity = Gravity.CENTER_VERTICAL)
        header.put(logo(), u(44), u(44), margin = 4)
        header.put(label(getString(R.string.apps_title), 26, bold = true), w = 0, margin = 6, weight = 1f)
        header.put(button(getString(R.string.permissions), 14) { showPermissions() }, margin = 4)
        header.put(button(getString(R.string.change_code), 14) { showChooseCode(::showApps) }, margin = 4)
        root.put(header, w = MATCH_PARENT)
        if (!Permissions.allGranted(this)) {
            root.put(label(getString(R.string.permissions_missing), 15, R.color.error), margin = 4)
        }
        val list = ListView(this)
        val adapter = AppAdapter(apps)
        list.adapter = adapter
        list.divider = null
        list.setSelector(R.drawable.row_bg)
        list.setOnItemClickListener { _, _, position, _ ->
            val app = apps[position]
            askApp(app) {
                val sorted = apps.limitedFirst(store)
                apps.clear()
                apps.addAll(sorted)
                adapter.notifyDataSetChanged()
                list.setSelection(apps.indexOf(app)) // Follow the app if it moved.
            }
        }
        root.put(list, w = MATCH_PARENT, h = 0, weight = 1f)
        show(root)
        list.requestFocus()
    }

    private inner class AppAdapter(private val apps: List<App>) : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(position: Int) = apps[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val app = apps[position]
            val limit = store.limit(app.pkg)
            val row = box(vertical = false, gravity = Gravity.CENTER_VERTICAL)
            row.setPadding(u(8), u(4), u(16), u(4))
            row.put(ImageView(this@MainActivity).apply { setImageDrawable(app.icon) }, u(40), u(40), margin = 4)
            val names = box(vertical = true, gravity = Gravity.START)
            names.put(label(app.name, 18))
            names.put(label(getString(R.string.apps_row_used, formatDuration(store.used(app.pkg))), 13, R.color.text_dim))
            row.put(names, w = 0, margin = 4, weight = 1f)
            val hours = store.blockedHours(app.pkg)
            val rules = box(vertical = true, gravity = Gravity.END)
            if (limit != null || hours == null) {
                rules.put(label(limitText(limit), 16, if (limit == null) R.color.text_dim else R.color.text, limit != null))
            }
            if (hours != null) rules.put(label(getString(R.string.row_hours, hoursText(hours)), 14))
            row.put(rules)
            return row
        }
    }

    private fun limitText(limit: Int?) = when (limit) {
        null -> getString(R.string.limit_none)
        Store.ALWAYS_LOCKED -> getString(R.string.limit_locked)
        else -> getString(R.string.limit_per_day, formatDuration(limit * 60_000L))
    }

    private fun hoursText(hours: BlockedHours?) =
        if (hours == null) getString(R.string.hours_none)
        else getString(R.string.hours_range, formatTime(hours.start), formatTime(hours.end))

    private fun askApp(app: App, onChanged: () -> Unit) {
        val reopen = {
            onChanged()
            askApp(app, onChanged)
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(app.name)
            .setItems(
                arrayOf(
                    getString(R.string.menu_limit, limitText(store.limit(app.pkg))),
                    getString(R.string.menu_hours, hoursText(store.blockedHours(app.pkg))),
                )
            ) { _, which -> if (which == 0) askLimit(app, reopen) else askHoursStart(app, reopen) }
            .setPositiveButton(R.string.done, null)
            .show()
    }

    private fun askLimit(app: App, next: () -> Unit) {
        val choices = listOf(null, Store.ALWAYS_LOCKED, 1) + (5..60 step 5) + listOf(75, 90, 105, 120, 150, 180, 240, 300, 360)
        choose(app.name, choices.map(::limitText), choices.indexOf(store.limit(app.pkg))) {
            store.setLimit(app.pkg, choices[it])
            next()
        }
    }

    private fun askHoursStart(app: App, next: () -> Unit) {
        val current = store.blockedHours(app.pkg)
        val times = listOf(null) + (0 until Store.DAY_MINUTES step TIME_STEP)
        choose(
            getString(R.string.hours_from, app.name),
            times.map { if (it == null) getString(R.string.hours_none) else formatTime(it) },
            times.indexOf(current?.start),
            times.indexOf(current?.start ?: DEFAULT_START),
        ) {
            val start = times[it]
            if (start == null) {
                store.setBlockedHours(app.pkg, null)
                next()
            } else {
                askHoursEnd(app, start, next)
            }
        }
    }

    private fun askHoursEnd(app: App, start: Int, next: () -> Unit) {
        val current = store.blockedHours(app.pkg)?.end
        // Listed from the start time onwards, so the next morning comes after the evening.
        val times = (TIME_STEP until Store.DAY_MINUTES step TIME_STEP).map { (start + it) % Store.DAY_MINUTES }
        choose(
            getString(R.string.hours_until, app.name, formatTime(start)),
            times.map { formatTime(it) },
            times.indexOf(current),
            times.indexOf(current ?: DEFAULT_END),
        ) {
            store.setBlockedHours(app.pkg, BlockedHours(start, times[it]))
            next()
        }
    }

    private fun choose(title: String, labels: List<String>, checked: Int, focus: Int = checked, onPick: (Int) -> Unit) {
        dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                d.dismiss()
                onPick(which)
            }
            .show()
            .apply { listView.setSelection(focus.coerceAtLeast(0)) }
    }

    // --- Permissions ---

    private fun showPermissions() {
        val usage = Permissions.hasUsageAccess(this)
        val overlay = Permissions.hasOverlay(this)
        val root = page()
        root.put(label(getString(R.string.perm_title), 26, bold = true), margin = 4)
        root.put(label(getString(R.string.perm_intro), 15, R.color.text_dim), margin = 4)
        for ((name, granted) in listOf(R.string.perm_usage to usage, R.string.perm_overlay to overlay)) {
            val text = getString(if (granted) R.string.perm_ok else R.string.perm_missing, getString(name))
            root.put(label(text, 17, if (granted) R.color.ok else R.color.error), margin = 4)
        }
        val buttons = box(vertical = false, gravity = Gravity.START)
        if (usage && overlay) {
            buttons.put(button(getString(R.string.done), 15) { showApps() }, margin = 4)
        } else {
            buttons.put(button(getString(R.string.perm_auto), 15) { grantWithAdb() }, margin = 4)
            if (!usage) buttons.put(button(getString(R.string.perm_open_usage), 15) {
                openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            }, margin = 4)
            if (!overlay) buttons.put(button(getString(R.string.perm_open_overlay), 15) {
                openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            }, margin = 4)
        }
        root.put(buttons)
        val status = adbStatus
        if (status != null) root.put(label(status, 15), margin = 4)
        if (!usage || !overlay) {
            root.put(label(getString(R.string.perm_auto_hint), 14, R.color.text_dim), margin = 4)
            val commands = Permissions.shellCommands(this).joinToString("\n") { "adb shell $it" }
            root.put(label(getString(R.string.perm_pc, commands), 13, R.color.text_dim), margin = 4)
        }
        val scroll = ScrollView(this)
        scroll.addView(root)
        show(scroll) { showApps() }
        onPermissionsScreen = true
        buttons.getChildAt(0).requestFocus()
    }

    private fun openSettings(action: String) {
        for (intent in listOf(Intent(action, Uri.parse("package:$packageName")), Intent(action))) {
            try {
                return startActivity(intent)
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        adbStatus = getString(R.string.perm_no_screen)
        showPermissions()
    }

    private fun grantWithAdb() {
        if (adbRunning) return
        adbRunning = true
        adbStatus = getString(R.string.perm_working)
        showPermissions()
        val adb = SelfAdb(File(filesDir, "adbkey"))
        val command = Permissions.shellCommands(this).joinToString("; ")
        thread {
            val result = runCatching { adb.shell(command) }
            runOnUiThread { onAdbResult(result) }
        }
    }

    private fun onAdbResult(result: Result<String>) {
        adbRunning = false
        val error = result.exceptionOrNull()
        adbStatus = when {
            Permissions.allGranted(this) -> getString(R.string.perm_done)
            error is SelfAdb.Unreachable -> getString(R.string.adb_unreachable)
            error is SelfAdb.NotAuthorized -> getString(R.string.adb_not_authorized)
            error is SelfAdb.TlsOnly -> getString(R.string.adb_tls)
            error is IOException -> getString(R.string.adb_failed, error.message ?: error.javaClass.simpleName)
            error != null -> throw error
            else -> getString(R.string.perm_not_applied, result.getOrDefault(""))
        }
        MonitorService.start(this)
        if (onPermissionsScreen && !isDestroyed) showPermissions()
    }

    private fun page(): LinearLayout = box(vertical = true, gravity = Gravity.START).apply {
        setPadding(u(48), u(27), u(48), u(20))
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    private companion object {
        const val TIME_STEP = 30
        const val DEFAULT_START = 21 * 60
        const val DEFAULT_END = 7 * 60
    }
}
