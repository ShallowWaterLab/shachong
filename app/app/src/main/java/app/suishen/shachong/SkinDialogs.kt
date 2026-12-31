package app.suishen.shachong

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.DialogProperties

/*
 * 各主题自己的弹窗：长按会话的菜单、改名、删除确认、权限档位、下载文件。
 * 沙丘和玻璃从底部升起，其他的在屏幕中间；外框、菜单项、按钮、说法都按主题来。
 * 旧的三种风格（气泡、终端、Claude）仍用 Material 的弹窗，见 Extras.kt。
 */

/** 各主题里菜单的说法。 */
class Words(
    val rename: String = "改名", val archive: String = "归档", val archiveSub: String = "从列表里隐藏，可以恢复",
    val unarchive: String = "恢复", val unarchiveSub: String = "放回会话列表",
    val fork: String = "分叉", val forkSub: String = "复制成一个新会话，原会话不变",
    val export: String = "导出", val exportSub: String = "",
    val copy: String = "复制继续命令", val copySub: String = "",
    val delete: String = "彻底删除", val deleteSub: String = "删掉就找不回来了",
    val deleteTitle: String = "彻底删除这个会话？", val deleteBtn: String = "彻底删除",
    val cancel: String = "取消", val save: String = "保存", val renameTitle: String = "改名",
    val modeTitle: String = "权限档位", val close: String = "关闭",
    val search: String = "搜索会话", val archivedTab: String = "已归档", val backToList: String = "← 返回列表",
    val archivedHint: String = "正在看已归档的会话。长按可以恢复或删除。",
)

fun wordsFor(s: UiStyle): Words = when (s) {
    UiStyle.Rpg -> Words(rename = "重新命名存档", archive = "放入仓库", archiveSub = "从冒险日志里收起来",
        unarchive = "从仓库取出", unarchiveSub = "放回冒险日志", fork = "复制存档", forkSub = "从这里开一条新的路线",
        export = "抄录存档", exportSub = "写成卷轴存到手机", copy = "记下咒语", copySub = "回到电脑上念它就能继续",
        delete = "删除存档", deleteSub = "这个存档会永远消失", deleteTitle = "真的要删除这个存档吗？", deleteBtn = "是",
        cancel = "否", save = "决定", renameTitle = "给存档起个名字", modeTitle = "选择战术", close = "返回",
        search = "寻找存档", archivedTab = "仓库", backToList = "← 回到冒险日志", archivedHint = "这里是仓库。长按存档可以取出或删除。")
    UiStyle.Paper -> Words(rename = "更名", archive = "归入合订本", archiveSub = "从本期版面撤下，合订本里还能找到",
        unarchive = "重新刊登", unarchiveSub = "放回本期版面", fork = "另起一版", forkSub = "照这篇排一份新稿",
        export = "印出", exportSub = "印成 Markdown 存到手机", copy = "抄录续刊指令", copySub = "回编辑部（电脑）接着写",
        delete = "撤稿", deleteSub = "从档案里永久抽掉", deleteTitle = "撤稿声明", deleteBtn = "确认撤稿",
        renameTitle = "更名", modeTitle = "审稿制度",
        search = "检索旧闻", archivedTab = "合订本", backToList = "← 回到本期", archivedHint = "合订本。长按可以重新刊登或撤稿。")
    UiStyle.Ink -> Words(rename = "易名", archive = "收卷", archiveSub = "卷起来放好，随时可以再展开",
        unarchive = "展卷", unarchiveSub = "重新铺开", fork = "另誊一份", forkSub = "照原卷誊抄，原卷不动",
        export = "拓印", exportSub = "拓成 Markdown 存到手机", copy = "抄录续写之法", copySub = "回到电脑上接着写",
        delete = "焚稿", deleteSub = "付之一炬，再无此卷", deleteTitle = "焚此稿？", deleteBtn = "焚",
        cancel = "罢了", save = "定", renameTitle = "易名", modeTitle = "规矩", close = "合上",
        search = "寻卷", archivedTab = "已收之卷", backToList = "← 回到案头", archivedHint = "这些卷已收起。长按可以展卷或焚稿。")
    UiStyle.Win95 -> Words(rename = "重命名(M)", archive = "存档(A)", unarchive = "还原(R)", fork = "复制(C)",
        export = "导出(E)…", copy = "复制命令行(L)", delete = "删除(D)", deleteTitle = "确认文件删除", deleteBtn = "是(Y)",
        cancel = "否(N)", save = "确定", renameTitle = "重命名", modeTitle = "属性 - 权限", close = "确定",
        search = "查找(F)…", archivedTab = "存档文件夹", backToList = "← 向上(U)")
    UiStyle.Neon -> Words(deleteTitle = "!! PURGE SESSION?", deleteBtn = "PURGE", modeTitle = "SECURITY LEVEL")
    UiStyle.Hud -> Words(deleteTitle = "⚠ 不可逆操作：抹除会话日志", deleteBtn = "确认抹除", modeTitle = "授权等级", close = "关闭面板")
    UiStyle.Journal -> Words(deleteTitle = "把这页撕掉吗？", deleteBtn = "撕掉！", archive = "夹进抽屉", unarchive = "拿出来",
        renameTitle = "换个标题", modeTitle = "规则小卡")
    else -> Words()
}

