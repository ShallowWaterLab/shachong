package app.suishen.shachong

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.GenericShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate as drawRotate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 第二批七套主题：水墨、Windows 95、赛博霓虹、手账、瑞士网格、太空 HUD、黏土。
 * Themes.kt 里各个部件开头判断 sk.style.isNew，是就交给这里的 L* 函数画。
 */

val NewStyles = setOf(UiStyle.Ink, UiStyle.Win95, UiStyle.Neon, UiStyle.Journal, UiStyle.Swiss, UiStyle.Hud, UiStyle.Clay)
val UiStyle.isNew: Boolean get() = this in NewStyles

fun newPal(s: UiStyle, dark: Boolean): Pal = when (s) {
    // 宣纸、墨、印章红
    UiStyle.Ink -> if (dark) Pal(Color(0xFF15140F), Color(0xFF1E1C17), Color(0xFFE8E2D4), Color(0xFF8E877A),
        Color(0xFFD2483A), Color(0xFF15140F), Color(0xFF1B1A15), Color(0xFF6A645A))
    else Pal(Color(0xFFF2EDE3), Color(0xFFE6DFD1), Color(0xFF1F1D1A), Color(0xFF7A746A),
        Color(0xFFB22A1E), Color(0xFFF7F2E8), Color(0xFFF7F3EA), Color(0xFF3A3631))
    // 青绿桌面、灰窗口、藏青标题栏。深色是“夜间桌面”
    UiStyle.Win95 -> if (dark) Pal(Color(0xFF0A2E2E), Color(0xFF0A2E2E), Color(0xFF000000), Color(0xFF3A3A3A),
        Color(0xFF000080), Color.White, Color(0xFFB4B4B4), Color(0xFF6E6E6E), a2 = Color(0xFF1084D0))
    else Pal(Color(0xFF008080), Color(0xFF008080), Color(0xFF000000), Color(0xFF404040),
        Color(0xFF000080), Color.White, Color(0xFFC0C0C0), Color(0xFF808080), a2 = Color(0xFF1084D0))
    // 品红 + 青色霓虹
    UiStyle.Neon -> if (dark) Pal(Color(0xFF07060D), Color(0xFF0E0B1A), Color(0xFFE9E6FF), Color(0xFF8A83B5),
        Color(0xFFFF2E97), Color(0xFF07060D), Color(0xFF120F22), Color(0xFF00E5FF), a2 = Color(0xFF00E5FF), a3 = Color(0xFFB6FF3B))
    else Pal(Color(0xFFF1EFFA), Color(0xFFE6E2F6), Color(0xFF1A1033), Color(0xFF6A6290),
        Color(0xFFE0157E), Color.White, Color(0xFFFFFFFF), Color(0xFF00A6C8), a2 = Color(0xFF00A6C8), a3 = Color(0xFF5E9E00))
    // 本子底色 + 四种便利贴
    UiStyle.Journal -> if (dark) Pal(Color(0xFF22201C), Color(0xFF2B2823), Color(0xFFEDE6D6), Color(0xFF9E978A),
        Color(0xFFFF8C7A), Color(0xFF22201C), Color(0xFF5B5030), Color(0xFF6E675A),
        a2 = Color(0xFF5B3A40), a3 = Color(0xFF2F4B3A), a4 = Color(0xFF33435E))
    else Pal(Color(0xFFFBF7EE), Color(0xFFF3EDDF), Color(0xFF3B3A36), Color(0xFF8A857A),
        Color(0xFFE86A5C), Color.White, Color(0xFFFFF1A8), Color(0xFFD9D1C0),
        a2 = Color(0xFFFFD6DC), a3 = Color(0xFFCFEFD9), a4 = Color(0xFFD6E6FF))
    // 红黑白
    UiStyle.Swiss -> if (dark) Pal(Color(0xFF0E0E0E), Color(0xFF0E0E0E), Color(0xFFF2F2F2), Color(0xFF8C8C8C),
        Color(0xFFFF2A2A), Color.White, Color(0xFF161616), Color(0xFFF2F2F2))
    else Pal(Color(0xFFF4F4F0), Color(0xFFF4F4F0), Color(0xFF111111), Color(0xFF6B6B6B),
        Color(0xFFE3000F), Color.White, Color(0xFFFFFFFF), Color(0xFF111111))
    // 青色线框 + 琥珀色警示
    UiStyle.Hud -> if (dark) Pal(Color(0xFF050B12), Color(0xFF0A1520), Color(0xFFCFF6FF), Color(0xFF5C8CA0),
        Color(0xFF3EE6FF), Color(0xFF050B12), Color(0xCC0A1824), Color(0xFF1E5A70), a2 = Color(0xFFFFB13B))
    else Pal(Color(0xFFE9F1F5), Color(0xFFDCE8EE), Color(0xFF0B2A3A), Color(0xFF5A7A8A),
        Color(0xFF0090B8), Color.White, Color(0xE6F5FAFC), Color(0xFF7FB3C6), a2 = Color(0xFFD97A00))
    // 薰衣草黏土：卡片和底色同色，靠亮暗两道阴影立起来。a2=亮影 a3=暗影
    UiStyle.Clay -> if (dark) Pal(Color(0xFF2A2638), Color(0xFF2A2638), Color(0xFFEAE5F7), Color(0xFF9C95B5),
        Color(0xFFA68BFF), Color(0xFF1C1926), Color(0xFF2A2638), Color(0xFF3A3550),
        a2 = Color(0xFF3A3550), a3 = Color(0xFF16141F), a4 = Color(0xFFFF8FA3))
    else Pal(Color(0xFFEEE7F7), Color(0xFFEEE7F7), Color(0xFF3D3654), Color(0xFF8B83A3),
        Color(0xFF8B6CF0), Color.White, Color(0xFFEEE7F7), Color(0xFFD8CFE8),
        a2 = Color(0xFFFFFFFF), a3 = Color(0xFFC9BEDB), a4 = Color(0xFFFF7A90))
    else -> palFor(UiStyle.Dune, dark)
}

