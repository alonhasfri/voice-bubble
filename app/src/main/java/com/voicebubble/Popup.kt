package com.voicebubble

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The look of everything that opens next to the bubble (quick menu, quick phrases, replies, summaries): one panel in
 * the app's light or dark colours, with a title, small round buttons and its content.
 */
object Popup {
    /** A service has no theme of its own; this gives switches and ripples the right light or dark look. */
    fun themed(c: Context): Context = ContextThemeWrapper(c,
        if (Ui.isDark(c)) R.style.App_Dark else R.style.App)

    /** A 40dp round icon button for the panel's corner. */
    fun action(c: Context, res: Int, desc: String, onClick: () -> Unit): View = FrameLayout(c).apply {
        val p = Ui.pal(c)
        background = Ui.rounded(p.track, Ui.dp(c, 20).toFloat())
        addView(Ui.icon(c, res, p.ink), FrameLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)).apply { marginStart = Ui.dp(c, 8) }
        isClickable = true; contentDescription = desc; clipToOutline = true
        Ui.ripple(c, this); setOnClickListener { onClick() }
    }

    fun panel(c: Context, title: String, body: View, actions: List<View>): LinearLayout = LinearLayout(c).apply {
        val p = Ui.pal(c)
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 16))
        background = Ui.rounded(p.card, Ui.dp(c, 28).toFloat(), p.border, Ui.dp(c, 1))
        clipToOutline = true
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.display(c, title, 20f, p.ink).apply { setPaddingRelative(Ui.dp(c, 4), 0, 0, 0) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        actions.forEach { head.addView(it) }
        addView(head)
        addView(body, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(c, 12) })
    }

    /** A pill you can tap; the chosen one is filled. */
    fun pill(c: Context, label: String, on: Boolean, onClick: () -> Unit): TextView = TextView(c).apply {
        val p = Ui.pal(c)
        text = label; textSize = 15f; gravity = Gravity.CENTER; maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(if (on) Color.WHITE else p.ink)
        typeface = if (on) Ui.medium else Typeface.DEFAULT
        minHeight = Ui.dp(c, 42)
        setPadding(Ui.dp(c, 16), Ui.dp(c, 9), Ui.dp(c, 16), Ui.dp(c, 9))
        background = Ui.rounded(if (on) p.accent else if (Ui.isDark(c)) 0xFF2D3350.toInt() else p.track, Ui.dp(c, 21).toFloat())
        isClickable = true; isSelected = on; clipToOutline = true
        Ui.ripple(c, this); setOnClickListener { onClick() }
    }

    /** Lays its children out like words: as many as fit on a line, then the next line. */
    class Flow(c: Context, private val gap: Int = Ui.dp(c, 8)) : ViewGroup(c) {
        private fun place(width: Int, put: Boolean): Int {
            var x = 0; var y = 0; var line = 0
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                if (x > 0 && x + v.measuredWidth > width) { x = 0; y += line + gap; line = 0 }
                if (put) { val l = if (rtl) width - x - v.measuredWidth else x; v.layout(l, y, l + v.measuredWidth, y + v.measuredHeight) }
                x += v.measuredWidth + gap; line = maxOf(line, v.measuredHeight)
            }
            return y + line
        }
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(width, place(width, false))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { place(r - l, true) }
    }

    /** Scrolls only when the content is taller than [max]. */
    class MaxScroll(c: Context, private val max: Int) : ScrollView(c) {
        init { isVerticalScrollBarEnabled = false }
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
    }
}

/**
 * Sound bars on both sides of the bubble on Home: they move like a voice when it's on, a flat line of dots when it's off.
 * [grow]: it was just turned on or off, so they rise from (or sink to) the dots, the middle ones first.
 */
class WaveView(c: Context, private val on: Boolean, private val grow: Boolean = false) : View(c) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val heights = floatArrayOf(.22f, .5f, .34f, .78f, .46f, .9f, .6f, .3f)
    private val colors = Ui.pal(c)
    private var t = 1f
    private var started = false
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (grow && !started) { started = true; Motion.run(0f, 1f, 620) { t = it; invalidate() } }
    }
    override fun onDraw(canvas: android.graphics.Canvas) {
        val w = Ui.dp(context, 5).toFloat(); val step = w * 2.3f
        val half = Ui.dp(context, 70)
        val moves = on && Motion.on
        val now = if (moves) (android.os.SystemClock.uptimeMillis() % 3_600_000L) / 1000.0 else 0.0
        for (side in listOf(-1, 1)) {
            var i = 0
            while (true) {
                val x = width / 2f + side * (half + i * step)
                if (x < w || x > width - w) break
                val fade = 1f - i / 11f
                if (fade <= 0f) break
                // How far this bar is up: 0 = a dot, 1 = its full height.
                val q = ((t * 1.7f) - i * 0.07f).coerceIn(0f, 1f)
                val up = if (on) q else if (grow) 1f - q else 0f
                paint.color = if (up > 0f) colors.accent else colors.hint
                paint.alpha = (255 * fade * (.55f + .45f * up)).toInt()
                val sway = if (moves) (0.78f + 0.22f * kotlin.math.sin(now * 3.4 - i * 0.75)).toFloat() else 1f
                val h = maxOf(w, w + (height * heights[i % heights.size] * (0.45f + 0.55f * fade) * sway - w) * up)
                canvas.drawRoundRect(x - w / 2, height / 2f - h / 2, x + w / 2, height / 2f + h / 2, w / 2, w / 2, paint)
                i++
            }
        }
        if (moves && isShown) postInvalidateDelayed(33)
    }
}
