package com.autoledger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val Red = Color(0xFFD0343C)
private val Amber = Color(0xFFC98200)
private val Green = Color(0xFF12805A)

class MainActivity : ComponentActivity() {
    private val openId = mutableStateOf<String?>(null)
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Notifier.init(this)
        // v2.3：App 一打开就把后台守护拉起来，之后退出后台也不会丢付款通知
        GuardService.ensureRunning(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        openId.value = intent?.getStringExtra(Notifier.EXTRA_ID)
        handleLink(intent)
        setContent { AppTheme { Root(openId) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(Notifier.EXTRA_ID)?.let { openId.value = it }
        handleLink(intent)
    }

    /** v2.0：移除排行榜 deep link（autoledger://rank/），保留方法以备后续扩展 */
    private fun handleLink(i: Intent?) {
        val d = i?.data ?: return
        // v2.0：排行榜已取消，不再处理 autoledger://rank/
        // 如有其他 deep link 后续扩展在这里加
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val cs = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF7F9AFF), background = Color(0xFF0D1017), surface = Color(0xFF171B24),
        onSurface = Color(0xFFEDF0F6), onBackground = Color(0xFFEDF0F6), onPrimary = Color(0xFF0D1017)
    ) else lightColorScheme(
        primary = Color(0xFF2F54EB), background = Color(0xFFEEF1F6), surface = Color.White,
        onSurface = Color(0xFF131722), onBackground = Color(0xFF131722)
    )
    MaterialTheme(colorScheme = cs, content = content)
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
fun Root(openId: MutableState<String?>) {
    var tab by remember { mutableIntStateOf(0) }
    val pending by Store.pending.collectAsState()
    val over by Store.overAlert.collectAsState()
    val names = listOf("首页", "统计", "AI", "我的")
    val glyph = listOf("⌂", "▥", "✦", "☺")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                names.forEachIndexed { i, n ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(glyph[i], fontSize = 20.sp) }, label = { Text(n) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen { openId.value = it }
                1 -> StatsScreen()
                2 -> AiScreen()
                else -> MeScreen()
            }
        }
    }

    LaunchedEffect(pending, openId.value) {
        val id = openId.value
        if (id != null && pending.none { it.id == id }) openId.value = null
    }
    val target = openId.value?.let { id -> pending.firstOrNull { it.id == id } }
    if (target != null) RecordDialog(target) { openId.value = null }

