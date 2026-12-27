package app.orbrec

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Size of the whole screen as it is held now. */
@Suppress("DEPRECATION") // The newer way needs a visible window, which a service doesn't have.
fun Context.screenSize(): Point =
    Point().also { getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }

/** The fastest refresh rate the screen has at its current size. */
fun Context.screenRate(): Int = screenRates().maxOrNull() ?: 60

/** All refresh rates the screen has at its current size. */
fun Context.screenRates(): List<Int> {
    val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val now = display.mode
    return display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        .map { it.refreshRate.roundToInt() }.distinct()
}

/** The refresh rate the screen runs at right now. */
fun Context.currentRate(): Int = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).refreshRate.roundToInt()

fun overlayParams(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
    width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    PixelFormat.TRANSLUCENT,
).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }

enum class BallFace { READY, RECORDING, PAUSED }

/** Paints the ball. Also used for the preview in the settings. */
class BallPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private fun mix(color: Int, with: Int, part: Float) = Color.rgb(
        (Color.red(color) + (Color.red(with) - Color.red(color)) * part).toInt(),
        (Color.green(color) + (Color.green(with) - Color.green(color)) * part).toInt(),
        (Color.blue(color) + (Color.blue(with) - Color.blue(color)) * part).toInt(),
    )

    fun draw(canvas: Canvas, size: Float, color: Int, opacity: Int, face: BallFace) {
        val alpha = opacity * 255 / 100
        val mid = size / 2
        val r = mid * .94f
        fill.shader = RadialGradient(
            mid * .7f, mid * .6f, r * 1.4f,
            intArrayOf(mix(color, Color.WHITE, .35f), color, mix(color, Color.BLACK, .4f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP,
        )
        fill.alpha = alpha
        line.alpha = alpha
        solid.alpha = alpha
        canvas.drawCircle(mid, mid, r, fill)
        line.strokeWidth = size * .05f
        canvas.drawCircle(mid, mid, r * .56f, line)
        val s = r * .24f
        when (face) {
            BallFace.READY -> canvas.drawCircle(mid, mid, r * .3f, solid)
            BallFace.RECORDING -> canvas.drawRoundRect(mid - s, mid - s, mid + s, mid + s, s * .3f, s * .3f, solid)
            BallFace.PAUSED -> {
                canvas.drawRect(mid - s, mid - s, mid - s * .3f, mid + s, solid)
                canvas.drawRect(mid + s * .3f, mid - s, mid + s, mid + s, solid)
            }
        }
    }
}

/** The ball that floats over other apps. */
class Ball(private val context: Context, private val onTap: () -> Unit, private val onDoubleTap: () -> Unit, private val onHold: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val place: SharedPreferences = context.getSharedPreferences("ball", Context.MODE_PRIVATE)
    private var view: BallView? = null
    private lateinit var params: WindowManager.LayoutParams
    private var settings = Settings()
    private var glide: ValueAnimator? = null

    /** [visible] false leaves a see-through spot that still reacts to touch. */
    fun show(s: Settings, face: BallFace, opacity: Int = s.ballOpacity, visible: Boolean = true) {
        settings = s
        val size = (s.ballSize * context.resources.displayMetrics.density).toInt()
        var v = view
        if (v == null) {
            v = BallView(context)
            params = overlayParams(size, size, 0).apply { gravity = Gravity.TOP or Gravity.LEFT }
        }
        v.look(s.ballColor, opacity, face, visible)
        params.width = size
        params.height = size
        toPlace()
        if (view == null) { windows.addView(v, params); view = v } else windows.updateViewLayout(v, params)
    }

    fun hide() {
        glide?.cancel()
        view?.let { windows.removeViewImmediate(it) }
        view = null
    }

    /** Keeps the ball on the screen after the phone was turned. */
    fun screenTurned() {
        val v = view ?: return
        glide?.cancel()
        toPlace()
        windows.updateViewLayout(v, params)
    }

    // The place is kept as a share of the free space, so that it fits any orientation.
    private fun toPlace() {
        val screen = context.screenSize()
        params.x = ((screen.x - params.width) * place.getFloat("x", 1f)).toInt()
        params.y = ((screen.y - params.height) * place.getFloat("y", .4f)).toInt()
    }

    private fun settle() {
        val screen = context.screenSize()
        val spaceX = (screen.x - params.width).coerceAtLeast(1)
        val spaceY = (screen.y - params.height).coerceAtLeast(1)
        val from = params.x.coerceIn(0, spaceX)
        val to = if (!settings.ballSnaps) from else if (from * 2 < spaceX) 0 else spaceX
        params.y = params.y.coerceIn(0, spaceY)
        place.edit().putFloat("x", to / spaceX.toFloat()).putFloat("y", params.y / spaceY.toFloat()).apply()
        glide = ValueAnimator.ofInt(params.x, to).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val v = view ?: return@addUpdateListener
                params.x = it.animatedValue as Int
                windows.updateViewLayout(v, params)
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility", "ViewConstructor") // Screen readers use performClick and performLongClick below.
    private inner class BallView(context: Context) : View(context) {
        private val painter = BallPainter()
        private var color = 0
        private var opacity = 100
        private var face = BallFace.READY
        private var visible = true
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0
        private var startY = 0
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { if (visible) performClick(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { if (!visible) onDoubleTap.invoke(); return true }
            override fun onLongPress(e: MotionEvent) { if (visible && !dragging) performLongClick() }
        })

        init {
            contentDescription = "OrbRec"
            isClickable = true
            isLongClickable = true
        }

        fun look(color: Int, opacity: Int, face: BallFace, visible: Boolean) {
            this.color = color; this.opacity = opacity; this.face = face; this.visible = visible
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (visible) painter.draw(canvas, width.toFloat(), color, opacity, face)
        }

        override fun performClick(): Boolean { super.performClick(); onTap(); return true }
        override fun performLongClick(): Boolean { onHold(); return true }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!dragging) gestures.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    glide?.cancel()
                    startX = params.x; startY = params.y; downX = e.rawX; downY = e.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> if (visible) {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        // Otherwise holding the ball still in the middle of a drag would count as a long press.
                        gestures.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                    }
                    if (dragging && view != null) {
                        params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                        windows.updateViewLayout(this, params)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; if (view != null) settle() }
            }
            return true
        }
    }
}

/** Large 3, 2, 1 in the middle of the screen before the recording starts. */
class CountdownView(context: Context, private val color: Int) : View(context) {
    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xcc17151f.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    var number = 0
        set(value) { field = value; invalidate() }
    var total = 1

    override fun onDraw(canvas: Canvas) {
        val mid = width / 2f
        val r = mid * .86f
        canvas.drawCircle(mid, mid, r, back)
        ring.color = color
        ring.strokeWidth = mid * .1f
        canvas.drawArc(mid - r, mid - r, mid + r, mid + r, -90f, 360f * number / total, false, ring)
        text.textSize = mid * .9f
        canvas.drawText(number.toString(), mid, mid - (text.ascent() + text.descent()) / 2, text)
    }
}