fun newFont(s: UiStyle): FontFamily? = when (s) {
    UiStyle.Ink -> FontFamily.Serif
    UiStyle.Neon, UiStyle.Hud -> FontFamily.Monospace
    UiStyle.Journal -> FontFamily.Cursive
    UiStyle.Swiss -> FontFamily.SansSerif
    else -> null
}

// ---------------- 特殊效果 ----------------

private val W95Light = Color(0xFFFFFFFF)
private val W95Dark = Color(0xFF808080)
private val W95Black = Color(0xFF000000)
internal val W95Title = Brush.horizontalGradient(listOf(Color(0xFF000080), Color(0xFF1084D0)))

/** Windows 95 的立体边框：凸起时左上亮、右下暗；凹下时反过来。 */
fun Modifier.bevel(raised: Boolean = true) = drawBehind {
    val w = size.width; val h = size.height; val s = 1.dp.toPx()
    val tl = if (raised) W95Light else W95Dark; val br = if (raised) W95Black else W95Light
    val tl2 = if (raised) Color(0xFFDFDFDF) else W95Black; val br2 = if (raised) W95Dark else Color(0xFFDFDFDF)
    drawRect(tl, Offset.Zero, Size(w, s)); drawRect(tl, Offset.Zero, Size(s, h))
    drawRect(br, Offset(0f, h - s), Size(w, s)); drawRect(br, Offset(w - s, 0f), Size(s, h))
    drawRect(tl2, Offset(s, s), Size(w - 2 * s, s)); drawRect(tl2, Offset(s, s), Size(s, h - 2 * s))
    drawRect(br2, Offset(s, h - 2 * s), Size(w - 2 * s, s)); drawRect(br2, Offset(w - 2 * s, s), Size(s, h - 2 * s))
}

/** 霓虹发光：一圈圈越来越淡的描边。 */
fun Modifier.glow(shape: Shape, c: Color, w: Dp = 1.dp) = drawBehind {
    val o = shape.createOutline(size, layoutDirection, this)
    for (i in 4 downTo 1) drawOutline(o, c.copy(alpha = 0.07f * (5 - i)), style = Stroke(w.toPx() + i * 3.dp.toPx()))
    drawOutline(o, c, style = Stroke(w.toPx()))
}

/** HUD：只画四个角。 */
fun Modifier.corners(c: Color, len: Dp = 10.dp, w: Dp = 1.5.dp) = drawBehind {
    val l = len.toPx(); val s = w.toPx(); val W = size.width; val H = size.height
    drawRect(c, Offset(0f, 0f), Size(l, s)); drawRect(c, Offset(0f, 0f), Size(s, l))
    drawRect(c, Offset(W - l, 0f), Size(l, s)); drawRect(c, Offset(W - s, 0f), Size(s, l))
    drawRect(c, Offset(0f, H - s), Size(l, s)); drawRect(c, Offset(0f, H - l), Size(s, l))
    drawRect(c, Offset(W - l, H - s), Size(l, s)); drawRect(c, Offset(W - s, H - l), Size(s, l))
}

/** 黏土：左上亮影、右下暗影，让卡片像从底色里鼓出来。 */
fun Modifier.clay(fill: Color, light: Color, dark: Color, r: Dp = 22.dp, d: Dp = 6.dp) = drawBehind {
    val rr = r.toPx(); val o = d.toPx()
    drawIntoCanvas { c ->
        val p = android.graphics.Paint().apply { isAntiAlias = true; color = fill.toArgb() }
        p.setShadowLayer(o * 1.6f, -o, -o, light.toArgb())
        c.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, rr, rr, p)
        p.setShadowLayer(o * 1.6f, o, o, dark.toArgb())
        c.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, rr, rr, p)
    }
}

/** 手账：卡片顶上贴一条半透明纸胶带。 */
fun Modifier.tape(c: Color) = drawBehind {
    val tw = 46.dp.toPx(); val th = 14.dp.toPx()
    drawRotate(-4f, Offset(size.width / 2, 0f)) {
        drawRect(c.copy(alpha = 0.55f), Offset(size.width / 2 - tw / 2, -th / 2), Size(tw, th))
    }
}

/** 撕下来的便条：下边是锯齿。 */
val TornShape = GenericShape { size, _ ->
    val step = 14f
    moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height - step)
    var x = size.width; var up = true
    while (x > 0) { x -= step; lineTo(x.coerceAtLeast(0f), if (up) size.height else size.height - step); up = !up }
    close()
}

internal val NeonCut = CutCornerShape(topEnd = 12.dp, bottomStart = 12.dp)
internal val NeonGrad = Brush.horizontalGradient(listOf(Color(0xFFFF2E97), Color(0xFF00E5FF)))

/** 手账便利贴按序号换颜色，再左右歪一点。 */
internal fun noteColor(p: Pal, i: Int) = listOf(p.card, p.a2, p.a3, p.a4)[((i % 4) + 4) % 4]
private fun noteTilt(i: Int) = if (i % 2 == 0) -1.2f else 1.1f

private fun Skin.t(size: TextUnit, color: Color = p.ink, weight: FontWeight? = null,
                   spacing: TextUnit = TextUnit.Unspecified, italic: Boolean = false) = text(size, color, weight, spacing, italic)

// ---------------- 卡片和按钮 ----------------

