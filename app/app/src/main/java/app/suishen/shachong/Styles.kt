package app.suishen.shachong

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 可切换的界面风格。每种都有浅色和深色两套，跟随系统。 */
enum class UiStyle(val label: String, val desc: String) {
    Bubble("微信式气泡", "我在右边彩色气泡，AI 在左边白色气泡"),
    Terminal("终端风", "等宽字体，像在终端里对话"),
    Claude("Claude 官方风", "米白底，回复像文章一样铺开"),
    Dune("沙丘", "沙色底和沙丘轮廓，细线、大字距、斜角按钮"),
    Paper("报刊", "衬线字、报头双线，会话列表排成头版"),
    Brutal("新野兽派", "粗黑边、硬投影、饱和色块"),
    Rpg("掌机 RPG", "四色绿屏、像素边框，对话像游戏对话框"),
    Glass("极光玻璃", "极光渐变背景、半透明卡片、大圆角"),
    Ink("水墨", "宣纸底、衬线字、印章红，远山淡墨"),
    Win95("Windows 95", "青绿桌面、灰色立体窗口、藏青标题栏"),
    Neon("赛博霓虹", "黑底霓虹描边、扫描线、地平线网格"),
    Journal("手账", "点阵本、便利贴、纸胶带、荧光笔"),
    Swiss("瑞士网格", "红黑白、超大字号、编号和细线"),
    Hud("太空 HUD", "舰载电脑：线框角标、等宽字、琥珀警示"),
    Clay("黏土", "柔和凸起的圆润卡片，像捏出来的");

    companion object {
        fun from(name: String) = entries.firstOrNull { it.name == name } ?: Bubble
    }
}

private val ClaudeOrange = Color(0xFFD97757)

fun schemeFor(style: UiStyle, dark: Boolean): ColorScheme = if (style.skinned) schemeForSkin(palFor(style, dark), dark) else when (style) {
    UiStyle.Bubble -> if (dark) darkColorScheme(
        primary = Color(0xFF3EB575), onPrimary = Color.White,
        primaryContainer = Color(0xFF2F8F5B), onPrimaryContainer = Color.White,
        background = Color(0xFF111111), surface = Color(0xFF191919),
        surfaceVariant = Color(0xFF2C2C2C), onSurfaceVariant = Color(0xFFB0B0B0),
    ) else lightColorScheme(
        primary = Color(0xFF07C160), onPrimary = Color.White,
        primaryContainer = Color(0xFF95EC69), onPrimaryContainer = Color(0xFF111111),
        background = Color(0xFFEDEDED), surface = Color(0xFFF7F7F7),
        surfaceVariant = Color.White, onSurfaceVariant = Color(0xFF6B6B6B),
    )
    UiStyle.Terminal -> if (dark) darkColorScheme(
        primary = Color(0xFF4EC9B0), onPrimary = Color.Black,
        primaryContainer = Color(0xFF1E3A34), onPrimaryContainer = Color(0xFFD4D4D4),
        background = Color(0xFF0C0C0C), surface = Color(0xFF151515),
        surfaceVariant = Color(0xFF1E1E1E), onSurface = Color(0xFFD4D4D4),
        onBackground = Color(0xFFD4D4D4), onSurfaceVariant = Color(0xFF8A8A8A),
    ) else lightColorScheme(
        primary = Color(0xFF00796B), onPrimary = Color.White,
        primaryContainer = Color(0xFFD7EFEA), onPrimaryContainer = Color(0xFF1B1B1B),
        background = Color(0xFFFAFAFA), surface = Color(0xFFF2F2F2),
        surfaceVariant = Color(0xFFE8E8E8), onSurfaceVariant = Color(0xFF6E6E6E),
    )
    UiStyle.Claude -> if (dark) darkColorScheme(
        primary = ClaudeOrange, onPrimary = Color.White,
        primaryContainer = Color(0xFF3A3936), onPrimaryContainer = Color(0xFFECEBE6),
        background = Color(0xFF262624), surface = Color(0xFF2B2A27),
        surfaceVariant = Color(0xFF30302E), onSurface = Color(0xFFECEBE6),
        onBackground = Color(0xFFECEBE6), onSurfaceVariant = Color(0xFFA6A39A),
    ) else lightColorScheme(
        primary = ClaudeOrange, onPrimary = Color.White,
        primaryContainer = Color(0xFFE9E6DC), onPrimaryContainer = Color(0xFF1F1E1D),
        background = Color(0xFFF5F4EE), surface = Color(0xFFFAF9F5),
        surfaceVariant = Color(0xFFEFEDE6), onSurfaceVariant = Color(0xFF73716B),
    )
    else -> lightColorScheme()
}

