package com.mayureshraval.accessnav.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeMarksTest {

    @Test fun roundTrip() {
        val m = CodeMarks().with(CodeMarks.status('2'), true).with(CodeMarks.message('X'), false)
        val back = CodeMarks.decode(m.encode())
        assertEquals(true, back[CodeMarks.status('2')])
        assertEquals(false, back[CodeMarks.message('X')])
        assertNull(back[CodeMarks.status('3')])
    }

    @Test fun clearing() {
        val m = CodeMarks().with("s2", true).with("s2", null)
        assertEquals("", m.encode())
        assertEquals("", m.summary())
    }

    @Test fun summaryNamesEachCode() {
        val s = CodeMarks().with("s3", true).with("mX", false).summary()
        assertTrue(s.contains("Nav status 3: shows something"))
        assertTrue(s.contains("Message app X: shows nothing"))
    }

    @Test fun badInputIgnored() {
        assertEquals("s2:Y", CodeMarks.decode("s2:Y,junk,:N,s4:?").encode())
    }
}
