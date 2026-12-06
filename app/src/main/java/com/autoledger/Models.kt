package com.autoledger

import org.json.JSONObject
import java.util.Locale

/** 12 个消费类别。FOOD/FUN/OTHER 枚举名与旧版一致，仅 label 变化；旧 MISC → SHOPPING。 */
enum class Cat(val label: String) {
    FOOD("餐饮"),
    TRANSPORT("交通"),
    SHOPPING("购物"),
    FUN("娱乐"),
    HOUSING("居住"),
    HEALTH("医疗"),
    EDUCATION("教育"),
    COMM("通讯"),
    CLOTHING("服饰"),
    SPORTS("运动"),
    TRAVEL("旅行"),
    OTHER("其他");

    companion object {
        /** 安全解析：未知枚举值回退到 OTHER，防止旧数据崩溃。 */
        fun safeValueOf(name: String): Cat = runCatching { valueOf(name) }.getOrElse { OTHER }
    }
}

/** 12 种消费类别对应的主题色。catColor 调用方保持统一入口。 */
fun catColor(c: Cat): androidx.compose.ui.graphics.Color = when (c) {
    Cat.FOOD -> androidx.compose.ui.graphics.Color(0xFFD9651F)
    Cat.TRANSPORT -> androidx.compose.ui.graphics.Color(0xFF2E86DE)
    Cat.SHOPPING -> androidx.compose.ui.graphics.Color(0xFF0F8E8E)
    Cat.FUN -> androidx.compose.ui.graphics.Color(0xFF6A4FF0)
    Cat.HOUSING -> androidx.compose.ui.graphics.Color(0xFFA0522D)
    Cat.HEALTH -> androidx.compose.ui.graphics.Color(0xFFE74C3C)
    Cat.EDUCATION -> androidx.compose.ui.graphics.Color(0xFF27AE60)
    Cat.COMM -> androidx.compose.ui.graphics.Color(0xFF16A085)
    Cat.CLOTHING -> androidx.compose.ui.graphics.Color(0xFFE91E63)
    Cat.SPORTS -> androidx.compose.ui.graphics.Color(0xFFF39C12)
    Cat.TRAVEL -> androidx.compose.ui.graphics.Color(0xFF2980B9)
    Cat.OTHER -> androidx.compose.ui.graphics.Color(0xFF6F7A8E)
}

data class Tx(
    val id: String,
    val ts: Long,
    val amount: Double,
    val cat: Cat,
    val label: String = ""
) {
    fun displayLabel(): String = if (cat == Cat.OTHER && label.isNotBlank()) label else cat.label

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("ts", ts).put("amount", amount)
        .put("cat", cat.name).put("label", label)

    companion object {
        fun from(o: JSONObject) = Tx(
            o.getString("id"), o.getLong("ts"), o.getDouble("amount"),
            Cat.safeValueOf(o.getString("cat")), o.optString("label")
        )
    }
}

/** 检测到、但还没记账的一笔付款。amount 为 null 表示通知里没解析出金额；cat 为 null 表示没识别出类别。 */
data class Pending(
    val id: String,
    val ts: Long,
    val source: String,
    val amount: Double?,
    val cat: Cat? = null
) {
    fun toJson(): JSONObject {
        val o = JSONObject().put("id", id).put("ts", ts).put("source", source)
        if (amount != null) o.put("amount", amount)
        if (cat != null) o.put("cat", cat.name)
        return o
    }

    companion object {
        fun from(o: JSONObject) = Pending(
            o.getString("id"), o.getLong("ts"), o.getString("source"),
            if (o.has("amount")) o.getDouble("amount") else null,
            if (o.has("cat")) Cat.safeValueOf(o.getString("cat")) else null
        )
    }
}

data class Config(
    val mode: String = "week",          // "week" | "month"
    val weekBudget: Double = 600.0,
    val monthBudget: Double = 2400.0,
    val monthTotal: Double = 3000.0,    // 本月总金额，用于 AI 每周分配
    val nick: String = "我"
)

/** 存款目标。不纳入支出统计，属于资产内部转移。 */
data class SavingGoal(
    val id: String,
    val name: String,               // 目标名称，≤20字
    val targetAmount: Double,       // 目标金额
    val currentAmount: Double,      // 已存金额
    val icon: String,               // 预设图标标识（emoji 或字符串 key）
    val color: Int,                 // 主题色（ARGB int，用于进度条）
    val deadline: Long? = null,     // 截止日期时间戳，可选
    val createdAt: Long = System.currentTimeMillis()
) {
    val remaining: Double get() = (targetAmount - currentAmount).coerceAtLeast(0.0)
    val progress: Double get() = if (targetAmount <= 0) 0.0 else (currentAmount / targetAmount).coerceIn(0.0, 1.0)
    val isCompleted: Boolean get() = currentAmount >= targetAmount

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("targetAmount", targetAmount)
        .put("currentAmount", currentAmount).put("icon", icon).put("color", color)
        .put("deadline", deadline ?: JSONObject.NULL).put("createdAt", createdAt)

    companion object {
        fun from(o: JSONObject) = SavingGoal(
            o.getString("id"), o.getString("name"), o.getDouble("targetAmount"),
            o.getDouble("currentAmount"), o.optString("icon", "🎯"), o.optInt("color", 0xFF2F54EB.toInt()),
            if (o.isNull("deadline")) null else o.getLong("deadline"),
            o.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

fun money(v: Double): String {
    val r = Math.round(Math.abs(v) * 100) / 100.0
    val s = if (r % 1.0 == 0.0) String.format(Locale.US, "%,d", r.toLong())
    else String.format(Locale.US, "%,.2f", r)
    return (if (v < 0 && r != 0.0) "-" else "") + "¥" + s
}
