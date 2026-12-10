package com.yoshi0311.cooler.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class TtBookTest {
    // 칸 = 요일 + 7 × 교시, 값 = 과목 × 1000 + 학년 × 100 + 반
    private val book = TtBook(
        names = listOf("", "장기호", "정은숙(수학)", "정은숙(지리)"),
        subjects = listOf("", "정보B", "수학"),
        base = listOf(emptyList(), listOf(1 + 7 * 1, 1105, 2 + 7 * 3, 1106), listOf(5 + 7 * 7, 2201), emptyList()),
        mondays = listOf("2026-11-30", "2026-12-07", "2026-12-21"),
        weeks = listOf(
            TtWeek(false, emptyList()),
            TtWeek(false, listOf(1, 1 + 7 * 1, 0, 1, 3 + 7 * 2, 1107, 2, 5 + 7 * 7, 2202)),      // 장기호: 월1 빠지고 수2 생김 · 정은숙(수학): 금7 이 다른 반으로
            TtWeek(true, listOf(1, 4 + 7 * 4, 1105)),                                               // 그 주의 수업 전부
        ),
        saved = "",
    )

    @Test fun 기본_그대로인_주() {
        assertEquals(listOf(TtCell(1, 1, 1, 5, "정보B"), TtCell(2, 3, 1, 6, "정보B")), book.cells(1, 0))
        assertEquals("105정보B", book.cells(1, 0)[0].label)
    }

    @Test fun 바뀐_칸만_덮어쓴다() {
        assertEquals(listOf(TtCell(1, 1, 1, 5, "정보B", gone = true), TtCell(3, 2, 1, 7, "정보B", changed = true), TtCell(2, 3, 1, 6, "정보B")), book.cells(1, 1))
        assertEquals(listOf(TtCell(5, 7, 2, 2, "수학", changed = true)), book.cells(2, 1))
    }

    @Test fun 통째로_온_주는_기본을_쓰지_않는다() {
        assertEquals(listOf(TtCell(1, 1, 1, 5, "정보B", gone = true), TtCell(2, 3, 1, 6, "정보B", gone = true), TtCell(4, 4, 1, 5, "정보B", changed = true)), book.cells(1, 2))
        assertEquals(listOf(TtCell(5, 7, 2, 1, "수학", gone = true)), book.cells(2, 2))
    }

    @Test fun 이름이_똑같은_사람이_먼저_없으면_괄호를_뗀_이름() {
        assertEquals(listOf(1), book.who("장기호"))
        assertEquals(listOf(2, 3), book.who("정은숙"))
        assertEquals(listOf(3), book.who("정은숙(지리)"))
        assertEquals(emptyList<Int>(), book.who("없는사람"))
    }

    @Test fun 오늘이_든_주_쉬는_주면_다음_주() {
        assertEquals(1, book.weekOf(LocalDate.parse("2026-12-10")))
        assertEquals(2, book.weekOf(LocalDate.parse("2026-12-16")))      // 12/14 주는 없다
        assertEquals(2, book.weekOf(LocalDate.parse("2027-03-02")))
        assertEquals(0, book.weekOf(LocalDate.parse("2026-08-01")))
        val t = book.timetable(listOf("정은숙", "장기호"), null, LocalDate.parse("2026-12-10"))
        assertEquals(listOf("정은숙(수학)", "정은숙(지리)", "장기호"), t.who.map { it.name })
        assertEquals(1, t.week)
    }
}
