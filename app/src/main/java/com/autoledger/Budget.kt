package com.autoledger

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

object Budget {
    data class Info(val mode: String, val budget: Double, val spent: Double, val start: Long, val end: Long) {
        /** 剩余额度，超支时为负数 */
        val rem: Double get() = budget - spent
        val pct: Double get() = if (budget > 0) spent / budget else 0.0
    }

    fun info(cfg: Config, tx: List<Tx>): Info {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val first: LocalDate
        val next: LocalDate
        if (cfg.mode == "week") {
            first = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            next = first.plusDays(7)
        } else {
            first = today.withDayOfMonth(1)
            next = first.plusMonths(1)
        }
        val st = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val en = next.atStartOfDay(zone).toInstant().toEpochMilli()
        val budget = if (cfg.mode == "week") cfg.weekBudget else cfg.monthBudget
        return Info(cfg.mode, budget, tx.filter { it.ts in st until en }.sumOf { it.amount }, st, en)
    }

    private val LINES = listOf(
        "钱包正在角落里默默流泪" to "你不是在花钱，你是在给商家发年终奖。",
        "恭喜解锁成就：月底吃土预备役" to "再这样下去，下个月的主食是西北风配空气。",
        "你的预算说：我已死，有事烧纸" to "上一秒还在计划存钱，下一秒已经下单，真是行动派。",
        "余额已经比你的发际线还危险" to "银行卡看了都想报警，建议把手从付款键上拿开。",
        "消费界的劳模就是你" to "这个月的辛苦钱，全替别人的老板还了房贷。"
    )

    fun randomLine(): Pair<String, String> = LINES.random()

    /** 记账后的预算检查：用到 80% 提醒一次；超支则每笔都警告，且照常记录 */
    fun alert(ctx: Context, before: Info, after: Info) {
        val label = if (after.mode == "week") "本周" else "本月"
        if (after.rem < 0) {
            val l = randomLine()
            Store.overAlert.value = after.rem
            Notifier.postAlert(ctx, "预算超支警告 ${money(after.rem)}", l.first + "。" + l.second)
        } else if (after.pct >= 0.8 && before.pct < 0.8) {
            Notifier.postAlert(ctx, "${label}预算已用 ${(after.pct * 100).toInt()}%", "还剩 ${money(after.rem)}，接下来悠着点。")
        }
    }
}
