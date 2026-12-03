package com.bloom.core.location

import android.content.Context
import android.hardware.GeomagneticField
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
import com.bloom.core.model.LatLng
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 휴대폰을 든 사람이 바라보는 방위(도, 진북 = 0 · 시계 방향). 지도 내 위치의 전방 표시와 잠금화면 도보 화살표가 쓴다.
 * 회전 벡터 센서를 화면이 보이는 동안(ON_START ~ ON_STOP)만 켠다. 화면이 꺼지면 센서도 꺼져 안내 중 배터리(NFR-04)에 영향이 없다.
 * 센서가 없거나, [enabled] 가 false 이거나, 센서 값을 믿을 수 없으면 null(전방 표시·화살표를 숨김).
 * 센서는 자북 기준이라 [declinationAt](현재 위치)의 편각만큼 돌려 지도·경로와 같은 진북 기준으로 맞춘다(서울은 약 8도).
 */
@Composable
fun rememberDeviceHeading(enabled: Boolean = true, declinationAt: LatLng? = null): Float? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var heading by remember { mutableStateOf<Float?>(null) }
    // 편각은 수십 km 를 가야 1도 남짓 바뀌므로 위치를 0.1도 단위로 묶어 다시 계산을 줄인다
    val declinationKey = declinationAt?.let { (it.latitude * 10).roundToInt() to (it.longitude * 10).roundToInt() }
    val declination = remember(declinationKey) {
        declinationAt?.let {
            GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), 0f, System.currentTimeMillis()).declination
        } ?: 0f
    }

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
                // values[4] = 기기가 추정한 방향 오차(라디안). 없으면 -1 → 그때는 센서 상태(accuracy)로 판단
                val accuracyRadians = event.values.getOrNull(4) ?: -1f
                val unreliable = if (accuracyRadians >= 0f) {
                    accuracyRadians > MAX_HEADING_ERROR_RADIANS
                } else {
                    event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
                }
                if (unreliable) {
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
    return heading?.let { HeadingMath.normalize(it + declination) }
}

/** 기기가 알려 준 방향 오차가 이보다 크면(약 45도) 믿지 않는다 */
private const val MAX_HEADING_ERROR_RADIANS = 0.785f

/** 회전 벡터 → 사용자가 휴대폰을 들고 바라보는 방위(도, 자북 기준). 화면이 가로로 돌아가 있으면 그만큼 축을 바꿔 계산한다 */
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
    return HeadingMath.forwardAzimuth(remapped)
}

object HeadingMath {
    /** 화면 오른쪽 변이 이보다 수평에 가까우면(수평 성분 0.5 = 60도 이내) 그 방향으로 앞을 정한다 */
    private const val MIN_RIGHT_EDGE_HORIZONTAL = 0.5f

    /**
     * [r] = 기기 축 → 세계 축(동, 북, 위) 회전 행렬(3x3, 행 우선). 0열 = 화면 오른쪽 변(x), 1열 = 윗변(y), 2열 = 화면 바깥(z).
     * 앞 = 오른쪽 변의 수평 방향을 왼쪽으로 90도 돌린 방향. 눕혀 들든 세워 들든, 윗변을 축으로 옆으로 기울여도 그대로다
     * (윗변만 쓰면 세워 들 때 흔들리고, 윗변 + 뒷면을 더하면 옆으로 기울일 때 틀어진다).
     * 오른쪽 변이 거의 수직이면(화면 회전을 잠그고 가로로 세워 듦) 화면이 사람을 보고 있으므로 뒷면 방향을 앞으로 쓴다.
     */
    fun forwardAzimuth(r: FloatArray): Float {
        val rightEast = r[0]
        val rightNorth = r[3]
        val (east, north) = if (hypot(rightEast, rightNorth) >= MIN_RIGHT_EDGE_HORIZONTAL) {
            -rightNorth to rightEast
        } else {
            -r[2] to -r[5]
        }
        return normalize(Math.toDegrees(atan2(east.toDouble(), north.toDouble())).toFloat())
    }

    /** 0 이상 360 미만으로 */
    fun normalize(degrees: Float): Float = (((degrees % 360) + 360) % 360).let { if (it >= 360f) 0f else it }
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
