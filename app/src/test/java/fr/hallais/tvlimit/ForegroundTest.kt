package fr.hallais.tvlimit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundTest {
    private val state = Foreground.State()
    private fun resumed(p: String, c: String) = state.onEvent(1, p, c)
    private fun paused(p: String, c: String) = state.onEvent(2, p, c)

    @Test fun followsActivities() {
        resumed("home", "H")
        paused("home", "H"); resumed("yt", "A")
        paused("yt", "A"); resumed("yt", "B")
        assertEquals("yt", state.pkg)
        paused("yt", "A") // replayed event
        assertEquals("yt", state.pkg)
        paused("yt", "B")
        assertNull(state.pkg)
    }
}
