package io.github.bayraminadresi.app_mixer

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider

/** Colors of the Nothing OS volume panel (white pills, grey dots, dark level bar; inverted in dark mode). */
class PanelColors(ctx: Context) {
    private val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val bg = if (dark) Color.parseColor("#1F1F1F") else Color.WHITE
    val dots = if (dark) Color.parseColor("#5C5C5C") else Color.parseColor("#C2C2C2")
    val fill = if (dark) Color.parseColor("#F2F2F2") else Color.parseColor("#2C2E2B")
    val icon = fill
    val red = Color.parseColor("#D71921")
}

private fun View.dp(v: Float) = v * resources.displayMetrics.density

private fun View.roundOutline() {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, view.width / 2f)
        }
    }
    clipToOutline = true
    elevation = dp(3f)
}

/** Round button above a slider (ringer mode, or the app's icon). */
@SuppressLint("ViewConstructor")
class CircleButton(ctx: Context, private val colors: PanelColors) : View(ctx) {
    var icon: Drawable? = null
        set(value) { field = value; invalidate() }
    var tintIcon = true
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.bg }

    init { roundOutline() }

    override fun onDraw(c: Canvas) {
        c.drawCircle(width / 2f, height / 2f, width / 2f, bgPaint)
        val d = icon ?: return
        val s = (if (tintIcon) dp(26f) else dp(30f)).toInt()
        val l = (width - s) / 2
        val t = (height - s) / 2
        d.setBounds(l, t, l + s, t + s)
        if (tintIcon) d.setTint(colors.icon)
        d.draw(c)
    }
}

/**
 * Tall pill slider drawn like the Nothing OS volume slider: grey dots for the empty part,
 * a dark rounded bar for the level. [level] is 0..1. [markAt] draws a red dot (the 100% point).
 */
@SuppressLint("ViewConstructor")
class PillSlider(
    ctx: Context,
    private val colors: PanelColors,
    private val bottomIcon: Drawable?,
    private val showChevron: Boolean,
    private val markAt: Float?,
    private val onChange: (Float) -> Unit,
    private val onTouch: () -> Unit,
    private val onChevron: () -> Unit,
) : View(ctx) {
    var level = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var chevronFlipped = false
        set(value) { field = value; invalidate() }
    var caption: String? = null
        set(value) { field = value; invalidate() }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.bg }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.dots }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.fill }
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.red }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.icon
        textAlign = Paint.Align.CENTER
        textSize = dp(13f)
        isFakeBoldText = true
    }
    private val rect = RectF()

    init { roundOutline() }

    private val trackTop get() = dp(30f)
    private val trackBottom get() = height - dp(if (showChevron) 92f else 62f)
    private val iconCenter get() = height - dp(if (showChevron) 68f else 36f)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val cx = w / 2f
        rect.set(0f, 0f, w, height.toFloat())
        c.drawRoundRect(rect, w / 2f, w / 2f, bgPaint)

        val h = trackBottom - trackTop
        val fillTop = trackBottom - level * h
        val bar = dp(12f)
        if (level > 0f) {
            rect.set(cx - bar / 2, minOf(fillTop, trackBottom - bar), cx + bar / 2, trackBottom)
            c.drawRoundRect(rect, bar / 2, bar / 2, fillPaint)
        }
        // Dots fill the empty part, from the top of the bar upwards.
        val step = dp(9.5f)
        var y = minOf(fillTop, trackBottom) - dp(9f)
        while (y >= trackTop) {
            c.drawCircle(cx, y, dp(2f), dotPaint)
            y -= step
        }
        markAt?.let { m ->
            val my = trackBottom - m * h
            c.drawCircle(cx, my, if (my < fillTop - dp(4f)) dp(2.6f) else dp(1.8f), redPaint)
        }

        val cap = caption
        if (cap != null) {
            c.drawText(cap, cx, iconCenter + textPaint.textSize / 3, textPaint)
        } else bottomIcon?.let { d ->
            val s = dp(24f).toInt()
            d.setBounds((cx - s / 2).toInt(), (iconCenter - s / 2).toInt(), (cx + s / 2).toInt(), (iconCenter + s / 2).toInt())
            d.setTint(colors.icon); d.alpha = 200
            d.draw(c)
        }
        if (showChevron) {
            val d = context.getDrawable(R.drawable.ic_chevron)!!
            val s = dp(26f).toInt()
            val cy = height - dp(30f)
            d.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
            d.setTint(colors.icon)
            c.save()
            if (chevronFlipped) c.rotate(180f, cx, cy)
            d.draw(c)
            c.restore()
        }
    }

    var dragging = false
        private set

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        onTouch()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = e.y < trackBottom + dp(16f)
                if (!dragging) return true
                set(e.y)
            }
            MotionEvent.ACTION_MOVE -> if (dragging) set(e.y)
            MotionEvent.ACTION_UP -> {
                if (!dragging && showChevron && e.y > height - dp(60f)) onChevron()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun set(y: Float) {
        var f = ((trackBottom - y) / (trackBottom - trackTop)).coerceIn(0f, 1f)
        markAt?.let { if (kotlin.math.abs(f - it) < 0.03f) f = it } // easy to land on exactly 100%
        level = f
        onChange(f)
    }
}
