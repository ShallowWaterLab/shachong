package app.suishen.shachong

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.IOException
import java.io.OutputStream

/*
 * 下载和导出的文件存到手机哪里。
 * 默认：下载/随身沙虫，走 MediaStore，不需要任何存储权限。
 * 自选：系统文件夹选择器给的 tree 地址，走 DocumentsContract，授权长期保留；文件夹没了或授权没了就退回默认。
 */

/** tree 为 null 表示默认文件夹；path 是完整本地路径，有的位置（非本地存储）没有。 */
data class SaveDir(val label: String, val path: String?, val tree: Uri?) {
    val isDefault get() = tree == null
}

/** 存好的一个文件。folder 是所在文件夹的名称；name 是实际的文件名（重名时系统会加序号）；fellBack 表示自选文件夹失效，存到了默认文件夹。 */
class SavedFile(val uri: Uri, val name: String, val mime: String, val folder: String, val fellBack: Boolean)

/** 最近一次下载的状态，下载弹窗里显示。 */
data class DownloadState(val path: String, val running: Boolean = true, val saved: SavedFile? = null, val error: String? = null)

class SaveStore(private val app: Application, private val prefs: Prefs) {
    private val cr get() = app.contentResolver

    fun current(): SaveDir {
        val s = prefs.saveDirUri
        if (s.isEmpty()) return SaveDir(DEFAULT_LABEL, defaultFile().path, null)
        val tree = Uri.parse(s)
        return SaveDir(prefs.saveDirLabel.ifEmpty { "自选文件夹" }, pathOf(tree), tree)
    }

    /** 记住选中的文件夹。不能写就抛异常，原来的设置不变。 */
    fun choose(tree: Uri) {
        val old = prefs.saveDirUri
        cr.takePersistableUriPermission(tree, RW)
        if (!usable(tree)) {
            if (tree.toString() != old) release(tree)
            throw IOException("这个文件夹不能写入，请换一个")
        }
        prefs.saveDirLabel = labelOf(tree)
        prefs.saveDirUri = tree.toString()
        if (old.isNotEmpty() && old != tree.toString()) release(Uri.parse(old))
    }

    fun reset() {
        val old = prefs.saveDirUri
        prefs.saveDirUri = ""; prefs.saveDirLabel = ""
        if (old.isNotEmpty()) release(Uri.parse(old))
    }

    /** 自选文件夹失效就退回默认，返回 true。 */
    fun dropIfBroken(): Boolean {
        val s = prefs.saveDirUri
        if (s.isEmpty() || usable(Uri.parse(s))) return false
        resetIfStill(s)
        return true
    }

