package app.suishen.shachong

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* 五套“整体设计语言”主题下的会话列表页和对话页。部件在 Themes.kt。 */

@Composable
fun rememberSkin(style: UiStyle): Skin {
    val dark = LocalDark.current
    return remember(style, dark) { Skin(style, palFor(style, dark), dark) }
}

@Composable
fun SkinnedSessions(vm: AppModel) {
    val sk = rememberSkin(vm.style)
    var showDownload by rememberSaveable { mutableStateOf(false) }
    if (showDownload) SkinDownloadDialog(vm, sk) { showDownload = false }
    LaunchedEffect(Unit) { vm.refreshSessions() }   // 每次回到列表都刷新，和原来的列表页一致
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    val today = remember { SimpleDateFormat("yyyy 年 M 月 d 日", Locale.CHINA).format(Date()) }
    fun meta(s: SessionInfo) = fmt.format(Date(s.modified)) + vm.liveSuffix(s)

    SkinBackground(sk) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            SkinTopBar(sk, "随身沙虫",
                subtitle = when (sk.style) {
                    UiStyle.Paper -> "第 ${vm.sessions.size} 期　·　$today　·　${vm.serverName} 版"
                    UiStyle.Rpg -> "${vm.serverName} ● " + if (vm.status.isBlank()) "在线" else "离线"
                    UiStyle.Dune -> vm.serverName + " · " + if (vm.status.isBlank()) "已连接" else "未连接"
                    else -> if (sk.style.isNew) vm.serverName + " · " + (if (vm.status.isBlank()) "已连接" else "未连接") else ""
                },
                onBack = null,
                actions = emptyList(),
                masthead = true, menu = vm.topMenu { showDownload = true })
            if (vm.projects.size > 1) SkinTabs(sk, vm.projects, vm.project) { vm.selectProject(it) }
            SkinSearchBar(vm, sk, Modifier.padding(top = 4.dp))
            vm.update?.let { u ->
                val pr = vm.updateProgress
                SkinNotice(sk, if (pr == null) "有新版本 ${u.versionName}，点此更新" else "正在下载新版本… ${(pr * 100).toInt()}%",
                    progress = pr, onClick = { vm.installUpdate() })
            }
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp), color = sk.p.acc, trackColor = sk.p.edge)
            if (vm.status.isNotBlank()) SkinNotice(sk, vm.status, error = true)
            if (!vm.loading && vm.status.isBlank() && vm.visibleSessions.isEmpty()) {
                Text(when {
                    vm.search.isNotBlank() -> "没有找到包含「${vm.search.trim()}」的会话。"
                    vm.showArchived -> "没有已归档的会话。"
                    else -> (vm.project.ifEmpty { "这个项目" }) + " 下还没有会话，点「新会话」开始。"
                },
                    style = sk.text(13.sp, sk.p.dim), modifier = Modifier.padding(18.dp))
            }
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    val list = vm.visibleSessions
                    if (sk.style == UiStyle.Paper) {
                        list.firstOrNull()?.let { s -> item(key = s.id) { PaperLead(sk, s.title, meta(s), { vm.actionTarget = s }) { vm.openSession(s.id) } } }
                        val rest = list.drop(1).chunked(2)
                        items(rest, key = { it.first().id }) { pair ->
                            val l = pair[0]; val r = pair.getOrNull(1)
                            PaperPair(sk, l.title to meta(l), r?.let { it.title to meta(it) },
                                onLeft = { vm.openSession(l.id) }, onRight = { r?.let { vm.openSession(it.id) } },
                                onLeftLong = { vm.actionTarget = l }, onRightLong = { r?.let { vm.actionTarget = it } })
                        }
                    } else {
                        itemsIndexed(list, key = { _, s -> s.id }) { i, s ->
                            SkinSessionItem(sk, i, s.title, meta(s), vm.isWorking(s), { vm.actionTarget = s }) { vm.openSession(s.id) }
                        }
                    }
                }
                if (!vm.showArchived) SkinFab(sk, Modifier.align(if (sk.style == UiStyle.Paper) Alignment.BottomCenter else Alignment.BottomEnd)
                    .navigationBarsPadding().padding(end = if (sk.style == UiStyle.Paper) 0.dp else 18.dp, bottom = 18.dp)) {
                    vm.openSession(null)
                }
            }
        }
    }
    SessionDialogs(vm)
}

@Composable
fun SkinnedChat(vm: AppModel) {
    val sk = rememberSkin(vm.style)
    var input by vm::input
    var showDownload by rememberSaveable { mutableStateOf(false) }
    var showModes by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val k = vm.draftKey
        if (uri != null) vm.upload(uri) { path -> vm.appendDraft(k, "（我上传了文件：$path）") }
    }
    BackHandler { vm.leaveChat(); vm.screen = Screen.Sessions }
    LaunchedEffect(vm.items.size) {
        if (vm.items.isNotEmpty()) listState.animateScrollToItem(vm.items.size - 1)
    }
    val title = vm.sessions.firstOrNull { it.id == vm.sessionId }?.title
        ?: if (vm.sessionId == null) "新会话" else "会话 " + vm.sessionId!!.take(8)
    val state = when {
        !vm.connected -> "连接中…"
        vm.busy -> vm.chatAgent + " 正在工作"
        else -> "已连接"
    }

    CompositionLocalProvider(LocalAgent provides vm.chatAgent) { SkinBackground(sk) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            SkinTopBar(sk, title, (vm.chatProject?.let { "$it · " } ?: "") + state,
                onBack = { vm.leaveChat(); vm.screen = Screen.Sessions },
                actions = emptyList(), menu = vm.topMenu { showDownload = true })
            if (vm.mode.isNotBlank()) Text(modeLine(vm), style = sk.text(12.sp, if (vm.mode == "bypassPermissions") sk.p.acc else sk.p.dim),
                modifier = Modifier.clickable { showModes = true }.padding(horizontal = 18.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
                contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(vm.items) { ev -> SkinEventRow(sk, ev) }
                if (vm.busy) item {
                    Text(if (sk.style == UiStyle.Rpg) vm.chatAgent.uppercase() + " 正在思考……" else "…", style = sk.text(13.sp, sk.p.dim),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp), textAlign = TextAlign.Start)
                }
            }
            vm.permissions.firstOrNull()?.let { req ->
                SkinPermission(sk, req, onAllow = { vm.answer(req.id, true) }, onDeny = { vm.answer(req.id, false) })
            }
            VoiceStrip(vm, sk)
            ShellHint(vm, input, sk.p.dim)
            SkinInput(sk, input, { input = it }, busy = vm.busy, canSend = input.isNotBlank() && vm.connected,
                onAttach = { picker.launch("*/*") },
                onSend = { if (input.isNotBlank() && vm.send(input.trim())) input = "" },
                onInterrupt = { vm.interrupt() }, mic = { MicButton(vm, micColor(sk)) })
        }
    } }

    if (showModes) ModePickerDialog(vm) { showModes = false }
    if (showDownload) SkinDownloadDialog(vm, sk) { showDownload = false }

}