internal fun Skin.danger(): Color = when (style) {
    UiStyle.Brutal -> Color(0xFF111111)
    UiStyle.Rpg -> p.ink
    UiStyle.Win95 -> Color(0xFF800000)
    UiStyle.Hud -> p.a2
    UiStyle.Neon, UiStyle.Ink, UiStyle.Swiss, UiStyle.Paper, UiStyle.Dune -> p.acc
    else -> if (dark) Color(0xFFFF6B6B) else Color(0xFFD93B3B)
}

internal fun Skin.onPanel(): Color = if (style == UiStyle.Win95 || style == UiStyle.Brutal && !dark) Color(0xFF111111) else p.ink

// ---------------- 外框 ----------------

/** 弹窗外框。danger 时换成删除确认的样子。 */
@Composable
fun SkinDialog(sk: Skin, title: String, onDismiss: () -> Unit, danger: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val p = sk.p
    val sheet = sk.style == UiStyle.Dune || sk.style == UiStyle.Glass
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // 底部面板：窗口贴住屏幕底边、高度随内容；其余主题：窗口铺满，内容居中
        val win = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            win?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                if (sheet) android.view.ViewGroup.LayoutParams.WRAP_CONTENT else android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            if (sheet) {
                win?.setGravity(android.view.Gravity.BOTTOM)
                @Suppress("DEPRECATION")   // 导航栏底色跟面板一致，免得底下露一条暗带
                win?.navigationBarColor = (if (sk.style == UiStyle.Dune) p.bg else if (sk.dark) Color(0xFF1B1830) else Color.White).toArgb()
            }
        }
        Box((if (sheet) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .systemBarsPadding().padding(horizontal = 22.dp)).imePadding(),
            contentAlignment = if (sheet) Alignment.BottomCenter else Alignment.Center) {
            val stop = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            val body: @Composable ColumnScope.() -> Unit = {
                Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), content = content)
            }
            when (sk.style) {
                UiStyle.Dune -> Column(stop.fillMaxWidth().background(p.bg).drawBehind {
                    drawRect(p.acc, Offset.Zero, Size(size.width, 1.dp.toPx()))
                    if (danger) { val step = 14.dp.toPx(); var x = -size.height
                        while (x < size.width) { drawLine(p.acc.copy(alpha = 0.07f), Offset(x, size.height), Offset(x + size.height, 0f), step / 2); x += step } }
                }.navigationBarsPadding().padding(horizontal = 22.dp, vertical = 18.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 3.dp).background(p.edge))
                    Text(title.uppercase(), style = sk.text(13.sp, if (danger) p.acc else p.ink, spacing = 4.sp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
                    body()
                }
                UiStyle.Glass -> Column(stop.fillMaxWidth().background(if (sk.dark) Color(0xF01B1830) else Color(0xF5FFFFFF), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .border(1.dp, p.edge, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).navigationBarsPadding().padding(20.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).background(p.dim, CircleShape))
                    Text(title, style = sk.text(17.sp, if (danger) sk.danger() else p.ink, FontWeight.SemiBold), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
                    body()
                }
                UiStyle.Paper -> Column(stop.widthIn(max = 380.dp).background(p.bg).border(1.dp, p.ink).padding(3.dp).border(1.dp, p.ink).padding(16.dp)) {
                    if (danger) Box(Modifier.fillMaxWidth().background(p.ink).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(title, style = sk.text(18.sp, p.bg, FontWeight.Black, 4.sp))
                    } else Text(title, style = sk.text(18.sp, p.ink, FontWeight.Black, italic = true), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterHorizontally))
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(1.dp).background(p.ink))
                    Box(Modifier.padding(top = 2.dp, bottom = 8.dp).fillMaxWidth().height(1.dp).background(p.ink))
                    body()
                }
                UiStyle.Brutal -> SkinBox(sk, stop.widthIn(max = 380.dp), fill = if (danger) p.a2 else p.card, pad = PaddingValues(16.dp)) {
                    Text(title, style = sk.text(if (danger) 26.sp else 19.sp, sk.onPanel(), FontWeight.Black), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 10.dp))
                    body()
                }
                UiStyle.Rpg -> Box(stop.widthIn(max = 380.dp).padding(top = 10.dp)) {
                    SkinBox(sk, Modifier.fillMaxWidth(), pad = PaddingValues(start = 12.dp, end = 12.dp, top = 18.dp, bottom = 12.dp)) { body() }
                    Text(title, style = sk.text(12.sp, p.card, FontWeight.Bold, 1.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp).offset(y = (-9).dp).background(p.ink).padding(horizontal = 8.dp, vertical = 1.dp))
                }
                UiStyle.Ink -> Column(stop.widthIn(max = 360.dp)) {   // 卷轴：上下两根轴
                    @Composable fun Rod() = Box(Modifier.fillMaxWidth().height(12.dp).background(
                        Brush.verticalGradient(listOf(Color(0xFF6B4A2E), Color(0xFF3A2616), Color(0xFF6B4A2E))), RoundedCornerShape(6.dp)))
                    Rod()
                    Column(Modifier.padding(horizontal = 10.dp).fillMaxWidth().background(p.card).padding(horizontal = 18.dp, vertical = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(title, style = sk.text(18.sp, p.ink, FontWeight.Bold, if (title.length <= 12) 5.sp else 0.5.sp),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (danger) Box(Modifier.padding(start = 8.dp).rotate(-12f).size(50.dp).border(3.dp, p.acc, RoundedCornerShape(4.dp)),
                                contentAlignment = Alignment.Center) { Text("焚", style = sk.text(26.sp, p.acc, FontWeight.Black)) }
                        }
                        Box(Modifier.padding(top = 8.dp, bottom = 8.dp).fillMaxWidth().height(1.dp)
                            .background(Brush.horizontalGradient(listOf(p.ink.copy(alpha = 0.6f), Color.Transparent))))
                        body()
                    }
                    Rod()
                }
                UiStyle.Win95 -> Column(stop.widthIn(max = 380.dp).background(p.card).bevel(true).padding(3.dp)) {
                    Row(Modifier.fillMaxWidth().background(W95Title).padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = sk.text(13.sp, Color.White, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Box(Modifier.size(20.dp).background(p.card).bevel(true).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                            Text("×", style = sk.text(12.sp, Color.Black, FontWeight.Bold))
                        }
                    }
                    Row(Modifier.padding(10.dp)) {
                        if (danger) Text("⚠️", fontSize = 28.sp, modifier = Modifier.padding(end = 10.dp))
                        Column(Modifier.weight(1f), content = { body() })
                    }
                }
                UiStyle.Neon -> Column(stop.widthIn(max = 380.dp).background(p.card, NeonCut).glow(NeonCut, if (danger) p.acc else p.edge).padding(16.dp)) {
                    Text(if (danger) "" else "> SYS.MENU_", style = sk.text(10.sp, p.edge, spacing = 2.sp))
                    Box {   // 删除时标题做故障错位
                        if (danger) {
                            Text(title, style = sk.text(18.sp, p.edge.copy(alpha = 0.7f), FontWeight.Bold), modifier = Modifier.offset(x = 2.dp, y = 1.dp))
                            Text(title, style = sk.text(18.sp, p.acc.copy(alpha = 0.7f), FontWeight.Bold), modifier = Modifier.offset(x = (-2).dp))
                        }
                        Text(title, style = sk.text(if (danger) 18.sp else 15.sp, p.ink, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.padding(top = 8.dp, bottom = 8.dp).fillMaxWidth().height(1.dp).background(NeonGrad))
                    body()
                }
                UiStyle.Journal -> Box(stop.widthIn(max = 360.dp).rotate(-1f)) {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp).background(p.card, TornShape).tape(p.a4).padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 28.dp)) {
                        Text(title, style = sk.text(19.sp, p.ink, FontWeight.Bold).copy(textDecoration = if (danger) TextDecoration.LineThrough else null),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp))
                        body()
                    }
                }
                UiStyle.Swiss -> Column(stop.widthIn(max = 400.dp).background(p.card)) {
                    Box(Modifier.fillMaxWidth().height(8.dp).background(p.acc))
                    Column(Modifier.padding(18.dp)) {
                        Text(if (danger) "删除。" else title, style = sk.text(if (danger) 40.sp else 22.sp, if (danger) p.acc else p.ink, FontWeight.Black, (-1).sp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (danger) Text(title, style = sk.text(13.sp, p.ink, FontWeight.Bold))
                        Box(Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth().height(2.dp).background(p.ink))
                        body()
                    }
                }
                UiStyle.Hud -> Column(stop.widthIn(max = 400.dp).background(if (sk.dark) Color(0xF2071420) else Color(0xF7F5FAFC)).border(1.dp, if (danger) p.a2 else p.edge)
                    .corners(if (danger) p.a2 else p.acc, 14.dp).padding(16.dp)) {
                    Text(if (danger) "◢ ALERT" else "◢ COMMAND PANEL", style = sk.text(10.sp, if (danger) p.a2 else p.acc, FontWeight.Bold, 2.sp))
                    Text(title, style = sk.text(15.sp, if (danger) p.a2 else p.ink, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                    if (danger) Box(Modifier.fillMaxWidth().height(8.dp).padding(bottom = 4.dp).drawBehind {
                        val step = 10.dp.toPx(); var x = -size.height
                        while (x < size.width) { drawLine(p.a2, Offset(x, size.height), Offset(x + size.height, 0f), step / 2.5f); x += step }
                    })
                    body()
                }
                UiStyle.Clay -> Column(stop.widthIn(max = 380.dp).padding(6.dp).clay(p.card, p.a2, p.a3, 32.dp, 8.dp)
                    .background(p.card, RoundedCornerShape(32.dp)).padding(22.dp)) {
                    Text(title, style = sk.text(18.sp, if (danger) p.a4 else p.ink, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 10.dp))
                    body()
                }
                else -> {}
            }
        }
    }
}