@Composable
fun LBox(sk: Skin, modifier: Modifier, fill: Color?, click: Modifier, pad: PaddingValues, index: Int = 0,
         content: @Composable ColumnScope.() -> Unit) {
    val p = sk.p
    val m = when (sk.style) {
        UiStyle.Ink -> modifier.background(fill ?: p.card).drawBehind {   // 左边一笔浓墨
            drawRect(Brush.verticalGradient(listOf(p.ink.copy(alpha = 0.85f), p.ink.copy(alpha = 0.15f))),
                Offset.Zero, Size(3.dp.toPx(), size.height))
        }
        UiStyle.Win95 -> modifier.background(fill ?: p.card).bevel(true)
        UiStyle.Neon -> modifier.glow(NeonCut, p.edge).background(fill ?: p.card, NeonCut)
        UiStyle.Journal -> modifier.rotate(noteTilt(index)).background(fill ?: noteColor(p, index)).tape(p.acc)
        UiStyle.Swiss -> modifier.background(fill ?: p.card).drawBehind { drawRect(p.ink, Offset.Zero, Size(size.width, 3.dp.toPx())) }
        UiStyle.Hud -> modifier.background(fill ?: p.card).border(1.dp, p.edge.copy(alpha = 0.6f)).corners(p.acc)
        UiStyle.Clay -> modifier.padding(4.dp).clay(fill ?: p.card, p.a2, p.a3).background(fill ?: p.card, RoundedCornerShape(22.dp))
        else -> modifier
    }
    Column(m.then(click).padding(pad), content = content)
}

