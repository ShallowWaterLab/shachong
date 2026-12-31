package app.suishen.shachong

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* 语音输入的界面：输入栏里的麦克风、输入栏上方的状态条、设置页。流程在 VoiceCore.kt。 */

/** 小麦克风；正在录这个会话时变成停止方块。自己画，颜色跟着主题走。 */
@Composable
fun MicButton(vm: AppModel, color: Color) {
    val act = LocalContext.current as? MainActivity
    val focus = LocalFocusManager.current
    val v = vm.voice
    val mine = v.target == vm.draftKey
    val rec = mine && v.phase == VoicePhase.Recording
    val waiting = mine && v.phase == VoicePhase.Finishing
    val red = MaterialTheme.colorScheme.error
    Canvas(Modifier.semantics { contentDescription = if (rec) "停止录音" else "语音输入" }
        .clickable(enabled = !waiting) { focus.clearFocus(); vm.tapMic(act) }.padding(horizontal = 9.dp, vertical = 6.dp).size(20.dp)) {
        val w = size.width
        if (rec) { drawRoundRect(red, Offset(w * .1f, w * .1f), Size(w * .8f, w * .8f), CornerRadius(w * .15f)); return@Canvas }
        val c = if (waiting) color.copy(alpha = 0.35f) else color
        val s = Stroke(w * .09f, cap = StrokeCap.Round)
        drawRoundRect(c, Offset(w * .33f, 0f), Size(w * .34f, w * .6f), CornerRadius(w * .17f))
        drawArc(c, 0f, 180f, false, Offset(w * .17f, w * .1f), Size(w * .66f, w * .66f), style = s)
        drawLine(c, Offset(w * .5f, w * .78f), Offset(w * .5f, w * .96f), w * .09f, StrokeCap.Round)
        drawLine(c, Offset(w * .3f, w * .96f), Offset(w * .7f, w * .96f), w * .09f, StrokeCap.Round)
    }
}

/** 主题输入栏里麦克风的颜色：底色是什么就配看得清的。 */
fun micColor(sk: Skin): Color = if (sk.style == UiStyle.Win95) Color.Black else sk.p.ink

/** 输入栏上方的状态条：正在听、正在转写、倒计时、出错。sk 为 null 用系统样式。 */
@Composable
fun VoiceStrip(vm: AppModel, sk: Skin?) {
    val v = vm.voice
    if (v.phase == VoicePhase.Idle || v.target != vm.draftKey) return
    val cs = MaterialTheme.colorScheme
    val ink = sk?.onPanel() ?: cs.onSurface
    val dim = if (sk == null) cs.onSurfaceVariant else if (sk.style == UiStyle.Win95) Color(0xFF404040) else sk.p.dim
    val link = when { sk == null -> cs.primary; sk.style == UiStyle.Win95 -> Color(0xFF000080); sk.style == UiStyle.Brutal || sk.style == UiStyle.Rpg -> ink; else -> sk.p.acc }
    val err = sk?.danger() ?: cs.error
    fun t(size: TextUnit, c: Color, w: FontWeight? = null): TextStyle = sk?.text(size, c, w) ?: TextStyle(fontSize = size, color = c, fontWeight = w, lineHeight = size * 1.5f)

    if (v.phase == VoicePhase.Recording) {   // 录音时别自动息屏，息屏等于退到后台，会停
        val view = LocalView.current
        DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    }
    val body: @Composable ColumnScope.() -> Unit = {
        @Composable fun Act(s: String, c: Color = link, f: () -> Unit) =
            Text(s, style = t(14.sp, c, FontWeight.Bold), modifier = Modifier.clickable(onClick = f).padding(horizontal = 8.dp, vertical = 6.dp))
        val clock = "%d:%02d".format(v.seconds / 60, v.seconds % 60)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when (v.phase) {
                VoicePhase.Recording -> "● 正在听  $clock"
                VoicePhase.Finishing -> "正在转写…"
                VoicePhase.Countdown -> "${v.left} 秒后发送"
                else -> v.error?.text ?: ""
            }, style = t(14.sp, if (v.phase == VoicePhase.Recording || v.phase == VoicePhase.Failed) err else ink, FontWeight.Bold), modifier = Modifier.weight(1f))
            when (v.phase) {
                VoicePhase.Recording -> { Act("取消") { v.cancel() }; Act("完成") { v.stop() } }
                VoicePhase.Finishing -> Act("取消") { v.cancel() }
                VoicePhase.Countdown -> Act("先不发") { v.cancel() }
                else -> {}
            }
        }
        if (v.lost && v.phase == VoicePhase.Recording) Text("和 Google 的连接断了，录音还在继续，说完点「完成」会重新转写", style = t(12.sp, dim))
        // 只显示最后一段，说得再长也不会挡住上面的对话
        if (v.text.isNotBlank()) Text(if (v.text.length > 120) "…" + v.text.takeLast(120) else v.text, style = t(14.sp, ink), modifier = Modifier.padding(top = 2.dp))
        if (v.phase == VoicePhase.Failed) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Act("丢弃", dim) { v.cancel() }
            if (v.text.isNotBlank()) Act("留下文字") { v.keepText() }
            if (v.error?.settings == true) Act("去设置") { vm.openVoiceSettings() }
            if (v.canRetry) Act("重试") { vm.retryVoice() }
        }
    }
    val m = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
    if (sk != null) SkinBox(sk, m, fill = menuFill(sk), content = body)
    else Surface(shape = RoundedCornerShape(12.dp), color = cs.surfaceVariant, modifier = m) { Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), content = body) }
}

