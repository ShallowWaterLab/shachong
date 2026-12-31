package app.suishen.shachong

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/*
 * 看板：读 Agents' Bar 网页的数据接口（<地址>/api/state），用 App 自己的主题画出来，不内嵌网页。
 * 有哪些栏、叫什么、什么语义（tone）都由服务器给，App 照着画；服务器加栏改名不用改 App。
 * 地址在设置里填，留空就不显示入口。直接走 HTTPS，不经过 SSH 隧道。
 */

const val BOARD_SCHEMA = 1   // 这个 App 认识的数据格式版本

class BCol(val key: String, val name: String, val tone: String, val hideEmpty: Boolean, val finished: Boolean, val folded: Boolean)
class BCard(val id: String, val title: String, val project: String, val agent: String, val host: String, val status: String,
            val col: String, val verdict: String, val kind: String, val round: Int, val root: String, val hasBrief: Boolean,
            val created: Long, val started: Long, val completed: Long, val notes: List<Pair<String, String>>, val eta: BEta? = null)
class BQueue(val key: String, val project: String, val agent: String, val title: String, val state: String, val order: Int, val hasBrief: Boolean,
             val eta: Long = 0, val blockedByHold: Boolean = false)
/** 卡片的预计/实际完成时间（服务器 2026-12-28 起才有）。没完成的有 eta，完成的有 actual；etaFirst 是派出时冻结的预计，retro=回算的。 */
class BEta(val eta: Long, val etaFirst: Long, val overdue: Boolean, val retro: Boolean, val actual: Long)
/** 各项目还剩几张、平均每张多久、预计什么时候全部完成。 */
class BEtaProject(val name: String, val pace: Long, val samples: Int, val remaining: Int, val etaAll: Long, val held: Boolean)
/** tags：机器那一行的标签（进行中 / 验收中 / 空闲 / 排队 / 卡住…），服务器 2026-12-28 起给；旧服务器没有就只显示进行中几张。 */
class BMachine(val name: String, val online: Boolean, val fresh: Boolean, val seen: Long, val running: Int,
               val tags: List<Pair<String, String>> = emptyList())
class BoardState(val schema: Int, val columns: List<BCol>, val now: Long, val cards: List<BCard>, val queue: List<BQueue>,
                 val machines: List<BMachine>, val notices: List<String>, val pauseAccept: Boolean, val pauseTg: Boolean,
                 val etaProjects: List<BEtaProject> = emptyList())
class BriefView(val title: String, val text: String?, val error: String)

/** 老版本服务器没发栏目定义时用这一份（和服务器上的一致）。 */
private val DEFAULT_COLS = listOf(
    BCol("human", "需要人工", "alert", true, false, false), BCol("running", "进行中", "active", false, false, false),
    BCol("accepting", "验收中", "wait", false, false, false), BCol("waiting", "等机器", "wait", false, false, false),
    BCol("queue", "待派队列", "queue", false, false, false), BCol("fail", "未通过（返工中）", "bad", false, true, false),
    BCol("pass", "开发通过", "good", false, true, false), BCol("live", "已上线", "good", false, true, false),
    BCol("done", "其他已完成（含已返工通过）", "done", false, true, true))

/** 用户填的地址整理成以 / 结尾的网页地址；没写协议的补 https://。 */
fun normalizeBoardUrl(raw: String): String {
    var u = raw.trim()
    if (u.isEmpty()) return ""
    if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
    u = u.removeSuffix("/api/state").removeSuffix("api/state")
    return if (u.endsWith("/")) u else "$u/"
}