@Composable
fun LButton(sk: Skin, label: String, primary: Boolean, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val p = sk.p
    val a = Modifier.alpha(if (enabled) 1f else 0.45f)
    val click = if (enabled) Modifier.clickable(onClick = onClick) else Modifier
    val inner = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
    when (sk.style) {
        UiStyle.Ink -> Box(modifier.then(a).then(if (primary) Modifier.background(p.acc, RoundedCornerShape(3.dp)) else Modifier
            .drawBehind { drawRect(p.ink, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) })
            .then(click).then(inner), contentAlignment = Alignment.Center) {
            Text(label, style = sk.t(14.sp, if (primary) p.onAcc else p.ink, FontWeight.Bold, 4.sp))
        }
        UiStyle.Win95 -> Box(modifier.then(a).background(p.card).bevel(true).then(click)
            .padding(horizontal = 18.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
            Text(label, style = sk.t(14.sp, Color.Black, if (primary) FontWeight.Bold else null))
        }
        UiStyle.Neon -> Box(modifier.then(a).then(if (primary) Modifier.background(NeonGrad, NeonCut) else Modifier.glow(NeonCut, p.edge))
            .clip(NeonCut).then(click).then(inner), contentAlignment = Alignment.Center) {
            Text(label.uppercase(), style = sk.t(13.sp, if (primary) Color(0xFF07060D) else p.edge, FontWeight.Bold, 2.sp))
        }
        UiStyle.Journal -> Box(modifier.then(a).rotate(if (primary) -1.5f else 1f)
            .background(if (primary) p.acc else p.a3).then(click).then(inner), contentAlignment = Alignment.Center) {
            Text(label, style = sk.t(15.sp, if (primary) Color.White else p.ink, FontWeight.Bold))
        }
        UiStyle.Swiss -> Box(modifier.then(a).then(if (primary) Modifier.background(p.acc) else Modifier.border(2.dp, p.ink))
            .then(click).padding(horizontal = 18.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
            Text(label, style = sk.t(14.sp, if (primary) Color.White else p.ink, FontWeight.Black, (-0.3).sp))
        }
        UiStyle.Hud -> Box(modifier.then(a).then(if (primary) Modifier.background(p.acc.copy(alpha = 0.18f)) else Modifier)
            .border(1.dp, if (primary) p.acc else p.edge).corners(p.acc, 6.dp).then(click).then(inner), contentAlignment = Alignment.Center) {
            Text("[ " + label + " ]", style = sk.t(13.sp, if (primary) p.acc else p.ink, FontWeight.Bold, 1.sp))
        }
        UiStyle.Clay -> {
            val fill = if (primary) p.acc else p.card
            Box(modifier.then(a).padding(3.dp).clay(fill, p.a2, p.a3, 20.dp, 4.dp).background(fill, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp)).then(click).padding(horizontal = 18.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(label, style = sk.t(14.sp, if (primary) Color.White else p.ink, FontWeight.Bold))
            }
        }
        else -> {}
    }
}

// ---------------- 背景 ----------------

@Composable
fun LBackgroundDeco(sk: Skin) {
    val p = sk.p
    when (sk.style) {
        UiStyle.Ink -> Canvas(Modifier.fillMaxSize()) {   // 远山两层淡墨，右上一轮淡红日
            val w = size.width; val h = size.height
            drawCircle(p.acc.copy(alpha = 0.10f), w * 0.13f, Offset(w * 0.82f, h * 0.16f))
            drawOval(p.ink.copy(alpha = 0.05f), Offset(-w * 0.3f, h * 0.80f), Size(w * 1.1f, h * 0.5f))
            drawOval(p.ink.copy(alpha = 0.08f), Offset(w * 0.25f, h * 0.86f), Size(w * 1.0f, h * 0.4f))
        }
        UiStyle.Neon -> Canvas(Modifier.fillMaxSize()) {   // 扫描线 + 地平线透视网格
            val w = size.width; val h = size.height
            var y = 0f; val step = 3.dp.toPx()
            while (y < h) { drawRect(Color.White.copy(alpha = if (sk.dark) 0.025f else 0.05f), Offset(0f, y), Size(w, 1f)); y += step }
            val top = h * 0.82f
            for (i in 0..8) { val yy = top + (h - top) * (i / 8f) * (i / 8f); drawLine(p.acc.copy(alpha = 0.22f), Offset(0f, yy), Offset(w, yy), 1.5f) }
            for (i in -8..8) drawLine(p.acc.copy(alpha = 0.18f), Offset(w / 2 + i * w * 0.04f, top), Offset(w / 2 + i * w * 0.22f, h), 1.5f)
        }
        UiStyle.Journal -> Canvas(Modifier.fillMaxSize()) {   // 点阵本
            val s = 18.dp.toPx(); var y = s
            while (y < size.height) { var x = s; while (x < size.width) { drawCircle(p.edge, 1.3f, Offset(x, y)); x += s }; y += s }
        }
        UiStyle.Swiss -> Canvas(Modifier.fillMaxSize()) {   // 左下角一块红色四分之一圆 + 竖向网格
            val w = size.width; val h = size.height
            drawCircle(p.acc, w * 0.5f, Offset(-w * 0.08f, h + w * 0.08f))
            for (i in 1..3) drawRect(p.ink.copy(alpha = 0.05f), Offset(w * i / 4f, 0f), Size(1f, h))
        }
        UiStyle.Hud -> Canvas(Modifier.fillMaxSize()) {   // 网格 + 底部雷达弧
            val w = size.width; val h = size.height; val s = 28.dp.toPx()
            var x = 0f; while (x < w) { drawRect(p.edge.copy(alpha = 0.12f), Offset(x, 0f), Size(1f, h)); x += s }
            var y = 0f; while (y < h) { drawRect(p.edge.copy(alpha = 0.12f), Offset(0f, y), Size(w, 1f)); y += s }
            for (i in 1..3) drawCircle(p.acc.copy(alpha = 0.08f), w * 0.3f * i, Offset(w / 2, h * 1.05f), style = Stroke(1.5f))
        }
        UiStyle.Clay -> Canvas(Modifier.fillMaxSize()) {   // 两团柔和的彩色
            val w = size.width; val h = size.height
            drawCircle(Brush.radialGradient(listOf(p.acc.copy(alpha = 0.16f), Color.Transparent), Offset(w * 0.1f, h * 0.15f), w * 0.6f), w * 0.6f, Offset(w * 0.1f, h * 0.15f))
            drawCircle(Brush.radialGradient(listOf(p.a4.copy(alpha = 0.14f), Color.Transparent), Offset(w * 0.9f, h * 0.8f), w * 0.6f), w * 0.6f, Offset(w * 0.9f, h * 0.8f))
        }
        else -> {}
    }
}

// ---------------- 顶栏 ----------------

@Composable
fun LTopBar(sk: Skin, title: String, subtitle: String, onBack: (() -> Unit)?, actions: List<Pair<String, () -> Unit>>, masthead: Boolean,
            menu: List<TopMenuItem> = emptyList()) {
    val p = sk.p
    @Composable fun Actions(color: Color, upper: Boolean = false, weight: FontWeight? = null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            actions.forEach { (label, act) ->
                Text(if (upper) label.uppercase() else label, style = sk.t(13.sp, color, weight),
                    modifier = Modifier.clickable(onClick = act).padding(horizontal = 7.dp, vertical = 6.dp))
            }
            SkinMoreButton(sk, color, menu)
        }
    }
    @Composable fun Back(color: Color) {
        if (onBack != null) Text("←", style = sk.t(20.sp, color), modifier = Modifier.clickable(onClick = onBack).padding(end = 10.dp))
    }
    when (sk.style) {
        UiStyle.Ink -> Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Box(Modifier.size(26.dp).background(p.acc, RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {   // 印章
                    Text("沙", style = sk.t(15.sp, p.onAcc, FontWeight.Bold))
                }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(title, style = sk.t(if (masthead) 20.sp else 17.sp, p.ink, FontWeight.Bold, 4.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, style = sk.t(11.sp, p.dim, spacing = 2.sp), maxLines = 1)
                }
                Actions(p.acc)
            }
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(2.dp).background(Brush.horizontalGradient(listOf(p.ink.copy(alpha = 0.7f), Color.Transparent))))
        }
        UiStyle.Win95 -> Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp).background(p.card).bevel(true).padding(3.dp)) {
            Row(Modifier.fillMaxWidth().background(W95Title).padding(horizontal = 4.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) Box(Modifier.size(22.dp).background(p.card).bevel(true).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                    Text("◀", style = sk.t(10.sp, Color.Black))
                }
                Text((if (masthead) "🖥 " else "  ") + title, style = sk.t(14.sp, Color.White, FontWeight.Bold), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
                Box(Modifier.size(22.dp).background(p.card).bevel(true), contentAlignment = Alignment.Center) { Text("×", style = sk.t(13.sp, Color.Black, FontWeight.Bold)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {   // 菜单栏
                actions.forEach { (label, act) ->
                    Text(label, style = sk.t(13.sp, Color.Black).copy(textDecoration = TextDecoration.Underline),
                        modifier = Modifier.clickable(onClick = act).padding(horizontal = 8.dp, vertical = 4.dp))
                }
                SkinMoreButton(sk, Color.Black, menu, label = "菜单(M)")
                Spacer(Modifier.weight(1f))
                if (subtitle.isNotBlank()) Text(subtitle, style = sk.t(11.sp, p.dim), maxLines = 1,
                    modifier = Modifier.padding(end = 4.dp).background(p.card).bevel(false).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        UiStyle.Neon -> Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.edge)
                Column(Modifier.weight(1f)) {
                    Text("// " + title.uppercase(), style = sk.t(if (masthead) 18.sp else 15.sp, p.acc, FontWeight.Bold, 2.sp).copy(
                        shadow = androidx.compose.ui.graphics.Shadow(p.acc, Offset.Zero, 18f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text("> " + subtitle, style = sk.t(11.sp, p.edge, spacing = 1.sp), maxLines = 1)
                }
                Actions(p.edge, upper = true)
            }
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(1.dp).background(NeonGrad))
        }
        UiStyle.Journal -> Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.ink)
                Column(Modifier.weight(1f)) {
                    Box(Modifier.drawBehind {   // 标题下面一道荧光笔
                        drawRect(p.acc.copy(alpha = 0.3f), Offset(0f, size.height * 0.55f), Size(size.width, size.height * 0.4f))
                    }) { Text(title, style = sk.t(if (masthead) 24.sp else 19.sp, p.ink, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (subtitle.isNotBlank()) Text(subtitle, style = sk.t(12.sp, p.dim), maxLines = 1)
                }
                Actions(p.acc, weight = FontWeight.Bold)
            }
        }
        UiStyle.Swiss -> Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Back(p.ink)
                Spacer(Modifier.weight(1f)); Actions(p.ink, weight = FontWeight.Bold)
            }
            Text(title, style = sk.t(if (masthead) 34.sp else 24.sp, p.ink, FontWeight.Black, (-1).sp).copy(lineHeight = if (masthead) 36.sp else 28.sp),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(p.acc)); Text("  $subtitle", style = sk.t(12.sp, p.ink, FontWeight.Bold), maxLines = 1)
            }
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(2.dp).background(p.ink))
        }
        UiStyle.Hud -> Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp).corners(p.acc, 12.dp).padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Back(p.acc)
                Column(Modifier.weight(1f)) {
                    Text("◢ " + title.uppercase(), style = sk.t(15.sp, p.acc, FontWeight.Bold, 2.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("SYS ONLINE · " + subtitle.uppercase(), style = sk.t(10.sp, p.dim, spacing = 1.sp), maxLines = 1)
                }
                Actions(p.ink, upper = true)
            }
        }
        UiStyle.Clay -> Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp).padding(4.dp)
            .clay(p.card, p.a2, p.a3, 26.dp).background(p.card, RoundedCornerShape(26.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Back(p.ink)
            Column(Modifier.weight(1f)) {
                Text(title, style = sk.t(17.sp, p.ink, FontWeight.ExtraBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = sk.t(11.sp, p.dim), maxLines = 1)
            }
            Actions(p.acc, weight = FontWeight.Bold)
        }
        else -> {}
    }
}

