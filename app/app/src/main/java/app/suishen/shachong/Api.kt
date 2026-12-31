package app.suishen.shachong

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(val versionCode: Long, val versionName: String, val sha256: String, val size: Long)

data class SessionInfo(
    val id: String,
    val title: String,
    val firstPrompt: String,
    val modified: Long,
    val busy: Boolean,
    val archived: Boolean = false,
)

/** 服务端推来的一条事件。 */
data class Ev(
    val type: String,
    val text: String = "",
    val name: String = "",
    val input: String = "",
    val id: String = "",
    val isError: Boolean = false,
    val seq: Int = 0,
    val tool: String = "",
    val value: Boolean = false,
    val cost: Double? = null,
    val sessionId: String = "",
    /** session / mode 事件：当前权限档位、这台电脑允许的档位、是否开放终端。 */
    val mode: String = "",
    val modes: List<String> = emptyList(),
    val terminal: Boolean = false,
    /** session 事件：这个会话的智能体叫什么；旧版服务端没有。 */
    val agentName: String = "",
    /** shell_out：命令退出码，超时为 null。 */
    val code: Int? = null,
) {
    companion object {
        fun from(o: JSONObject) = Ev(
            type = o.optString("type"),
            text = o.optString("text").ifEmpty { o.optString("reason") },
            name = o.optString("name"),
            input = o.optString("input"),
            id = o.optString("id"),
            isError = o.optBoolean("is_error"),
            seq = o.optInt("seq"),
            tool = o.optString("tool"),
            value = o.optBoolean("value", o.optBoolean("busy")),
            cost = if (o.has("cost") && !o.isNull("cost")) o.optDouble("cost") else null,
            sessionId = o.optString("session_id"),
            mode = o.optString("mode"),
            modes = o.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            terminal = o.optBoolean("terminal"),
            agentName = o.optString("agent_name"),
            code = if (o.has("code") && !o.isNull("code")) o.optInt("code") else null,
        )
    }
}

/**
 * 权限档位：服务端的名字 → 界面上的说法。
 * Hermes 的命令先过它自己的审批（默认由 AI 自动审批），不一定会来问手机，所以说法和 Claude 不同，别写成“每次都问”。
 */
object Modes {
    val all = listOf("default", "acceptEdits", "auto", "bypassPermissions")
    private fun hermes(agent: String) = agent != "Claude"
    fun label(m: String, agent: String) = when (m) {
        "default" -> if (hermes(agent)) "按 $agent 审批" else "每次确认"
        "acceptEdits" -> "自动允许改文件"
        "auto" -> "自动模式"
        "bypassPermissions" -> "全部自动允许"
        else -> m
    }
    fun icon(m: String) = when (m) { "acceptEdits" -> "✎"; "auto" -> "🛡"; "bypassPermissions" -> "⚡"; else -> "🔒" }
    fun desc(m: String, agent: String) = if (hermes(agent)) when (m) {
        "default" -> "改文件先问你；命令由 $agent 自己审批，可能不问就执行"
        "acceptEdits" -> "改文件不再问；命令由 $agent 自己审批，可能不问就执行"
        "auto", "bypassPermissions" -> "$agent 问到手机上的，全部自动允许"
        else -> ""
    } else when (m) {
        "default" -> "$agent 每次用工具都先问你"
        "acceptEdits" -> "读写文件不再问，跑命令还是要确认"
        "auto" -> "多数操作不用问，有安全检查把关"
        "bypassPermissions" -> "什么都不问，$agent 直接做"
        else -> ""
    }
}

/** 一个入口（项目标签）和它背后的智能体名字。 */
data class Entry(val name: String, val agentName: String)

data class ProjectInfo(val name: String, val agentName: String, val path: String, val mode: String, val model: String?, val extraArgs: Map<String, String?>)

