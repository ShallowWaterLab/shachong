package app.suishen.shachong

import org.json.JSONArray
import org.json.JSONObject

/*
 * Agents' Bar 的标签：定义、筛选、编辑。全是不依赖界面的纯函数，测试在 src/test 的 BoardTagsTest.kt。
 * 界面在 BoardTagsUi.kt，存取在 Prefs（boardTags / boardTab）。
 */

/**
 * 一个标签。projects 空 = 全部项目，cols 空 = 全部状态（存栏目的 key）；两样都有时要同时满足。
 * 自动标签的 id 是 "p:项目名"，转成可编辑的以后 id 不变，选中的标签不会丢；新增的是 "t:随机"。
 */
data class TagDef(val id: String, val name: String, val projects: List<String> = emptyList(),
                  val cols: List<String> = emptyList(), val hidden: Boolean = false) {
    fun matches(project: String, col: String) =
        (projects.isEmpty() || project in projects) && (cols.isEmpty() || col in cols)
}

/** 标签栏上的一格。tag 为 null 的是「全部」和「其他」，不能编辑。 */
class BoardTab(val id: String, val name: String, val tag: TagDef? = null)

/** 正在新增或编辑的标签。base 是打开时的全部标签（没自定义过时是当时的自动标签），保存时以它为准，期间看板刷新也不影响。 */
data class TagDraft(val base: List<TagDef>, val id: String?, val name: String, val projects: List<String>,
                    val cols: List<String>, val hidden: Boolean, val pos: Int) {
    /** 标签栏上可以排的位置有几个（不算「全部」「其他」和别的隐藏标签）。 */
    val slots get() = base.count { !it.hidden && it.id != id } + 1
}

class BoardColumn(val col: BCol, val cards: List<BCard>, val queue: List<BQueue>) { val size get() = cards.size + queue.size }
/** 当前标签下要显示的东西。hiddenOld：因为超过 2 天没显示的已完成有几张。 */
class BoardView(val columns: List<BoardColumn>, val eta: List<BEtaProject>, val hiddenOld: Int)

object BoardTags {
    const val ALL = "all"
    const val OTHER = "other"
    const val ALL_NAME = "全部"
    const val OTHER_NAME = "其他"
    const val QUEUE = "queue"   // 待派队列的栏目 key
    private const val OLD = 48 * 3600L

    private fun hasProject(p: String) = p.isNotBlank() && p != "-"

    /** 看板上现在有的项目，按出现顺序。 */
    fun projectsOf(st: BoardState): List<String> =
        (st.cards.map { it.project } + st.queue.map { it.project }).filter(::hasProject).distinct()

    /** 没自定义过时的标签：每个项目一个。项目刚好叫「全部」「其他」时加个后缀，免得和固定的两个混。 */
    fun auto(st: BoardState): List<TagDef> {
        val used = mutableSetOf(ALL_NAME, OTHER_NAME)
        return projectsOf(st).map { p ->
            var n = p.trim()
            var i = 2
            while (n in used) n = "${p.trim()} (${i++})"
            used += n
            TagDef("p:$p", n, listOf(p))
        }
    }

    /** 看得见的卡和队列（项目, 栏目）。栏目不在服务器给的列表里的本来就不显示，不算。 */
    private fun entries(st: BoardState): List<Pair<String, String>> {
        val keys = st.columns.map { it.key }.toSet()
        return st.cards.filter { it.col in keys && it.col != QUEUE }.map { it.project to it.col } +
            (if (QUEUE in keys) st.queue.map { it.project to QUEUE } else emptyList())
    }

    /** 有没有归类。隐藏的标签也算；只按状态筛的不算，否则新项目会被漏掉。 */
    private fun classified(tags: List<TagDef>, project: String, col: String) =
        tags.any { it.projects.isNotEmpty() && it.matches(project, col) }

    /** 标签栏：全部、各标签、（自定义过并且有没归类的才有）其他。tags 为 null = 没自定义过。 */
    fun tabs(st: BoardState, tags: List<TagDef>?): List<BoardTab> = buildList {
        add(BoardTab(ALL, ALL_NAME))
        (tags ?: auto(st)).filter { !it.hidden }.forEach { add(BoardTab(it.id, it.name, it)) }
        if (tags != null && entries(st).any { (p, c) -> !classified(tags, p, c) }) add(BoardTab(OTHER, OTHER_NAME))
    }

    /** 选中的标签还在就用它，没了就回到「全部」。 */
    fun validTab(st: BoardState, tags: List<TagDef>?, sel: String) = if (tabs(st, tags).any { it.id == sel }) sel else ALL

