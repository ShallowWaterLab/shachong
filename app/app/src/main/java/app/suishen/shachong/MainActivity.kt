package app.suishen.shachong

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


class MainActivity : ComponentActivity() {
    private val vm: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val sys = isSystemInDarkTheme()
            val dark = when (vm.darkMode) { "dark" -> true; "light" -> false; else -> sys }
            vm.effectiveDark = dark   // 在画下面的页面之前更新，菜单里「切到浅色/深色」才不会慢一拍
            LaunchedEffect(dark) {   // 状态栏、导航栏的图标颜色跟着 App 的深浅色，而不是系统的
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t))
            }
            CompositionLocalProvider(LocalDark provides dark) {
                MaterialTheme(colorScheme = schemeFor(vm.style, dark)) {
                    Surface(color = MaterialTheme.colorScheme.background) { Root(vm) }
                }
            }
        }
        if (savedInstanceState == null) handleLink(intent)
        askNotifOnce()
    }

    private var fromSettings = false
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // 用户以前拒绝过，系统不再弹窗，直接带去系统设置里开
        if (!granted && fromSettings) Notify.openAppNotifSettings(this)
        fromSettings = false
    }

    /** 安卓 13 起发通知要用户同意。只在第一次启动时问一次，以后到设置页里开。 */
    private fun askNotifOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33 || vm.prefs.askedNotif || !vm.notifyOn) return
        vm.prefs.askedNotif = true
        if (!Notify.allowed(this)) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private var micGranted: (() -> Unit)? = null
    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val f = micGranted; micGranted = null
        if (ok) f?.invoke()
        else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
            // 拒绝过两次，系统不再弹窗，只能到系统设置里开
            vm.toast = "没有录音权限。请在打开的页面里点「权限」→「麦克风」→ 允许"
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else vm.toast = "没有录音权限，用不了语音输入。再点一次麦克风可以重新选择"
    }
    /** 第一次点麦克风时才申请录音权限，允许了接着做 f。 */
    fun withMic(f: () -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) { f(); return }
        micGranted = f
        micPerm.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    /** 设置页里打开通知开关时调用。 */
    fun requestNotif() {
        if (Notify.allowed(this)) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            fromSettings = true
            notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else Notify.openAppNotifSettings(this)
    }

    // 选文件夹、打开文件。注册在 Activity 上而不是弹窗里：系统界面开着时 App 被重建，结果也不会丢
    private val dirPicker = registerForActivityResult(object : ActivityResultContracts.OpenDocumentTree() {
        override fun createIntent(context: Context, input: Uri?) =
            super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    }) { uri -> if (uri != null) vm.chooseSaveDir(uri) }

    private val fileBrowser = registerForActivityResult(object : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>) =
            super.createIntent(context, input).putExtra(DocumentsContract.EXTRA_INITIAL_URI, vm.saveDirFolderUri())
    }) { uri -> if (uri != null) openFile(uri, contentResolver.getType(uri) ?: SaveStore.UNKNOWN_MIME) }

    fun pickSaveDir() {
        try { dirPicker.launch(vm.saveDirFolderUri()) }
        catch (e: ActivityNotFoundException) { vm.toast = "这台手机没有系统文件夹选择器，只能用默认文件夹" }
    }

    /** 用文件管理器打开保存文件夹；没有能打开的就用系统的文件选择界面停在那里，选中文件直接打开。 */
    fun openSaveDir() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(vm.saveDirFolderUri(), DocumentsContract.Document.MIME_TYPE_DIR))
        } catch (e: Exception) {   // 没有 App 接，或者接的那个不让别的 App 调用
            try { fileBrowser.launch(arrayOf("*/*")) }
            catch (e: ActivityNotFoundException) { vm.toast = "没有能打开文件夹的 App，可以复制路径自己找" }
        }
    }

    fun openFile(uri: Uri, mime: String) {
        // 没有 App 认这个类型（比如 .md、.log），就让用户从所有能打开文件的 App 里挑
        for (type in listOf(mime, "*/*")) {
            if (type == SaveStore.UNKNOWN_MIME) continue
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                return
            } catch (e: ActivityNotFoundException) {
                // 试下一种
            } catch (e: SecurityException) {
                vm.toast = "打不开：没有权限读这个文件"; return
            }
        }
        vm.toast = "手机上没有能打开这种文件的 App"
    }

    // 按 Home 的那一刻（onPause）就算离开，别等退出动画放完；不然这一两秒里做完的回复会漏掉通知
    override fun onPause() { vm.foreground = false; super.onPause() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
    }

    private fun handleLink(intent: Intent?) {
        intent?.getStringExtra(Notify.EXTRA_SID)?.let { sid ->   // 从通知点进来
            intent.removeExtra(Notify.EXTRA_SID)
            vm.openFromNotification(sid, intent.getStringExtra(Notify.EXTRA_PROJECT))
            return
        }
        val data = intent?.data ?: return
        if (data.scheme == SetupInfo.SCHEME) vm.offerSetup(data.toString())
    }

    override fun onResume() {
        super.onResume()
        vm.foreground = true
        vm.onResume()
    }
}

