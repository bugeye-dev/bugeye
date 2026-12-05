package dev.bugeye.runtime.launcher

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.ContextCompat

/**
 * Listens to the accelerometer and calls [onShake] when [ShakeDetector] sees a shake. The sensor
 * is only registered between [start] and [stop], which [EntryPoints] ties to the app having a
 * started activity, so a backgrounded app costs nothing.
 */
internal class ShakeTrigger(
    context: Context,
    private val onShake: () -> Unit,
) : SensorEventListener {

    private val sensorManager = ContextCompat.getSystemService(context, SensorManager::class.java)
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val detector = ShakeDetector()
    private var registered = false

    fun start() {
        if (registered || sensorManager == null || accelerometer == null) return
        detector.reset()
        registered = sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (!registered) return
        sensorManager?.unregisterListener(this)
        registered = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        if (values.size < 3) return
        val timeMs = event.timestamp / NANOS_PER_MILLI
        if (detector.onSample(values[0], values[1], values[2], timeMs)) onShake()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
