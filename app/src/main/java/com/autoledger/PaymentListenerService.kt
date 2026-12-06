package com.autoledger

import android.app.Notification
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通知使用权服务：系统把每条通知交给它，我们只看微信和支付宝的，
 * 其余一律在第一行丢弃，不读取、不保存、不上传。
 *
 * v2.0 保持现有架构（系统级 NotificationListenerService = 目标方案），不改为前台常驻服务。
 * 解析结果新增类别字段 cat，供 UI 预填。
 */
class PaymentListenerService : NotificationListenerService() {

    private val recent = HashMap<String, Long>()

    private val debuggable: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onListenerConnected() {
        super.onListenerConnected()
        Store.init(applicationContext)
        Store.connected.value = true
        Store.guardNote.value = ""
        // v2.3：服务一连上就把后台守护拉起来，避免 App 被划掉后再也收不到通知
        GuardService.ensureRunning(applicationContext)
        // 顺手把之前没关掉的弹窗拦截提示清掉
        Notifier.cancelOverlayBlocked(applicationContext)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Store.connected.value = false
        // 被系统断开后请求重新绑定
        try {
            requestRebind(ComponentName(this, PaymentListenerService::class.java))
        } catch (_: Exception) {
        }
        // v2.3：断开时顺手确认守护还在，交给守护服务的看门狗继续重连
        GuardService.ensureRunning(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in PaymentParser.watched) return
        Store.init(applicationContext)
        val n = sbn.notification ?: return

        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)
        val text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT)
        val isSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        val r = if (isSummary) null else PaymentParser.parse(sbn.packageName, title, text)

        // 诊断模式：把原文临时显示在"我的"页；调试包同时输出到 logcat。正式使用请关闭。
        if (Store.diagOn.value || debuggable) {
            val tag = if (sbn.packageName == PaymentParser.WECHAT) "微信" else "支付宝"
            val verdict = when {
                isSummary -> "忽略（分组摘要）"
                r == null -> "未命中规则"
                else -> "识别为付款 " + (r.amount?.let { money(it) } ?: "金额未识别") +
                        (r.cat?.let { "｜类别 ${it.label}" } ?: "｜类别未识别")
            }
            val line = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date()) + " $tag｜$title｜$text → $verdict"
            if (Store.diagOn.value) Store.addDiag(line)
            if (debuggable) Log.d("AutoLedger", line)
        }

        if (r == null) return

        // 同一笔付款可能连发多条通知，2 分钟内相同内容只处理一次
        val key = "${sbn.packageName}|${r.amount}|$title|$text"
        synchronized(recent) {
            val now = System.currentTimeMillis()
            recent.entries.removeAll { now - it.value > 120_000 }
            if (recent.containsKey(key)) return
            recent[key] = now
        }

        // v2.0：带上解析出的类别（可能为 null）
        val p = Pending(Store.newId(), System.currentTimeMillis(), r.source, r.amount, r.cat)
        Store.addPending(p)
        Notifier.postPending(applicationContext, p)
        // v2.3：说明这条通知是系统在后台冷启动进程送来的，此时进程很脆弱，先把守护挂上
        if (!Store.guardOn.value) GuardService.ensureRunning(applicationContext)
        OverlayEntry.show(applicationContext, p)
    }
}
