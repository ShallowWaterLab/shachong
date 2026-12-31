package app.suishen.shachong

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 五套“整体设计语言”主题：沙丘、报刊、新野兽派、掌机 RPG、极光玻璃。
 * 和 Styles.kt 里的三种风格不同，这几套不走 Material 的顶栏、列表和对话框，
 * 顶栏、标签、会话列表、对话、权限卡片、输入框都由这里按各自的语言画。
 * 设计稿：phone_claude/design/themes.html
 */

/** 一套主题在浅色或深色下的颜色。a2..a4 只有新野兽派用到。 */
class Pal(
    val bg: Color, val bg2: Color, val ink: Color, val dim: Color,
    val acc: Color, val onAcc: Color, val card: Color, val edge: Color,
    val shadow: Color = Color.Black,
    val a2: Color = Color.Unspecified, val a3: Color = Color.Unspecified, val a4: Color = Color.Unspecified,
)

val UiStyle.skinned: Boolean get() = this in setOf(UiStyle.Dune, UiStyle.Paper, UiStyle.Brutal, UiStyle.Rpg, UiStyle.Glass) || isNew

fun palFor(s: UiStyle, dark: Boolean): Pal = when (s) {
    UiStyle.Dune -> if (dark) Pal(Color(0xFF17110C), Color(0xFF22190F), Color(0xFFEBDCC2), Color(0xFF9C8467),
        Color(0xFFE07A35), Color(0xFF1A120B), Color(0xFF211910), Color(0xFF5C4630))
    else Pal(Color(0xFFE8DAC0), Color(0xFFDCC9A6), Color(0xFF3A2716), Color(0xFF7A6248),
        Color(0xFFB9531A), Color(0xFFF1E6D2), Color(0xFFF1E6D2), Color(0xFFB89B73))
    UiStyle.Paper -> if (dark) Pal(Color(0xFF141311), Color(0xFF141311), Color(0xFFE9E4D8), Color(0xFF9A9284),
        Color(0xFFE0614F), Color(0xFF141311), Color(0xFF1B1A17), Color(0xFFE9E4D8))
    else Pal(Color(0xFFF3EFE6), Color(0xFFF3EFE6), Color(0xFF161411), Color(0xFF6E675C),
        Color(0xFFA3261C), Color(0xFFF3EFE6), Color(0xFFF7F4EC), Color(0xFF161411))
    UiStyle.Brutal -> if (dark) Pal(Color(0xFF151515), Color(0xFF151515), Color(0xFFF4F4F4), Color(0xFFAAAAAA),
        Color(0xFFFFD23F), Color(0xFF111111), Color(0xFF222222), Color(0xFFF4F4F4), Color(0xFFF4F4F4),
        Color(0xFFFF6B9A), Color(0xFF5B8CFF), Color(0xFF38D996))
    else Pal(Color(0xFFFFF3D6), Color(0xFFFFF3D6), Color(0xFF111111), Color(0xFF555555),
        Color(0xFFFFD23F), Color(0xFF111111), Color(0xFFFFFFFF), Color(0xFF111111), Color(0xFF111111),
        Color(0xFFFF6B9A), Color(0xFF5B8CFF), Color(0xFF38D996))
    // RPG：bg=屏幕底色，card=对话框底色，edge=内框，ink=最深色
    UiStyle.Rpg -> if (dark) Pal(Color(0xFF0F1A0A), Color(0xFF0F1A0A), Color(0xFFB6D46A), Color(0xFF7FA048),
        Color(0xFFB6D46A), Color(0xFF0F1A0A), Color(0xFF16240E), Color(0xFF4F7A28))
    else Pal(Color(0xFF9BBC0F), Color(0xFF9BBC0F), Color(0xFF0F380F), Color(0xFF306230),
        Color(0xFF0F380F), Color(0xFFE3EEC0), Color(0xFFE3EEC0), Color(0xFF4F7A28))
    UiStyle.Glass -> if (dark) Pal(Color(0xFF0B0A18), Color(0xFF0B0A18), Color(0xFFF1EEFF), Color(0x99F1EEFF),
        Color(0xFF9C86FF), Color.White, Color(0x14FFFFFF), Color(0x2EFFFFFF),
        a2 = Color(0xFF5B1E6B), a3 = Color(0xFF0F4B6E), a4 = Color(0xFF2C1D7A))
    else Pal(Color(0xFFF4F0FF), Color(0xFFF4F0FF), Color(0xFF1B1830), Color(0x991B1830),
        Color(0xFF6D4AFF), Color.White, Color(0x8CFFFFFF), Color(0xCCFFFFFF),
        a2 = Color(0xFFFFC6E8), a3 = Color(0xFFB9E6FF), a4 = Color(0xFFD8C9FF))
    else -> newPal(s, dark)
}

/** 设置页、对话框等仍用 Material 的地方，也给它们配上这套主题的颜色。 */
fun schemeForSkin(p: Pal, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.acc, onPrimary = p.onAcc, primaryContainer = p.card, onPrimaryContainer = p.ink,
        background = p.bg, onBackground = p.ink, surface = p.bg, onSurface = p.ink,
        surfaceVariant = p.card, onSurfaceVariant = p.dim, outline = p.edge,
        surfaceContainer = p.card, surfaceContainerHigh = p.card, surfaceContainerHighest = p.card,
        surfaceContainerLow = p.bg, surfaceContainerLowest = p.bg,
    )
}

