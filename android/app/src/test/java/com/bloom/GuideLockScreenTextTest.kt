package com.bloom

import com.bloom.feature.guide.lockScreenDateText
import com.bloom.feature.guide.lockScreenTimeText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** S-05 잠금화면 안내의 시계 · 날짜 글자(시안: "14:02", "11월 6일 금요일") */
class GuideLockScreenTextTest {

    @Test
    fun `시계는 기기 시간 형식을 따른다`() {
        val now = LocalDateTime.of(2026, 11, 6, 14, 2)
        assertEquals("14:02", lockScreenTimeText(now, is24Hour = true))
        assertEquals("2:02", lockScreenTimeText(now, is24Hour = false))
        assertEquals("9:05", lockScreenTimeText(now.withHour(9).withMinute(5), is24Hour = true))
    }

    @Test
    fun `날짜는 월 일 요일 순서`() {
        assertEquals("11월 6일 금요일", lockScreenDateText(LocalDate.of(2026, 11, 6)))
    }
}
