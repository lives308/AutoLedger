package com.autoledger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** 处理通知栏里的"输入金额"、"选类别"和"忽略"操作 */
class NotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Store.init(ctx)
        val id = i.getStringExtra(Notifier.EXTRA_ID) ?: return
        val p = Store.pendingById(id)
        if (p == null) {
            Notifier.cancel(ctx, id)
            return
        }
        when (i.action) {
            Notifier.ACT_AMOUNT -> {
                val raw = RemoteInput.getResultsFromIntent(i)
                    ?.getCharSequence(Notifier.KEY_AMOUNT)?.toString()
                    ?.replace(Regex("[^0-9.]"), "")
                val v = raw?.toDoubleOrNull()
                if (v == null || v <= 0 || v > 9_999_999) {
                    Notifier.postPending(ctx, p, "没识别到金额，请重新输入")
                    return
                }
                val np = Store.setAmount(id, v) ?: return
                Notifier.postPending(ctx, np)
            }
            Notifier.ACT_CAT -> {
                val cat = runCatching { Cat.safeValueOf(i.getStringExtra(Notifier.EXTRA_CAT) ?: "") }.getOrNull() ?: return
                Recorder.record(ctx, id, null, cat, "")
            }
            Notifier.ACT_IGNORE -> {
                // 忽略 = 删除该笔待记录
                Store.removePending(id)
                Notifier.cancel(ctx, id)
            }
        }
    }
}

/** 记账的唯一入口：通知栏和 App 内都走这里，保证预算检查一致 */
object Recorder {
    fun record(ctx: Context, id: String, amount: Double?, cat: Cat, label: String): Tx? {
        Store.init(ctx)
        val before = Budget.info(Store.config.value, Store.tx.value)
        val t = Store.record(id, amount, cat, label) ?: return null
        Notifier.cancel(ctx, id)
        val after = Budget.info(Store.config.value, Store.tx.value)
        Budget.alert(ctx, before, after)
        return t
    }
}
