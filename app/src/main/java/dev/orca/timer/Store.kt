package dev.orca.timer

import android.app.*
import android.content.*
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.SystemClock.elapsedRealtime
import android.provider.Settings
import android.util.AtomicFile
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class State(
    val timer: Timer,
    val alert: Boolean,
    val audio: String,
    val name: String,
    val rows: List<String>,
    val channel: String = "system",
    val plans: List<Plan> = emptyList(),
    val result: Completion? = null
)

private fun Plan.json() = JSONObject().put("id",id).put("name",name).put("down",down)
    .put("steps", JSONArray(steps.map {
        JSONObject().put("length",it.length).put("gap",it.gap)
            .put("countdown",it.countdown).put("voice",it.voice)
            .put("rule",it.rule.name).put("threshold",it.threshold)
    }))

private fun JSONObject.plan() = runCatching {
    val list = getJSONArray("steps")
    require(list.length() in 1..20)
    Plan(getString("name"),getBoolean("down"), List(list.length()) { i ->
        val s = list.getJSONObject(i)
        Step(s.getLong("length"),s.optLong("gap"),Rule.valueOf(s.getString("rule")),
            if (s.isNull("threshold")) null else s.getLong("threshold"),s.optInt("countdown"),
            s.optBoolean("voice")).normalized(getBoolean("down"))
    },optString("id")).also { require(it.problem() == null) }
}.getOrNull()

class TimerApp : Application() {
    val store by lazy { Store(this) }
}

