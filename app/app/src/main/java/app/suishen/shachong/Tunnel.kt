package app.suishen.shachong

import android.content.Context
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import org.json.JSONArray
import org.json.JSONObject

/** 一条保存的连接。指纹按连接分开记（known_hosts_<id>）。 */
data class Conn(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val name: String = "", val host: String = "", val user: String = "",
    val sshPort: Int = 22, val remotePort: Int = 8846, val token: String = "",
) {
    val valid get() = host.isNotBlank() && user.isNotBlank() && token.isNotBlank()
    val title get() = name.ifBlank { host.ifBlank { "未命名连接" } }
    val address get() = "$user@$host" + if (sshPort != 22) ":$sshPort" else ""

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("host", host).put("user", user)
        .put("sshPort", sshPort).put("remotePort", remotePort).put("token", token)

    companion object {
        fun from(o: JSONObject) = Conn(o.getString("id"), o.optString("name"), o.optString("host"), o.optString("user"),
            o.optInt("sshPort", 22), o.optInt("remotePort", 8846), o.optString("token"))
    }
}

/** 本地保存的设置（只在本机，不备份）。 */
class Prefs(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    init { migrate() }

    /** 旧版只存一个连接：搬进列表，指纹文件也跟着改名。 */
    private fun migrate() {
        if (p.contains("conns") || !p.contains("host")) return
        val c = Conn(name = p.getString("name", "") ?: "", host = p.getString("host", "") ?: "",
            user = p.getString("user", "") ?: "", sshPort = p.getInt("sshPort", 22),
            remotePort = p.getInt("remotePort", 8846), token = p.getString("token", "") ?: "")
        val oldKh = File(ctx.filesDir, "known_hosts")
        if (oldKh.exists()) oldKh.renameTo(Tunnel.knownHostsFile(ctx, c.id))
        p.edit().putString("conns", JSONArray().put(c.toJson()).toString()).putString("current", c.id)
            .remove("host").remove("user").remove("token").remove("sshPort").remove("remotePort").remove("name").apply()
    }

    var conns: List<Conn>
        get() = runCatching {
            val a = JSONArray(p.getString("conns", "[]"))
            (0 until a.length()).map { Conn.from(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        set(v) = p.edit().putString("conns", JSONArray().apply { v.forEach { put(it.toJson()) } }.toString()).apply()

    var currentId: String
        get() = p.getString("current", "") ?: ""
        set(v) = p.edit().putString("current", v).apply()

    val current: Conn? get() = conns.let { l -> l.firstOrNull { it.id == currentId } ?: l.firstOrNull() }

    /** 新增或按 id 覆盖。 */
    fun save(c: Conn) {
        val l = conns.toMutableList()
        val i = l.indexOfFirst { it.id == c.id }
        if (i >= 0) l[i] = c else l.add(c)
        conns = l
    }

    fun remove(id: String) { conns = conns.filter { it.id != id } }

    var project: String
        get() = p.getString("project", "") ?: ""
        set(v) = p.edit().putString("project", v).apply()
    /** 当前连接里每个入口的智能体名字（JSON），冷启动还没连上时也能写对。 */
    var agentNames: String
        get() = p.getString("agentNames", "") ?: ""
        set(v) = p.edit().putString("agentNames", v).apply()
    var style: String
        get() = p.getString("style", "Bubble") ?: "Bubble"
        set(v) = p.edit().putString("style", v).apply()
    /** Claude 回复完成、需要确认时发通知（声音和振动跟随系统里这一类通知的设置）。 */
    var notify: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()
    /** 是否已经向系统申请过通知权限（只主动问一次，之后到设置页里开）。 */
    var askedNotif: Boolean
        get() = p.getBoolean("askedNotif", false)
        set(v) = p.edit().putBoolean("askedNotif", v).apply()
    /** 深浅色："system" 跟随系统 / "light" / "dark" */
    var darkMode: String
        get() = p.getString("darkMode", "system") ?: "system"
        set(v) = p.edit().putString("darkMode", v).apply()
    /** Agents' Bar 看板的网页地址（以 / 结尾）；空 = 不显示看板入口。 */
    var boardUrl: String
        get() = p.getString("boardUrl", "") ?: ""
        set(v) = p.edit().putString("boardUrl", v).apply()
    /** Agents' Bar 的自定义标签（JSON，见 BoardTags.kt）；空 = 没自定义过，按项目自动列。 */
    var boardTags: String
        get() = p.getString("boardTags", "") ?: ""
        set(v) = p.edit().putString("boardTags", v).apply()
    /** Agents' Bar 上选中的标签（标签的 id）。 */
    var boardTab: String
        get() = p.getString("boardTab", BoardTags.ALL) ?: BoardTags.ALL
        set(v) = p.edit().putString("boardTab", v).apply()
    // 语音输入（密钥加密保存，见 KeyVault）
    val voiceKey = KeyVault(p)
    var voiceSend: String
        get() = p.getString("voiceSend", "countdown") ?: "countdown"
        set(v) = p.edit().putString("voiceSend", v).apply()
    var voiceWords: String
        get() = p.getString("voiceWords", "") ?: ""
        set(v) = p.edit().putString("voiceWords", v).apply()
    var voiceModel: String
        get() = p.getString("voiceModel", VOICE_MODEL) ?: VOICE_MODEL
        set(v) = p.edit().putString("voiceModel", v).apply()
    /** 只给测试用：改成本机的假服务器。界面上没有这一项。 */
    val voiceEndpoint: String get() = p.getString("voiceEndpoint", VOICE_ENDPOINT) ?: VOICE_ENDPOINT
    /** 下载和导出存到哪个文件夹（系统文件夹选择器给的地址）；空 = 默认的 下载/随身沙虫。 */
    var saveDirUri: String
        get() = p.getString("saveDirUri", "") ?: ""
        set(v) = p.edit().putString("saveDirUri", v).apply()
    var saveDirLabel: String
        get() = p.getString("saveDirLabel", "") ?: ""
        set(v) = p.edit().putString("saveDirLabel", v).apply()
    val configured get() = current?.valid == true
}

/**
 * 手机 → SSH 服务器的连接，并把那台机器上的 127.0.0.1:remotePort 转发到手机本地端口。
 * SSH 服务器可以就是运行服务的电脑（直连），也可以是中转服务器（电脑用反向隧道把服务挂在上面）。
 */
object Tunnel {
    private var session: Session? = null
    /** 当前隧道属于哪个连接；换了连接要重连。 */
    private var connId = ""
    private var localPort = 0
    var fingerprint: String = ""
        private set

    private fun prv(ctx: Context) = File(ctx.filesDir, "id_rsa")
    private fun pub(ctx: Context) = File(ctx.filesDir, "id_rsa.pub")
    fun knownHostsFile(ctx: Context, id: String) = File(ctx.filesDir, "known_hosts_$id")

    /** 首次调用时在手机上生成 RSA-3072 密钥；返回公钥一行。私钥不离开手机。 */
    @Synchronized
    fun publicKey(ctx: Context): String {
        if (!prv(ctx).exists() || !pub(ctx).exists()) {
            val kp = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 3072)
            FileOutputStream(prv(ctx)).use { kp.writePrivateKey(it) }
            FileOutputStream(pub(ctx)).use { kp.writePublicKey(it, "shachong-phone") }
            kp.dispose()
        }
        return pub(ctx).readText().trim()
    }

    /** 忘记某个连接记住的服务器指纹。 */
    @Synchronized
    fun forgetHost(ctx: Context, id: String) {
        if (id == connId) disconnect()
        knownHostsFile(ctx, id).delete()
    }

    /** 这个连接是否已经记住了服务器指纹。 */
    fun knowsHost(ctx: Context, id: String) = knownHostsFile(ctx, id).let { it.exists() && it.length() > 0 }

    /** 确保隧道可用，返回手机本地端口。 */
    @Synchronized
    fun connect(ctx: Context, c: Conn): Int {
        session?.let {
            if (it.isConnected && connId == c.id) return localPort
            runCatching { it.disconnect() }
        }
        session = null
        publicKey(ctx)
        val kh = knownHostsFile(ctx, c.id)
        if (!kh.exists()) kh.createNewFile()
        val firstTime = kh.length() == 0L

        val jsch = JSch()
        jsch.setKnownHosts(kh.absolutePath)
        jsch.addIdentity("phone", prv(ctx).readBytes(), pub(ctx).readBytes(), null)
        val s = jsch.getSession(c.user, c.host, c.sshPort)
        // 第一次连接记住服务器指纹（TOFU），之后指纹变了就拒绝连接
        s.setConfig("StrictHostKeyChecking", if (firstTime) "no" else "yes")
        s.setConfig("PreferredAuthentications", "publickey")
        s.serverAliveInterval = 20_000
        s.serverAliveCountMax = 3
        s.connect(15_000)

        val hk = s.hostKey
        fingerprint = "${hk.type} ${hk.getFingerPrint(jsch)}"
        if (firstTime && kh.length() == 0L) {
            kh.writeText("${hk.host} ${hk.type} ${hk.key}\n")
        }
        val lp = ServerSocket(0).use { it.localPort }
        s.setPortForwardingL("127.0.0.1", lp, "127.0.0.1", c.remotePort)
        session = s
        connId = c.id
        localPort = lp
        return lp
    }

    @Synchronized
    fun disconnect() {
        runCatching { session?.disconnect() }
        session = null
    }
}
