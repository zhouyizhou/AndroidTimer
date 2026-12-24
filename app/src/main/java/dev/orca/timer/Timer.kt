package dev.orca.timer

fun duration(h: Int, m: Int, s: Int): Long {
    require(h in 0..99 && m in 0..59 && s in 0..59)
    return (3600L * h + 60 * m + s) * 1000
}

fun clock(ms: Long): String {
    val sec = ms / 1000
    return "%02d:%02d:%02d".format(java.util.Locale.ROOT, sec / 3600, sec / 60 % 60, sec % 60)
}

enum class Phase { IDLE, RUNNING, PAUSED, STOPPED, FINISHED }

fun precise(ms: Long) = clock(ms) + "." + (ms % 1000).toString().padStart(3, '0')

enum class Rule(val label: String, val period: Long = 0) {
    OFF("关闭"), ONCE("一次"), SECOND("每秒",1000), MINUTE("每分",60000), HOUR("每小时",3600000)
}

data class Step(val length: Long = 0, val gap: Long = 0, val rule: Rule = Rule.ONCE,
                val threshold: Long? = null, val countdown: Int = 0, val voice: Boolean = false) {
    fun rules() = Rule.entries.filter { it.period <= 1000 || it.period <= length }
    fun choices() = listOf(0,3,5,10).filter { it * 1000L <= gap }
    fun normalized(down: Boolean) = copy(
        threshold = if (down || length > 0) threshold?.coerceIn(0,length) else threshold,
        rule = if (rule in rules()) rule else Rule.ONCE,
        countdown = countdown.takeIf { it in choices() } ?: 0
    )
    fun trigger(down: Boolean) = threshold?.let { if (down) length - it else it } ?: length
}

data class Plan(val name: String = "", val down: Boolean = false, val steps: List<Step> = listOf(Step()), val id: String = "") {
    val total get() = steps.sumOf { it.length + it.gap }
    val finite get() = down || steps.size > 1
    fun problem(): String? {
        if (steps.size !in 1..20 || steps.last().gap != 0L) return "段数或末段等待无效"
        steps.forEachIndexed { i, s ->
            if (s.rule !in s.rules() || s.countdown !in s.choices()) return "提醒间隔超过时长"
            if (s.length !in 0..359999000L || s.gap !in 0..359999000L || finite && s.length == 0L)
                return "第 ${i+1} 段需要有效时长"
            if (s.rule != Rule.OFF && s.threshold != null &&
                (s.threshold !in 0..359999000L || (finite || s.length > 0) && s.threshold > s.length))
                return "第 ${i+1} 段提醒时间超出范围"
        }
        return null
    }
    fun start(now: Long): Timer {
        require(problem() == null)
        return Timer(down, total, Phase.RUNNING, anchor = now, plan = this)
    }
}

data class Position(val index: Int, val waiting: Boolean, val value: Long)
data class Alert(val index: Int, val time: Long)

