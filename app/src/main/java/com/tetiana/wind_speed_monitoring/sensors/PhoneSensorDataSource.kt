package com.tetiana.wind_speed_monitoring.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import com.tetiana.wind_speed_monitoring.sensors.model.SensorValidator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.sample
import kotlin.math.sqrt

//
//  Джерело даних зі справжніх сенсорів телефону.
//
//  Як це працює.
//  1. SensorManager дає доступ до апаратного сенсора за типом (Sensor.TYPE_...).
//  2. callbackFlow перетворює SensorEventListener на холодний Flow.
//     Listener реєструється, коли хтось почав збирати потік,
//     і знімається в awaitClose, коли збір зупинився. Так сенсор не розряджає батарею
//     на закритому екрані.
//  3. Кожне показання проходить SensorValidator. Некоректне значення
//     ми не відкидаємо мовчки, а позначаємо isValid = false, щоб UI показав збій.
//  4. sample(SAMPLE_MS) обмежує частоту. Сенсор може давати 50 подій за секунду,
//     а UI достатньо 4 оновлень
//
@OptIn(FlowPreview::class)
class PhoneSensorDataSource(context: Context) {

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    // Який тип апаратного сенсора потрібен для кожного SensorKind
    private fun androidTypes(kind: SensorKind): List<Int> = when (kind) {
        SensorKind.VIBRATION -> listOf(Sensor.TYPE_ACCELEROMETER)
        SensorKind.ROTATION -> listOf(Sensor.TYPE_GYROSCOPE)
        SensorKind.HEADING -> listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD)
        SensorKind.PRESSURE -> listOf(Sensor.TYPE_PRESSURE)
        SensorKind.LIGHT -> listOf(Sensor.TYPE_LIGHT)
        SensorKind.AMBIENT_TEMP -> listOf(Sensor.TYPE_AMBIENT_TEMPERATURE)
        else -> emptyList()
    }

    // Сенсор доступний, якщо телефон має всі потрібні апаратні датчики
    fun isAvailable(kind: SensorKind): Boolean {
        val types = androidTypes(kind)
        return types.isNotEmpty() && types.all { sensorManager.getDefaultSensor(it) != null }
    }

    fun observe(kind: SensorKind): Flow<SensorSample> {
        if (!isAvailable(kind)) return emptyFlow()
        val flow = if (kind == SensorKind.HEADING) observeHeading() else observeSingle(kind)
        return flow.sample(SAMPLE_MS)
    }

    // Один апаратний сенсор
    private fun observeSingle(kind: SensorKind): Flow<SensorSample> = callbackFlow {
        val sensor = sensorManager.getDefaultSensor(androidTypes(kind).first())
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(toSample(kind, event.values))
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { sensorManager.unregisterListener(listener) }
    }

    //
    //  Азимут потребує двох сенсорів одночасно.
    //  Акселерометр каже, де низ, магнітометр каже, де північ.
    //  getRotationMatrix і getOrientation рахують з них кут повороту телефону
    //
    private fun observeHeading(): Flow<SensorSample> = callbackFlow {
        val gravity = FloatArray(3)
        val geomagnetic = FloatArray(3)
        var hasGravity = false
        var hasMagnetic = false
        val rotation = FloatArray(9)
        val orientation = FloatArray(3)

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        event.values.copyInto(gravity, endIndex = 3)
                        hasGravity = true
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        event.values.copyInto(geomagnetic, endIndex = 3)
                        hasMagnetic = true
                    }
                }
                if (hasGravity && hasMagnetic && SensorManager.getRotationMatrix(rotation, null, gravity, geomagnetic)) {
                    SensorManager.getOrientation(rotation, orientation)
                    val degrees = (Math.toDegrees(orientation[0].toDouble()) + 360) % 360
                    trySend(build(SensorKind.HEADING, degrees, geomagnetic.toList()))
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI)
        sensorManager.registerListener(listener, sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD), SensorManager.SENSOR_DELAY_UI)
        awaitClose { sensorManager.unregisterListener(listener) }
    }

    //
    //  Перетворення сирих values у значення для користувача.
    //  Для акселерометра беремо модуль вектора мінус сила тяжіння.
    //  Тоді телефон у спокої показує майже 0, а тряска дає більше значення.
    //  Для гіроскопа беремо модуль кутової швидкості
    //
    private fun toSample(kind: SensorKind, values: FloatArray): SensorSample = when (kind) {
        SensorKind.VIBRATION -> {
            val magnitude = magnitude(values)
            build(kind, kotlin.math.abs(magnitude - SensorManager.GRAVITY_EARTH), values.take(3))
        }
        SensorKind.ROTATION -> build(kind, magnitude(values), values.take(3))
        else -> build(kind, values[0].toDouble())
    }

    private fun build(kind: SensorKind, value: Double, axes: List<Float> = emptyList()): SensorSample {
        // Перевіряємо сире значення. Округлення перетворило б NaN на 0
        val valid = SensorValidator.isValid(kind, value)
        return SensorSample(
            kind = kind,
            value = if (valid) Math.round(value * 100) / 100.0 else value,
            timestamp = System.currentTimeMillis(),
            axes = axes,
            isValid = valid
        )
    }

    private fun magnitude(v: FloatArray): Double =
        sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())

    companion object {
        const val SAMPLE_MS = 250L
    }
}
