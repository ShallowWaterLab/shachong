package app.suishen.shachong

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import java.util.concurrent.TimeUnit

/*
 * 语音输入的核心：Gemini Live 实时转写的协议、出错分类、录音到发送的流程。不依赖安卓界面，测试在 VoiceTest.kt。
 * 录音、密钥保存在 VoiceAndroid.kt，界面在 VoiceUi.kt。
 * 协议文档（2026-12-31 核对）：https://ai.google.dev/gemini-api/docs/live-api/live-transcribe
 */

const val VOICE_MODEL = "gemini-transcribe-live-1"
const val VOICE_ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

/** 不用 data class：免得 toString 把密钥带出去。 */
class VoiceCfg(val key: String, val model: String, val words: List<String>, val sendMode: String, val endpoint: String = VOICE_ENDPOINT)

/** 出错的种类和给用户看的话。原始报错不显示、不写日志，免得带出密钥。retry：换个时间重试可能就好。 */
enum class VoiceErr(val text: String, val retry: Boolean, val settings: Boolean = false) {
    NoNet("手机没有联网", true),
    Unreachable("连不上 Google。手机要能直接访问 Google 才能用语音输入", true),
    Key("Gemini 密钥无效，或没有权限用这个模型", false, true),
    Quota("Gemini 的额度用完了，或者用得太频繁，过一会儿再试", false),
    Model("找不到这个语音模型，可以到设置里恢复默认模型", false, true),
    Region("Google 不向你所在的地区提供这个服务", false),
    Rejected("Google 没有接受这次请求，可能是模型名或常用词表的问题", false, true),
    Server("Google 那边出错了，过一会儿再试", true),
    Interrupted("录音停了，还没来得及转成文字", true),
    Mic("录不了音，麦克风可能正被别的 App 占用", false);
}

object VoiceRules {
    const val MAX_SEC = 9 * 60      // 官方单次会话上限 10 分钟，留一点收尾
    const val WARN_SEC = 8 * 60
    const val BYTES_PER_SEC = 32_000   // 16kHz 单声道 16 位

    fun setup(model: String, words: List<String>): String = JSONObject().put("setup", JSONObject()
        .put("model", if (model.startsWith("models/")) model else "models/$model")
        .put("generationConfig", JSONObject().put("responseModalities", JSONArray(listOf("TEXT"))))
        .put("inputAudioTranscription", JSONObject().put("languageCodes", JSONArray())
            .apply { if (words.isNotEmpty()) put("customVocabulary", JSONArray(words)) })).toString()

    fun audio(b: ByteArray, n: Int): String = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
        .put("data", Base64.getEncoder().encodeToString(if (n == b.size) b else b.copyOf(n))).put("mimeType", "audio/pcm;rate=16000"))).toString()

    const val END = """{"realtimeInput":{"audioStreamEnd":true}}"""

    /** 词表：一行一个，也认逗号、顿号；官方上限 1000 个。 */
    fun words(raw: String) = raw.split('\n', ',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(1000)

    /** 接在已有文字后面：两边都是英文、数字时补空格，中文直接接。 */
    fun join(a: String, b: String): String {
        val x = a.trimEnd(); val y = b.trim()
        if (x.isEmpty()) return y
        if (y.isEmpty()) return a
        if (a.endsWith("\n")) return a + y
        val latin = x.last().code < 0x2E80 && y.first().code < 0x2E80 && !(y.first() in ",.!?;:)")
        return if (latin) "$x $y" else x + y
    }

    /** ! 开头的会直接在电脑上执行命令，语音转出来的一律不自动发。全角的也算。 */
    fun blocked(text: String) = text.trimStart().let { it.startsWith("!") || it.startsWith("！") }

    /** 关闭码、原因或 HTTP 状态 → 出错种类。online：手机现在有没有网。 */
    fun classify(code: Int, reason: String, online: Boolean): VoiceErr {
        val r = reason.lowercase()
        fun has(vararg s: String) = s.any { it in r }
        return when {
            has("location is not supported", "region") -> VoiceErr.Region
            has("api key", "api_key", "permission denied", "unauthenticated", "credential") || code == 401 || code == 403 -> VoiceErr.Key
            has("quota", "exhausted", "rate limit", "billing") || code == 429 -> VoiceErr.Quota
            has("not found", "not supported for") || code == 404 -> VoiceErr.Model
            code == 1007 || code == 1008 || code in 400..499 -> VoiceErr.Rejected
            code == 1011 || code == 1000 || code in 1001..1015 && code != 1006 || code in 500..599 -> VoiceErr.Server
            !online -> VoiceErr.NoNet
            else -> VoiceErr.Unreachable
        }
    }
}

