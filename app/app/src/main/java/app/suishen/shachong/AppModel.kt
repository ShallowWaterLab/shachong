package app.suishen.shachong

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/** Settings 是设置一级页；ConnEdit / StylePick / PubKey / ServerInfo 是它的二级页。 */
enum class Screen { Sessions, Chat, Settings, ConnEdit, StylePick, PubKey, ServerInfo, Terminal, Guide, Changelog, Board, Voice }

/**
 * 连接二维码里的内容：shachong://setup?h=SSH主机&u=用户&p=SSH端口&r=服务端口&t=令牌&n=显示名称
 * 由服务器上的 deploy/setup_qr.sh 生成。App 内扫码只认这个新前缀；
 * 系统相机点链接只认新前缀（见 AndroidManifest），避免和旧版 App 抢链接。
 */
data class SetupInfo(val host: String, val user: String, val sshPort: Int, val remotePort: Int, val token: String, val name: String) {
    companion object {
        fun parse(text: String): SetupInfo? {
            val u = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
            if (u.scheme != SCHEME || u.host != "setup") return null
            val h = u.getQueryParameter("h")?.trim().orEmpty()
            val user = u.getQueryParameter("u")?.trim().orEmpty()
            val t = u.getQueryParameter("t")?.trim().orEmpty()
            if (h.isEmpty() || user.isEmpty() || t.isEmpty()) return null
            return SetupInfo(h, user, u.getQueryParameter("p")?.toIntOrNull() ?: 22,
                u.getQueryParameter("r")?.toIntOrNull() ?: 8846, t, u.getQueryParameter("n")?.trim().orEmpty())
        }
        const val SCHEME = "shachong"
    }
}

