package app.suishen.shachong

import org.junit.Assert.*
import org.junit.Test

/** Agents' Bar 标签的筛选和编辑规则。跑法：phone_claude/app/run_tests.sh */
class BoardTagsTest {
    private val now = 1_000_000L
    private val cols = listOf("human", "running", "queue", "pass", "done").map {
        BCol(it, "名-$it", "", it == "human", it == "pass" || it == "done", it == "done") }

    private fun card(id: String, project: String, col: String, created: Long = now) =
        BCard(id, id, project, "", "", "", col, "", "", 0, "", false, created, 0, 0, emptyList())
    private fun q(key: String, project: String, order: Int = 0) = BQueue(key, project, "", key, "", order, false)
    private fun eta(name: String, remaining: Int = 1) = BEtaProject(name, 0, 0, remaining, 0, false)
    private fun state(cards: List<BCard>, queue: List<BQueue> = emptyList(), eta: List<BEtaProject> = emptyList()) =
        BoardState(1, cols, now, cards, queue, emptyList(), emptyList(), false, false, eta)

    private val st = state(
        listOf(card("a1", "A", "running"), card("a2", "A", "pass"), card("b1", "B", "running"), card("n1", "-", "pass"), card("n2", "", "running")),
        listOf(q("qc", "C", 2), q("qa", "A", 1)), listOf(eta("B"), eta("A"), eta("C"), eta("A0", 0)))

    private fun ids(st: BoardState, tags: List<TagDef>?, sel: String, old: Boolean = false) =
        BoardTags.view(st, tags, sel, old).columns.flatMap { c -> c.queue.map { it.key } + c.cards.map { it.id } }.toSet()
    private fun names(st: BoardState, tags: List<TagDef>?) = BoardTags.tabs(st, tags).map { it.name }
    private fun etas(tags: List<TagDef>?, sel: String) = BoardTags.view(st, tags, sel, false).eta.map { it.name }

    @Test fun `没自定义过时和以前一样按项目列`() {
        assertEquals(listOf("全部", "A", "B", "C"), names(st, null))
        assertEquals(setOf("a1", "a2", "b1", "n1", "n2", "qa", "qc"), ids(st, null, "all"))
        assertEquals(setOf("a1", "a2", "qa"), ids(st, null, "p:A"))
        assertEquals(listOf("A", "B", "C"), etas(null, "all"))
        assertEquals(listOf("A"), etas(null, "p:A"))
    }

    @Test fun `没有任何项目时只有全部`() = assertEquals(listOf("全部"), names(state(listOf(card("x", "-", "running"))), null))

    @Test fun `项目和状态要同时满足，一张卡可以在多个标签里`() {
        val tags = listOf(TagDef("1", "两个", listOf("A", "B")), TagDef("2", "A在跑", listOf("A"), listOf("running")), TagDef("3", "在跑", cols = listOf("running")))
        assertEquals(setOf("a1", "a2", "b1", "qa"), ids(st, tags, "1"))
        assertEquals(setOf("a1"), ids(st, tags, "2"))
        assertEquals(setOf("a1", "b1", "n2"), ids(st, tags, "3"))
    }

    @Test fun `待派队列按状态选`() {
        val tags = listOf(TagDef("1", "排队", cols = listOf("queue")), TagDef("2", "A排队", listOf("A"), listOf("queue")))
        assertEquals(setOf("qa", "qc"), ids(st, tags, "1"))
        assertEquals(setOf("qa"), ids(st, tags, "2"))
        assertEquals(listOf("qa", "qc"), BoardTags.view(st, tags, "1", false).columns.single().queue.map { it.key })
    }

    @Test fun `其他收没归类的，包括没写项目的`() {
        val tags = listOf(TagDef("1", "A", listOf("A")))
        assertEquals(listOf("全部", "A", "其他"), names(st, tags))
        assertEquals(setOf("b1", "n1", "n2", "qc"), ids(st, tags, "other"))
        assertEquals(listOf("B", "C"), etas(tags, "other"))
    }

