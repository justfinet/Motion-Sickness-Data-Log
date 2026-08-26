package com.carsick.recorder.notification

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import com.carsick.recorder.MainActivity
import com.carsick.recorder.R
import com.carsick.recorder.data.Settings
import com.carsick.recorder.core.TimeCalculator
import com.carsick.recorder.ui.ReminderActivity

/**
 * 通知模块：负责提醒通知、前台服务通知的构建与发送。
 *
 * 响铃策略（绕过国产ROM MIUI/EMUI/ColorOS 默认关闭通知声音、且通道声音不可实时改的问题）：
 * - 通知通道一律静音（setSound(Uri.EMPTY)），声音由 App 主动调用 [MediaPlayer] 完成，不依赖通道。
 * - 铃声：到点发送 1 条通知并**循环播放**铃声（[playRingtone]，isLooping=true），
 *   使用用户在设置中自选的系统铃声（[Settings.ringtoneUri]），默认系统通知音；
 *   由调用方在设定时长后调用 [stopAlert] 停止。
 *   只响不超过 [Settings.ringDurationSeconds] 的完整段数：铃声短则循环完整段数（剩头不响），
 *   铃声比设定时长更长（或读不到时长）则最多响到设定时长即停止，绝不"响一整首"。
 * - 不再振动、不再连发多条通知。
 * - 通知通道 IMPORTANCE_HIGH（横幅 + 锁屏可见），附带 full-screen intent。
 */
class NotificationHelper(private val context: Context) {

    private val nm: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** 当前播放的铃声实例（MediaPlayer：支持循环 + 读取单次时长），复用以避免重复创建/泄漏。 */
    private var mediaPlayer: MediaPlayer? = null

    /** 响铃「代次」：每次开始一首新铃声自增；用于让旧的停止定时器不误停之后新开始的铃声。 */
    private val ringGeneration = AtomicLong(0L)

    init {
        ensureServiceChannel()
        cleanupLegacyChannels()
    }

