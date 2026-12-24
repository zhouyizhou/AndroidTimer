package dev.orca.timer

import android.content.Intent
import android.net.Uri
import android.os.*
import android.os.SystemClock.elapsedRealtime
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val store by lazy { Store.get(this) }
    private var revision by mutableIntStateOf(0)
    override fun onResume() {
        super.onResume()
        store.tick(elapsedRealtime())
        store.schedule()
        revision++
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF00695D))) {
                Surface(color = Color(0xFFF4F6F3), modifier = Modifier.fillMaxSize()) {
                    Screen(revision)
                }
            }
        }
    }

    @Composable
    private fun Screen(version: Int) {
        val state = store.state
        val t = state.timer
        val idle = t.phase == Phase.IDLE
        val running = t.phase == Phase.RUNNING
        val paused = t.phase == Phase.PAUSED
        var draft by store.draft
        fun change(timer: Timer) = store.update(store.state.copy(timer = timer))
        fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        val permission = rememberLauncherForActivityResult(RequestPermission()) { revision++ }
        val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null) runCatching {
                val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                contentResolver.openAssetFileDescriptor(uri,"r")?.use { } ?: error("读取失败")
                store.sound(uri, name ?: "本机音频")
            }.onFailure { message("无法长期读取此文件，请选择本机音频") }
        }
        val scroll = rememberScrollState()
        LaunchedEffect(idle) { scroll.scrollTo(0) }
        Column(Modifier.systemBarsPadding().imePadding().verticalScroll(scroll)
            .padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("时刻计时", style = MaterialTheme.typography.headlineMedium)
            if (idle) {
                Editor(scroll, draft, { draft = it }, state.plans, { store.update(state.copy(plans = it)) },
                    { draft = it; change(it.start(elapsedRealtime())) })
            } else {
                Display(t, version)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (running || paused) {
                        Button({
                            val at = elapsedRealtime()
                            store.tick(at)
                            val current = store.state.timer
                            change(if (paused) current.resume(at) else current.pause(at))
                        }) {
                            Text(if (paused) "继续" else "暂停")
                        }
                        OutlinedButton({ val at = elapsedRealtime(); store.tick(at); change(store.state.timer.stop(at)) }) { Text("停止") }
                    } else {
                        Button({
                            val date = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
                            val mode = if (t.down) "倒计时" else "正计时"
                            val row = "$date  $mode  " + clock(t.accumulated) +
                                if (t.target > 0) " / " + clock(t.target) else ""
                            store.update(state.copy(timer = t.cancel(), rows = state.rows.saveRecord(row)))
                        }, enabled = state.rows.size < 20) { Text("保存记录") }
                    }
                    TextButton({ change(t.cancel()) }) { Text(if (running || paused) "取消" else "放弃记录") }
                }
            }
            if (store.warning.isNotEmpty()) Text(store.warning, color = MaterialTheme.colorScheme.error)
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("声音提醒总开关", Modifier.weight(1f))
                Switch(state.alert, { store.update(state.copy(alert = it)) })
            }
            if (state.alert) {
                Text("提示音 · " + state.name.ifBlank { "系统默认通知音" })
                Row {
                    TextButton({ picker.launch(arrayOf("audio/*", "application/ogg")) }) { Text("选择本机音频") }
                    if (state.audio.isNotEmpty()) TextButton({ store.sound(null,"") }) { Text("恢复默认") }
                }
                if (!store.allowed()) {
                    Text("通知未开启，计时仍会继续。")
                    Row {
                        if (Build.VERSION.SDK_INT >= 33) TextButton({
                            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }) { Text("允许通知") }
                        TextButton({ startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE,packageName)) }) { Text("通知设置") }
                    }
                }
                if (!store.exact()) TextButton({
                    runCatching { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:$packageName"))) }.onFailure { message("请在系统设置中允许闹钟和提醒") }
                }) { Text("后台提醒可能延迟 · 开启精确闹钟") }
            }
            HorizontalDivider()
            Text("计时记录   ${state.rows.size} / 20", style = MaterialTheme.typography.titleMedium)
            if (state.rows.isEmpty()) Text("停止或倒计时结束后，可保存本次用时。")
            if (state.rows.size == 20) Text("记录已满，删除一条后可继续保存。")
            state.rows.forEachIndexed { index, row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row, Modifier.weight(1f),fontSize = 14.sp)
                    TextButton({ store.update(state.copy(rows = state.rows.filterIndexed { i,_ -> i != index })) }) {
                        Text("删除")
                    }
                }
            }
        }
    }

    @Composable
    private fun Display(t: Timer, version: Int) {
        var now by remember(t,version) { mutableLongStateOf(elapsedRealtime()) }
        LaunchedEffect(t,version) {
            while (t.phase == Phase.RUNNING && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                withFrameNanos { now = elapsedRealtime() }
                store.tick(now)
            }
        }
        val p = t.position(now)
        val status = when (t.phase) {
            Phase.PAUSED -> "已暂停"
            Phase.STOPPED -> "已停止"
            Phase.FINISHED -> "已完成"
            else -> if (t.notified) "已达目标 · 继续计时" else "进行中"
        }
        Surface(color = Color(0xFF123932), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val mode = if (p.waiting) "等待剩余" else if (t.down) "倒计时" else "正计时"
                Text("第 ${p.index+1} / ${t.plan.steps.size} 段 · $mode · $status", color = Color(0xFF9DE7CC))
                Text(precise(p.value), fontSize = 34.sp, fontFamily = FontFamily.Monospace, color = Color.White)
                if (t.target > 0) Text("总时长（含等待） " + clock(t.target), color = Color.White)
            }
        }
    }
}