val voiceSendModes = listOf("countdown" to "倒计时 3 秒后发送", "now" to "说完立即发送", "manual" to "不自动发送")

@Composable
fun VoiceSettingsScreen(vm: AppModel) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf("") }
    var model by remember(vm.voiceModel) { mutableStateOf(vm.voiceModel) }
    var words by remember(vm.voiceWords) { mutableStateOf(vm.voiceWords) }
    var advanced by remember { mutableStateOf(false) }
    PageScaffold("语音输入", { vm.closeVoiceSettings() }) {
        Hint("点输入框旁边的小麦克风说话，再点一下停止，语音会变成文字。手机直接连 Google 的 Gemini，不经过你的电脑；手机要能直接访问 Google。")
        SectionLabel("Gemini 密钥")
        Group {
            Column(Modifier.padding(12.dp)) {
                if (vm.voiceKeyTail.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已保存，末 4 位 ${vm.voiceKeyTail}", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.clearVoiceKey() }) { Text("清除", color = MaterialTheme.colorScheme.error) }
                }
                OutlinedTextField(key, { key = it.trim() }, label = { Text(if (vm.voiceKeyTail.isEmpty()) "粘贴密钥" else "换一个密钥") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
                if (vm.voiceTest.isNotEmpty()) Text(vm.voiceTest, fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) }
                            .onFailure { vm.toast = "没有能打开网页的 App" }
                    }) { Text("去获取密钥") }
                    TextButton(onClick = { vm.testVoiceKey(key) { key = "" } }, enabled = key.isNotEmpty() && !vm.voiceTesting) {
                        Text(if (vm.voiceTesting) "测试中…" else "测试并保存") }
                }
            }
        }
        Hint("密钥加密后只存在这部手机上，不会传到电脑，也不在连接二维码里。语音会传给 Google 处理，使用免费额度时，内容可能被 Google 用来改进产品。")

        SectionLabel("说完以后")
        Group {
            voiceSendModes.forEach { (k, label) ->
                Row(Modifier.fillMaxWidth().clickable { vm.changeVoiceSend(k) }.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = vm.voiceSend == k, onClick = { vm.changeVoiceSend(k) }); Text(label, fontSize = 16.sp)
                }
            }
        }
        Hint("以 ! 开头的内容会直接在电脑上执行，不管选哪种都不自动发送。离开会话页或切到别的 App，也不会发送，文字留在输入框里。")

        SectionLabel("常用词")
        Group {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(words, { words = it }, label = { Text("人名、项目名、专有名词，一行一个") }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth())
                if (words != vm.voiceWords) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { words = vm.voiceWords }) { Text("取消") }
                    TextButton(onClick = { vm.changeVoiceWords(words); vm.toast = "已保存" }) { Text("保存") }
                }
            }
        }
        Hint("说话时会把这些词提示给 Gemini，更容易听对。最多 1000 个。")

        SectionLabel("高级")
        Group {
            if (!advanced) NavRow("模型", vm.voiceModel) { advanced = true }
            else Column(Modifier.padding(12.dp)) {
                OutlinedTextField(model, { model = it.trim() }, label = { Text("模型名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.changeVoiceModel(VOICE_MODEL); model = VOICE_MODEL }) { Text("恢复默认") }
                    TextButton(onClick = { vm.changeVoiceModel(model); vm.toast = "已保存" }, enabled = model.isNotEmpty() && model != vm.voiceModel) { Text("保存") }
                }
            }
        }
    }
}
