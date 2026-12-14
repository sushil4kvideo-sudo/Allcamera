package com.example.hardware.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class SensorInventoryItem(
    val type: Int,
    val name: String,
    val vendor: String,
    val maxRange: Float
)

data class LiveSensorReading(
    val accelerometer: Triple<Float, Float, Float>? = null,
    val gyroscope: Triple<Float, Float, Float>? = null,
    val magnetometer: Triple<Float, Float, Float>? = null,
    val proximityCm: Float? = null
)

class SensorBridge(context: Context) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun listHostSensors(): List<SensorInventoryItem> =
        sensorManager.getSensorList(Sensor.TYPE_ALL).map { s ->
            SensorInventoryItem(
                type = s.type,
                name = s.name,
                vendor = s.vendor,
                maxRange = s.maximumRange
            )
        }

    fun observePrimarySensors(): Flow<LiveSensorReading> = callbackFlow {
        var latest = LiveSensorReading()

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                latest = when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER ->
                        latest.copy(accelerometer = Triple(event.values[0], event.values[1], event.values[2]))
                    Sensor.TYPE_GYROSCOPE ->
                        latest.copy(gyroscope = Triple(event.values[0], event.values[1], event.values[2]))
                    Sensor.TYPE_MAGNETIC_FIELD ->
                        latest.copy(magnetometer = Triple(event.values[0], event.values[1], event.values[2]))
                    Sensor.TYPE_PROXIMITY ->
                        latest.copy(proximityCm = event.values[0])
                    else -> latest
                }
                trySend(latest)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val types = listOf(
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_PROXIMITY
        )
        types.forEach { type ->
            sensorManager.getDefaultSensor(type)?.let { sensor ->
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        }

        awaitClose {
            sensorManager.unregisterListener(listener)
        }
    }
}