/** 收到的文字：已定稿的一段段接起来，草稿随时被替换。 */
class VoiceText {
    private var fin = ""
    private var interim = ""
    val pending get() = interim.isNotBlank()
    val all get() = VoiceRules.join(fin, interim)
    fun interim(s: String) { interim = s }
    fun final(s: String) { fin = VoiceRules.join(fin, s); interim = "" }
}

/** 一条到 Gemini 的转写连接。回调在网络线程上。 */
class SttClient(http: OkHttpClient, cfg: VoiceCfg, private val online: () -> Boolean, private val l: Listener) {
    interface Listener {
        fun ready()
        fun text(interim: String?, final: String?)
        fun failed(e: VoiceErr)
    }
    @Volatile private var over = false
    // 密钥放请求头，不放网址里：网址会出现在网络库的报错里
    private val ws: WebSocket = http.newWebSocket(Request.Builder().url(cfg.endpoint).header("x-goog-api-key", cfg.key).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(VoiceRules.setup(cfg.model, cfg.words)) }
        override fun onMessage(webSocket: WebSocket, text: String) = message(text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = message(bytes.utf8())   // Google 的 JSON 走的是二进制帧
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); fail(code, reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = fail(response?.code ?: 0, "")
    })

    private fun fail(code: Int, reason: String) {
        if (over) return
        over = true
        l.failed(VoiceRules.classify(code, reason, online()))
    }

    private fun message(s: String) {
        if (over) return
        val o = runCatching { JSONObject(s) }.getOrNull() ?: return
        if (o.has("setupComplete")) l.ready()
        val c = o.optJSONObject("serverContent") ?: return
        val i = c.optJSONObject("interimInputTranscription")?.optString("text")
        val f = c.optJSONObject("inputTranscription")?.optString("text")
        if (i != null || f != null) l.text(i, f)
    }

    val queued get() = ws.queueSize()
    fun send(s: String) = ws.send(s)
    fun close() { over = true; ws.close(1000, null) }

    companion object {
        fun http(): OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    }
}

/** 设置页的「测试」：连一次，被接受返回 null，否则返回原因。 */
suspend fun checkVoice(c: VoiceCfg, http: OkHttpClient = SttClient.http(), online: () -> Boolean): VoiceErr? {
    val r = CompletableDeferred<VoiceErr?>()
    val s = try {
        SttClient(http, c, online, object : SttClient.Listener {
            override fun ready() { r.complete(null) }
            override fun text(interim: String?, final: String?) {}
            override fun failed(e: VoiceErr) { r.complete(e) }
        })
    } catch (e: IllegalArgumentException) { return VoiceErr.Key }
    // 等不到回应（被墙时常见）和正常返回 null 要分开
    val got = withTimeoutOrNull(12_000) { r.await(); true }
    s.close()
    return if (got == null) (if (online()) VoiceErr.Unreachable else VoiceErr.NoNet) else r.await()
}

/** 麦克风。onChunk 在录音线程上；stop 返回后不会再有回调。 */
interface Mic {
    fun start(onChunk: (ByteArray, Int) -> Unit, onLost: () -> Unit): Boolean
    fun stop()
}

/** 录音归哪个输入框、怎么发送，由外面（AppModel）给。key 是草稿的编号，切走以后文字仍回到原来的输入框。 */
interface VoiceHost {
    fun getText(key: String): String
    fun setText(key: String, text: String)
    /** 只有还停在这个会话页、App 在前台、连着，才真的发。 */
    fun trySend(key: String): Boolean
    fun toast(s: String)
    fun online(): Boolean
}

enum class VoicePhase { Idle, Recording, Finishing, Countdown, Failed }