internal val GlassGrad = Brush.linearGradient(listOf(Color(0xFF8E6BFF), Color(0xFFFF7AC6)))

/** 实际用深色还是浅色（设置里可以不跟随系统）。由 MainActivity 提供。 */
val LocalDark = androidx.compose.runtime.staticCompositionLocalOf { false }

/** 当前主题，往下传给各个部件。 */
class Skin(val style: UiStyle, val p: Pal, val dark: Boolean) {
    val font: FontFamily? = when (style) {
        UiStyle.Paper -> FontFamily.Serif
        UiStyle.Rpg -> FontFamily.Monospace
        else -> newFont(style)
    }
    val bodySize = 14.sp

    fun text(size: androidx.compose.ui.unit.TextUnit = bodySize, color: Color = p.ink,
             weight: FontWeight? = null, spacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
             italic: Boolean = false) =
        TextStyle(fontFamily = font, fontSize = size, color = color, fontWeight = weight, letterSpacing = spacing,
            fontStyle = if (italic) FontStyle.Italic else null, lineHeight = size * 1.6f)
}

// ---------------- 盒子：每套主题的“卡片”长什么样 ----------------

/** 野兽派的硬投影：在右下角偏移画一块不模糊的实色。 */
internal fun Modifier.hardShadow(c: Color, d: Dp) = drawBehind {
    val o = d.toPx()
    drawRect(c, topLeft = Offset(o, o), size = Size(size.width, size.height))
}

/** 点按和长按。长按为 null 时和 clickable 一样。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.tapHold(onClick: () -> Unit, onLong: (() -> Unit)?): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLong)

/** 卡片外观。fill 为 null 时用主题的卡片色。 */
@Composable
fun SkinBox(sk: Skin, modifier: Modifier = Modifier, fill: Color? = null, onClick: (() -> Unit)? = null,
            pad: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp), onLongClick: (() -> Unit)? = null,
            content: @Composable ColumnScope.() -> Unit) {
    val p = sk.p
    val click = if (onClick != null) Modifier.tapHold(onClick, onLongClick) else Modifier
    if (sk.style.isNew) { LBox(sk, modifier, fill, click, pad, content = content); return }
    val m = when (sk.style) {
        UiStyle.Brutal -> modifier.padding(end = 5.dp, bottom = 5.dp).hardShadow(p.shadow, 5.dp)
            .background(fill ?: p.card).border(3.dp, p.ink)
        UiStyle.Rpg -> modifier.border(3.dp, p.ink).padding(3.dp).background(fill ?: p.card).border(2.dp, p.edge)
        UiStyle.Glass -> modifier.background(fill ?: p.card, RoundedCornerShape(20.dp))
            .border(1.dp, p.edge, RoundedCornerShape(20.dp))
        UiStyle.Paper -> modifier.border(1.dp, p.edge).background(fill ?: Color.Transparent)
        else -> modifier.background(fill ?: p.card).border(1.dp, p.edge)   // 沙丘
    }
    Column(m.then(click).padding(pad), content = content)
}

/** 主题化按钮。primary 是“允许/发送”那种主按钮。 */
@Composable
fun SkinButton(sk: Skin, label: String, primary: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    if (sk.style.isNew) { LButton(sk, label, primary, modifier, enabled, onClick); return }
    val p = sk.p
    val a = Modifier.alpha(if (enabled) 1f else 0.45f)
    val click = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    when (sk.style) {
        UiStyle.Dune -> {
            val shape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp)
            Box(modifier.then(a).then(if (primary) Modifier.background(p.acc, shape) else Modifier.border(1.dp, p.ink, shape))
                .clip(shape).then(click).padding(horizontal = 16.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
                Text(label, style = sk.text(12.sp, if (primary) p.onAcc else p.ink, spacing = 3.sp))
            }
        }
        UiStyle.Paper -> Box(modifier.then(a).then(click).padding(horizontal = 6.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, style = sk.text(14.sp, p.ink, if (primary) FontWeight.Black else null).copy(
                textDecoration = if (primary) TextDecoration.Underline else null))
        }
        UiStyle.Brutal -> Box(modifier.then(a).padding(end = 3.dp, bottom = 3.dp).hardShadow(Color(0xFF111111), 3.dp)
            .background(if (primary) p.a4 else Color.White).border(3.dp, Color(0xFF111111)).then(click)
            .padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(label, style = sk.text(14.sp, Color(0xFF111111), FontWeight.Black))
        }
        UiStyle.Rpg -> Box(modifier.then(a).then(click).padding(horizontal = 6.dp, vertical = 4.dp)) {
            Text((if (primary) "▶ " else "  ") + label, style = sk.text(14.sp, p.ink, FontWeight.Bold))
        }
        else -> {   // 玻璃
            val shape = RoundedCornerShape(14.dp)
            Box(modifier.then(a).then(if (primary) Modifier.background(GlassGrad, shape)
                else Modifier.background(p.card, shape).border(1.dp, p.edge, shape))
                .clip(shape).then(click).padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(label, style = sk.text(14.sp, if (primary) Color.White else p.ink, FontWeight.Medium))
            }
        }
    }
}


