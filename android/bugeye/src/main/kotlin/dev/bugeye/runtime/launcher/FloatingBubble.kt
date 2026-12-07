package dev.bugeye.runtime.launcher

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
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
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Never attached to [BugeyeHostActivity], which is what hides the bubble while the tools are open. */
internal class FloatingBubble(
    private val context: Context,
    private val onOpen: (Activity, View, BubblePosition) -> Unit,
    private val onShow: (Activity) -> Unit = {},
) {
    private val appContext = context
    private val mainHandler = Handler(Looper.getMainLooper())

    // Filled off the main thread, so showing the bubble never waits on the disk.
    @Volatile
    private var preferences: SharedPreferences? = null
    private var position: BubblePosition? = null
    private val waiting = LinkedHashSet<Activity>()

    private val attached = LinkedHashMap<Activity, BubbleView>()
    private var hiddenUntilRestart = false
    private val counter = FailureCounter(processStartMillis())
    private var latest: List<Failure> = emptyList()
    private var watcher: Job? = null

    init {
        EntryIo.run {
            val prefs = BugeyeStorage.uiPreferences(appContext)
            val loaded = BubblePosition(
                onRight = prefs.getBoolean(KEY_RIGHT, BubblePosition.DEFAULT.onRight),
                yFraction = prefs.getFloat(KEY_Y, BubblePosition.DEFAULT.yFraction),
            )
            preferences = prefs
            mainHandler.post {
                if (position == null) position = loaded
                waiting.toList().also { waiting.clear() }.forEach(::show)
            }
        }
    }

    /** Shows the bubble on [activity] if it is allowed to appear there. Main thread only. */
    fun show(activity: Activity) {
        if (hiddenUntilRestart || activity is BugeyeHostActivity) return
        if (attached[activity]?.isAttachedToWindow == true) return
        val start = position ?: run {
            waiting += activity
            return
        }
        detach(activity)
        onShow(activity)
        val decor = activity.window?.decorView as? ViewGroup ?: return
        lateinit var bubble: BubbleView
        bubble = BubbleView(
            activity,
            start,
            ::savePosition,
            object : BubbleHost {
                override fun peekItems(): List<Failure> {
                    val hub = BugeyeHub.instance ?: return emptyList()
                    return Failures.latest(hub.traffic.exchanges.value, hub.crashLog.records.value)
                }

                override fun open(target: FailureTarget?) {
                    counter.acknowledge(latest)
                    bubble.signal(0)
                    PanelRequest.pending = target
                    onOpen(activity, bubble, bubble.restingPosition)
                }

                override fun hide() {
                    hiddenUntilRestart = true
                    this@FloatingBubble.hide()
                }
            },
        )
        bubble.setOnClickListener { bubble.host.open(null) }
        decor.addView(
            bubble,
            FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx, Gravity.TOP or Gravity.START),
        )
        attached[activity] = bubble
        bubble.signal(counter.count)
        watchFailures()
        // The panel closes first, then the bubble comes back, so the two never overlap.
        if (BubbleOrigin.returned()) bubble.reappear()
    }

    /** One collector for every bubble: a failure while the panel is closed signals once, never while it is open. */
    private fun watchFailures() {
        if (watcher != null) return
        val hub = BugeyeHub.instance ?: return
        watcher = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            combine(hub.traffic.exchanges, hub.crashLog.records, Failures::all).collect { failures ->
                latest = failures
                if (BugeyeHostActivity.current != null) {
                    counter.acknowledge(failures)
                } else if (counter.update(failures)) {
                    attached.values.forEach { it.signal(counter.count) }
                }
            }
        }
    }

    fun hide(activity: Activity? = null) {
        if (activity != null) detach(activity) else attached.keys.toList().forEach(::detach)
    }

    private fun detach(activity: Activity) {
        waiting -= activity
        attached.remove(activity)?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    private fun savePosition(saved: BubblePosition) {
        position = saved
        val prefs = preferences ?: return
        prefs.edit {
            putBoolean(KEY_RIGHT, saved.onRight)
            putFloat(KEY_Y, saved.yFraction)
        }
    }

    companion object {
        /** Failures recorded before this process started are history, not news. */
        private fun processStartMillis(): Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            System.currentTimeMillis() - SystemClock.elapsedRealtime() + Process.getStartElapsedRealtime()
        } else {
            System.currentTimeMillis()
        }

        private const val KEY_RIGHT = "bubble_on_right"
        private const val KEY_Y = "bubble_y_fraction"
    }
}

