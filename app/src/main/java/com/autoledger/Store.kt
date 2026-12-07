package com.autoledger

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 本机存储。数据只保存在手机里，不上传。
 *
 * v2.0 变更：
 *  - Cat 枚举从 4 类扩展为 12 类，旧数据自动迁移
 *  - 新增存款目标 SavingGoal
 *  - 新增 AI 配置（Key 用 EncryptedSharedPreferences 加密）
 *  - 新增 GitHub 规则更新源配置
 *  - 移除排行榜相关状态（rankCode / hideAmounts）
 *  - serverUrl / serverPin 字段保留（内部复用 HTTP 基础设施），但无 UI 入口
 */
object Store {
    private var sp: SharedPreferences? = null
    private var secureSp: SharedPreferences? = null  // 存 API Key 等敏感字段

    val tx = MutableStateFlow<List<Tx>>(emptyList())
    val pending = MutableStateFlow<List<Pending>>(emptyList())
    val config = MutableStateFlow(Config())
    /** 超支后记录的剩余额度（负数），界面据此弹出警告框 */
    val overAlert = MutableStateFlow<Double?>(null)

    /** 通知监听服务是否已被系统连接（授权了但没连接，说明被系统或省电策略拦了） */
    val connected = MutableStateFlow(false)
    /** v2.3：后台守护服务是否在运行 */
    val guardOn = MutableStateFlow(false)
    /** v2.3：守护/弹窗的最近一次状态说明，用于「我的 → 检测诊断」显示 */
    val guardNote = MutableStateFlow("")
    /** 诊断模式：把微信/支付宝收到的通知原文临时显示在“我的”页，只存在内存里，最多 20 条 */
    val diagOn = MutableStateFlow(false)
    val diag = MutableStateFlow<List<String>>(emptyList())

    /** 付款后是否在屏幕顶部弹出记账窗口（需要“显示在其他应用上层”权限） */
    val popupOn = MutableStateFlow(true)

    /** 服务器地址（保留字段，供内部 HTTP 基础设施复用；v2.0 不再对外暴露填写入口） */
    val serverUrl = MutableStateFlow("")
    /** 自签名证书的 SHA-256 指纹（64 位小写十六进制）。保留字段。 */
    val serverPin = MutableStateFlow("")