// ---------------- 背景 ----------------

@Composable
fun SkinBackground(sk: Skin, content: @Composable BoxScope.() -> Unit) {
    val p = sk.p
    Box(Modifier.fillMaxSize().background(p.bg)) {
        when (sk.style) {
            UiStyle.Dune -> Canvas(Modifier.fillMaxSize()) {   // 底部两道沙丘
                val w = size.width; val h = size.height
                drawOval(p.bg2, topLeft = Offset(-w * 0.2f, h * 0.86f), size = Size(w * 1.4f, h * 0.4f))
                drawOval(p.bg2.copy(alpha = 0.7f), topLeft = Offset(-w * 0.5f, h * 0.9f), size = Size(w * 1.2f, h * 0.3f))
            }
            UiStyle.Glass -> Box(Modifier.fillMaxSize().drawBehind {   // 三团极光
                val w = size.width; val h = size.height
                drawRect(Brush.radialGradient(listOf(p.a2, Color.Transparent), Offset(w * .15f, h * .1f), w * .8f))
                drawRect(Brush.radialGradient(listOf(p.a3, Color.Transparent), Offset(w * .9f, h * .32f), w * .8f))
                drawRect(Brush.radialGradient(listOf(p.a4, Color.Transparent), Offset(w * .4f, h * .92f), w * .9f))
            })
            else -> LBackgroundDeco(sk)
        }
        content()
    }
}

// ---------------- 顶栏 ----------------

/** actions：右侧的文字按钮；onBack 不为空时左侧有返回。 */
@Composable
fun SkinTopBar(sk: Skin, title: String, subtitle: String, onBack: (() -> Unit)?, actions: List<Pair<String, () -> Unit>>, masthead: Boolean = false,
               menu: List<TopMenuItem> = emptyList()) {
    if (sk.style.isNew) { LTopBar(sk, title, subtitle, onBack, actions, masthead, menu); return }
    val p = sk.p
    @Composable fun ActionRow() {
        val ac = if (sk.style == UiStyle.Brutal) Color(0xFF111111) else p.acc
        Row(verticalAlignment = Alignment.CenterVertically) {
            actions.forEach { (label, act) ->
                Text(label, style = sk.text(13.sp, ac,
                    if (sk.style == UiStyle.Brutal) FontWeight.Black else null,
                    spacing = if (sk.style == UiStyle.Dune) 2.sp else androidx.compose.ui.unit.TextUnit.Unspecified),
                    modifier = Modifier.clickable(onClick = act).padding(horizontal = 7.dp, vertical = 6.dp))
            }
            SkinMoreButton(sk, ac, menu)
        }
    }
    @Composable fun Back(color: Color) {
        if (onBack != null) Text("←", style = sk.text(20.sp, color), modifier = Modifier.clickable(onClick = onBack).padding(end = 10.dp))
    }
    when (sk.style) {
        UiStyle.Dune -> Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Column(Modifier.weight(1f)) {
                    Text(title.uppercase(), style = sk.text(16.sp, p.ink, FontWeight.Light, 5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle.uppercase(), style = sk.text(10.sp, p.dim, spacing = 3.sp), maxLines = 1)
                }
                ActionRow()
            }
            HorizontalDivider(Modifier.padding(top = 10.dp, end = 8.dp), 1.dp, p.edge)
        }
        UiStyle.Paper -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Spacer(Modifier.weight(1f)); ActionRow()
            }
            Text(title, style = sk.text(if (masthead) 30.sp else 20.sp, p.ink, FontWeight.Black, italic = true),
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            HorizontalDivider(Modifier.padding(top = 6.dp), 1.dp, p.ink)
            HorizontalDivider(Modifier.padding(top = 2.dp), 1.dp, p.ink)
            Text(subtitle, style = sk.text(10.sp, p.dim), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), textAlign = TextAlign.Center)
            HorizontalDivider(thickness = 1.dp, color = p.ink)
        }
        UiStyle.Brutal -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), fill = p.acc) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(Color(0xFF111111))
                Column(Modifier.weight(1f)) {
                    Text(title, style = sk.text(19.sp, Color(0xFF111111), FontWeight.Black), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = sk.text(11.sp, Color(0xFF111111), FontWeight.Bold))
                }
                ActionRow()
            }
        }
        UiStyle.Rpg -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp), pad = PaddingValues(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Column(Modifier.weight(1f)) {
                    Text(title.uppercase(), style = sk.text(15.sp, p.ink, FontWeight.Bold, 1.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = sk.text(11.sp, p.dim))
                }
                ActionRow()
            }
        }
        else -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp)) {   // 玻璃
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Column(Modifier.weight(1f)) {
                    Text(title, style = sk.text(17.sp, p.ink, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = sk.text(11.sp, p.dim))
                }
                ActionRow()
            }
        }
    }
}

// ---------------- 项目标签 ----------------

/**
 * 一排标签，放不下时横向滚动，选中的那个会自动滚到看得见的地方（外面不要再包 horizontalScroll）。
 * onLong：长按标签；onAdd：给了就在末尾多一个「＋」。两个都可以不给。
 */
