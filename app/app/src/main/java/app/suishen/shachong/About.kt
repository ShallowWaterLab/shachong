package app.suishen.shachong

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 关于页的两篇文字：功能介绍（assets/guide.md）和开发日志（assets/changelog.md）。
 * 内容随安装包走，不需要连上服务器。以后每次发布都在 changelog.md 最前面加一段。
 */

private fun asset(ctx: Context, name: String): String =
    runCatching { ctx.assets.open(name).bufferedReader().use { it.readText() } }.getOrDefault("（读不到 $name）")

@Composable
fun GuideScreen(vm: AppModel) {
    val ctx = LocalContext.current
    val text = remember { asset(ctx, "guide.md") }
    PageScaffold("功能介绍", { vm.screen = Screen.Settings }) { MdView(text) }
}

@Composable
fun ChangelogScreen(vm: AppModel) {
    val ctx = LocalContext.current
    val text = remember { asset(ctx, "changelog.md") }
    PageScaffold("开发日志", { vm.screen = Screen.Settings }) {
        Text("你正在用的版本：${vm.versionName}", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp))
        MdView(text)
    }
}

/** 只认几种写法：# 标题、## 小标题、### 小小标题、- 列表、``` 代码块、**加粗**、`代码`。够这两篇用。 */
@Composable
fun MdView(md: String) {
    val cs = MaterialTheme.colorScheme
    val lines = md.lines()
    var i = 0
    Column {
        while (i < lines.size) {
            val raw = lines[i]
            val l = raw.trim()
            when {
                l.startsWith("```") -> {
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.appendLine(lines[i]); i++ }
                    Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().background(cs.surfaceVariant, RoundedCornerShape(8.dp))
                        .horizontalScroll(rememberScrollState()).padding(10.dp)) {
                        Text(code.toString().trimEnd(), fontFamily = FontFamily.Monospace, fontSize = 12.sp, softWrap = false)
                    }
                }
                l.startsWith("### ") -> Text(l.drop(4), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                l.startsWith("## ") -> Text(inline(l.drop(3), cs.primary), fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    color = cs.primary, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
                l.startsWith("# ") -> Text(l.drop(2), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                l.startsWith("- ") -> Row(Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp)) {
                    Text("•", fontSize = 15.sp, modifier = Modifier.width(16.dp))
                    Text(inline(l.drop(2), cs.primary), fontSize = 15.sp, lineHeight = 22.sp)
                }
                l.isEmpty() -> Spacer(Modifier.height(4.dp))
                else -> Text(inline(l, cs.primary), fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.padding(vertical = 3.dp))
            }
            i++
        }
    }
}

private fun inline(s: String, codeColor: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    var k = 0
    while (k < s.length) {
        when {
            s.startsWith("**", k) && s.indexOf("**", k + 2) > 0 -> {
                val e = s.indexOf("**", k + 2)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(k + 2, e)) }
                k = e + 2
            }
            s[k] == '`' && s.indexOf('`', k + 1) > 0 -> {
                val e = s.indexOf('`', k + 1)
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor)) { append(s.substring(k + 1, e)) }
                k = e + 1
            }
            else -> { append(s[k]); k++ }
        }
    }
}