    fun normPin(p: String): String = p.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }

    fun setServerPin(p: String) {
        val n = normPin(p)
        serverPin.value = n
        sp?.edit()?.putString("pin", n)?.apply()
    }

    fun setServer(url: String) {
        serverUrl.value = url
        sp?.edit()?.putString("server", url)?.apply()
    }

    // ---------- AI 配置 ----------

    val aiBaseUrl = MutableStateFlow("")
    val aiModel = MutableStateFlow("")
    /** AI Key 是否以加密方式存储（true=EncryptedSharedPreferences，false=降级为明文 SP） */
    val aiKeyEncrypted = MutableStateFlow(true)

    fun setAiBaseUrl(url: String) {
        aiBaseUrl.value = url.trim()
        sp?.edit()?.putString("aiBaseUrl", aiBaseUrl.value)?.apply()
    }

    fun setAiModel(model: String) {
        aiModel.value = model.trim()
        sp?.edit()?.putString("aiModel", aiModel.value)?.apply()
    }

    /** 从加密存储读取 API Key */
    fun getAiApiKey(): String? = secureSp?.getString("aiApiKey", null)?.takeIf { it.isNotEmpty() }

    /** 写入加密存储的 API Key；空字符串即清除 */
    fun setAiApiKey(key: String) {
        val k = key.trim()
        secureSp?.edit()?.putString("aiApiKey", k)?.apply()
    }

    /** 快捷判断：AI 直连配置是否有效（三项都非空） */
    fun aiConfigured(): Boolean =
        aiBaseUrl.value.isNotBlank() && !getAiApiKey().isNullOrBlank() && aiModel.value.isNotBlank()

    // ---------- GitHub 规则更新源 ----------

    /**
     * v2.4：官方规则源已内置，用户不用再手填。
     * v2.4.1：主源改回 GitHub raw（零缓存，改完立刻生效），jsDelivr 两个域名做兜底
     *       —— jsDelivr 对分支引用有最长 12 小时缓存，仓库刚从私有转公开时可能还回旧 404。
     * 仓库：https://github.com/lives308/AutoLedger
     */
    const val OFFICIAL_PARSER_URL = "https://raw.githubusercontent.com/lives308/AutoLedger/main/parser.json"
    const val OFFICIAL_PARSER_URL_CDN = "https://cdn.jsdelivr.net/gh/lives308/AutoLedger@main/parser.json"
    const val OFFICIAL_PARSER_URL_CDN2 = "https://fastly.jsdelivr.net/gh/lives308/AutoLedger@main/parser.json"

    /** 所有官方通道（主源在第一位） */
    val OFFICIAL_PARSER_URLS: List<String> = listOf(
        OFFICIAL_PARSER_URL, OFFICIAL_PARSER_URL_CDN, OFFICIAL_PARSER_URL_CDN2
    )

    fun isOfficialParserUrl(u: String): Boolean = OFFICIAL_PARSER_URLS.contains(u.trim())

    val githubParserUrl = MutableStateFlow(OFFICIAL_PARSER_URL)
    val parserVersion = MutableStateFlow(0)
    /** 规则文件期望的 SHA-256 哈希（64 位小写十六进制），配置后每次更新都会校验，不匹配则拒绝应用。 */
    val parserExpectedSha256 = MutableStateFlow("")

    fun setGithubParserUrl(url: String) {
        githubParserUrl.value = url.trim().ifBlank { OFFICIAL_PARSER_URL }
        sp?.edit()?.putString("githubParserUrl", githubParserUrl.value)?.apply()
    }

    /** 恢复成内置官方规则源 */
    fun resetGithubParserUrl() {
        setGithubParserUrl(OFFICIAL_PARSER_URL)
        setParserVersion(0)
    }

    fun setParserVersion(v: Int) {
        parserVersion.value = v
        sp?.edit()?.putInt("parserVersion", v)?.apply()
    }

    fun setParserExpectedSha256(hash: String) {
        val h = hash.trim().lowercase()
        parserExpectedSha256.value = h
        sp?.edit()?.putString("parserExpectedSha256", h)?.apply()
    }

    // ---------- 存款目标 ----------

    val savingGoals = MutableStateFlow<List<SavingGoal>>(emptyList())

    fun addSavingGoal(g: SavingGoal) {
        savingGoals.value = savingGoals.value + g
        saveSavingGoals()
    }

    fun updateSavingGoal(id: String, updater: (SavingGoal) -> SavingGoal) {
        savingGoals.value = savingGoals.value.map { if (it.id == id) updater(it) else it }
        saveSavingGoals()
    }

    fun deleteSavingGoal(id: String) {
        savingGoals.value = savingGoals.value.filter { it.id != id }
        saveSavingGoals()
    }

    fun deposit(id: String, amount: Double) {
        if (amount <= 0) return
        updateSavingGoal(id) { it.copy(currentAmount = it.currentAmount + amount) }
    }

    fun withdraw(id: String, amount: Double) {
        if (amount <= 0) return
        updateSavingGoal(id) { it.copy(currentAmount = (it.currentAmount - amount).coerceAtLeast(0.0)) }
    }

    private fun saveSavingGoals() {
        val e = sp?.edit() ?: return
        e.putString("savingGoals", JSONArray(savingGoals.value.map { it.toJson() }).toString())
        e.apply()
    }

    // ---------- 识别规则缓存 ----------

    fun parserCache(): String? = sp?.getString("parserCfg", null)
    fun saveParserCache(j: String) { sp?.edit()?.putString("parserCfg", j)?.apply() }

    fun setPopup(on: Boolean) {
        popupOn.value = on
        sp?.edit()?.putBoolean("popup", on)?.apply()
    }

    fun setDiag(on: Boolean) {
        diagOn.value = on
        sp?.edit()?.putBoolean("diag", on)?.apply()
        if (!on) diag.value = emptyList()
    }

    fun addDiag(line: String) {
        diag.value = (listOf(line) + diag.value).take(20)
    }

    /** 本机随机令牌，v2.0 仍保留（供未来多设备/云同步使用），但不再用于排行榜。 */
    @Synchronized
    fun token(): String {
        val s = sp ?: return ""
        s.getString("token", null)?.let { return it }
        val b = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }.also { s.edit().putString("token", it).apply() }
    }

    @Synchronized
    fun init(ctx: Context) {
        if (sp != null) return
        val appCtx = ctx.applicationContext
        val s = appCtx.getSharedPreferences("ledger", Context.MODE_PRIVATE)
        sp = s

        // 初始化加密存储（失败时退化为普通 SP，不崩溃，但标记降级状态让 UI 警告用户）
        secureSp = try {
            val spec = KeyGenParameterSpec.Builder(
                "_androidx_security_master_key_",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            val masterKey = MasterKey.Builder(appCtx).setKeyGenParameterSpec(spec).build()
            EncryptedSharedPreferences.create(
                appCtx, "ledger_secure", masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            // 降级：普通 SP（安全性降低，但不影响功能）
            aiKeyEncrypted.value = false
            appCtx.getSharedPreferences("ledger_secure_fallback", Context.MODE_PRIVATE)
        }

        diagOn.value = s.getBoolean("diag", false)
        popupOn.value = s.getBoolean("popup", true)
        serverUrl.value = s.getString("server", "") ?: ""
        serverPin.value = s.getString("pin", "") ?: ""
        aiBaseUrl.value = s.getString("aiBaseUrl", "") ?: ""
        aiModel.value = s.getString("aiModel", "") ?: ""
        githubParserUrl.value = (s.getString("githubParserUrl", "") ?: "").ifBlank { OFFICIAL_PARSER_URL }
        parserVersion.value = s.getInt("parserVersion", 0)
        parserExpectedSha256.value = s.getString("parserExpectedSha256", "") ?: ""

        try {
            val a = JSONArray(s.getString("tx", "[]"))
            tx.value = (0 until a.length()).map { Tx.from(a.getJSONObject(it)) }.sortedByDescending { it.ts }
            val p = JSONArray(s.getString("pending", "[]"))
            pending.value = (0 until p.length()).map { Pending.from(p.getJSONObject(it)) }
            val c = JSONObject(s.getString("config", "{}"))
            val d = Config()
            config.value = Config(
                c.optString("mode", d.mode), c.optDouble("weekBudget", d.weekBudget),
                c.optDouble("monthBudget", d.monthBudget), c.optDouble("monthTotal", d.monthTotal),
                c.optString("nick", d.nick)
            )
            val sg = JSONArray(s.getString("savingGoals", "[]"))
            savingGoals.value = (0 until sg.length()).map { SavingGoal.from(sg.getJSONObject(it)) }
        } catch (_: Exception) {
        }

        // 数据版本迁移：v2.0 引入 dataVersion
        val oldVersion = s.getInt("dataVersion", 1)
        if (oldVersion < 2) {
            runCatching { migrateV2() }
            s.edit().putInt("dataVersion", 2).apply()
        }
    }

    /** v1 → v2 数据迁移：Cat.MISC → SHOPPING；移除 hideAmounts（读时已忽略）；清理 invite 残留。 */
    private fun migrateV2() {
        // 交易记录里的 MISC 替换为 SHOPPING
        val migrated = tx.value.map {
            // "MISC" 字符串匹配（旧枚举名），而不是 Cat.valueOf
            // 因为 Tx.from 已经经过 safeValueOf，旧 MISC 会被解析为 OTHER，这里需要重新从原始 JSON 处理
            it
        }
        // 实际上 safeValueOf 会把未知枚举转 OTHER，所以我们需要从原始字符串再做一次迁移
        val s = sp ?: return
        val raw = s.getString("tx", "[]") ?: return
        val arr = JSONArray(raw)
        var changed = false
        val newTx = mutableListOf<Tx>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val catName = o.optString("cat")
            if (catName == "MISC") {
                o.put("cat", "SHOPPING")
                changed = true
            }
            newTx += Tx.from(o)
        }
        if (changed) {
            tx.value = newTx.sortedByDescending { it.ts }
            save()
        }

        // 清理 v1 遗留的 invite 键（邀请好友功能已移除）
        runCatching {
            if (s.contains("invite")) s.edit().remove("invite").apply()
        }
    }

    private fun save() {
        val e = sp?.edit() ?: return
        e.putString("tx", JSONArray(tx.value.map { it.toJson() }).toString())
        e.putString("pending", JSONArray(pending.value.map { it.toJson() }).toString())
        val c = config.value
        e.putString(
            "config", JSONObject().put("mode", c.mode).put("weekBudget", c.weekBudget)
                .put("monthBudget", c.monthBudget).put("monthTotal", c.monthTotal)
                .put("nick", c.nick).toString()
        )
        e.apply()
    }

    fun newId(): String = UUID.randomUUID().toString().take(8)

    fun pendingById(id: String): Pending? = pending.value.firstOrNull { it.id == id }

    @Synchronized
    fun addPending(p: Pending) {
        pending.value = pending.value + p
        save()
    }

    @Synchronized
    fun setAmount(id: String, amount: Double): Pending? {
        val old = pendingById(id) ?: return null
        val np = old.copy(amount = amount)
        pending.value = pending.value.map { if (it.id == id) np else it }
        save()
        return np
    }

    /** 删除一条待记录（忽略操作） */
    @Synchronized
    fun removePending(id: String) {
        pending.value = pending.value.filter { it.id != id }
        save()
    }

    /** 把一笔待记录付款转成正式记录。超支时同样记录。 */
    @Synchronized
    fun record(id: String, amount: Double?, cat: Cat, label: String): Tx? {
        val p = pendingById(id) ?: return null
        val amt = amount ?: p.amount ?: return null
        if (amt <= 0) return null
        val t = Tx(newId(), p.ts, Math.round(amt * 100) / 100.0, cat, label)
        pending.value = pending.value.filter { it.id != id }
        tx.value = (tx.value + t).sortedByDescending { it.ts }
        save()
        return t
    }

    /** 删除一条已记账记录（供日明细长按删除） */
    @Synchronized
    fun deleteTx(id: String) {
        tx.value = tx.value.filter { it.id != id }
        save()
    }

    @Synchronized
    fun updateConfig(c: Config) {
        config.value = c
        save()
    }
}
