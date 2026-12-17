package com.yoshi0311.cooler.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DutyTest {
    private val day = "20261217"
    private val s = 8 * 60
    private val e = 16 * 60

    private fun item(kind: String, period: String?, status: String? = "승인완료", hidden: Boolean = false, name: String = "가나다", rank: String = "교사") =
        SrvItem(name, rank, kind, period, null, status, hidden, false)

    private fun t(kind: String, period: String?, status: String? = "승인완료", hidden: Boolean = false) =
        Duty.label(item(kind, period, status, hidden), day, s, e)?.text

    @Test fun hours() {
        assertEquals(480 to 960, Duty.hours("08:00~16:00"))
        assertEquals(510 to 990, Duty.hours(" 8:30 ~ 16:30 "))
        assertNull(Duty.hours("08:90~16:00"))
        assertNull(Duty.hours("16:00~08:00"))
        assertNull(Duty.hours("아침"))
    }

    @Test fun wholeDay() {
        assertEquals("출장", t("국내출장(관내)", "2026-12-17 08:00 ~ 2026-12-17 16:00"))
        assertEquals("연가", t("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00"))
        assertEquals("특휴 ~12.31", t("경조사휴가", "2026-12-17 08:00 ~ 2026-12-31 16:00"))
        assertEquals("병가 ~12.19", t("병가", "2026-12-15 08:00 ~ 2026-12-19 16:00"))
        assertEquals("41조", t("근무지외연수(41조)", "2026-12-17 08:00 ~ 2026-12-17 16:00"))
    }

    @Test fun partByTime() {
        assertEquals("조퇴 15:00~", t("육아시간", "2026-12-17 15:00 ~ 2026-12-17 16:00"))
        assertEquals("지각 ~10:00", t("모성보호시간", "2026-12-17 08:00 ~ 2026-12-17 10:00"))
        assertEquals("외출 13:00~14:30", t("연가", "2026-12-17 13:00 ~ 2026-12-17 14:30"))
        assertEquals("조퇴 14:00~", t("조퇴", "2026-12-17 14:00 ~ 2026-12-17 16:00"))
        assertEquals("출장 13:30~", t("국내출장(관내)", "2026-12-17 13:30 ~ 2026-12-17 16:00"))
        assertEquals("출장 9:00~11:00", t("국내출장(관외)", "2026-12-17 09:00 ~ 2026-12-17 11:00"))
        // 근무 시간 밖으로 넘친 것은 자른다
        assertEquals("조퇴 15:00~", t("육아시간", "2026-12-17 15:00 ~ 2026-12-17 17:00"))
        // 오늘 오후부터 여러 날
        assertEquals("조퇴 13:00~12.19", t("연가", "2026-12-17 13:00 ~ 2026-12-19 16:00"))
    }

    @Test fun statusAndHidden() {
        assertEquals("조퇴? 15:00~", t("육아시간", "2026-12-17 15:00 ~ 2026-12-17 16:00", status = "결재중"))
        assertNull(t("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00", status = "반려"))
        assertNull(t("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00", status = "취소"))
        assertEquals("외출", t("외출", "2026-12-17 13:00 ~ 2026-12-17 14:00", hidden = true))
        assertEquals("특휴", t("경조사휴가", "2026-12-17 08:00 ~ 2026-12-31 16:00", hidden = true))
        assertEquals("출장", t("국내출장(관내)", null))
        assertEquals("육아시간", t("육아시간", null))
    }

    @Test fun notToday() {
        assertNull(t("연가", "2026-12-18 08:00 ~ 2026-12-18 16:00"))
        assertNull(t("연가", "2026-12-15 08:00 ~ 2026-12-16 16:00"))
    }

    @Test fun order() {
        val two = listOf(
            item("육아시간", "2026-12-17 15:00 ~ 2026-12-17 16:00"),
            item("외출", "2026-12-17 10:00 ~ 2026-12-17 11:00"),
        )
        // 9시: 둘 다 아직 → 먼저 오는 외출
        assertEquals("외출 10:00~11:00 +1", Duty.chip(two, day, 9 * 60, s, e)!!.text)
        // 12시: 외출은 끝남 → 다음 조퇴가 앞
        assertEquals("조퇴 15:00~ +1", Duty.chip(two, day, 12 * 60, s, e)!!.text)
        // 17시: 다 끝남 → 이른 차례
        assertEquals(listOf("외출 10:00~11:00", "조퇴 15:00~"), Duty.chip(two, day, 17 * 60, s, e)!!.all)
        assertNull(Duty.chip(emptyList(), day, 0, s, e))
        // 사람 창: 결재 중이면 "(상신)", 완료는 표시 없음
        val mixed = listOf(
            item("육아시간", "2026-12-17 15:00 ~ 2026-12-17 16:00", status = "결재중"),
            item("국내출장(관내)", "2026-12-17 08:00 ~ 2026-12-17 16:00"),
        )
        val c = Duty.chip(mixed, day, 9 * 60, s, e)!!
        assertEquals("출장 +1", c.text)
        assertEquals(listOf("출장", "조퇴 15:00~ (상신)"), c.all)
    }

    @Test fun matchByNameAndRank() {
        val people = listOf(
            Person("가나다", "교사", "내선 101", "101", "재실", "1학년"),
            Person("라마바", "부장(겸)", "", "", "재실", "교무"),
            Person("라마바", "교사", "", "", "재실", "2학년"),
            Person("가나다", "교사", "내선 101", "101", "재실", "담임"),      // 같은 사람이 다른 묶음에도
        )
        val items = listOf(
            item("연가", null, name = "가나다", rank = "교사"),
            item("출장", null, name = "라마바", rank = "교사"),
            item("병가", null, name = "없는이", rank = "교사"),
        )
        val m = Duty.match(items, people)
        assertEquals(setOf("가나다|교사", "라마바|교사"), m.keys)
        assertEquals("연가", m["가나다|교사"]!!.single().kind)
    }
}
