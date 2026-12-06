package com.autoledger

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * AI 点评面板（v2.0：App 直连 OpenAI 兼容接口，不再经过服务端转发）。
 *
 * 行为：
 *  - 未配置 AI → 按钮置灰，提示"先在『我的』页配置 AI"
 *  - 已配置 → 可点击，调用 Api.aiDirect()
 *  - 调用失败 → 错误提示 + 重试，不崩溃
 *  - 始终显示本机规则分析作为兜底
 */
@Composable
fun AiRemotePanel() {
    val tx by Store.tx.collectAsState()
    val cfg by Store.config.collectAsState()
    var text by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val configured = Store.aiConfigured()

    Panel {
        Text("AI 点评", fontWeight = FontWeight.Bold)
        if (!configured) {
            Text("先在「我的」页完成 AI 配置（Base URL / API Key / 模型），即可使用 AI 点评。", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Text("未配置时，下方的消费分析和省钱建议仍然可用（本机规则生成，不联网）。", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp))
        } else {
            Text("只发送近14天的分类汇总金额，不发送时间、商户和账单明细。", fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            Button(enabled = !loading && tx.isNotEmpty(), onClick = {
                loading = true; err = null; text = null
                scope.launch {
                    try {
                        val summary = Insights.summary(tx)
                        val last7 = (0..6).sumOf { Insights.daySum(tx, it) }
                        val prev7 = (7..13).sumOf { Insights.daySum(tx, it) }
                        val b = Budget.info(cfg, tx)
                        text = Api.aiDirect(summary, last7, prev7, b.budget, b.spent, cfg.monthTotal, cfg.mode)
                    } catch (e: Exception) { err = e.message }
                    loading = false
                }
            }) { Text(if (loading) "分析中…" else "请 AI 点评") }

            text?.let {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // 直接展示 AI 返回的纯文本（已按 system prompt 约束格式）
                    Text(it, fontSize = 14.sp)
                }
            }
            err?.let {
                Text(it, color = Color(0xFFD0343C), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = {
                    loading = true; err = null
                    scope.launch {
                        try {
                            val summary = Insights.summary(tx)
                            val last7 = (0..6).sumOf { Insights.daySum(tx, it) }
                            val prev7 = (7..13).sumOf { Insights.daySum(tx, it) }
                            val b = Budget.info(cfg, tx)
                            text = Api.aiDirect(summary, last7, prev7, b.budget, b.spent, cfg.monthTotal, cfg.mode)
                        } catch (e: Exception) { err = e.message }
                        loading = false
                    }
                }) { Text("重试") }
            }
        }
    }
}