@Composable
fun SkinTabs(sk: Skin, names: List<String>, selected: String, onLong: ((String) -> Unit)? = null, onAdd: (() -> Unit)? = null,
             onSelect: (String) -> Unit) {
    val scroll = rememberScrollState()
    var row by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var cur by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val gap = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(selected, names) {
        withFrameNanos { }   // 等新的一排排好再量位置
        val r = row?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val c = cur?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val x = r.localPositionOf(c, Offset.Zero).x
        val to = when {
            x - gap < scroll.value -> x - gap
            x + c.size.width + gap > scroll.value + scroll.viewportSize -> x + c.size.width + gap - scroll.viewportSize
            else -> return@LaunchedEffect
        }
        scroll.animateScrollTo(to.toInt().coerceAtLeast(0))
    }
    val tabs = names.map { n -> TabCell(n, n == selected,
        Modifier.tapHold({ onSelect(n) }, onLong?.let { f -> { f(n) } }).then(if (n == selected) Modifier.onPlaced { cur = it } else Modifier)) } +
        listOfNotNull(onAdd?.let { TabCell("＋", false, Modifier.clickable(onClickLabel = "新增标签", onClick = it)) })
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth
        Box(Modifier.horizontalScroll(scroll)) {   // 至少和屏幕一样宽，居中的、画横线的风格才不会缩成一小截
            Box(Modifier.widthIn(min = w).onPlaced { row = it }, propagateMinConstraints = true) {
                if (sk.style.isNew) LTabs(sk, tabs) else TabCells(sk, tabs)
            }
        }
    }
}

/** 标签栏的一格；tap 里已经带了点按、长按。 */
internal class TabCell(val name: String, val on: Boolean, val tap: Modifier)

