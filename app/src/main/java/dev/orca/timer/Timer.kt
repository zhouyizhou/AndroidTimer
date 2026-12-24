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

data class Timer(
    val down: Boolean = false,
    val target: Long = 0,
    val phase: Phase = Phase.IDLE,
    val accumulated: Long = 0,
    val anchor: Long = 0,
    val notified: Boolean = false
) {
    fun start(goal: Long, now: Long): Timer {
        require(phase == Phase.IDLE && goal >= 0 && (!down || goal > 0))
        return Timer(down, goal, Phase.RUNNING, anchor = now)
    }
    fun elapsed(now: Long): Long {
        val total = accumulated + if (phase == Phase.RUNNING) (now - anchor).coerceAtLeast(0) else 0L
        return if (down) total.coerceAtMost(target) else total
    }
    fun display(now: Long) = if (down) target - elapsed(now) + 999 else elapsed(now)
    fun due(now: Long) = phase == Phase.RUNNING && target > 0 && elapsed(now) >= target
    fun settle(now: Long) = when {
        !due(now) -> this
        down -> copy(phase = Phase.FINISHED, accumulated = target, notified = true)
        else -> copy(notified = true)
    }
    fun pause(now: Long) = if (phase == Phase.RUNNING && !(down && due(now)))
        settle(now).copy(phase = Phase.PAUSED, accumulated = elapsed(now)) else settle(now)
    fun resume(now: Long) = if (phase == Phase.PAUSED) copy(phase = Phase.RUNNING, anchor = now) else this
    fun stop(now: Long) = when {
        down && due(now) -> settle(now)
        phase == Phase.PAUSED || phase == Phase.RUNNING -> copy(phase = Phase.STOPPED, accumulated = elapsed(now))
        else -> this
    }
    fun cancel() = Timer(down)
}

fun List<String>.saveRecord(row: String): List<String> {
    require(size < 20)
    return listOf(row) + this
}
