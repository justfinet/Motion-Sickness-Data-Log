package com.carsick.recorder.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * 环形倒计时进度 View。
 *
 * 视觉：背景灰环 + 前景进度环（从顶部顺时针填充）+ 中间倒计时文字。
 * - progress = 0：空环（刚过上一个节点，倒计时刚开始）
 * - progress = 1：环满（倒计时到达，即将触发下一次询问）
 *
 * [overlayAlpha] 整体控制透明度（0.1~1），实时生效。
 */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 12f
        color = 0x55FFFFFF
    }
    private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 12f
        color = 0xFFFFC107.toInt() // 琥珀色，比白色更醒目
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 32f
        textAlign = Paint.Align.CENTER
    }
    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x88000000.toInt() // 半透明黑底，让白色文字在任何背景上都清晰
    }
    private val rect = RectF()

    /** 0..1，环的填充比例。 */
    var progress: Float = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    /** 中间显示的倒计时文本，如 "04:32"。 */
    var centerText: String = "--:--"
        set(value) { field = value; invalidate() }

    /** 整体透明度 0.1~1。 */
    var overlayAlpha: Float = 1f
        set(value) { field = value.coerceIn(0.1f, 1f); invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val inset = fgPaint.strokeWidth / 2f + 3f
        val r = (min(width, height) / 2f) - inset
        rect.set(cx - r, cy - r, cx + r, cy + r)

        bgPaint.alpha = ((0x55) * overlayAlpha).toInt()
        fgPaint.alpha = (0xFF * overlayAlpha).toInt()
        textPaint.alpha = (0xFF * overlayAlpha).toInt()
        backdropPaint.alpha = ((0x88) * overlayAlpha).toInt()

        // 半透明黑底圆，让白色文字在任何背景上都清晰可见。
        canvas.drawCircle(cx, cy, r, backdropPaint)
        canvas.drawArc(rect, -90f, 360f, false, bgPaint)
        canvas.drawArc(rect, -90f, 360f * progress, false, fgPaint)

        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(centerText, cx, baseline, textPaint)
    }
}
