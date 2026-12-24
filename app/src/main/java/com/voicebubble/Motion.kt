package com.voicebubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's animations. All of them go through Android's animators, so they're skipped when "Remove animations" is on
 * in the phone's accessibility settings.
 */
object Motion {
    val on get() = ValueAnimator.areAnimatorsEnabled()

    fun run(from: Float, to: Float, ms: Long, curve: android.animation.TimeInterpolator = DecelerateInterpolator(), end: () -> Unit = {}, step: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms; interpolator = curve
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(a: Animator) { stopped = true }
                override fun onAnimationEnd(a: Animator) { if (!stopped) { step(to); end() } }
            })
            step(from)
            start()
        }

    /** The children slide up and fade in, one just after the other. */
    fun rise(group: ViewGroup, dy: Int = 18, gap: Long = 35, ms: Long = 260, first: Long = 0) {
        if (!on) return
        for (i in 0 until group.childCount) {
            val v = group.getChildAt(i)
            v.alpha = 0f; v.translationY = Ui.dp(group.context, dy).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(first + gap * minOf(i, 9)).setDuration(ms).setInterpolator(DecelerateInterpolator(1.8f)).start()
        }
    }

    /** Rings and sparks that fly out of the middle once. */
    class Burst(c: Context, private val color: Int, private val from: Float, private val sparks: Int = 12) : View(c) {
        private var t = 1f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun play(ms: Long = 650, end: () -> Unit = {}) { run(0f, 1f, ms, DecelerateInterpolator(1.6f), end) { t = it; invalidate() } }
        override fun onDraw(c: Canvas) {
            if (t <= 0f || t >= 1f) return
            val cx = width / 2f; val cy = height / 2f
            val d = resources.displayMetrics.density
            val far = minOf(width, height) / 2f - 3 * d
            paint.color = color
            paint.style = Paint.Style.STROKE
            for (late in floatArrayOf(0f, 0.22f)) {
                val q = (t - late) / (1f - late)
                if (q <= 0f) continue
                paint.strokeWidth = 4 * d * (1f - q) + 0.5f * d
                paint.alpha = (200 * (1f - q)).toInt()
                c.drawCircle(cx, cy, from + (far - from) * q, paint)
            }
            paint.style = Paint.Style.FILL
            paint.alpha = (255 * (1f - t)).toInt()
            for (i in 0 until sparks) {
                val a = Math.PI * 2 * i / sparks + 0.3
                val r = from + (far - from) * t * (if (i % 2 == 0) 1f else 0.78f)
                c.drawCircle(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), (if (i % 2 == 0) 2.6f else 1.8f) * d * (1.2f - t), paint)
            }
        }
    }
}