/** 聊天区里的一条事件，按风格渲染。 */
@Composable
fun StyledEventRow(ev: Ev, style: UiStyle) {
    if (ev.type.startsWith("shell_")) { ShellRow(ev, MaterialTheme.colorScheme.primary); return }
    when (style) {
        UiStyle.Bubble -> BubbleRow(ev)
        UiStyle.Terminal -> TerminalRow(ev)
        UiStyle.Claude -> ClaudeRow(ev)
        else -> ClaudeRow(ev)
    }
}

@Composable
private fun BubbleRow(ev: Ev) {
    val cs = MaterialTheme.colorScheme
    when (ev.type) {
        "user_text" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(color = cs.primaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.widthIn(max = 300.dp)) {
                SelectionContainer { Text(ev.text, Modifier.padding(10.dp), color = cs.onPrimaryContainer) }
            }
        }
        "text" -> Row(Modifier.fillMaxWidth()) {
            Surface(color = cs.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.widthIn(max = 320.dp)) {
                SelectionContainer { Text(ev.text, Modifier.padding(10.dp)) }
            }
        }
        "tool_use" -> Collapsible("🔧 ${ev.name}", ev.input, cs.onSurfaceVariant, mono = false)
        "tool_result" -> Collapsible(if (ev.isError) "↳ 出错" else "↳ 结果", ev.text,
            if (ev.isError) cs.error else cs.onSurfaceVariant, mono = false)
        "result" -> Meta(ev)
        "error" -> Text("⚠ " + ev.text, color = cs.error, fontSize = 13.sp)
    }
}

@Composable
private fun TerminalRow(ev: Ev) {
    val cs = MaterialTheme.colorScheme
    val mono = FontFamily.Monospace
    when (ev.type) {
        "user_text" -> SelectionContainer {
            Text("> " + ev.text, fontFamily = mono, fontSize = 14.sp, color = cs.primary, fontWeight = FontWeight.Bold)
        }
        "text" -> Row {
            Text("● ", fontFamily = mono, fontSize = 14.sp, color = cs.onSurface)
            SelectionContainer { Text(ev.text, fontFamily = mono, fontSize = 14.sp) }
        }
        "tool_use" -> Collapsible("  ⎿ ${ev.name}", ev.input, cs.onSurfaceVariant, mono = true)
        "tool_result" -> Collapsible(if (ev.isError) "  ⎿ 出错" else "  ⎿ 输出", ev.text,
            if (ev.isError) cs.error else cs.onSurfaceVariant, mono = true)
        "result" -> Text(
            "  " + (if (ev.isError) "✗ 出错" else "✓ 完成") + (ev.cost?.let { "  $" + "%.3f".format(it) } ?: ""),
            fontFamily = mono, fontSize = 11.sp, color = cs.onSurfaceVariant
        )
        "error" -> Text("✗ " + ev.text, fontFamily = mono, color = cs.error, fontSize = 13.sp)
    }
}

@Composable
private fun ClaudeRow(ev: Ev) {
    val cs = MaterialTheme.colorScheme
    when (ev.type) {
        "user_text" -> Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            Surface(color = cs.primaryContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.widthIn(max = 300.dp)) {
                SelectionContainer { Text(ev.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), fontSize = 15.sp) }
            }
        }
        "text" -> SelectionContainer {
            Text(ev.text, Modifier.fillMaxWidth().padding(vertical = 2.dp), fontSize = 16.sp, lineHeight = 25.sp,
                fontFamily = FontFamily.Serif)
        }
        "tool_use" -> Surface(color = cs.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
            Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Collapsible(ev.name, ev.input, cs.onSurfaceVariant, mono = false)
            }
        }
        "tool_result" -> Collapsible(if (ev.isError) "出错" else "结果", ev.text,
            if (ev.isError) cs.error else cs.onSurfaceVariant, mono = false)
        "result" -> Meta(ev)
        "error" -> Text(ev.text, color = cs.error, fontSize = 13.sp)
    }
}

@Composable
private fun Meta(ev: Ev) {
    Text(
        (if (ev.isError) "本轮出错" else "完成") + (ev.cost?.let { " · $" + "%.3f".format(it) } ?: ""),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun Collapsible(head: String, body: String, color: Color, mono: Boolean) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 4.dp)) {
        val first = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && it != "{" } ?: ""
        Text(
            if (open) head else "$head  $first", fontSize = 12.sp, color = color,
            fontFamily = if (mono) FontFamily.Monospace else null,
            maxLines = if (open) 1 else 2, overflow = TextOverflow.Ellipsis
        )
        if (open) SelectionContainer {
            Text(body, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = color)
        }
    }
}

/** 设置页里的风格选择。 */
@Composable
fun StylePicker(current: UiStyle, onPick: (UiStyle) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UiStyle.entries.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(s) }
                    .background(if (s == current) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                        RoundedCornerShape(8.dp))
                    .padding(8.dp)
            ) {
                RadioButton(selected = s == current, onClick = { onPick(s) })
                Column(Modifier.padding(start = 4.dp)) {
                    Text(s.label)
                    Text(s.desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