object BoardApi {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private fun get(url: String): String {
        http.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { r ->
            if (r.code == 404) throw RuntimeException("地址不对（404），请检查设置里的 Agents' Bar 地址")
            if (!r.isSuccessful) throw RuntimeException("服务器返回 ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    fun state(base: String): BoardState = parse(JSONObject(get(base + "api/state")))

    /** query 形如 id=t_xxx 或 q=队列键 */
    fun brief(base: String, key: String, value: String): String =
        get(base + "brief?" + key + "=" + java.net.URLEncoder.encode(value, "UTF-8"))

    private fun JSONObject.l(k: String) = optLong(k, 0L)
    private fun JSONObject.s(k: String) = optString(k, "").let { if (it == "null") "" else it }

    private fun parse(o: JSONObject): BoardState {
        val cols = o.optJSONArray("columns")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                BCol(it.s("key"), it.s("name"), it.s("tone"), it.optBoolean("hideEmpty"), it.optBoolean("finished"), it.optBoolean("folded"))
            }
        }?.takeIf { it.isNotEmpty() } ?: DEFAULT_COLS
        val cards = o.optJSONArray("cards").objs().map { c ->
            val notes = c.optJSONArray("notes")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optString(0) to it.optString(1) } }
            } ?: emptyList()
            BCard(c.s("id"), c.s("title"), c.s("project"), c.s("agent"), c.s("host"), c.s("status"), c.s("col"),
                c.s("verdict"), c.s("kind"), c.optInt("round"), c.s("root"), c.optBoolean("hasBrief"),
                c.l("created"), c.l("started"), c.l("completed"), notes,
                c.optJSONObject("eta")?.let { e ->
                    BEta(e.l("eta"), e.l("etaFirst"), e.optBoolean("overdue"), e.optBoolean("retro"), e.l("actual"))
                })
        }
        val queue = o.optJSONArray("queue").objs().map { q ->
            // 老版本服务器没有 hasBrief 字段，那时每张队列卡都有派单说明
            val e = q.optJSONObject("eta")
            BQueue(q.s("key"), q.s("project"), q.s("agent"), q.s("title"), q.s("state"), q.optInt("order"), q.optBoolean("hasBrief", true),
                e?.l("eta") ?: 0L, e?.optBoolean("blockedByHold") == true)
        }
        val ms = o.optJSONObject("machines")?.let { m ->
            m.keys().asSequence().sorted().map { k ->
                val x = m.getJSONObject(k)
                val tags = x.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.s("text") to it.s("tone") } } ?: emptyList()
                BMachine(k, x.optBoolean("online"), x.optBoolean("fresh", true), x.l("seen"), x.optInt("running"), tags)
            }.toList()
        } ?: emptyList()
        val notices = o.optJSONArray("notices")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val f = o.optJSONObject("flags")
        val eps = o.optJSONObject("etaProjects")?.let { m ->
            m.keys().asSequence().mapNotNull { k ->
                m.optJSONObject(k)?.let { BEtaProject(k, it.l("pace"), it.optInt("samples"), it.optInt("remaining"), it.l("etaAll"), it.optBoolean("held")) }
            }.toList()
        } ?: emptyList()
        return BoardState(o.optInt("schema", 1), cols, o.l("now"), cards, queue, ms, notices,
            f?.optBoolean("pauseAccept") == true, f?.optBoolean("pauseTg") == true, eps)
    }

    private fun JSONArray?.objs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}

// ---------------- 页面 ----------------

private fun hostName(h: String) = h.uppercase()
private val hmFmt = SimpleDateFormat("M-d HH:mm", Locale.CHINA)
private fun hm(t: Long) = if (t <= 0) "" else hmFmt.format(Date(t * 1000))
private fun dur(a: Long, b: Long): String {
    if (a <= 0) return ""
    val m = ((((if (b > 0) b else System.currentTimeMillis() / 1000) - a) / 60.0) + 0.5).toLong()
    return if (m < 60) "$m 分钟" else "${m / 60} 小时 ${m % 60} 分"
}

private fun gap(a: Long, b: Long): String {
    val m = (Math.abs(a - b) / 60.0 + 0.5).toLong()
    return if (m < 60) "$m 分钟" else "${m / 60} 小时 ${m % 60} 分"
}
private fun hrs(s: Long) = if (s >= 3600) String.format(Locale.US, "%.1f 小时", s / 3600.0) else "${(s / 60.0 + 0.5).toLong()} 分钟"

/** 卡片上的预计时间一行；第二个值 true 表示超时，要标红。 */
private fun etaLine(e: BEta?): Pair<String, Boolean>? {
    if (e == null) return null
    if (e.actual > 0) {
        if (e.etaFirst <= 0) return null
        val d = e.actual - e.etaFirst
        val w = if (Math.abs(d) < 600) "基本准时" else (if (d > 0) "晚 " else "早 ") + gap(e.actual, e.etaFirst)
        return ((if (e.retro) "预计（回算）" else "预计") + " ${hm(e.etaFirst)} · 实际 ${hm(e.actual)} · $w") to false
    }
    if (e.eta > 0) return ("预计 ${hm(e.eta)} 完成" + if (e.overdue && e.etaFirst > 0) " · 已超出派出时的预计 ${hm(e.etaFirst)}" else "") to e.overdue
    return null
}