    @Test fun `隐藏的标签算归类，只按状态筛的不算`() {
        val tags = listOf(TagDef("1", "A", listOf("A"), hidden = true), TagDef("2", "在跑", cols = listOf("running")))
        assertEquals(listOf("全部", "在跑", "其他"), names(st, tags))
        assertEquals(setOf("b1", "n1", "n2", "qc"), ids(st, tags, "other"))
    }

    @Test fun `带状态的项目标签，没选的状态进其他`() {
        val tags = listOf(TagDef("1", "x", listOf("A", "B", "C"), listOf("running", "queue")))
        assertEquals(setOf("a2", "n1", "n2"), ids(st, tags, "other"))
    }

    @Test fun `都归类了就没有其他`() {
        val s = state(listOf(card("a", "A", "running")), listOf(q("q", "A")))
        assertEquals(listOf("全部", "A"), names(s, listOf(TagDef("1", "A", listOf("A")))))
    }

    @Test fun `不显示的栏目里的卡不会弄出空的其他`() {
        val s = state(listOf(card("a", "A", "running"), card("z", "Z", "no-such-col")))
        assertEquals(listOf("全部", "A"), names(s, listOf(TagDef("1", "A", listOf("A")))))
    }

    @Test fun `标签全删光只剩全部和其他`() {
        assertEquals(listOf("全部", "其他"), names(st, emptyList()))
        assertEquals(ids(st, null, "all"), ids(st, emptyList(), "other"))
    }

    @Test fun `空栏目不显示，旧的已完成按开关`() {
        val s = state(listOf(card("new", "A", "pass"), card("old", "A", "pass", now - 49 * 3600), card("b", "B", "done", now - 49 * 3600)))
        val v = BoardTags.view(s, null, "p:A", false)
        assertEquals(listOf("pass"), v.columns.map { it.col.key })
        assertEquals(1, v.hiddenOld)
        val b = BoardTags.view(s, null, "p:B", false)
        assertTrue(b.columns.isEmpty()); assertEquals(1, b.hiddenOld)
        assertEquals(setOf("b"), ids(s, null, "p:B", old = true))
    }

    @Test fun `选中的标签没了回到全部`() {
        val tags = listOf(TagDef("1", "A", listOf("A")), TagDef("2", "B", listOf("B"), hidden = true))
        assertEquals("1", BoardTags.validTab(st, tags, "1"))
        assertEquals("all", BoardTags.validTab(st, tags, "2"))
        assertEquals("all", BoardTags.validTab(st, tags, "gone"))
        assertEquals("all", BoardTags.validTab(st, null, "other"))
        assertEquals(ids(st, null, "all"), ids(st, tags, "gone"))
    }

    @Test fun `状态标签的预计时间只列有没做完任务的项目`() {
        val tags = listOf(TagDef("1", "在跑", cols = listOf("running")), TagDef("2", "通过", cols = listOf("pass")))
        assertEquals(listOf("A", "B"), etas(tags, "1"))
        assertEquals(emptyList<String>(), etas(tags, "2"))
    }

    @Test fun `第一次新增时自动标签原样保留`() {
        val d = BoardTags.newDraft(st, null).copy(name = " 新 ", cols = listOf("running"))
        val tags = BoardTags.save(d, "t:1")
        assertEquals(listOf("A", "B", "C", "新"), tags.map { it.name })
        for (p in listOf("p:A", "p:B", "p:C")) assertEquals(ids(st, null, p), ids(st, tags, p))   // id 不变，选中的不会丢
        assertEquals(listOf("全部", "A", "B", "C", "新", "其他"), names(st, tags))
    }

