package fr.hallais.tvlimit

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Daily period in which an app is blocked, in minutes since midnight. It may cross midnight (21:00 to 07:00). */
data class BlockedHours(val start: Int, val end: Int) {
    operator fun contains(minute: Int) =
        if (start < end) minute in start until end else minute >= start || minute < end
}

/** Passcode, per-app limits and today's usage. All durations are in milliseconds unless named otherwise. */
class Store(context: Context, private val now: () -> Long = System::currentTimeMillis) {

    private val config = context.getSharedPreferences("config", Context.MODE_PRIVATE)
    private val daily = context.getSharedPreferences("daily", Context.MODE_PRIVATE)

    // --- Passcode ---

    val hasCode get() = config.contains("codeHash")

    fun setCode(code: String) {
        require(isValidCode(code))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        config.edit().putString("codeSalt", salt).putString("codeHash", hash(salt, code)).apply()
    }

    /** Checks [code]. After [FREE_ATTEMPTS] failures every further one imposes a wait that doubles each time. */
    fun tryCode(code: String): Boolean {
        if (waitMs() > 0) return false
        val ok = config.getString("codeHash", null) == hash(config.getString("codeSalt", "")!!, code)
        val edit = config.edit()
        if (ok) {
            edit.remove("failures").remove("waitFrom").remove("waitFor")
        } else {
            val failures = config.getInt("failures", 0) + 1
            edit.putInt("failures", failures)
            if (failures >= FREE_ATTEMPTS) {
                val doublings = (failures - FREE_ATTEMPTS).coerceAtMost(5)
                edit.putLong("waitFrom", now()).putLong("waitFor", 30_000L shl doublings)
            }
        }
        edit.apply()
        return ok
    }

    /** Time left before another code may be tried, 0 if none. */
    fun waitMs(): Long {
        val duration = config.getLong("waitFor", 0)
        val elapsed = now() - config.getLong("waitFrom", 0)
        // A negative value means the clock was moved back: do not extend the wait beyond its duration.
        return (duration - elapsed.coerceAtLeast(0)).coerceAtLeast(0)
    }

    // --- Limits ---

    /** Minutes per day, [ALWAYS_LOCKED], or null when the app is not limited. */
    fun limit(pkg: String): Int? = config.getInt("limit:$pkg", -1).takeIf { it >= 0 }

    fun setLimit(pkg: String, minutes: Int?) {
        config.edit().apply {
            if (minutes == null) remove("limit:$pkg") else putInt("limit:$pkg", minutes)
        }.apply()
        daily.edit().remove(key("allow", pkg)).apply()
    }

    fun blockedHours(pkg: String): BlockedHours? =
        config.getInt("hours:$pkg", -1).takeIf { it >= 0 }?.let { BlockedHours(it / DAY_MINUTES, it % DAY_MINUTES) }

    fun setBlockedHours(pkg: String, hours: BlockedHours?) {
        config.edit().apply {
            remove("pass:$pkg")
            if (hours == null) remove("hours:$pkg") else putInt("hours:$pkg", hours.start * DAY_MINUTES + hours.end)
        }.apply()
    }

    /** The blocked hours of [pkg] if they apply right now and no extra time was given. */
    fun activeBlockedHours(pkg: String): BlockedHours? =
        blockedHours(pkg)?.takeIf { minuteOfDay() in it && now() >= config.getLong("pass:$pkg", 0) }

    /** Whether [pkg] has any rule: a daily limit, "always ask for the code" or blocked hours. */
    fun hasRules(pkg: String): Boolean = limit(pkg) != null || blockedHours(pkg) != null

    fun used(pkg: String): Long = daily.getLong(key("used", pkg), 0)

    fun addUsed(pkg: String, ms: Long) {
        if (daily.getString("day", null) != today()) prune()
        daily.edit().putString("day", today()).putLong(key("used", pkg), used(pkg) + ms).apply()
    }

    /**
     * Lets [pkg] run for [minutes] more. Null means until the blocked hours end if they apply now, and lifts the daily
     * limit until midnight. Extra time given outside the blocked hours does not carry over into them.
     */
    fun grant(pkg: String, minutes: Int?) {
        activeBlockedHours(pkg)?.let { hours ->
            val length = minutes ?: Math.floorMod(hours.end - minuteOfDay(), DAY_MINUTES)
            config.edit().putLong("pass:$pkg", now() + length * 60_000L).apply()
        }
        val until = if (minutes == null) Long.MAX_VALUE else used(pkg) + minutes * 60_000L
        daily.edit().putLong(key("allow", pkg), until).apply()
    }

    fun isBlocked(pkg: String): Boolean = activeBlockedHours(pkg) != null || isLimitReached(pkg)

    private fun isLimitReached(pkg: String): Boolean {
        val limit = limit(pkg) ?: return false
        return used(pkg) >= maxOf(limit * 60_000L, daily.getLong(key("allow", pkg), 0))
    }

    private fun minuteOfDay() = Calendar.getInstance().run {
        timeInMillis = now()
        get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
    }

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now()))

    private fun key(kind: String, pkg: String) = "${today()}|$kind|$pkg"

    /** Keeps a few days, so that moving the TV's date forward and back does not erase today's usage. */
    private fun prune() {
        val keys = daily.all.keys.filter { '|' in it }
        val keep = (keys.map { it.substringBefore('|') } + today()).distinct().sorted().takeLast(7).toSet() + today()
        daily.edit().apply { keys.filter { it.substringBefore('|') !in keep }.forEach(::remove) }.apply()
    }

    private fun hash(salt: String, code: String) =
        MessageDigest.getInstance("SHA-256").digest("$salt:$code".toByteArray()).toHex()

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(Locale.US, it) }

    companion object {
        const val CODE_LENGTH = 4
        const val CODE_CHARS = "0123456789AB"
        const val ALWAYS_LOCKED = 0
        const val FREE_ATTEMPTS = 5
        const val DAY_MINUTES = 24 * 60

        fun isValidCode(code: String) = code.length == CODE_LENGTH && code.all { it in CODE_CHARS }
    }
}
