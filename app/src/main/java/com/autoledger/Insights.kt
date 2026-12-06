package com.autoledger

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 分析与每周分配。当前是本机规则计算，不联网。
 * 接 AI 模型时，只把 summary() 的分类汇总发出去，不要发商户、账号和具体时间。
 *
 * v2.0 变更：
 *  - 新增按日明细查询 txForDay（供统计页日明细弹窗使用）
 *  - Cat 枚举适配 12 类
 *  - 省钱建议适配 12 类
 */
object Insights {
    data class Item(val tag: String, val head: String, val body: String)
    data class Result(val insights: List<Item>, val tips: List<Item>, val save: Double)
    data class Week(val label: String, val amount: Double, val spent: Double, val current: Boolean)
    data class Alloc(val weeks: List<Week>, val reserve: Double)

    private const val DAY_MS = 86_400_000L

    fun dayStart(ago: Int): Long =
        LocalDate.now().minusDays(ago.toLong()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun sum(tx: List<Tx>, a: Long, b: Long): Double = tx.filter { it.ts in a until b }.sumOf { it.amount }

    fun daySum(tx: List<Tx>, ago: Int): Double = sum(tx, dayStart(ago), dayStart(ago - 1))

    /** 返回某日的全部支出记录，按时间倒序。ago=0 是今天，1 是昨天，以此类推。 */
    fun txForDay(tx: List<Tx>, ago: Int): List<Tx> {
        val a = dayStart(ago)
        val b = dayStart(ago - 1)
        return tx.filter { it.ts in a until b }.sortedByDescending { it.ts }
    }

    fun summary(tx: List<Tx>): Map<Cat, Double> {
        val recent = tx.filter { it.ts >= dayStart(13) }
        return Cat.values().associateWith { c -> recent.filter { it.cat == c }.sumOf { it.amount } }
    }

    fun analyze(tx: List<Tx>, cfg: Config): Result {
        val b = Budget.info(cfg, tx)
        val last7 = (0..6).sumOf { daySum(tx, it) }
        val prev7 = (7..13).sumOf { daySum(tx, it) }
        val by = summary(tx)
        val total14 = by.values.sum().coerceAtLeast(1.0)
        var wk = 0.0; var wkn = 0; var we = 0.0; var wen = 0
        for (i in 0..13) {
            val d = LocalDate.now().minusDays(i.toLong()).dayOfWeek
            val v = daySum(tx, i)
            if (d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY) { we += v; wen++ } else { wk += v; wkn++ }
        }
        val wkAvg = if (wkn > 0) wk / wkn else 0.0
        val weAvg = if (wen > 0) we / wen else 0.0
        val daily = last7 / 7
        val left = ((b.end - dayStart(0)) / DAY_MS).toInt().minus(1).coerceAtLeast(0)
        val proj = b.spent + daily * left
        val label = if (b.mode == "week") "本周" else "本月"

        val ins = mutableListOf<Item>()
        if (tx.isEmpty()) {
            return Result(listOf(Item("提示", "还没有记录", "完成几笔记账后，这里会给出分析。")), emptyList(), 0.0)
        }
        val delta = if (prev7 > 0) (last7 - prev7) / prev7 else 0.0
        ins += Item(
            if (delta > 0) "留意" else "不错", "近7天花了 ${money(last7)}",
            (if (prev7 > 0) "比前7天${if (delta > 0) "多" else "少"} ${abs((delta * 100).roundToInt())}%，" else "") +
                "日均 ${money(daily.roundToInt().toDouble())}。"
        )
        val top = by.entries.maxByOrNull { it.value }!!
        ins += Item("结构", "${top.key.label}占 ${(top.value / total14 * 100).roundToInt()}%", "近14天${top.key.label}共 ${money(top.value)}，是最大的一项支出。")
        ins += Item(
            if (weAvg > wkAvg * 1.2) "留意" else "节奏",
            if (weAvg > wkAvg) "周末比工作日花得多" else "工作日花得更多",
            "工作日日均 ${money(wkAvg.roundToInt().toDouble())}，周末日均 ${money(weAvg.roundToInt().toDouble())}。"
        )
        ins += Item(
            if (proj > b.budget) "留意" else "不错",
            if (proj > b.budget) "按当前节奏会超支" else "预算节奏正常",
            "${label}预计花 ${money(proj.roundToInt().toDouble())}，预算 ${money(b.budget)}。"
        )

        val tips = mutableListOf<Item>()
        var save = 0.0
        val foodN = tx.count { it.ts >= dayStart(13) && it.cat == Cat.FOOD }
        val food = by[Cat.FOOD] ?: 0.0
        if (food > 0 && foodN > 0) {
            val avg = food / foodN
            val s = (avg * 0.6 * 8).roundToInt().toDouble()
            tips += Item("省 ${money(s)}", "每周自带 2 次午餐", "外食均价约 ${money(avg.roundToInt().toDouble())}，自带成本按四成算。")
            save += s
        }
        val fun_ = by[Cat.FUN] ?: 0.0
        if (fun_ > 0) {
            val s = (fun_ / 2 * 0.2 * 4).roundToInt().toDouble()
            tips += Item("省 ${money(s)}", "给娱乐设每周上限 ${money((fun_ / 2 * 0.8).roundToInt().toDouble())}", "近14天娱乐共 ${money(fun_)}，上限比现有水平低两成。")
            save += s
        }
        val shop = by[Cat.SHOPPING] ?: 0.0
        if (shop > 0) {
            val s = (shop / 2 * 0.15 * 4).roundToInt().toDouble()
            tips += Item("省 ${money(s)}", "购物合并成每周一次采购", "近14天购物共 ${money(shop)}，集中下单更容易控制冲动消费。")
            save += s
        }
        val travel = by[Cat.TRAVEL] ?: 0.0
        if (travel > 0) {
            val s = (travel * 0.2).roundToInt().toDouble()
            tips += Item("省 ${money(s)}", "错峰出行或选公共交通替代", "近14天旅行/出行共 ${money(travel)}，提前规划通常能省 20% 左右。")
            save += s
        }
        return Result(ins, tips, save)
    }

    fun allocate(tx: List<Tx>, cfg: Config): Alloc {
        val total = cfg.monthTotal
        val now = LocalDate.now()
        val dim = now.lengthOfMonth()
        val reserve = (total * 0.1 / 10).roundToInt() * 10.0
        val pool = total - reserve
        val chunks = listOf(1 to 7, 8 to 14, 15 to 21, 22 to dim)
        val wt = listOf(1.1, 1.0, 0.95, 0.95)
        val ws = chunks.mapIndexed { i, c -> wt[i] * (c.second - c.first + 1) }
        val sw = ws.sum()
        val amts = ws.map { (pool * it / sw / 10).roundToInt() * 10.0 }.toMutableList()
        amts[3] = pool - amts[0] - amts[1] - amts[2]
        val zone = ZoneId.systemDefault()
        val weeks = chunks.mapIndexed { i, c ->
            val a = now.withDayOfMonth(c.first).atStartOfDay(zone).toInstant().toEpochMilli()
            val e = now.withDayOfMonth(c.second).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            Week("第${i + 1}周 ${c.first}–${c.second}日", amts[i], sum(tx, a, e), now.dayOfMonth in c.first..c.second)
        }
        return Alloc(weeks, reserve)
    }
}