// ---------------- 项目标签 ----------------

@Composable
internal fun LTabs(sk: Skin, tabs: List<TabCell>) {
    val p = sk.p
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(
        if (sk.style == UiStyle.Win95) 0.dp else 10.dp)) {
        tabs.forEachIndexed { i, c ->
            val n = c.name; val on = c.on
            val m = c.tap
            when (sk.style) {
                UiStyle.Ink -> Text(n, style = sk.t(15.sp, if (on) p.acc else p.dim, if (on) FontWeight.Bold else null, 4.sp),
                    modifier = m.drawBehind { if (on) drawRect(p.acc, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx())) }.padding(vertical = 4.dp, horizontal = 4.dp))
                UiStyle.Win95 -> Box(m.offset(y = if (on) 0.dp else 2.dp).background(p.card).bevel(true).padding(horizontal = 14.dp, vertical = if (on) 6.dp else 4.dp)) {
                    Text(n, style = sk.t(13.sp, Color.Black, if (on) FontWeight.Bold else null))
                }
                UiStyle.Neon -> Box(m.then(if (on) Modifier.background(p.acc, NeonCut) else Modifier.glow(NeonCut, p.edge)).padding(horizontal = 14.dp, vertical = 5.dp)) {
                    Text(n.uppercase(), style = sk.t(12.sp, if (on) Color(0xFF07060D) else p.edge, FontWeight.Bold, 2.sp))
                }
                UiStyle.Journal -> Box(m.rotate(noteTilt(i)).background(if (on) p.acc else noteColor(p, i + 1)).padding(horizontal = 14.dp, vertical = 5.dp)) {
                    Text(n, style = sk.t(15.sp, if (on) Color.White else p.ink, FontWeight.Bold))
                }
                UiStyle.Swiss -> Text(n.uppercase(), style = sk.t(14.sp, if (on) p.acc else p.ink, FontWeight.Black),
                    modifier = m.padding(end = 8.dp, top = 4.dp, bottom = 4.dp))
                UiStyle.Hud -> Box(m.border(1.dp, if (on) p.acc else p.edge).then(if (on) Modifier.background(p.acc.copy(alpha = 0.15f)) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text((if (on) "▸ " else "  ") + n.uppercase(), style = sk.t(12.sp, if (on) p.acc else p.dim, FontWeight.Bold, 1.sp))
                }
                UiStyle.Clay -> {
                    val f = if (on) p.acc else p.card
                    Box(m.padding(3.dp).clay(f, p.a2, p.a3, 18.dp, 3.dp).background(f, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(n, style = sk.t(13.sp, if (on) Color.White else p.ink, FontWeight.Bold))
                    }
                }
                else -> {}
            }
        }
    }
}

// ---------------- 会话列表 ----------------

