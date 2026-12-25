package com.johun.rummiassist

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.johun.rummiassist.core.Guide
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 게임 화면 위 화살표(터치는 통과): 지금 할 것은 노랗고 진하게, 다음 것은 희고 흐리게.
 * 한 장은 타일마다 테두리, 묶음은 전체를 하나의 굵은 테두리로 감싸고 "꾹"을 붙인다.
 */
class ArrowView(context: Context) : View(context) {
    private var view: Guide.View? = null
    private var winX = 0
    private var winY = 0
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = 14 * d }
    private val dash = DashPathEffect(floatArrayOf(8 * d, 5 * d), 0f)
    private val loc = IntArray(2)

    /** x, y: 게임 창의 화면상 위치(인식 좌표는 창 기준) */
    fun show(v: Guide.View?, x: Int, y: Int) { view = v; winX = x; winY = y; invalidate() }

    override fun onDraw(c: Canvas) {
        val v = view ?: return
        getLocationOnScreen(loc)
        v.next?.let { draw(c, it, 0xFFFFFF, 0.45f) }
        v.now?.let { draw(c, it, 0xFFEB3B, 1f) }
    }

    private fun box(l: List<com.johun.rummiassist.core.Rect>): RectF {
        val ox = (winX - loc[0]).toFloat(); val oy = (winY - loc[1]).toFloat()
        return RectF(l.minOf { it.left } + ox, l.minOf { it.top } + oy, l.maxOf { it.right } + ox, l.maxOf { it.bottom } + oy)
    }

    private fun draw(c: Canvas, a: Guide.Arrow, rgb: Int, alpha: Float) {
        val main = alpha == 1f; val group = a.from.size > 1
        val col = rgb or ((alpha * 255).toInt() shl 24)
        val r = 6 * d
        val from = box(a.from).apply { if (group) inset(-4 * d, -4 * d) else inset(1 * d, 1 * d) }
        fun outline(b: RectF, w: Float, dashed: Boolean) {
            line.pathEffect = null; line.color = (alpha * 170).toInt() shl 24; line.strokeWidth = w + 3 * d; c.drawRoundRect(b, r, r, line)
            line.pathEffect = if (dashed) dash else null; line.color = col; line.strokeWidth = w; c.drawRoundRect(b, r, r, line)
            line.pathEffect = null
        }
        if (a.to.isNotEmpty()) {
            val to = box(a.to)
            fill.color = rgb or ((alpha * 90).toInt() shl 24); c.drawRoundRect(to, r, r, fill)
            outline(to, 2.5f * d, true)
            outline(from, (if (group) 6 else if (main) 4 else 2) * d, false)
            // 옮길 타일의 숫자를 가리지 않게 테두리에서 시작한다
            val dx = to.centerX() - from.centerX(); val dy = to.centerY() - from.centerY()
            val k = minOf(1f, from.width() / 2 / maxOf(1f, abs(dx)), from.height() / 2 / maxOf(1f, abs(dy)))
            arrow(c, from.centerX() + dx * k, from.centerY() + dy * k, to.centerX(), to.centerY(), col, alpha)
        } else outline(from, 4 * d, false)
        if (group) {
            val w = text.measureText(HOLD) + 12 * d
            fill.color = col; c.drawRoundRect(RectF(from.left, from.top - 20 * d, from.left + w, from.top), 4 * d, 4 * d, fill)
            text.color = (alpha * 255).toInt() shl 24; c.drawText(HOLD, from.left + w / 2, from.top - 5 * d, text)
        }
    }

    private fun arrow(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, col: Int, alpha: Float) {
        val len = hypot(x1 - x0, y1 - y0)
        if (len < 4 * d) return
        val ux = (x1 - x0) / len; val uy = (y1 - y0) / len
        val head = (if (alpha == 1f) 18 else 12) * d
        val ex = x1 - ux * head * 0.6f; val ey = y1 - uy * head * 0.6f
        val tip = Path().apply {
            moveTo(x1, y1)
            lineTo(x1 - ux * head - uy * head * 0.55f, y1 - uy * head + ux * head * 0.55f)
            lineTo(x1 - ux * head + uy * head * 0.55f, y1 - uy * head - ux * head * 0.55f)
            close()
        }
        line.color = (alpha * 170).toInt() shl 24; line.strokeWidth = (if (alpha == 1f) 9 else 5) * d
        c.drawLine(x0, y0, ex, ey, line)
        line.strokeWidth = 4 * d; c.drawPath(tip, line)
        line.color = col; line.strokeWidth = (if (alpha == 1f) 5 else 3) * d
        c.drawLine(x0, y0, ex, ey, line)
        fill.color = col; c.drawPath(tip, fill)
    }

    private companion object { const val HOLD = "꾹 눌러 끌기" }
}