// ---------------- 菜单项 ----------------

class MenuEntry(val icon: String, val label: String, val sub: String = "", val danger: Boolean = false, val act: () -> Unit)

@Composable
fun SkinMenu(sk: Skin, items: List<MenuEntry>) {
    val p = sk.p
    var cursor by remember { mutableIntStateOf(0) }   // RPG 的 ▶ 光标
    items.forEachIndexed { i, it ->
        val src = remember { MutableInteractionSource() }
        val pressed by src.collectIsPressedAsState()
        if (pressed) cursor = i
        val click = Modifier.clickable(interactionSource = src, indication = null, onClick = it.act)
        val c = if (it.danger) sk.danger() else sk.onPanel()
        when (sk.style) {
            UiStyle.Paper -> Column(click.fillMaxWidth().padding(vertical = 7.dp)) {   // 目录：名称……页码
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(it.label, style = sk.text(16.sp, c, FontWeight.Bold))
                    Text(" " + "·".repeat(120), style = sk.text(14.sp, p.dim), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, modifier = Modifier.weight(1f))
                    Text(cnNum(i + 1), style = sk.text(14.sp, p.ink, FontWeight.Bold), modifier = Modifier.padding(start = 4.dp))
                }
                if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, p.dim, italic = true))
            }
            UiStyle.Brutal -> Box(click.fillMaxWidth().padding(bottom = 8.dp).padding(end = 4.dp, bottom = 4.dp)
                .hardShadow(Color(0xFF111111), if (pressed) 0.dp else 4.dp)
                .background(if (it.danger) Color.White else listOf(p.acc, p.a3, p.a4, p.a2)[i % 3]).border(3.dp, Color(0xFF111111))
                .padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text(it.icon + "  " + it.label, style = sk.text(15.sp, if (it.danger) p.a2 else Color(0xFF111111), FontWeight.Black))
            }
            UiStyle.Rpg -> Row(click.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (cursor == i) "▶" else " ", style = sk.text(14.sp, p.ink, FontWeight.Bold), modifier = Modifier.width(20.dp))
                Column {
                    Text(it.label, style = sk.text(14.sp, p.ink, FontWeight.Bold))
                    if (cursor == i && it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, p.dim))
                }
            }
            UiStyle.Glass -> Row(click.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(if (it.danger) Color(0x33FF5A5A) else p.card, CircleShape).border(1.dp, p.edge, CircleShape),
                    contentAlignment = Alignment.Center) { Text(it.icon, fontSize = 17.sp) }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(it.label, style = sk.text(15.sp, c, FontWeight.Medium))
                    if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, p.dim))
                }
            }
            UiStyle.Dune -> Column(click.fillMaxWidth()) {
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (it.danger) "◆" else "◇", style = sk.text(11.sp, if (it.danger) p.acc else p.dim), modifier = Modifier.width(22.dp))
                    Column {
                        Text(it.label, style = sk.text(14.sp, c, spacing = 2.sp))
                        if (it.sub.isNotBlank()) Text(it.sub.uppercase(), style = sk.text(10.sp, p.dim, spacing = 1.sp))
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.edge.copy(alpha = 0.5f)))
            }
            UiStyle.Win95 -> {
                if (it.danger) Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(2.dp).bevel(false))
                Row(click.fillMaxWidth().background(if (pressed) Color(0xFF000080) else Color.Transparent).padding(horizontal = 8.dp, vertical = 7.dp)) {
                    Text(it.icon, fontSize = 14.sp, modifier = Modifier.width(26.dp))
                    Text(it.label, style = sk.text(14.sp, if (pressed) Color.White else c))
                }
            }
            UiStyle.Neon -> Row(click.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("[%02d]".format(i + 1), style = sk.text(12.sp, if (it.danger) p.acc else p.edge, FontWeight.Bold), modifier = Modifier.width(48.dp))
                Column {
                    Text(it.label, style = sk.text(14.sp, if (it.danger) p.acc else p.ink, FontWeight.Bold))
                    if (it.sub.isNotBlank()) Text("// " + it.sub, style = sk.text(10.sp, p.dim))
                }
            }
            UiStyle.Journal -> Row(click.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (it.danger) "✗" else "☐", style = sk.text(17.sp, if (it.danger) p.acc else p.ink), modifier = Modifier.width(28.dp))
                Column {
                    Text(it.label, style = sk.text(16.sp, if (it.danger) p.acc else p.ink, FontWeight.Bold))
                    if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(12.sp, p.dim))
                }
            }
            UiStyle.Swiss -> Column(click.fillMaxWidth()) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("%02d".format(i + 1), style = sk.text(22.sp, if (it.danger) p.acc else p.ink, FontWeight.Black, (-1).sp), modifier = Modifier.width(48.dp))
                    Column {
                        Text(it.label, style = sk.text(15.sp, c, FontWeight.Black))
                        if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, p.dim))
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.ink))
            }
            UiStyle.Hud -> Row(click.fillMaxWidth().then(if (pressed) Modifier.background(p.acc.copy(alpha = 0.15f)) else Modifier).padding(vertical = 7.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("▸", style = sk.text(13.sp, if (it.danger) p.a2 else p.acc), modifier = Modifier.width(20.dp))
                Column {
                    Text(it.label, style = sk.text(14.sp, if (it.danger) p.a2 else p.ink, FontWeight.Bold))
                    if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(10.sp, p.dim))
                }
            }
            UiStyle.Ink -> Column(click.fillMaxWidth()) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(cnNum(i + 1), style = sk.text(13.sp, if (it.danger) p.acc else p.dim), modifier = Modifier.width(26.dp))
                    Column {
                        Text(it.label, style = sk.text(16.sp, c, FontWeight.Bold, 3.sp))
                        if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, p.dim))
                    }
                }
            }
            UiStyle.Clay -> {
                val f = if (it.danger) p.a4 else p.card
                Row(click.fillMaxWidth().padding(vertical = 5.dp).padding(3.dp).clay(f, p.a2, p.a3, 20.dp, if (pressed) 1.dp else 4.dp)
                    .background(f, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it.icon, fontSize = 16.sp, modifier = Modifier.width(30.dp))
                    Column {
                        Text(it.label, style = sk.text(15.sp, if (it.danger) Color.White else p.ink, FontWeight.Bold))
                        if (it.sub.isNotBlank()) Text(it.sub, style = sk.text(11.sp, if (it.danger) Color.White.copy(alpha = 0.85f) else p.dim))
                    }
                }
            }
            else -> {}
        }
    }
}