@Composable
private fun TabCells(sk: Skin, tabs: List<TabCell>) {
    val p = sk.p
    when (sk.style) {
        UiStyle.Dune -> Row(Modifier.padding(start = 18.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            tabs.forEach { c ->
                val n = c.name; val on = c.on
                Column(c.tap) {
                    Text(n.uppercase(), style = sk.text(12.sp, if (on) p.acc else p.dim, spacing = 3.sp))
                    Box(Modifier.padding(top = 5.dp).height(2.dp).width(28.dp).background(if (on) p.acc else Color.Transparent))
                }
            }
        }
        UiStyle.Paper -> Column(Modifier.padding(horizontal = 16.dp).width(IntrinsicSize.Max)) {   // 能横向滚动时宽度不限，定下来才能居中、画满横线
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.Center) {
                tabs.forEach { c ->
                    val n = c.name; val on = c.on
                    Text(n, style = sk.text(13.sp, p.ink, if (on) FontWeight.Black else null).copy(
                        textDecoration = if (on) TextDecoration.Underline else null),
                        modifier = c.tap.padding(horizontal = 14.dp))
                }
            }
            HorizontalDivider(thickness = 1.dp, color = p.ink)
        }
        UiStyle.Brutal -> Row(Modifier.padding(start = 12.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            tabs.forEach { c ->
                val n = c.name; val on = c.on
                Box(Modifier.padding(end = 3.dp, bottom = 3.dp).then(if (on) Modifier.hardShadow(p.shadow, 3.dp) else Modifier)
                    .background(if (on) p.a2 else p.card).border(3.dp, p.ink).then(c.tap)
                    .padding(horizontal = 14.dp, vertical = 4.dp)) {
                    Text(n, style = sk.text(13.sp, if (on) Color(0xFF111111) else p.ink, FontWeight.Black))
                }
            }
        }
        UiStyle.Rpg -> Row(Modifier.padding(start = 18.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            tabs.forEach { c ->
                val n = c.name; val on = c.on
                Text((if (on) "▶ " else "  ") + n.uppercase(), style = sk.text(13.sp, if (on) p.ink else p.dim, FontWeight.Bold),
                    modifier = c.tap)
            }
        }
        else -> Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {   // 玻璃胶囊
            Row(Modifier.background(p.card, CircleShape).border(1.dp, p.edge, CircleShape).padding(4.dp)) {
                tabs.forEach { c ->
                    val n = c.name; val on = c.on
                    Box(Modifier.then(if (on) Modifier.background(p.acc, CircleShape) else Modifier).clip(CircleShape)
                        .then(c.tap).padding(horizontal = 22.dp, vertical = 5.dp)) {
                        Text(n, style = sk.text(13.sp, if (on) Color.White else p.ink))
                    }
                }
            }
        }
    }
}

// ---------------- 提示条（升级、错误、空列表） ----------------

@Composable
fun SkinNotice(sk: Skin, text: String, error: Boolean = false, progress: Float? = null, onClick: (() -> Unit)? = null) {
    val p = sk.p
    val fill = when (sk.style) {
        UiStyle.Brutal -> if (error) p.a2 else p.a3
        UiStyle.Glass -> p.card
        else -> null
    }
    val color = when {
        sk.style == UiStyle.Brutal -> Color(0xFF111111)
        error -> if (sk.style == UiStyle.Rpg) p.ink else MaterialTheme.colorScheme.error
        else -> p.ink
    }
    SkinBox(sk, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), fill = fill, onClick = onClick) {
        Text((if (error && sk.style == UiStyle.Rpg) "！ " else "") + text, style = sk.text(13.sp, color))
        if (progress != null) LinearProgressIndicator(progress = { progress }, color = p.acc, trackColor = p.edge,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}

// ---------------- 会话列表 ----------------

@Composable
fun SkinSessionItem(sk: Skin, index: Int, title: String, meta: String, live: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    if (sk.style.isNew) { LSessionItem(sk, index, title, meta, live, onLongClick, onClick); return }
    val p = sk.p
    when (sk.style) {
        UiStyle.Dune -> Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp).tapHold(onClick, onLongClick).height(IntrinsicSize.Min)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(if (live) p.acc else p.edge))
            Column(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp)) {
                Text(title, style = sk.text(15.sp, p.ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(meta, style = sk.text(10.sp, p.dim, spacing = 2.sp))
            }
        }
        UiStyle.Brutal -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), onClick = onClick, onLongClick = onLongClick) {
            Text(title, style = sk.text(15.sp, p.ink, FontWeight.Black), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (live) Text(" 进行中 ", style = sk.text(10.sp, Color(0xFF111111), FontWeight.Black),
                    modifier = Modifier.background(p.a4).border(2.dp, Color(0xFF111111)).padding(horizontal = 2.dp))
                Text("  $meta", style = sk.text(11.sp, p.dim))
            }
        }
        UiStyle.Rpg -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp), onClick = onClick, onLongClick = onLongClick,
            pad = PaddingValues(horizontal = 10.dp, vertical = 7.dp)) {
            Text("存档 ${index + 1} · $title", style = sk.text(13.sp, p.ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(meta + if (live) "  ✦ 冒险中" else "", style = sk.text(11.sp, p.dim))
        }
        UiStyle.Glass -> SkinBox(sk, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), onClick = onClick, onLongClick = onLongClick,
            pad = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (live) Box(Modifier.padding(end = 6.dp).size(7.dp).background(Color(0xFF3BE08F), CircleShape))
                Text(title, style = sk.text(15.sp, p.ink, FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(meta, style = sk.text(11.sp, p.dim))
        }
        else -> {}   // 报刊的列表由 PaperFront 画
    }
}

/** 报刊：头版排版——第一条是大标题，其余两栏。 */
@Composable
fun PaperLead(sk: Skin, title: String, meta: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val p = sk.p
    Column(Modifier.fillMaxWidth().tapHold(onClick, onLongClick).padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Text(title, style = sk.text(21.sp, p.ink, FontWeight.Black).copy(lineHeight = 28.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(meta, style = sk.text(11.sp, p.dim, italic = true), modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        HorizontalDivider(thickness = 1.dp, color = p.ink)
    }
}

@Composable
fun PaperPair(sk: Skin, left: Pair<String, String>, right: Pair<String, String>?, onLeft: () -> Unit, onRight: () -> Unit,
              onLeftLong: (() -> Unit)? = null, onRightLong: (() -> Unit)? = null) {
    val p = sk.p
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Column(Modifier.weight(1f).tapHold(onLeft, onLeftLong).padding(end = 8.dp, top = 9.dp, bottom = 9.dp)) {
                Text(left.first, style = sk.text(14.sp, p.ink, FontWeight.Bold).copy(lineHeight = 19.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(left.second, style = sk.text(10.sp, p.dim))
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(p.ink))
            Column(Modifier.weight(1f).then(if (right != null) Modifier.tapHold(onRight, onRightLong) else Modifier)
                .padding(start = 8.dp, top = 9.dp, bottom = 9.dp)) {
                if (right != null) {
                    Text(right.first, style = sk.text(14.sp, p.ink, FontWeight.Bold).copy(lineHeight = 19.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(right.second, style = sk.text(10.sp, p.dim))
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = p.ink)
    }
}

/** 新会话按钮。 */
@Composable
fun SkinFab(sk: Skin, modifier: Modifier, onClick: () -> Unit) {
    if (sk.style.isNew) { LFab(sk, modifier, onClick); return }
    val p = sk.p
    when (sk.style) {
        UiStyle.Dune -> {
            val shape = CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp)
            Box(modifier.background(p.acc, shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp)) {
                Text("＋ 新会话", style = sk.text(13.sp, p.onAcc, spacing = 3.sp))
            }
        }
        UiStyle.Paper -> Box(modifier.fillMaxWidth().padding(horizontal = 16.dp).background(p.bg).border(1.dp, p.ink)
            .clickable(onClick = onClick).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            Text("撰 写 新 会 话", style = sk.text(14.sp, p.ink, spacing = 4.sp))
        }
        UiStyle.Brutal -> Box(modifier.padding(end = 5.dp, bottom = 5.dp).hardShadow(p.shadow, 5.dp).background(p.a3).border(3.dp, p.ink)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 11.dp)) {
            Text("＋ 新会话", style = sk.text(15.sp, Color(0xFF111111), FontWeight.Black))
        }
        UiStyle.Rpg -> SkinBox(sk, modifier, onClick = onClick, pad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
            Text("＋ 新的冒险", style = sk.text(14.sp, p.ink, FontWeight.Bold))
        }
        else -> Box(modifier.size(58.dp).background(GlassGrad, CircleShape).clip(CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) {
            Text("＋", style = sk.text(28.sp, Color.White))
        }
    }
}

// ---------------- 对话 ----------------

/** 当前会话的智能体名字（Claude、Hermes……），由 SkinnedChat 提供；各风格要称呼它时用这个，别写死。 */
val LocalAgent = compositionLocalOf { "Claude" }

@Composable
fun SkinEventRow(sk: Skin, ev: Ev) {
    when (ev.type) {
        "shell_cmd", "shell_out" -> ShellRow(ev, sk.p.acc, Modifier.padding(horizontal = 14.dp))
        "user_text" -> SkinUser(sk, ev.text)
        "text" -> SkinClaude(sk, ev.text)
        "tool_use" -> SkinTool(sk, ev.name, ev.input, false, false)
        "tool_result" -> SkinTool(sk, if (ev.isError) "出错" else "结果", ev.text, true, ev.isError)
        "result" -> Text(
            (if (ev.isError) "本轮出错" else "完成") + (ev.cost?.let { " · $" + "%.3f".format(it) } ?: ""),
            style = sk.text(10.sp, sk.p.dim, spacing = if (sk.style == UiStyle.Dune) 2.sp else androidx.compose.ui.unit.TextUnit.Unspecified),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp), textAlign = TextAlign.Center)
        "error" -> SkinNotice(sk, ev.text, error = true)
    }
}

@Composable
private fun SkinUser(sk: Skin, text: String) {
    if (sk.style.isNew) { LUser(sk, text); return }
    val p = sk.p
    when (sk.style) {
        UiStyle.Dune -> Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), horizontalAlignment = Alignment.End) {
            Text("◆ 你", style = sk.text(10.sp, p.acc, spacing = 3.sp))
            SelectionContainer { Text(text, style = sk.text(15.sp, p.dim), textAlign = TextAlign.End) }
        }
        UiStyle.Paper -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(p.acc))
            Column(Modifier.padding(start = 12.dp)) {
                SelectionContainer { Text(text, style = sk.text(15.sp, p.ink, italic = true)) }
                Text("—— 你", style = sk.text(10.sp, p.dim))
            }
        }
        UiStyle.Brutal -> Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 12.dp), horizontalArrangement = Arrangement.End) {
            SkinBox(sk, fill = p.a3) { SelectionContainer { Text(text, style = sk.text(15.sp, Color(0xFF111111), FontWeight.Bold)) } }
        }
        UiStyle.Rpg -> RpgBox(sk, "你", text, Modifier.padding(start = 60.dp, end = 18.dp), right = true)
        else -> Row(Modifier.fillMaxWidth().padding(start = 60.dp, end = 12.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.background(GlassGrad, RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)).padding(horizontal = 13.dp, vertical = 9.dp)) {
                SelectionContainer { Text(text, style = sk.text(15.sp, Color.White)) }
            }
        }
    }
}