@Composable
private fun Editor(scroll: ScrollState, plan: Plan, edit: (Plan) -> Unit, plans: List<Plan>,
                   save: (List<Plan>) -> Unit, start: (Plan) -> Unit) {
    val scope = rememberCoroutineScope()
    var original by rememberSaveable { mutableStateOf(plans.find { it.name == plan.name }?.name.orEmpty()) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val index = selected.coerceIn(plan.steps.indices)
    val step = plan.steps[index]
    fun replace(value: Step) = edit(plan.copy(steps = plan.steps.toMutableList().apply { set(index,value) }))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("正计时","倒计时").forEachIndexed { i, label ->
            FilterChip(plan.down == (i == 1), { edit(plan.copy(down = i == 1)) }, { Text(label) })
        }
        TextButton({ original = ""; edit(Plan(down = plan.down)); selected = 0 }) { Text("新建") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("第 ${index+1} / ${plan.steps.size} 段",Modifier.weight(1f))
        TextButton({ selected = index-1 },enabled = index > 0) { Text("上一段") }
        TextButton({ selected = index+1 },enabled = index < plan.steps.lastIndex) { Text("下一段") }
    }
    key(index,plan.down) {
        TimeField("段时长",step.length) { replace(step.copy(length = it)) }
        if (!plan.finite) Text("零为不限时，单段到达目标后继续走时。")
        if (index < plan.steps.lastIndex)
            TimeField("段后等待",step.gap) { replace(step.copy(gap = it)) }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Rule.entries.forEach { rule ->
                FilterChip(step.rule == rule, { replace(step.copy(rule = rule)) }, { Text(rule.label) })
            }
        }
        if (step.rule != Rule.OFF) {
            TimeField(if (plan.down) "剩余提醒" else "已用提醒",
                step.threshold ?: if (plan.down) 0 else step.length) { replace(step.copy(threshold = it)) }
            if (step.threshold != null) TextButton({ replace(step.copy(threshold = null)) }) { Text("恢复到时提醒") }
            else if (!plan.finite && step.length == 0L) Text("不限时请指定已用提醒时间，否则不提醒。")
        }
    }
    Row {
        OutlinedButton({
            selected = plan.steps.size
            edit(plan.copy(steps = plan.steps + Step()))
        },enabled = plan.steps.size < 20) { Text("添加段") }
        TextButton({
            val list = plan.steps.toMutableList()
            list.removeAt(index)
            list[list.lastIndex] = list.last().copy(gap = 0)
            selected = index.coerceAtMost(list.lastIndex)
            edit(plan.copy(steps = list))
        },enabled = plan.steps.size > 1) { Text("删除本段") }
    }
    val error = plan.problem()
    if (error != null) Text(error,color = MaterialTheme.colorScheme.error)
    Button({ start(plan) },Modifier.fillMaxWidth(),enabled = error == null) { Text("开始 · " + clock(plan.total)) }
    HorizontalDivider()

    val named = plan.copy(name = plan.name.trim())
    val existing = plans.indexOfFirst { it.name == original }
    val conflict = plans.any { it.name == named.name && it.name != original }
    OutlinedTextField(plan.name,{ edit(plan.copy(name = it.take(48))) },Modifier.fillMaxWidth(),
        label = { Text("方案名称") },singleLine = true)
    if (conflict) Text("名称已存在，请从列表修改或换名")
    OutlinedButton({
        save(if (existing < 0) plans + named else plans.toMutableList().apply { set(existing,named) })
        original = named.name
    },enabled = !conflict && named.name.isNotEmpty() && error == null) {
        Text(if (existing < 0) "保存方案" else "更新方案 · $original")
    }
    plans.forEach { item ->
        Text(item.name + " · " + (if (item.down) "倒计时" else "正计时") + " · ${item.steps.size} 段 · " + clock(item.total))
        Row {
            TextButton({ start(item) }) { Text("执行") }
            TextButton({ original = item.name; selected = 0; edit(item); scope.launch { scroll.scrollTo(0) } }) { Text("修改") }
            TextButton({
                save(plans - item)
                if (original == item.name) original = ""
            }) { Text("删除方案") }
        }
    }
}

@Composable
private fun TimeField(title: String, value: Long, save: (Long) -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(-1) }
    val units = listOf("时","分","秒")
    val fields = listOf(value/3600000,value/60000%60,value/1000%60)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f))
        units.forEachIndexed { i, unit ->
            TextButton({ page = i }) { Text(fields[i].toString().padStart(2,'0') + unit) }
        }
    }
    if (page >= 0) {
        val i = page
        val max = if (i == 0) 99 else 59
        var input by rememberSaveable(i) { mutableStateOf("") }
        val number = input.toIntOrNull() ?: 0
        Dialog(onDismissRequest = { page = -1 }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.systemBarsPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text("$title · 设置" + units[i], style = MaterialTheme.typography.headlineMedium)
                    Text(clock(value), fontSize = 28.sp, fontFamily = FontFamily.Monospace)
                    OutlinedTextField(input,{ if (it.length <= 2 && it.all { c -> c in '0'..'9' }) input = it },
                        label = { Text("0–$max · 当前 ${fields[i]}") },singleLine = true,
                        isError = number > max,keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            Row {
                        TextButton({
                            save(value + (number - fields[i]) * listOf(3600000,60000,1000)[i])
                            page = -1
                        },enabled = input.isNotEmpty() && number <= max) { Text("确定") }
                        TextButton({ page = -1 }) { Text("取消") }
                    }
                }
            }
        }
    }
}