// ---------------- 按钮行、输入框、正文 ----------------

@Composable
fun SkinDialogButtons(sk: Skin, confirm: String?, onConfirm: () -> Unit, cancel: String, onCancel: () -> Unit, enabled: Boolean = true, danger: Boolean = false) {
    if (sk.style == UiStyle.Rpg) {   // RPG：竖排选项
        Column(Modifier.padding(top = 10.dp)) {
            if (confirm != null) SkinButton(sk, confirm, true, enabled = enabled, onClick = onConfirm)
            SkinButton(sk, cancel, false, onClick = onCancel)
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        SkinButton(sk, cancel, false, onClick = onCancel)
        if (confirm != null && danger && sk.style == UiStyle.Clay) {   // 黏土的主按钮是紫色，删除改成粉红
            val f = sk.p.a4
            Box(Modifier.alpha(if (enabled) 1f else 0.4f).padding(3.dp).clay(f, sk.p.a2, sk.p.a3, 20.dp, 4.dp).background(f, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp)).clickable(enabled = enabled, onClick = onConfirm).padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text(confirm, style = sk.text(14.sp, Color.White, FontWeight.Bold))
            }
        } else if (confirm != null && danger && sk.style == UiStyle.Brutal) {   // 野兽派：删除用黑底白字
            Box(Modifier.alpha(if (enabled) 1f else 0.4f).padding(end = 4.dp, bottom = 4.dp).hardShadow(Color.White, 4.dp)
                .background(Color(0xFF111111)).border(3.dp, Color(0xFF111111)).clickable(enabled = enabled, onClick = onConfirm)
                .padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(confirm, style = sk.text(14.sp, Color.White, FontWeight.Black))
            }
        } else if (confirm != null) SkinButton(sk, confirm, true, enabled = enabled, onClick = onConfirm)
    }
}