/** 有主题的风格用主题部件，其余三种用系统部件。两边共用的小工具。 */
private class Kit(val sk: Skin?, val ink: Color, val dim: Color, val acc: Color, val err: Color) {
    fun t(size: TextUnit, color: Color = ink, weight: FontWeight? = null, mono: Boolean = false): TextStyle =
        (sk?.text(size, color, weight) ?: TextStyle(fontSize = size, color = color, fontWeight = weight, lineHeight = size * 1.5f))
            .let { if (mono) it.copy(fontFamily = FontFamily.Monospace) else it }

    fun tone(t: String): Color = when (t) {
        "alert" -> err
        "active" -> acc
        "bad" -> err.copy(alpha = 0.65f)
        "good" -> ink
        else -> dim
    }
}

@Composable
private fun KitBox(k: Kit, modifier: Modifier = Modifier, hot: Boolean = false, onClick: (() -> Unit)? = null,
                   content: @Composable ColumnScope.() -> Unit) {
    if (k.sk != null) {
        SkinBox(k.sk, modifier, onClick = onClick, content = content)
    } else {
        val cs = MaterialTheme.colorScheme
        Surface(shape = RoundedCornerShape(12.dp), modifier = modifier,
            color = if (hot) cs.errorContainer else cs.surfaceVariant.copy(alpha = 0.6f)) {
            Column((if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp), content = content)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(vm: AppModel) {
    val skinned = vm.style.skinned
    val sk = if (skinned) rememberSkin(vm.style) else null
    val cs = MaterialTheme.colorScheme
    val k = Kit(sk, sk?.p?.ink ?: cs.onSurface, sk?.p?.dim ?: cs.onSurfaceVariant, sk?.p?.acc ?: cs.primary, cs.error)

    val brief = vm.brief
    BackHandler { if (vm.brief != null) vm.brief = null else vm.closeBoard() }
    LaunchedEffect(vm.boardUrl) {           // 页面开着就每 30 秒刷新一次
        while (true) { vm.loadBoard(); delay(30_000) }
    }

    val title = if (brief != null) "派单说明" else "Agents' Bar"
    val sub = when {
        brief != null -> brief.title
        vm.board != null -> "数据时间 " + hm(vm.board!!.now) + " · 每 30 秒刷新"
        vm.boardLoading -> "加载中…"
        else -> ""
    }
    val back = { if (vm.brief != null) vm.brief = null else vm.closeBoard() }

    if (brief == null) BoardTagDialogs(vm)   // 弹窗放在列表外面，列表滚动、刷新都不影响它
    val listState = rememberLazyListState()   // 看完派单说明回来，列表停在原来的位置
    @Composable fun Body() {
        if (brief != null) BriefBody(k, brief) else BoardBody(vm, k, listState)
    }

    if (sk != null) {
        SkinBackground(sk) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                SkinTopBar(sk, title, sub, onBack = back,
                    actions = if (brief == null) listOf("刷新" to { vm.loadBoard() }) else emptyList())
                Box(Modifier.weight(1f)) { Body() }
            }
        }
    } else {
        Scaffold(topBar = {
            TopAppBar(title = {
                Column {
                    Text(title, fontSize = 18.sp)
                    if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1)
                }
            }, navigationIcon = {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            }, actions = {
                if (brief == null) IconButton(onClick = { vm.loadBoard() }) { Icon(Icons.Default.Refresh, "刷新") }
            })
        }) { pad -> Box(Modifier.padding(pad).fillMaxSize()) { Body() } }
    }
}

@Composable
private fun BriefBody(k: Kit, b: BriefView) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) {
        when {
            b.error.isNotBlank() -> Text(b.error, style = k.t(14.sp, k.err))
            b.text == null -> Text("加载中…", style = k.t(14.sp, k.dim))
            else -> KitBox(k, Modifier.fillMaxWidth()) { MdView(b.text) }
        }
        Spacer(Modifier.navigationBarsPadding().height(24.dp))
    }
}