data class Timer(
    val down: Boolean = false,
    val target: Long = 0,
    val phase: Phase = Phase.IDLE,
    val accumulated: Long = 0,
    val anchor: Long = 0,
    val notified: Boolean = false,
    val plan: Plan = Plan(down = down, steps = listOf(Step(target))),
    val handled: Long = if (notified) target else -1,
    val prompted: Boolean = false
) {
    fun start(goal: Long, now: Long): Timer {
        require(phase == Phase.IDLE)
        return Plan(down = down, steps = listOf(Step(goal))).start(now)
    }
    fun elapsed(now: Long): Long {
        val total = accumulated + if (phase == Phase.RUNNING) (now - anchor).coerceAtLeast(0) else 0L
        return if (plan.finite) total.coerceAtMost(target) else total
    }
    fun position(now: Long): Position {
        var left = elapsed(now)
        plan.steps.forEachIndexed { i, step ->
            if (left < step.length || i == plan.steps.lastIndex)
                return Position(i, false, if (down) step.length - left else left)
            left -= step.length
            if (left < step.gap) return Position(i, true, step.gap - left)
            left -= step.gap
        }
        error("Empty plan")
    }
    fun display(now: Long) = position(now).value

    // Absolute offsets on the active timeline. Simultaneous boundaries share one watermark.
    fun next(after: Long = handled): Alert? {
        var start = 0L
        plan.steps.forEachIndexed { i, step ->
            val end = start + step.length
            if (step.rule != Rule.OFF && (step.length > 0 || step.threshold != null)) {
                val first = start + step.trigger(down)
                val period = step.rule.period
                if (first > after) return Alert(i,first)
                if (period > 0) {
                    val candidate = first + ((after - first) / period + 1) * period
                    if (candidate <= end || step.length == 0L) return Alert(i,candidate)
                }
            }
            start = end + step.gap
        }
        return null
    }

    fun nextCount(after: Long = handled): Long? {
        var end = 0L
        for (step in plan.steps) {
            end += step.length + step.gap
            if (step.countdown > 0 && after < end - 1000)
                return maxOf(end - step.countdown * 1000L, (after / 1000 + 1) * 1000)
        }
        return null
    }

    fun countAt(now: Long): Int? {
        if (phase != Phase.RUNNING) return null
        val pos = position(now)
        if (!pos.waiting) return null
        val n = ((pos.value + 999) / 1000).toInt()
        return n.takeIf { it in 1..plan.steps[pos.index].countdown && elapsed(now) / 1000 * 1000 > handled }
    }

    fun currentAlert(now: Long): Alert? {
        val time = elapsed(now)
        val first = next() ?: return null
        if (first.time > time) return null
        val pos = position(now)
        if (plan.steps[first.index].rule == Rule.ONCE && first.index == pos.index && !pos.waiting)
            return first
        val event = next(maxOf(handled, time - 1000)) ?: return null
        if (event.time > time) return null
        val boundary = position(anchor + event.time - accumulated)
        return event.takeIf { boundary.index == pos.index && boundary.waiting == pos.waiting }
    }

    fun due(now: Long) = phase == Phase.RUNNING && target > 0 && elapsed(now) >= target
    fun settle(now: Long): Timer {
        if (phase != Phase.RUNNING) return this
        val time = elapsed(now)
        val mark = if (nextCount()?.let { it <= time } == true || next()?.time?.let { it <= time } == true) time else handled
        return when {
            due(now) && plan.finite -> copy(phase = Phase.FINISHED, accumulated = target, notified = true, handled = mark)
            due(now) && !notified -> copy(notified = true, handled = mark)
            mark != handled -> copy(handled = mark)
            else -> this
        }
    }
    fun pause(now: Long) = settle(now).let {
        if (it.phase == Phase.RUNNING) it.copy(phase = Phase.PAUSED, accumulated = elapsed(now)) else it
    }
    fun resume(now: Long) = if (phase == Phase.PAUSED) copy(phase = Phase.RUNNING, anchor = now) else this
    fun stop(now: Long) = settle(now).let {
        if (it.phase in listOf(Phase.PAUSED,Phase.RUNNING))
            it.copy(phase = Phase.STOPPED, accumulated = elapsed(now)) else it
    }
    fun cancel() = Timer(down)
}

fun List<String>.saveRecord(row: String): List<String> {
    require(size < 20)
    return listOf(row) + this
}

data class Completion(val plan: Plan, val date: Long, val prompted: Boolean = false)

fun Timer.completion(date: Long): Completion? =
    if (phase == Phase.FINISHED) Completion(plan,date,prompted) else null

fun List<Plan>.replacePlan(plan: Plan): List<Plan> {
    require(plan.id.isNotBlank() && plan.name.isNotBlank() && plan.problem() == null)
    require(none { it.id != plan.id && it.name == plan.name })
    require(any { it.id == plan.id })
    return map { if (it.id == plan.id) plan else it }
}

fun Plan.asNew(name: String) = copy(name = name.trim(),id = java.util.UUID.randomUUID().toString())