/** 点麦克风到发出去的整个流程。除了录音线程写文件，都在 scope 的线程（App 里是主线程）上跑。 */
class VoiceCtl(private val scope: CoroutineScope, private val file: File, private val newMic: () -> Mic, private val host: VoiceHost,
               private val http: OkHttpClient = SttClient.http(), private val countdownSec: Int = 3, private val quietMs: Long = 800,
               private val waitMs: Long = 8_000, private val maxSec: Int = VoiceRules.MAX_SEC, private val warnSec: Int = VoiceRules.WARN_SEC) {
    var phase by mutableStateOf(VoicePhase.Idle)
        private set
    var text by mutableStateOf("")      // 到目前为止听到的
        private set
    var seconds by mutableIntStateOf(0)
        private set
    var left by mutableIntStateOf(0)    // 倒计时还剩几秒
        private set
    var error by mutableStateOf<VoiceErr?>(null)
        private set
    /** 录音中连接断了：继续录，停止后从录音文件重新转。 */
    var lost by mutableStateOf(false)
        private set
    var target by mutableStateOf("")
        private set

    private var cfg: VoiceCfg? = null
    private var mic: Mic? = null
    private var out: RandomAccessFile? = null
    @Volatile private var written = 0L
    @Volatile private var ended = false
    private var client: SttClient? = null
    private var buf = VoiceText()
    private var gen = 0                 // 换一次连接加一，旧连接的回调作废
    private var pump: Job? = null
    private var job: Job? = null        // 计时 / 等结果 / 倒计时，同一时刻只有一个
    private var endSent = 0L
    private var lastMsg = 0L
    private var progress = 0L
    private var gotFinal = false

    init { file.delete() }              // 上次没处理完的录音

    private fun now() = System.nanoTime() / 1_000_000

    fun start(key: String, c: VoiceCfg) {
        if (phase != VoicePhase.Idle) keepText()
        target = key; cfg = c; ended = false; written = 0; seconds = 0; lost = false; error = null
        file.parentFile?.mkdirs(); file.delete()
        val f = RandomAccessFile(file, "rw"); out = f
        val m = newMic(); mic = m
        val ok = m.start({ b, n -> f.write(b, 0, n); written += n }, { scope.launch { if (phase == VoicePhase.Recording && mic === m) micLost() } })
        if (!ok) { stopMic(); fail(VoiceErr.Mic); return }
        phase = VoicePhase.Recording
        connect()
        job = scope.launch {
            var warned = false
            while (true) {
                delay(100)
                seconds = (written / VoiceRules.BYTES_PER_SEC).toInt()
                if (seconds >= warnSec && !warned) { warned = true; host.toast("快到单次录音的上限了，${maxSec - seconds} 秒后自动停止") }
                if (seconds >= maxSec) { scope.launch { stop() }; break }
            }
        }
    }

    /** 麦克风被别的 App 抢走之类：把录到的转完，但不自动发送。 */
    private fun micLost() {
        cfg = cfg?.let { VoiceCfg(it.key, it.model, it.words, "manual", it.endpoint) }
        host.toast("麦克风被占用，录音停了")
        stop()
    }

    private fun stopMic() {
        mic?.stop(); mic = null
        out?.let { runCatching { it.close() } }; out = null
    }

    private fun connect() {
        val c = cfg ?: return
        disconnect()
        val my = gen
        buf = VoiceText(); text = ""; gotFinal = false; endSent = 0; lastMsg = now(); progress = now()
        fun on(f: () -> Unit) { scope.launch { if (my == gen) f() } }
        client = try {
            SttClient(http, c, host::online, object : SttClient.Listener {
                override fun ready() = on { progress = now(); startPump(my) }
                override fun text(interim: String?, final: String?) = on {
                    if (interim != null) buf.interim(interim)
                    if (final != null) { buf.final(final); if (endSent > 0) gotFinal = true }
                    lastMsg = now(); progress = now(); text = buf.all
                }
                override fun failed(e: VoiceErr) = on { linkFailed(e) }
            })
        } catch (e: IllegalArgumentException) { linkFailed(VoiceErr.Key); null }   // 密钥里有请求头不允许的字符
    }

    private fun disconnect() { gen++; pump?.cancel(); pump = null; client?.close(); client = null }

    /** 从录音文件边录边发；断线重来时从头发，比说话快但不一股脑塞过去。 */
    private fun startPump(my: Int) {
        val c = client ?: return
        pump?.cancel()
        pump = scope.launch {
            withContext(Dispatchers.IO) {
                RandomAccessFile(file, "r").use { r ->
                    val b = ByteArray(3200)   // 100ms
                    var pos = 0L
                    while (isActive) {
                        val done = ended      // 先看结束标记再看长度，不会漏最后一块
                        val n = minOf(written - pos, b.size.toLong()).toInt()
                        if (n == b.size || n > 0 && done) {
                            r.seek(pos); r.readFully(b, 0, n)
                            if (!c.send(VoiceRules.audio(b, n))) break
                            pos += n; progress = now()
                            delay(if (written - pos > 6400) 15 else 5)
                            while (c.queued > 200_000 && isActive) delay(20)
                        } else if (done) break else delay(30)
                    }
                    if (isActive && ended) c.send(VoiceRules.END)
                }
            }
            if (my == gen && ended) { lastMsg = now(); endSent = now() }
        }
    }

    private fun linkFailed(e: VoiceErr) {
        disconnect()
        when (phase) {
            VoicePhase.Recording -> if (e.retry) lost = true else { stopMic(); ended = true; fail(e) }
            VoicePhase.Finishing -> fail(e)
            else -> {}
        }
    }

    private fun fail(e: VoiceErr) { job?.cancel(); disconnect(); error = e; phase = VoicePhase.Failed }

    /** 再点一下麦克风：停止录音，等最后的结果。 */
    fun stop() {
        if (phase != VoicePhase.Recording) return
        job?.cancel(); stopMic(); ended = true
        if (written < VoiceRules.BYTES_PER_SEC / 3) { reset(); host.toast("太短了，没有录到"); return }
        finish(reconnect = lost)
    }

    fun retry(c: VoiceCfg) { if (canRetry) { cfg = c; finish(reconnect = true) } }
    val canRetry get() = phase == VoicePhase.Failed && written > 0

    private fun finish(reconnect: Boolean) {
        phase = VoicePhase.Finishing; error = null; lost = false; progress = now()
        if (reconnect) connect()
        job = scope.launch {
            while (true) {
                delay(50)
                val t = now()
                if (endSent > 0) {   // 都发完了：有草稿就等它定稿，已经定稿就等安静下来
                    val quiet = t - lastMsg
                    if (quiet > when { buf.pending -> waitMs; gotFinal -> quietMs; else -> quietMs * 3 }) break
                } else if (t - progress > waitMs * 2) { fail(if (host.online()) VoiceErr.Unreachable else VoiceErr.NoNet); return@launch }
            }
            done()
        }
    }

    private fun done() {
        val said = text; val mode = cfg?.sendMode; val key = target
        commit(); reset()
        if (said.isBlank()) { host.toast("没有听到说话的内容"); return }
        val whole = host.getText(key)
        when {
            mode == "manual" -> {}
            VoiceRules.blocked(whole) -> host.toast("以 ! 开头的内容会在电脑上执行，不自动发送")
            mode == "now" -> host.trySend(key)
            else -> {
                target = key; phase = VoicePhase.Countdown; left = countdownSec
                job = scope.launch {
                    val end = now() + countdownSec * 1000L
                    while (now() < end) {
                        left = ((end - now() + 999) / 1000).toInt()
                        delay(50)
                        if (host.getText(key) != whole) { phase = VoicePhase.Idle; return@launch }   // 用户动手改了，就不替他发
                    }
                    phase = VoicePhase.Idle
                    host.trySend(key)
                }
            }
        }
    }

    private fun commit() { if (text.isNotBlank()) host.setText(target, VoiceRules.join(host.getText(target), text)); text = "" }

    private fun reset() {
        job?.cancel(); stopMic(); disconnect(); ended = true; written = 0; file.delete()
        phase = VoicePhase.Idle; text = ""; error = null; lost = false; seconds = 0
    }

    /** 取消：录音中丢弃；倒计时中只是不发，文字已经在输入框里了。 */
    fun cancel() { if (phase == VoicePhase.Countdown) { job?.cancel(); phase = VoicePhase.Idle } else reset() }

    /** 不再转了，已经转出来的留在输入框。 */
    fun keepText() { if (phase == VoicePhase.Countdown) cancel() else { commit(); reset() } }

    /** 离开会话页、切换会话、App 退到后台：停止录音，不发送，文字保留；一个字都还没转出来就留着录音，可以重试。 */
    fun interrupt() {
        when (phase) {
            VoicePhase.Countdown -> cancel()
            VoicePhase.Recording, VoicePhase.Finishing -> {
                job?.cancel(); stopMic(); ended = true
                if (text.isNotBlank()) keepText()
                else if (written < VoiceRules.BYTES_PER_SEC / 3) reset()
                else fail(VoiceErr.Interrupted)
            }
            else -> {}
        }
    }

    /** 新会话发出第一条后才有编号，跟着改过去。 */
    fun rename(old: String, new: String) { if (target == old) target = new }
}
