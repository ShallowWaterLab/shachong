package app.suishen.shachong

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.terminal.TextStyle as TStyle
import com.termux.terminal.WcWidth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

/*
 * 终端页：电脑上的一个交互式 shell（服务端 /api/term）。
 * 解析 VT100/xterm 控制序列用 Termux 的 TerminalEmulator，画屏幕用 Compose。
 * 离开终端页只断开连接，电脑上的 shell 继续在后台跑，回来时补发漏掉的输出。
 */

/** open(id, since, cols, rows, listener)：连上服务端的终端。 */
class RemoteTerm(
    private val scope: CoroutineScope,
    private val open: suspend (String?, Long, Int, Int, WebSocketListener) -> WebSocket,
) {
    var cols = 80; private set
    var rows = 24; private set
    var emulator: TerminalEmulator? = null; private set
    /** 服务端的终端编号；null 表示还没开过。 */
    private var id: String? = null
    private var received = 0L
    /** 屏幕内容变了就加一，触发重画。 */
    var version by mutableIntStateOf(0); private set
    var connected by mutableStateOf(false); private set
    var exited by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var cwd by mutableStateOf(""); private set
    /** 往上翻了几行；0 表示在最底下。 */
    var scroll by mutableIntStateOf(0)

    private var ws: WebSocket? = null
    private var gen = 0
    private var active = false
    private var backoff = 1_000L

    private val output = object : TerminalOutput() {
        // 终端程序问光标位置之类时，解析器在这里回话，要转给电脑
        override fun write(data: ByteArray, offset: Int, count: Int) = sendRaw(String(data, offset, count, Charsets.UTF_8))
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() { version++ }
    }

    private val client = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    private fun freshEmulator() {
        emulator = TerminalEmulator(output, cols, rows, 3000, client)
        received = 0; scroll = 0; version++
    }

    /** 屏幕大小变了（第一次量出来、转屏、弹出键盘）。 */
    fun resize(c: Int, r: Int) {
        if (emulator != null && c == cols && r == rows) return
        cols = c; rows = r
        val e = emulator
        if (e == null) freshEmulator() else { e.resize(c, r); version++ }
        ws?.send(JSONObject().put("type", "resize").put("cols", c).put("rows", r).toString())
    }

    /** 进入终端页。 */
    fun attach() {
        if (active) return
        active = true; backoff = 1_000L
        if (emulator == null) freshEmulator()
        connect()
    }

    /** App 回到前台：断着就马上重连，不等退避。 */
    fun kick() {
        if (active && !connected && !exited) { backoff = 1_000L; connect() }
    }

    /** 离开终端页：只断开，电脑上的 shell 留着。 */
    fun detach() {
        active = false; gen++
        ws?.close(1000, null); ws = null
        connected = false
    }

    /** 关掉电脑上的这个终端，重新开一个。 */
    fun restart() {
        ws?.send(JSONObject().put("type", "kill").toString())
        gen++; ws?.close(1000, null); ws = null
        id = null; exited = false; connected = false
        freshEmulator()
        if (active) connect()
    }

    fun send(text: String) {
        if (text.isEmpty()) return
        scroll = 0
        sendRaw(text)
    }

    private fun sendRaw(text: String) {
        ws?.send(JSONObject().put("type", "in").put("data", text).toString())
    }

    private fun connect() {
        val my = ++gen
        status = "连接中…"
        scope.launch {
            try {
                val w = open(id, received, cols, rows, listener(my))
                if (my == gen) ws = w else w.close(1000, null)
            } catch (e: Exception) {
                if (my == gen) { status = "连接失败：" + (e.message ?: e.javaClass.simpleName); retry(my) }
            }
        }
    }

    private fun retry(my: Int) {
        scope.launch {
            delay(backoff); backoff = (backoff * 2).coerceAtMost(30_000L)
            if (my == gen && active && !exited) connect()
        }
    }

    private fun listener(my: Int) = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return
            scope.launch(Dispatchers.Main) {
                if (my != gen) return@launch
                when (o.optString("type")) {
                    "hello" -> {
                        // 服务端没认出旧终端（超时回收了，或服务重启过）：清屏从头来
                        if (!o.optBoolean("resumed")) freshEmulator()
                        id = o.optString("id"); cwd = o.optString("cwd")
                        connected = true; status = ""; backoff = 1_000L
                    }
                    "exit" -> { exited = true; status = "shell 已退出" }
                    "error" -> { status = o.optString("text"); exited = true }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val b = bytes.toByteArray()
            scope.launch(Dispatchers.Main) {
                if (my != gen) return@launch
                emulator?.append(b, b.size)
                received += b.size
                version++
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            scope.launch(Dispatchers.Main) {
                if (my != gen) return@launch
                connected = false; ws = null
                if (!exited) { status = "连接断了，重连中…"; retry(my) }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            scope.launch(Dispatchers.Main) {
                if (my != gen) return@launch
                connected = false; ws = null
                if (!exited) retry(my)
            }
        }
    }

    // ---------- 按键 ----------
    fun arrow(dir: Char) {
        val app = emulator?.isCursorKeysApplicationMode == true
        send(if (app) "\u001bO$dir" else "\u001b[$dir")
    }
}

private val TermBg = Color(0xFF101114)

@Composable
private fun TermCanvas(term: RemoteTerm, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val base = remember { TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    val cell = remember(measurer) { measurer.measure("W", base).size }
    BoxWithConstraints(modifier.background(TermBg)) {
        val c = (constraints.maxWidth / cell.width).coerceIn(10, 500)
        val r = (constraints.maxHeight / cell.height).coerceIn(4, 300)
        LaunchedEffect(c, r) { term.resize(c, r) }
        var drag by remember { mutableFloatStateOf(0f) }
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectVerticalDragGestures(onDragEnd = { drag = 0f }) { _, dy ->
                val emu = term.emulator ?: return@detectVerticalDragGestures
                drag += dy
                val lines = (drag / cell.height).toInt()
                if (lines != 0) {
                    drag -= lines * cell.height
                    term.scroll = (term.scroll + lines).coerceIn(0, emu.screen.activeTranscriptRows)
                }
            }
        }) {
            term.version   // 读一下：内容变了就重画
            val emu = term.emulator ?: return@Canvas
            val scr = emu.screen
            val pal = emu.mColors.mCurrentColors
            val cw = cell.width.toFloat(); val ch = cell.height.toFloat()
            fun argb(i: Int): Int = if ((i.toLong() and 0xff000000L) == 0xff000000L) i else pal[i.coerceIn(0, pal.size - 1)]
            val defBg = argb(TStyle.COLOR_INDEX_BACKGROUND)
            val curRow = emu.cursorRow; val curCol = emu.cursorCol
            val showCursor = term.scroll == 0 && emu.shouldCursorBeVisible()
            val run = StringBuilder()
            for (y in 0 until emu.mRows) {
                val row = scr.allocateFullLineIfNecessary(scr.externalToInternalRow(y - term.scroll))
                var x = 0
                var runX = 0; var runStyle = 0L; var runFg = 0; var runBold = false; var runUl = false
                fun flush() {
                    if (run.isNotEmpty() && run.isNotBlank()) {
                        drawText(measurer, run.toString(), Offset(runX * cw, y * ch),
                            base.copy(color = Color(runFg), fontWeight = if (runBold) FontWeight.Bold else null,
                                textDecoration = if (runUl) TextDecoration.Underline else null))
                    }
                    run.setLength(0)
                }
                while (x < emu.mColumns) {
                    val st = row.getStyle(x)
                    val idx = row.findStartOfColumn(x)
                    val c0 = row.mText[idx]
                    val cp = if (Character.isHighSurrogate(c0) && idx + 1 < row.mText.size) Character.toCodePoint(c0, row.mText[idx + 1]) else c0.code
                    val w = WcWidth.width(cp).coerceAtLeast(1)
                    val eff = TStyle.decodeEffect(st)
                    val bold = eff and TStyle.CHARACTER_ATTRIBUTE_BOLD != 0
                    var fgI = TStyle.decodeForeColor(st)
                    if (bold && fgI in 0..7) fgI += 8
                    var fg = argb(fgI); var bg = argb(TStyle.decodeBackColor(st))
                    if (eff and TStyle.CHARACTER_ATTRIBUTE_INVERSE != 0) { val t = fg; fg = bg; bg = t }
                    if (showCursor && y == curRow && x == curCol) { fg = defBg; bg = argb(TStyle.COLOR_INDEX_CURSOR) }
                    if (eff and TStyle.CHARACTER_ATTRIBUTE_DIM != 0) fg = (fg and 0x00ffffff) or (0xaa shl 24)
                    if (eff and TStyle.CHARACTER_ATTRIBUTE_INVISIBLE != 0) fg = bg
                    val ul = eff and TStyle.CHARACTER_ATTRIBUTE_UNDERLINE != 0
                    if (bg != defBg) drawRect(Color(bg), Offset(x * cw, y * ch), Size(w * cw, ch))
                    val ascii = cp in 32..126 && w == 1
                    // 连续的、样式相同的 ASCII 字符一起画；其他字符（中文、制表符号）逐个按列对齐画
                    if (!ascii || run.isEmpty() || st != runStyle || fg != runFg) {
                        flush()
                        runX = x; runStyle = st; runFg = fg; runBold = bold; runUl = ul
                    }
                    if (ascii) run.append(cp.toChar())
                    else if (cp > 32) {
                        run.appendCodePoint(cp); flush(); runX = x + w
                    }
                    x += w
                }
                flush()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(vm: AppModel) {
    val term = vm.terminal()
    var input by remember { mutableStateOf("") }
    var ctrl by remember { mutableStateOf(false) }
    var autoEnter by remember { mutableStateOf(true) }
    var askRestart by remember { mutableStateOf(false) }
    DisposableEffect(term) { term.attach(); onDispose { term.detach() } }
    val back = { vm.screen = vm.termReturn }
    BackHandler(onBack = back)

    fun submit() {
        if (ctrl && input.isNotEmpty()) {   // Ctrl + 字母：发控制字符
            val c = input[0].uppercaseChar()
            if (c in '@'..'_') term.send(((c.code - 64).toChar()).toString() + input.drop(1))
            ctrl = false; input = ""; return
        }
        term.send(input + if (autoEnter) "\r" else "")
        input = ""
    }

    Scaffold(containerColor = TermBg, topBar = {
        TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = TermBg, titleContentColor = Color(0xFFE6E6E6),
            actionIconContentColor = Color(0xFFE6E6E6), navigationIconContentColor = Color(0xFFE6E6E6)),
            title = {
                Column {
                    Text("终端 · ${vm.serverName}", fontSize = 17.sp)
                    Text(term.status.ifBlank { term.cwd }, fontSize = 11.sp, color = Color(0xFF9AA0A6), maxLines = 1)
                }
            },
            navigationIcon = { TextButton(onClick = back) { Text("←", fontSize = 20.sp, color = Color(0xFFE6E6E6)) } },
            actions = { TextButton(onClick = { if (term.exited) term.restart() else askRestart = true }) { Text("新终端", color = Color(0xFF8AB4F8)) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            TermCanvas(term, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp))
            if (term.scroll > 0) Text("↑ 已往上翻 ${term.scroll} 行，点此回到底部", fontSize = 12.sp, color = Color(0xFF8AB4F8),
                modifier = Modifier.fillMaxWidth().clickable { term.scroll = 0 }.padding(6.dp))
            // 特殊按键
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                @Composable fun K(label: String, on: Boolean = false, act: () -> Unit) {
                    Box(Modifier.background(if (on) Color(0xFF8AB4F8) else Color(0xFF2A2C31), RoundedCornerShape(6.dp))
                        .clickable(onClick = act).padding(horizontal = 11.dp, vertical = 8.dp)) {
                        Text(label, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = if (on) Color.Black else Color(0xFFE6E6E6))
                    }
                }
                K("Esc") { term.send("\u001b") }
                K("Tab") { term.send(input + "\t"); input = "" }
                K("Ctrl", ctrl) { ctrl = !ctrl }
                K("^C") { term.send("\u0003") }
                K("^D") { term.send("\u0004") }
                K("^Z") { term.send("\u001a") }
                K("↑") { term.arrow('A') }
                K("↓") { term.arrow('B') }
                K("←") { term.arrow('D') }
                K("→") { term.arrow('C') }
                K("PgUp") { term.send("\u001b[5~") }
                K("PgDn") { term.send("\u001b[6~") }
                K("⏎ 自动", autoEnter) { autoEnter = !autoEnter }
            }
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, modifier = Modifier.weight(1f), maxLines = 4,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = Color(0xFFE6E6E6)),
                    placeholder = { Text(if (ctrl) "Ctrl + 哪个字母？" else if (autoEnter) "输入命令，发送时自动回车" else "输入内容，原样发送（不回车）",
                        fontSize = 13.sp, color = Color(0xFF7A7F87)) },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFF8AB4F8), unfocusedBorderColor = Color(0xFF3A3D44),
                        cursorColor = Color(0xFF8AB4F8)))
                Spacer(Modifier.width(6.dp))
                Button(onClick = { submit() }, enabled = term.connected) { Text(if (input.isEmpty() && autoEnter && !ctrl) "回车" else "发送") }
            }
        }
    }

    if (askRestart) AlertDialog(
        onDismissRequest = { askRestart = false },
        title = { Text("关掉这个终端？") },
        text = { Text("电脑上这个终端里还在跑的程序会被结束，然后开一个新的。") },
        confirmButton = { TextButton(onClick = { askRestart = false; term.restart() }) { Text("关掉并新开") } },
        dismissButton = { TextButton(onClick = { askRestart = false }) { Text("取消") } }
    )
}