@Composable
fun SkinBodyText(sk: Skin, text: String) {
    Text(text, style = sk.text(14.sp, if (sk.style == UiStyle.Win95) Color.Black else sk.p.ink).copy(lineHeight = 22.sp))
}

@Composable
fun SkinField(sk: Skin, value: String, onChange: (String) -> Unit, hint: String = "") {
    Box(Modifier.fillMaxWidth().then(fieldDeco(sk))) { FieldCore(sk, value, onChange, hint) }
}

/** 各主题输入框的外框，改名框和搜索框共用 */
@Composable
fun fieldDeco(sk: Skin): Modifier {
    val p = sk.p
    return when (sk.style) {
        UiStyle.Win95 -> Modifier.background(Color.White).bevel(false).padding(8.dp)
        UiStyle.Brutal -> Modifier.background(Color.White).border(3.dp, Color(0xFF111111)).padding(10.dp)
        UiStyle.Glass -> Modifier.background(p.card, RoundedCornerShape(14.dp)).border(1.dp, p.edge, RoundedCornerShape(14.dp)).padding(12.dp)
        UiStyle.Neon -> Modifier.glow(NeonCut, p.edge).padding(10.dp)
        UiStyle.Hud -> Modifier.border(1.dp, p.edge).corners(p.acc, 6.dp).padding(10.dp)
        UiStyle.Clay -> Modifier.background(p.a3.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(12.dp)
        UiStyle.Rpg -> Modifier.border(2.dp, p.ink).padding(8.dp)
        UiStyle.Journal -> Modifier.background(noteColor(p, 0).copy(alpha = 0.5f)).padding(10.dp)
        UiStyle.Swiss -> Modifier.background(p.ink.copy(alpha = 0.06f)).padding(10.dp)
        else -> Modifier.drawBehind { drawRect(p.ink, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }.padding(vertical = 8.dp)
    }
}

@Composable
private fun FieldCore(sk: Skin, value: String, onChange: (String) -> Unit, hint: String, size: TextUnit = 15.sp) {
    val p = sk.p
    val ink = if (sk.style == UiStyle.Win95 || sk.style == UiStyle.Brutal) Color(0xFF111111) else p.ink
    Box {
        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = sk.text(size, p.dim))
        BasicTextField(value, onChange, singleLine = true, textStyle = sk.text(size, ink), cursorBrush = SolidColor(p.acc), modifier = Modifier.fillMaxWidth())
    }
}

/** 会话列表上方的搜索栏（主题版） */
@Composable
fun SkinSearchBar(vm: AppModel, sk: Skin, modifier: Modifier = Modifier) {
    val p = sk.p
    val w = wordsFor(sk.style)
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(fieldDeco(sk)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { FieldCore(sk, vm.search, { vm.search = it }, w.search, 14.sp) }
            if (vm.search.isNotEmpty()) Text("✕", style = sk.text(14.sp, p.dim), modifier = Modifier.clickable { vm.search = "" }.padding(start = 6.dp))
        }
        Text(if (vm.showArchived) w.backToList else w.archivedTab, style = sk.text(13.sp, when { sk.style == UiStyle.Brutal -> p.ink; sk.style == UiStyle.Win95 && sk.dark -> Color.White; else -> p.acc }, if (sk.style == UiStyle.Brutal) FontWeight.Black else null),
            modifier = Modifier.clickable { vm.toggleArchived() }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp))
    }
    if (vm.showArchived) Text(w.archivedHint, style = sk.text(12.sp, p.dim), modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
}