@Composable
private fun Root(vm: AppModel) {
    val ctx = LocalContext.current
    LaunchedEffect(vm.toast) {
        vm.toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.toast = null }
    }
    vm.pendingSetup?.let { SetupConfirmDialog(vm, it) }
    when (vm.screen) {
        Screen.Settings -> SettingsScreen(vm)
        Screen.ConnEdit -> ConnEditScreen(vm)
        Screen.StylePick -> StylePickScreen(vm)
        Screen.PubKey -> PubKeyScreen(vm)
        Screen.Guide -> GuideScreen(vm)
        Screen.Changelog -> ChangelogScreen(vm)
        Screen.Board -> BoardScreen(vm)
        Screen.Voice -> VoiceSettingsScreen(vm)
        Screen.ServerInfo -> ServerInfoScreen(vm)
        Screen.Terminal -> TerminalScreen(vm)
        Screen.Sessions -> if (vm.style.skinned) SkinnedSessions(vm) else SessionsScreen(vm)
        Screen.Chat -> if (vm.style.skinned) SkinnedChat(vm) else ChatScreen(vm)
    }
}

// ---------------- 会话列表 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionsScreen(vm: AppModel) {
    var showDownload by rememberSaveable { mutableStateOf(false) }
    if (showDownload) MaterialDownloadDialog(vm) { showDownload = false }
    LaunchedEffect(Unit) { vm.refreshSessions() }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("随身沙虫") }, actions = { MaterialMoreButton(vm.topMenu { showDownload = true }) })
        },
        floatingActionButton = {
            if (!vm.showArchived) ExtendedFloatingActionButton(onClick = { vm.openSession(null) },
                icon = { Icon(Icons.Default.Add, null) }, text = { Text("新会话") })
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.projects.size > 1) {
                val idx = vm.projects.indexOf(vm.project).coerceAtLeast(0)
                TabRow(selectedTabIndex = idx) {
                    vm.projects.forEachIndexed { i, name ->
                        Tab(selected = i == idx, onClick = { vm.selectProject(name) },
                            text = { Text(name) })
                    }
                }
            }
            vm.update?.let { u ->
                Surface(color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().clickable { vm.installUpdate() }) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        val p = vm.updateProgress
                        Text(if (p == null) "有新版本 ${u.versionName}，点此更新"
                             else "正在下载新版本… ${(p * 100).toInt()}%",
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
            }
            SessionSearchBar(vm, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.onSurfaceVariant,
                MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (vm.status.isNotBlank()) {
                Text(vm.status, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            if (!vm.loading && vm.status.isBlank() && vm.visibleSessions.isEmpty()) {
                Text(when {
                    vm.search.isNotBlank() -> "没有找到包含「${vm.search.trim()}」的会话。"
                    vm.showArchived -> "没有已归档的会话。"
                    else -> (if (vm.project.isNotEmpty()) vm.project else "这个项目") + " 下还没有会话，点右下角「新会话」开始。"
                },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                items(vm.visibleSessions, key = { it.id }) { s ->
                    ListItem(
                        headlineContent = { Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(
                                fmt.format(Date(s.modified)) + vm.liveSuffix(s),
                                fontSize = 12.sp
                            )
                        },
                        modifier = Modifier.tapHold({ vm.openSession(s.id) }, { vm.actionTarget = s })
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    SessionDialogs(vm)
}

// ---------------- 对话 ----------------


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScreen(vm: AppModel) {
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
    if (showModes) ModePickerDialog(vm) { showModes = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text((vm.chatProject?.let { "[$it] " } ?: "") +
                            (if (vm.sessionId == null) "新会话" else "会话 " + vm.sessionId!!.take(8)), fontSize = 17.sp)
                        Text(
                            when {
                                !vm.connected -> "连接中…"
                                vm.busy -> vm.chatAgent + " 正在工作"
                                else -> "已连接"
                            } + if (vm.mode.isNotBlank()) " · " + modeLine(vm) else "",
                            fontSize = 12.sp, color = if (vm.mode == "bypassPermissions") MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable(enabled = vm.mode.isNotBlank()) { showModes = true }
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { vm.leaveChat(); vm.screen = Screen.Sessions }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = { MaterialMoreButton(vm.topMenu { showDownload = true }) }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) { Column {
                VoiceStrip(vm, null)
                ShellHint(vm, input, MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    IconButton(onClick = { picker.launch("*/*") }) { Text("📎", fontSize = 20.sp) }
                    OutlinedTextField(
                        input, { input = it }, modifier = Modifier.weight(1f),
                        placeholder = { Text("给 ${vm.chatAgent} 发消息") }, maxLines = 6
                    )
                    Box(Modifier.height(56.dp), contentAlignment = Alignment.Center) { MicButton(vm, MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (vm.busy) {
                        TextButton(onClick = { vm.interrupt() }) { Text("中断") }
                    } else {
                        IconButton(
                            onClick = { if (input.isNotBlank() && vm.send(input.trim())) input = "" },
                            enabled = input.isNotBlank() && vm.connected
                        ) { Icon(Icons.AutoMirrored.Filled.Send, "发送") }
                    }
                }
            } }
        }
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(), state = listState,
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(vm.items) { ev -> StyledEventRow(ev, vm.style) }
            if (vm.busy) item { Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    vm.permissions.firstOrNull()?.let { req ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("${vm.chatAgent} 请求使用 ${req.tool}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (req.text.isNotBlank()) Text(req.text, fontSize = 13.sp)
                    Text(req.input, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            },
            confirmButton = { Button(onClick = { vm.answer(req.id, true) }) { Text("允许") } },
            dismissButton = { OutlinedButton(onClick = { vm.answer(req.id, false) }) { Text("拒绝") } }
        )
    }

    if (showDownload) MaterialDownloadDialog(vm) { showDownload = false }
}

/** 气泡、终端、Claude 三种风格的下载弹窗。会话列表和会话页共用。 */
@Composable
fun MaterialDownloadDialog(vm: AppModel, onDismiss: () -> Unit) {
    var path by rememberSaveable { mutableStateOf("") }
    val act = LocalContext.current as? MainActivity
    val c = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从 ${vm.serverName} 下载文件") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(path, { path = it }, label = { Text("文件路径（绝对路径，或相对当前项目）") })
                SaveDirSection(vm, act, c.onSurface, c.onSurfaceVariant, c.primary, c.error) { size, color, weight ->
                    TextStyle(fontSize = size, color = color, fontWeight = weight, lineHeight = size * 1.4f)
                }
            }
        },
        confirmButton = {
            Button(onClick = { vm.download(path.trim()) }, enabled = vm.canDownload(path)) { Text("下载") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
