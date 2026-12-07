package com.autoledger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/**
 * 网络请求模块。
 *
 * v2.0 变更：
 *  - 移除排行榜（syncRank）与服务端 AI 转发（aiAnalyze）
 *  - 新增 GitHub raw 规则拉取（refreshParserFromGithub）
 *  - 新增 AI 直连调用（aiDirect），走 OpenAI 兼容协议
 *  - parser.json 格式扩展：新增 catKeywords 字段
 *  - 服务端整体退役，客户端不再依赖 AutoLedgerServer
 */
object Api {

    /** 最近一次刷新时各通道的失败原因（v2.4.1 新增，仅用于诊断展示） */
    private val errors = mutableListOf<String>()

    /**
     * 统一的 GitHub 规则源 URL 校验入口。
     * 要求：http(s) 协议 + 主机 + 路径，且指向 .json 文件（可带 query 参数）。
     * UI 层和 API 层都调用此函数，保证判定一致。
     */
    fun validGithubParserUrl(u: String): Boolean {
        val trimmed = u.trim()
        if (!Regex("""^https?://[^\s/]+(/\S*)?$""").matches(trimmed)) return false
        // 路径部分必须包含 .json（可以在 query 之前）
        val pathPart = trimmed.replace(Regex("""^https?://[^/]+"""), "")
            .substringBefore('?')
            .substringBefore('#')
        return pathPart.endsWith(".json", ignoreCase = true)
    }

    @Deprecated("v2.1 改用 validGithubParserUrl()", ReplaceWith("validGithubParserUrl(u)"))
    fun validBase(u: String): Boolean = Regex("^https?://[^\\s/]+(/\\S*)?$").matches(u.trim())

