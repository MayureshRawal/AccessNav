package com.mayureshraval.accessnav.maint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintBookTest {
    private val t0 = 1_700_000_000_000L
    private val day = 86_400_000L

    private fun oil(s: MaintState) = s.reminders.first { it.id == MaintBook.OIL_ID }
    private fun on() = MaintState(MaintBook.defaults().map { it.copy(enabled = it.id == MaintBook.OIL_ID) })

    @Test fun defaultsAreOffAndDontCount() {
        var s = MaintBook.onOdo(MaintState(), 3_000, t0)
        s = MaintBook.onOdo(s, 9_000, t0)
        assertNull(oil(s).lastKm)
        assertTrue(MaintBook.check(s, t0, 50).second.isEmpty())
    }

    @Test fun turningOnCountsFromThatOdo() {
        var s = MaintBook.onOdo(MaintState(), 3_000, t0)
        s = MaintBook.onOdo(s, 3_789, t0)
        val c = MaintBook.setEnabled(oil(s), true, 3_789, t0)
        assertEquals(3_789, c.lastKm)
        assertEquals(4_000, MaintBook.status(c, 3_789, t0, 50).leftKm)
        // Turned off and on again later: a fresh start, nothing carried over.
        val again = MaintBook.setEnabled(MaintBook.setEnabled(c, false, 4_000, t0), true, 4_100, t0)
        assertEquals(4_100, again.lastKm)
    }

    @Test fun lastDoneTypedWhileOffIsKept() {
        val typed = Reminder(MaintBook.OIL_ID, "Engine Oil Change", everyKm = 4_000, lastKm = 3_689, enabled = false)
        val c = MaintBook.setEnabled(typed, true, 3_789, t0)
        assertEquals(3_900, MaintBook.status(c, 3_789, t0, 50).leftKm)
    }

    @Test fun firstOdoStartsCounting() {
        val s = MaintBook.onOdo(on(), 12_000, t0)
        assertEquals(12_000, oil(s).lastKm)
        val (_, alerts) = MaintBook.check(s, t0, 50)
        assertTrue(alerts.isEmpty())
    }

    @Test fun soonThenDueOnceEach() {
        var s = MaintBook.onOdo(on(), 12_000, t0)
        s = MaintBook.onOdo(s, 15_949, t0)
        assertTrue(MaintBook.check(s, t0, 50).second.isEmpty())
        s = MaintBook.onOdo(s, 15_955, t0)
        var r = MaintBook.check(s, t0, 50)
        assertEquals(listOf(Kind.SOON), r.second.map { it.kind })
        s = r.first
        assertTrue(MaintBook.check(s, t0, 50).second.isEmpty())
        s = MaintBook.onOdo(s, 16_000, t0)
        r = MaintBook.check(s, t0, 50)
        assertEquals(listOf(Kind.DUE), r.second.map { it.kind })
        s = MaintBook.onOdo(r.first, 16_100, t0)
        assertTrue(MaintBook.check(s, t0, 50).second.isEmpty())
        val st = MaintBook.status(oil(s), 16_100, t0, 50)
        assertEquals("100 km Over", MaintBook.chip(oil(s), st))
    }

    @Test fun jumpPastDueSendsOnlyDue() {
        var s = MaintBook.onOdo(on(), 12_000, t0)
        s = MaintBook.onOdo(s, 16_800, t0)
        assertEquals(listOf(Kind.DUE), MaintBook.check(s, t0, 50).second.map { it.kind })
    }

    @Test fun snoozeRemindsAgainAfter100Km() {
        var s = MaintBook.onOdo(on(), 12_000, t0)
        s = MaintBook.check(MaintBook.onOdo(s, 16_010, t0), t0, 50).first
        val snoozed = MaintBook.snooze(oil(s), 16_010)!!
        s = s.copy(reminders = s.reminders.map { if (it.id == snoozed.id) snoozed else it })
        assertTrue(MaintBook.check(MaintBook.onOdo(s, 16_100, t0), t0, 50).second.isEmpty())
        val r = MaintBook.check(MaintBook.onOdo(s, 16_110, t0), t0, 50)
        assertEquals(listOf(Kind.DUE), r.second.map { it.kind })
        assertNull(oil(r.first).snoozeUntilKm)
    }

    @Test fun doneRestartsCount() {
        var s = MaintBook.onOdo(on(), 12_000, t0)
        s = MaintBook.check(MaintBook.onOdo(s, 16_020, t0), t0, 50).first
        val d = MaintBook.done(oil(s), 16_020, t0)
        assertEquals(0, d.stage)
        val st = MaintBook.status(d, 16_020, t0, 50)
        assertEquals(4_000, st.leftKm)
        assertEquals("4,000 km", MaintBook.chip(d, st))
    }

    @Test fun reminderWithoutIntervalNeverAlerts() {
        val noInterval = MaintState(listOf(Reminder(99, "Inspection", enabled = true)), 12_000)
        var s = MaintBook.onOdo(noInterval, 12_000, t0)
        s = MaintBook.onOdo(s, 99_000, t0 + 900 * day)
        val alerts = MaintBook.check(s, t0 + 900 * day, 50).second
        assertTrue(alerts.isEmpty())
    }

    @Test fun turnedOffSendsNothing() {
        var s = MaintBook.onOdo(on(), 12_000, t0)
        s = s.copy(reminders = s.reminders.map { MaintBook.setEnabled(it, false, 12_000, t0) })
        s = MaintBook.onOdo(s, 16_800, t0)
        assertTrue(MaintBook.check(s, t0, 50).second.isEmpty())
        assertEquals("Off", MaintBook.chip(oil(s), MaintBook.status(oil(s), 16_800, t0, 50)))
    }

    @Test fun monthsAloneComeDue() {
        val r = Reminder(9, "Coolant", everyMonths = 6, lastKm = 12_000, lastAt = t0)
        val s = MaintState(listOf(r), 12_100)
        assertTrue(MaintBook.check(s, t0 + 170 * day, 50).second.isEmpty())
        val soon = MaintBook.check(s, t0 + 178 * day, 50)
        assertEquals(listOf(Kind.SOON), soon.second.map { it.kind })
        val due = MaintBook.check(soon.first, t0 + 190 * day, 50)
        assertEquals(listOf(Kind.DUE), due.second.map { it.kind })
        assertEquals("Overdue", MaintBook.chip(r, MaintBook.status(r, 12_100, t0 + 190 * day, 50)))
    }
}