@Composable
fun LSessionItem(sk: Skin, index: Int, title: String, meta: String, live: Boolean, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    val p = sk.p
    val click = Modifier.tapHold(onClick, onLongClick)
    when (sk.style) {
        UiStyle.Swiss -> Row(Modifier.fillMaxWidth().then(click).padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text("%02d".format(index + 1), style = sk.t(26.sp, if (live) p.acc else p.ink, FontWeight.Black, (-1).sp), modifier = Modifier.width(56.dp))
            Column(Modifier.weight(1f).drawBehind { drawRect(p.ink, Offset.Zero, Size(size.width, 1.dp.toPx())) }.padding(top = 6.dp)) {
                Text(title, style = sk.t(15.sp, p.ink, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(meta, style = sk.t(11.sp, p.dim))
            }
        }
        UiStyle.Hud -> LBox(sk, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp), null, click,
            PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LOG-%03d".format(index + 1), style = sk.t(10.sp, p.acc, FontWeight.Bold, 1.sp))
                Spacer(Modifier.weight(1f))
                Text(if (live) "● ACTIVE" else "○ STANDBY", style = sk.t(10.sp, if (live) p.a2 else p.dim, spacing = 1.sp))
            }
            Text(title, style = sk.t(14.sp, p.ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(meta, style = sk.t(10.sp, p.dim))
        }
        UiStyle.Win95 -> LBox(sk, Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp), null, click,
            PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (live) "⏳" else "📄", fontSize = 18.sp, modifier = Modifier.padding(end = 8.dp))
                Column {
                    Text(title, style = sk.t(14.sp, Color.Black), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(meta, style = sk.t(11.sp, p.dim))
                }
            }
        }
        else -> LBox(sk, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = if (sk.style == UiStyle.Journal) 16.dp else 12.dp),
            null, click, PaddingValues(horizontal = 14.dp, vertical = 11.dp), index) {
            val pre = when (sk.style) { UiStyle.Ink -> "卷${cnNum(index + 1)}　"; UiStyle.Neon -> "[%02d] ".format(index + 1); else -> "" }
            Text(pre + title, style = sk.t(15.sp, if (sk.style == UiStyle.Neon) p.ink else p.ink,
                if (sk.style == UiStyle.Clay || sk.style == UiStyle.Journal) FontWeight.Bold else null), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(meta + if (live) (if (sk.style == UiStyle.Neon) "  ▲ LIVE" else "  · 进行中") else "",
                style = sk.t(11.sp, if (sk.style == UiStyle.Neon) p.edge else p.dim))
        }
    }
}

fun cnNum(n: Int): String {
    val d = "〇一二三四五六七八九"
    return when {
        n < 10 -> d[n].toString()
        n < 20 -> "十" + (if (n % 10 == 0) "" else d[n % 10].toString())
        n < 100 -> d[n / 10].toString() + "十" + (if (n % 10 == 0) "" else d[n % 10].toString())
        else -> n.toString()
    }
}

@Composable
fun LFab(sk: Skin, modifier: Modifier, onClick: () -> Unit) {
    val p = sk.p
    when (sk.style) {
        UiStyle.Ink -> Box(modifier.size(60.dp).rotate(-6f).background(p.acc, RoundedCornerShape(4.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Text("新\n篇", style = sk.t(15.sp, p.onAcc, FontWeight.Bold).copy(lineHeight = 17.sp), textAlign = TextAlign.Center)
        }
        UiStyle.Win95 -> Box(modifier.background(p.card).bevel(true).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text("🪟 新会话", style = sk.t(14.sp, Color.Black, FontWeight.Bold))
        }
        UiStyle.Swiss -> Box(modifier.size(64.dp).background(p.acc).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Text("+", style = sk.t(34.sp, Color.White, FontWeight.Black))
        }
        else -> LButton(sk, when (sk.style) { UiStyle.Neon -> "+ NEW"; UiStyle.Hud -> "新会话"; UiStyle.Journal -> "✎ 新的一页"; else -> "＋ 新会话" },
            true, modifier, true, onClick)
    }
}

// ---------------- 对话 ----------------

@Composable
fun LUser(sk: Skin, text: String) {
    val p = sk.p
    when (sk.style) {
        UiStyle.Ink -> Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.Top) {
                SelectionContainer(Modifier.weight(1f, fill = false)) { Text(text, style = sk.t(15.sp, p.ink), textAlign = TextAlign.End) }
                Box(Modifier.padding(start = 8.dp).size(20.dp).border(1.5.dp, p.acc, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
                    Text("问", style = sk.t(11.sp, p.acc, FontWeight.Bold))
                }
            }
        }
        UiStyle.Win95 -> Row(Modifier.fillMaxWidth().padding(start = 50.dp, end = 10.dp), horizontalArrangement = Arrangement.End) {
            Column(Modifier.background(Color(0xFFFFFFE1)).border(1.dp, Color.Black).padding(horizontal = 10.dp, vertical = 7.dp)) {   // 黄色提示气泡
                SelectionContainer { Text(text, style = sk.t(14.sp, Color.Black)) }
            }
        }
        UiStyle.Neon -> Row(Modifier.fillMaxWidth().padding(start = 50.dp, end = 14.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.background(p.acc.copy(alpha = 0.16f), NeonCut).glow(NeonCut, p.acc).padding(horizontal = 12.dp, vertical = 8.dp)) {
                SelectionContainer { Text(text, style = sk.t(14.sp, p.ink)) }
            }
        }
        UiStyle.Journal -> Row(Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, top = 6.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.rotate(1.2f).background(p.a2).tape(p.a4).padding(horizontal = 12.dp, vertical = 10.dp)) {
                SelectionContainer { Text(text, style = sk.t(15.sp, p.ink)) }
            }
        }
        UiStyle.Swiss -> Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text("你", style = sk.t(12.sp, p.acc, FontWeight.Black), modifier = Modifier.width(40.dp))
            SelectionContainer(Modifier.weight(1f)) { Text(text, style = sk.t(16.sp, p.ink, FontWeight.Bold)) }
        }
        UiStyle.Hud -> Column(Modifier.fillMaxWidth().padding(start = 50.dp, end = 14.dp), horizontalAlignment = Alignment.End) {
            Text("OPERATOR ▸", style = sk.t(9.sp, p.a2, FontWeight.Bold, 1.sp))
            Box(Modifier.border(1.dp, p.a2.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                SelectionContainer { Text(text, style = sk.t(14.sp, p.ink)) }
            }
        }
        UiStyle.Clay -> Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 12.dp), horizontalArrangement = Arrangement.End) {
            Box(Modifier.padding(3.dp).clay(p.acc, p.a2, p.a3, 22.dp, 4.dp).background(p.acc, RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer { Text(text, style = sk.t(15.sp, Color.White)) }
            }
        }
        else -> {}
    }
}