    @Test fun `名字检查`() {
        val base = listOf(TagDef("1", "A", listOf("A")), TagDef("2", "B", listOf("B"), hidden = true))
        fun p(name: String, id: String? = null) = BoardTags.problem(TagDraft(base, id, name, listOf("A"), emptyList(), false, 0))
        for (bad in listOf("", "  ", "全部", " 其他 ", "A", " A", "B")) assertNotNull(bad, p(bad))
        assertNull(p("A", id = "1")); assertNull(p("新的"))
        assertNotNull(BoardTags.problem(TagDraft(base, null, "新的", emptyList(), emptyList(), false, 0)))
        assertNull(BoardTags.problem(TagDraft(base, null, "新的", emptyList(), listOf("running"), false, 0)))
    }

    @Test fun `移动会跳过隐藏的标签`() {
        val base = listOf(TagDef("1", "A", listOf("A")), TagDef("h", "H", listOf("H"), hidden = true), TagDef("2", "B", listOf("B")), TagDef("3", "C", listOf("C")))
        fun vis(l: List<TagDef>) = l.filter { !it.hidden }.map { it.name }
        val d = BoardTags.editDraft(st, base, base[2])
        assertEquals(1, d.pos); assertEquals(3, d.slots)
        assertEquals(base, BoardTags.save(d, ""))
        assertEquals(listOf("B", "A", "C"), vis(BoardTags.save(d.copy(pos = 0), "")))
        assertEquals(listOf("A", "C", "B"), vis(BoardTags.save(d.copy(pos = 2), "")))
        assertEquals(listOf("新", "A", "B", "C"), vis(BoardTags.save(BoardTags.newDraft(st, base).copy(name = "新", pos = 0), "n")))
        assertEquals(4, BoardTags.save(d.copy(pos = 2), "").size)
    }

    @Test fun `隐藏、找回、删除`() {
        val base = BoardTags.auto(st)
        val d = BoardTags.editDraft(st, null, base[1])
        val hid = BoardTags.save(d.copy(hidden = true), "")
        assertEquals(listOf("全部", "A", "C", "其他"), names(st, hid))
        assertFalse("b1" in ids(st, hid, "other"))
        assertEquals(base, BoardTags.unhide(hid, "p:B"))
        val del = BoardTags.delete(d)
        assertEquals(listOf("p:A", "p:C"), del.map { it.id })
        assertTrue("b1" in ids(st, del, "other"))
    }

    @Test fun `没有卡的项目和没了的状态在编辑页里还在`() {
        val base = listOf(TagDef("1", "x", listOf("旧项目"), listOf("gone")), TagDef("2", "y", listOf("另一个")))
        val d = BoardTags.editDraft(st, base, base[0])
        assertEquals(listOf("A", "B", "C", "旧项目", "另一个"), BoardTags.projectChoices(st, d))
        assertEquals("gone", BoardTags.colChoices(st, d).last().first)
        assertTrue("旧项目" in BoardTags.projectChoices(st, d.copy(projects = emptyList())))   // 取消勾选后也不会消失
    }

    @Test fun `项目名和固定标签撞名`() {
        val s = state(listOf(card("1", "全部", "running"), card("2", "其他", "running"), card("3", "A", "running"), card("4", "A ", "running")))
        assertEquals(listOf("全部", "全部 (2)", "其他 (2)", "A", "A (2)"), names(s, null))
        assertEquals(setOf("1"), ids(s, null, "p:全部"))
    }

    @Test fun `存取`() {
        val tags = listOf(TagDef("p:A", "引号\"和\n换行", listOf("A", "乙"), listOf("running"), true), TagDef("t:1", "x", cols = listOf("queue")))
        assertEquals(tags, BoardTags.fromJson(BoardTags.toJson(tags)))
        assertEquals(emptyList<TagDef>(), BoardTags.fromJson(BoardTags.toJson(emptyList())))   // 删光 ≠ 没自定义过
        assertNull(BoardTags.fromJson("")); assertNull(BoardTags.fromJson("{坏的"))
    }
}