@Composable
private fun BoardBody(vm: AppModel, k: Kit, listState: LazyListState) {
    val st = vm.board
    val view = remember(st, vm.boardTags, vm.boardTab, vm.boardShowOld) { st?.let { BoardTags.view(it, vm.boardTags, vm.boardTab, vm.boardShowOld) } }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 32.dp)) {
        if (vm.boardErr.isNotBlank()) item {
            Text(vm.boardErr + if (st != null) "（下面是上一次读到的）" else "", style = k.t(13.sp, k.err),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        if (st == null || view == null) return@LazyColumn
        if (st.schema > BOARD_SCHEMA) item {
            Text("Agents' Bar 的数据格式比这个 App 新，部分内容可能显示不全，请升级 App。", style = k.t(13.sp, k.err),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        item { Machines(k, st) }
        item { Filters(vm, k, st) }
        item { EtaProjects(k, view.eta) }
        boardColumns(vm, k, view)
        if (st.notices.isNotEmpty()) {
            val folded = vm.boardFold["notices"] ?: false
            item { Header(k, "最近通知", "queue", st.notices.size, folded) { vm.boardFold["notices"] = !folded } }
            if (!folded) item {
                KitBox(k, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                    Text(st.notices.reversed().joinToString("\n"), style = k.t(12.sp, k.ink, mono = true))
                }
            }
        }
    }
}

@Composable
private fun Machines(k: Kit, st: BoardState) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        st.machines.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (m.online) k.ink else k.err, CircleShape))   // 报刊等主题的强调色是红的，在线不能用它
                val base = k.t(13.sp, if (m.online) k.ink else k.err)
                Text(buildAnnotatedString {
                    append("  " + hostName(m.name) + (if (m.online) " 在线" else " 不在线"))
                    when {
                        !m.fresh -> append(" · 数据停在 " + hm(m.seen))
                        m.tags.isEmpty() -> append(" · 进行中 ${m.running}")
                        else -> m.tags.forEach { (t, tone) ->
                            append(" · ")
                            withStyle(SpanStyle(color = when (tone) { "alert" -> k.err; "done", "queue" -> k.dim; else -> k.ink }, fontWeight = FontWeight.Bold)) { append(t) }
                        }
                    }
                }, style = base)
            }
        }
        if (st.pauseAccept) Text("自动验收已暂停", style = k.t(13.sp, k.err))
        if (st.pauseTg) Text("Telegram 提醒已暂停", style = k.t(13.sp, k.dim))
    }
}

@Composable
private fun Filters(vm: AppModel, k: Kit, st: BoardState) {
    val tabs = BoardTags.tabs(st, vm.boardTags)
    val sel = tabs.firstOrNull { it.id == vm.boardTab } ?: tabs[0]
    // 同一排里名字不会重复（保存时检查过，自动标签也处理过），可以按名字找回来
    val pick = { n: String -> tabs.firstOrNull { it.name == n }?.let { vm.selectBoardTab(it.id) }; Unit }
    val edit = { n: String ->   // 长按「全部」「其他」没有可改的，打开新增页（那里能找回隐藏的标签）
        val t = tabs.firstOrNull { it.name == n }?.tag
        vm.tagDraft = if (t != null) BoardTags.editDraft(st, vm.boardTags, t) else BoardTags.newDraft(st, vm.boardTags)
    }
    val add = { vm.tagDraft = BoardTags.newDraft(st, vm.boardTags) }
    if (k.sk != null) SkinTabs(k.sk, tabs.map { it.name }, sel.name, onLong = edit, onAdd = add, onSelect = pick)
    else MaterialTabs(tabs.map { it.name }, sel.name, onLong = edit, onAdd = add, onSelect = pick)
    Text((if (vm.boardShowOld) "✓ " else "") + "显示 2 天前的已完成", style = k.t(13.sp, if (vm.boardShowOld) k.acc else k.dim),
        modifier = Modifier.clickable { vm.boardShowOld = !vm.boardShowOld }.padding(horizontal = 16.dp, vertical = 10.dp))
}

@Composable
private fun EtaProjects(k: Kit, eps: List<BEtaProject>) {
    if (eps.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        eps.forEach { p ->
            val s = buildString {
                append("${p.name}：还剩 ${p.remaining} 张")
                if (p.pace > 0) append(" · 每张约 ${hrs(p.pace)}（最近 ${p.samples} 张实际平均，含返工和验收）")
                append(if (p.etaAll > 0) " · 预计 ${hm(p.etaAll)} 全部完成" else " · 样本不够，暂不预估")
                if (p.held) append(" · 有暂缓的卡，后面的不算")
            }
            Text(s, style = k.t(13.sp, k.ink))
        }
    }
}

private fun LazyListScope.boardColumns(vm: AppModel, k: Kit, view: BoardView) {
    if (view.columns.isEmpty()) item(key = "none") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
            Text("这个标签下没有任务", style = k.t(14.sp, k.ink))
            if (view.hiddenOld > 0) Text("另有 ${view.hiddenOld} 张 2 天前的已完成，点上面的「显示 2 天前的已完成」可以看", style = k.t(12.sp, k.dim))
        }
    }
    for (vc in view.columns) {   // 没有任务的栏目已经去掉了
        val c = vc.col
        val folded = vm.boardFold[c.key] ?: c.folded
        item(key = "h-" + c.key) { Header(k, c.name, c.tone, vc.size, folded) { vm.boardFold[c.key] = !folded } }
        if (folded) continue
        items(vc.queue, key = { "q:" + it.key }) { q -> QueueCard(vm, k, q) }
        items(vc.cards, key = { "c:" + it.id }) { card -> Card(vm, k, card, c.tone == "alert") }
    }
}

