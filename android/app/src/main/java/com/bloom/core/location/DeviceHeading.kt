package com.bloom.core.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * 휴대폰 윗변이 가리키는 방위(도, 북 = 0 · 시계 방향). 지도 내 위치의 전방 표시와 잠금화면 도보 화살표가 쓴다.
 * 회전 벡터 센서를 화면이 보이는 동안(ON_START ~ ON_STOP)만 켠다. 화면이 꺼지면 센서도 꺼져 안내 중 배터리(NFR-04)에 영향이 없다.
 * 센서가 없거나, [enabled] 가 false 이거나, 기기가 알려 준 방향 오차가 크면 null(전방 표시·화살표를 숨김).
 */
@Composable
fun rememberDeviceHeading(enabled: Boolean = true): Float? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var heading by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(context, lifecycleOwner, enabled) {
        val sensorManager = context.getSystemService(SensorManager::class.java)
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (!enabled || sensorManager == null || sensor == null) {
            heading = null
            return@DisposableEffect onDispose { }
        }
        val smoother = HeadingSmoother()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // values[4] = 기기가 추정한 방향 오차(라디안). 없으면 -1
                val accuracyRadians = event.values.getOrNull(4) ?: -1f
                if (accuracyRadians > MAX_HEADING_ERROR_RADIANS) {
                    smoother.reset()
                    heading = null
                    return
                }
                smoother.update(azimuthDegrees(context, event.values))?.let { heading = it }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                Lifecycle.Event.ON_STOP -> {
                    sensorManager.unregisterListener(listener)
                    smoother.reset()
                    heading = null
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer) // 이미 STARTED 면 바로 ON_START 가 와서 등록된다
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sensorManager.unregisterListener(listener)
            heading = null
        }
    }
    return heading
}

/** 기기가 알려 준 방향 오차가 이보다 크면(약 45도) 믿지 않는다 */
private const val MAX_HEADING_ERROR_RADIANS = 0.785f

/**
 * 회전 벡터 → 사용자가 휴대폰을 들고 바라보는 방위(도). 화면이 가로로 돌아가 있으면 그만큼 축을 바꿔 계산한다.
 * 눕혀 들면 화면 윗변이, 세워 들면 휴대폰 뒷면이 앞이다. 둘을 더한 방향을 쓰면 어떤 기울기로 들어도 앞을 가리킨다
 * (윗변만 쓰면 세워 들었을 때 윗변이 하늘을 향해 방위가 크게 흔들린다).
 */
private fun azimuthDegrees(context: Context, rotationVector: FloatArray): Float {
    val rotation = FloatArray(9)
    SensorManager.getRotationMatrixFromVector(rotation, rotationVector.copyOf(minOf(rotationVector.size, 4)))
    val (axisX, axisY) = when (ContextCompat.getDisplayOrDefault(context).rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
    val remapped = FloatArray(9)
    SensorManager.remapCoordinateSystem(rotation, axisX, axisY, remapped)
    // remapped = 기기 축 → 세계 축(동, 북, 위). 1열 = 화면 윗변(y), 2열 = 화면 바깥(z). 앞 = 윗변 + 뒷면(-z)의 수평 성분
    val east = remapped[1] - remapped[2]
    val north = remapped[4] - remapped[5]
    return ((Math.toDegrees(atan2(east.toDouble(), north.toDouble())) + 360) % 360).toFloat()
}

/**
 * 센서 방위를 부드럽게 만든다. 359도와 1도 사이를 넘나들 때 평균이 180도로 튀지 않게 각도를 sin·cos 로 나눠 평균 낸다.
 * 바뀐 양이 [minChange] 보다 작으면 null 을 돌려줘 화면을 다시 그리지 않는다.
 */
class HeadingSmoother(private val alpha: Double = 0.2, private val minChange: Float = 2f) {
    private var sinAvg = 0.0
    private var cosAvg = 0.0
    private var started = false
    private var lastEmitted: Float? = null

    fun update(degrees: Float): Float? {
        val r = Math.toRadians(degrees.toDouble())
        if (!started) {
            sinAvg = sin(r)
            cosAvg = cos(r)
            started = true
        } else {
            sinAvg += alpha * (sin(r) - sinAvg)
            cosAvg += alpha * (cos(r) - cosAvg)
        }
        val smoothed = ((Math.toDegrees(atan2(sinAvg, cosAvg)) + 360) % 360).toFloat()
        val last = lastEmitted
        if (last != null && angleDistance(last, smoothed) < minChange) return null
        lastEmitted = smoothed
        return smoothed
    }

    fun reset() {
        started = false
        lastEmitted = null
    }

    private fun angleDistance(a: Float, b: Float): Float {
        val d = ((a - b) % 360 + 360) % 360
        return if (d > 180) 360 - d else d
    }
}
