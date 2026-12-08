@file:OptIn(ExperimentalBugeyeApi::class)

package dev.bugeye.runtime.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import dev.bugeye.ExperimentalBugeyeApi
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.TopBar
import dev.bugeye.tools.BugeyeScreenScope
import dev.bugeye.tools.CustomTool
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** An app screen registered with `BugeyeScreens`. */
internal class ScreenTool(
    override val id: String,
    override val title: String,
    override val section: String,
    val content: @Composable (BugeyeScreenScope) -> Unit,
) : CustomTool

/** Bugeye's top bar over the app's own content, which keeps its own theme. */
@Composable
internal fun ToolScreenPage(screen: ScreenTool, onBack: () -> Unit) {
    val context = LocalContext.current
    val back by rememberUpdatedState(onBack)
    val scope = remember(screen) {
        object : BugeyeScreenScope {
            private val main = Handler(Looper.getMainLooper())

            override fun close() {
                main.post { back() }
            }

            override fun showMessage(text: String) {
                main.post { Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show() }
            }
        }
    }
    var failure by remember(screen) { mutableStateOf<String?>(null) }
    // The app's composition runs on this one's dispatcher and frame clock, so it pauses and is tested with it.
    val parent = rememberCoroutineScope().coroutineContext
    Column(modifier = Modifier.fillMaxSize().background(BugeyeTheme.colors.canvas)) {
        TopBar(title = screen.title, onBack = onBack)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val message = failure
            if (message != null) {
                EmptyState(Symbol.Error, "This screen stopped", message, tone = ToneKind.Danger)
            } else {
                AndroidView(
                    factory = { GuardedComposeHost(it, parent) { error -> failure = ToolRunner.messageOf(error) } },
                    update = { host -> host.setContent { screen.content(scope) } },
                    onRelease = GuardedComposeHost::release,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * Hosts the app's composable in its own composition, so that what it throws while composing, measuring,
 * drawing, handling input or running effects stops this screen instead of the host app.
 */
@SuppressLint("ViewConstructor")
internal class GuardedComposeHost(
    context: Context,
    parent: CoroutineContext,
    private val onFailure: (Throwable) -> Unit,
) : FrameLayout(context) {

    private val handler = CoroutineExceptionHandler { _, error -> fail(error) }
    private val coroutineContext = parent.minusKey(Job) + handler
    private val recomposer = Recomposer(coroutineContext)
    private val scope = CoroutineScope(coroutineContext + Job())
    private var content: (@Composable () -> Unit)? = null
    private var failed = false

    // Posted: a view added during its parent's attach is attached later, outside this class, so the first
    // composition would run unguarded.
    private val child = ComposeView(context).apply {
        setParentCompositionContext(recomposer)
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                post(::compose)
            }

            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    init {
        addView(child)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
    }

    fun setContent(content: @Composable () -> Unit) {
        this.content = content
        compose()
    }

    private fun compose() {
        val next = content ?: return
        if (failed || !child.isAttachedToWindow) return
        guard { child.setContent(next) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (failed || !guard { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!failed) guard { super.onLayout(changed, left, top, right, bottom) }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!failed) guard { super.dispatchDraw(canvas) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (failed) return true
        var handled = true
        guard { handled = super.dispatchTouchEvent(event) }
        return handled
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (failed) return false
        var handled = false
        guard { handled = super.dispatchKeyEvent(event) }
        return handled
    }

    fun release() {
        scope.cancel()
        recomposer.cancel()
        runCatching { child.disposeComposition() }
    }

    private inline fun guard(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (error: Throwable) {
        fail(error)
        false
    }

    private fun fail(error: Throwable) {
        if (failed) return
        failed = true
        BugeyeStorage.warn("An app screen failed: $error")
        // Out of the frame or event that threw, so the broken composition is never touched again.
        post {
            runCatching { removeView(child) }
            release()
        }
        onFailure(error)
    }
}