@Composable
private fun Header(k: Kit, name: String, tone: String, n: Int, folded: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(k.tone(tone), RoundedCornerShape(2.dp)))
        Text("  $name", style = k.t(15.sp, k.ink, FontWeight.Bold), modifier = Modifier.weight(1f))
        Text("$n  " + if (folded) "▸" else "▾", style = k.t(13.sp, k.dim))
    }
}

@Composable
private fun Card(vm: AppModel, k: Kit, c: BCard, hot: Boolean) {
    val open = c.id in vm.boardOpen
    val meta = buildList {
        if (c.project.isNotBlank() && c.project != "-") add(c.project)
        add(hostName(c.host))
        if (c.kind == "deploy") add("上线单")
        if (c.round > 0) add("返工 ${c.round}")
        when {
            c.col == "running" -> add("开工 ${hm(c.started)} · 已 ${dur(c.started, 0)}")
            c.completed > 0 -> add("完成 ${hm(c.completed)}" + if (c.started > 0) " · 用时 " + dur(c.started, c.completed) else "")
            c.created > 0 -> add("派出 ${hm(c.created)}")
        }
    }.joinToString(" · ")
    KitBox(k, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), hot = hot,
        onClick = { if (open) vm.boardOpen.remove(c.id) else vm.boardOpen.add(c.id) }) {
        Text(c.title, style = k.t(14.sp, if (hot) k.err else k.ink, FontWeight.SemiBold))
        Text(meta, style = k.t(12.sp, k.dim), modifier = Modifier.padding(top = 2.dp))
        etaLine(c.eta)?.let { (s, late) ->
            Text(s, style = k.t(12.sp, if (late) k.err else k.ink, if (late) FontWeight.Bold else null), modifier = Modifier.padding(top = 2.dp))
        }
        if (open) {
            val info = buildList {
                add("卡号 ${c.id}"); if (c.agent.isNotBlank()) add(c.agent); add("看板状态 ${c.status}")
                if (c.verdict.isNotBlank()) add("验收 ${c.verdict}")
                if (c.root.isNotBlank() && c.root != c.id) add("根卡 ${c.root}")
            }.joinToString(" · ")
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = k.dim.copy(alpha = 0.3f))
            Text(info, style = k.t(12.sp, k.dim))
            c.notes.forEach { (t, s) -> Text("$t  $s", style = k.t(12.sp, k.ink), modifier = Modifier.padding(top = 3.dp)) }
            if (c.hasBrief) BriefLink(k) { vm.openBrief(c.title, "id", c.id) }
        }
    }
}

@Composable
private fun QueueCard(vm: AppModel, k: Kit, q: BQueue) {
    val id = "q:" + q.key
    val open = id in vm.boardOpen
    KitBox(k, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        onClick = { if (open) vm.boardOpen.remove(id) else vm.boardOpen.add(id) }) {
        Text(q.title, style = k.t(14.sp, k.ink, FontWeight.SemiBold))
        Text(listOf(q.project, q.agent, if (q.state == "hold") "暂缓" else "").filter { it.isNotBlank() }.joinToString(" · "),
            style = k.t(12.sp, k.dim), modifier = Modifier.padding(top = 2.dp))
        if (q.eta > 0) Text("预计 ${hm(q.eta)} 完成", style = k.t(12.sp, k.ink), modifier = Modifier.padding(top = 2.dp))
        if (q.blockedByHold) Text("被前面暂缓的卡挡住", style = k.t(12.sp, k.dim), modifier = Modifier.padding(top = 2.dp))
        if (open) {
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = k.dim.copy(alpha = 0.3f))
            Text("队列键 ${q.key}", style = k.t(12.sp, k.dim))
            if (q.hasBrief) BriefLink(k) { vm.openBrief(q.title, "q", q.key) }
        }
    }
}

@Composable
private fun BriefLink(k: Kit, onClick: () -> Unit) {
    Text("派单说明 ›", style = k.t(13.sp, k.acc, FontWeight.Bold),
        modifier = Modifier.padding(top = 6.dp).clickable(onClick = onClick).padding(vertical = 4.dp))
}
