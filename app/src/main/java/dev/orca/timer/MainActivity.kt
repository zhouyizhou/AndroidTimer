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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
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
import androidx.compose.ui.platform.LocalDensity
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
        var panel by rememberSaveable { mutableStateOf("") }
        var newName by rememberSaveable { mutableStateOf("") }
        var editing by store.editing
        val result = state.result
        var selected by rememberSaveable { mutableIntStateOf(0) }
        fun start(plan: Plan) {
            draft = plan
            change(plan.copy(name = plan.name.trim()).start(elapsedRealtime()))
            panel = ""
        }
        Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState())
            .fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(getString(R.string.app_name), style = MaterialTheme.typography.titleLarge)
            if (idle) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("正计时","倒计时").forEachIndexed { i, label ->
                        FilterChip(draft.down == (i == 1), { draft = draft.copy(down = i == 1) }, { Text(label) })
                    }
                }
                val first = draft.steps.first()
                val label = when {
                    draft.steps.size > 1 -> "第 1 / ${draft.steps.size} 段 · 共 " + clock(draft.total)
                    !draft.down && first.length == 0L -> "不限时 · 设置目标"
                    else -> "轻点数字修改时长"
                }
                Column(Modifier.clickable { panel = "time" }.padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Digits(first.length)
                    if (first.length > 0 || !draft.down || draft.steps.size > 1)
                        Text(label,color = MaterialTheme.colorScheme.primary)
                }
                val problem = draft.problem()
                Button({
                    if (problem == null) start(draft)
                    else if (draft.steps.size == 1 && first.length == 0L) panel = "time"
                    else panel = "分段"
                },Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(if (problem == null) "开始" else if (draft.steps.size == 1 && first.length == 0L)
                        "设置时长" else "检查分段",fontSize = 18.sp)
                }
                TextButton({
                    draft = Plan(down = draft.down)
                    editing = null
                    selected = 0
                    newName = ""
                }) { Text("清空计时") }
                if (result != null) {
                    val plan = result.plan
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("已完成 " + clock(plan.total),Modifier.weight(1f))
                        TextButton({
                            val date = SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(Date(result.date))
                            val mode = if (plan.down) "倒计时" else "正计时"
                            val name = if (plan.name.isBlank()) "" else "[${plan.name}] "
                            val row = "$date  $mode  $name" + clock(plan.total) + " / " + clock(plan.total)
                            store.update(state.copy(result = null,rows = state.rows.saveRecord(row)))
                        },enabled = state.rows.size < 20) { Text("保存记录") }
                        TextButton({ store.update(state.copy(result = null)) }) { Text("忽略") }
                    }
                }
            } else {
                Display(t, version)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (running || paused) {
                        Button({
                            val at = elapsedRealtime()
                            store.tick(at)
                            val current = store.state.timer
                            change(if (paused) current.resume(at) else current.pause(at))
                        },Modifier.weight(1f)) {
                            Text(if (paused) "继续" else "暂停")
                        }
                        OutlinedButton({ val at = elapsedRealtime(); store.tick(at); change(store.state.timer.stop(at)) }) { Text("停止") }
                    } else {
                        Button({
                            val date = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
                            val mode = if (t.down) "倒计时" else "正计时"
                            val row = "$date  $mode  " + t.plan.name.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty() + " " + clock(t.accumulated) +
                                if (t.target > 0) " / " + clock(t.target) else ""
                            store.update(state.copy(timer = t.cancel(), rows = state.rows.saveRecord(row)))
                        }, enabled = state.rows.size < 20) { Text("保存记录") }
                    }
                    TextButton({ change(t.cancel()) }) { Text(if (running || paused) "取消" else "放弃记录") }
                }
            }
            if (store.warning.isNotEmpty()) {
                Text(store.warning,color = MaterialTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
                val items = if (idle) listOf("分段","方案","声音","历史") else listOf("声音","历史")
                items.forEach { item ->
                    TextButton({ panel = item },Modifier.weight(1f)) { Text(item) }
                }
            }
        }
        fun close() { panel = "" }
        if (result != null && !result.prompted) {
            fun answer(save: Boolean) {
                store.update(state.copy(result = result.copy(prompted = true)))
                newName = ""
                panel = if (save) "另存方案" else ""
            }
            AlertDialog(onDismissRequest = { answer(false) },title = { Text("保存本次计时方案？") },
                confirmButton = { TextButton({ answer(true) }) { Text("保存") } },
                dismissButton = { TextButton({ answer(false) }) { Text("不用") } })
            return
        }
        if (panel == "另存方案" && result != null) Panel(panel,::close) {
            val name = newName.trim()
            val duplicate = state.plans.any { it.name == name }
            OutlinedTextField(newName,{ newName = it.take(48) },label = { Text("方案名称") },singleLine = true)
            if (duplicate) Text("名称已存在")
            Button({
                val saved = result.plan.asNew(name)
                val record = if (result.plan.name.isBlank()) result.copy(plan = saved) else result
                store.update(state.copy(result = record,plans = state.plans + saved))
                draft = saved
                close()
            },enabled = name.isNotEmpty() && !duplicate) { Text("保存方案") }
        }
        when (panel) {
            "time" -> TimeEditor("段时长",draft.steps.first().length,::close, required = draft.finite) {
                draft = draft.copy(steps = listOf(draft.steps.first().copy(length = it).normalized(draft.down)) + draft.steps.drop(1))
            }
            "分段" -> Panel(panel,::close) {
                Stages(draft,{ draft = it },selected,{ selected = it })
                TextButton({ draft = Plan(down = draft.down); selected = 0 }) { Text("新建单段") }
            }
            "方案" -> Panel(panel,::close) {
                state.plans.forEach { item ->
                    Text(item.name,style = MaterialTheme.typography.titleMedium)
                    Text((if (item.down) "倒计时" else "正计时") + " · ${item.steps.size} 段 · " + clock(item.total))
                    Row {
                        Button({ start(item) }) { Text("开始") }
                        TextButton({ draft = item; selected = 0; close() }) { Text("载入") }
                        TextButton({
                            editing = item
                            selected = 0
                            panel = "编辑方案"
                        }) { Text("编辑") }
                        TextButton({
                            store.update(state.copy(plans = state.plans - item))
                            if (draft.id == item.id) draft = draft.copy(id = "",name = "")
                        }) { Text("删除") }
                    }
                    HorizontalDivider()
                }
                var title by rememberSaveable { mutableStateOf("") }
                val conflict = state.plans.any { it.name == title.trim() }
                OutlinedTextField(title,{ title = it.take(48) },Modifier.fillMaxWidth(),
                    label = { Text("新方案名称") },singleLine = true)
                if (conflict) Text("名称已存在")
                draft.problem()?.let { Text(it) }
                Button({
                    val saved = draft.asNew(title)
                    store.update(state.copy(plans = state.plans + saved))
                    draft = saved
                    close()
                },enabled = title.isNotBlank() && !conflict && draft.problem() == null) { Text("保存为新方案") }
            }
            "编辑方案" -> editing?.let { work ->
                fun leave() { editing = null; panel = "方案" }
                Panel(panel,::leave) {
                    val named = work.copy(name = work.name.trim())
                    val conflict = state.plans.any { it.id != named.id && it.name == named.name }
                    OutlinedTextField(work.name,{ editing = work.copy(name = it.take(48)) },
                        Modifier.fillMaxWidth(),label = { Text("方案名称") },singleLine = true)
                    if (conflict) Text("名称已存在")
                    Row {
                        Button({
                            store.update(state.copy(plans = state.plans.replacePlan(named)))
                            draft = named
                            leave()
                        },enabled = named.name.isNotBlank() && !conflict && named.problem() == null) { Text("保存修改") }
                        TextButton(::leave) { Text("取消") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("正计时","倒计时").forEachIndexed { i, label ->
                            FilterChip(work.down == (i == 1),{ editing = work.copy(down = i == 1) },{ Text(label) })
                        }
                    }
                    Stages(work,{ editing = it },selected,{ selected = it })
                }
            }
            "音频来源" -> Panel(panel,{ panel = "声音" }) {
                val credits = remember { assets.open("credits.txt").bufferedReader().use { it.readText() } }
                Text(credits)
            }
            "声音" -> Panel(panel,::close) {
                TextButton({ panel = "音频来源" }) { Text("倒数音频来源与许可") }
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
            }
            "历史" -> Panel(panel,::close) {
                Text("${state.rows.size} / 20", style = MaterialTheme.typography.titleMedium)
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
        val mode = if (p.waiting) "等待剩余" else if (t.down) "倒计时" else "正计时"
        Text("第 ${p.index+1} / ${t.plan.steps.size} 段 · $mode · $status")
        Digits(p.value)
    }
}

@Composable
private fun Digits(ms: Long) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 20.dp),contentAlignment = Alignment.Center) {
        val size = with(LocalDensity.current) { (maxWidth / (precise(ms).length * 0.63f)).coerceAtMost(76.dp).toSp() }
        Text(precise(ms),fontSize = size,fontFamily = FontFamily.Monospace,color = Color(0xFF123932),maxLines = 1)
    }
}

