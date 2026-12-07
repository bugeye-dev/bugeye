package dev.bugeye.sample

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Shows a hardware bitmap in an ImageView, as Coil and Glide do by default from API 26. */
class ImageActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val image = artwork()
        setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { finish() }) { Text("Back") }
                        Text("Hardware bitmap", style = MaterialTheme.typography.titleMedium)
                    }
                    AndroidView(
                        factory = { context ->
                            ImageView(context).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                setImageBitmap(image)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    private fun artwork(): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader =
            LinearGradient(
                0f,
                0f,
                SIZE.toFloat(),
                SIZE.toFloat(),
                0xFF3D5AFE.toInt(),
                0xFF00BFA5.toInt(),
                Shader.TileMode.CLAMP,
            )
        val canvas = Canvas(bitmap)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 4f, paint)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return bitmap
        return bitmap.copy(Bitmap.Config.HARDWARE, false)
    }

    private companion object {
        const val SIZE = 600
    }
}
