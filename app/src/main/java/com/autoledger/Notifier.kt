package com.autoledger

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput

/**
 * 系统通知栏里的"待记录"卡片。
 *
 * v2.0 变更：
 *  - 去掉 .setOngoing(true)，允许滑动清除（清除 ≠ 删除待记录）
 *  - 新增「忽略」按钮：点击后通知 + 首页待记录条目同步删除
 *  - 快捷类别按钮 3 个保留（餐饮/交通/购物，最高频）
 */
object Notifier {
    const val CH_PENDING = "pending"
    const val CH_ALERT = "alert"
    /** v2.3：后台守护服务的常驻低优先级通知 */
    const val CH_GUARD = "guard"
    const val ACT_AMOUNT = "com.autoledger.ACT_AMOUNT"
    const val ACT_CAT = "com.autoledger.ACT_CAT"
    const val ACT_IGNORE = "com.autoledger.ACT_IGNORE"
    const val KEY_AMOUNT = "amount"
    const val EXTRA_ID = "pending_id"
    const val EXTRA_CAT = "cat"

    fun nid(id: String): Int = id.hashCode()

    fun init(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_PENDING, "待记录的付款", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "检测到付款后提醒你输入金额" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "预算提醒", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "预算用到 80% 或超支时提醒" }
        )
        // v2.3：守护服务的静默常驻通知，不响不震不亮屏
        nm.createNotificationChannel(
            NotificationChannel(CH_GUARD, "后台守护", NotificationManager.IMPORTANCE_MIN)
                .apply {
                    description = "让付款检测在退出后台后仍能工作"
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                }
        )
    }

    /** 供守护服务等场景复用：打开 App 主界面 */
    fun openAppFor(ctx: Context, id: String?): PendingIntent = openApp(ctx, id)

    private fun mutableFlag(): Int = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0

    private fun openApp(ctx: Context, id: String?): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (id != null) i.putExtra(EXTRA_ID, id)
        return PendingIntent.getActivity(
            ctx, if (id != null) nid(id) else 1, i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    @SuppressLint("MissingPermission")
    fun postPending(ctx: Context, p: Pending, hint: String? = null) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val id = nid(p.id)
        val amount = p.amount

        val b = NotificationCompat.Builder(ctx, CH_PENDING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(p.source + "付款待记录")
            .setContentText(
                hint ?: if (amount != null) "${money(amount)} · 选类别完成记账，其他请点开"
                else "在通知里输入金额即可记账"
            )
            // v2.0：去掉常驻标记，允许滑动清除（滑动清除不删除待记录）
            .setOngoing(false)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setWhen(p.ts)
            .setShowWhen(true)
            .setContentIntent(openApp(ctx, p.id))

        if (amount == null) {
            // 没金额 → 输入金额 + 忽略
            val ri = RemoteInput.Builder(KEY_AMOUNT).setLabel("本次支付金额，如 35.5").build()
            val pi = PendingIntent.getBroadcast(
                ctx, id,
                Intent(ctx, NotifActionReceiver::class.java).setAction(ACT_AMOUNT).putExtra(EXTRA_ID, p.id),
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag()
            )
            b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_stat, "输入金额", pi).addRemoteInput(ri).build())
        } else {
            // 有金额 → 3 个快捷类别按钮（最高频：餐饮/交通/购物）
            listOf(Cat.FOOD, Cat.TRANSPORT, Cat.SHOPPING).forEach { c ->
                val pi = PendingIntent.getBroadcast(
                    ctx, id + 31 * (c.ordinal + 1),
                    Intent(ctx, NotifActionReceiver::class.java).setAction(ACT_CAT)
                        .putExtra(EXTRA_ID, p.id).putExtra(EXTRA_CAT, c.name),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_stat, c.label, pi).build())
            }
        }

        // 忽略按钮（删除该待记录）
        val ignorePi = PendingIntent.getBroadcast(
            ctx, id + 9999,
            Intent(ctx, NotifActionReceiver::class.java).setAction(ACT_IGNORE).putExtra(EXTRA_ID, p.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_stat, "忽略", ignorePi).build())

        nm.notify(id, b.build())
    }

    @SuppressLint("MissingPermission")
    fun postAlert(ctx: Context, title: String, text: String) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp(ctx, null))
            .build()
        nm.notify(7001, n)
    }

    fun cancel(ctx: Context, pendingId: String) {
        NotificationManagerCompat.from(ctx).cancel(nid(pendingId))
    }

    /**
     * v2.3：后台弹窗加不上（没给悬浮窗权限、或被厂商「后台弹出界面」策略拦掉）时的兜底提醒。
     * 只提示一次，点一下直接跳到悬浮窗设置页。
     */
    @SuppressLint("MissingPermission")
    fun postOverlayBlocked(ctx: Context, reason: String?) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val settings = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            .setData(android.net.Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            ctx, 9001, settings,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("记账弹窗被系统拦住了")
            .setContentText("这笔付款已记到待记录，点这里允许「显示在其他应用上层 / 后台弹出界面」")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "这笔付款已记到待记录里，不会丢。" +
                            (reason?.let { "\n原因：$it" } ?: "") +
                            "\n点这里给「自动记账」开启悬浮窗权限；小米/OPPO/vivo 还需在权限页允许「后台弹出界面」。"
                )
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .build()
        nm.notify(7002, n)
    }

    fun cancelOverlayBlocked(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancel(7002)
    }
}
