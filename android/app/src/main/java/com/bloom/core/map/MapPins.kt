package com.bloom.core.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap

/**
 * 지도 핀 그림을 코드로 그린다(PNG 파일을 따로 만들 필요 없음).
 * 색: 일반 핀 = 네이비, 선택 핀 = 더 크고 진한 네이비 + 하늘색 테두리, 내 위치 = 파란 점(UI 설계서 3장 색).
 * 내 위치는 휴대폰 방향을 알면 점 위쪽으로 부채꼴(전방)을 더한 그림을 쓴다. 두 그림 모두 점이 한가운데라 가운데를 기준점으로 붙인다.
 * 비트맵은 한 번만 만들고 재사용한다(지도를 다시 그릴 때마다 만들면 느려짐).
 */
object MapPins {
    private val cache = mutableMapOf<String, Bitmap>()

    private fun dp(context: Context, v: Float) = v * context.resources.displayMetrics.density

    /** [number] 가 있으면 원 가운데에 흰 번호(주변 S-06 번호 핀 = 목록 번호) */
    fun pin(context: Context, selected: Boolean, number: String? = null): Bitmap = cache.getOrPut("pin-$selected-$number") {
        val w = dp(context, if (selected) 34f else 26f)
        val h = w * 1.33f
        val bmp = createBitmap(w.toInt(), h.toInt())
        val canvas = Canvas(bmp)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (selected) 0xFF1E2F42.toInt() else 0xFF2F4B6B.toInt() }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 2f)
            color = if (selected) 0xFFB7D6F2.toInt() else 0xFFFFFFFF.toInt()
        }
        val r = w / 2
        val tail = Path().apply {
            moveTo(r * 0.35f, r * 1.5f)
            lineTo(r * 1.65f, r * 1.5f)
            lineTo(r, h)
            close()
        }
        canvas.drawPath(tail, fill)
        canvas.drawCircle(r, r, r - ring.strokeWidth, fill)
        canvas.drawCircle(r, r, r - ring.strokeWidth, ring)
        number?.let {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textSize = dp(context, if (selected) 15f else 12f)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            // 기준선을 글자 높이의 절반만큼 내려서 원 중심에 세로 가운데 맞춤
            canvas.drawText(it, r, r - (text.descent() + text.ascent()) / 2, text)
        }
        bmp
    }

    fun myLocation(context: Context): Bitmap = cache.getOrPut("me") {
        val s = dp(context, 22f)
        val bmp = createBitmap(s.toInt(), s.toInt())
        drawMyLocationDot(context, Canvas(bmp), s / 2, s / 2)
        bmp
    }

    /** 내 위치 점 + 위쪽(북)을 향한 부채꼴. 지도에서 휴대폰 방향만큼 돌려 붙인다 */
    fun myLocationWithHeading(context: Context): Bitmap = cache.getOrPut("me-heading") {
        val s = dp(context, HEADING_PIN_SIZE_DP)
        val bmp = createBitmap(s.toInt(), s.toInt())
        val canvas = Canvas(bmp)
        val c = s / 2
        val coneRadius = c
        // 가운데는 진하고 끝으로 갈수록 투명해지는 파란 부채꼴(70도)
        val cone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(c, c, coneRadius, 0xCC4F7FC0.toInt(), 0x004F7FC0, Shader.TileMode.CLAMP)
        }
        canvas.drawArc(RectF(c - coneRadius, c - coneRadius, c + coneRadius, c + coneRadius), -90f - 35f, 70f, true, cone)
        drawMyLocationDot(context, canvas, c, c)
        bmp
    }

    /** 반투명 원 + 흰 테두리 네이비 점(지름 22dp) */
    private fun drawMyLocationDot(context: Context, canvas: Canvas, cx: Float, cy: Float) {
        val r = dp(context, 11f)
        canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x506A93C5 })
        canvas.drawCircle(cx, cy, r * 0.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F4B6B.toInt() })
        canvas.drawCircle(
            cx, cy, r * 0.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 2f)
                color = 0xFFFFFFFF.toInt()
            },
        )
    }

    /** 부채꼴 포함 내 위치 그림 한 변(dp). 부채꼴 반지름 = 절반 */
    private const val HEADING_PIN_SIZE_DP = 72f
}
