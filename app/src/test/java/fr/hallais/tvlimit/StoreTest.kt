package fr.hallais.tvlimit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StoreTest {
    private var now = 1_800_000_000_000L
    private val store = Store(RuntimeEnvironment.getApplication()) { now }
    private val day = 24 * 3600_000L

    @Test fun codeUsesDigitsAndAB() {
        store.setCode("1A0B")
        assertTrue(store.tryCode("1A0B"))
        assertFalse(store.tryCode("1A0A"))
        assertFalse(Store.isValidCode("12C4"))
        assertFalse(Store.isValidCode("123"))
    }

    @Test fun repeatedFailuresImposeAWait() {
        store.setCode("1234")
        repeat(Store.FREE_ATTEMPTS) { assertFalse(store.tryCode("0000")) }
        assertEquals(30_000, store.waitMs())
        assertFalse("even the right code must wait", store.tryCode("1234"))
        now += 30_000
        assertFalse(store.tryCode("0000"))
        assertEquals(60_000, store.waitMs())
        now += 60_000
        assertTrue(store.tryCode("1234"))
        assertEquals(0, store.waitMs())
    }

    @Test fun blocksAtLimitThenGrantsExtraTime() {
        assertFalse(store.isBlocked("app"))
        store.setLimit("app", 30)
        store.addUsed("app", 30 * 60_000L - 1)
        assertFalse(store.isBlocked("app"))
        store.addUsed("app", 1)
        assertTrue(store.isBlocked("app"))
        store.grant("app", 15)
        assertFalse(store.isBlocked("app"))
        store.addUsed("app", 15 * 60_000L)
        assertTrue(store.isBlocked("app"))
        store.grant("app", null)
        store.addUsed("app", 5 * 3600_000L)
        assertFalse(store.isBlocked("app"))
        now += day
        assertEquals(0, store.used("app"))
        store.addUsed("app", 31 * 60_000L)
        assertTrue("the grant ends with the day", store.isBlocked("app"))
    }

    @Test fun limitsAreIndependentPerApp() {
        store.setLimit("netflix", 50)
        store.setLimit("youtube", 20)
        store.addUsed("netflix", 20 * 60_000L)
        store.addUsed("youtube", 20 * 60_000L)
        assertTrue(store.isBlocked("youtube"))
        assertFalse(store.isBlocked("netflix"))
        store.addUsed("netflix", 30 * 60_000L)
        assertTrue(store.isBlocked("netflix"))
        store.grant("netflix", 15)
        assertFalse(store.isBlocked("netflix"))
        assertTrue("extra time is for one app only", store.isBlocked("youtube"))
    }

    private fun at(day: Int, hour: Int, minute: Int = 0) {
        now = java.util.GregorianCalendar(2027, 0, day, hour, minute).timeInMillis
    }

    @Test fun blockedHoursCrossMidnightForOneAppOnly() {
        store.setBlockedHours("netflix", BlockedHours(21 * 60, 7 * 60))
        for ((hour, minute, blocked) in listOf(
            Triple(20, 59, false), Triple(21, 0, true), Triple(23, 59, true),
            Triple(0, 0, true), Triple(6, 59, true), Triple(7, 0, false), Triple(12, 0, false),
        )) {
            at(10, hour, minute)
            assertEquals("$hour:$minute", blocked, store.isBlocked("netflix"))
            assertFalse(store.isBlocked("youtube"))
        }
    }

    @Test fun blockedHoursWithinOneDay() {
        store.setBlockedHours("app", BlockedHours(8 * 60, 12 * 60))
        at(10, 7, 59); assertFalse(store.isBlocked("app"))
        at(10, 8); assertTrue(store.isBlocked("app"))
        at(10, 12); assertFalse(store.isBlocked("app"))
        store.setBlockedHours("app", null)
        at(10, 9); assertFalse(store.isBlocked("app"))
    }

    @Test fun extraTimeDuringBlockedHours() {
        store.setBlockedHours("app", BlockedHours(21 * 60, 7 * 60))
        at(10, 23, 50)
        store.grant("app", 30)
        at(11, 0, 19); assertFalse("continues past midnight", store.isBlocked("app"))
        at(11, 0, 20); assertTrue(store.isBlocked("app"))
        store.grant("app", null)
        at(11, 6, 59); assertFalse(store.isBlocked("app"))
        at(11, 21); assertTrue("the next evening is blocked again", store.isBlocked("app"))
    }

    @Test fun extraDailyTimeDoesNotLiftBlockedHours() {
        store.setLimit("app", 20)
        store.setBlockedHours("app", BlockedHours(21 * 60, 7 * 60))
        at(10, 20)
        store.addUsed("app", 20 * 60_000L)
        store.grant("app", null)
        assertFalse(store.isBlocked("app"))
        at(10, 21); assertTrue(store.isBlocked("app"))
    }

    @Test fun alwaysLockedNeedsAGrant() {
        store.setLimit("app", Store.ALWAYS_LOCKED)
        assertTrue(store.isBlocked("app"))
        store.grant("app", 15)
        assertFalse(store.isBlocked("app"))
        store.addUsed("app", 15 * 60_000L)
        assertTrue(store.isBlocked("app"))
    }

    @Test fun movingTheDateAndBackKeepsUsage() {
        store.addUsed("app", 1000)
        now += day
        store.addUsed("app", 5)
        now -= day
        store.addUsed("app", 1)
        assertEquals(1001, store.used("app"))
    }
}
