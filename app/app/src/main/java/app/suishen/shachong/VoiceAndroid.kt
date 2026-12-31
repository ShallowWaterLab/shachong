package app.suishen.shachong

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/* 语音输入里要用到安卓系统的部分：录音、密钥加密保存、有没有网。 */

/** 16kHz 单声道 16 位录音，每 100ms 交出一块。 */
class PhoneMic(ctx: Context) : Mic {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private var rec: AudioRecord? = null
    private var worker: Thread? = null
    private var focus: AudioFocusRequest? = null
    @Volatile private var on = false

    @SuppressLint("MissingPermission")   // 调用前已经检查过；真没有权限也只是返回 false
    override fun start(onChunk: (ByteArray, Int) -> Unit, onLost: () -> Unit): Boolean {
        val r = try {
            val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 32_000))
        } catch (e: Exception) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        try { r.startRecording() } catch (e: IllegalStateException) { r.release(); return false }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return false }
        // 正在放的音乐先停一下；来电或别的 App 要用声音时，系统会通知我们让开
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost() }
            .build().also { am.requestAudioFocus(it) }
        rec = r; on = true
        worker = thread(name = "voice-mic") {
            val b = ByteArray(3200)
            while (on) {
                val n = r.read(b, 0, b.size)
                if (n > 0) { if (runCatching { onChunk(b, n) }.isFailure) { if (on) onLost(); break } }   // 比如存储满了
                else if (n < 0) { if (on) onLost(); break }
            }
        }
        return true
    }

    override fun stop() {
        on = false
        rec?.let { runCatching { it.stop() } }
        worker?.join(500); worker = null
        rec?.release(); rec = null
        focus?.let { am.abandonAudioFocusRequest(it) }; focus = null
    }
}

/** Gemini 密钥：用系统密钥库里的钥匙加密后存本机，那把钥匙拿不出手机。 */
class KeyVault(private val p: SharedPreferences) {
    private fun aes(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /** 读不出来（没存过，或系统密钥库被清了）就是空的。 */
    fun load(): String = runCatching {
        val (iv, data) = p.getString(PREF, "")!!.split(".").map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(128, iv)) }
        String(c.doFinal(data))
    }.getOrDefault("")

    fun save(key: String): Boolean = runCatching {
        val c = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, aes()) }
        val data = c.doFinal(key.toByteArray())
        p.edit().putString(PREF, Base64.encodeToString(c.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }.isSuccess

    fun clear() {
        p.edit().remove(PREF).apply()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private companion object { const val ALIAS = "voice_key"; const val PREF = "voiceKey"; const val MODE = "AES/GCM/NoPadding" }
}

fun hasNet(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
    return runCatching { cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }.getOrDefault(true)
}