@Composable
private fun SkinClaude(sk: Skin, text: String) {
    if (sk.style.isNew) { LClaude(sk, text); return }
    val p = sk.p
    when (sk.style) {
        UiStyle.Dune -> Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp).height(IntrinsicSize.Min)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(p.acc))
            SelectionContainer { Text(text, style = sk.text(15.sp, p.ink).copy(lineHeight = 26.sp), modifier = Modifier.padding(start = 12.dp)) }
        }
        UiStyle.Paper -> SelectionContainer {   // 首字放大加粗，代替报纸的首字下沉
            Text(buildAnnotatedString {
                if (text.isNotEmpty()) {
                    withStyle(SpanStyle(fontSize = 30.sp, fontWeight = FontWeight.Black)) { append(text.take(1)) }
                    append(text.drop(1))
                }
            }, style = sk.text(15.sp, p.ink).copy(lineHeight = 27.sp, textAlign = TextAlign.Justify),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        }
        UiStyle.Brutal -> Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 40.dp)) {
            SkinBox(sk) { SelectionContainer { Text(text, style = sk.text(15.sp, p.ink)) } }
        }
        UiStyle.Rpg -> RpgBox(sk, LocalAgent.current.uppercase(), text, Modifier.padding(horizontal = 18.dp), right = false)
        else -> Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 44.dp)) {
            Box(Modifier.background(p.card, RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
                .border(1.dp, p.edge, RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)).padding(horizontal = 13.dp, vertical = 10.dp)) {
                SelectionContainer { Text(text, style = sk.text(15.sp, p.ink)) }
            }
        }
    }
}

