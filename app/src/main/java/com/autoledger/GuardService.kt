package com.autoledger

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 后台守护服务（v2.3 新增）。
 *
 * 解决的问题：v2.2 只依赖系统 NotificationListenerService。用户把 App 从最近任务里划掉、
 * 或者被系统省电策略清掉进程后，通知监听服务就不再收到微信/支付宝的通知，表现为
 * 「退出后台后检测不到付款，也没有弹窗」。
 *
 * 做法：
 *  1. 前台服务常驻（低优先级、静默通知），让进程有前台优先级，系统不再随手回收；
 *  2. 每 30 秒做一次看门狗检查：通知使用权还开着、但监听服务没连上，就自动 requestRebind；
 *  3. START_STICKY + onTaskRemoved 里补一个闹钟，被划掉后 1 秒内自己爬起来；
 *  4. 开机 / App 更新后由 BootReceiver 直接拉起。
 *
 * 说明：本应用持有 SYSTEM_ALERT_WINDOW 权限，属于 Android 12+「后台启动前台服务」的豁免场景；
 * 即便如此，启动失败（例如厂商拦截）也不会崩溃，只会把原因写进 Store.guardNote 供诊断页显示。
 */
class GuardService : Service() {

    private val h = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var lastRebindAt = 0L
    private var rebindTries = 0

    private val tick = object : Runnable {
        override fun run() {
            runCatching { watchdog() }
            h.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Store.init(applicationContext)
        startedAt = SystemClock.elapsedRealtime()
        lastRebindAt = startedAt
        startAsForeground()
        h.postDelayed(tick, INTERVAL_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 被划掉时补一个闹钟，让服务自己回来（不依赖精确闹钟权限）
        runCatching {
            val restart = Intent(applicationContext, GuardService::class.java)
            val pi = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(
                    this, 1001, restart,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    this, 1001, restart,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val am = getSystemService(AlarmManager::class.java)
            am?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + 1000,
                pi
            )
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        h.removeCallbacks(tick)
        Store.guardOn.value = false
        super.onDestroy()
    }

    /** 看门狗：通知使用权在、监听没连上 → 自动重连（递增退避，最长 60 秒一次） */
    private fun watchdog() {
        val ctx = applicationContext
        val granted = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(packageName)
        }.getOrDefault(false)
        if (!granted) {
            // 用户把通知使用权关了，重连没有意义
            rebindTries = 0
            return
        }
        if (Store.connected.value) {
            rebindTries = 0
            return
        }
        val now = SystemClock.elapsedRealtime()
        // 刚启动的十几秒里系统还在绑定，先别打扰它
        if (now - startedAt < FIRST_GRACE_MS) return
        val wait = (8_000L * (rebindTries + 1)).coerceAtMost(60_000L)
        if (now - lastRebindAt < wait) return
        lastRebindAt = now
        if (rebindTries < 30) rebindTries++
        ListenerKeeper.rebind(ctx)
        Store.guardNote.value = "第 $rebindTries 次自动重连检测服务"
    }

    private fun startAsForeground() {
        val n = buildNotification()
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NID, n, type)
            Store.guardOn.value = true
        } catch (e: Throwable) {
            // 厂商拦截或权限被拒：不崩溃，记录原因
            Store.guardOn.value = false
            Store.guardNote.value = "后台守护未启动：" + (e.message ?: e.javaClass.simpleName)
            // 必须主动停掉，否则系统会因为「起了前台服务却没 startForeground」直接崩溃
            stopSelf()
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, Notifier.CH_GUARD)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle("自动记账 · 付款检测守护中")
        .setContentText("退出后台也能识别微信、支付宝付款")
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setOngoing(true)
        .setShowWhen(false)
        .setOnlyAlertOnce(true)
        .setContentIntent(Notifier.openAppFor(this, null))
        .build()

    companion object {
        private const val NID = 7000
        private const val INTERVAL_MS = 30_000L
        private const val FIRST_GRACE_MS = 15_000L

        /** 幂等：服务已在跑时只是多一次 onStartCommand，不会重复弹通知 */
        fun ensureRunning(ctx: Context) {
            try {
                val i = Intent(ctx.applicationContext, GuardService::class.java)
                if (Build.VERSION.SDK_INT >= 26) {
                    ContextCompat.startForegroundService(ctx.applicationContext, i)
                } else {
                    ctx.applicationContext.startService(i)
                }
            } catch (_: Throwable) {
                // 后台限制导致起不来时不要影响主流程，下一次前台/开机还会再试
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.applicationContext.stopService(Intent(ctx.applicationContext, GuardService::class.java)) }
        }
    }
}
