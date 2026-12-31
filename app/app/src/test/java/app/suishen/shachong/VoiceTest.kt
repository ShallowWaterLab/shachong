package app.suishen.shachong

import kotlinx.coroutines.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** 语音输入：协议、流程、! 拦截、出错分类。用假服务器，不连 Google。 */
class VoiceTest {
    private val ui = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(ui + SupervisorJob())
    private val file = File.createTempFile("voice", ".pcm")
    private val web = MockWebServer()
    private var online = true
    private val texts = HashMap<String, String>()
    private val sent = CopyOnWriteArrayList<String>()
    private val toasts = CopyOnWriteArrayList<String>()
    private val setups = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var bytes = 0
    @Volatile private var ends = 0

    private class FakeMic(val ok: Boolean = true) : Mic {
        lateinit var chunk: (ByteArray, Int) -> Unit; lateinit var lost: () -> Unit; var stopped = false
        override fun start(onChunk: (ByteArray, Int) -> Unit, onLost: () -> Unit): Boolean { chunk = onChunk; lost = onLost; return ok }
        override fun stop() { stopped = true }
        fun talk(ms: Int = 1000) { val b = ByteArray(3200) { 7 }; repeat(ms / 100) { chunk(b, b.size) } }
    }
    private var mic = FakeMic()
    private val host = object : VoiceHost {
        override fun getText(key: String) = texts[key] ?: ""
        override fun setText(key: String, text: String) { texts[key] = text }
        override fun trySend(key: String): Boolean { sent += texts[key]!!; texts[key] = ""; return true }
        override fun toast(s: String) { toasts += s }
        override fun online() = online
    }
    private val ctl by lazy { VoiceCtl(scope, file, { mic }, host, countdownSec = 1, quietMs = 150, waitMs = 700, maxSec = 20, warnSec = 15) }