@Composable
fun LClaude(sk: Skin, text: String) {
    val p = sk.p
    when (sk.style) {
        UiStyle.Ink -> Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
            Box(Modifier.padding(end = 10.dp, top = 3.dp).size(20.dp).background(p.acc, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
                Text("答", style = sk.t(11.sp, p.onAcc, FontWeight.Bold))
            }
            SelectionContainer { Text(text, style = sk.t(15.sp, p.ink).copy(lineHeight = 27.sp)) }
        }
        UiStyle.Win95 -> Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 30.dp)) {
            Column(Modifier.background(Color.White).bevel(false).padding(horizontal = 10.dp, vertical = 8.dp)) {   // 凹下的白色文本框
                SelectionContainer { Text(text, style = sk.t(14.sp, Color.Black)) }
            }
        }
        UiStyle.Neon -> Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 30.dp)) {
            Column(Modifier.background(p.card, NeonCut).glow(NeonCut, p.edge).padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text("> " + LocalAgent.current.uppercase(), style = sk.t(10.sp, p.edge, FontWeight.Bold, 2.sp))
                SelectionContainer { Text(text, style = sk.t(14.sp, p.ink)) }
            }
        }
        UiStyle.Journal -> Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp).drawBehind {   // 横线纸
            val step = 26.sp.toPx(); var y = step
            while (y < size.height) { drawRect(p.edge.copy(alpha = 0.7f), Offset(0f, y), Size(size.width, 1f)); y += step }
            drawRect(p.acc.copy(alpha = 0.5f), Offset(0f, 0f), Size(1.5f, size.height))
        }.padding(start = 10.dp)) {
            SelectionContainer { Text(text, style = sk.t(15.sp, p.ink).copy(lineHeight = 26.sp)) }
        }
        UiStyle.Swiss -> Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text(LocalAgent.current.take(1), style = sk.t(12.sp, p.ink, FontWeight.Black), modifier = Modifier.width(40.dp))
            SelectionContainer(Modifier.weight(1f)) { Text(text, style = sk.t(15.sp, p.ink).copy(lineHeight = 24.sp)) }
        }
        UiStyle.Hud -> Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 30.dp)) {
            Text("◂ SHIP AI", style = sk.t(9.sp, p.acc, FontWeight.Bold, 1.sp))
            LBox(sk, Modifier, null, Modifier, PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                SelectionContainer { Text(text, style = sk.t(14.sp, p.ink)) }
            }
        }
        UiStyle.Clay -> Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 44.dp)) {
            Box(Modifier.padding(3.dp).clay(p.card, p.a2, p.a3, 22.dp, 4.dp).background(p.card, RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer { Text(text, style = sk.t(15.sp, p.ink)) }
            }
        }
        else -> {}
    }
}

