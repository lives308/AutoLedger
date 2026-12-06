package com.autoledger

/**
 * 判断一条通知是不是"我付了钱"，并尽量取出金额和消费类别。
 *
 * v2.0 变更：
 *  - 金额提取规则扩充（实付/支付金额/消费金额等格式）
 *  - 新增类别关键词匹配（12 类），未命中留空
 *  - 关键词支持通过 GitHub 在线更新下发（catKeywords 字段）
 */
object PaymentParser {
    const val WECHAT = "com.tencent.mm"
    const val ALIPAY = "com.eg.android.AlipayGphone"

    val watched = setOf(WECHAT, ALIPAY)

    /** 解析结果：来源 + 金额 + 类别（可能为 null） */
    data class Result(val source: String, val amount: Double?, val cat: Cat? = null)

    /** 出现这些词，认为是一笔支出 */
    @Volatile private var PAID = listOf(
        "支付成功", "付款成功", "已支付", "支付凭证", "成功支付", "成功付款",
        "交易成功", "的支出", "实付", "消费成功", "扣费成功", "自动扣款", "完成支付",
        "支付完成", "扣款成功", "扫码支付", "付款凭证"
    )

    /** 出现这些词，说明是收入、红包、退款或验证码，直接忽略 */
    // 注意不能写单独的"红包"：支付宝的支出通知末尾常带"领红包"的促销语
    @Volatile private var SKIP = listOf(
        "收到红包", "红包到账", "给你发了", "退款", "向你转账", "转账给你",
        "收款到账", "已收款", "的收入", "验证码", "还款", "到账", "入账", "提现"
    )

    /** 类别关键词映射（内置初始规则，可通过 GitHub 更新覆盖） */
    @Volatile private var CAT_KEYWORDS: Map<Cat, List<String>> = mapOf(
        Cat.FOOD to listOf(
            "美团", "饿了么", "外卖", "麦当劳", "肯德基", "星巴克", "瑞幸",
            "餐厅", "饭店", "食堂", "餐饮", "奶茶", "咖啡", "快餐", "小吃",
            "便利店", "超市", "盒马", "叮咚买菜", "朴朴", "每日优鲜", "美食",
            "华莱士", "德克士", "必胜客", "海底捞", "喜茶", "奈雪", "蜜雪冰城"
        ),
        Cat.TRANSPORT to listOf(
            "滴滴", "地铁", "公交", "12306", "高铁", "打车", "出行", "高德",
            "曹操", "T3", "哈啰", "青桔", "美团单车", "共享单车", "摩拜",
            "火车票", "机票", "航班", "航空", "打车出行", "拼车", "顺风车"
        ),
        Cat.SHOPPING to listOf(
            "淘宝", "天猫", "京东", "拼多多", "唯品会", "苏宁", "当当",
            "购物", "下单", "商城", "旗舰店", "专营店", "网购", "电商",
            "名创优品", "无印良品", "优衣库", "宜家", "屈臣氏", "万宁"
        ),
        Cat.FUN to listOf(
            "电影", "游戏", "KTV", "演出", "演唱会", "门票", "游乐",
            "视频会员", "音乐会员", "爱奇艺", "腾讯视频", "优酷", "B站",
            "哔哩哔哩", "Steam", "Netflix", "剧本杀", "密室", "桌游"
        ),
        Cat.HOUSING to listOf(
            "房租", "租金", "物业", "水电", "电费", "水费", "燃气", "天然气",
            "宽带", "网费", "装修", "家具", "家电", "维修"
        ),
        Cat.HEALTH to listOf(
            "医院", "挂号", "药品", "药店", "大药房", "体检", "牙科", "眼科",
            "医疗", "看病", "诊查", "手术", "理疗", "医保"
        ),
        Cat.EDUCATION to listOf(
            "课程", "培训", "学费", "书本", "教材", "网课", "考研", "考公",
            "英语", "学习", "知识付费", "得到", "极客时间", "喜马拉雅",
            "图书", "书店"
        ),
        Cat.COMM to listOf(
            "话费", "充值", "流量包", "中国移动", "中国联通", "中国电信",
            "手机费", "通讯"
        ),
        Cat.CLOTHING to listOf(
            "衣服", "服装", "鞋", "包包", "化妆品", "护肤", "美妆",
            "淘宝服饰", "京东服饰", "优衣库", "ZARA", "H&M", "耐克", "阿迪"
        ),
        Cat.SPORTS to listOf(
            "健身", "运动", "跑步", "瑜伽", "健身房", "私教", "游泳",
            "羽毛球", "乒乓球", "篮球", "足球", "装备", "Keep"
        ),
        Cat.TRAVEL to listOf(
            "酒店", "住宿", "民宿", "景点", "门票", "旅游", "旅行",
            "携程", "飞猪", "去哪儿", "同程", "途家", "Airbnb", "景区"
        )
        // OTHER 不配置关键词，未命中的默认就是 null（留空）
    )

    private val AMOUNT = Regex(
        """(?:[¥￥]\s*|人民币\s*)(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)|(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)\s*元"""
    )

    /** 金额兜底：从"实付/支付金额/消费金额/合计/共计/金额"等标签后提取 */
    private val LABELED = Regex(
        """(?:实付|支付金额|消费金额|合计|共计|金额|应付|付款金额|交易金额)[:：]?\s*[¥￥]?\s*(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)"""
    )

    /** 用服务器/规则下发的规则替换内置规则（由 Api 校验后调用） */
    fun apply(paid: List<String>, skip: List<String>) {
        if (paid.isNotEmpty()) PAID = paid
        if (skip.isNotEmpty()) SKIP = skip
    }

    /** 应用类别关键词规则（来自 GitHub parser.json 的 catKeywords） */
    fun applyCatKeywords(keywords: Map<Cat, List<String>>) {
        if (keywords.isNotEmpty()) CAT_KEYWORDS = keywords
    }

    /** 通知文案中匹配消费类别。匹配不上返回 null。 */
    fun matchCat(text: String): Cat? {
        if (text.isBlank()) return null
        // 按类别顺序遍历，找到第一个命中的就返回
        for ((cat, kws) in CAT_KEYWORDS) {
            if (kws.any { text.contains(it, ignoreCase = true) }) return cat
        }
        return null
    }

    fun parse(pkg: String, title: CharSequence?, text: CharSequence?): Result? {
        if (pkg !in watched) return null
        val all = ((title?.toString() ?: "") + " " + (text?.toString() ?: "")).trim()
        if (all.isEmpty()) return null
        if (SKIP.any { all.contains(it) }) return null
        if (PAID.none { all.contains(it) }) return null

        val m = AMOUNT.find(all)
        val raw = m?.groupValues?.get(1)?.ifEmpty { null }
            ?: m?.groupValues?.get(2)?.ifEmpty { null }
            ?: LABELED.find(all)?.groupValues?.get(1)
        // P1-5 修复：金额加上界（与手动输入校验一致），防止银行卡号等大数被误匹配
        val amount = raw?.replace(",", "")?.toDoubleOrNull()
            ?.takeIf { it > 0 && it <= 9_999_999 }

        // 智能识别类别
        val cat = matchCat(all)

        return Result(if (pkg == WECHAT) "微信支付" else "支付宝", amount, cat)
    }
}
