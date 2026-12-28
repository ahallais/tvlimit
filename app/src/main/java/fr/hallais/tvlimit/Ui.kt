package fr.hallais.tvlimit

import android.content.Context
import android.graphics.Typeface
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/**
 * Sizes are in 1/540th of the screen's short side, i.e. dp on a normal TV. Unlike dp this also stays readable on
 * large screens that report a low density, such as the Portal+.
 */
fun Context.u(units: Int): Int =
    resources.displayMetrics.run { units * minOf(widthPixels, heightPixels) / 540 }

fun Context.label(text: CharSequence, size: Int, color: Int = R.color.text, bold: Boolean = false) =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_PX, u(size).toFloat())
        setTextColor(context.getColor(color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.logo() = ImageView(this).apply { setImageResource(R.drawable.logo) }

fun Context.button(text: CharSequence, size: Int = 16, onClick: (View) -> Unit) =
    label(text, size).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.key_bg)
        setPadding(u(20), u(10), u(20), u(10))
        isFocusable = true
        isClickable = true
        setOnClickListener(onClick)
    }

fun Context.box(vertical: Boolean, gravity: Int = Gravity.CENTER) = LinearLayout(this).apply {
    orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    this.gravity = gravity
}

/** Adds [view] with a margin, in the same units as [u]. */
fun LinearLayout.put(view: View, w: Int = WRAP_CONTENT, h: Int = WRAP_CONTENT, margin: Int = 0, weight: Float = 0f) {
    addView(view, LinearLayout.LayoutParams(w, h, weight).apply { setMargins(context.u(margin)) })
}

private fun LinearLayout.LayoutParams.setMargins(all: Int) = setMargins(all, all, all, all)

/** Clock time in the TV's own 12 or 24 hour format. */
fun Context.formatTime(minuteOfDay: Int): String =
    DateFormat.getTimeFormat(this).format(Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
        set(Calendar.MINUTE, minuteOfDay % 60)
    }.time)

fun formatDuration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "$minutes min" else "%d h %02d".format(minutes / 60, minutes % 60)
}
