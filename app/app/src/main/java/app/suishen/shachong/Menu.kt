package app.suishen.shachong

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/*
 * 顶栏右上角的「⋮」菜单。会话列表和会话页是同一份菜单。
 * 有主题的风格用主题的卡片样子画菜单；气泡、终端、Claude 三种用系统的下拉菜单。
 */

class TopMenuItem(val label: String, val act: () -> Unit)

/** 会话列表和会话页是同一份菜单。只有用不了的项不显示：没开放终端就没有「终端」，没填看板地址就没有「看板」。 */
fun AppModel.topMenu(onDownload: () -> Unit): List<TopMenuItem> = buildList {
    val chat = screen == Screen.Chat
    if (boardUrl.isNotBlank()) add(TopMenuItem("Agents' Bar") { openBoard() })
    if (terminalAllowed) add(TopMenuItem("终端") { openTerminal() })
    add(TopMenuItem("换风格") { cycleStyle() })
    add(TopMenuItem(if (effectiveDark) "切到浅色" else "切到深色") { changeDarkMode(if (effectiveDark) "light" else "dark") })
    add(TopMenuItem("下载") { onDownload() })
    add(TopMenuItem("刷新") { if (chat) reloadChat() else refreshSessions() })
    add(TopMenuItem("设置") { if (chat) leaveChat(); screen = Screen.Settings })
}

/** 主题顶栏里的「⋮」：点开后菜单贴着它的右下角弹出。 */
@Composable
fun SkinMoreButton(sk: Skin, color: Color, items: List<TopMenuItem>, label: String = "⋮") {
    if (items.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var h by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { h = it.height }) {
        if (label == "⋮") Text("⋮", style = sk.text(20.sp, color, FontWeight.Bold),
            modifier = Modifier.clickable { open = true }.padding(horizontal = 10.dp, vertical = 2.dp))
        else Text(label, style = sk.text(13.sp, color).copy(textDecoration = TextDecoration.Underline),
            modifier = Modifier.clickable { open = true }.padding(horizontal = 8.dp, vertical = 4.dp))
        if (open) {
            val gap = with(LocalDensity.current) { 4.dp.roundToPx() }
            Popup(alignment = if (label == "⋮") Alignment.TopEnd else Alignment.TopStart, offset = IntOffset(0, h + gap),
                onDismissRequest = { open = false }, properties = PopupProperties(focusable = true)) {
                SkinBox(sk, Modifier.width(IntrinsicSize.Max).widthIn(min = 150.dp),
                    fill = menuFill(sk), pad = PaddingValues(vertical = 4.dp)) {
                    items.forEach { e ->
                        Text(e.label, style = sk.text(15.sp, menuInk(sk)),
                            modifier = Modifier.fillMaxWidth().clickable { open = false; e.act() }
                                .padding(horizontal = 18.dp, vertical = 11.dp))
                    }
                }
            }
        }
    }
}

/** 菜单叠在内容上，底色必须不透明：报刊的卡片默认透明，玻璃、霓虹的卡片半透明，都换成实色。 */
internal fun menuFill(sk: Skin): Color = if (sk.p.card.alpha >= 0.95f) sk.p.card else sk.p.bg.copy(alpha = 1f)
private fun menuInk(sk: Skin): Color = if (sk.style == UiStyle.Brutal && !sk.dark) Color(0xFF111111) else sk.p.ink

/** 气泡、终端、Claude 三种风格：系统样式的「⋮」和下拉菜单。 */
@Composable
fun MaterialMoreButton(items: List<TopMenuItem>) {
    if (items.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "更多") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { e -> DropdownMenuItem(text = { Text(e.label) }, onClick = { open = false; e.act() }) }
        }
    }
}
