@file:OptIn(ExperimentalBugeyeApi::class)

package dev.bugeye.runtime.tools

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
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
    Column(modifier = Modifier.fillMaxSize().background(BugeyeTheme.colors.canvas)) {
        TopBar(title = screen.title, onBack = onBack)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { screen.content(scope) }
    }
}
