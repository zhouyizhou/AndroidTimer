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
        assertEquals("00:00:00.001", precise(t.display(2099)))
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

    @Test fun boundariesAndSleep() {
        val plan = Plan("run",true,listOf(Step(2000,3000),Step(1000),Step(4000)))
        val t = plan.start(100)
        assertEquals(Position(0,true,3000),t.position(2100))
        assertEquals(Position(1,false,1000),t.position(5100))
        assertEquals(Position(2,false,4000),t.position(6100))
        val paused = t.pause(2600)
        assertEquals(Position(0,true,2500),paused.position(90000))
        assertEquals(Position(1,false,1000),paused.resume(90000).position(92500))
        assertEquals(Phase.STOPPED,paused.stop(90000).phase)
        assertEquals(Phase.IDLE,paused.cancel().phase)
        assertEquals(Phase.FINISHED,t.settle(90000).phase)
        assertEquals(4000L,plan.copy(down=false).start(0).settle(12000).display(12000))
    }

    @Test fun validate() {
        assertNull(Plan(steps=List(20){ Step(1000) }).problem())
        for (steps in listOf(emptyList(),List(21){ Step(1000) },listOf(Step(),Step(1000)),
            listOf(Step(1000,1)),listOf(Step(1000,threshold=2000)),listOf(Step(1000,threshold=-1))))
            assertNotNull(Plan(steps=steps).problem())
    }

    @Test fun reminders() {
        val step = Step(12000,rule=Rule.SECOND,threshold=10000)
        val t = Plan(down=true,steps=listOf(step,Step(5000,threshold=5000))).start(0)
        assertEquals(Alert(0,2000),t.next())
        assertEquals(Alert(0,9000),t.settle(8501).next())
        assertEquals(Alert(0,8000),t.currentAlert(8501))
        assertNull(t.settle(8501).currentAlert(8502))
        assertEquals(Alert(0,12000),t.currentAlert(12010))
        assertNull(t.settle(12010).currentAlert(12011))
        val paused = t.pause(3000)
        assertEquals(Alert(0,4000),paused.resume(99000).next())
        assertNull(t.settle(12000).next())
        assertEquals(Alert(0,10000),Plan(steps=listOf(step)).start(0).next())
        assertNull(Plan(steps=listOf(step.copy(rule=Rule.OFF))).start(0).next())
        for (rule in listOf(Rule.MINUTE, Rule.HOUR)) {
            val unlimited = Plan(steps=listOf(Step(length=rule.period,rule=rule,threshold=0))).start(0)
            assertEquals(Alert(0,rule.period),unlimited.settle(0).next())
        }
    }

    @Test fun constrainedRules() {
        assertFalse(Rule.MINUTE in Step(59000).rules())
        assertTrue(Rule.MINUTE in Step(60000).rules())
        assertFalse(Rule.HOUR in Step(3599000).rules())
        assertTrue(Rule.HOUR in Step(3600000).rules())
        val s = Step(5000,4000,Rule.HOUR,9000,5).normalized(true)
        assertEquals(Step(5000,4000,Rule.ONCE,5000),s)
        assertEquals(listOf(0,3),s.choices())
        assertEquals(listOf(0,3,5,10),Step(gap=10000).choices())
    }

    @Test fun countdownPulse() {
        val t = Plan("session",true,listOf(Step(2000,5000,countdown=3),Step(2000))).start(100)
        assertEquals(4000L,t.nextCount())
        assertNull(t.countAt(4099))
        assertEquals(3,t.countAt(4100))
        val paused = t.pause(4321)
        assertNull(paused.countAt(6000))
        val resumed = paused.resume(10000)
        assertNull(resumed.countAt(10001))
        assertEquals(2,resumed.countAt(10779))
        assertEquals(1,resumed.countAt(11800))
        assertNull(resumed.countAt(12779))
        assertNull(resumed.cancel().countAt(11800))
        assertEquals("session",t.settle(99999).plan.name)
    }

    @Test fun countWindows() {
        for (seconds in listOf(3,5,10)) {
            var timer = Plan("series",true,listOf(
                Step(2000,10000,Rule.OFF,countdown=seconds), Step(2000))).start(0)
            val heard = mutableListOf<Int>()
            for (now in 0L..14000L step 25) {
                timer.countAt(now)?.let { heard.add(it) }
                timer = timer.settle(now)
                assertNull(timer.countAt(now))
            }
            assertEquals((seconds downTo 1).toList(),heard)
        }
    }

    @Test fun completionOnlyOnNaturalFinish() {
        for (plan in listOf(Plan("one",true,listOf(Step(1000))),
            Plan("two",false,listOf(Step(1000,3000,countdown=3),Step(1000))))) {
            val t = plan.start(100)
            assertNull(t.stop(500).completion(0))
            assertNull(t.cancel().completion(0))
            val done = t.settle(100000)
            val result = done.completion(123)!!
            assertEquals(plan,result.plan)
            assertFalse(result.prompted)
            assertEquals(Phase.IDLE,done.cancel().phase)
            assertEquals(123L,result.date)
        }
    }

    @Test fun renameUsesStableIdentity() {
        val a = Plan().asNew("A")
        val b = a.asNew("B")
        val plans = listOf(a,b)
        val renamed = plans.replacePlan(a.copy(name="C"))
        assertEquals(a.id,renamed.first().id)
        assertEquals("A",plans.first().name)
        assertEquals("C",renamed.first().name)
        assertEquals(b,renamed.last())
        assertTrue(runCatching { plans.replacePlan(a.copy(name="B")) }.isFailure)
    }
}