/** 工具调用那一行（点开看详情由调用方负责）。 */
@Composable
fun LToolLine(sk: Skin, head: String, first: String, isResult: Boolean, isError: Boolean) {
    val p = sk.p
    val color = if (isError) MaterialTheme.colorScheme.error else p.dim
    val s = sk.t(11.sp, color)
    when (sk.style) {
        UiStyle.Ink -> Text((if (isResult) "　└ " else "　◎ ") + head + "　" + first, style = s, maxLines = 1, overflow = TextOverflow.Ellipsis)
        UiStyle.Win95 -> Text((if (isResult) "   └ " else "⚙ ") + head + ": " + first, style = sk.t(11.sp, if (isError) Color(0xFF800000) else Color(0xFF202020)),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(p.card).bevel(!isResult).padding(horizontal = 6.dp, vertical = 2.dp))
        UiStyle.Neon -> Text((if (isResult) "  <- " else "$ exec ") + head.lowercase() + " " + first, style = sk.t(11.sp, if (isError) p.acc else p.a3),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        UiStyle.Journal -> Text((if (isResult) "   ↳ " else "✎ ") + head + " · " + first, style = s, maxLines = 1, overflow = TextOverflow.Ellipsis)
        UiStyle.Swiss -> Text((if (isResult) "→ " else "■ ") + head.uppercase() + "  " + first, style = sk.t(11.sp, color, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        UiStyle.Hud -> Text((if (isResult) "  ⟵ RET " else "⟶ CALL ") + head.uppercase() + " :: " + first, style = sk.t(10.sp, if (isError) p.a2 else p.dim, spacing = 0.5.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        UiStyle.Clay -> Box(Modifier.background(p.a3.copy(alpha = 0.35f), CircleShape).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Text((if (isResult) "↳ " else "🔧 ") + head + " · " + first, style = s, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        else -> {}
    }
}

/** 权限请求卡片。 */
@Composable
fun LPermission(sk: Skin, tool: String, detail: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    val p = sk.p
    val pad = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
    val title = when (sk.style) {
        UiStyle.Ink -> "请　示"
        UiStyle.Win95 -> "⚠ 安全警告"
        UiStyle.Neon -> "!! ACCESS REQUEST"
        UiStyle.Journal -> "等一下！要你点头 ✋"
        UiStyle.Swiss -> "需要许可"
        UiStyle.Hud -> "⚠ AUTHORIZATION REQUIRED"
        else -> LocalAgent.current + " 需要你的许可"
    }
    val body: @Composable ColumnScope.() -> Unit = {
        Text(title, style = sk.t(if (sk.style == UiStyle.Swiss) 20.sp else 14.sp,
            when (sk.style) { UiStyle.Neon -> p.acc; UiStyle.Hud -> p.a2; UiStyle.Win95 -> Color.Black; UiStyle.Ink -> p.acc; else -> p.ink },
            FontWeight.Bold, if (sk.style == UiStyle.Ink) 6.sp else TextUnit.Unspecified))
        Text("$tool: $detail", style = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            color = if (sk.style == UiStyle.Win95) Color.Black else p.ink), maxLines = 8, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).then(
                if (sk.style == UiStyle.Win95) Modifier.background(Color.White).bevel(false).padding(6.dp) else Modifier))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LButton(sk, if (sk.style == UiStyle.Ink) "驳回" else "拒绝", false, Modifier.weight(1f), true, onDeny)
            LButton(sk, if (sk.style == UiStyle.Ink) "准" else "允许", true, Modifier.weight(1f), true, onAllow)
        }
    }
    when (sk.style) {
        UiStyle.Hud -> Column(pad.background(p.card).border(1.dp, p.a2).drawBehind {   // 琥珀色警示斜纹
            val step = 14.dp.toPx(); var x = -size.height
            while (x < size.width) { drawLine(p.a2.copy(alpha = 0.10f), Offset(x, size.height), Offset(x + size.height, 0f), step / 2); x += step }
        }.padding(12.dp), content = body)
        UiStyle.Win95 -> Column(pad.background(p.card).bevel(true).padding(3.dp)) {
            Box(Modifier.fillMaxWidth().background(W95Title).padding(horizontal = 6.dp, vertical = 3.dp)) {
                Text(LocalAgent.current, style = sk.t(13.sp, Color.White, FontWeight.Bold))
            }
            Column(Modifier.padding(10.dp), content = body)
        }
        else -> LBox(sk, pad, null, Modifier, PaddingValues(14.dp), content = body)
    }
}

/** 输入栏。 */
@Composable
fun LInput(sk: Skin, value: String, onChange: (String) -> Unit, busy: Boolean, canSend: Boolean,
           onAttach: () -> Unit, onSend: () -> Unit, onInterrupt: () -> Unit, mic: @Composable () -> Unit) {
    val p = sk.p
    val hint = when (sk.style) {
        UiStyle.Ink -> "提笔……"; UiStyle.Neon -> "> type_"; UiStyle.Journal -> "写点什么吧～"
        UiStyle.Hud -> "ENTER COMMAND…"; UiStyle.Win95 -> "在此键入…"; else -> "对 ${LocalAgent.current} 说…"
    }
    val ink = if (sk.style == UiStyle.Win95) Color.Black else p.ink
    val field: @Composable (Modifier) -> Unit = { m ->
        BasicTextField(value, onChange, modifier = m, maxLines = 6, textStyle = sk.t(15.sp, ink), cursorBrush = SolidColor(p.acc),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, style = sk.t(15.sp, if (sk.style == UiStyle.Win95) Color(0xFF808080) else p.dim)); inner() } })
    }
    val act = if (busy) onInterrupt else onSend
    val enabled = busy || canSend
    val send = if (busy) "中断" else when (sk.style) { UiStyle.Ink -> "呈"; UiStyle.Neon -> "SEND"; UiStyle.Hud -> "TX"; else -> "发送" }
    val attach = when (sk.style) { UiStyle.Neon -> "+ATT"; UiStyle.Hud -> "ATT"; UiStyle.Ink, UiStyle.Swiss -> "附件"; else -> "📎" }
    val outer = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
    when (sk.style) {
        UiStyle.Win95 -> Row(outer.background(p.card).bevel(true).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LButton(sk, "📎", false, Modifier, true, onAttach)
            Box(Modifier.weight(1f).padding(horizontal = 6.dp).background(Color.White).bevel(false).padding(8.dp)) { field(Modifier.fillMaxWidth()) }
            mic()
            LButton(sk, send, true, Modifier, enabled, act)
        }
        UiStyle.Swiss, UiStyle.Ink -> Column(outer.padding(horizontal = 16.dp)) {
            Box(Modifier.fillMaxWidth().height(if (sk.style == UiStyle.Swiss) 2.dp else 1.dp).background(
                if (sk.style == UiStyle.Swiss) SolidColor(p.ink) else Brush.horizontalGradient(listOf(p.ink.copy(alpha = 0.6f), Color.Transparent))))
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(attach, style = sk.t(12.sp, p.dim, FontWeight.Bold), modifier = Modifier.clickable(onClick = onAttach).padding(end = 12.dp))
                field(Modifier.weight(1f)); mic()
                if (sk.style == UiStyle.Ink) Box(Modifier.padding(start = 10.dp).alpha(if (enabled) 1f else 0.4f).size(36.dp)
                    .background(p.acc, RoundedCornerShape(3.dp)).then(if (enabled) Modifier.clickable(onClick = act) else Modifier), contentAlignment = Alignment.Center) {
                    Text(send, style = sk.t(15.sp, p.onAcc, FontWeight.Bold))
                } else Box(Modifier.padding(start = 10.dp).alpha(if (enabled) 1f else 0.4f).background(p.acc)
                    .then(if (enabled) Modifier.clickable(onClick = act) else Modifier).padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text(send, style = sk.t(14.sp, Color.White, FontWeight.Black))
                }
            }
        }
        else -> Row(outer.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp).then(when (sk.style) {
            UiStyle.Neon -> Modifier.background(p.card, NeonCut).glow(NeonCut, p.edge)
            UiStyle.Journal -> Modifier.background(p.card).tape(p.a4)
            UiStyle.Hud -> Modifier.background(p.card).border(1.dp, p.edge).corners(p.acc)
            UiStyle.Clay -> Modifier.padding(3.dp).clay(p.card, p.a2, p.a3, 26.dp).background(p.card, RoundedCornerShape(26.dp))
            else -> Modifier
        }).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(attach, style = sk.t(13.sp, if (sk.style == UiStyle.Neon) p.edge else p.dim, FontWeight.Bold),
                modifier = Modifier.clickable(onClick = onAttach).padding(end = 10.dp))
            field(Modifier.weight(1f)); mic()
            Text(send, style = sk.t(14.sp, p.acc, FontWeight.Bold, if (sk.style == UiStyle.Neon || sk.style == UiStyle.Hud) 2.sp else TextUnit.Unspecified),
                modifier = Modifier.alpha(if (enabled) 1f else 0.4f).then(if (enabled) Modifier.clickable(onClick = act) else Modifier).padding(start = 10.dp))
        }
    }
}