class AppModel(private val app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    init { Notify.channels(app) }

    // ---------- 连接列表 ----------
    val conns = mutableStateListOf<Conn>().apply { addAll(prefs.conns) }
    var currentId by mutableStateOf(prefs.current?.id ?: "")
        private set
    val current: Conn? get() = conns.firstOrNull { it.id == currentId }
    /** 界面上显示的服务器名称。 */
    val serverName: String get() = current?.title ?: "服务器"
    /** 正在编辑的连接；null 表示新建。 */
    var editingId by mutableStateOf<String?>(null)

    private fun reloadConns() { conns.clear(); conns.addAll(prefs.conns) }

    /** 切到另一个连接：断开旧隧道，清空列表，重新加载。 */
    fun switchConn(id: String) {
        leaveChat()
        stopWatch()
        Tunnel.disconnect(); cachedApi = null
        dropTerminal()
        prefs.currentId = id; currentId = id
        sessions.clear(); projects.clear(); agentNames.clear(); prefs.agentNames = ""; update = null; updateChecked = false; serverInfo = null
        status = ""
        testConnection()
    }

    /** 保存一条连接（新建或修改），并切过去测试。 */
    fun saveConn(c: Conn) {
        val old = conns.firstOrNull { it.id == c.id }
        // 地址或端口变了，旧指纹就不再适用
        if (old != null && (old.host != c.host || old.sshPort != c.sshPort)) Tunnel.forgetHost(app, c.id)
        prefs.save(c); reloadConns()
        if (c.id == currentId) { Tunnel.disconnect(); cachedApi = null; currentId = ""; }
        switchConn(c.id)
    }

    fun deleteConn(id: String) {
        Tunnel.forgetHost(app, id)
        prefs.remove(id); reloadConns()
        if (id == currentId) {
            val next = conns.firstOrNull()
            if (next != null) switchConn(next.id) else { leaveChat(); stopWatch(); Tunnel.disconnect(); cachedApi = null; prefs.currentId = ""; currentId = ""; sessions.clear(); status = "" }
        }
    }

    /** 二维码里的连接已经保存过（同一地址、用户、端口）就更新它，否则新建。 */
    fun connFromSetup(info: SetupInfo): Conn {
        val same = conns.firstOrNull { it.host == info.host && it.user == info.user && it.sshPort == info.sshPort }
        return (same ?: Conn()).copy(name = info.name.ifBlank { same?.name ?: "" }, host = info.host, user = info.user,
            sshPort = info.sshPort, remotePort = info.remotePort, token = info.token)
    }
    fun isKnownSetup(info: SetupInfo) = conns.any { it.host == info.host && it.user == info.user && it.sshPort == info.sshPort }

    var style by mutableStateOf(UiStyle.from(prefs.style))
        private set

    fun updateStyle(s: UiStyle) { style = s; prefs.style = s.name }
    fun cycleStyle() {
        val all = UiStyle.entries
        updateStyle(all[(all.indexOf(style) + 1) % all.size])
        toast = "界面风格：" + style.label
    }

    /** 用手机相机扫码、点链接进来的连接，等用户确认。 */
    var pendingSetup by mutableStateOf<SetupInfo?>(null)

    fun offerSetup(text: String) {
        val info = SetupInfo.parse(text)
        if (info == null) { toast = "这不是随身沙虫的连接二维码"; return }
        pendingSetup = info
    }

    fun applySetup() {
        val info = pendingSetup ?: return
        pendingSetup = null
        saveConn(connFromSetup(info))
        screen = Screen.Settings
    }

    var screen by mutableStateOf(if (prefs.configured) Screen.Sessions else Screen.Settings)
    var status by mutableStateOf("")
    var toast by mutableStateOf<String?>(null)

    // 会话列表
    val sessions = mutableStateListOf<SessionInfo>()
    var loading by mutableStateOf(false)
    /** 服务器上 projects.json 里的项目；为空表示服务端不分项目。 */
    val projects = mutableStateListOf<String>()
    var project by mutableStateOf(prefs.project)
    fun selectProject(p: String) {
        if (p == project) return
        project = p; prefs.project = p
        search = ""
        sessions.clear()
        refreshSessions()
    }

    // 当前对话
    // ---------- 在线升级 ----------
    val versionCode: Long = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
    val versionName: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: ""
    var update by mutableStateOf<UpdateInfo?>(null)
    /** 下载进度 0..1；null 表示没在下载。 */
    var updateProgress by mutableStateOf<Float?>(null)
    private var updateChecked = false

    fun checkUpdate(manual: Boolean = false) {
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { api().appVersion() }
                update = info?.takeIf { it.versionCode > versionCode }
                if (manual) toast = if (update != null) "有新版本 ${update!!.versionName}" else "已经是最新版"
            } catch (e: Exception) {
                if (manual) toast = errText(e)
            }
        }
    }

    fun installUpdate() {
        val info = update ?: return
        if (updateProgress != null) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            toast = "请允许随身沙虫「安装未知应用」，再回来点一次更新"
            app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        updateProgress = 0f
        viewModelScope.launch {
            try {
                val f = java.io.File(app.cacheDir, "update/shachong.apk")
                withContext(Dispatchers.IO) {
                    api().downloadApk(f, info.sha256) { n ->
                        if (info.size > 0) updateProgress = (n.toFloat() / info.size).coerceIn(0f, 1f)
                    }
                }
                val uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)
                app.startActivity(Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                toast = errText(e)
            } finally {
                updateProgress = null
            }
        }
    }

    var sessionId by mutableStateOf<String?>(null)
    /** 当前对话所属的项目（打开时定下，之后切标签不影响它）。 */
    var chatProject by mutableStateOf<String?>(null)
    val items = mutableStateListOf<Ev>()
    val permissions = mutableStateListOf<Ev>()
    var busy by mutableStateOf(false)
    var connected by mutableStateOf(false)
    /** 每个入口背后是哪个智能体。界面上凡是要称呼它的地方都用这里的名字，别写死 Claude。 */
    private val agentNames = mutableStateMapOf<String, String>().apply {
        runCatching { JSONObject(prefs.agentNames).let { o -> o.keys().forEach { k -> put(k, o.getString(k)) } } }
    }
    private fun noteAgents(m: Map<String, String>) {
        agentNames.putAll(m)
        prefs.agentNames = JSONObject(agentNames.toMap()).toString()
    }
    /** 还不知道是谁（第一次、还没连上）就叫 AI，不要猜。 */
    private fun agentOf(proj: String?): String = agentNames[proj ?: ""] ?: "AI"
    /** 列表页当前入口、会话页当前会话的智能体名字。 */
    val agent: String get() = agentOf(project)
    val chatAgent: String get() = agentOf(chatProject)

    /** 当前会话的权限档位，以及这台电脑允许的档位。 */
    var mode by mutableStateOf("")
    val modes = mutableStateListOf<String>()
    private var chatTerminal by mutableStateOf(false)

    fun changeMode(m: String) {
        val w = ws
        if (w == null || !connected) { toast = "还没连上，稍等一下"; return }
        w.send(JSONObject().put("type", "set_mode").put("mode", m).toString())
    }

    private var cachedApi: Pair<Int, Api>? = null
    private var ws: WebSocket? = null
    private var gen = 0
    private var lastSeq = 0
    private var backoff = 1_000L

    private suspend fun api(): Api = withContext(Dispatchers.IO) {
        val c = current ?: throw java.io.IOException("还没有连接：到设置里添加一个")
        val port = Tunnel.connect(app, c)
        cachedApi?.takeIf { it.first == port }?.second
            ?: Api(port, c.token).also { cachedApi = port to it }
    }

    private fun errText(e: Throwable): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("Auth fail", true) -> "SSH 登录失败：公钥还没加到服务器上？"
            m.contains("HostKey has been changed", true) -> "服务器指纹变了！可能被冒充。确认无误后到设置里这个连接的页面点「忘记服务器指纹」。"
            m.contains("UnknownHost", true) -> "找不到服务器地址"
            m.contains("timeout", true) || m.contains("timed out", true) -> "连接超时"
            m.contains("Connection refused", true) || m.contains("unexpected end of stream", true) ->
                "SSH 通了但服务没响应：电脑关机了，或者服务、隧道没运行"
            else -> m
        }
    }

    // ---------- 设置 ----------

    fun publicKey(): String = Tunnel.publicKey(app)

    fun testConnection() {
        status = "连接中…"
        viewModelScope.launch {
            status = try {
                Tunnel.disconnect()
                cachedApi = null
                val a = api()
                val ok = withContext(Dispatchers.IO) { a.ping() }
                if (!ok) "SSH 已连上，但服务没响应（服务或隧道没运行）\n指纹：${Tunnel.fingerprint}"
                else {
                    val n = withContext(Dispatchers.IO) { a.projects().firstOrNull().let { p -> a.sessions(p?.name).size } }
                    "✅ 连接成功，${serverName} 上有 $n 个会话\n服务器指纹：${Tunnel.fingerprint}"
                }
            } catch (e: Exception) {
                "❌ " + errText(e)
            }
        }
    }

    fun knowsHost(id: String) = Tunnel.knowsHost(app, id)

    fun forgetHost(id: String) {
        Tunnel.forgetHost(app, id)
        cachedApi = null
        status = "已忘记服务器指纹，下次连接会重新记住。"
    }

    // ---------- 会话列表 ----------

    fun refreshSessions() {
        loading = true
        viewModelScope.launch {
            try {
                val (entries, list) = withContext(Dispatchers.IO) {
                    val a = api()
                    val entries = a.projects()
                    val names = entries.map { it.name }
                    val cur = if (names.isEmpty()) "" else if (project in names) project else names.first()
                    entries to (cur to a.sessions(cur.ifEmpty { null }, showArchived))
                }
                projects.clear(); projects.addAll(entries.map { it.name })
                // 不分入口的旧服务端只有 Claude
                noteAgents(if (entries.isEmpty()) mapOf("" to "Claude") else entries.associate { it.name to it.agentName })
                if (list.first != project) { project = list.first; prefs.project = list.first }
                sessions.clear(); sessions.addAll(list.second)
                if (!updateChecked) { updateChecked = true; checkUpdate() }
                status = ""
                loadServerInfo()
                startWatch()
            } catch (e: Exception) {
                Tunnel.disconnect()
                status = errText(e)
            } finally {
                loading = false
            }
        }
    }

    // ---------- 服务器设置（只读） ----------

    var serverInfo by mutableStateOf<ServerInfo?>(null)
    var serverInfoError by mutableStateOf("")

    fun loadServerInfo() {
        viewModelScope.launch {
            try {
                serverInfo = withContext(Dispatchers.IO) { api().server() }
                serverInfo?.projects?.let { l -> noteAgents(l.associate { it.name to it.agentName }) }   // 旧版服务端只有这里分得出是谁
                serverInfoError = if (serverInfo == null) "电脑上的服务端版本太旧，还不能查看服务器设置。" else ""
            } catch (e: Exception) {
                serverInfoError = errText(e)
            }
        }
    }

    /** 电脑上是否开放了终端：对话里以会话事件为准，别处看服务器设置。 */
    val terminalAllowed: Boolean get() = if (screen == Screen.Chat && connected) chatTerminal else serverInfo?.terminal == true

    // ---------- 深浅色 ----------

    /** "system" 跟随系统 / "light" / "dark"。 */
    var darkMode by mutableStateOf(prefs.darkMode)
        private set
    /** 当前实际是不是深色（MainActivity 每次重画时更新），菜单用它决定显示「切到浅色」还是「切到深色」。 */
    var effectiveDark = false
    fun changeDarkMode(m: String) { darkMode = m; prefs.darkMode = m }

    // ---------- 看板（Board.kt） ----------

    var boardUrl by mutableStateOf(prefs.boardUrl)
        private set
    fun changeBoardUrl(raw: String) {
        val v = normalizeBoardUrl(raw)
        prefs.boardUrl = v; boardUrl = v; board = null; boardErr = ""
    }
    /** 从哪个页面进的看板，返回时回到那里（会话页进来的，对话连接不断）。 */
    private var boardReturn = Screen.Sessions
    var board by mutableStateOf<BoardState?>(null)
    var boardErr by mutableStateOf("")
    var boardLoading by mutableStateOf(false)
    /** 自定义标签；null = 没自定义过，按项目自动列。筛选和编辑的规则都在 BoardTags.kt。 */
    var boardTags by mutableStateOf(BoardTags.fromJson(prefs.boardTags))
        private set
    /** 选中的标签 id，和标签定义一样存在本机。 */
    var boardTab by mutableStateOf(prefs.boardTab)
        private set
    /** 正在新增、编辑的标签；null = 没打开。放在这里，切深浅色、转屏时没保存的内容不会丢。 */
    var tagDraft by mutableStateOf<TagDraft?>(null)

    fun selectBoardTab(id: String) { boardTab = id; prefs.boardTab = id }
    /** 选中的标签没了（删除、隐藏、项目不在了）就回到「全部」。 */
    private fun checkBoardTab() {
        val st = board ?: return
        val v = BoardTags.validTab(st, boardTags, boardTab)
        if (v != boardTab) selectBoardTab(v)
    }
    /** null = 恢复自动标签。 */
    fun changeBoardTags(tags: List<TagDef>?) {
        boardTags = tags
        prefs.boardTags = tags?.let { BoardTags.toJson(it) } ?: ""
        checkBoardTab()
    }
    var boardShowOld by mutableStateOf(false)
    val boardFold = mutableStateMapOf<String, Boolean>()
    val boardOpen = mutableStateListOf<String>()
    var brief by mutableStateOf<BriefView?>(null)

    fun openBoard() {
        boardReturn = if (screen == Screen.Chat) Screen.Chat else Screen.Sessions
        brief = null
        screen = Screen.Board
    }
    fun closeBoard() { brief = null; screen = boardReturn }

    fun loadBoard() {
        val url = boardUrl
        if (url.isBlank() || boardLoading) return
        boardLoading = true
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { BoardApi.state(url) } }
            if (url == boardUrl) {
                r.onSuccess { board = it; boardErr = ""; checkBoardTab() }
                    .onFailure { boardErr = "读不到 Agents' Bar：" + (it.message ?: it.javaClass.simpleName) }
            }
            boardLoading = false
        }
    }

    fun openBrief(title: String, key: String, value: String) {
        brief = BriefView(title, null, "")
        val url = boardUrl
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { BoardApi.brief(url, key, value) } }
            if (brief?.title == title) brief = r.fold({ BriefView(title, it, "") },
                { BriefView(title, null, "读不到派单说明：" + (it.message ?: it.javaClass.simpleName)) })
        }
    }

    // ---------- 终端 ----------

    private var term: RemoteTerm? = null
    /** 从哪个页面进的终端，返回时回到那里。 */
    var termReturn by mutableStateOf(Screen.Sessions)

    fun terminal(): RemoteTerm = term ?: RemoteTerm(viewModelScope) { id, since, cols, rows, l ->
        val a = api()
        withContext(Dispatchers.IO) { a.term(id, since, chatProject ?: project.ifEmpty { null }, cols, rows, l) }
    }.also { term = it }

    fun openTerminal() {
        termReturn = if (screen == Screen.Chat) Screen.Chat else Screen.Sessions
        screen = Screen.Terminal
    }

    private fun dropTerminal() { term?.detach(); term = null }

    // ---------- 会话管理：搜索、归档、改名、删除、分叉、导出 ----------

    var search by mutableStateOf("")
    /** true 时列表显示的是已归档的会话。 */
    var showArchived by mutableStateOf(false)
    /** 长按选中的会话（弹操作菜单）、正在改名的、等确认删除的。 */
    var actionTarget by mutableStateOf<SessionInfo?>(null)
    var renaming by mutableStateOf<SessionInfo?>(null)
    var deleting by mutableStateOf<SessionInfo?>(null)

    val visibleSessions: List<SessionInfo>
        get() {
            val k = search.trim()
            return if (k.isEmpty()) sessions else sessions.filter {
                it.title.contains(k, ignoreCase = true) || it.firstPrompt.contains(k, ignoreCase = true)
            }
        }

    fun toggleArchived() {
        showArchived = !showArchived
        sessions.clear()
        refreshSessions()
    }

    private fun sessionOp(done: String, op: suspend (Api, String?) -> Unit) {
        val proj = project.ifEmpty { null }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { op(api(), proj) }
                toast = done
                refreshSessions()
            } catch (e: Exception) {
                toast = errText(e)
            }
        }
    }

    fun renameSession(s: SessionInfo, title: String) =
        sessionOp("已改名") { a, p -> a.renameSession(s.id, p, title.trim()) }

    fun archiveSession(s: SessionInfo, archived: Boolean) =
        sessionOp(if (archived) "已归档，可以在「已归档」里恢复" else "已恢复") { a, p -> a.archiveSession(s.id, p, archived) }

    fun deleteSession(s: SessionInfo) =
        sessionOp("已彻底删除") { a, p -> a.deleteSession(s.id, p) }

    fun forkSession(s: SessionInfo) =
        sessionOp("已分叉出一个新会话") { a, p -> a.forkSession(s.id, p) }

    /** 导出成 Markdown，和下载的文件存到同一个文件夹。 */
    fun exportSession(s: SessionInfo) {
        val proj = project.ifEmpty { null }
        toast = "导出中…"
        viewModelScope.launch {
            try {
                val f = withContext(Dispatchers.IO) {
                    val md = api().exportSession(s.id, proj, s.title)
                    val safe = s.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40).trim('_').ifEmpty { s.id.take(8) }
                    saveStore.save("$safe.md") { it.write(md.toByteArray()) }
                }
                toast = "已导出到 " + afterSave(f)
            } catch (e: Exception) {
                toast = "导出失败：" + errText(e)
            }
        }
    }

    /** 当前入口在电脑上接着聊用的命令（后面跟会话 ID）。 */
    val resumeTool: String get() = if (agent == "Hermes") "hermes --resume" else "claude --resume"

    /** 在电脑上接着这个会话聊的命令。 */
    fun resumeCommand(s: SessionInfo): String {
        val dir = serverInfo?.projects?.firstOrNull { it.name == project }?.path
        return (if (dir != null) "cd '$dir' && " else "") + "$resumeTool ${s.id}"
    }

    fun copyResume(s: SessionInfo) {
        val cm = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("resume", resumeCommand(s)))
        toast = "已复制，在电脑终端里粘贴运行"
    }

    // ---------- 对话 ----------

    // ---------- 输入框草稿和语音输入（VoiceCore.kt） ----------

    /** 每个会话一份草稿，切走再回来还在。新会话还没有编号，按连接和项目记。 */
    private val drafts = mutableStateMapOf<String, String>()
    val draftKey: String get() = sessionId ?: "new:$currentId:$chatProject"
    var input: String
        get() = drafts[draftKey] ?: ""
        set(v) { drafts[draftKey] = v }
    fun appendDraft(key: String, s: String) { drafts[key] = (drafts[key] ?: "").let { if (it.isBlank()) "" else it.trimEnd() + "\n" } + s }

    val voice = VoiceCtl(viewModelScope, java.io.File(app.cacheDir, "voice.pcm"), { PhoneMic(app) }, object : VoiceHost {
        override fun getText(key: String) = drafts[key] ?: ""
        override fun setText(key: String, text: String) { drafts[key] = text }
        override fun trySend(key: String): Boolean {
            if (key != draftKey || screen != Screen.Chat || !foreground) return false
            val ok = send(getText(key).trim())
            if (ok) drafts[key] = ""
            return ok
        }
        override fun toast(s: String) { this@AppModel.toast = s }
        override fun online() = hasNet(app)
    })
    /** 只留末 4 位给界面看，完整的用到时才解密。 */
    var voiceKeyTail by mutableStateOf(prefs.voiceKey.load().takeLast(4))
        private set
    var voiceSend by mutableStateOf(prefs.voiceSend)
        private set
    var voiceWords by mutableStateOf(prefs.voiceWords)
        private set
    var voiceModel by mutableStateOf(prefs.voiceModel)
        private set
    var voiceTest by mutableStateOf("")
    var voiceTesting by mutableStateOf(false)
        private set
    private var voiceReturn = Screen.Settings
    fun changeVoiceSend(v: String) { voiceSend = v; prefs.voiceSend = v }
    fun changeVoiceWords(v: String) { voiceWords = v; prefs.voiceWords = v }
    fun changeVoiceModel(v: String) { voiceModel = v; prefs.voiceModel = v }
    fun clearVoiceKey() { prefs.voiceKey.clear(); voiceKeyTail = ""; toast = "已清除密钥" }
    /** 从会话页进来的，返回时回到会话，对话连接不断。 */
    fun openVoiceSettings() { voiceReturn = if (screen == Screen.Chat) Screen.Chat else Screen.Settings; voiceTest = ""; screen = Screen.Voice }
    fun closeVoiceSettings() { screen = voiceReturn }
    private fun voiceCfg(key: String) = VoiceCfg(key, voiceModel, VoiceRules.words(voiceWords), voiceSend, prefs.voiceEndpoint)

    /** 点麦克风：正在录就停；没密钥去设置；没权限先申请。 */
    fun tapMic(act: MainActivity?) {
        if (voice.phase == VoicePhase.Recording && voice.target == draftKey) { voice.stop(); return }
        if (voiceKeyTail.isEmpty()) { openVoiceSettings(); return }
        val target = draftKey
        act?.withMic {
            val key = prefs.voiceKey.load()
            if (key.isEmpty()) { voiceKeyTail = ""; openVoiceSettings() }
            else if (target == draftKey && screen == Screen.Chat) voice.start(target, voiceCfg(key))
        }
    }

    /** 可能是去设置里换了密钥、模型回来重试的，用最新的。 */
    fun retryVoice() { voice.retry(voiceCfg(prefs.voiceKey.load())) }

    /** 真的连一次 Google，密钥和模型都被接受了才保存。 */
    fun testVoiceKey(key: String, onSaved: () -> Unit) {
        voiceTesting = true; voiceTest = ""
        viewModelScope.launch {
            val e = checkVoice(voiceCfg(key)) { hasNet(app) }
            voiceTesting = false
            if (e != null) voiceTest = "没有保存：" + e.text
            else if (prefs.voiceKey.save(key)) { voiceKeyTail = key.takeLast(4); toast = "可以用，已保存"; onSaved() }
            else voiceTest = "没有保存：手机的加密存储用不了"
        }
    }

    fun openSession(id: String?) {
        leaveChat()
        screen = Screen.Chat
        sessionId = id
        chatProject = project.ifEmpty { null }
        items.clear(); permissions.clear()
        busy = false; connected = false; lastSeq = 0; backoff = 1_000L; mode = ""
        val myGen = gen
        viewModelScope.launch {
            try {
                if (id != null) {
                    val hist = withContext(Dispatchers.IO) { api().history(id, chatProject) }
                    if (myGen == gen) items.addAll(hist)
                }
                connectWs(myGen, if (id == null) 0 else -1)
            } catch (e: Exception) {
                toast = errText(e)
                scheduleReconnect(myGen, if (id == null) 0 else -1)
            }
        }
    }

    fun leaveChat() {
        voice.interrupt()
        gen++
        ws?.close(1000, null)
        ws = null
        connected = false
    }

    private suspend fun connectWs(myGen: Int, since: Int) {
        val a = api()
        if (myGen != gen) return
        ws = a.chat(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val o = JSONObject().put("type", "open").put("since", since)
                chatProject?.let { o.put("project", it) }
                sessionId?.let { o.put("session_id", it) }
                webSocket.send(o.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val ev = runCatching { Ev.from(JSONObject(text)) }.getOrNull() ?: return
                viewModelScope.launch { if (myGen == gen) handle(ev, since) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                viewModelScope.launch {
                    if (myGen != gen) return@launch
                    connected = false
                    Tunnel.disconnect()
                    scheduleReconnect(myGen, lastSeq)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                viewModelScope.launch {
                    if (myGen != gen) return@launch
                    connected = false
                    scheduleReconnect(myGen, lastSeq)
                }
            }
        })
    }

    private fun scheduleReconnect(myGen: Int, since: Int) {
        viewModelScope.launch {
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(30_000L)
            if (myGen != gen) return@launch
            try {
                connectWs(myGen, since)
            } catch (e: Exception) {
                Tunnel.disconnect()
                if (myGen == gen) scheduleReconnect(myGen, since)
            }
        }
    }

    /** App 回到前台时调用：断着就立刻重连。 */
    /** 每次回到 App 加一，设置页靠它刷新「系统里有没有开通知」这类状态。 */
    var resumeTick by mutableIntStateOf(0)
    fun onResume() {
        resumeTick++
        if (screen == Screen.Terminal) term?.kick()
        if (screen == Screen.Chat && !connected) {
            backoff = 300L
            val myGen = ++gen
            ws?.cancel(); ws = null
            scheduleReconnect(myGen, if (lastSeq == 0 && sessionId != null && items.isNotEmpty()) -1 else lastSeq)
        }
    }

    private fun handle(ev: Ev, since: Int) {
        if (ev.seq > 0 && ev.type != "session") lastSeq = maxOf(lastSeq, ev.seq)
        when (ev.type) {
            "session" -> {
                val was = draftKey
                sessionId = ev.sessionId
                if (was != draftKey) { drafts.remove(was)?.let { drafts[draftKey] = it }; voice.rename(was, draftKey) }
                if (ev.agentName.isNotBlank()) noteAgents(mapOf((chatProject ?: "") to ev.agentName))
                busy = ev.value
                mode = ev.mode
                modes.clear(); modes.addAll(ev.modes)
                chatTerminal = ev.terminal
                connected = true
                backoff = 1_000L
                if (since < 0) lastSeq = maxOf(lastSeq, ev.seq)
                if (foreground) Notify.clearFor(app, ev.sessionId)
            }
            "busy" -> busy = ev.value
            "mode" -> mode = ev.mode
            "permission_request" -> if (permissions.none { it.id == ev.id }) permissions.add(ev)
            "permission_done" -> permissions.removeAll { it.id == ev.id }
            else -> items.add(ev)
        }
    }

    // ---------- 总览通道和通知 ----------
    // 服务端 /api/watch 推送所有会话的状态。手机据此：列表上标「工作中 / 待确认」、
    // 有会话在干活时开前台服务保持连接、做完或需要确认时发通知（每个会话各一条）。

    /** 服务端推来的一个会话的状态。done 是做完了几轮，比上次记下的大就说明又做完了一轮。 */
    data class Live(val sid: String, val project: String, val busy: Boolean, val pending: Int,
                    val done: Int, val preview: String, val hint: String, val agentName: String) {
        companion object {
            fun from(o: JSONObject) = Live(o.optString("sid"), o.optString("project"), o.optBoolean("busy"),
                o.optInt("pending"), o.optInt("done"), o.optString("preview"), o.optString("hint"), o.optString("agent_name"))
        }
    }

    val live = mutableStateMapOf<String, Live>()
    private val seenDone = HashMap<String, Int>()
    private var watchWs: WebSocket? = null
    private var watchGen = 0
    private var watchReady = false      // 收到过第一份快照
    private var watchBackoff = 1_000L
    private var workOn = false

    /** 界面是否在前台（由 MainActivity 的 onStart/onStop 设置）。 */
    var foreground = false
        set(v) {
            field = v
            if (!v) voice.interrupt()
            if (v) { startWatch(); if (screen == Screen.Chat) sessionId?.let { Notify.clearFor(app, it) } }
            // 看着会话时来的确认请求没发通知；没批准就离开了，补发一条，免得它一直干等
            else asks.toList().forEach { (sid, a) -> if (sid !in askNotified && (live[sid]?.pending ?: 0) > 0) live[sid]?.let { gotAsk(it, a.first, a.second) } }
        }
    /** 每个会话正在等的确认（工具、要做什么），以及已经为它发过通知的会话。 */
    private val asks = HashMap<String, Pair<String, String>>()
    private val askNotified = HashSet<String>()
    var notifyOn by mutableStateOf(prefs.notify)
    fun changeNotify(on: Boolean) { notifyOn = on; prefs.notify = on }

    /** 列表上的状态标记。 */
    fun liveSuffix(s: SessionInfo): String {
        val l = live[s.id]
        return when {
            l != null && l.pending > 0 -> " · 待确认"
            l?.busy ?: s.busy -> " · 工作中"
            else -> ""
        }
    }
    fun isWorking(s: SessionInfo) = live[s.id]?.let { it.busy || it.pending > 0 } ?: s.busy

    fun startWatch() {
        if (watchWs != null || current?.valid != true) return
        val g = ++watchGen
        viewModelScope.launch {
            try {
                val a = withContext(Dispatchers.IO) { api() }
                if (g != watchGen || watchWs != null) return@launch
                watchWs = a.watch(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                        viewModelScope.launch { if (g == watchGen) onWatch(o) }
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val code = response?.code
                        viewModelScope.launch { if (g == watchGen) watchLost(g, code == 404) }
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        viewModelScope.launch { if (g == watchGen) watchLost(g, false) }
                    }
                })
            } catch (e: Exception) {
                if (g == watchGen) watchLost(g, false)
            }
        }
    }

    private fun watchLost(g: Int, unsupported: Boolean) {
        watchWs = null
        if (unsupported) return   // 旧版服务端没有总览通道：不发通知，别的照常
        // 在前台、或者有会话在干活（前台服务开着，网络可用）就重连
        if (!foreground && !workOn) return
        val wait = watchBackoff
        watchBackoff = (watchBackoff * 2).coerceAtMost(30_000L)
        viewModelScope.launch { delay(wait); if (g == watchGen) startWatch() }
    }

    fun stopWatch() {
        watchGen++
        watchWs?.close(1000, null); watchWs = null
        watchReady = false
        live.clear(); seenDone.clear(); asks.clear(); askNotified.clear()
        syncWork()
    }

    private fun onWatch(o: JSONObject) {
        watchBackoff = 1_000L
        when (o.optString("type")) {
            "snapshot" -> {
                val a = o.optJSONArray("items") ?: JSONArray()
                val old = HashMap(live)
                live.clear()
                for (i in 0 until a.length()) {
                    val j = a.getJSONObject(i)
                    val l = Live.from(j)
                    live[l.sid] = l
                    val ask = j.optJSONArray("asks")?.optJSONObject(0)
                    if (!watchReady) {   // 第一次连上：以前的不发通知，只记下来
                        seenDone[l.sid] = l.done
                        if (ask != null) asks[l.sid] = ask.optString("tool") to ask.optString("detail")
                        continue
                    }
                    // 重连：断线期间做完的、开始等确认的，补发
                    if (l.done > (seenDone[l.sid] ?: l.done)) gotDone(l)
                    seenDone[l.sid] = maxOf(seenDone[l.sid] ?: 0, l.done)
                    if (l.pending > 0 && (old[l.sid]?.pending ?: 0) == 0) {
                        gotAsk(l, ask?.optString("tool") ?: "", ask?.optString("detail") ?: "")
                    }
                }
                watchReady = true
            }
            "state" -> {
                val l = Live.from(o); live[l.sid] = l
                seenDone.putIfAbsent(l.sid, l.done)
                if (l.pending == 0) askGone(l.sid)
            }
            "ask" -> {
                val l = Live.from(o); live[l.sid] = l
                seenDone.putIfAbsent(l.sid, l.done)
                gotAsk(l, o.optString("tool"), o.optString("detail"))
            }
            "done" -> {
                val l = Live.from(o); live[l.sid] = l
                if (l.done > (seenDone[l.sid] ?: (l.done - 1))) gotDone(l)
                seenDone[l.sid] = l.done
                askGone(l.sid)
            }
        }
        syncWork()
    }

    /** 正开着这个会话看，就不用通知了。 */
    private fun viewing(sid: String) = foreground && screen == Screen.Chat && sessionId == sid

    private fun agentOf(l: Live): String = l.agentName.ifBlank { agentOf(l.project) }

    private fun titleOf(l: Live): String =
        sessions.firstOrNull { it.id == l.sid }?.title?.takeIf { it.isNotBlank() } ?: l.hint.ifBlank { agentOf(l) }

    private fun gotDone(l: Live) {
        if (notifyOn && !viewing(l.sid)) Notify.reply(app, titleOf(l), l.preview, l.sid, l.project)
    }

    private fun askGone(sid: String) { asks.remove(sid); askNotified.remove(sid); Notify.clearAsk(app, sid) }

    private fun gotAsk(l: Live, tool: String, detail: String) {
        asks[l.sid] = tool to detail
        if (notifyOn && !viewing(l.sid)) askNotified.add(l.sid)
        if (notifyOn && !viewing(l.sid))
            Notify.ask(app, "需要确认 · " + titleOf(l), "${agentOf(l)} 想用 $tool" + (if (detail.isNotBlank()) "：$detail" else ""), l.sid, l.project)
    }

    /** 有会话在干活或等确认：保持前台服务，常驻通知写着几个；都没有了就停掉。 */
    private fun syncWork() {
        val working = live.values.filter { it.busy || it.pending > 0 }
        val text = when (working.size) {
            0 -> ""
            1 -> titleOf(working[0])
            else -> "${working.size} 个会话在工作"
        }
        if (working.isEmpty()) {
            if (workOn) { workOn = false; Notify.working(app, false) }
        } else {
            workOn = true
            Notify.working(app, true, text, working.map { agentOf(it) }.distinct().joinToString("、"))
        }
    }

    /** 从通知点进来：回到那个会话。 */
    fun openFromNotification(sid: String, proj: String?) {
        Notify.clearFor(app, sid)
        if (screen == Screen.Chat && sessionId == sid) return
        if (proj != null && proj != project) { project = proj; prefs.project = proj; sessions.clear(); refreshSessions() }
        openSession(sid)
    }

    fun send(text: String): Boolean {
        val w = ws
        if (w == null || !connected) {
            toast = "还没连上，稍等一下"
            return false
        }
        // ! 开头：直接在电脑上执行，不经过 Claude
        if (text.startsWith("!") && text.length > 1) {
            if (!chatTerminal) { toast = "这台电脑没有开放终端，! 命令用不了"; return false }
            return w.send(JSONObject().put("type", "shell").put("text", text.drop(1).trim()).toString())
        }
        return w.send(JSONObject().put("type", "prompt").put("text", text).toString())
    }

    fun answer(id: String, allow: Boolean) {
        ws?.send(JSONObject().put("type", "permission").put("id", id).put("allow", allow).toString())
        permissions.removeAll { it.id == id }
    }

    fun interrupt() {
        ws?.send(JSONObject().put("type", "interrupt").toString())
    }

    // ---------- 文件 ----------

    fun upload(uri: Uri, onDone: (String) -> Unit) {
        toast = "上传中…"
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val cr = app.contentResolver
                    var name = "file"
                    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) name = it.getString(0) ?: name
                    }
                    val bytes = cr.openInputStream(uri)!!.use { it.readBytes() }
                    api().upload(name, bytes, chatProject)
                }
                toast = "已上传到 $serverName"
                onDone(path)
            } catch (e: Exception) {
                toast = "上传失败：" + errText(e)
            }
        }
    }

    /** 会话页菜单里的「刷新」：重新连接并载入这个会话（Claude 在电脑上照常运行，不受影响）。 */
    fun reloadChat() {
        val id = sessionId ?: run { toast = "新会话还没有内容"; return }
        val proj = chatProject
        if (proj != null && proj != project) project = proj
        openSession(id)
    }

    /** 同一个文件正在下载时不能再点，免得下两份。 */
    fun canDownload(path: String) = path.isNotBlank() && lastDownload?.let { it.running && it.path == path.trim() } != true

    fun download(path: String) {
        // 会话页下载相对路径时以这个会话的项目为准，会话列表里以当前选中的项目为准
        val proj = if (screen == Screen.Chat) chatProject else project.ifEmpty { null }
        val job = DownloadState(path)
        lastDownload = job
        toast = "下载中…"
        // 弹窗里只显示最近一次下载；期间又开始了别的下载，这一次就只用提示告知结果
        fun finish(r: DownloadState) { if (lastDownload === job) lastDownload = r }
        viewModelScope.launch {
            try {
                val f = withContext(Dispatchers.IO) {
                    var saved: SavedFile? = null
                    api().download(path, proj) { name, input -> saved = saveStore.save(name) { input.copyTo(it) } }
                    saved!!
                }
                finish(job.copy(running = false, saved = f))
                toast = "已保存到 " + afterSave(f)
            } catch (e: Exception) {
                finish(job.copy(running = false, error = errText(e)))
                toast = "下载失败：" + errText(e)
            }
        }
    }

    // ---------- 保存到哪个文件夹（下载和导出共用，见 SaveDir.kt） ----------

    private val saveStore = SaveStore(app, prefs)
    var saveDir by mutableStateOf(saveStore.current())
        private set
    /** 自选文件夹失效、已退回默认时的说明，显示在下载弹窗里，直到重新选文件夹。 */
    var saveDirNotice by mutableStateOf("")
        private set
    var lastDownload by mutableStateOf<DownloadState?>(null)
        private set

    private fun noteFellBack(old: String) {
        saveDir = saveStore.current()
        saveDirNotice = "「$old」用不了了（可能被删除、移走，或授权失效），已改回 ${SaveStore.DEFAULT_LABEL}"
    }

    /** 存完之后更新状态，返回「文件夹/文件名」。 */
    private fun afterSave(f: SavedFile): String {
        if (!f.fellBack) return f.folder + "/" + f.name
        noteFellBack(saveDir.label)
        return "${f.folder}/${f.name}（原来选的文件夹用不了了）"
    }

    /** 打开下载弹窗时检查一次自选文件夹还在不在。 */
    fun checkSaveDir() {
        val old = saveDir.label
        viewModelScope.launch {
            if (withContext(Dispatchers.IO) { saveStore.dropIfBroken() }) noteFellBack(old)
        }
    }

    fun chooseSaveDir(tree: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { saveStore.choose(tree) }
                saveDir = saveStore.current(); saveDirNotice = ""
                toast = "以后保存到 ${saveDir.label}"
            } catch (e: Exception) {
                toast = "没有改成：" + errText(e)
            }
        }
    }

    fun resetSaveDir() {
        saveStore.reset()
        saveDir = saveStore.current(); saveDirNotice = ""
    }

    fun saveDirFolderUri(): Uri = saveStore.folderUri(saveDir)

    fun copySavePath(path: String) {
        val cm = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("path", path))
        toast = "已复制路径"
    }

    override fun onCleared() {
        leaveChat()
        stopWatch()
        dropTerminal()
        Tunnel.disconnect()
    }
}