    /** 通用 HTTPS 请求（用于 GitHub raw 拉取、AI 直连等） */
    private fun httpsGet(url: String, readTimeout: Int = 10000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) {
            // 走系统默认证书链（GitHub / OpenAI 等正规站点）
        }
        try {
            c.requestMethod = "GET"
            c.connectTimeout = 8000
            c.readTimeout = readTimeout
            c.setRequestProperty("Accept", "application/json")
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("HTTP $code")
            return txt
        } catch (e: SSLException) {
            throw Exception("加密连接失败")
        } catch (e: IOException) {
            throw Exception("网络连接失败：${e.message}")
        } finally {
            c.disconnect()
        }
    }

    /**
     * AI 直连：OpenAI 兼容 /chat/completions 接口。
     * 只发送分类汇总金额等数字字段，不发送明细、商户、个人标识。
     */
    suspend fun aiDirect(
        summary: Map<Cat, Double>,
        last7: Double,
        prev7: Double,
        budget: Double,
        spent: Double,
        monthTotal: Double,
        mode: String
    ): String = withContext(Dispatchers.IO) {
        val baseUrl = Store.aiBaseUrl.value.trim().trimEnd('/')
        val apiKey = Store.getAiApiKey() ?: throw IllegalStateException("未配置 API Key")
        val model = Store.aiModel.value.trim()
        if (baseUrl.isEmpty() || model.isEmpty()) throw IllegalStateException("AI 配置不完整")

        // 构造消息：system 规定输出格式 + user 填数字
        val systemPrompt = """
你是一个极简主义个人记账助手。只基于用户给出的消费数字分析，不编造信息。
输出必须严格遵循以下结构，总字数控制在 200 字以内：

【结论】一句话说清当前预算状态（剩余/超支）+ 花销最大的类别 + 与上期对比。

【建议】1~3 条，每条具体、可执行：
- 若花费过多：给出「本周剩余 ¥X，建议 XX 类暂缓或选低价替代」类建议
- 若预算已超支：给出「必要支出优先、可选消费延后」类具体建议
- 若有两类消费接近，给出「对比买哪个好」的选择建议

不要寒暄、不要道歉、不要铺垫。直接给结论和建议。
        """.trimIndent()

        // 分类汇总文本（12 类）
        val catLines = Cat.values().joinToString("，") { c ->
            "${c.label} ${String.format("%.1f", summary[c] ?: 0.0)}"
        }
        val userPrompt = """
近14天分类消费（元）：
$catLines

近7天共 ${String.format("%.1f", last7)} 元，前7天共 ${String.format("%.1f", prev7)} 元。
${if (mode == "week") "本周" else "本月"}预算 ${String.format("%.1f", budget)} 元，已花 ${String.format("%.1f", spent)} 元。本月总金额 ${String.format("%.1f", monthTotal)} 元。

请按指定格式给出分析。
        """.trimIndent()

        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.4)
            .put("max_tokens", 500)
            .put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })

        val respJson = postJson("$baseUrl/chat/completions", apiKey, body.toString(), 30000)
        // 解析响应：choices[0].message.content
        val choices = respJson.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            // 错误信息
            val err = respJson.optJSONObject("error")?.optString("message")
            throw Exception(err ?: "AI 返回格式异常")
        }
        val content = choices.getJSONObject(0).optJSONObject("message")?.optString("content")
            ?: throw Exception("AI 返回内容为空")
        // >400 字截断
        if (content.length > 400) content.take(400) + "…" else content
    }

    /** 通用 JSON POST，带 Bearer Token */
    private fun postJson(urlStr: String, bearerToken: String, body: String, readTimeout: Int): JSONObject {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = readTimeout
            c.setRequestProperty("Authorization", "Bearer $bearerToken")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            val j = try { JSONObject(txt) } catch (_: Exception) { JSONObject().put("error", "返回不是 JSON: $code") }
            if (code !in 200..299) {
                val errMsg = when (code) {
                    401, 403 -> "API Key 无效（HTTP $code）"
                    429 -> "调用太频繁，请稍后再试（HTTP 429）"
                    in 500..599 -> "AI 服务暂时不可用（HTTP $code）"
                    else -> j.optString("error", "请求失败：HTTP $code")
                }
                throw Exception(errMsg)
            }
            return j
        } catch (e: SSLException) {
            throw Exception("加密连接失败")
        } catch (e: IOException) {
            throw Exception("网络连接失败：${e.message}")
        } finally {
            c.disconnect()
        }
    }

    /* ---------- 识别规则在线更新（GitHub raw） ---------- */

    private fun applyParser(txt: String): Boolean {
        return try {
            val j = JSONObject(txt)
            fun list(a: JSONArray) = (0 until a.length()).map { a.getString(it) }.filter { it.isNotEmpty() && it.length <= 30 }
            val paid = j.optJSONArray("paid")?.let { list(it) }.orEmpty()
            val skip = j.optJSONArray("skip")?.let { list(it) }.orEmpty()
            if (paid.isEmpty()) return false
            PaymentParser.apply(paid, skip)

            // 类别关键词（可选字段）
            j.optJSONObject("catKeywords")?.let { catObj ->
                val kwMap = mutableMapOf<Cat, MutableList<String>>()
                for (key in catObj.keys()) {
                    val cat = Cat.safeValueOf(key)
                    val arr = catObj.optJSONArray(key) ?: continue
                    val words = (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotEmpty() }
                    if (words.isNotEmpty()) kwMap[cat] = words.toMutableList()
                }
                if (kwMap.isNotEmpty()) PaymentParser.applyCatKeywords(kwMap)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 启动时先用上次缓存的规则，不用等网络 */
    fun loadCachedParser() {
        Store.parserCache()?.let { applyParser(it) }
    }

    /**
     * 从规则源拉取最新识别规则。
     *  - 未配置 URL → 直接返回（用内置/缓存）
     *  - v2.4：内置官方源时，jsDelivr 失败会自动换 GitHub raw 重试一次
     *  - 远程 version > 本地 version → 更新并缓存
     *  - 若配置了 expectedSha256，拉取后先校验 SHA-256，不匹配则拒绝应用（且不再换源重试）
     *  - 失败静默降级，不崩溃
     */
    suspend fun refreshParserFromGithub(): ParserUpdateResult {
        val primary = Store.githubParserUrl.value.trim()
        if (primary.isEmpty()) return ParserUpdateResult.SKIPPED_NO_URL
        if (!validGithubParserUrl(primary)) return ParserUpdateResult.SKIPPED_INVALID_URL

        // v2.4.1：官方源三通道，主源 raw 优先，CDN 兜底
        val candidates = linkedSetOf(primary)
        if (Store.isOfficialParserUrl(primary)) {
            candidates.addAll(Store.OFFICIAL_PARSER_URLS)
        }
        errors.clear()

        var last = ParserUpdateResult.FAILED_NETWORK
        for (u in candidates) {
            val r = fetchAndApply(u)
            when (r) {
                ParserUpdateResult.SUCCESS, ParserUpdateResult.SKIPPED_SAME_VERSION -> return r
                // 哈希不匹配属于安全拦截，不能换个源再试
                ParserUpdateResult.FAILED_HASH_MISMATCH -> return r
                else -> last = r
            }
        }
        return last
    }

    private suspend fun fetchAndApply(url: String): ParserUpdateResult {
        // v2.4.2 修复：网络请求必须切到 IO 线程。
        // 之前 httpsGet 直接在调用方协程（Dispatchers.Main）里跑，Android 会抛
        // NetworkOnMainThreadException，表现为永远「网络请求失败」。
        val txt = try {
            withContext(Dispatchers.IO) { httpsGet(url, 8000) }
        } catch (e: Exception) {
            errors.add("${hostOf(url)}=${e.message ?: e.javaClass.simpleName}")
            return ParserUpdateResult.FAILED_NETWORK
        }

        return try {
            val j = JSONObject(txt)
            val remoteVer = j.optInt("version", 0)
            if (remoteVer <= Store.parserVersion.value && Store.parserCache() != null) {
                // 版本不更新，直接跳过
                return ParserUpdateResult.SKIPPED_SAME_VERSION
            }

            // P0-1 修复：完整性校验。若配置了期望哈希，拉取后必须匹配才应用。
            val expected = Store.parserExpectedSha256.value.trim().lowercase()
            if (expected.isNotEmpty()) {
                val actual = sha256Hex(txt).lowercase()
                if (actual != expected) {
                    return ParserUpdateResult.FAILED_HASH_MISMATCH
                }
            }

            // P1-2 修复：StateFlow 的写入切到主线程，避免 Compose 在非主线程重组
            val applied = withContext(Dispatchers.Main) {
                if (applyParser(txt)) {
                    Store.saveParserCache(txt)
                    Store.setParserVersion(remoteVer)
                    true
                } else false
            }
            if (applied) ParserUpdateResult.SUCCESS else ParserUpdateResult.FAILED_APPLY
        } catch (e: Exception) {
            // 网络失败 / 解析失败 → 继续用缓存/内置规则
            // v2.4.1：记下具体原因，便于在「我的」页看到是 404、超时还是证书问题
            errors.add("${hostOf(url)}=${e.message ?: e.javaClass.simpleName}")
            ParserUpdateResult.FAILED_NETWORK
        }
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore('?')

    /** 最近一次刷新时每个通道的失败原因，UI 展示用 */
    val lastFetchError: String get() = errors.joinToString("；")

    /** 规则更新结果，供 UI 层显示具体状态 */
    enum class ParserUpdateResult {
        SUCCESS,                // 更新成功
        SKIPPED_NO_URL,         // 未配置 URL
        SKIPPED_INVALID_URL,    // URL 无效
        SKIPPED_SAME_VERSION,   // 已是最新版本
        FAILED_HASH_MISMATCH,   // SHA-256 不匹配（安全拦截）
        FAILED_APPLY,           // 规则应用失败
        FAILED_NETWORK          // 网络/解析失败
    }

    /** 计算字符串的 SHA-256 哈希，返回小写十六进制 */
    private fun sha256Hex(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