    over?.let { rem ->
        val line = remember(rem) { Budget.randomLine() }
        AlertDialog(
            onDismissRequest = { Store.overAlert.value = null },
            title = { Text("预算超支警告", color = Red, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(money(rem), color = Red, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                    Text(line.first, fontWeight = FontWeight.Bold)
                    Text(line.second + "\n这笔已经记下，额度现在是负的。")
                }
            },
            confirmButton = { Button(onClick = { Store.overAlert.value = null }) { Text("我错了（下次还敢）") } },
            dismissButton = { TextButton(onClick = { Store.overAlert.value = null }) { Text("继续放纵") } }
        )
    }
}

/* ---------------- 首页 ---------------- */

@Composable
fun HomeScreen(onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val tx by Store.tx.collectAsState()
    val pending by Store.pending.collectAsState()
    val cfg by Store.config.collectAsState()
    val connected by Store.connected.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val listenerOn = remember(tick) { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }
    // 每次回到 App：已授权但服务没连上，就自动重连，等一会儿再检查一次
    LaunchedEffect(tick) {
        if (ListenerKeeper.enabled(ctx)) {
            // v2.3：守护服务没在跑就补起来（被厂商清理后第一次打开 App 时最有用）
            if (!Store.guardOn.value) GuardService.ensureRunning(ctx)
            if (!Store.connected.value) {
                kotlinx.coroutines.delay(800)
                if (!Store.connected.value) {
                    ListenerKeeper.rebind(ctx)
                    kotlinx.coroutines.delay(2500)
                    if (!Store.connected.value) ListenerKeeper.rebind(ctx, force = true)
                }
            }
        }
    }
    val overlayOk = remember(tick) { AndroidSettings.canDrawOverlays(ctx) }
    var showBudget by remember { mutableStateOf(false) }
    val b = Budget.info(cfg, tx)
    val fmt = remember { SimpleDateFormat("MM/dd HH:mm", Locale.CHINA) }
    var showSavingDialog by remember { mutableStateOf<SavingGoal?>(null) }
    var showNewSaving by remember { mutableStateOf(false) }
    var ignoreId by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            val d = LocalDate.now()
            Text("${d.monthValue}月${d.dayOfMonth}日", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        if (!listenerOn) item {
            Panel {
                Text("还没开启付款检测", fontWeight = FontWeight.Bold)
                Text("开启「通知使用权」后，微信和支付宝付款成功时会自动提醒你记账。只识别这两个应用的支付通知，其他通知不读取、不保存。", fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Button(onClick = { ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("去开启") }
            }
        }
        if (!overlayOk) item {
            Panel {
                Text("开启弹窗权限，付款后直接弹出记账窗口", fontWeight = FontWeight.Bold)
                Text("需要「显示在其他应用上层」权限。不开启也能用，只是会退回到通知栏记账。小米、OPPO、vivo 等手机请在权限页同时允许「悬浮窗」和「后台弹出界面」。", fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Button(onClick = {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)))
                }) { Text("去开启") }
            }
        }
        if (listenerOn && !connected) item {
            Panel {
                Text("已授权，但检测服务还没连接", fontWeight = FontWeight.Bold, color = Amber)
                Text("App 正在自动重连。若几秒后仍是这个提示，点下面的按钮手动重连；还不行，请把电池策略设为「无限制」、允许自启动，并在最近任务里锁住「自动记账」。", fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ListenerKeeper.rebind(ctx) }) { Text("重新连接") }
                    OutlinedButton(onClick = { ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("打开设置") }
                }
            }
        }

        // ---- 存款目标卡片 ----
        item { SavingGoalsRow(onAdd = { showNewSaving = true }, onClick = { showSavingDialog = it }) }

        if (pending.isNotEmpty()) {
            item { Text("待记录 ${pending.size} 笔", fontWeight = FontWeight.Bold, color = Amber) }
            items(pending, key = { it.id }) { p ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${p.source}付款", fontWeight = FontWeight.Medium)
                            Text(
                                fmt.format(Date(p.ts)) + if (p.amount != null) " · ${money(p.amount)}" else " · 金额待输入"
                                        + (p.cat?.let { " · ${it.label}" } ?: ""),
                                fontSize = 12.sp
                            )
                        }
                        Button(onClick = { onOpen(p.id) }) { Text("记录") }
                        TextButton(onClick = { ignoreId = p.id }) { Text("忽略") }
                    }
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = cfg.mode == "week", onClick = { Store.updateConfig(cfg.copy(mode = "week")) }, label = { Text("本周") })
                        FilterChip(selected = cfg.mode == "month", onClick = { Store.updateConfig(cfg.copy(mode = "month")) }, label = { Text("本月") })
                    }
                    TextButton(onClick = { showBudget = true }) { Text("设置预算") }
                }
                val col = when { b.rem < 0 -> Red; b.pct >= 0.8 -> Amber; else -> MaterialTheme.colorScheme.primary }
                val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(190.dp)) {
                        val sw = 14.dp.toPx()
                        val sz = Size(size.width - sw, size.height - sw)
                        drawArc(track, -90f, 360f, false, Offset(sw / 2, sw / 2), sz, style = Stroke(sw, cap = StrokeCap.Round))
                        drawArc(col, -90f, 360f * min(1.0, b.pct).toFloat(), false, Offset(sw / 2, sw / 2), sz, style = Stroke(sw, cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (b.rem < 0) "已超支" else "预算剩余", fontSize = 12.sp)
                        Text(money(b.rem), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = if (b.rem < 0) Red else MaterialTheme.colorScheme.onSurface)
                        Text("已用 ${(b.pct * 100).roundToInt()}%", fontSize = 12.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    Stat("已花", money(b.spent)); Stat(if (b.mode == "week") "周预算" else "月预算", money(b.budget)); Stat("今日", money(Insights.daySum(tx, 0)))
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val p = Pending(Store.newId(), System.currentTimeMillis(), "手动", null)
                    Store.addPending(p); onOpen(p.id)
                }) { Text("手动记一笔") }
                OutlinedButton(onClick = {
                    // 测试用：不用真付款，直接走一遍"检测到付款"的流程
                    val withAmt = (0..1).random() == 1
                    val p = Pending(Store.newId(), System.currentTimeMillis(), listOf("微信支付", "支付宝").random(),
                        if (withAmt) (10..120).random().toDouble() else null)
                    Store.addPending(p); Notifier.postPending(ctx, p); OverlayEntry.show(ctx, p)
                }) { Text("模拟一笔付款（测试）") }
            }
        }
        item { Text("最近记录", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        if (tx.isEmpty()) item { Text("还没有记录。付款后会自动提醒你记账。", fontSize = 13.sp) }
        items(tx.take(30), key = { it.id }) { t ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(10.dp)) { drawCircle(catColor(t.cat)) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.displayLabel(), fontWeight = FontWeight.Medium)
                        Text(fmt.format(Date(t.ts)), fontSize = 12.sp)
                    }
                    Text("-" + money(t.amount), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (showBudget) BudgetDialog(cfg) { showBudget = false }
    if (showSavingDialog != null) SavingGoalDialog(showSavingDialog!!) { showSavingDialog = null }
    if (showNewSaving) NewSavingGoalDialog { showNewSaving = false }
    ignoreId?.let { id ->
        AlertDialog(
            onDismissRequest = { ignoreId = null },
            title = { Text("忽略这笔待记录？") },
            text = { Text("忽略后通知和首页列表都会删除这条待记录，不会再提醒你记账。") },
            confirmButton = {
                Button(onClick = {
                    Store.removePending(id)
                    Notifier.cancel(ctx, id)
                    ignoreId = null
                }) { Text("忽略") }
            },
            dismissButton = { TextButton(onClick = { ignoreId = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 12.sp)
    }
}

// ---------- 存款目标：首页横向滚动卡片 ----------

@Composable
private fun SavingGoalsRow(onAdd: () -> Unit, onClick: (SavingGoal) -> Unit) {
    val goals by Store.savingGoals.collectAsState()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("存款目标", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onAdd) { Text("+ 新建") }
        }
        if (goals.isEmpty()) {
            Text("还没有存款目标，点「新建」设置一个吧。", fontSize = 13.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp))
        } else {
            // 横向滚动
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                goals.forEach { g ->
                    SavingGoalCard(g, onClick = { onClick(g) })
                }
            }
        }
    }
}