    /** 存一个文件。中途失败会删掉写了一半的文件。 */
    fun save(name: String, write: (OutputStream) -> Unit): SavedFile {
        val mime = mimeOf(name)
        val chosen = prefs.saveDirUri
        val chosenLabel = prefs.saveDirLabel
        var uri: Uri? = null
        if (chosen.isNotEmpty()) {
            val tree = Uri.parse(chosen)
            if (usable(tree)) uri = runCatching { DocumentsContract.createDocument(cr, docOf(tree), mime, name) }.getOrNull()
            if (uri == null) resetIfStill(chosen)
        }
        val fellBack = chosen.isNotEmpty() && uri == null
        val out = uri ?: cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
        }) ?: throw IOException("手机上建不了文件 $name")
        try {
            (cr.openOutputStream(out) ?: throw IOException("手机上写不了文件 $name")).use(write)
        } catch (e: Exception) {
            runCatching { if (uri != null) DocumentsContract.deleteDocument(cr, out) else cr.delete(out, null, null) }
            throw e
        }
        return SavedFile(out, displayName(out) ?: name, mime, if (uri != null) chosenLabel else DEFAULT_LABEL, fellBack)
    }

    /** 用文件管理器打开、或让系统选择界面停在这里时用的文件夹地址。 */
    fun folderUri(d: SaveDir): Uri {
        d.tree?.let { return DocumentsContract.buildDocumentUri(it.authority, DocumentsContract.getTreeDocumentId(it)) }
        // 还没存过东西时默认文件夹不存在，先建好；建不了就打开上一级「下载」
        val f = defaultFile()
        val ok = f.isDirectory || runCatching { f.mkdirs() }.getOrDefault(false)
        val rel = Environment.DIRECTORY_DOWNLOADS + if (ok) "/$FOLDER" else ""
        return DocumentsContract.buildDocumentUri(EXTERNAL, "primary:$rel")
    }

    private fun resetIfStill(uri: String) { if (prefs.saveDirUri == uri) reset() }

    private fun release(tree: Uri) { runCatching { cr.releasePersistableUriPermission(tree, RW) } }

    private fun docOf(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun usable(tree: Uri): Boolean = runCatching {
        cr.persistedUriPermissions.any { it.uri == tree && it.isWritePermission } &&
            cr.query(docOf(tree), arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS),
                null, null, null)?.use {
                it.moveToFirst() && it.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR &&
                    it.getInt(1) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true
    }.getOrDefault(false)

    private fun displayName(uri: Uri): String? = runCatching {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private fun labelOf(tree: Uri): String {
        val id = DocumentsContract.getTreeDocumentId(tree)
        if (tree.authority == EXTERNAL) {
            val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "").trim('/')
            return when (vol) {
                "primary" -> when {
                    rel.isEmpty() -> "内部存储"
                    rel == Environment.DIRECTORY_DOWNLOADS || rel.startsWith(Environment.DIRECTORY_DOWNLOADS + "/") ->
                        "下载" + rel.removePrefix(Environment.DIRECTORY_DOWNLOADS)
                    else -> rel
                }
                "home" -> listOf(Environment.DIRECTORY_DOCUMENTS, rel).filter { it.isNotEmpty() }.joinToString("/")
                else -> listOf("SD 卡", rel).filter { it.isNotEmpty() }.joinToString("/")
            }
        }
        return displayName(docOf(tree)) ?: "自选文件夹"
    }

    /** 系统给的是文档地址，按各存储卷的挂载位置换算成本地路径；换算不了返回 null。 */
    private fun pathOf(tree: Uri): String? = runCatching {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "").trim('/')
        when {
            tree.authority == DOWNLOADS && vol == "raw" -> id.substringAfter(':')
            tree.authority == DOWNLOADS && id == "downloads" -> downloads().path
            tree.authority != EXTERNAL -> null
            else -> {
                val root = when (vol) {
                    "primary" -> Environment.getExternalStorageDirectory()
                    "home" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                    else -> volumeRoot(vol)
                }
                if (rel.isEmpty()) root.path else File(root, rel).path
            }
        }
    }.getOrNull()

    private fun volumeRoot(uuid: String): File {
        if (Build.VERSION.SDK_INT >= 30) app.getSystemService(StorageManager::class.java).storageVolumes
            .firstOrNull { it.uuid.equals(uuid, ignoreCase = true) }?.directory?.let { return it }
        return File("/storage/$uuid")
    }

    @Suppress("DEPRECATION")   // 只用来显示路径和建文件夹，写文件走 MediaStore
    private fun downloads(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    private fun defaultFile() = File(downloads(), FOLDER)

    companion object {
        const val DEFAULT_LABEL = "下载/随身沙虫"
        private const val FOLDER = "随身沙虫"
        private const val EXTERNAL = "com.android.externalstorage.documents"
        private const val DOWNLOADS = "com.android.providers.downloads.documents"
        private const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val UNKNOWN_MIME = "application/octet-stream"

        /** 必须和扩展名对得上，否则系统会在文件名后面再加一个扩展名。 */
        fun mimeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: UNKNOWN_MIME
    }
}

/** 下载弹窗里「保存到」和下载结果这一段，两套弹窗共用；颜色和字体由调用方给。 */
@Composable
fun SaveDirSection(vm: AppModel, act: MainActivity?, ink: Color, dim: Color, accent: Color, error: Color,
                   style: (TextUnit, Color, FontWeight?) -> TextStyle) {
    LaunchedEffect(Unit) { vm.checkSaveDir() }
    val dir = vm.saveDir
    @Composable fun Link(text: String, onClick: () -> Unit) =
        Text(text, style = style(13.sp, accent, FontWeight.Bold), modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp))

    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text("保存到", style = style(12.sp, dim, null))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dir.label, style = style(15.sp, ink, FontWeight.Bold), modifier = Modifier.weight(1f))
            Link("更改") { act?.pickSaveDir() }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dir.path ?: "这个位置没有本地路径，点此打开",
                style = style(12.sp, dim, null).copy(textDecoration = TextDecoration.Underline),
                modifier = Modifier.weight(1f).clickable { act?.openSaveDir() }.padding(vertical = 8.dp))
            dir.path?.let { p -> Link("复制") { vm.copySavePath(p) } }
        }
        if (!dir.isDefault) Link("恢复默认（${SaveStore.DEFAULT_LABEL}）") { vm.resetSaveDir() }
        if (vm.saveDirNotice.isNotEmpty()) Text(vm.saveDirNotice, style = style(12.sp, error, null), modifier = Modifier.padding(top = 4.dp))
        vm.lastDownload?.let { d ->
            val f = d.saved
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    d.running -> "下载中… ${d.path.substringAfterLast('/')}"
                    f != null -> "✓ 已保存 ${f.name}\n到 ${f.folder}"
                    else -> "下载失败：${d.error}"
                }, style = style(13.sp, if (d.error != null) error else ink, null), modifier = Modifier.weight(1f))
                if (f != null) Link("打开文件") { act?.openFile(f.uri, f.mime) }
            }
        }
    }
}
