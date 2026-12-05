package dev.bugeye.runtime.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.theme.BugeyeTheme

/**
 * Owns the floating bubbles: one [BubbleView] on the decor view of each resumed host activity (more
 * than one in multi-window). It is never attached to [BugeyeHostActivity], which is what hides it
 * while the tools are open.
 */
internal class FloatingBubble(
    private val context: Context,
    private val onOpen: (Activity) -> Unit,
) {
    private val preferences = BugeyeStorage.uiPreferences(context)

    private val attached = LinkedHashMap<Activity, BubbleView>()
    private var hiddenUntilRestart = false

    init {
        // Warm the preferences file so the first show does not wait on the disk.
        EntryIo.run { preferences.contains(KEY_RIGHT) }
    }

    /** Shows the bubble on [activity] if it is allowed to appear there. Main thread only. */
    fun show(activity: Activity) {
        if (hiddenUntilRestart || activity is BugeyeHostActivity) return
        if (attached[activity]?.isAttachedToWindow == true) return
        detach(activity)
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val bubble = BubbleView(activity, loadPosition(), ::savePosition) {
            hiddenUntilRestart = true
            hide()
        }
        bubble.setOnClickListener { onOpen(activity) }
        decor.addView(
            bubble,
            FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx, Gravity.TOP or Gravity.START),
        )
        attached[activity] = bubble
    }

    /** Removes the bubble from [activity], or from every activity when [activity] is null. */
    fun hide(activity: Activity? = null) {
        if (activity != null) detach(activity) else attached.keys.toList().forEach(::detach)
    }

    private fun detach(activity: Activity) {
        attached.remove(activity)?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    private fun loadPosition(): BubblePosition = BubblePosition(
        onRight = preferences.getBoolean(KEY_RIGHT, BubblePosition.DEFAULT.onRight),
        yFraction = preferences.getFloat(KEY_Y, BubblePosition.DEFAULT.yFraction),
    )

    private fun savePosition(position: BubblePosition) {
        preferences.edit {
            putBoolean(KEY_RIGHT, position.onRight)
            putFloat(KEY_Y, position.yFraction)
        }
    }

    companion object {
        private const val KEY_RIGHT = "bubble_on_right"
        private const val KEY_Y = "bubble_y_fraction"
    }
}

/**
 * The bubble itself: a plain [View] so it works in any activity, Compose or not. It rests against
 * a side edge, can be dragged, and reports where it was dropped.
 */
@SuppressLint("ViewConstructor")
internal class BubbleView(
    context: Context,
    private var position: BubblePosition,
    private val onDropped: (BubblePosition) -> Unit,
    private val onLongPressed: () -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density
    val sizePx: Int = (SIZE_DP * density).toInt()
    private val marginPx = (MARGIN_DP * density).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 18, 18, 23) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 16 * density
        textAlign = Paint.Align.CENTER
    }

    private val exclusionRect = Rect()
    private val exclusionRects = listOf(exclusionRect)

    private var downRawX = 0f
    private var downRawY = 0f
    private var downLeft = 0f
    private var downTop = 0f
    private var dragging = false
    private var longPressed = false
    private val longPress = Runnable {
        longPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPressed()
    }

    private val relayout = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (!dragging) placeAtRest() }

    init {
        contentDescription = "Open Bugeye developer tools. Long press to hide until the app restarts."
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        elevation = 6 * density
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        // TalkBack announces the role; a plain View has none.
        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        })
        ViewCompat.addAccessibilityAction(this, "Hide Bugeye bubble until restart") { _, _ ->
            onLongPressed()
            true
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            if (!dragging) post { placeAtRest() }
            insets
        }
        val accent = BugeyeTheme.accent.toArgb()
        label.color = accent
        ring.color = accent
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? View)?.addOnLayoutChangeListener(relayout)
        placeAtRest()
        ViewCompat.requestApplyInsets(this)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // The bubble rests inside the back-gesture zone; keep the system from stealing its touches.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exclusionRect.set(0, 0, right - left, bottom - top)
            systemGestureExclusionRects = exclusionRects
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(longPress)
        (parent as? View)?.removeOnLayoutChangeListener(relayout)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r - density, fill)
        canvas.drawCircle(r, r, r - density, ring)
        canvas.drawText("{ }", r, r - (label.descent() + label.ascent()) / 2f, label)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                downLeft = translationX
                downTop = translationY
                dragging = false
                longPressed = false
                handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                    dragging = true
                    handler.removeCallbacks(longPress)
                }
                if (dragging) {
                    val (x, y) = BubbleGeometry.clamp(downLeft + dx, downTop + dy, area(), sizePx)
                    translationX = x
                    translationY = y
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                when {
                    longPressed -> Unit
                    dragging -> drop()
                    else -> performClick()
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                if (dragging) drop()
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun drop() {
        position = BubbleGeometry.snap(translationX, translationY, area(), sizePx)
        onDropped(position)
        val (x, y) = BubbleGeometry.place(position, area(), sizePx, marginPx)
        animate().translationX(x.toFloat()).translationY(y.toFloat()).setDuration(SNAP_MS).start()
    }

    private fun placeAtRest() {
        val parentView = parent as? View ?: return
        if (parentView.width == 0 || parentView.height == 0) return
        val (x, y) = BubbleGeometry.place(position, area(), sizePx, marginPx)
        animate().cancel()
        translationX = x.toFloat()
        translationY = y.toFloat()
    }

    /** The window minus system bars and display cutouts. */
    private fun area(): BubbleArea {
        val parentView = parent as? View
        val width = parentView?.width ?: 0
        val height = parentView?.height ?: 0
        val insets = ViewCompat.getRootWindowInsets(this)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        return BubbleArea(
            left = insets?.left ?: 0,
            top = insets?.top ?: 0,
            right = width - (insets?.right ?: 0),
            bottom = height - (insets?.bottom ?: 0),
        )
    }

    private companion object {
        const val SIZE_DP = 52
        const val MARGIN_DP = 8
        const val SNAP_MS = 180L
    }
}