    /** 清理历史版本遗留的提醒通道（旧 id 带 sound/vibrate/novib/ordinal 维度），避免系统通知设置里堆积。 */
    private fun cleanupLegacyChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val keep = setOf(REMINDER_CHANNEL_ID, QUIET_REMINDER_CHANNEL_ID)
            nm.notificationChannels
                .map { it.id }
                .filter { it.startsWith("reminder") && it !in keep }
                .forEach { nm.deleteNotificationChannel(it) }
        }
    }

    /** 服务通道（低调，常驻）。 */
    private fun ensureServiceChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                SERVICE_CHANNEL_ID,
                context.getString(R.string.notif_channel_service_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_service_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    /**
     * 创建（如不存在）提醒通道，返回通道 id（单通道，不再连发）。
     * 通道一律静音（setSound(Uri.EMPTY)）——声音由 App 主动调用 Ringtone 实现，
     * 避免国产ROM通知声音开关覆盖、也避免与主动铃声叠加。
     */
    private fun reminderChannelId(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                REMINDER_CHANNEL_ID,
                context.getString(R.string.notif_channel_reminder_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_reminder_desc)
                enableLights(true)
                lightColor = 0xFFFF6200EE.toInt()
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                // 绕过勿扰：致命提醒不能被勿扰模式静音。
                setBypassDnd(true)
                // 静音：铃声由 App 主动控制。
                setSound(Uri.EMPTY, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
        return REMINDER_CHANNEL_ID
    }

    /**
     * 静默提醒通道（全屏提醒开启时使用）：IMPORTANCE_LOW → **不弹顶部横幅**，
     * 仅进状态栏/通知抽屉——手机视觉提醒由全屏页承担，同时手环仍能转发。
     */
    private fun quietReminderChannelId(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                QUIET_REMINDER_CHANNEL_ID,
                context.getString(R.string.notif_channel_reminder_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_reminder_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(Uri.EMPTY, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
        return QUIET_REMINDER_CHANNEL_ID
    }

    /**
     * 发送询问提醒通知（到点立即发送 1 条，并开始循环播放铃声）。
     * @param baseTime 基准时间戳：已过时长 = theoreticalTime - baseTime，与主界面"已过"同口径。
     *                 （不能用 sessionStart：手动补录过去基准时间时两者不同，会算出"已过 0分钟"。）
     * @param index 0-based，展示为第 index+1 次。
     * @param theoreticalTime 理论询问时间戳。
     */
    suspend fun showReminder(
        baseTime: Long,
        index: Int,
        theoreticalTime: Long,
        settings: Settings
    ) {
        // 通知构建 + MediaPlayer 初始化（含同步 prepare）放到后台线程，
        // 避免测试提醒 / 打开 App 重算时在主线程执行阻塞的 prepare，导致卡顿或播放失败。
        withContext(Dispatchers.IO) {
            showReminderAt(NOTIF_ID_REMINDER_BASE, baseTime, index, theoreticalTime, settings)
        }
    }

    private fun showReminderAt(
        notifId: Int,
        baseTime: Long,
        index: Int,
        theoreticalTime: Long,
        settings: Settings
    ) {
        val timeStr = TimeCalculator.formatHm(theoreticalTime)
        // 提醒时刻距离**基准时间**的已过时长（与主界面"已过"同口径），如 "已过 2小时5分"。
        val elapsedCn = TimeCalculator.formatElapsedCn(theoreticalTime - baseTime)
        val displayTitle = "已过 $elapsedCn"
        Log.d(TAG, "showReminder: index=$index time=$timeStr elapsed=$elapsedCn sound=${settings.sound} lockScreen=${settings.lockScreen}")

        // 先起铃声再弹全屏页（页面靠 isRinging 判断是否继续显示）。
        playRingtone(settings)

        if (settings.lockScreen) {
            // 全屏提醒开启：仍发通知（状态栏可见、手环可转发），但走静默低优先级
            // 通道——**不弹顶部悬浮横幅**，手机视觉提醒由全屏提醒页承担。
            wakeScreenForReminder()
            // 声音关闭时无铃可停，不弹全屏页（页面会因铃声不存在立即自关）。
            if (settings.sound) launchReminderPage(index, elapsedCn)
            postReminderNotification(
                notifId,
                quietReminderChannelId(),
                displayTitle,
                timeStr,
                NotificationCompat.PRIORITY_LOW
            )
            return
        }

        // 全屏提醒关闭：通知是唯一的视觉提醒渠道（含手环转发），高优先级横幅。
        postReminderNotification(
            notifId,
            reminderChannelId(),
            displayTitle,
            timeStr,
            NotificationCompat.PRIORITY_HIGH
        )
    }

    /**
     * 构建并发送提醒通知（通道与优先级由调用方按场景选择）。
     * 正文 [text] 不能为空：手环/手表 App 转发通知时读取 EXTRA_TEXT，
     * 正文为空会被判为"无内容"而直接不转发（手环不震动）。
     */
    private fun postReminderNotification(
        notifId: Int,
        channelId: String,
        title: String,
        text: String,
        priority: Int
    ) {
        // 点击通知正文打开 App。
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_BASE,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(priority)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .setOngoing(false) // 不能用 ongoing：手环/手表默认不转发 ongoing 通知。

        nm.notify(notifId, builder.build())
    }

    /**
     * 响铃时弹出全屏提醒页（[ReminderActivity]，覆盖显示，不挑亮/灭屏状态）。
     * 后台启动 Activity 依赖"悬浮窗权限"豁免（Android 10+）；无权限时静默失败，
     * 退化为通知 + 铃声，不影响响铃本身。
     * @param elapsedCn 已过时长文案（如 "2小时5分"），页面显示 "已过 …"。
     */
    private fun launchReminderPage(index: Int, elapsedCn: String) {
        try {
            val intent = Intent(context, ReminderActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                putExtra(ReminderActivity.EXTRA_INDEX, index)
                putExtra(ReminderActivity.EXTRA_TIME, elapsedCn)
            }
            context.startActivity(intent)
            Log.d(TAG, "launchReminderPage: index=$index elapsed=$elapsedCn")
        } catch (t: Throwable) {
            Log.e(TAG, "launchReminderPage failed", t)
        }
    }

    /**
     * 锁屏/息屏时主动点亮屏幕：系统通知（含被降级的全屏意图）不会自己亮屏，
     * 不点亮的话息屏下用户完全看不到提醒弹出（铃声照响）。
     * 用带 [PowerManager.ACQUIRE_CAUSES_WAKEUP] 的屏幕 WakeLock，15s 超时自动释放。
     */
    private fun wakeScreenForReminder() {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val locked = km.isKeyguardLocked
            val screenOff = !pm.isInteractive
            if (!locked && !screenOff) return
            @Suppress("DEPRECATION") // 屏幕型 WakeLock 虽被标记废弃，但仍是点亮屏幕的可靠手段
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "carsick:reminderWake"
            )
            wl.setReferenceCounted(false)
            wl.acquire(15_000L)
            Log.d(TAG, "wakeScreenForReminder: locked=$locked screenOff=$screenOff")
        } catch (t: Throwable) {
            Log.e(TAG, "wakeScreenForReminder failed", t)
        }
    }

    /**
     * 解析实际要播放的铃声 URI：用户自选（[Settings.ringtoneUri]）优先，
     * 否则系统默认通知音。
     */
    private fun resolveRingtoneUri(settings: Settings): Uri? {
        val custom = settings.ringtoneUri
        if (custom.isNotBlank()) {
            val u = Uri.parse(custom)
            if (u.scheme != null) return u
        }
        return RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION)
    }

    /**
     * 播放铃声（**循环**，isLooping=true），用 [MediaPlayer] 以便读取单次时长（[currentRingDurationMs]）。
     * 铃声文件短会自动循环，由调用方在"完整段数 × 单次时长"后调用 [stopAlert] 停止。
     */
    private fun playRingtone(settings: Settings) {
        if (!settings.sound) {
            Log.w(TAG, "playRingtone: sound disabled, skip")
            return
        }
        val uri = resolveRingtoneUri(settings)
        if (uri == null) {
            Log.e(TAG, "playRingtone: no ringtone URI resolved, skip")
            return
        }
        if (playViaMediaPlayer(uri)) return
        // 自选铃声播放失败（URI 失效、权限变化、进程被杀后音频会话异常等）
        // 时回退系统默认通知音，绝不静默无声。
        val fallback = RingtoneManager.getActualDefaultRingtoneUri(
            context, RingtoneManager.TYPE_NOTIFICATION
        )
        if (fallback != null && fallback != uri) {
            Log.w(TAG, "playRingtone: custom uri failed, fallback to default: $fallback")
            playViaMediaPlayer(fallback)
        } else {
            Log.e(TAG, "playRingtone: default uri also failed/unavailable")
        }
    }

    /** 用 MediaPlayer 循环播放指定铃声；成功返回 true。任何失败都有日志可查。 */
    private fun playViaMediaPlayer(uri: Uri): Boolean {
        stopAlert()
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            // 播放中途出错（音频焦点被抢、进程冻结/被杀后音频会话异常等）时自清理，
            // 避免残留的半死 MediaPlayer 阻塞之后的新响铃。
            mp.setOnErrorListener { _, _, _ ->
                Log.e(TAG, "ring onError, release player")
                runCatching { mp.release() }
                if (mediaPlayer === mp) mediaPlayer = null
                true
            }
            mp.isLooping = true
            mp.setDataSource(context, uri)
            mp.prepare()
            mp.start()
            mediaPlayer = mp
            val gen = ringGeneration.incrementAndGet()
            Log.d(TAG, "ring started: uri=$uri single=${mp.duration}ms gen=$gen")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "ring play failed: uri=$uri", t)
            runCatching { mp.release() }
            if (mediaPlayer === mp) mediaPlayer = null
            false
        }
    }

    /**
     * 停止铃声播放。在新周期开始或提醒结束时调用。
     *
     * 同时自增代次：任何一次"停止"都会让之前排定的停止定时器失配（作废），
     * 与 [stopAlertIfGeneration] 配合，杜绝旧定时器误停之后新开始的铃声。
     */
    fun stopAlert() {
        val mp = mediaPlayer
        mediaPlayer = null
        val gen = ringGeneration.incrementAndGet()
        Log.d(TAG, "stopAlert: hadPlayer=${mp != null}, gen->$gen")
        // 直接 release 即可（release 在任何状态下都安全，不先 stop 以免在非 Started 态抛 IllegalStateException）。
        mp?.let { runCatching { it.release() } }
    }

    /** 当前正在播放铃声的代次；每次新铃声开始会 +1。 */
    fun currentRingGeneration(): Long = ringGeneration.get()

    /** 当前铃声单次时长（毫秒）；无铃声在播或读取失败时返回 0。 */
    fun currentRingDurationMs(): Long {
        val d = runCatching { mediaPlayer?.duration ?: 0 }.getOrDefault(0)
        return d.coerceAtLeast(0).toLong()
    }

    /** 是否有铃声正在播放（全屏提醒页据此在铃声停止后自动关闭）。 */
    fun isRinging(): Boolean = mediaPlayer != null && runCatching {
        mediaPlayer?.isPlaying == true
    }.getOrDefault(false)

    /** 取消提醒通知并停止铃声。每个新周期开始前调用，避免旧通知堆积/持续响铃。 */
    fun cancelAllReminder() {
        stopAlert()
        nm.cancel(NOTIF_ID_REMINDER_BASE)
    }

    /**
     * 构建前台服务通知（不在本类发送，由 RecordingService 调用 startForeground）。
     * @param countdownText 倒计时文本（如 "03:25"），附加在通知正文中实时展示。
     */
    fun buildServiceNotification(
        baseTimeStr: String,
        intervalMin: Int,
        countdownText: String
    ): Notification {
        val channelId = SERVICE_CHANNEL_ID
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_BASE,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val contentText = context.getString(
            R.string.notif_service_text,
            baseTimeStr,
            intervalMin
        )
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.notif_service_title))
            .setContentText("$contentText · 下一次：$countdownText")
            .setContentIntent(openPi)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "CarsickRing"

        /** 提醒通知 ID（单条，不再连发）。 */
        const val NOTIF_ID_REMINDER_BASE = 7001
        const val NOTIF_ID_SERVICE = 7102
        private const val SERVICE_CHANNEL_ID = "service_channel"
        private const val REMINDER_CHANNEL_ID = "reminder_v4"
        private const val QUIET_REMINDER_CHANNEL_ID = "reminder_quiet_v1"

        private const val REQUEST_OPEN_BASE = 8002
    }
}
