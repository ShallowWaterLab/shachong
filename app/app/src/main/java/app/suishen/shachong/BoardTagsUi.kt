package app.suishen.shachong

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Agents' Bar 标签的界面：系统风格的标签栏、新增/编辑弹窗、删除和恢复的确认。
 * 规则都在 BoardTags.kt；主题风格的标签栏是 Themes.kt 的 SkinTabs。
 */

/** 气泡、终端、Claude 三种风格的标签栏。系统的 Tab 不支持长按，所以格子自己画。 */
@Composable
fun MaterialTabs(names: List<String>, selected: String, onLong: ((String) -> Unit)? = null, onAdd: (() -> Unit)? = null, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    @Composable fun Cell(name: String, color: Color, tap: Modifier) =
        Box(tap.height(48.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(name, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    ScrollableTabRow(selectedTabIndex = names.indexOf(selected).coerceAtLeast(0), edgePadding = 8.dp) {
        names.forEach { n -> Cell(n, if (n == selected) cs.primary else cs.onSurfaceVariant, Modifier.tapHold({ onSelect(n) }, onLong?.let { f -> { f(n) } })) }
        if (onAdd != null) Cell("＋", cs.primary, Modifier.clickable(onClickLabel = "新增标签", onClick = onAdd))
    }
}

/** 弹窗里用的颜色和字体：主题风格跟主题走，其余用系统配色。 */
private class DlgKit(val sk: Skin?, val ink: Color, val dim: Color, val link: Color, val err: Color, val on: Color, val onText: Color) {
    fun t(size: TextUnit, color: Color = ink, weight: FontWeight? = null): TextStyle =
        sk?.text(size, color, weight) ?: TextStyle(fontSize = size, color = color, fontWeight = weight, lineHeight = size * 1.5f)
}

@Composable
private fun dlgKit(sk: Skin?): DlgKit {
    val cs = MaterialTheme.colorScheme
    if (sk == null) return DlgKit(null, cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.error, cs.primary, cs.onPrimary)
    val ink = sk.onPanel()
    return when (sk.style) {
        UiStyle.Win95 -> DlgKit(sk, ink, Color(0xFF404040), Color(0xFF000080), sk.danger(), Color(0xFF000080), Color.White)
        UiStyle.Brutal -> DlgKit(sk, ink, sk.p.dim, ink, if (sk.dark) sk.p.a2 else Color(0xFFC2185B), sk.p.acc, Color(0xFF111111))
        UiStyle.Rpg -> DlgKit(sk, ink, sk.p.dim, ink, ink, sk.p.ink, sk.p.card)
        else -> DlgKit(sk, ink, sk.p.dim, sk.p.acc, sk.danger(), sk.p.acc, sk.p.onAcc)
    }
}

/** 可以选中、取消的小块。 */
@Composable
private fun Chip(k: DlgKit, label: String, on: Boolean, onClick: () -> Unit) {
    if (k.sk == null) {
        FilterChip(selected = on, onClick = onClick, label = { Text(label) }, leadingIcon = if (on) ({ Text("✓") }) else null)
        return
    }
    val shape = when (k.sk.style) {
        UiStyle.Glass, UiStyle.Clay -> RoundedCornerShape(16.dp)
        UiStyle.Dune -> CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp)
        UiStyle.Neon -> NeonCut
        else -> RectangleShape
    }
    Box(Modifier.clip(shape).background(if (on) k.on else Color.Transparent).border(if (k.sk.style == UiStyle.Brutal) 2.dp else 1.dp, if (on) k.on else k.dim, shape)
        .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp)) {
        Text((if (on) "✓ " else "") + label, style = k.t(13.sp, if (on) k.onText else k.ink, if (on) FontWeight.Bold else null))
    }
}

@Composable
private fun Link(k: DlgKit, label: String, enabled: Boolean = true, color: Color = k.link, onClick: () -> Unit) {
    Text(label, style = k.t(14.sp, color, FontWeight.Bold), modifier = Modifier.alpha(if (enabled) 1f else 0.35f)
        .clickable(enabled = enabled, onClick = onClick).padding(vertical = 9.dp))
}

/** 弹窗外框和按钮：主题风格用 SkinDialog，其余用系统的。 */
@Composable
private fun TagDialog(k: DlgKit, title: String, confirm: String, enabled: Boolean, danger: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit,
                      body: @Composable ColumnScope.() -> Unit) {
    if (k.sk != null) SkinDialog(k.sk, title, onDismiss, danger = danger) {
        body()
        SkinDialogButtons(k.sk, confirm, onConfirm, "取消", onDismiss, enabled = enabled, danger = danger)
    } else AlertDialog(onDismissRequest = onDismiss, title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), content = body) },
        confirmButton = { TextButton(onClick = onConfirm, enabled = enabled) {
            Text(confirm, color = if (danger && enabled) MaterialTheme.colorScheme.error else Color.Unspecified) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoardTagDialogs(vm: AppModel) {
    val d = vm.tagDraft ?: return
    val st = vm.board ?: return
    val k = dlgKit(if (vm.style.skinned) rememberSkin(vm.style) else null)
    val close = { vm.tagDraft = null }
    var confirming by remember(d.id) { mutableStateOf("") }   // "delete" / "reset"

    if (confirming == "delete") {
        TagDialog(k, "删除标签「${d.base.firstOrNull { it.id == d.id }?.name ?: ""}」？", "删除标签", true, true,
            { vm.changeBoardTags(BoardTags.delete(d)); close() }, { confirming = "" }) {
            Text("只删掉这个标签，不会删除任何任务。里面的任务在「全部」里照样看得到；没有归进别的标签的，会出现在「其他」里。\n\n只是暂时不想看到它的话，用「隐藏」就行。", style = k.t(14.sp))
        }
        return
    }
    if (confirming == "reset") {
        TagDialog(k, "恢复自动标签？", "恢复自动标签", true, true, { vm.changeBoardTags(null); close() }, { confirming = "" }) {
            Text("你自定义的 ${vm.boardTags?.size ?: 0} 个标签（包括隐藏的）会清掉，恢复不了，改回按项目自动列标签。不会删除任何任务。", style = k.t(14.sp))
        }
        return
    }

    // 从最新的草稿改起，不用这次重画时的旧值，连着快速操作也不会互相覆盖
    val edit = { f: (TagDraft) -> TagDraft -> vm.tagDraft = vm.tagDraft?.let(f) }
    val problem = BoardTags.problem(d)
    val untouched = d.id == null && d.name.isBlank() && d.projects.isEmpty() && d.cols.isEmpty()   // 刚打开的新增页不急着报错
    TagDialog(k, if (d.id == null) "新增标签" else "编辑标签", "保存", problem == null, false, {
        val id = "t:" + java.util.UUID.randomUUID().toString().take(8)
        vm.changeBoardTags(BoardTags.save(d, id))
        if (d.id == null && !d.hidden) vm.selectBoardTab(id)   // 新增完直接看它
        close()
    }, close) {
        @Composable fun Head(s: String) = Text(s, style = k.t(12.sp, k.dim), modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        val name = { v: String -> edit { it.copy(name = v) } }
        if (k.sk != null) SkinField(k.sk, d.name, name, "标签名")
        else OutlinedTextField(d.name, name, singleLine = true, label = { Text("标签名") }, modifier = Modifier.fillMaxWidth())

        val gap = Arrangement.spacedBy(8.dp)
        Head("项目（不选 = 全部项目）")
        val ps = BoardTags.projectChoices(st, d)
        if (ps.isEmpty()) Text("看板上现在没有项目", style = k.t(13.sp, k.dim))
        FlowRow(horizontalArrangement = gap, verticalArrangement = if (k.sk != null) gap else Arrangement.Top) {
            ps.forEach { p -> Chip(k, p, p in d.projects) { edit { it.copy(projects = if (p in it.projects) it.projects - p else it.projects + p) } } }
        }
        Head("状态（不选 = 全部状态）")
        FlowRow(horizontalArrangement = gap, verticalArrangement = if (k.sk != null) gap else Arrangement.Top) {
            BoardTags.colChoices(st, d).forEach { (key, label) ->
                Chip(k, label, key in d.cols) { edit { it.copy(cols = if (key in it.cols) it.cols - key else it.cols + key) } }
            }
        }
        if (d.projects.isNotEmpty() && d.cols.isNotEmpty()) Text("项目和状态都符合的任务才会出现", style = k.t(12.sp, k.dim), modifier = Modifier.padding(top = 6.dp))

        if (!d.hidden) {
            Head("位置：第 ${d.pos + 1} 个，共 ${d.slots} 个（「全部」固定在最前）")
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Link(k, "← 左移", d.pos > 0) { edit { it.copy(pos = it.pos - 1) } }
                Link(k, "右移 →", d.pos < d.slots - 1) { edit { it.copy(pos = it.pos + 1) } }
            }
        }
        if (d.id != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(top = 4.dp)) {
                Link(k, (if (d.hidden) "☑" else "☐") + " 隐藏这个标签") { edit { it.copy(hidden = !it.hidden) } }
                Link(k, "删除标签…", color = k.err) { confirming = "delete" }
            }
            if (d.hidden) Text("保存后不在标签栏显示，点末尾的「＋」可以找回来。", style = k.t(12.sp, k.dim))
        } else {
            val hid = vm.boardTags.orEmpty().filter { it.hidden }
            if (hid.isNotEmpty()) {
                Head("隐藏的标签（点一下放回标签栏）")
                FlowRow(horizontalArrangement = gap, verticalArrangement = if (k.sk != null) gap else Arrangement.Top) {
                    hid.forEach { h -> Chip(k, h.name, false) { vm.changeBoardTags(BoardTags.unhide(d.base, h.id)); close() } }
                }
            }
            if (vm.boardTags != null) Box(Modifier.padding(top = 6.dp)) { Link(k, "恢复自动标签…", color = k.err) { confirming = "reset" } }
        }
        if (problem != null && !untouched) Text(problem, style = k.t(13.sp, k.err), modifier = Modifier.padding(top = 6.dp))
    }
}