// ---------------- 具体的几个弹窗 ----------------

@Composable
fun SkinSessionDialogs(vm: AppModel, sk: Skin) {
    val w = wordsFor(sk.style)
    vm.actionTarget?.let { s ->
        val close = { vm.actionTarget = null }
        SkinDialog(sk, s.title, close) {
            SkinMenu(sk, listOfNotNull(
                MenuEntry("✏️", w.rename) { close(); vm.renaming = s },
                if (s.archived) MenuEntry("📤", w.unarchive, w.unarchiveSub) { close(); vm.archiveSession(s, false) }
                else MenuEntry("📦", w.archive, w.archiveSub) { close(); vm.archiveSession(s, true) },
                MenuEntry("🌿", w.fork, w.forkSub) { close(); vm.forkSession(s) },
                MenuEntry("📄", w.export, w.exportSub.ifEmpty { "存成 Markdown 到 " + vm.saveDir.label }) { close(); vm.exportSession(s) },
                MenuEntry("📋", w.copy, w.copySub.ifEmpty { "在电脑上用 ${vm.resumeTool} 接着聊" }) { close(); vm.copyResume(s) },
                MenuEntry("🗑️", w.delete, w.deleteSub, danger = true) { close(); vm.deleting = s },
            ))
            SkinDialogButtons(sk, null, {}, w.cancel, close)
        }
    }
    vm.renaming?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.title) }
        SkinDialog(sk, w.renameTitle, { vm.renaming = null }) {
            SkinField(sk, name, { name = it })
            SkinDialogButtons(sk, w.save, { vm.renaming = null; vm.renameSession(s, name) }, w.cancel, { vm.renaming = null }, enabled = name.isNotBlank())
        }
    }
    vm.deleting?.let { s ->
        SkinDialog(sk, w.deleteTitle, { vm.deleting = null }, danger = true) {
            SkinBodyText(sk, "「${s.title}」\n\n会删除 ${vm.serverName} 上的会话记录，电脑上的 ${vm.resumeTool} 也找不到它，删掉就恢复不了。" +
                "只是不想看到的话，用「${w.archive}」就行。" + if (s.busy) "\n\n这个会话还在运行，要先在对话里中断。" else "")
            SkinDialogButtons(sk, w.deleteBtn, { vm.deleting = null; vm.deleteSession(s) }, w.cancel, { vm.deleting = null }, enabled = !s.busy, danger = true)
        }
    }
}