class Store(private val ctx: Application) {
    companion object {
        fun get(context: Context) = (context.applicationContext as TimerApp).store
    }
    private val file = AtomicFile(File(ctx.filesDir, "timer.json"))
    private val boot get() = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private val alarms = ctx.getSystemService(AlarmManager::class.java)
    private val notifications = ctx.getSystemService(NotificationManager::class.java)
    private val pending = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, Reminder::class.java), PendingIntent.FLAG_IMMUTABLE)
    var state by mutableStateOf(read())
        private set
    val draft = mutableStateOf(state.result?.plan ?: state.timer.plan)
    val editing = mutableStateOf<Plan?>(null)
    var warning by mutableStateOf("")
        private set
    fun exact() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun allowed() = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(state.channel)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun read(): State {
        val j = runCatching { JSONObject(String(file.readFully(), Charsets.UTF_8)) }
            .getOrElse { JSONObject(ctx.assets.open("defaults.json").bufferedReader().use { it.readText() }) }
        val legacy = Timer(j.getBoolean("down"), j.optLong("target"),
            Phase.valueOf(j.optString("phase","IDLE")), j.optLong("elapsed"),
            j.optLong("anchor"),j.optBoolean("notified"))
        val t = j.optJSONObject("plan")?.plan()?.let {
            legacy.copy(plan = it, handled = j.optLong("handled",-1), prompted = j.optBoolean("prompted",legacy.phase == Phase.FINISHED))
        } ?: legacy
        val plans = j.optJSONArray("plans") ?: JSONArray()
        val rows = j.getJSONArray("rows")
        val result = t.completion(System.currentTimeMillis()) ?: j.optJSONObject("result")?.plan()?.let {
            Completion(it,j.optLong("finishedAt"),j.optBoolean("answered"))
        }
        return State(if (t.phase == Phase.FINISHED) t.cancel() else if (j.optInt("boot") == boot || t.phase != Phase.RUNNING) t else t.cancel(),
            j.getBoolean("alert"), j.getString("audio"), j.getString("name"),
            List(rows.length()) { rows.getString(it) }, j.optString("channel","system"),
            (0 until plans.length()).mapNotNull { plans.optJSONObject(it)?.plan()?.let { plan ->
                if (plan.id.isEmpty()) plan.asNew(plan.name) else plan
            } }, result)
    }

    fun update(input: State) {
        val completed = input.timer.completion(System.currentTimeMillis())
        val next = when {
            completed != null -> input.copy(timer = input.timer.cancel(), result = completed)
            input.timer.phase != Phase.IDLE -> input.copy(result = null)
            else -> input
        }
        val t = next.timer
        val data = JSONObject().put("boot", boot).put("down", t.down).put("target", t.target)
            .put("phase", t.phase.name).put("elapsed", t.accumulated).put("anchor",t.anchor)
            .put("notified",t.notified).put("alert",next.alert).put("audio",next.audio)
            .put("channel",next.channel).put("name",next.name).put("rows",JSONArray(next.rows))
            .put("result",next.result?.plan?.json()).put("finishedAt",next.result?.date)
            .put("answered",next.result?.prompted)
            .put("plans",JSONArray(next.plans.map { it.json() }))
            .put("prompted",t.prompted).put("plan",t.plan.json()).put("handled",t.handled)
        try {
            val stream = file.startWrite()
            try {
                stream.write(data.toString().toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (e: Exception) {
            warning = "保存失败，请检查存储空间"
            return
        }
        state = next
        warning = ""
        schedule()
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val pulse = Runnable { tick(elapsedRealtime()) }
    private var player: android.media.MediaPlayer? = null

    private fun count(t: Timer, now: Long, number: Int) {
        val step = t.plan.steps[t.position(now).index]
        val name = if (step.voice) "count_$number" else "beep"
        val media = android.media.MediaPlayer()
        player?.release()
        player = media
        runCatching {
            media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            ctx.assets.openFd("$name.wav").use { media.setDataSource(it.fileDescriptor,it.startOffset,it.length) }
            media.setOnPreparedListener {
                val current = state.timer
                val at = elapsedRealtime()
                if (player === it && current.phase == Phase.RUNNING && current.anchor == t.anchor &&
                    current.elapsed(at) / 1000 == t.elapsed(now) / 1000) {
                    it.start()
                    android.util.Log.d("TimerCue", "start $name $number lag=${current.elapsed(at) % 1000}")
                }
            }
            media.setOnCompletionListener {
                android.util.Log.d("TimerCue", "complete $name $number")
                if (player === it) { player = null; it.release() }
            }
            media.prepareAsync()
        }.onFailure { media.release(); player = null; warning = "倒数声音不可用" }
    }

    fun schedule() {
        handler.removeCallbacks(pulse)
        if (!state.alert || state.timer.phase != Phase.RUNNING) {
            player?.release()
            player = null
        }
        alarms.cancel(pending)
        val t = state.timer
        if (!state.alert || t.phase != Phase.RUNNING) return
        val offset = listOfNotNull(t.next()?.time,t.nextCount()).minOrNull() ?: return
        val at = t.anchor + offset - t.accumulated
        if (t.nextCount() != null) handler.postDelayed(pulse,(at - elapsedRealtime()).coerceAtLeast(1))
        if (exact()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                return
            } catch (_: SecurityException) { /* 权限可能刚被撤销 */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
    }

    fun tick(now: Long) {
        val t = state.timer
        if (t.phase != Phase.RUNNING) return
        val settled = t.settle(now)
        if (settled === t) return
        update(state.copy(timer = settled))
        if (state.timer == settled && state.alert) t.countAt(now)?.let { count(t,now,it); return }
        if ((state.timer != settled && settled.phase != Phase.FINISHED) || !state.alert || !allowed() || settled.handled == t.handled) return
        val event = t.currentAlert(now) ?: return
        runCatching {
            val uri = if (state.audio.isBlank()) Settings.System.DEFAULT_NOTIFICATION_URI
                else Uri.parse(state.audio)
            val channel = NotificationChannel(state.channel, ctx.getString(R.string.app_name) + " · " + state.name.ifBlank { "系统默认" },
                NotificationManager.IMPORTANCE_HIGH)
            channel.setSound(uri, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            notifications.createNotificationChannel(channel)
            val open = PendingIntent.getActivity(ctx,0,Intent(ctx,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
            notifications.notify(1, Notification.Builder(ctx,state.channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(ctx.getString(R.string.app_name) + " · 第 ${event.index+1} 段 · " + if (t.down) "倒计时提醒" else "正计时提醒")
                .setContentText(clock(t.plan.steps[event.index].length)).setContentIntent(open).setAutoCancel(true).build())
        }.onFailure { warning = "提醒失败，请检查通知设置和音频访问权限" }
    }

    fun sound(uri: Uri?, name: String) {
        val old = state
        if (uri?.toString().orEmpty() == old.audio) return
        uri?.let { ctx.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        update(old.copy(audio = uri?.toString().orEmpty(), name = name,
            channel = if (uri == null) "system" else UUID.randomUUID().toString()))
        if (old.audio.isNotEmpty() && old.audio != state.audio) {
            notifications.deleteNotificationChannel(old.channel)
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old.audio),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}

class Reminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.get(context).tick(elapsedRealtime())
    }
}
