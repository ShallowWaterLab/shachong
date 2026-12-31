package app.suishen.shachong

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* 各种风格共用的小部件：! 命令的输出、权限档位的选择。 */

/** 对话里 ! 命令：shell_cmd 是命令本身，shell_out 是输出。所有风格都用终端样子，一眼能和 Claude 的话分开。 */
@Composable
fun ShellRow(ev: Ev, accent: Color, modifier: Modifier = Modifier) {
    val mono = FontFamily.Monospace
    when (ev.type) {
        "shell_cmd" -> SelectionContainer(modifier) {
            Text("$ " + ev.text, fontFamily = mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = accent,
                modifier = Modifier.fillMaxWidth())
        }
        "shell_out" -> {
            var open by remember { mutableStateOf(false) }
            val lines = ev.text.lines()
            val long = lines.size > 15
            Column(modifier.fillMaxWidth().background(Color(0xFF15171A), RoundedCornerShape(8.dp))
                .clickable(enabled = long) { open = !open }.padding(10.dp)) {
                SelectionContainer {
                    Text(if (long && !open) lines.takeLast(15).joinToString("\n") else ev.text.ifEmpty { "（没有输出）" },
                        fontFamily = mono, fontSize = 11.sp, lineHeight = 15.sp,
                        color = if (ev.text.isEmpty()) Color(0xFF7A7F87) else Color(0xFFD8DADD))
                }
                val tail = buildList {
                    if (long) add(if (open) "点此收起" else "只显示最后 15 行，点此展开全部 ${lines.size} 行")
                    if (ev.code != null && ev.code != 0) add("退出码 ${ev.code}")
                }
                if (tail.isNotEmpty()) Text(tail.joinToString(" · "), fontSize = 10.sp, color = Color(0xFF9AA0A6),
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** 对话页顶栏下的权限档位，点开可以切换。 */
fun modeLine(vm: AppModel): String = if (vm.mode.isBlank()) "" else Modes.icon(vm.mode) + " " + Modes.label(vm.mode, vm.chatAgent) + " ▾"

@Composable
fun ModePickerDialog(vm: AppModel, onDismiss: () -> Unit) {
    if (vm.style.skinned) { SkinModePicker(vm, rememberSkin(vm.style), onDismiss); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("权限档位") },
        text = {
            Column {
                Modes.all.forEach { m ->
                    val ok = m in vm.modes
                    Row(Modifier.fillMaxWidth().clickable(enabled = ok) { vm.changeMode(m); onDismiss() }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = vm.mode == m, onClick = if (ok) ({ vm.changeMode(m); onDismiss() }) else null, enabled = ok)
                        Column(Modifier.weight(1f)) {
                            Text(Modes.icon(m) + " " + Modes.label(m, vm.chatAgent), fontSize = 16.sp,
                                color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (ok) Modes.desc(m, vm.chatAgent) else "这台电脑没有开放（要在电脑上的 settings.json 里打开）",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text("只对这个会话生效，立即生效。新会话用项目的默认档位。", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** 输入框以 ! 开头时，在上方提示一下。 */
@Composable
fun ShellHint(vm: AppModel, input: String, color: Color) {
    if (input.startsWith("!")) Text(
        if (vm.terminalAllowed) "⌨ 将直接在 ${vm.serverName} 上执行（项目目录里），不经过 ${vm.chatAgent}"
        else "⌨ 这台电脑没有开放终端，! 命令用不了",
        fontSize = 12.sp, color = color, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
}

// ---------------- 会话管理 ----------------

/** 长按会话后的菜单，以及改名、删除确认。两种列表页（Material 和各主题）共用。 */
@Composable
fun SessionDialogs(vm: AppModel) {
    if (vm.style.skinned) { SkinSessionDialogs(vm, rememberSkin(vm.style)); return }
    vm.actionTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { vm.actionTarget = null },
            title = { Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 18.sp) },
            text = {
                Column {
                    @Composable fun Item(icon: String, label: String, sub: String = "", danger: Boolean = false, act: () -> Unit) {
                        Row(Modifier.fillMaxWidth().clickable { vm.actionTarget = null; act() }.padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(icon, fontSize = 18.sp, modifier = Modifier.width(36.dp))
                            Column {
                                Text(label, fontSize = 16.sp, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Item("✏️", "改名") { vm.renaming = s }
                    if (s.archived) Item("📤", "恢复", "放回会话列表") { vm.archiveSession(s, false) }
                    else Item("📦", "归档", "从列表里隐藏，可以恢复") { vm.archiveSession(s, true) }
                    Item("🌿", "分叉", "复制成一个新会话，原会话不变") { vm.forkSession(s) }
                    Item("📄", "导出", "存成 Markdown 到 " + vm.saveDir.label) { vm.exportSession(s) }
                    Item("📋", "复制继续命令", "在电脑上用 ${vm.resumeTool} 接着聊") { vm.copyResume(s) }
                    Item("🗑️", "彻底删除", "删掉就找不回来了", danger = true) { vm.deleting = s }
                }
            },
            confirmButton = { TextButton(onClick = { vm.actionTarget = null }) { Text("取消") } }
        )
    }
    vm.renaming?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { vm.renaming = null },
            title = { Text("改名") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.renaming = null; vm.renameSession(s, name) }, enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton(onClick = { vm.renaming = null }) { Text("取消") } }
        )
    }
    vm.deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { vm.deleting = null },
            title = { Text("彻底删除这个会话？") },
            text = {
                Text("「${s.title}」\n\n会删除 ${vm.serverName} 上的会话记录，电脑上的 claude --resume 也找不到它，删掉就恢复不了。" +
                    "只是不想看到的话，用「归档」就行。" + if (s.busy) "\n\n这个会话还在运行，要先在对话里中断。" else "")
            },
            confirmButton = { TextButton(onClick = { vm.deleting = null; vm.deleteSession(s) }, enabled = !s.busy) {
                Text("彻底删除", color = if (s.busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { vm.deleting = null }) { Text("取消") } }
        )
    }
}

/** 列表上方的搜索框和「已归档」开关。颜色由调用方给，适配各主题。 */
@Composable
fun SessionSearchBar(vm: AppModel, ink: Color, dim: Color, accent: Color, line: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).border(1.dp, line, RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("🔍", fontSize = 13.sp, modifier = Modifier.padding(end = 6.dp))
            Box(Modifier.weight(1f)) {
                if (vm.search.isEmpty()) Text("搜索会话", fontSize = 14.sp, color = dim)
                androidx.compose.foundation.text.BasicTextField(vm.search, { vm.search = it }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = ink),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(accent), modifier = Modifier.fillMaxWidth())
            }
            if (vm.search.isNotEmpty()) Text("✕", fontSize = 14.sp, color = dim, modifier = Modifier.clickable { vm.search = "" }.padding(start = 6.dp))
        }
        Text(if (vm.showArchived) "← 返回列表" else "已归档", fontSize = 13.sp, color = accent,
            modifier = Modifier.clickable { vm.toggleArchived() }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp))
    }
    if (vm.showArchived) Text("正在看已归档的会话。长按可以恢复或删除。", fontSize = 12.sp, color = dim,
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
}
