package com.yoshi0311.cooler.data

import java.time.LocalDate

/** 시간표의 한 칸. [changed] 는 기본 시간표에 없던 수업(교체·보강으로 생긴 것), [gone] 은 기본에는 있는데 그 주에 사라진 수업 */
data class TtCell(val day: Int, val period: Int, val grade: Int, val room: Int, val subject: String, val changed: Boolean = false, val gone: Boolean = false) {
    /** `105정보B` — 학년, 두 자리 반, 과목 */
    val label get() = "$grade%02d$subject".format(room)
}

/** 컴시간의 한 사람. [ask] 는 찾은 이름, [name] 은 컴시간에 적힌 이름(「홍길동(수학)」일 수 있다) */
class TtTable(val ask: String, val name: String, val cells: List<TtCell>)

/** 화면에 올릴 한 주: 고른 주([week]), 오늘이 든 주([now]), 주마다의 월요일([weeks]), 찾은 이름들의 교사([who] — 동명이인이면 한 이름에 여럿) */
class Timetable(val week: Int, val now: Int, val weeks: List<String>, val saved: String, val who: List<TtTable>)

/** 한 주. [c] = [교사, 칸, 값, …]. [full] 이면 그 주의 수업 전부, 아니면 기본 시간표에 덮어쓸 칸(값 0 = 그 주에는 없다) */
class TtWeek(val full: Boolean, val c: List<Int>)

/**
 * 폰에 통째로 넣어 둔 시간표 — 전원 · 전 주. PC 의 `tt_all` 답을 모은 것(docs/protocol.md).
 * 칸 = 요일(1=월) + 7 × 교시, 값 = 과목 번호 × 1000 + 학년 × 100 + 반.
 * [names] 는 교사 이름([0] 은 빈 글자), [base] 는 교사마다 기본 시간표 [칸, 값, 칸, 값…], [mondays] 는 주마다의 월요일(쉬는 주는 없다)
 */
class TtBook(
    val names: List<String>, val subjects: List<String>, val base: List<List<Int>>,
    val mondays: List<String>, val weeks: List<TtWeek?>, val saved: String,
) {
    /** 그 이름의 교사 번호들. 글자가 똑같은 사람이 있으면 그 사람만, 없으면 「홍길동(수학)」처럼 괄호를 뗀 이름이 같은 사람 모두 */
    fun who(name: String): List<Int> {
        val all = names.indices.filter { it > 0 }
        return all.filter { names[it] == name }.ifEmpty { all.filter { names[it].substringBefore("(") == name } }
    }

    /** 그 날이 든 주의 번호. 쉬는 주거나 범위 밖이면 가장 가까운 다음 주(없으면 마지막 주) */
    fun weekOf(day: LocalDate): Int {
        val monday = day.minusDays((day.dayOfWeek.value - 1).toLong()).toString()
        return mondays.indexOfFirst { it >= monday }.let { if (it < 0) mondays.lastIndex else it }
    }

    /** 교사 [t] 의 [w] 번째 주 — 그 주의 수업들과, 기본에는 있는데 그 주에 사라진 수업들([TtCell.gone]). 칸 순서대로 */
    fun cells(t: Int, w: Int): List<TtCell> {
        val b = HashMap<Int, Int>()
        base.getOrNull(t)?.let { for (k in 0 until it.size - 1 step 2) b[it[k]] = it[k + 1] }
        val week = weeks.getOrNull(w)
        val real = if (week?.full == true) HashMap() else HashMap(b)
        week?.c?.let { c ->
            for (k in 0 until c.size - 2 step 3) if (c[k] == t) { if (c[k + 2] != 0) real[c[k + 1]] = c[k + 2] else real.remove(c[k + 1]) }
        }
        fun cell(i: Int, v: Int, changed: Boolean, gone: Boolean) = TtCell(i % 7, i / 7, v / 100 % 10, v % 100, subjects.getOrElse(v / 1000) { "" }, changed, gone)
        // 다른 수업으로 바뀐 칸은 생긴 수업 하나로만 적는다(사라진 것까지 적지 않는다)
        return (real.keys + b.keys).sorted().map { i -> real[i]?.let { v -> cell(i, v, v != (b[i] ?: 0), false) } ?: cell(i, b.getValue(i), false, true) }
    }

    /** [asks] 이름들의 [week] 번째 주(null 이면 오늘이 든 주) */
    fun timetable(asks: List<String>, week: Int?, today: LocalDate = LocalDate.now()): Timetable {
        val now = weekOf(today)
        val w = (week ?: now).coerceIn(0, (mondays.size - 1).coerceAtLeast(0))
        return Timetable(w, now, mondays, saved, asks.flatMap { a -> who(a).map { t -> TtTable(a, names[t], cells(t, w)) } })
    }
}
