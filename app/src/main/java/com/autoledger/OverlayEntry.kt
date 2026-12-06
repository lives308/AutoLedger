package com.autoledger

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 付款后直接弹在屏幕顶部的记账窗口：黑色圆角卡片，可输入金额、选类别、点记录。
 * 用「显示在其他应用上层」权限，直接从检测服务里弹出，不需要先打开 App。
 * 没授权或关闭了弹窗时，仍然有系统通知兜底。
 *
 * v2.0 变更：
 *  - 类别从 4 个扩展为 12 个，改为两行布局（每行 6 个）
 *  - cat 预填：若 PaymentParser 识别出类别，默认选中
 */
object OverlayEntry {
    private var root: View? = null
    private var wm: WindowManager? = null
    /** v2.3：弹窗自动收起，避免一张没人理的卡片把后续所有弹窗吃掉 */
    private var autoClose: Runnable? = null
    private const val AUTO_CLOSE_MS = 60_000L

    fun canShow(ctx: Context): Boolean = Settings.canDrawOverlays(ctx) && Store.popupOn.value

    fun show(ctx: Context, p: Pending) {
        val app = ctx.applicationContext
        Handler(Looper.getMainLooper()).post {
            if (!canShow(app)) {
                // 没权限就别默默失败，给一条能点去开权限的通知
                Store.guardNote.value = if (!Settings.canDrawOverlays(app)) "缺少悬浮窗权限，弹窗已退回通知栏" else "弹窗开关已关闭"
                Notifier.postOverlayBlocked(app, if (!Settings.canDrawOverlays(app)) "未授予「显示在其他应用上层」权限" else null)
                return@post
            }
            // v2.3：上一笔还没关掉时，直接换成新的，而不是把自己的弹窗吞掉
            if (root != null) dismissNow()
            try {
                build(app, p)
            } catch (e: Exception) {
                dismissNow()
                Store.guardNote.value = "弹窗弹出失败：" + (e.message ?: e.javaClass.simpleName)
                Notifier.postOverlayBlocked(app, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun scheduleAutoClose() {
        cancelAutoClose()
        val r = Runnable { dismiss() }
        autoClose = r
        Handler(Looper.getMainLooper()).postDelayed(r, AUTO_CLOSE_MS)
    }

    private fun cancelAutoClose() {
        autoClose?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        autoClose = null
    }

    private fun dismissNow() {
        cancelAutoClose()
        val r = root ?: return
        root = null
        try { wm?.removeView(r) } catch (_: Exception) { }
    }

    private fun dismiss() {
        val r = root ?: return
        root = null
        cancelAutoClose()
        r.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(180).withEndAction {
            try { wm?.removeView(r) } catch (_: Exception) { }
        }.start()
    }

    private fun sanitize(t: String): String {
        var v = t.filter { it.isDigit() || it == '.' }
        val i = v.indexOf('.')
        if (i >= 0) v = v.substring(0, i + 1) + v.substring(i + 1).replace(".", "").take(2)
        return v.take(9)
    }

    private fun build(ctx: Context, p: Pending) {
        val d = ctx.resources.displayMetrics
        fun px(v: Int) = (v * d.density).toInt()
        val white = Color.WHITE
        val mute = Color.argb(160, 255, 255, 255)
        val line = Color.argb(70, 255, 255, 255)
        var cat: Cat? = p.cat  // v2.0：预填识别出的类别
        var refresh: () -> Unit = {}

        fun rounded(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = px(r).toFloat() }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(18), px(20), px(16))
            background = rounded(Color.BLACK, 32)
            elevation = px(12).toFloat()
        }

        card.addView(TextView(ctx).apply {
            text = "检测到一笔付款 · ${p.source}"
            setTextColor(mute); textSize = 13f
        })

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, px(4))
        }
        row.addView(TextView(ctx).apply { text = "¥"; setTextColor(mute); textSize = 26f })
        val amt = EditText(ctx).apply {
            setTextColor(white); setHintTextColor(line); hint = "0.00"
            textSize = 38f; typeface = Typeface.DEFAULT_BOLD; background = null
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(); setPadding(px(8), 0, 0, 0)
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        p.amount?.let { amt.setText(if (it % 1.0 == 0.0) it.toLong().toString() else it.toString()) }
        row.addView(amt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        card.addView(View(ctx).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, 1))

        // v2.0：12 个类别 chip，分两行，每行 6 个
        val allCats = Cat.values()
        val chipsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(12), 0, 0)
        }
        val chipViews = mutableListOf<TextView>()
        // 第 1 行：0-5
        val row1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until 6) {
            val c = allCats[i]
            val tv = TextView(ctx).apply {
                text = c.label; gravity = Gravity.CENTER; textSize = 12f
                setPadding(0, px(8), 0, px(8))
                setOnClickListener { cat = if (cat == c) null else c; refresh() }
            }
            row1.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = px(6)
            })
            chipViews += tv
        }
        chipsContainer.addView(row1)
        // 第 2 行：6-11
        val row2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(6), 0, 0) }
        for (i in 6 until 12) {
            val c = allCats[i]
            val tv = TextView(ctx).apply {
                text = c.label; gravity = Gravity.CENTER; textSize = 12f
                setPadding(0, px(8), 0, px(8))
                setOnClickListener { cat = if (cat == c) null else c; refresh() }
            }
            row2.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 6) leftMargin = px(6)
            })
            chipViews += tv
        }
        chipsContainer.addView(row2)
        card.addView(chipsContainer)

        val custom = EditText(ctx).apply {
            hint = "自行输入类别，如：打车"
            setTextColor(white); setHintTextColor(mute); textSize = 14f
            background = rounded(Color.argb(30, 255, 255, 255), 12)
            setPadding(px(14), px(10), px(14), px(10)); setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(8))
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            visibility = View.GONE
        }
        card.addView(custom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })

        val later = TextView(ctx).apply {
            text = "稍后"; gravity = Gravity.CENTER; setTextColor(white); textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.argb(30, 255, 255, 255), 16)
            setPadding(0, px(13), 0, px(13))
            setOnClickListener { dismiss() }
        }
        val go = TextView(ctx).apply {
            gravity = Gravity.CENTER; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF04281C.toInt())
            background = rounded(0xFF34D399.toInt(), 16)
            setPadding(0, px(13), 0, px(13))
        }
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(14), 0, 0) }
        actions.addView(later, LinearLayout.LayoutParams(px(96), -2))
        actions.addView(go, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(8) })
        card.addView(actions)

        refresh = {
            chipViews.forEachIndexed { i, v ->
                val sel = cat == Cat.values()[i]
                v.setTextColor(if (sel) Color.BLACK else white)
                v.background = GradientDrawable().apply {
                    setColor(if (sel) white else Color.TRANSPARENT)
                    setStroke(px(1), if (sel) white else line)
                    cornerRadius = px(14).toFloat()
                }
            }
            custom.visibility = if (cat == Cat.OTHER) View.VISIBLE else View.GONE
            val a = amt.text.toString().toDoubleOrNull()
            val label = when {
                a == null || a <= 0 -> "输入金额"
                cat == null -> "请选择类别"
                cat == Cat.OTHER && custom.text.isBlank() -> "填写类别"
                else -> "记录"
            }
            go.text = label
            val ok = label == "记录"
            go.alpha = if (ok) 1f else 0.35f
            go.isEnabled = ok
        }

        amt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString() ?: ""
                val clean = sanitize(t)
                if (clean != t) { amt.setText(clean); amt.setSelection(clean.length) }
                refresh()
            }
        })
        custom.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { refresh() }
        })
        go.setOnClickListener {
            val a = amt.text.toString().toDoubleOrNull()
            val c = cat
            if (a != null && a > 0 && c != null && (c != Cat.OTHER || custom.text.isNotBlank())) {
                Recorder.record(ctx, p.id, a, c, custom.text.toString().trim())
                dismiss()
            }
        }
        refresh()

        val w = minOf(d.widthPixels - px(24), px(400))
        val lp = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = px(44)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        val manager = ctx.getSystemService(WindowManager::class.java)
        wm = manager
        manager.addView(card, lp)
        root = card
        // v2.3：60 秒没人操作自动收起，留一条待记录在通知和首页里
        scheduleAutoClose()

        // 像灵动岛一样从顶部弹出
        card.alpha = 0f; card.scaleX = 0.6f; card.scaleY = 0.6f
        card.pivotX = w / 2f; card.pivotY = 0f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(480)
            .setInterpolator(OvershootInterpolator(1.2f)).start()

        if (p.amount == null) {
            amt.postDelayed({
                amt.requestFocus()
                ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(amt, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }, 350)
        }
    }
}