/**
 * 떠 있는 한 줄 창: [루미/LIVE] [등록 전/후] [자동] 안내 문구. 글 길이가 바뀌어도 버튼은 제자리. 분석을 끄면 첫 버튼만 남는다.
 * 끌어서 옮길 수 있고 항상 화면 안에 머문다.
 */
@SuppressLint("ClickableViewAccessibility")
class Bar(private val ctx: Context, private val wm: WindowManager, private val onTouchOutside: () -> Unit, onLive: () -> Unit, onMeld: () -> Unit, onAuto: () -> Unit) {
    private val d = ctx.resources.displayMetrics.density
    private val prefs = AssistService.prefs(ctx)
    private val lp = AssistService.overlayParams(-2, -2, touchable = true).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        x = prefs.getInt("px", (70 * d).toInt()); y = prefs.getInt("py", (8 * d).toInt())
    }
    private val button: TextView = chip(onLive)
    private val message: TextView = chip {}
    private val meld: TextView = chip(onMeld)
    private val auto: TextView = chip(onAuto)
    private val root: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = round(0xEE102040.toInt())
        for (v in listOf(button, meld, auto, message)) addView(v, LinearLayout.LayoutParams(-2, -2).apply { setMargins((3 * d).toInt(), (3 * d).toInt(), (3 * d).toInt(), (3 * d).toInt()) })
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) onTouchOutside(); false }
        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { clamp() } }
    }

    init { message.background = null; wm.addView(root, lp) }

    fun show(live: Boolean, text: String, meldDone: Boolean, autoOn: Boolean, paused: Boolean) {
        set(button, if (live) "LIVE" else "루미", if (live) 0xFF2E7D32.toInt() else 0xFF1F4FA8.toInt())
        for (v in listOf(message, meld, auto)) v.visibility = if (live) View.VISIBLE else View.GONE
        if (message.text.toString() != text) message.text = text
        set(meld, if (meldDone) "등록 후" else "등록 전", if (meldDone) 0x33FFFFFF else 0xFFEF6C00.toInt())
        set(auto, if (!autoOn) "자동 끔" else if (paused) "자동 멈춤" else "자동 켬", if (!autoOn) 0x33FFFFFF else if (paused) 0xFFEF6C00.toInt() else 0xFFC62828.toInt())
        // 크기를 맡기면 시스템이 창 폭을 320dp 로 묶어 글이 잘린다. 필요한 만큼, 화면 폭까지만.
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = minOf(root.measuredWidth, wm.currentWindowMetrics.bounds.width())
        if (lp.width != w) { lp.width = w; wm.updateViewLayout(root, lp) }
    }

    private fun set(v: TextView, s: String, color: Int) {
        if (v.text.toString() == s && v.tag == color) return
        v.text = s; v.tag = color; v.background = round(color)
    }

    fun clamp() {
        if (!root.isAttachedToWindow || root.width == 0) return
        val b = wm.currentWindowMetrics.bounds
        val x = lp.x.coerceIn(0, maxOf(0, b.width() - root.width)); val y = lp.y.coerceIn(0, maxOf(0, b.height() - root.height))
        if (x != lp.x || y != lp.y) { lp.x = x; lp.y = y; wm.updateViewLayout(root, lp) }
    }

    /** 자동 조작 중에는 창 밑의 타일도 집을 수 있게 터치를 통과시킨다. */
    fun touchable(on: Boolean) {
        val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lp.flags = if (on) lp.flags and f.inv() else lp.flags or f
        wm.updateViewLayout(root, lp)
    }

    fun covers(x: Float, y: Float) = x >= lp.x && x < lp.x + root.width && y >= lp.y && y < lp.y + root.height

    fun visible(v: Boolean) { root.visibility = if (v) View.VISIBLE else View.INVISIBLE }
    fun remove() = wm.removeView(root)

    private fun round(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 10 * d }

    /** 누르면 onTap, 끌면 창 이동 */
    private fun chip(onTap: () -> Unit): TextView = TextView(ctx).apply {
        textSize = 14f; setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.DEFAULT_BOLD; isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
        setPadding((9 * d).toInt(), (7 * d).toInt(), (9 * d).toInt(), (7 * d).toInt())
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var x = 0f; var y = 0f; var sx = 0; var sy = 0; var moved = false
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; sx = lp.x; sy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - x) > slop || abs(e.rawY - y) > slop) moved = true
                    if (moved) { lp.x = sx + (e.rawX - x).toInt(); lp.y = sy + (e.rawY - y).toInt(); clamp(); wm.updateViewLayout(root, lp) }
                }
                MotionEvent.ACTION_UP -> if (moved) prefs.edit().putInt("px", lp.x).putInt("py", lp.y).apply() else onTap()
            }
            true
        }
    }
}