/** RPG 对话框：上沿挂一块名牌，右下角闪烁 ▼。 */
@Composable
private fun RpgBox(sk: Skin, who: String, text: String, modifier: Modifier, right: Boolean) {
    val p = sk.p
    val blink by rememberInfiniteTransition(label = "blink").animateFloat(
        1f, 0f, infiniteRepeatable(tween(500, easing = Easing { if (it < 0.5f) 0f else 1f }), RepeatMode.Reverse), label = "b")
    Box(modifier.fillMaxWidth().padding(top = 10.dp)) {
        SkinBox(sk, Modifier.fillMaxWidth(), pad = PaddingValues(start = 10.dp, end = 10.dp, top = 14.dp, bottom = 10.dp)) {
            SelectionContainer { Text(text, style = sk.text(14.sp, p.ink)) }
            if (!right) Text("▼", style = sk.text(10.sp, p.ink), modifier = Modifier.align(Alignment.End).alpha(blink))
        }
        Text(who, style = sk.text(11.sp, p.card, FontWeight.Bold, 2.sp),
            modifier = Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart)
                .padding(horizontal = 10.dp).offset(y = (-9).dp).background(p.ink).padding(horizontal = 8.dp, vertical = 1.dp))
    }
}

@Composable
private fun SkinTool(sk: Skin, head: String, body: String, isResult: Boolean, isError: Boolean) {
    val p = sk.p
    var open by remember { mutableStateOf(false) }
    val first = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && it != "{" } ?: ""
    val color = if (isError) MaterialTheme.colorScheme.error else p.dim
    val line: @Composable () -> Unit = {
        if (sk.style.isNew) LToolLine(sk, head, first, isResult, isError) else when (sk.style) {
            UiStyle.Dune -> Text((if (isResult) "  ↳ " else "◇ ") + head.uppercase() + " · " + first,
                style = sk.text(11.sp, color, spacing = 1.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            UiStyle.Paper -> Text((if (isResult) "　" else "注 ") + head + " · " + first,
                style = sk.text(11.sp, color, italic = isResult), maxLines = 1, overflow = TextOverflow.Ellipsis)
            UiStyle.Brutal -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(" ${head.uppercase()} ", style = sk.text(10.sp, Color(0xFF111111), FontWeight.Black),
                    modifier = Modifier.background(if (isError) p.a2 else if (isResult) p.a4 else p.acc).border(2.dp, Color(0xFF111111)))
                Text("  $first", style = sk.text(11.sp, p.ink, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            UiStyle.Rpg -> Text((if (isResult) "  → " else "✦ 使用了 ") + head.uppercase() + "：" + first,
                style = sk.text(11.sp, color), maxLines = 1, overflow = TextOverflow.Ellipsis)
            else -> Box(Modifier.background(p.card, CircleShape).border(1.dp, p.edge, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp)) {
                Text((if (isResult) "↳ " else "⚡ ") + head + " · " + first, style = sk.text(11.sp, color), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = if (sk.style == UiStyle.Paper) 16.dp else 18.dp)) {
        line()
        if (open) SelectionContainer {
            Text(body, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = color),
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** 权限请求：固定在输入框上方，不用弹窗。 */
@Composable
fun SkinPermission(sk: Skin, req: Ev, onAllow: () -> Unit, onDeny: () -> Unit) {
    val p = sk.p
    val detail = (if (req.text.isNotBlank()) req.text + "\n" else "") + req.input
    if (sk.style.isNew) { LPermission(sk, req.tool, detail, onAllow, onDeny); return }
    val pad = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
    @Composable fun Detail(color: Color, bg: Color? = null) {
        Text("${req.tool}: $detail", style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = color),
            maxLines = 8, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).then(
                if (bg != null) Modifier.background(bg).border(2.dp, Color(0xFF111111)).padding(6.dp) else Modifier))
    }
    when (sk.style) {
        UiStyle.Dune -> Column(pad.background(p.card).border(1.dp, p.acc).drawBehind {   // 警示斜纹
            val step = 14.dp.toPx(); var x = -size.height
            while (x < size.width) {
                drawLine(p.acc.copy(alpha = 0.08f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = step / 2); x += step
            }
        }.padding(12.dp)) {
            Text("需要你的许可", style = sk.text(10.sp, p.acc, spacing = 4.sp))
            Detail(p.ink)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SkinButton(sk, "拒绝", false, Modifier.weight(1f), onClick = onDeny)
                SkinButton(sk, "允许", true, Modifier.weight(1f), onClick = onAllow)
            }
        }
        UiStyle.Paper -> Column(pad.border(1.dp, p.ink).background(p.bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("编 者 按 · 需要你的许可", style = sk.text(11.sp, p.ink, FontWeight.Black, 2.sp))
            HorizontalDivider(Modifier.padding(top = 4.dp), 1.dp, p.ink)
            Detail(p.ink)
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SkinButton(sk, "拒绝", false, onClick = onDeny)
                SkinButton(sk, "允许", true, onClick = onAllow)
            }
        }
        UiStyle.Brutal -> SkinBox(sk, pad, fill = p.a2) {
            Text("⚠ 需要你的许可", style = sk.text(16.sp, Color(0xFF111111), FontWeight.Black))
            Detail(Color(0xFF111111), Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SkinButton(sk, "拒绝", false, Modifier.weight(1f), onClick = onDeny)
                SkinButton(sk, "允许", true, Modifier.weight(1f), onClick = onAllow)
            }
        }
        UiStyle.Rpg -> SkinBox(sk, pad) {
            Text(LocalAgent.current.uppercase() + " 想要执行：", style = sk.text(13.sp, p.ink, FontWeight.Bold))
            Detail(p.ink)
            SkinButton(sk, "允许", true, onClick = onAllow)
            SkinButton(sk, "拒绝", false, onClick = onDeny)
        }
        else -> SkinBox(sk, pad, pad = PaddingValues(14.dp)) {
            Text(LocalAgent.current + " 需要你的许可", style = sk.text(14.sp, p.ink, FontWeight.SemiBold))
            Detail(p.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SkinButton(sk, "拒绝", false, Modifier.weight(1f), onClick = onDeny)
                SkinButton(sk, "允许", true, Modifier.weight(1f), onClick = onAllow)
            }
        }
    }
}

/** 输入栏：附件、输入框、发送/中断。 */
@Composable
fun SkinInput(sk: Skin, value: String, onChange: (String) -> Unit, busy: Boolean, canSend: Boolean,
              onAttach: () -> Unit, onSend: () -> Unit, onInterrupt: () -> Unit, mic: @Composable () -> Unit = {}) {
    if (sk.style.isNew) { LInput(sk, value, onChange, busy, canSend, onAttach, onSend, onInterrupt, mic); return }
    val p = sk.p
    val hint = when (sk.style) {
        UiStyle.Paper -> "写下你的话……"
        UiStyle.Rpg -> "> _"
        else -> "对 ${LocalAgent.current} 说…"
    }
    val field: @Composable (Modifier) -> Unit = { m ->
        BasicTextField(value, onChange, modifier = m, maxLines = 6,
            textStyle = sk.text(15.sp, if (sk.style == UiStyle.Brutal) Color(0xFF111111) else p.ink, italic = false),
            cursorBrush = SolidColor(p.acc),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(hint, style = sk.text(15.sp, if (sk.style == UiStyle.Brutal) Color(0xFF888888) else p.dim,
                        italic = sk.style == UiStyle.Paper))
                    inner()
                }
            })
    }
    val sendLabel = if (busy) "中断" else when (sk.style) { UiStyle.Rpg -> "A 发送"; UiStyle.Dune -> "发送"; else -> "发送" }
    val act = if (busy) onInterrupt else onSend
    val enabled = busy || canSend
    val outer = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
    when (sk.style) {
        UiStyle.Dune, UiStyle.Paper -> Column(outer.padding(horizontal = 14.dp)) {
            if (sk.style == UiStyle.Paper) { HorizontalDivider(thickness = 1.dp, color = p.ink); HorizontalDivider(Modifier.padding(top = 2.dp), 1.dp, p.ink) }
            else HorizontalDivider(thickness = 1.dp, color = p.edge)
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("附件", style = sk.text(12.sp, p.dim, spacing = if (sk.style == UiStyle.Dune) 2.sp else androidx.compose.ui.unit.TextUnit.Unspecified),
                    modifier = Modifier.clickable(onClick = onAttach).padding(end = 12.dp))
                field(Modifier.weight(1f)); mic()
                Text(sendLabel, style = sk.text(13.sp, p.acc, FontWeight.Bold, if (sk.style == UiStyle.Dune) 3.sp else androidx.compose.ui.unit.TextUnit.Unspecified),
                    modifier = Modifier.alpha(if (enabled) 1f else 0.4f).then(if (enabled) Modifier.clickable(onClick = act) else Modifier).padding(start = 12.dp))
            }
        }
        UiStyle.Brutal -> Row(outer.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SkinButton(sk, "📎", false, onClick = onAttach)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).background(Color.White).border(3.dp, p.ink).padding(9.dp)) { field(Modifier.fillMaxWidth()) }
            mic()
            Box(Modifier.alpha(if (enabled) 1f else 0.5f).padding(end = 3.dp, bottom = 3.dp).hardShadow(p.shadow, 3.dp)
                .background(if (busy) p.a2 else p.acc).border(3.dp, p.ink).then(if (enabled) Modifier.clickable(onClick = act) else Modifier)
                .padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text(sendLabel, style = sk.text(14.sp, Color(0xFF111111), FontWeight.Black))
            }
        }
        UiStyle.Rpg -> SkinBox(sk, outer.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 14.dp), pad = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("B 附件", style = sk.text(12.sp, p.dim), modifier = Modifier.clickable(onClick = onAttach).padding(end = 10.dp))
                field(Modifier.weight(1f)); mic()
                Text(sendLabel, style = sk.text(13.sp, p.ink, FontWeight.Bold),
                    modifier = Modifier.alpha(if (enabled) 1f else 0.4f).then(if (enabled) Modifier.clickable(onClick = act) else Modifier).padding(start = 10.dp))
            }
        }
        else -> Row(outer.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)
            .background(p.card, RoundedCornerShape(26.dp)).border(1.dp, p.edge, RoundedCornerShape(26.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📎", fontSize = 16.sp, modifier = Modifier.clickable(onClick = onAttach).padding(end = 10.dp))
            field(Modifier.weight(1f)); mic()
            Text(sendLabel, style = sk.text(14.sp, p.acc, FontWeight.SemiBold),
                modifier = Modifier.alpha(if (enabled) 1f else 0.4f).then(if (enabled) Modifier.clickable(onClick = act) else Modifier).padding(start = 10.dp))
        }
    }
}
