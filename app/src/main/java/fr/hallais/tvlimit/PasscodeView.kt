package fr.hallais.tvlimit

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout

/** Passcode prompt with a 3 x 4 pad: 1-9, then A 0 B. Works with a remote's D-pad or number keys, touch or a keyboard. */
@SuppressLint("ViewConstructor")
class PasscodeView(
    context: Context,
    title: CharSequence,
    hint: CharSequence,
    onLeave: (() -> Unit)?,
    private val onCode: (PasscodeView, String) -> Unit,
) : LinearLayout(context) {

    private val typed = StringBuilder()
    private val titleLabel = context.label(title, 26, bold = true)
    private val hintLabel = context.label(hint, 15, R.color.text_dim)
    private val dots = context.label("", 26, R.color.accent, bold = true)
    private val keys = mutableMapOf<Char, View>()

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        put(context.logo(), context.u(64), context.u(64), margin = 2)
        put(titleLabel, margin = 2)
        put(hintLabel, margin = 2)
        put(dots, margin = 4)
        for (row in listOf("123", "456", "789", "A0B")) {
            val line = context.box(vertical = false)
            for (char in row) {
                val key = context.button(char.toString(), 24) { type(char) }
                key.setPadding(0, 0, 0, 0)
                keys[char] = key
                line.put(key, context.u(84), context.u(58), margin = 4)
            }
            put(line)
        }
        val footer = context.box(vertical = false)
        footer.put(context.button(context.getString(R.string.clear), 14) { reset() }, margin = 4)
        if (onLeave != null) {
            footer.put(context.button(context.getString(R.string.leave), 14) { onLeave() }, margin = 4)
        }
        put(footer, margin = 4)
        showDots()
    }

    fun focusPad() = keys.getValue('5').requestFocus()

    fun prompt(title: CharSequence, hint: CharSequence) {
        titleLabel.text = title
        showHint(hint, R.color.text_dim)
        reset()
    }

    fun error(message: CharSequence) {
        showHint(message, R.color.error)
        reset()
    }

    private fun showHint(text: CharSequence, color: Int) {
        hintLabel.text = text
        hintLabel.setTextColor(context.getColor(color))
    }

    /** Checks [code] against the stored passcode and shows why it was refused, if it was. */
    fun verify(store: Store, code: String): Boolean {
        if (store.tryCode(code)) return true
        val wait = store.waitMs()
        error(
            if (wait > 0) context.getString(R.string.code_wait, (wait + 999) / 1000)
            else context.getString(R.string.code_wrong)
        )
        return false
    }

    /** Removes the last character. Returns false if there was none. */
    fun backspace(): Boolean {
        if (typed.isEmpty()) return false
        typed.setLength(typed.length - 1)
        showDots()
        return true
    }

    private fun reset() {
        typed.setLength(0)
        showDots()
    }

    private fun type(char: Char) {
        if (typed.length >= Store.CODE_LENGTH) return
        typed.append(char)
        showDots()
        if (typed.length == Store.CODE_LENGTH) {
            // Let the last dot appear before reacting.
            postDelayed({ if (typed.length == Store.CODE_LENGTH) onCode(this, typed.toString()) }, 120)
        }
    }

    private fun showDots() {
        dots.text = (0 until Store.CODE_LENGTH).joinToString("  ") { if (it < typed.length) "●" else "○" }
    }

    /** Handles number, A, B and delete keys. The window's owner calls this, so it works wherever the focus is. */
    fun handleKey(event: KeyEvent): Boolean {
        val char = when (event.keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (event.keyCode - KeyEvent.KEYCODE_0)
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (event.keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            KeyEvent.KEYCODE_A -> 'A'
            KeyEvent.KEYCODE_B -> 'B'
            KeyEvent.KEYCODE_DEL -> null
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (char == null) backspace() else type(char)
        }
        return true
    }
}