/** 服务器设置（只读），来自 /api/server。 */
data class ServerInfo(
    val host: String, val user: String,
    val settingsFile: String, val settingsExists: Boolean, val projectsFile: String,
    val allowBypass: Boolean, val terminal: Boolean,
    val defaultMode: String, val model: String?, val extraArgs: Map<String, String?>,
    val shell: String, val terminalKeepMinutes: Int, val idleMinutes: Int,
    val modes: List<String>, val projects: List<ProjectInfo>,
    val sdkVersion: String, val claudeVersion: String,
) {
    companion object {
        private fun args(o: JSONObject?): Map<String, String?> =
            o?.keys()?.asSequence()?.associateWith { k -> if (o.isNull(k)) null else o.optString(k) } ?: emptyMap()
        private fun str(o: JSONObject, k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
        fun from(o: JSONObject) = ServerInfo(
            host = o.optString("host"), user = o.optString("user"),
            settingsFile = o.optString("settings_file"), settingsExists = o.optBoolean("settings_exists"),
            projectsFile = o.optString("projects_file"),
            allowBypass = o.optBoolean("allow_bypass"), terminal = o.optBoolean("terminal"),
            defaultMode = o.optString("permission_mode", "default"), model = str(o, "model"),
            extraArgs = args(o.optJSONObject("extra_args")),
            shell = o.optString("shell"), terminalKeepMinutes = o.optInt("terminal_keep_minutes"),
            idleMinutes = o.optInt("idle_minutes"),
            modes = o.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf("default"),
            projects = o.optJSONArray("projects")?.let { a -> (0 until a.length()).map {
                val p = a.getJSONObject(it)
                ProjectInfo(p.optString("name"), agentNameOf(p), p.optString("path"), p.optString("permission_mode", "default"),
                    str(p, "model"), args(p.optJSONObject("extra_args")))
            } } ?: emptyList(),
            sdkVersion = o.optString("sdk_version"), claudeVersion = o.optString("claude_version"),
        )
    }
}

/** 旧版服务端没有 agent_name：有 agent 就按它判断，都没有就是 Claude。 */
private fun agentNameOf(o: JSONObject): String =
    o.optString("agent_name").ifBlank { if (o.optString("agent") == "hermes") "Hermes" else "Claude" }

class Api(port: Int, private val token: String) {
    private val base = "http://127.0.0.1:$port"
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private fun req(path: String) = Request.Builder().url(base + path)
        .header("Authorization", "Bearer $token")

    private fun getText(path: String): String {
        http.newCall(req(path).build()).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (r.code == 401) throw IOException("令牌不对（401）")
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: $body")
            return body
        }
    }

    fun ping(): Boolean = runCatching { getText("/api/ping").contains("phone-claude") }.getOrDefault(false)

    private fun q(project: String?) =
        if (project.isNullOrEmpty()) "" else "?project=" + java.net.URLEncoder.encode(project, "UTF-8")

    /** 服务端白名单里的项目；旧版服务端没有这个接口时返回空表。 */
    fun projects(): List<Entry> {
        val a = runCatching { JSONArray(getText("/api/projects")) }.getOrElse {
            if (it.message?.contains("404") == true) return emptyList() else throw it
        }
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> Entry(o.getString("name"), agentNameOf(o)) } }
    }

    fun sessions(project: String?, archived: Boolean = false): List<SessionInfo> {
        val qs = q(project).let { if (!archived) it else if (it.isEmpty()) "?archived=1" else "$it&archived=1" }
        val a = JSONArray(getText("/api/sessions$qs"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            SessionInfo(o.getString("id"), o.optString("title"), o.optString("first_prompt"),
                o.optLong("modified"), o.optBoolean("busy"), o.optString("tag") == "archived")
        }
    }

    // ---------- 会话管理 ----------

    private fun send(method: String, path: String, body: JSONObject?): String {
        val rb = (body ?: JSONObject()).toString().toRequestBody("application/json".toMediaType())
        val r = req(path).method(method, if (method == "DELETE" && body == null) null else rb).build()
        http.newCall(r).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 401) throw IOException("令牌不对（401）")
            if (resp.code == 404 && text.contains("Not Found")) throw IOException("电脑上的服务端版本太旧，不支持这个操作")
            if (!resp.isSuccessful) throw IOException(text.ifBlank { "HTTP ${resp.code}" })
            return text
        }
    }

    fun renameSession(id: String, project: String?, title: String) {
        send("POST", "/api/sessions/$id/rename" + q(project), JSONObject().put("title", title))
    }

    fun archiveSession(id: String, project: String?, archived: Boolean) {
        send("POST", "/api/sessions/$id/archive" + q(project), JSONObject().put("archived", archived))
    }

    fun deleteSession(id: String, project: String?) {
        send("DELETE", "/api/sessions/$id" + q(project), null)
    }

    /** 返回新会话的 ID。 */
    fun forkSession(id: String, project: String?): String =
        JSONObject(send("POST", "/api/sessions/$id/fork" + q(project), JSONObject())).getString("id")

    fun exportSession(id: String, project: String?, title: String): String {
        val url = okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1")
            .port(base.substringAfterLast(':').toInt()).addPathSegments("api/sessions/$id/export")
            .addQueryParameter("title", title)
            .apply { if (!project.isNullOrEmpty()) addQueryParameter("project", project) }.build()
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use {
            val text = it.body?.string() ?: ""
            if (!it.isSuccessful) throw IOException(text.ifBlank { "HTTP ${it.code}" })
            return text
        }
    }

    fun history(id: String, project: String?): List<Ev> {
        val a = JSONArray(getText("/api/sessions/$id/history" + q(project)))
        return (0 until a.length()).map { Ev.from(a.getJSONObject(it)) }
    }

    fun upload(name: String, bytes: ByteArray, project: String?): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", name, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        http.newCall(req("/api/upload" + q(project)).post(body).build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw IOException("上传失败 HTTP ${r.code}: $s")
            return JSONArray(s).getJSONObject(0).getString("path")
        }
    }

    /** 下载服务器上的文件，sink 负责保存；返回文件名。 */
    fun download(path: String, project: String?, sink: (String, InputStream) -> Unit): String {
        val url = okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1")
            .port(base.substringAfterLast(':').toInt())
            .addPathSegments("api/download").addQueryParameter("path", path)
            .apply { if (!project.isNullOrEmpty()) addQueryParameter("project", project) }.build()
        val r = http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute()
        r.use {
            if (!it.isSuccessful) throw IOException(it.body?.string() ?: "HTTP ${it.code}")
            val name = path.substringAfterLast('/').ifBlank { "file" }
            sink(name, it.body!!.byteStream())
            return name
        }
    }

    /** 服务器上发布的最新版本；服务端还没有可升级的包（或是旧版服务端）时返回 null。 */
    fun appVersion(): UpdateInfo? {
        val s = runCatching { getText("/api/app/version") }.getOrElse {
            if (it.message?.contains("404") == true) return null else throw it
        }
        val o = JSONObject(s)
        return UpdateInfo(o.getLong("versionCode"), o.optString("versionName"),
            o.getString("sha256"), o.optLong("size"))
    }

    /** 把新安装包下载到 dest，边下边算 SHA-256，校验不过就删掉并报错。 */
    fun downloadApk(dest: java.io.File, expectSha: String, onProgress: (Long) -> Unit) {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        http.newCall(req("/api/app/apk").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("下载新版失败 HTTP ${r.code}")
            dest.parentFile?.mkdirs()
            r.body!!.byteStream().use { inp ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); md.update(buf, 0, n)
                        total += n; onProgress(total)
                    }
                }
            }
        }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (!got.equals(expectSha, ignoreCase = true)) {
            dest.delete(); throw IOException("新版安装包校验不通过，已丢弃")
        }
    }

    fun chat(listener: WebSocketListener): WebSocket =
        http.newWebSocket(req("/api/chat").build(), listener)

    /** 总览通道：所有会话在不在干活、做完没有、是否等确认。连上先收到快照。 */
    fun watch(listener: WebSocketListener): WebSocket =
        http.newWebSocket(req("/api/watch").build(), listener)

    /** 服务器设置；旧版服务端没有这个接口时返回 null。 */
    fun server(): ServerInfo? {
        val s = runCatching { getText("/api/server") }.getOrElse {
            if (it.message?.contains("404") == true) return null else throw it
        }
        return ServerInfo.from(JSONObject(s))
    }

    /** 交互式终端。id 为空就新开一个；since 是已经收到的字节数，用来续传。 */
    fun term(id: String?, since: Long, project: String?, cols: Int, rows: Int, listener: WebSocketListener): WebSocket {
        val url = okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1")
            .port(base.substringAfterLast(':').toInt()).addPathSegments("api/term")
            .addQueryParameter("cols", cols.toString()).addQueryParameter("rows", rows.toString())
            .apply {
                if (!id.isNullOrEmpty()) { addQueryParameter("id", id); addQueryParameter("since", since.toString()) }
                if (!project.isNullOrEmpty()) addQueryParameter("project", project)
            }.build()
        return http.newWebSocket(Request.Builder().url(url).header("Authorization", "Bearer $token").build(), listener)
    }
}
