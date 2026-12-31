package app.suishen.shachong

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 通知：
 * - 「正在工作」：Claude 干活期间的常驻通知，同时跑一个前台服务，让 App 切到后台、息屏后连接也不被系统掐断。
 * - 「回复完成」：带回复开头一两句，点开回到那个会话。
 * - 「需要确认」：Claude 等你批准某个操作。
 * 声音、振动、锁屏显示都跟随系统，在系统的通知设置里按类别改（设置页有入口）。
 * 不经过任何推送服务器，全部走自己的 SSH 连接。
 */
object Notify {
    const val CH_WORK = "work"
    const val CH_REPLY = "reply"
    const val CH_ASK = "ask"
    private const val ID_WORK = 1
    /** 每个会话各自一条回复通知、一条确认通知，互不覆盖。 */
    private fun replyId(sid: String) = 0x10000 + (sid.hashCode() and 0xffff)
    private fun askId(sid: String) = 0x20000 + (sid.hashCode() and 0xffff)
    const val EXTRA_SID = "open_sid"
    const val EXTRA_PROJECT = "open_project"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_REPLY, "回复完成", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "AI 回复完时提醒，带回复的开头" },
            NotificationChannel(CH_ASK, "需要确认", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "AI 要做某个操作，等你批准" },
            NotificationChannel(CH_WORK, "正在工作", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "AI 干活期间的常驻通知，保持连接不被系统断开"; setShowBadge(false) },
        ))
    }

    fun allowed(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun openIntent(ctx: Context, sid: String?, project: String?, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (sid != null) putExtra(EXTRA_SID, sid)
            if (project != null) putExtra(EXTRA_PROJECT, project)
        }
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        if (!allowed(ctx)) return
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    fun reply(ctx: Context, title: String, text: String, sid: String, project: String?) {
        val body = text.ifBlank { "（没有文字回复，点开看看做了什么）" }
        post(ctx, replyId(sid), NotificationCompat.Builder(ctx, CH_REPLY)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, sid, project, replyId(sid)))
            .build())
    }

    fun ask(ctx: Context, title: String, what: String, sid: String, project: String?) {
        post(ctx, askId(sid), NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(what)
            .setStyle(NotificationCompat.BigTextStyle().bigText(what))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, sid, project, askId(sid)))
            .build())
    }

    fun clearAsk(ctx: Context, sid: String) = NotificationManagerCompat.from(ctx).cancel(askId(sid))
    /** 打开了这个会话：它的通知都不用留了。 */
    fun clearFor(ctx: Context, sid: String) {
        NotificationManagerCompat.from(ctx).cancel(replyId(sid)); clearAsk(ctx, sid)
    }

    /** 前台服务已经在跑时只换常驻通知的文字（后台时系统不让重新启动服务）。 */
    fun updateWork(ctx: Context, title: String, agent: String) {
        if (WorkService.running) post(ctx, ID_WORK, workNotification(ctx, title, agent, null, null))
    }

    /** 有会话开始干活时调用 on=true，都干完了调用 on=false。agent 是正在干活的智能体名字。 */
    fun working(ctx: Context, on: Boolean, title: String = "", agent: String = "", sid: String? = null, project: String? = null) {
        if (on && WorkService.running) { updateWork(ctx, title, agent); return }
        val i = Intent(ctx, WorkService::class.java)
        if (on) {
            i.putExtra("title", title); i.putExtra("agent", agent); i.putExtra(EXTRA_SID, sid); i.putExtra(EXTRA_PROJECT, project)
            // 后台时系统不让新开前台服务；这种情况只是少了保活，不影响别的
            runCatching { ContextCompat.startForegroundService(ctx, i) }
        } else if (WorkService.running) {
            runCatching { ctx.stopService(i) }
        }
    }

    internal fun workNotification(ctx: Context, title: String, agent: String, sid: String?, project: String?) =
        NotificationCompat.Builder(ctx, CH_WORK)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(agent.ifBlank { "AI" } + " 正在工作…")
            .setContentText(title)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(0, 0, true)
            .setContentIntent(openIntent(ctx, sid, project, ID_WORK))
            .build()

    // ---------- 系统设置入口 ----------

    /** 打开系统里「回复完成」这一类通知的设置：铃声、振动、锁屏显示。 */
    fun openChannelSettings(ctx: Context, channel: String = CH_REPLY) {
        val i = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channel)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure { openAppNotifSettings(ctx) }
    }

    fun openAppNotifSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun batteryUnrestricted(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /** 电池优化名单（各家手机叫法不同：「电池优化」「后台耗电管理」等）。 */
    fun openBatterySettings(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

/** Claude 干活期间的前台服务：本身什么也不做，只是让系统知道 App 在忙，别把连接断掉。 */
class WorkService : Service() {
    companion object { @Volatile var running = false }
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notify.workNotification(this, intent?.getStringExtra("title") ?: "", intent?.getStringExtra("agent") ?: "",
            intent?.getStringExtra(Notify.EXTRA_SID), intent?.getStringExtra(Notify.EXTRA_PROJECT))
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        runCatching { ServiceCompat.startForeground(this, 1, n, type) }.onFailure { stopSelf(); return START_NOT_STICKY }
        running = true
        if (lock == null) {
            // 息屏时让 CPU 继续收 SSH 数据；最长 3 小时，防止忘了释放
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shachong:work").apply { acquire(3 * 60 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        running = false
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        super.onDestroy()
    }
}
