package app.suishen.shachong

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/*
 * 设置：一级页按「连接 / 外观 / 安全 / 关于」分组，只放入口和最常用的操作；
 * 编辑连接、选风格、看公钥都在二级页。
 */

// ---------------- 小部件 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageScaffold(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {},
                         content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, actions = actions, navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 24.dp), content = content)
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))
}

/** 一组设置项的圆角卡片。 */
@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()) { Column(content = content) }
}

/** 点进二级页的一行。 */
@Composable
internal fun NavRow(title: String, value: String = "", sub: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value.isNotBlank()) Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("  ›", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
}

// ---------------- 一级页 ----------------

@Composable
fun SettingsScreen(vm: AppModel) {
    val back: (() -> Unit)? = if (vm.current?.valid == true) ({ vm.screen = Screen.Sessions }) else null
    PageScaffold("设置", back) {
        SectionLabel("连接")
        Group {
            vm.conns.forEach { c ->
                val on = c.id == vm.currentId
                Row(Modifier.fillMaxWidth().clickable { vm.switchConn(c.id) }.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = on, onClick = { vm.switchConn(c.id) })
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.title, fontSize = 16.sp, fontWeight = if (on) FontWeight.SemiBold else null,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (on) Text("  当前", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(c.address, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    TextButton(onClick = { vm.editingId = c.id; vm.screen = Screen.ConnEdit }) { Text("编辑") }
                }
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            }
            Row(Modifier.fillMaxWidth().clickable { vm.editingId = null; vm.screen = Screen.ConnEdit }
                .padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("＋  添加连接", fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text("扫码或手填", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (vm.status.isNotBlank()) Hint(vm.status)
        else if (vm.conns.isEmpty()) {
            Hint("还没有连接。先到「本机公钥」把公钥加到服务器上，再添加连接。")
            Group { NavRow("第一次用？先看看这是什么", sub = "随身沙虫能做什么、要准备什么") { vm.screen = Screen.Guide } }
        }

        if (vm.current != null) {
            SectionLabel("服务器")
            Group {
                val si = vm.serverInfo
                NavRow("服务器设置", value = if (si != null) "只读" else "",
                    sub = si?.let { "权限 " + (if (it.allowBypass) "可全部自动允许" else "需确认") + " · 终端" + (if (it.terminal) "已开放" else "未开放") }
                        ?: "查看 ${vm.serverName} 上的启动参数、权限和终端设置") {
                    vm.loadServerInfo(); vm.screen = Screen.ServerInfo
                }
            }
        }

        SectionLabel("外观")
        Group {
            NavRow("界面风格", vm.style.label) { vm.screen = Screen.StylePick }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("深浅色", fontSize = 16.sp, modifier = Modifier.weight(1f))
                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (k, label) ->
                    FilterChip(selected = vm.darkMode == k, onClick = { vm.changeDarkMode(k) }, label = { Text(label) },
                        modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        Hint("右上角「⋮」菜单里也能一键切换深浅色；想恢复跟随系统，回到这里选「跟随系统」。")

        SectionLabel("Agents' Bar")
        Group {
            var draft by remember(vm.boardUrl) { mutableStateOf(vm.boardUrl) }
            val changed = normalizeBoardUrl(draft) != vm.boardUrl
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(draft, { draft = it }, label = { Text("Agents' Bar 网页地址") }, singleLine = true,
                    placeholder = { Text("https://…/") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                if (changed) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { draft = vm.boardUrl }) { Text("取消") }
                    TextButton(onClick = { vm.changeBoardUrl(draft); vm.toast = if (draft.isBlank()) "已关闭 Agents' Bar" else "已保存，在右上角「⋮」里打开" }) { Text("保存") }
                }
            }
        }
        Hint("填了以后，会话列表和会话页右上角的「⋮」菜单里会出现「Agents' Bar」，按当前的界面风格显示。留空就不显示。")

        SectionLabel("语音输入")
        Group { NavRow("语音输入", if (vm.voiceKeyTail.isEmpty()) "未设置" else "已设置", sub = "点麦克风说话，自动变成文字。需要你自己的 Gemini 密钥") { vm.openVoiceSettings() } }

        SectionLabel("通知")
        Group {
            val ctx = LocalContext.current
            vm.resumeTick   // 从系统设置回来时刷新下面的状态
            val sysOk = Notify.allowed(ctx)
            Row(Modifier.fillMaxWidth().clickable {
                    val on = !vm.notifyOn; vm.changeNotify(on); if (on) (ctx as? MainActivity)?.requestNotif()
                }.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("回复完成时通知", fontSize = 16.sp)
                    Text(if (vm.notifyOn && !sysOk) "系统里还没允许随身沙虫发通知，点这里去开" else "带回复的开头；需要你确认操作时也会提醒",
                        fontSize = 12.sp, color = if (vm.notifyOn && !sysOk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = vm.notifyOn, onCheckedChange = { on -> vm.changeNotify(on); if (on) (ctx as? MainActivity)?.requestNotif() })
            }
            if (vm.notifyOn && !sysOk) {
                NavRow("去系统里允许通知") { (ctx as? MainActivity)?.requestNotif() }
            }
            NavRow("声音和振动", "跟随系统", sub = "铃声、振动、锁屏显示都在系统的通知设置里改") { Notify.openChannelSettings(ctx) }
            val free = Notify.batteryUnrestricted(ctx)
            NavRow("后台运行", if (free) "不受限制" else "可能被限制",
                sub = if (free) "息屏或切到别的 App，AI 干活期间也不会断开"
                      else "建议把随身沙虫设为「不优化」或「无限制」，不然长任务做到一半，连接可能被系统掐断") { Notify.openBatterySettings(ctx) }
        }
        Hint("AI 在电脑上运行，手机息屏或切走都不会让它停下。这里的通知只是让你知道它做完了。")

        SectionLabel("安全")
        Group { NavRow("本机公钥", sub = "加到服务器上，手机才能连接") { vm.screen = Screen.PubKey } }

        SectionLabel("关于")
        Group {
            NavRow("功能介绍", sub = "它是什么、怎么连上、能做什么") { vm.screen = Screen.Guide }
            NavRow("开发日志", sub = "每个版本带来了什么") { vm.screen = Screen.Changelog }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("随身沙虫", fontSize = 16.sp)
                    Text("在手机上指挥你电脑里的 AI", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("版本 ${vm.versionName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val u = vm.update
                val p = vm.updateProgress
                when {
                    p != null -> Text("下载中 ${(p * 100).toInt()}%", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                    u != null -> FilledTonalButton(onClick = { vm.installUpdate() }) { Text("更新到 ${u.versionName}") }
                    else -> TextButton(onClick = { vm.checkUpdate(manual = true) }) { Text("检查更新") }
                }
            }
        }
    }
}

// ---------------- 二级页：编辑连接 ----------------

@Composable
fun ConnEditScreen(vm: AppModel) {
    val orig = remember(vm.editingId) { vm.conns.firstOrNull { it.id == vm.editingId } }
    val base = orig ?: Conn()
    var name by remember(vm.editingId) { mutableStateOf(base.name) }
    var host by remember(vm.editingId) { mutableStateOf(base.host) }
    var user by remember(vm.editingId) { mutableStateOf(base.user) }
    var sshPort by remember(vm.editingId) { mutableStateOf(base.sshPort.toString()) }
    var remotePort by remember(vm.editingId) { mutableStateOf(base.remotePort.toString()) }
    var token by remember(vm.editingId) { mutableStateOf(base.token) }
    var askDelete by remember { mutableStateOf(false) }
    var knows by remember(vm.editingId) { mutableStateOf(orig != null && vm.knowsHost(orig.id)) }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
        val text = r.contents ?: return@rememberLauncherForActivityResult
        val info = SetupInfo.parse(text)
        if (info == null) { vm.toast = "这不是随身沙虫的连接二维码"; return@rememberLauncherForActivityResult }
        if (info.name.isNotBlank()) name = info.name
        host = info.host; user = info.user; sshPort = info.sshPort.toString()
        remotePort = info.remotePort.toString(); token = info.token
        vm.toast = "已填好，检查一下再保存"
    }
    val draft = base.copy(name = name.trim(), host = host.trim(), user = user.trim(),
        sshPort = sshPort.toIntOrNull() ?: 22, remotePort = remotePort.toIntOrNull() ?: 8846, token = token.trim())

    PageScaffold(orig?.title ?: "添加连接", { vm.screen = Screen.Settings }, actions = {
        if (orig != null) TextButton(onClick = { askDelete = true }) { Text("删除", color = MaterialTheme.colorScheme.error) }
    }) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = {
            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("扫描服务器生成的连接二维码").setBeepEnabled(false).setOrientationLocked(false))
        }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("📷  扫码填写") }
        Hint("二维码在电脑上运行 deploy/setup_qr.sh 生成，扫一下下面就全填好了。")

        SectionLabel("连接信息")
        Group {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（显示用）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(host, { host = it }, label = { Text("SSH 服务器地址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(user, { user = it }, label = { Text("用户") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(sshPort, { sshPort = it.filter(Char::isDigit).take(5) }, label = { Text("SSH 端口") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp))
                }
                OutlinedTextField(remotePort, { remotePort = it.filter(Char::isDigit).take(5) }, label = { Text("服务端口") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it.trim() }, label = { Text("配对令牌") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            }
        }

        Spacer(Modifier.height(16.dp))
        Button(onClick = { vm.saveConn(draft); vm.screen = Screen.Settings }, enabled = draft.valid,
            modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("保存并连接") }

        if (orig != null) {
            SectionLabel("服务器指纹")
            Group {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (knows) "已记住。指纹变了会拒绝连接。" else "还没记住，第一次连接时会记住。",
                        fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (knows) TextButton(onClick = { vm.forgetHost(orig.id); knows = false }) { Text("忘记") }
                }
            }
            Hint("服务器重装或换了机器后才需要忘记指纹。")
        }
    }

    if (askDelete && orig != null) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { Text("删除「${orig.title}」？") },
        text = { Text("会删掉这个连接的设置和记住的服务器指纹。服务器上的公钥不受影响，如果不再用，记得到服务器上删掉。") },
        confirmButton = { TextButton(onClick = { askDelete = false; vm.deleteConn(orig.id); vm.screen = Screen.Settings }) {
            Text("删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("取消") } }
    )
}

// ---------------- 二级页：服务器设置（只读） ----------------

@Composable
private fun KV(k: String, v: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(k, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(112.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(v, fontSize = if (mono) 12.sp else 14.sp, fontFamily = if (mono) FontFamily.Monospace else null)
        }
    }
}

private fun argsText(m: Map<String, String?>) =
    if (m.isEmpty()) "无" else m.entries.joinToString("\n") { (k, v) -> "--$k" + (v?.let { " $it" } ?: "") }

@Composable
fun ServerInfoScreen(vm: AppModel) {
    val si = vm.serverInfo
    PageScaffold("服务器设置", { vm.screen = Screen.Settings }, actions = {
        TextButton(onClick = { vm.loadServerInfo() }) { Text("刷新") }
    }) {
        Hint("这些是电脑上的设置，手机上只能看。要改的话，在电脑上编辑下面列出的文件，保存后立即生效，不用重启服务（已经开着的会话除外）。")
        if (si == null) {
            Hint(vm.serverInfoError.ifBlank { "读取中…" })
            return@PageScaffold
        }
        SectionLabel("这台电脑")
        Group {
            KV("名称", si.host)
            KV("运行用户", si.user)
            KV("Claude", si.claudeVersion)
            KV("Agent SDK", si.sdkVersion)
        }

        SectionLabel("权限与终端")
        Group {
            KV("全部自动允许", if (si.allowBypass) "允许（手机上可以选）" else "不允许")
            KV("终端", if (si.terminal) "开放（终端页和 ! 命令）" else "不开放")
            KV("默认档位", Modes.icon(si.defaultMode) + " " + Modes.label(si.defaultMode, "Claude"))
            if (si.terminal) {
                KV("终端 shell", si.shell, mono = true)
                KV("后台保留", "${si.terminalKeepMinutes} 分钟")
            }
            KV("空闲会话回收", "${si.idleMinutes} 分钟")
        }

        SectionLabel("启动参数（全局，只用于 Claude）")
        Group {
            KV("模型", si.model ?: "跟随 Claude 自己的设置")
            KV("其他参数", argsText(si.extraArgs), mono = true)
        }

        SectionLabel("项目")
        Group {
            si.projects.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                KV("智能体", p.agentName)
                KV("目录", p.path, mono = true)
                KV("默认档位", Modes.icon(p.mode) + " " + Modes.label(p.mode, p.agentName))
                if (p.agentName == "Claude") {
                    KV("模型", p.model ?: "跟随 Claude 自己的设置")
                    KV("实际参数", argsText(p.extraArgs), mono = true)
                } else KV("模型和审批", "跟随 ${p.agentName} 自己的设置")   // 上面的全局参数只对 Claude 有效
            }
        }
        Hint("“实际参数”是全局参数加上项目自己的参数合起来、真正传给 claude 命令的。允许全部自动允许时会自动加上 --allow-dangerously-skip-permissions，这样会话中途才能切到这一档。")

        SectionLabel("配置文件")
        Group {
            KV("设置", si.settingsFile + if (si.settingsExists) "" else "\n（还没有这个文件，全部用默认值）", mono = true)
            KV("项目列表", si.projectsFile, mono = true)
        }
    }
}

// ---------------- 二级页：界面风格 ----------------

@Composable
fun StylePickScreen(vm: AppModel) {
    PageScaffold("界面风格", { vm.screen = Screen.Settings }) {
        Hint("深浅色跟随系统。在对话页点「风格」也能依次切换。")
        StylePicker(vm.style) { vm.updateStyle(it) }
    }
}

// ---------------- 二级页：本机公钥 ----------------

@Composable
fun PubKeyScreen(vm: AppModel) {
    val ctx = LocalContext.current
    val key = remember { vm.publicKey() }
    PageScaffold("本机公钥", { vm.screen = Screen.Settings }) {
        Hint("这把钥匙在手机上生成，私钥不会离开手机。所有连接共用这一把公钥。")
        Group {
            SelectionContainer {
                Text(key, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(14.dp))
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("pubkey", key))
                vm.toast = "公钥已复制"
            }, modifier = Modifier.weight(1f)) { Text("复制") }
            OutlinedButton(onClick = {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, key)
                ctx.startActivity(Intent.createChooser(i, "发送公钥"))
            }, modifier = Modifier.weight(1f)) { Text("分享") }
        }
        SectionLabel("怎么加到服务器")
        Group {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("在电脑上运行（会把钥匙限制为只能转发服务端口、不能登录）：", fontSize = 13.sp)
                Text("直连：\ndeploy/add_phone_key.sh \"公钥\"", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text("经中转服务器：\ndeploy/add_phone_key.sh --via 别名 \"公钥\"", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

// ---------------- 相机扫码点链接进来时的确认 ----------------

@Composable
fun SetupConfirmDialog(vm: AppModel, info: SetupInfo) {
    val known = vm.isKnownSetup(info)
    AlertDialog(
        onDismissRequest = { vm.pendingSetup = null },
        title = { Text(if (known) "更新这个连接？" else "添加这个连接？") },
        text = {
            Text((if (info.name.isNotBlank()) "名称：${info.name}\n" else "") +
                "SSH：${info.user}@${info.host}:${info.sshPort}\n服务端口：${info.remotePort}\n配对令牌：已包含（不显示）" +
                if (known) "\n\n已经保存过同一个服务器，会用二维码里的设置更新它。" else "")
        },
        confirmButton = { Button(onClick = { vm.applySetup() }) { Text("保存并连接") } },
        dismissButton = { TextButton(onClick = { vm.pendingSetup = null }) { Text("取消") } }
    )
}
