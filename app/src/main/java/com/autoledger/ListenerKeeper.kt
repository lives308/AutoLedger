package com.autoledger

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat

/**
 * 让通知监听服务在被系统杀掉后重新连上。
 * 手动“关掉权限再打开”的本质，是让系统重新绑定这个服务；
 * 这里用同样的办法：把服务组件先停用再启用，并请求系统重新绑定。
 *
 * v2.3：加了并发锁和节流，守护服务的看门狗会高频调用它，避免自己把自己搞出问题。
 */
object ListenerKeeper {
    private var lastAt = 0L

    fun enabled(ctx: Context): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    }.getOrDefault(false)

    /** 是否已授权但服务没连上——就是「收不到通知」的状态 */
    fun grantedButDisconnected(ctx: Context): Boolean = enabled(ctx) && !Store.connected.value

    @Synchronized
    fun rebind(ctx: Context, force: Boolean = false) {
        if (!enabled(ctx)) return
        val now = System.currentTimeMillis()
        // 1.5 秒内重复调用直接忽略（看门狗 + 首页自动重连可能同时触发）
        if (!force && now - lastAt < 1500) return
        lastAt = now
        val cn = ComponentName(ctx, PaymentListenerService::class.java)
        try {
            val pm = ctx.packageManager
            pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        } catch (_: Exception) {
        }
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                NotificationListenerService.requestRebind(cn)
            } catch (_: Exception) {
            }
        }
    }
}

/** 开机、App 更新、快启动后，自动重连一次并拉起后台守护 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val a = i.action ?: return
        val wake = a == Intent.ACTION_BOOT_COMPLETED ||
                a == Intent.ACTION_MY_PACKAGE_REPLACED ||
                a == "android.intent.action.QUICKBOOT_POWERON" ||
                a == "com.htc.intent.action.QUICKBOOT_POWERON" ||
                a == Intent.ACTION_USER_UNLOCKED
        if (!wake) return
        runCatching { Store.init(ctx.applicationContext) }
        GuardService.ensureRunning(ctx.applicationContext)
        ListenerKeeper.rebind(ctx, force = true)
    }
}
