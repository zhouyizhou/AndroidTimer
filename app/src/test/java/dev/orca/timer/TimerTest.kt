package dev.orca.timer

import org.junit.Assert.*
import org.junit.Test

class TimerTest {
    @Test fun fields() {
        assertEquals(3723000L, duration(1,2,3))
        assertEquals("99:59:59", clock(duration(99,59,59)))
        for (bad in listOf({duration(-1,0,0)}, {duration(0,60,0)}, {duration(0,0,60)}, {duration(100,0,0)}))
            assertTrue(runCatching(bad).isFailure)
    }
    @Test fun controls() {
        val paused = Timer().start(0,100).pause(600)
        assertEquals(500L, paused.elapsed(99999))
        val stopped = paused.resume(100000).stop(101000)
        assertEquals(1500L, stopped.elapsed(200000))
        assertEquals(Phase.STOPPED, stopped.phase)
        assertEquals(Timer(), stopped.cancel())
    }
    @Test fun countdown() {
        assertTrue(runCatching { Timer(true).start(0,0) }.isFailure)
        val t = Timer(true).start(2000,100)
        assertEquals("00:00:01", clock(t.display(2099)))
        val end = t.settle(90000)
        assertEquals(Phase.FINISHED, end.phase)
        assertEquals(2000L, end.elapsed(90000))
        assertEquals("00:00:00", clock(end.display(90000)))
    }
    @Test fun optionalGoal() {
        assertFalse(Timer().start(0,0).due(999999))
        val t = Timer().start(5000,0).settle(8000)
        assertTrue(t.notified)
        assertEquals(9000L,t.elapsed(9000))
    }
    @Test fun limit() {
        val full = (1..20).fold(emptyList<String>()) { rows, i -> rows.saveRecord("$i") }
        assertTrue(runCatching { full.saveRecord("21") }.isFailure)
        assertEquals("21",full.drop(1).saveRecord("21").first())
    }
}