    fun view(st: BoardState, tags: List<TagDef>?, sel: String, showOld: Boolean): BoardView {
        val id = validTab(st, tags, sel)
        val tag = (tags ?: auto(st)).firstOrNull { it.id == id }
        val match: (String, String) -> Boolean = when {
            id == OTHER -> { p, c -> !classified(tags.orEmpty(), p, c) }
            tag != null -> tag::matches
            else -> { _, _ -> true }
        }
        val cut = st.now - OLD
        var hiddenOld = 0
        val columns = st.columns.map { c ->
            if (c.key == QUEUE) BoardColumn(c, emptyList(), st.queue.filter { match(it.project, QUEUE) }.sortedBy { it.order })
            else {
                val (show, old) = st.cards.filter { it.col == c.key && match(it.project, c.key) }
                    .partition { !c.finished || showOld || maxOf(it.completed, it.created) >= cut }
                hiddenOld += old.size
                BoardColumn(c, show.sortedByDescending { if (it.completed > 0) it.completed else if (it.started > 0) it.started else it.created }, emptyList())
            }
        }.filter { it.size > 0 }

        // 预计时间是整个项目的。只选了项目的标签直接按项目名筛；带状态的和「其他」，要这个项目有没做完的任务在这个标签里才显示
        val open = st.columns.filter { !it.finished }.map { it.key }.toSet()
        val live = entries(st).filter { (p, c) -> c in open && match(p, c) }.map { it.first }.toSet()
        val eta = st.etaProjects.filter { e ->
            e.remaining > 0 && when {
                id == ALL -> true
                tag != null && tag.cols.isEmpty() -> e.name in tag.projects
                else -> e.name in live
            }
        }.sortedBy { it.name }
        return BoardView(columns, eta, hiddenOld)
    }

    // ---------------- 编辑 ----------------

    fun newDraft(st: BoardState, tags: List<TagDef>?): TagDraft {
        val base = tags ?: auto(st)
        return TagDraft(base, null, "", emptyList(), emptyList(), false, base.count { !it.hidden })
    }

    fun editDraft(st: BoardState, tags: List<TagDef>?, tag: TagDef): TagDraft {
        val base = tags ?: auto(st)
        return TagDraft(base, tag.id, tag.name, tag.projects, tag.cols, tag.hidden, posOf(base, tag.id))
    }

    private fun posOf(base: List<TagDef>, id: String) = base.takeWhile { it.id != id }.count { !it.hidden }

    /** 不能保存的原因；能保存返回 null。 */
    fun problem(d: TagDraft): String? {
        val n = d.name.trim()
        return when {
            n.isEmpty() -> "请写标签名"
            n == ALL_NAME || n == OTHER_NAME -> "不能叫「$n」，这个名字已经固定用了"
            d.base.any { it.id != d.id && it.name == n } -> "已经有叫「$n」的标签了" +
                if (d.base.any { it.id != d.id && it.name == n && it.hidden }) "（隐藏着）" else ""
            d.projects.isEmpty() && d.cols.isEmpty() -> "项目和状态至少选一样"
            else -> null
        }
    }

    /** 保存后的全部标签。newId 只在新增时用。 */
    fun save(d: TagDraft, newId: String): List<TagDef> {
        val t = TagDef(d.id ?: newId, d.name.trim(), d.projects, d.cols, d.hidden)
        if (d.id != null && (d.hidden || d.pos == posOf(d.base, d.id)))   // 没挪位置：原地替换，和隐藏标签的相对顺序不变
            return d.base.map { if (it.id == d.id) t else it }
        val rest = d.base.filter { it.id != d.id }
        val before = rest.filter { !it.hidden }.getOrNull(d.pos)
        val i = if (before == null) rest.size else rest.indexOf(before)
        return rest.take(i) + t + rest.drop(i)
    }

    fun delete(d: TagDraft): List<TagDef> = d.base.filter { it.id != d.id }

    fun unhide(tags: List<TagDef>, id: String) = tags.map { if (it.id == id) it.copy(hidden = false) else it }

    /** 编辑页里可选的项目：看板上有的，加上任何标签里用到、但现在没有卡的。 */
    fun projectChoices(st: BoardState, d: TagDraft): List<String> =
        (projectsOf(st) + d.base.flatMap { it.projects } + d.projects).distinct()

    /** 可选的状态（key, 名字）：服务器给的栏目，加上标签里用到、但服务器已经没有的。 */
    fun colChoices(st: BoardState, d: TagDraft): List<Pair<String, String>> {
        val now = st.columns.map { it.key to it.name }
        return now + d.cols.filter { k -> now.none { it.first == k } }.map { it to "$it（看板上已没有）" }
    }

    // ---------------- 存取 ----------------

    fun toJson(tags: List<TagDef>): String = JSONArray().apply {
        tags.forEach {
            put(JSONObject().put("id", it.id).put("name", it.name).put("projects", JSONArray(it.projects))
                .put("cols", JSONArray(it.cols)).put("hidden", it.hidden))
        }
    }.toString()

    /** 空的或读不懂的都当作没自定义过。 */
    fun fromJson(s: String): List<TagDef>? = if (s.isBlank()) null else runCatching {
        fun JSONArray?.strs() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
        val a = JSONArray(s)
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            TagDef(it.getString("id"), it.getString("name"), it.optJSONArray("projects").strs(), it.optJSONArray("cols").strs(), it.optBoolean("hidden"))
        }
    }.getOrNull()
}