@Composable
fun SkinModePicker(vm: AppModel, sk: Skin, onDismiss: () -> Unit) {
    val w = wordsFor(sk.style)
    SkinDialog(sk, w.modeTitle, onDismiss) {
        SkinMenu(sk, Modes.all.map { m ->
            val ok = m in vm.modes
            MenuEntry(Modes.icon(m), (if (vm.mode == m) "● " else "") + Modes.label(m, vm.chatAgent),
                if (ok) Modes.desc(m, vm.chatAgent) else "这台电脑没有开放") { if (ok) { vm.changeMode(m); onDismiss() } }
        })
        Text("只对这个会话生效，立即生效。新会话用项目的默认档位。", style = sk.text(11.sp, sk.p.dim), modifier = Modifier.padding(top = 8.dp))
        SkinDialogButtons(sk, null, {}, w.close, onDismiss)
    }
}

@Composable
fun SkinDownloadDialog(vm: AppModel, sk: Skin, onDismiss: () -> Unit) {
    val w = wordsFor(sk.style)
    var path by rememberSaveable { mutableStateOf("") }
    val act = LocalContext.current as? MainActivity   // 要在弹窗外面取，弹窗里的 Context 不是 Activity
    SkinDialog(sk, "从 ${vm.serverName} 下载文件", onDismiss) {
        SkinField(sk, path, { path = it }, "绝对路径，或相对当前项目")
        val ink = sk.onPanel()
        val link = when (sk.style) { UiStyle.Win95 -> Color(0xFF000080); UiStyle.Brutal, UiStyle.Rpg -> ink; else -> sk.p.acc }
        SaveDirSection(vm, act, ink, sk.p.dim, link, sk.danger()) { size, color, weight -> sk.text(size, color, weight) }
        SkinDialogButtons(sk, "下载", { vm.download(path.trim()) }, if (sk.style == UiStyle.Win95) "关闭" else w.close, onDismiss, enabled = vm.canDownload(path))
    }
}
