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

    // 8:10 시작 50분 수업 10분 쉬고 4교시 뒤 점심 60분 — 1교시 490~540 … 5교시 780~830, 6교시 840~890, 7교시 900~950
    private val times = (1..7).map { p -> (490 + (p - 1) * 60 + if (p > 4) 50 else 0).let { it to it + 50 } }

    private fun slots(vararg items: SrvItem) = Duty.slots(items.toList(), day, times, s, e)

    @Test fun slotsRepeatEveryPeriod() {
        val all = slots(item("국내출장(관내)", "2026-12-17 08:00 ~ 2026-12-17 16:00"))
        assertEquals((1..7).associateWith { listOf("출장") }, all.at)
        assertEquals(emptyList<String>(), all.rest)
        // 퇴근까지면 마지막 교시가 근무 끝을 넘어도 다 덮는 것으로
        assertEquals(mapOf(6 to listOf("조퇴"), 7 to listOf("조퇴")), slots(item("조퇴", "2026-12-17 14:00 ~ 2026-12-17 16:00")).at)
        // 일부만 걸린 교시는 시각까지, 결재 중이면 ?
        assertEquals(mapOf(5 to listOf("외출?"), 6 to listOf("외출? 13:00~14:30")),
            slots(item("외출", "2026-12-17 13:00 ~ 2026-12-17 14:30", status = "상신")).at)
    }

    @Test fun slotsRestWhenNoPeriod() {
        val r = slots(item("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00", hidden = true), item("국내출장(관내)", "2026-12-17 16:40 ~ 2026-12-17 19:50"))
        assertEquals(emptyMap<Int, List<String>>(), r.at)
        assertEquals(listOf("연가(시각 비공개)", "출장 16:40~19:50"), r.rest)
        assertEquals(emptyMap<Int, List<String>>(), slots(item("연가", "2026-12-18 08:00 ~ 2026-12-18 16:00")).at)     // 다른 날
    }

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
        assertEquals("경조사휴가 ~12/31", t("경조사휴가", "2026-12-17 08:00 ~ 2026-12-31 16:00"))
        assertEquals("연가 ~12/19", t("연가", "2026-12-15 08:00 ~ 2026-12-19 16:00"))
        assertEquals("41조", t("근무지외연수(41조)", "2026-12-17 08:00 ~ 2026-12-17 16:00"))
    }

    @Test fun partKeepsKind() {
        assertEquals("조퇴 14:00~", t("조퇴", "2026-12-17 14:00 ~ 2026-12-17 16:00"))
        assertEquals("병조퇴 15:00~", t("병조퇴", "2026-12-17 15:00 ~ 2026-12-17 16:00"))
        assertEquals("병지각 ~10:00", t("병지각", "2026-12-17 08:00 ~ 2026-12-17 10:00"))
        assertEquals("병외출 13:00~14:30", t("병외출", "2026-12-17 13:00 ~ 2026-12-17 14:30"))
        assertEquals("출장 13:30~", t("국내출장(관내)", "2026-12-17 13:30 ~ 2026-12-17 16:00"))
        assertEquals("출장 9:00~11:00", t("국외출장", "2026-12-17 09:00 ~ 2026-12-17 11:00"))
        // 결근은 괄호 안을 붙여 쓴다
        assertEquals("결근조퇴 15:00~", t("결근(조퇴)", "2026-12-17 15:00 ~ 2026-12-17 16:00"))
        assertEquals("결근지각 ~9:00", t("결근 (지각)", "2026-12-17 08:00 ~ 2026-12-17 09:00"))
        // 육아기근로시간단축은 줄여서, 날마다 같은 시각으로
        assertEquals("근로단축 14:00~", t("육아기근로시간단축(약정)", "2026-07-01 14:00 ~ 2026-12-31 16:00 (일반복)"))
        // 근무 시간 밖에서만 하는 것은 실제 시각을 양끝 다
        assertEquals("출장 16:40~19:50", t("출장(연수)", "2026-12-17 16:40 ~ 2026-12-17 19:50"))
        assertEquals("출장 16:00~21:00", t("국내출장(관내)", "2026-12-17 16:00 ~ 2026-12-17 21:00"))
        assertEquals("출장 6:30~8:00", t("국내출장(관외)", "2026-12-17 06:30 ~ 2026-12-17 08:00"))
        // 걸치는 것은 그대로 물결
        assertEquals("출장 13:00~", t("국내출장(관내)", "2026-12-17 13:00 ~ 2026-12-17 17:00"))
        // 여러 날이면 밖이어도 여러 날 규칙
        assertEquals("출장 ~12/19", t("국내출장(관외)", "2026-12-16 12:00 ~ 2026-12-19 19:00"))
        // 근무 시간 밖으로 넘친 것은 자른다
        assertEquals("조퇴 15:00~", t("조퇴", "2026-12-17 15:00 ~ 2026-12-17 17:00"))
        // 오늘 오후부터 여러 날
        assertEquals("연가 13:00~12/19", t("연가", "2026-12-17 13:00 ~ 2026-12-19 16:00"))
        // 여러 날의 마지막 날 오전까지
        assertEquals("연가 ~12:00", t("연가", "2026-12-15 08:00 ~ 2026-12-17 12:00"))
    }

    @Test fun dailyKinds() {
        // 몇 달치 신청 — 오늘의 시각만, 끝 날짜는 안 쓴다
        assertEquals("육아시간 15:00~", t("육아시간", "2026-09-01 15:00 ~ 2027-02-28 16:00"))
        assertEquals("모성보호 ~10:00", t("모성보호시간", "2026-09-01 08:00 ~ 2027-02-28 10:00"))
        assertEquals("모성보호 12:00~13:00", t("모성 보호 시간", "2026-12-01 12:00 ~ 2026-12-31 13:00"))
        assertEquals("육아시간 15:00~", t("육아시간", "2026-12-17 15:00 ~ 2026-12-17 16:00"))
        assertNull(t("육아시간", "2027-03-01 15:00 ~ 2027-08-31 16:00"))
        // 실제 나이스 꼴(2026-12-17 확인): 반복 신청은 끝에 "(일반복)"
        assertEquals("육아시간 ~9:00", t("육아시간", "2026-12-14 08:00 ~ 2026-12-18 09:00 (일반복)"))
        assertEquals("육아시간 15:00~", t("육아시간", "2026-12-17 15:00 ~ 2026-12-18 16:00 (일반복)"))
        assertEquals("병외출 13:00~14:00", t("병외출", "2026-12-15 13:00 ~ 2026-12-19 14:00 (일반복)"))
        // 근무 시간을 넘긴 병가는 하루 종일, 기간 비공개는 기간이 아예 없다
        assertEquals("병가", t("병가", "2026-12-17 08:00 ~ 2026-12-17 17:00"))
        assertEquals("장기재직휴가 ~12/21", t("장기재직휴가", "2026-12-15 08:00 ~ 2026-12-21 16:00"))
        assertEquals("병지각", t("병지각", null, hidden = true))
    }

    @Test fun statusAndHidden() {
        assertEquals("병조퇴? 15:00~", t("병조퇴", "2026-12-17 15:00 ~ 2026-12-17 16:00", status = "결재중"))
        assertNull(t("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00", status = "반려"))
        assertNull(t("연가", "2026-12-17 08:00 ~ 2026-12-17 16:00", status = "취소"))
        assertEquals("외출", t("외출", "2026-12-17 13:00 ~ 2026-12-17 14:00", hidden = true))
        assertEquals("육아시간", t("육아시간", "2026-09-01 15:00 ~ 2027-02-28 16:00", hidden = true))
        assertEquals("경조사휴가", t("경조사휴가", "2026-12-17 08:00 ~ 2026-12-31 16:00", hidden = true))
        assertEquals("출장", t("국내출장(관내)", null))
        assertEquals("육아시간", t("육아시간", null))
        assertNull(t("", null))
    }

    @Test fun notToday() {
        assertNull(t("연가", "2026-12-18 08:00 ~ 2026-12-18 16:00"))
        assertNull(t("연가", "2026-12-15 08:00 ~ 2026-12-16 16:00"))
    }

    @Test fun order() {
        val two = listOf(
            item("육아시간", "2026-09-01 15:00 ~ 2027-02-28 16:00"),
            item("외출", "2026-12-17 10:00 ~ 2026-12-17 11:00"),
        )
        // 9시: 둘 다 아직 → 먼저 오는 외출
        assertEquals("외출 10:00~11:00 +1", Duty.chip(two, day, 9 * 60, s, e)!!.text)
        // 12시: 외출은 끝남 → 다음 육아시간이 앞
        assertEquals("육아시간 15:00~ +1", Duty.chip(two, day, 12 * 60, s, e)!!.text)
        // 17시: 다 끝남 → 이른 차례
        assertEquals(listOf("외출 10:00~11:00", "육아시간 15:00~"), Duty.chip(two, day, 17 * 60, s, e)!!.all)
        assertNull(Duty.chip(emptyList(), day, 0, s, e))
        // 사람 창: 결재 중이면 "(상신)", 완료는 표시 없음
        val mixed = listOf(
            item("병조퇴", "2026-12-17 15:00 ~ 2026-12-17 16:00", status = "결재중"),
            item("국내출장(관내)", "2026-12-17 08:00 ~ 2026-12-17 16:00"),
        )
        val c = Duty.chip(mixed, day, 9 * 60, s, e)!!
        assertEquals("출장 +1", c.text)
        assertEquals(listOf("출장", "병조퇴 15:00~ (상신)"), c.all)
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