@Composable
private fun Panel(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                    TextButton(close) { Text("关闭") }
                }
                content()
            }
        }
    }
}

@Composable
private fun Stages(plan: Plan, edit: (Plan) -> Unit, selected: Int, select: (Int) -> Unit) {
    val index = selected.coerceIn(plan.steps.indices)
    val step = plan.steps[index]
    fun replace(value: Step) = edit(plan.copy(steps = plan.steps.toMutableList().apply { set(index,value.normalized(plan.down)) }))
    val scroll = rememberScrollState()
    val stride = with(LocalDensity.current) { 94.dp.roundToPx() }
    LaunchedEffect(index) { scroll.scrollTo((index - 1).coerceAtLeast(0) * stride) }
    Row(Modifier.horizontalScroll(scroll),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        plan.steps.indices.forEach { i ->
            FilterChip(index == i,{ select(i) },{ Text("第 ${i+1} 段") },Modifier.width(88.dp))
        }
    }
    var field by rememberSaveable(index) { mutableStateOf("") }
    fun time(label: String) { field = label }
    TextButton({ time("段时长") }) { Text("段时长    " + clock(step.length)) }
    if (index < plan.steps.lastIndex)
        TextButton({ time("段后等待") }) { Text("段后等待    " + clock(step.gap)) }
    if (step.gap >= 3000) {
        val assets = androidx.compose.ui.platform.LocalContext.current.assets
        val files = remember { assets.list("").orEmpty().toSet() }
        val beep = "beep.wav" in files
        val speech = (1..10).all { "count_$it.wav" in files }
        Text("等待倒数")
        if (!beep && !speech) Text("滴声和中文读秒暂不可用",style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            step.choices().forEach { seconds ->
                FilterChip(step.countdown == seconds,{ replace(step.copy(countdown = seconds, voice = speech && (!beep || step.voice))) },
                    { Text(if (seconds == 0) "关闭" else "$seconds 秒") }, enabled = seconds == 0 || beep || speech)
            }
        }
        if (step.countdown > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("滴声","中文读秒").forEachIndexed { i, label ->
                FilterChip(step.voice == (i == 1),{ replace(step.copy(voice = i == 1)) },{ Text(label) },enabled = if (i == 1) speech else beep)
            }
        }
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text("提醒 · " + step.rule.label + " ▾") }
        DropdownMenu(expanded,{ expanded = false }) {
            step.rules().forEach { rule ->
                DropdownMenuItem({ Text(rule.label) },{
                    replace(step.copy(rule = rule))
                    expanded = false
                })
            }
        }
    }
    val trigger = step.threshold ?: if (plan.down) 0L else step.length
    if (step.rule != Rule.OFF) {
        val label = if (plan.down) "剩余提醒" else "已用提醒"
        TextButton({ time(label) }) { Text(label + "    " + clock(trigger)) }
        if (step.threshold != null) TextButton({ replace(step.copy(threshold = null)) }) { Text("恢复到时提醒") }
    }
    if (field.isNotEmpty()) {
        val value = when (field) {
            "段时长" -> step.length
            "段后等待" -> step.gap
            else -> trigger
        }
        val limit = if (field.endsWith("提醒") && (plan.down || step.length > 0)) step.length else 359999000L
        TimeEditor(field,value,{ field = "" },limit,field == "段时长" && plan.finite) {
            replace(when (field) {
                "段时长" -> step.copy(length = it)
                "段后等待" -> step.copy(gap = it)
                else -> step.copy(threshold = it)
            })
        }
    }
    Row {
        OutlinedButton({
            select(plan.steps.size)
            edit(plan.copy(steps = plan.steps + Step()))
        },enabled = plan.steps.size < 20) { Text("添加段") }
        TextButton({
            val list = plan.steps.toMutableList()
            list.removeAt(index)
            list[list.lastIndex] = list.last().copy(gap = 0,countdown = 0)
            select(index.coerceAtMost(list.lastIndex))
            edit(plan.copy(steps = list))
        },enabled = plan.steps.size > 1) { Text("删除本段") }
    }
    plan.problem()?.let { Text(it,color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun TimeEditor(title: String, value: Long, close: () -> Unit, limit: Long = 359999000L,
                       required: Boolean = false, save: (Long) -> Unit) {
    var fields by rememberSaveable { mutableStateOf<List<String>>(listOf(value/3600000,value/60000%60,value/1000%60)
        .map { if (it == 0L) "" else it.toString() }) }
    fun total(list: List<String>): Long {
        val n = list.map { it.toIntOrNull() ?: 0 }
        return duration(n[0],n[1],n[2])
    }
    var warning by remember { mutableStateOf("") }
    Panel(title,close) {
        val focus = LocalFocusManager.current
        val valid = warning.isEmpty() && total(fields) <= limit && (!required || total(fields) > 0)
        fun commit() { if (valid) { save(total(fields)); close() } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("时","分","秒").forEachIndexed { i, unit ->
                OutlinedTextField(fields[i],{ input ->
                    val max = if (i == 0) 99 else 59
                    warning = ""
                    if (input.length <= 2 && input.all { it in '0'..'9' } && (input.toIntOrNull() ?: 0) <= max) {
                        val next = ArrayList(fields).apply { set(i,input) }
                        if (total(next) <= limit) fields = next else warning = "不能超过 " + clock(limit)
                    } else warning = "$unit 请输入 0–$max"
                },Modifier.weight(1f),label = { Text(unit) },placeholder = { Text("00") },singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
                        imeAction = if (i == 2) ImeAction.Done else ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) },
                        onDone = { commit() }))
            }
        }
        if (warning.isNotEmpty()) Text(warning,color = MaterialTheme.colorScheme.error)
        else if (!valid) Text("段时长必须大于零")
        Row {
            TextButton({ fields = listOf("","",""); warning = "" }) { Text("清空") }
            Button({ commit() },Modifier.weight(1f),enabled = valid) { Text("保存") }
        }
    }
}