/** What the bubble asks of whoever owns it. */
internal interface BubbleHost {
    /** The failures the peek lists, newest first. */
    fun peekItems(): List<Failure>

    /** Opens the panel, at [target] when given. */
    fun open(target: FailureTarget?)

    /** Hides the bubble until the app restarts. */
    fun hide()
}

/** A plain [View] so it works in any activity, Compose or not. */
@SuppressLint("ViewConstructor")
internal class BubbleView(
    context: Context,
    private var position: BubblePosition,
    private val onDropped: (BubblePosition) -> Unit,
    val host: BubbleHost,
) : View(context) {

    private val density = resources.displayMetrics.density
    val sizePx: Int = (SIZE_DP * density).toInt()
    private val marginPx = (MARGIN_DP * density).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())
    private val reducedMotion get() = BugeyeMotion.reduced(context)
    private var tracker: VelocityTracker? = null
    private var springX: SpringAnimation? = null
    private var springY: SpringAnimation? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 16 * density
        textAlign = Paint.Align.CENTER
    }

    private val errorColor = BugeyeTheme.colors.danger.toArgb()
    private val normalRing = BugeyeTheme.colors.accent.toArgb()
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = errorColor }
    private val badgeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BugeyeTheme.colors.canvas.toArgb() }
    private val badgeLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 10 * density
        textAlign = Paint.Align.CENTER
    }
    private var badgeCount = 0
    private var badgeScale = 0f
    private var ringAnimator: ValueAnimator? = null
    private val badgeProperty = object : FloatPropertyCompat<BubbleView>("badge") {
        override fun getValue(view: BubbleView) = view.badgeScale

        override fun setValue(view: BubbleView, value: Float) {
            view.badgeScale = value
            view.invalidate()
        }
    }

    private val exclusionRect = Rect()
    private val exclusionRects = listOf(exclusionRect)

    private var downRawX = 0f
    private var downRawY = 0f
    private var downLeft = 0f
    private var downTop = 0f
    private var dragging = false
    private var longPressed = false
    private var hideTarget: HideTarget? = null
    private var engaged = false
    private var peek: PeekCard? = null
    private val longPress = Runnable {
        longPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        startPeek()
    }

    // Only a new window size moves it: adding or removing the cross also lays the window out, mid-animation.
    private val relayout = OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        val resized = right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
        if (resized && !dragging) placeAtRest()
    }

    init {
        contentDescription =
            "Open Bugeye developer tools. Touch and hold to peek at recent failures. Drag to the cross to hide."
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
        ViewCompat.setAccessibilityDelegate(
            this,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            },
        )
        ViewCompat.addAccessibilityAction(this, "Hide Bugeye bubble until restart") { _, _ ->
            host.hide()
            true
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            if (!dragging) post { placeAtRest() }
            insets
        }
        // The host app's resolved accent: it fills the bubble, and the glyph sits on it.
        val colors = BugeyeTheme.colors
        fill.color = colors.accent.toArgb()
        label.color = colors.onAccent.toArgb()
        ring.color = colors.accent.toArgb()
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
        handler.removeCallbacks(showTarget)
        removeTarget()
        peek?.let { (it.parent as? ViewGroup)?.removeView(it) }
        peek = null
        stopSprings()
        releaseTracker()
        (parent as? View)?.removeOnLayoutChangeListener(relayout)
        super.onDetachedFromWindow()
    }

    /** Shows [count] failures: the ring eases to the error colour and the badge pops in once, then stays still. */
    fun signal(count: Int) {
        val before = badgeCount
        badgeCount = count
        contentDescription = describe(count)
        when {
            count == 0 && before == 0 -> Unit
            count == 0 -> clearSignal()
            before == 0 -> showSignal()
            else -> invalidate()
        }
    }

    private fun describe(count: Int) = if (count == 0) {
        "Open Bugeye developer tools. Touch and hold to peek at recent failures. Drag to the cross to hide."
    } else {
        "Open Bugeye developer tools, ${if (count == 1) "1 new failure" else "$count new failures"}."
    }

    private fun showSignal() {
        ringAnimator?.cancel()
        if (reducedMotion) {
            ring.color = errorColor
            badgeScale = 1f
            invalidate()
            return
        }
        ringAnimator = ValueAnimator.ofArgb(ring.color, errorColor).apply {
            duration = BugeyeMotion.BUBBLE_RING_MS
            addUpdateListener {
                ring.color = it.animatedValue as Int
                invalidate()
            }
            start()
        }
        SpringAnimation(this, badgeProperty, 1f).apply {
            setStartValue(0f)
            spring.dampingRatio = BugeyeMotion.BADGE_DAMPING
            spring.stiffness = BugeyeMotion.BADGE_STIFFNESS
            start()
        }
    }

    private fun clearSignal() {
        ringAnimator?.cancel()
        if (reducedMotion) {
            ring.color = normalRing
            badgeScale = 0f
            invalidate()
            return
        }
        ringAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = BugeyeMotion.BADGE_CLEAR_MS
            addUpdateListener {
                val t = it.animatedValue as Float
                badgeScale = t
                ring.color = ArgbEvaluator().evaluate(t, normalRing, errorColor) as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r - density, fill)
        canvas.drawCircle(r, r, r - density, ring)
        canvas.drawText("{ }", r, r - (label.descent() + label.ascent()) / 2f, label)
        if (badgeScale > 0f) drawBadge(canvas)
    }

    private fun drawBadge(canvas: Canvas) {
        val radius = BADGE_DP * density * badgeScale
        // The view clips at its bounds, so leave room for the edge and the pop's overshoot.
        val inset = (BADGE_DP + BADGE_EDGE_DP + 1) * density
        val cx = width - inset
        val cy = inset
        canvas.drawCircle(cx, cy, radius + BADGE_EDGE_DP * density * badgeScale, badgeEdge)
        canvas.drawCircle(cx, cy, radius, badgeFill)
        if (badgeScale > 0.6f) {
            val text = if (badgeCount > 9) "9+" else badgeCount.toString()
            canvas.drawText(text, cx, cy - (badgeLabel.descent() + badgeLabel.ascent()) / 2f, badgeLabel)
        }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                stopSprings()
                downLeft = translationX
                downTop = translationY
                tracker = VelocityTracker.obtain().also { track(it, event) }
                dragging = false
                longPressed = false
                handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                tracker?.let { track(it, event) }
                if (longPressed) {
                    // Sliding after the peek opened picks a row; the bubble itself stays put.
                    peek?.let { it.highlight(it.rowAt(event.rawX, event.rawY)) }
                    return true
                }
                if (!dragging && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                    dragging = true
                    handler.removeCallbacks(longPress)
                    lift(true)
                    handler.postDelayed(showTarget, HIDE_TARGET_DELAY_MS)
                }
                if (dragging) follow(downLeft + dx, downTop + dy)
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                tracker?.let { track(it, event) }
                when {
                    longPressed -> endPeek(event.rawX, event.rawY, open = true)
                    dragging && engaged -> hideOntoTarget()
                    dragging -> drop()
                    else -> performClick()
                }
                finishTouch()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                when {
                    longPressed -> endPeek(event.rawX, event.rawY, open = false)
                    dragging -> drop()
                }
                finishTouch()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun finishTouch() {
        handler.removeCallbacks(showTarget)
        removeTarget()
        dragging = false
        engaged = false
        releaseTracker()
    }

    /** Moves with the finger, unless the cross is close enough to hold it. */
    private fun follow(left: Float, top: Float) {
        val (x, y) = BubbleGeometry.clamp(left, top, area(), sizePx)
        val target = hideTarget
        if (target == null) {
            stopSprings()
            translationX = x
            translationY = y
            return
        }
        val goal = targetCentre(target)
        val dx = x + sizePx / 2f - goal.first
        val dy = y + sizePx / 2f - goal.second
        val near = dx * dx + dy * dy <= (HideTarget.MAGNET_DP * density).let { it * it }
        when {
            near && !engaged -> {
                engaged = true
                target.engaged = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                pullTo(goal.first - sizePx / 2f, goal.second - sizePx / 2f)
            }

            !near && engaged -> {
                engaged = false
                target.engaged = false
                pullTo(x, y)
            }

            !near -> {
                stopSprings()
                translationX = x
                translationY = y
            }
        }
    }

    private fun pullTo(x: Float, y: Float) {
        if (reducedMotion) {
            translationX = x
            translationY = y
            return
        }
        springX = pull(DynamicAnimation.TRANSLATION_X, x)
        springY = pull(DynamicAnimation.TRANSLATION_Y, y)
    }

    private fun pull(property: DynamicAnimation.ViewProperty, target: Float) = SpringAnimation(this, property).apply {
        spring = SpringForce(target).apply {
            dampingRatio = BugeyeMotion.SPATIAL_DAMPING
            stiffness = BugeyeMotion.SPATIAL_FAST_STIFFNESS
        }
        start()
    }

    private fun targetCentre(target: HideTarget): Pair<Float, Float> =
        (target.translationX + target.sizePx / 2f) to (target.translationY + target.sizePx / 2f)

    /** The cross appears at the bottom centre once the drag has gone on a moment. */
    private val showTarget = Runnable {
        val decor = parent as? ViewGroup ?: return@Runnable
        val target = HideTarget(context)
        val area = area()
        // Beneath the bubble and lower in z, so the held bubble always covers the cross.
        decor.addView(
            target,
            decor.indexOfChild(this).coerceAtLeast(0),
            FrameLayout.LayoutParams(target.sizePx, target.sizePx, Gravity.TOP or Gravity.START),
        )
        target.translationX = area.left + (area.width - target.sizePx) / 2f
        target.translationY = area.bottom - target.sizePx - TARGET_LIFT_DP * density
        if (reducedMotion) {
            target.alpha = 1f
        } else {
            target.animate().alpha(
                1f,
            ).setDuration(BugeyeMotion.FAST.toLong()).start()
        }
        hideTarget = target
    }

    private fun removeTarget() {
        val target = hideTarget ?: return
        hideTarget = null
        target.animate().cancel()
        (target.parent as? ViewGroup)?.removeView(target)
    }

    /** Dropped on the cross: the bubble shrinks away and stays hidden until the app restarts. */
    private fun hideOntoTarget() {
        lift(false)
        if (reducedMotion) {
            host.hide()
        } else {
            animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(BugeyeMotion.FAST.toLong()).withEndAction {
                host.hide()
            }.start()
        }
    }

    private fun startPeek() {
        val decor = parent as? ViewGroup ?: return
        val card = PeekCard(context, host.peekItems())
        decor.addView(
            card,
            FrameLayout.LayoutParams(
                card.widthPx,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ),
        )
        val area = area()
        val gap = 8 * density
        card.translationX = if (position.onRight) translationX - card.widthPx - gap else translationX + sizePx + gap
        card.translationY = (translationY + sizePx / 2f - card.heightPx / 2f)
            .coerceIn(area.top.toFloat(), maxOf(area.top.toFloat(), area.bottom - card.heightPx.toFloat()))
        card.pivotX = if (position.onRight) card.widthPx.toFloat() else 0f
        card.pivotY = (translationY + sizePx / 2f - card.translationY)
        if (reducedMotion) {
            card.alpha = 1f
        } else {
            card.alpha = 0f
            card.scaleX = PEEK_FROM_SCALE
            card.scaleY = PEEK_FROM_SCALE
            card.animate().alpha(1f).setDuration(BugeyeMotion.FAST.toLong()).start()
            for (property in listOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y)) {
                SpringAnimation(card, property, 1f).apply {
                    spring.dampingRatio = BugeyeMotion.SPATIAL_DAMPING
                    spring.stiffness = BugeyeMotion.SPATIAL_STIFFNESS
                    start()
                }
            }
        }
        peek = card
    }

    /** Lifting on a row opens that failure; lifting anywhere else only closes the card. */
    private fun endPeek(rawX: Float, rawY: Float, open: Boolean) {
        val card = peek ?: return
        peek = null
        val chosen = if (open) card.failureAt(card.rowAt(rawX, rawY)) else null
        card.animate().cancel()
        if (chosen != null || reducedMotion) {
            (card.parent as? ViewGroup)?.removeView(card)
        } else {
            card.animate().alpha(0f).setDuration(BugeyeMotion.FADE_OUT.toLong())
                .withEndAction { (card.parent as? ViewGroup)?.removeView(card) }.start()
        }
        chosen?.let { host.open(it.target) }
    }

    val restingPosition: BubblePosition get() = position

    /** Fades in once the panel has finished closing into it. */
    fun reappear() {
        if (reducedMotion) return
        alpha = 0f
        // Its own animator: placing the bubble cancels animate(), which left it invisible.
        ObjectAnimator.ofFloat(this, ALPHA, 1f).apply {
            startDelay = BugeyeMotion.CLOSE_MS
            duration = BugeyeMotion.BUBBLE_RETURN_MS
            start()
        }
    }

    /** Carries the fling into a soft spring toward the edge it was heading for. */
    private fun drop() {
        val velocity = tracker?.run {
            computeCurrentVelocity(1000)
            xVelocity to yVelocity
        } ?: (0f to 0f)
        position = BubbleGeometry.snap(translationX, translationY, area(), sizePx, velocity.first, velocity.second)
        onDropped(position)
        val (x, y) = BubbleGeometry.place(position, area(), sizePx, marginPx)
        lift(false)
        if (reducedMotion) {
            translationX = x.toFloat()
            translationY = y.toFloat()
        } else {
            springX = settle(DynamicAnimation.TRANSLATION_X, x.toFloat(), velocity.first)
            springY = settle(DynamicAnimation.TRANSLATION_Y, y.toFloat(), velocity.second)
        }
    }

    private fun settle(property: DynamicAnimation.ViewProperty, target: Float, velocity: Float) =
        SpringAnimation(this, property).apply {
            spring = SpringForce(target).apply {
                dampingRatio = BugeyeMotion.BUBBLE_SNAP_DAMPING
                stiffness = BugeyeMotion.BUBBLE_SNAP_STIFFNESS
            }
            setStartVelocity(velocity)
            start()
        }

    /** Scales up and raises the shadow while held. */
    private fun lift(up: Boolean) {
        val scale = if (up) BugeyeMotion.BUBBLE_LIFT_SCALE else 1f
        val raise = if (up) RAISE_DP * density else 0f
        if (reducedMotion) {
            scaleX = scale
            scaleY = scale
            translationZ = raise
        } else {
            animate().scaleX(scale).scaleY(scale).translationZ(raise).setDuration(BugeyeMotion.BUBBLE_LIFT_MS).start()
        }
    }

    private fun stopSprings() {
        springX?.cancel()
        springY?.cancel()
        springX = null
        springY = null
    }

    /** Positions as screen coordinates, since the view itself moves under the finger. */
    private fun track(tracker: VelocityTracker, event: MotionEvent) {
        val raw = MotionEvent.obtain(event)
        raw.setLocation(event.rawX, event.rawY)
        tracker.addMovement(raw)
        raw.recycle()
    }

    private fun releaseTracker() {
        tracker?.recycle()
        tracker = null
    }

    private fun placeAtRest() {
        val parentView = parent as? View ?: return
        if (parentView.width == 0 || parentView.height == 0) return
        val (x, y) = BubbleGeometry.place(position, area(), sizePx, marginPx)
        animate().cancel()
        stopSprings()
        translationX = x.toFloat()
        translationY = y.toFloat()
    }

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
        const val RAISE_DP = 6
        const val HIDE_TARGET_DELAY_MS = 300L
        const val TARGET_LIFT_DP = 24
        const val PEEK_FROM_SCALE = 0.9f
        const val BADGE_DP = 8
        const val BADGE_EDGE_DP = 2
    }
}