    /** 收到 1 秒音频给草稿，收到结束给定稿。Google 用二进制帧发 JSON，这里也用。 */
    private inner class Google(val final: String?, val interim: String = "草稿", val closeAfter: Int = 0, val code: Int = 1011, val why: String = "") : WebSocketListener() {
        var got = 0
        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = JSONObject(text)
            o.optJSONObject("setup")?.let { setups += it; webSocket.send("""{"setupComplete":{}}""".encodeUtf8()) }
            val r = o.optJSONObject("realtimeInput") ?: return
            r.optJSONObject("audio")?.let {
                assertEquals("audio/pcm;rate=16000", it.getString("mimeType"))
                val n = Base64.getDecoder().decode(it.getString("data")).size; got += n; bytes += n
                if (closeAfter in 1..got) { webSocket.close(code, why); return }
                if (interim.isNotEmpty()) webSocket.send("""{"serverContent":{"interimInputTranscription":{"text":"$interim"}}}""".encodeUtf8())
            }
            if (r.optBoolean("audioStreamEnd")) { ends++
                if (final != null) webSocket.send("""{"serverContent":{"inputTranscription":{"text":"$final"}}}""".encodeUtf8()) }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }
    private fun google(g: Google) = web.enqueue(MockResponse().withWebSocketUpgrade(g))
    private fun cfg(mode: String = "manual", key: String = "k-secret", words: List<String> = emptyList()) =
        VoiceCfg(key, VOICE_MODEL, words, mode, web.url("/live").toString())
    private fun <T> on(f: () -> T): T = runBlocking(ui) { f() }
    private fun until(what: String, ms: Long = 6000, f: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (on(f)) return; Thread.sleep(20) }
        fail("没等到：$what，现在 ${on { "${ctl.phase} ${ctl.error} 文字=${ctl.text} $texts $toasts" }}")
    }
    private fun say(mode: String = "manual", ms: Int = 1000) { on { ctl.start("s", cfg(mode)) }; mic.talk(ms) }

    @After fun end() { on { ctl.cancel() }; scope.cancel(); runCatching { web.shutdown() }; ui.close(); file.delete() }

    @Test fun `边说边出字，停止后定稿接在原来的文字后面`() {
        google(Google("你好世界")); texts["s"] = "已有"
        on { ctl.start("s", cfg(words = listOf("沙虫"))) }; mic.talk()
        until("草稿") { ctl.text == "草稿" }
        on { ctl.stop() }
        until("完成") { ctl.phase == VoicePhase.Idle }
        assertEquals("已有你好世界", texts["s"]); assertTrue(sent.isEmpty()); assertEquals(1, ends)
        assertEquals(32000, bytes); assertTrue(mic.stopped); assertFalse("成功后删录音", file.exists())
        val s = setups.single(); assertEquals("models/$VOICE_MODEL", s.getString("model"))
        assertEquals("沙虫", s.getJSONObject("inputAudioTranscription").getJSONArray("customVocabulary").getString(0))
        val r = web.takeRequest(); assertEquals("k-secret", r.getHeader("x-goog-api-key")); assertFalse("网址里没有密钥", r.path!!.contains("secret"))
    }

    @Test fun `倒计时后自动发送`() {
        google(Google("发出去")); say("countdown"); on { ctl.stop() }
        until("倒计时") { ctl.phase == VoicePhase.Countdown }; assertTrue(sent.isEmpty())
        until("发送") { sent.size == 1 }; assertEquals("发出去", sent[0])
    }

    @Test fun `倒计时中取消、离开、改字都不发，文字保留`() {
        for (act in listOf<() -> Unit>({ ctl.cancel() }, { ctl.interrupt() }, { texts["s"] = texts["s"] + "改" })) {
            texts.clear(); google(Google("别发")); say("countdown"); on { ctl.stop() }
            until("倒计时") { ctl.phase == VoicePhase.Countdown }; on(act)
            Thread.sleep(1300); assertTrue(sent.isEmpty()); assertTrue(texts["s"]!!.startsWith("别发")); assertEquals(VoicePhase.Idle, on { ctl.phase })
        }
    }

    @Test fun `立即发送`() { google(Google("马上")); say("now"); on { ctl.stop() }; until("发送") { sent.size == 1 } }

    @Test fun `感叹号开头一律不自动发`() {
        for (mode in listOf("now", "countdown")) for (t in listOf("!rm -rf x", "！ls")) {
            texts.clear(); google(Google(t)); say(mode); on { ctl.stop() }
            until("完成") { ctl.phase == VoicePhase.Idle }; Thread.sleep(200); assertTrue(sent.isEmpty()); assertEquals(t, texts["s"])
        }
        texts["s"] = "!git"; google(Google("status")); say("now"); on { ctl.stop() }   // 感叹号是原来就有的
        until("完成") { ctl.phase == VoicePhase.Idle }; assertTrue(sent.isEmpty()); assertEquals("!git status", texts["s"])
    }

    @Test fun `没听到内容不发送已有文字`() {
        google(Google(null, interim = "")); texts["s"] = "半句"; say("now"); on { ctl.stop() }
        until("完成") { ctl.phase == VoicePhase.Idle }; assertTrue(sent.isEmpty()); assertEquals("半句", texts["s"]); assertTrue(toasts.any { "没有听到" in it })
    }

    @Test fun `一直不定稿就用草稿`() { google(Google(null)); say(); on { ctl.stop() }; until("完成") { ctl.phase == VoicePhase.Idle }; assertEquals("草稿", texts["s"]) }

    @Test fun `录音中断线，停止后从头重新转写`() {
        google(Google("x", closeAfter = 6400)); google(Google("完整的话"))
        say(); until("断线") { ctl.lost }; assertEquals(VoicePhase.Recording, on { ctl.phase })
        bytes = 0; mic.talk(500); on { ctl.stop() }
        until("完成") { ctl.phase == VoicePhase.Idle }; assertEquals("完整的话", texts["s"]); assertEquals(48000, bytes)
    }

    @Test fun `密钥错马上停，重试用新密钥`() {
        google(Google("x", closeAfter = 1, code = 1007, why = "API key not valid. Please pass a valid API key."))
        say(); until("报错") { ctl.phase == VoicePhase.Failed }
        assertEquals(VoiceErr.Key, on { ctl.error }); assertTrue(mic.stopped); assertTrue(file.exists())
        google(Google("好了")); on { ctl.retry(cfg(key = "new")) }
        until("完成") { ctl.phase == VoicePhase.Idle }; assertEquals("好了", texts["s"]); web.takeRequest(); assertEquals("new", web.takeRequest().getHeader("x-goog-api-key"))
    }

    @Test fun `没网时录音不丢，可以重试`() {
        online = false; web.shutdown(); val dead = VoiceCfg("k", "m", emptyList(), "manual", "ws://127.0.0.1:1/")
        on { ctl.start("s", dead) }; mic.talk(); until("断线") { ctl.lost }; on { ctl.stop() }
        until("报错") { ctl.phase == VoicePhase.Failed }; assertEquals(VoiceErr.NoNet, on { ctl.error }); assertTrue(on { ctl.canRetry })
        on { ctl.cancel() }; assertFalse(file.exists())
    }

    @Test fun `退到后台：有字就留下，不发送；没字就留着录音`() {
        google(Google("x")); say("now"); until("草稿") { ctl.text == "草稿" }; on { ctl.interrupt() }
        assertEquals("草稿", texts["s"]); assertEquals(VoicePhase.Idle, on { ctl.phase }); assertTrue(mic.stopped)
        texts.clear(); google(Google("补转", interim = "")); google(Google("补转")); say("manual"); on { ctl.interrupt() }
        assertEquals(VoiceErr.Interrupted, on { ctl.error }); on { ctl.retry(cfg()) }
        until("完成") { ctl.phase == VoicePhase.Idle }; assertEquals("补转", texts["s"]); assertTrue(sent.isEmpty())
    }

    @Test fun `麦克风被抢走：转完已录的，不自动发`() {
        google(Google("前半句")); say("now"); mic.lost(); until("完成") { ctl.phase == VoicePhase.Idle && texts["s"] == "前半句" }; assertTrue(sent.isEmpty())
    }

    @Test fun `麦克风打不开、录得太短、取消`() {
        mic = FakeMic(ok = false); on { ctl.start("s", cfg()) }; assertEquals(VoiceErr.Mic, on { ctl.error }); assertFalse(on { ctl.canRetry }); on { ctl.cancel() }
        mic = FakeMic(); google(Google("x")); say(ms = 200); on { ctl.stop() }; assertEquals(VoicePhase.Idle, on { ctl.phase }); assertTrue(toasts.any { "太短" in it })
        google(Google("x")); say(); until("草稿") { ctl.text == "草稿" }; on { ctl.cancel() }; assertNull(texts["s"]); assertFalse(file.exists())
    }

    @Test fun `到上限自动停`() { google(Google("长")); say(ms = 20_000); until("完成", 9000) { ctl.phase == VoicePhase.Idle && texts["s"] == "长" }; assertTrue(toasts.any { "上限" in it }) }

    @Test fun `测试密钥`() = runBlocking {
        google(Google("x")); assertNull(checkVoice(cfg()) { true })
        web.enqueue(MockResponse().setResponseCode(429)); assertEquals(VoiceErr.Quota, checkVoice(cfg()) { true })
        assertEquals("带换行的密钥不崩溃", VoiceErr.Key, checkVoice(cfg(key = "a\nb")) { true })
    }

    @Test fun `出错分类`() {
        fun c(code: Int, r: String = "", net: Boolean = true) = VoiceRules.classify(code, r, net)
        assertEquals(VoiceErr.Key, c(1007, "API key not valid. Please pass a valid API key."))
        assertEquals(VoiceErr.Key, c(1008, "Permission denied on the service."))
        assertEquals(VoiceErr.Model, c(1008, "models/x is not found for API version v1beta, or is not supported for bidiGenerateContent."))
        assertEquals(VoiceErr.Quota, c(1011, "You exceeded your current quota, please check your plan and billing details."))
        assertEquals(VoiceErr.Region, c(1007, "User location is not supported for the API use."))
        assertEquals(VoiceErr.Rejected, c(1007, "Request contains an invalid argument.")); assertEquals(VoiceErr.Server, c(1011, "Internal error"))
        assertEquals(VoiceErr.NoNet, c(0, net = false)); assertEquals(VoiceErr.Unreachable, c(0)); assertEquals(VoiceErr.Unreachable, c(1006))
    }

    @Test fun `拼接和词表`() {
        assertEquals("你好世界", VoiceRules.join("你好", "世界")); assertEquals("run tests", VoiceRules.join("run", " tests")); assertEquals("用git", VoiceRules.join("用", "git"))
        assertEquals("a\nb", VoiceRules.join("a\n", "b")); assertEquals("x", VoiceRules.join("", " x ")); assertEquals("ok.", VoiceRules.join("ok", "."))
        assertEquals(listOf("甲", "b c", "丁"), VoiceRules.words("甲\n b c ，丁、甲\n\n"))
    }
}
