package com.autoledger

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val RedC = Color(0xFFD0343C)
private val GreenC = Color(0xFF12805A)
private val AmberC = Color(0xFFC98200)

/**
 * 「我的」页（v2.0 全面重构）。
 *
 * 移除：排行榜面板、服务器填写面板、邀请好友面板
 * 新增：AI 配置面板、规则更新源（GitHub）面板
 * 保留：昵称编辑（移到顶部）、安全与隐私、检测诊断、版本号
 */
@Composable
fun MeScreen() {
    val ctx = LocalContext.current
    val tx by Store.tx.collectAsState()
    val cfg by Store.config.collectAsState()
    val connected by Store.connected.collectAsState()
    val guardOn by Store.guardOn.collectAsState()
    val guardNote by Store.guardNote.collectAsState()
    val popupOn by Store.popupOn.collectAsState()
    val diagOn by Store.diagOn.collectAsState()
    val diag by Store.diag.collectAsState()

    // 昵称编辑状态
    var nickEdit by remember(cfg.nick) { mutableStateOf(cfg.nick) }
    var showNickEdit by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 顶部：昵称 + 统计
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                cfg.nick,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { nickEdit = cfg.nick; showNickEdit = true }) { Text("编辑") }
        }
        Text("共 ${tx.size} 笔记录，累计 ${money(tx.sumOf { it.amount })}", fontSize = 13.sp)

        // ---- AI 配置面板 ----
        AiConfigPanel()

        // ---- 规则更新源面板 ----
        RuleSourcePanel()

        // ---- 识别保障引导入口 ----
        RecognitionGuidePanel()

        // ---- 安全与隐私 ----
        Panel {
            Text("安全与隐私", fontWeight = FontWeight.Bold)
            listOf(
                "只读取微信、支付宝的\"付款成功\"类通知，不读短信验证码、聊天和相册。",
                "账单明细只保存在本机，不上传。",
                "AI 点评只发送分类汇总金额，且通过你自行配置的 API 地址直连。",
                "识别规则可从 GitHub 公开仓库更新，你可以自己掌控规则源。",
                "通知使用权可随时在系统设置里关闭。"
            ).forEach { Text("• $it", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            OutlinedButton(modifier = Modifier.padding(top = 10.dp), onClick = {
                ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("管理通知使用权") }
        }

        // ---- 检测诊断 ----
        Panel {
            Text("检测诊断", fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("检测服务：" + if (connected) "已连接" else "未连接", Modifier.weight(1f), color = if (connected) GreenC else RedC, fontSize = 13.sp)
                if (!connected) TextButton(onClick = { ListenerKeeper.rebind(ctx, force = true) }) { Text("重新连接") }
            }
            // v2.3：后台守护状态
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("后台守护：" + if (guardOn) "运行中" else "未运行", Modifier.weight(1f), color = if (guardOn) GreenC else RedC, fontSize = 13.sp)
                if (!guardOn) TextButton(onClick = { GuardService.ensureRunning(ctx) }) { Text("启动守护") }
            }
            Text(
                "守护服务常驻后台，让 App 被划掉后仍能收到微信、支付宝的付款通知；状态栏里那条「付款检测守护中」就是它。",
                fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)
            )
            if (guardNote.isNotBlank()) {
                Text(guardNote, fontSize = 11.sp, color = AmberC, modifier = Modifier.padding(top = 6.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("付款后在屏幕顶部弹出记账窗口", Modifier.weight(1f), fontSize = 13.sp)
                Switch(checked = popupOn, onCheckedChange = { Store.setPopup(it) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("诊断模式：显示微信、支付宝收到的通知原文（仅存内存，排查完请关闭）", Modifier.weight(1f), fontSize = 13.sp)
                Switch(checked = diagOn, onCheckedChange = { Store.setDiag(it) })
            }
            if (diagOn && diag.isEmpty()) Text("还没收到微信或支付宝的通知。去付一笔款，再回来看。", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            diag.forEach { Text(it, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
        }

        val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "2.4.2" }
        Text("版本 $ver", fontSize = 12.sp)
    }

    // 昵称编辑弹窗
    if (showNickEdit) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showNickEdit = false },
            title = { Text("修改昵称") },
            text = {
                OutlinedTextField(
                    value = nickEdit,
                    onValueChange = { if (it.length <= 12) nickEdit = it },
                    label = { Text("昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    Store.updateConfig(cfg.copy(nick = nickEdit.trim().ifBlank { "我" }))
                    showNickEdit = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showNickEdit = false }) { Text("取消") } }
        )
    }
}

// ---------- AI 配置面板 ----------

@Composable
private fun AiConfigPanel() {
    val scope = rememberCoroutineScope()
    val baseUrl by Store.aiBaseUrl.collectAsState()
    val model by Store.aiModel.collectAsState()
    val keyEncrypted by Store.aiKeyEncrypted.collectAsState()
    val configured = Store.aiConfigured()

    var baseUrlInput by remember(baseUrl) { mutableStateOf(baseUrl) }
    var modelInput by remember(model) { mutableStateOf(model) }
    var keyInput by remember { mutableStateOf("") }
    var keyVisible by remember { mutableStateOf(false) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    var testLoading by remember { mutableStateOf(false) }
    var showHttpWarn by remember { mutableStateOf(false) }

    val baseBad = baseUrlInput.isNotEmpty() && !baseUrlInput.matches(Regex("""^https?://[^\s/].*$"""))
    val baseHttp = baseUrlInput.startsWith("http://", ignoreCase = true)

    Panel {
        Text("AI 配置", fontWeight = FontWeight.Bold)
        Text("填好后「AI」页就能用 AI 点评。支持所有 OpenAI 兼容接口（如 OpenAI、DeepSeek、Moonshot 等）。", fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))

        OutlinedTextField(
            value = baseUrlInput, onValueChange = { baseUrlInput = it.trim() },
            label = { Text("API Base URL，如 https://api.openai.com/v1") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), isError = baseBad
        )
        if (baseBad) Text("请输入以 http:// 或 https:// 开头的地址", color = RedC, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        // P1-1 修复：HTTP 地址显示安全警告，要求用户确认
        if (baseHttp) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 6.dp)) {
                Text("⚠️", fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                Text(
                    "HTTP 明文传输不安全，API Key 可能被中间人截获。仅建议本地测试时使用。",
                    color = RedC, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
            }
            TextButton(onClick = { showHttpWarn = true }) { Text("了解更多 →") }
        }

        OutlinedTextField(
            value = keyInput, onValueChange = { keyInput = it },
            label = { Text("API Key") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { keyVisible = !keyVisible }) { Text(if (keyVisible) "隐藏" else "显示") }
            }
        )
        Text(
            if (configured) {
                if (keyEncrypted) "已保存 · 加密存储"
                else "已保存 · ⚠️ 明文存储（设备不支持加密）"
            } else "未设置",
            color = if (configured && keyEncrypted) GreenC else RedC,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
        // P0-2 修复：加密存储降级时给用户明确警告
        if (!keyEncrypted) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 6.dp)) {
                Text("⚠️", fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                Text(
                    "当前设备不支持 Android Keystore 加密存储，API Key 将以明文方式保存在应用私有目录。建议在安全环境中使用。",
                    color = RedC, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
            }
        }

        OutlinedTextField(
            value = modelInput, onValueChange = { modelInput = it.trim() },
            label = { Text("模型名称，如 gpt-4o-mini / deepseek-chat") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
            Button(
                enabled = !baseBad,
                onClick = {
                    Store.setAiBaseUrl(baseUrlInput)
                    Store.setAiModel(modelInput)
                    if (keyInput.isNotEmpty()) Store.setAiApiKey(keyInput)
                    testMsg = "已保存"
                }
            ) { Text("保存") }
            OutlinedButton(
                enabled = configured && !testLoading,
                onClick = {
                    testLoading = true; testMsg = null
                    scope.launch {
                        try {
                            // 测试：用一个极小的请求验证连接
                            val key = Store.getAiApiKey() ?: throw IllegalStateException("Key 未设置")
                            val base = Store.aiBaseUrl.value.trim().trimEnd('/')
                            val model = Store.aiModel.value.trim()
                            val body = org.json.JSONObject()
                                .put("model", model)
                                .put("max_tokens", 5)
                                .put("messages", org.json.JSONArray().put(
                                    org.json.JSONObject().put("role", "user").put("content", "hi")
                                ))
                            val resp = apiTestPost("$base/chat/completions", key, body.toString())
                            testMsg = if (resp) "连接成功 ✓" else "连接失败"
                        } catch (e: Exception) {
                            testMsg = "失败：${e.message}"
                        }
                        testLoading = false
                    }
                }
            ) { Text(if (testLoading) "测试中…" else "测试连接") }
        }
        testMsg?.let {
            Text(it, color = if (it.contains("成功")) GreenC else RedC, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        TextButton(onClick = {
            Store.setAiApiKey("")
            Store.setAiBaseUrl("")
            Store.setAiModel("")
            baseUrlInput = ""; keyInput = ""; modelInput = ""
            testMsg = "已清除配置"
        }) { Text("清除 AI 配置") }
    }

    // HTTP 安全警告确认弹窗
    if (showHttpWarn) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showHttpWarn = false },
            title = { Text("HTTP 明文传输风险") },
            text = {
                Text(
                    "HTTP 协议不加密传输内容，你的 API Key 可能在网络中被截获。\n\n" +
                            "强烈建议使用 HTTPS 地址。仅在本地测试（如 127.0.0.1）等可信环境下才使用 HTTP。",
                    fontSize = 13.sp
                )
            },
            confirmButton = { Button(onClick = { showHttpWarn = false }) { Text("我知道了") } }
        )
    }
}

// 测试 AI 连接的辅助函数（走 Api 内部的 postJson 逻辑的简化版）
private suspend fun apiTestPost(url: String, token: String, body: String): Boolean {
    return try {
        // 简单的连接测试：复用 Api 的实现方式
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.doOutput = true
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        c.disconnect()
        code in 200..299
    } catch (_: Exception) {
        false
    }
}

// ---------- 规则更新源面板 ----------

@Composable
private fun RuleSourcePanel() {
    val url by Store.githubParserUrl.collectAsState()
    val version by Store.parserVersion.collectAsState()
    val expectedHash by Store.parserExpectedSha256.collectAsState()
    var urlInput by remember(url) { mutableStateOf(url) }
    var hashInput by remember(expectedHash) { mutableStateOf(expectedHash) }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // P1-4 修复：统一使用 Api.validGithubParserUrl()，UI 层与 API 层判定一致
    val urlBad = urlInput.isNotEmpty() && !Api.validGithubParserUrl(urlInput)
    val hashBad = hashInput.isNotEmpty() && !hashInput.matches(Regex("^[a-fA-F0-9]{64}$"))

    Panel {
        Text("识别规则更新源", fontWeight = FontWeight.Bold)
        Text(
            "已内置官方规则源（lives308/AutoLedger），App 启动时自动检查更新，不用手动填。\n" +
                    "想换成自己的仓库，把公开仓库的 parser.json 链接粘进来即可。",
            fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp)
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (Store.isOfficialParserUrl(url)) "当前：官方内置源（raw 主源 + jsDelivr 双通道兜底）"
                else "当前：自定义源",
                fontSize = 12.sp, color = if (Store.isOfficialParserUrl(url)) GreenC else AmberC,
                modifier = Modifier.weight(1f)
            )
            if (!Store.isOfficialParserUrl(url)) {
                TextButton(onClick = {
                    Store.resetGithubParserUrl()
                    urlInput = Store.OFFICIAL_PARSER_URL
                    hashInput = ""
                    status = "已恢复官方规则源"
                }) { Text("恢复官方源") }
            }
        }
        OutlinedTextField(
            value = urlInput, onValueChange = { urlInput = it.trim() },
            label = { Text("GitHub raw 链接（或其他可直连的 JSON 文件地址）") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), isError = urlBad
        )
        if (urlBad) Text("请输入指向 .json 文件的有效 HTTP/HTTPS 链接", color = RedC, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

        // P0-1 修复：SHA-256 完整性校验输入
        OutlinedTextField(
            value = hashInput,
            onValueChange = { hashInput = it.trim().lowercase() },
            label = { Text("期望 SHA-256 哈希（可选，64 位十六进制）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            isError = hashBad
        )
        if (hashBad) {
            Text("哈希格式不对：应为 64 位十六进制字符", color = RedC, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        } else {
            Text(
                if (expectedHash.isBlank()) "未配置 → 不校验完整性（不推荐）"
                else "已配置 → 每次更新都会校验，不匹配则拒绝应用",
                fontSize = 12.sp,
                color = if (expectedHash.isBlank()) Color.Gray else GreenC,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
            Button(
                enabled = !urlBad && !hashBad,
                onClick = {
                    Store.setGithubParserUrl(urlInput)
                    Store.setParserExpectedSha256(hashInput)
                    Store.setParserVersion(0)  // 换源或换哈希后重置版本，下次启动重新拉
                    status = "已保存，下次启动时检查更新"
                }
            ) { Text("保存") }
            OutlinedButton(
                enabled = urlInput.isNotBlank() && !urlBad && !hashBad && !checking,
                onClick = {
                    checking = true; status = null
                    scope.launch {
                        val before = Store.parserVersion.value
                        val result = Api.refreshParserFromGithub()
                        val after = Store.parserVersion.value
                        status = when (result) {
                            Api.ParserUpdateResult.SUCCESS -> "已更新到版本 $after ✓"
                            Api.ParserUpdateResult.SKIPPED_SAME_VERSION -> "已是最新（版本 $after）"
                            Api.ParserUpdateResult.SKIPPED_NO_URL -> "未配置规则源"
                            Api.ParserUpdateResult.SKIPPED_INVALID_URL -> "URL 无效"
                            Api.ParserUpdateResult.FAILED_HASH_MISMATCH -> "✗ SHA-256 校验失败，已拒绝更新（安全拦截）"
                            Api.ParserUpdateResult.FAILED_APPLY -> "规则应用失败"
                            Api.ParserUpdateResult.FAILED_NETWORK ->
                                if (Api.lastFetchError.isBlank()) "网络请求失败" else "网络请求失败：${Api.lastFetchError}"
                        }
                        checking = false
                    }
                }
            ) { Text(if (checking) "检查中…" else "立即检查更新") }
        }
        Text("当前本地规则版本：$version", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        status?.let { Text(it, color = if (it.contains("✓") || it.contains("最新")) GreenC else if (it.contains("✗") || it.contains("失败")) RedC else MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
    }
}

// ---------- 识别保障引导面板 ----------

@Composable
private fun RecognitionGuidePanel() {
    var showGuide by remember { mutableStateOf(false) }
    Panel {
        Text("识别保障", fontWeight = FontWeight.Bold)
        Text("划掉 App 也能识别支付？可以——自动记账用的是系统级通知监听，不依赖 App 后台常驻。", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        TextButton(onClick = { showGuide = true }) { Text("查看设置向导 →") }
    }

    if (showGuide) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showGuide = false },
            title = { Text("识别保障 · 三步设置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("完成以下三步，划掉 App 后也能稳定识别付款通知：", fontWeight = FontWeight.Medium)
                    Text("① 电池策略设为「无限制」", fontWeight = FontWeight.Bold)
                    Text("   手机设置 → 应用 → 自动记账 → 电池 → 选择「无限制」或「不优化」。", fontSize = 13.sp)
                    Text("② 允许自启动", fontWeight = FontWeight.Bold)
                    Text("   手机管家/安全中心 → 应用管理 → 自动记账 → 允许自启动。", fontSize = 13.sp)
                    Text("③ 最近任务锁定", fontWeight = FontWeight.Bold)
                    Text("   在最近任务（多任务）界面，给「自动记账」加锁，避免被一键清理。", fontSize = 13.sp)
                    Text(
                        "\n自测方法：设置完成后，把 App 从最近任务划掉，付 1 分钱试试能不能收到记账提醒。",
                        fontSize = 12.sp, color = Color.Gray
                    )
                }
            },
            confirmButton = { Button(onClick = { showGuide = false }) { Text("我知道了") } }
        )
    }
}