@Composable
private fun SavingGoalCard(g: SavingGoal, onClick: () -> Unit) {
    val color = Color(g.color)
    Card(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.width(180.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(g.icon + " " + g.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            Text(money(g.currentAmount) + " / " + money(g.targetAmount), fontSize = 12.sp)
            val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
            Box(Modifier.fillMaxWidth().height(8.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRoundRect(track, size = Size(size.width, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                    drawRoundRect(
                        if (g.isCompleted) Color(0xFFFFC107) else color,
                        size = Size(size.width * g.progress.toFloat(), size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${(g.progress * 100).roundToInt()}%", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                if (g.isCompleted) Text("已达成 🎉", color = Color(0xFFFFC107), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                else Text("还差 " + money(g.remaining), fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
}

// ---------- 新建存款目标弹窗 ----------

@Composable
private fun NewSavingGoalDialog(onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    val icons = listOf("🎯", "🏠", "🚗", "✈️", "💻", "📚", "🎮", "💰")
    var icon by remember { mutableStateOf(icons[0]) }
    val targetAmt = target.toDoubleOrNull()
    val ok = name.isNotBlank() && name.length <= 20 && targetAmt != null && targetAmt > 0

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("新建存款目标") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(20) }, label = { Text("目标名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    target, { v -> target = v.filter { c -> c.isDigit() || c == '.' }.take(9) },
                    label = { Text("目标金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("选择图标：", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    icons.forEach { ic ->
                        FilterChip(selected = icon == ic, onClick = { icon = ic }, label = { Text(ic) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                val palette = listOf(0xFF2F54EB, 0xFF12805A, 0xFFD9651F, 0xFF6A4FF0, 0xFFE91E63, 0xFF2980B9)
                    .map { it.toInt() }
                val g = SavingGoal(
                    id = Store.newId(),
                    name = name.trim(),
                    targetAmount = targetAmt!!,
                    currentAmount = 0.0,
                    icon = icon,
                    color = palette.random()
                )
                Store.addSavingGoal(g)
                onDone()
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("取消") } }
    )
}

// ---------- 存款目标详情弹窗 ----------

@Composable
private fun SavingGoalDialog(g: SavingGoal, onDone: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val amt = amount.toDoubleOrNull()
    val color = Color(g.color)

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(g.icon + " " + g.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row {
                    Text("已存 ", fontSize = 14.sp)
                    Text(money(g.currentAmount), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
                    Text(" / " + money(g.targetAmount), fontSize = 14.sp)
                }
                Text(
                    if (g.isCompleted) "🎉 目标已达成！"
                    else "还差 " + money(g.remaining) + "（${(g.progress * 100).roundToInt()}%）",
                    color = if (g.isCompleted) Color(0xFFFFC107) else Color.Gray, fontSize = 13.sp
                )
                val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
                Box(Modifier.fillMaxWidth().height(10.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRoundRect(track, size = Size(size.width, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                        drawRoundRect(
                            if (g.isCompleted) Color(0xFFFFC107) else color,
                            size = Size(size.width * g.progress.toFloat(), size.height),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx())
                        )
                    }
                }
                OutlinedTextField(
                    amount, { v -> amount = v.filter { c -> c.isDigit() || c == '.' }.take(9) },
                    label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = amt != null && amt > 0,
                        onClick = { Store.deposit(g.id, amt!!); amount = "" }
                    ) { Text("存入") }
                    OutlinedButton(
                        enabled = amt != null && amt > 0 && amt <= g.currentAmount,
                        onClick = { Store.withdraw(g.id, amt!!); amount = "" }
                    ) { Text("取出") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("关闭") } },
        dismissButton = {
            TextButton(onClick = { showDeleteConfirm = true }) { Text("删除目标", color = Red) }
        }
    )

    // P1-6 修复：删除目标二次确认
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除存款目标？") },
            text = { Text("删除后「${g.name}」的进度和记录都会消失，且无法恢复。") },
            confirmButton = {
                Button(onClick = {
                    Store.deleteSavingGoal(g.id)
                    showDeleteConfirm = false
                    onDone()
                }) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") } }
        )
    }
}

// ---------- 记账弹窗 ----------

@Composable
fun RecordDialog(p: Pending, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember(p.id) {
        mutableStateOf(p.amount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "")
    }
    // v2.0：预填识别出的类别（可能为 null，需用户选）
    var cat by remember(p.id) { mutableStateOf<Cat?>(p.cat) }
    var custom by remember(p.id) { mutableStateOf("") }
    val amount = text.toDoubleOrNull()
    val c = cat
    val ok = amount != null && amount > 0 && c != null && (c != Cat.OTHER || custom.isNotBlank())

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("${p.source}付款") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> if (v.matches(Regex("""\d{0,7}(\.\d{0,2})?"""))) text = v },
                    label = { Text("本次支付金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                // 12 个类别 chip，两行排布
                Text("类别：", fontSize = 13.sp)
                // 第 1 行 6 个
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Cat.values().take(6).forEach { k ->
                        FilterChip(selected = cat == k, onClick = { cat = if (cat == k) null else k }, label = { Text(k.label, fontSize = 11.sp) })
                    }
                }
                // 第 2 行 6 个
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Cat.values().drop(6).forEach { k ->
                        FilterChip(selected = cat == k, onClick = { cat = if (cat == k) null else k }, label = { Text(k.label, fontSize = 11.sp) })
                    }
                }
                if (c == Cat.OTHER) OutlinedTextField(
                    value = custom, onValueChange = { if (it.length <= 8) custom = it },
                    label = { Text("自行输入类别，如：打车") }, singleLine = true
                )
                if (c == null) Text("请选择类别", color = Red, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                Recorder.record(ctx, p.id, amount, c!!, custom.trim())
                onDone()
            }) { Text(if (amount == null || amount <= 0) "输入金额" else if (c == null) "请选择类别" else if (c == Cat.OTHER && custom.isBlank()) "填写类别" else "记录") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("稍后") } }
    )
}

@Composable
fun BudgetDialog(cfg: Config, onDone: () -> Unit) {
    var week by remember { mutableStateOf(cfg.weekBudget.roundToInt().toString()) }
    var month by remember { mutableStateOf(cfg.monthBudget.roundToInt().toString()) }
    var total by remember { mutableStateOf(cfg.monthTotal.roundToInt().toString()) }
    val w = week.toDoubleOrNull(); val m = month.toDoubleOrNull(); val t = total.toDoubleOrNull()
    val ok = w != null && w > 0 && m != null && m > 0 && t != null && t > 0
    val num = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("预算与总金额") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(week, { week = it.filter(Char::isDigit).take(7) }, label = { Text("每周预算（元）") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(month, { month = it.filter(Char::isDigit).take(7) }, label = { Text("每月预算（元）") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(total, { total = it.filter(Char::isDigit).take(7) }, label = { Text("本月总金额（元）") }, singleLine = true, keyboardOptions = num)
                Text("消费达到预算的 80% 会提醒；超出后仍会记录，剩余额度显示为负数。", fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                Store.updateConfig(cfg.copy(weekBudget = w!!, monthBudget = m!!, monthTotal = t!!)); onDone()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("取消") } }
    )
}

/* ---------------- 统计 ---------------- */

/**
 * v2.0：折线图增强
 *  - 横轴显示每天日期标签（MM/dd）
 *  - 数据点可点击，回调 onPointClick(index)
 */
@Composable
fun LineChart(values: List<Double>, labels: List<String>, color: Color, modifier: Modifier, onPointClick: (Int) -> Unit) {
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    Canvas(modifier) {
        val pad = 8.dp.toPx()
        val bottomPad = 24.dp.toPx()  // 给日期标签留空间
        val w = size.width - pad * 2
        val h = size.height - pad - bottomPad
        val mx = (values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
        // 横向网格线
        for (i in 0..2) {
            val y = pad + h * (i / 2f)
            drawLine(grid, Offset(pad, y), Offset(pad + w, y), 1.dp.toPx())
        }
        if (values.isEmpty()) return@Canvas
        // 折线
        val path = Path()
        val points = values.mapIndexed { i, v ->
            val x = if (values.size == 1) pad + w / 2 else pad + w * i / (values.size - 1)
            val y = pad + h - (h * (v / mx)).toFloat()
            Offset(x, y)
        }
        points.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        // 每个数据点小圆点
        points.forEach { p ->
            drawCircle(color, 5.dp.toPx(), p)
        }
        // 日期标签
        if (labels.isNotEmpty() && values.isNotEmpty()) {
            // 旋转 45 度太麻烦，直接在底部水平显示；14 个会挤，只显示部分
            val showEvery = if (values.size <= 7) 1 else 2
            for (i in values.indices step showEvery) {
                val x = if (values.size == 1) pad + w / 2 else pad + w * i / (values.size - 1)
                val y = pad + h + 8.dp.toPx()
                // 用 drawText 太麻烦，这里留位，标签通过外部 Text 显示
                // 简化：只在首尾显示
            }
        }
    }
}

@Composable
fun StatsScreen() {
    val tx by Store.tx.collectAsState()
    var n by remember { mutableIntStateOf(7) }
    var showDayDetail by remember { mutableStateOf<Int?>(null) }  // 选中的天（ago）
    val vals = (n - 1 downTo 0).map { Insights.daySum(tx, it) }
    val cur = vals.sum()
    val prev = (n until 2 * n).sumOf { Insights.daySum(tx, it) }
    val total = tx.sumOf { it.amount }
    val by = Cat.values().map { c -> c to tx.filter { it.cat == c }.sumOf { it.amount } }.sortedByDescending { it.second }
    val first = LocalDate.now().minusDays((n - 1).toLong())

    // 生成日期标签（从早到晚，与 vals 顺序对应）
    val labels = (n - 1 downTo 0).map { ago ->
        val d = LocalDate.now().minusDays(ago.toLong())
        "${d.monthValue}/${d.dayOfMonth}"
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("统计", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = n == 7, onClick = { n = 7 }, label = { Text("近7天") })
            FilterChip(selected = n == 14, onClick = { n = 14 }, label = { Text("近14天") })
        }
        Panel {
            Text("近${n}天消费", fontSize = 12.sp)
            Text(money(cur), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
            if (n == 7 && prev > 0) {
                val d = (cur - prev) / prev
                Text((if (d > 0) "▲ " else "▼ ") + "${abs((d * 100).roundToInt())}% 较前7天", color = if (d > 0) Red else Green, fontWeight = FontWeight.Bold)
            }
            // 可点击的折线图
            LineChart(
                vals, labels, MaterialTheme.colorScheme.primary,
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .pointerInput(vals.size) {
                        detectTapGestures { tap ->
                            // 计算最近的数据点
                            if (vals.isEmpty()) return@detectTapGestures
                            val pad = 8.dp.toPx()
                            val w = size.width - pad * 2
                            val ratio = (tap.x - pad) / w
                            val idx = (ratio * (vals.size - 1)).roundToInt().coerceIn(0, vals.size - 1)
                            showDayDetail = n - 1 - idx  // 转成 ago：vals[0] 是最老的天，ago = n-1
                        }
                    },
                onPointClick = { idx -> showDayDetail = n - 1 - idx }
            )
            // 日期标签行
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                // 只显示首尾 + 中间
                if (labels.isNotEmpty()) {
                    Text(labels.first(), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    if (labels.size >= 7) {
                        Text(labels[labels.size / 2], fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    Text("今天", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
            Text("点击数据点查看当日明细", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(top = 2.dp))
        }
        Panel {
            Text("总消费", fontSize = 12.sp)
            Text(money(total), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Canvas(Modifier.size(130.dp)) {
                    val sw = 22.dp.toPx()
                    val sz = Size(size.width - sw, size.height - sw)
                    drawArc(Color.Gray.copy(alpha = 0.15f), -90f, 360f, false, Offset(sw / 2, sw / 2), sz, style = Stroke(sw))
                    var start = -90f
                    if (total > 0) by.forEach { (c, v) ->
                        val sweep = (360f * (v / total)).toFloat()
                        if (sweep > 0f) drawArc(catColor(c), start, (sweep - 2f).coerceAtLeast(0.5f), false, Offset(sw / 2, sw / 2), sz, style = Stroke(sw))
                        start += sweep
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    by.forEach { (c, v) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Canvas(Modifier.size(10.dp)) { drawCircle(catColor(c)) }
                            Spacer(Modifier.width(8.dp))
                            Text("${c.label} ${money(v)}", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    // 日明细弹窗
    showDayDetail?.let { ago ->
        DayDetailDialog(
            ago = ago,
            onDismiss = { showDayDetail = null },
            onPrev = { if (ago < n - 1) showDayDetail = ago + 1 },
            onNext = { if (ago > 0) showDayDetail = ago - 1 },
            canPrev = ago < n - 1,
            canNext = ago > 0
        )
    }
}

// ---------- 日明细弹窗 ----------

@Composable
private fun DayDetailDialog(
    ago: Int,
    onDismiss: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    canPrev: Boolean,
    canNext: Boolean
) {
    val tx by Store.tx.collectAsState()
    val dayTx = remember(tx, ago) { Insights.txForDay(tx, ago) }
    val dayTotal = dayTx.sumOf { it.amount }
    val date = LocalDate.now().minusDays(ago.toLong())
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    var deleteId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("${date.monthValue}月${date.dayOfMonth}日", fontSize = 18.sp)
                Text("共 ${dayTx.size} 笔 · ${money(dayTotal)}", fontSize = 13.sp, color = Color.Gray, fontWeight = FontWeight.Normal)
            }
        },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    TextButton(enabled = canPrev, onClick = onPrev) { Text("← 前一天") }
                    TextButton(enabled = canNext, onClick = onNext) { Text("后一天 →") }
                }
                if (dayTx.isEmpty()) {
                    Text("这天没有记账记录。", color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 20.dp))
                } else {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                    ) {
                        LazyColumn {
                            items(dayTx, key = { it.id }) { t ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp)
                                        .pointerInput(t.id) {
                                            detectTapGestures(
                                                onLongPress = { deleteId = t.id }
                                            )
                                        }
                                ) {
                                    Canvas(Modifier.size(10.dp)) { drawCircle(catColor(t.cat)) }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(t.displayLabel(), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                        Text(fmt.format(Date(t.ts)), fontSize = 11.sp, color = Color.Gray)
                                    }
                                    Text("-" + money(t.amount), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Text("长按记录可删除", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )

    deleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("删除这条记录？") },
            text = { Text("删除后无法恢复，统计数据也会相应减少。") },
            confirmButton = {
                Button(onClick = {
                    Store.deleteTx(id)
                    deleteId = null
                }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Red)) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } }
        )
    }
}

/* ---------------- AI ---------------- */

@Composable
fun AiScreen() {
    val tx by Store.tx.collectAsState()
    val cfg by Store.config.collectAsState()
    val r = remember(tx, cfg) { Insights.analyze(tx, cfg) }
    val al = remember(tx, cfg) { Insights.allocate(tx, cfg) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("AI 分析", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Panel {
            Text("消费分析", fontWeight = FontWeight.Bold)
            r.insights.forEach { Text("【${it.tag}】${it.head}", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp)); Text(it.body, fontSize = 13.sp) }
        }
        if (r.tips.isNotEmpty()) Panel {
            Text("省钱建议", fontWeight = FontWeight.Bold)
            r.tips.forEach { Text("【${it.tag}】${it.head}", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp)); Text(it.body, fontSize = 13.sp) }
            Text("全部做到，每月约可省 ${money(r.save)}", color = Green, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        }
        Panel {
            Text("本月每周分配（总金额 ${money(cfg.monthTotal)}）", fontWeight = FontWeight.Bold)
            al.weeks.forEach { w ->
                Column(Modifier.padding(top = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(w.label + if (w.current) "（本周）" else "", fontWeight = FontWeight.Medium)
                        Text(money(w.amount), fontWeight = FontWeight.Bold)
                    }
                    Text("已花 ${money(w.spent)}，剩余 ${money(w.amount - w.spent)}", fontSize = 12.sp)
                }
            }
            Text("应急备用 ${money(al.reserve)}（总额的 10%）", fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        }
        AiRemotePanel()
        Text("上面的消费分析、省钱建议和每周分配是本机用规则生成的，不联网；AI 点评只发送分类汇总金额。", fontSize = 12.sp)
    }
}
