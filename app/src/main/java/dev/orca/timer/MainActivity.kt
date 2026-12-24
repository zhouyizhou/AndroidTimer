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
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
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
        var now by remember { mutableLongStateOf(elapsedRealtime()) }
        var hours by rememberSaveable { mutableStateOf("") }
        var minutes by rememberSaveable { mutableStateOf("") }
        var seconds by rememberSaveable { mutableStateOf("") }
        val valid = (minutes.toIntOrNull() ?: 0) < 60 && (seconds.toIntOrNull() ?: 0) < 60
        val goal = if (valid) duration(hours.toIntOrNull() ?: 0, minutes.toIntOrNull() ?: 0,
            seconds.toIntOrNull() ?: 0) else 0L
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
        LaunchedEffect(t, version) {
            do {
                now = elapsedRealtime()
                store.tick(now)
                delay(150)
            } while (running && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
        }
        Column(Modifier.systemBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("时刻计时", style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("正计时","倒计时").forEachIndexed { i, label ->
                    FilterChip(selected = t.down == (i == 1), enabled = idle, onClick = {
                        change(Timer(i == 1))
                    }, label = { Text(label) })
                }
            }
            Surface(color = Color(0xFF123932), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(when (t.phase) {
                        Phase.IDLE -> "准备就绪"
                        Phase.RUNNING -> if (t.notified) "已达目标 · 继续计时" else "计时中"
                        Phase.PAUSED -> "已暂停"
                        Phase.STOPPED -> "已停止"
                        Phase.FINISHED -> "倒计时结束"
                    }, color = Color(0xFF9DE7CC))
                    Text(clock(if (idle && t.down) goal else t.display(now)),
                        fontSize = 44.sp, fontFamily = FontFamily.Monospace, color = Color.White)
                    if (!idle && t.target > 0) Text("目标  " + clock(t.target), color = Color.White)
                }
            }
            if (idle) {
                Text(if (t.down) "倒计时时长" else "目标时间 · 全部留空或填零可不限时")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(hours, minutes, seconds).forEachIndexed { i, value ->
                        OutlinedTextField(value, { input ->
                            if (input.length <= 2 && input.all { it in '0'..'9' }) when (i) {
                                0 -> hours = input
                                1 -> minutes = input
                                else -> seconds = input
                            }
                        }, Modifier.weight(1f), singleLine = true, placeholder = { Text("00") },
                            label = { Text(listOf("时","分","秒")[i]) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
                if (!valid) Text("分、秒请输入 0–59", color = MaterialTheme.colorScheme.error)
                Button({
                    now = elapsedRealtime()
                    change(t.start(goal,now))
                }, Modifier.fillMaxWidth(), enabled = valid && (!t.down || goal > 0)) { Text("开始") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (running || paused) {
                        Button({ change(if (paused) t.resume(elapsedRealtime()) else t.pause(elapsedRealtime())) }) {
                            Text(if (paused) "继续" else "暂停")
                        }
                        OutlinedButton({ change(t.stop(elapsedRealtime())) }) { Text("停止") }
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
                Text("到时提醒", Modifier.weight(1f))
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
}
