package com.yoshi0311.cooler.data.net

/**
 * 나이스 복무 → 조직도 칩 글자.
 *
 * 표기(2026-12-17 사용자와 정함):
 * - 낱말은 나이스 원래 종류 이름(괄호·띄어쓰기 뗌: 조퇴·병조퇴·병지각·병외출·연가·육아시간·경조사휴가 …).
 *   줄이는 것은 출장(국내출장(관내) 등)·모성보호(모성보호시간)·41조(근무지외연수)뿐. 그냥 「조퇴」는 연가 조퇴로 읽힌다.
 *   결근만은 괄호 안을 붙여 쓴다: 결근(조퇴) → 결근조퇴. 육아기근로시간단축(약정)은 근로단축(날마다 같은 시각으로 읽는다).
 * - 근무 시간 밖에서만 하는 것은 실제 시각을 양끝 다 쓴다: `출장 16:40~19:50`.
 * - 시각은 물결로: `병조퇴 15:00~`(퇴근까지), `지각 ~10:00`(출근부터), `외출 13:00~14:30`, `출장 13:30~`.
 *   하루 종일이면 낱말만(`출장`·`연가`), 여러 날이면 `연가 ~12/19`.
 * - 육아시간·모성보호는 몇 달치를 한 번에 신청하므로 기간을 "적용 날짜 × 날마다 같은 시각"으로 읽는다 → `육아시간 15:00~`.
 * - 결재 중이면 조직도 줄은 낱말 뒤에 `?`(`조퇴? 15:00~`), 사람 창은 뒤에 `(상신)`. 완료는 따로 쓰지 않는다. 반려·취소는 뺀다.
 *   기간 비공개면 시각을 쓰지 않는다.
 * - 한 사람에 여러 건이면 조직도 줄은 지금 하는 것 → 다음 것 → 끝난 것 차례로 앞의 하나만 보이고 `+n`, 사람 창은 전부.
 */
object Duty {
    /**
     * 한 건을 풀어 둔 것: 낱말 [word], 시각 [time](없으면 빈 글자), 결재 중 [pending].
     * [from]·[to] 는 그날 근무 시간 안으로 자른 분(0시부터) — 차례를 정하는 데만 쓴다
     */
    data class Label(val word: String, val time: String, val pending: Boolean, val from: Int, val to: Int) {
        /** 조직도 줄: `조퇴? 15:00~` */
        val text get() = word + (if (pending) "?" else "") + (if (time.isEmpty()) "" else " $time")
        /** 사람 창: `조퇴 15:00~ (상신)` */
        val full get() = word + (if (time.isEmpty()) "" else " $time") + (if (pending) " (상신)" else "")
    }

    /** 칩 하나: 앞의 [first] 와 나머지 수 [more]. [all] 은 사람 창에 늘어놓을 전부(같은 차례, [Label.full]) */
    data class Chip(val first: String, val more: Int, val all: List<String>) {
        val text get() = if (more > 0) "$first +$more" else first
    }

    const val DEFAULT_HOURS = "08:00~16:00"

    private val PERIOD = Regex("""(\d{4})[-./](\d{1,2})[-./](\d{1,2})\.?\s+(\d{1,2}):(\d{2})\s*~\s*(\d{4})[-./](\d{1,2})[-./](\d{1,2})\.?\s+(\d{1,2}):(\d{2})""")
    private val HOURS = Regex("""^\s*(\d{1,2}):(\d{2})\s*~\s*(\d{1,2}):(\d{2})\s*$""")

    /** "08:00~16:00" → (480, 960). 틀리거나 시작이 끝보다 늦으면 null */
    fun hours(s: String): Pair<Int, Int>? {
        val m = HOURS.find(s) ?: return null
        val (a, b, c, d) = m.destructured
        val from = a.toInt() * 60 + b.toInt()
        val to = c.toInt() * 60 + d.toInt()
        if (b.toInt() > 59 || d.toInt() > 59 || to > 24 * 60 || from >= to) return null
        return from to to
    }

    fun hm(min: Int) = "${min / 60}:${(min % 60).toString().padStart(2, '0')}"

    /** 원래 종류 → 낱말. 원래 이름을 따르되(괄호·띄어쓰기는 뗀다) 출장·모성보호·41조만 줄인다. 빈 글자면 null */
    fun word(kind: String): String? = when {
        "출장" in kind -> "출장"
        "41조" in kind || "근무지외" in kind -> "41조"
        kind.replace(" ", "").startsWith("모성보호") -> "모성보호"
        "근로시간단축" in kind.replace(" ", "") -> "근로단축"     // 육아기근로시간단축(약정)
        // 결근(조퇴)·결근(지각)·결근(외출): 괄호 안이 뜻이라 붙여 쓴다 → 결근조퇴
        kind.trim().startsWith("결근") -> kind.replace(Regex("""[()\s]"""), "").ifEmpty { null }
        else -> kind.substringBefore('(').replace(" ", "").trim().ifEmpty { null }
    }

    /** 기간을 "적용 날짜들 × 날마다 같은 시각"으로 읽는 종류(신청은 몇 달치 한 번, 비우는 건 날마다) */
    fun daily(kind: String): Boolean = kind.replace(" ", "").let { "육아시간" in it || "모성보호" in it || "근로시간단축" in it }

    /** 그날 비우는 [from]~[to](분)을 물결 표기로: 퇴근까지면 `15:00~`, 출근부터면 `~10:00`, 사이면 `13:00~14:30` */
    private fun span(from: Int, to: Int, start: Int, end: Int) = when {
        from <= start -> "~${hm(to)}"
        to >= end -> "${hm(from)}~"
        else -> "${hm(from)}~${hm(to)}"
    }

    /**
     * 한 건 → 칩 글자. 그날([today] "YYYYMMDD")에 걸치지 않거나 반려·취소면 null.
     * [start]·[end] 는 근무 시작·끝(분).
     */
    fun label(it: SrvItem, today: String, start: Int, end: Int): Label? {
        val st = it.status.orEmpty()
        if ("반려" in st || "취소" in st) return null
        val ask = st.isNotEmpty() && "완료" !in st      // 결재 끝난 것은 "승인완료"
        val w = word(it.kind) ?: return null
        val m = it.period?.let { p -> PERIOD.find(p) } ?: return Label(w, "", ask, start, end)      // 기간을 모르면 낱말만
        val g = m.groupValues
        val d0 = ymd(g[1], g[2], g[3])
        val d1 = ymd(g[6], g[7], g[8])
        if (today < d0 || today > d1) return null
        val r0 = g[4].toInt() * 60 + g[5].toInt()
        val r1 = g[9].toInt() * 60 + g[10].toInt()
        val hide = it.periodHidden
        // 근무 시간 밖에서만 하는 것(퇴근 뒤 출장 등)은 물결 규칙이 맞지 않는다 → 실제 시각을 양끝 다: `출장 16:40~19:50`
        val sameDay = d0 == d1 || daily(it.kind) || "반복" in it.period
        if (sameDay && r0 < r1 && (r1 <= start || r0 >= end)) return Label(w, if (hide) "" else "${hm(r0)}~${hm(r1)}", ask, r0, r1)
        val t0 = r0.coerceIn(start, end)
        val t1 = r1.coerceIn(start, end)
        // 나이스는 반복 신청을 기간 끝에 "(일반복)"으로 적는다 — 종류와 함께 이것도 본다
        if ((daily(it.kind) || "반복" in it.period) && t0 < t1) {
            // 날마다 t0~t1. 적용 기간의 끝 날짜는 쓰지 않는다
            val t = if (t0 <= start && t1 >= end) "" else span(t0, t1, start, end)
            return Label(w, if (hide) "" else t, ask, t0, t1)
        }
        // 이어지는 기간: 첫날은 t0 부터, 끝날은 t1 까지, 그 사이 날은 하루 종일
        val from = if (d0 < today) start else t0
        val to = if (d1 > today) end else t1
        val later = if (d1 > today) "${g[7].toInt()}/${g[8].toInt()}" else ""      // 여러 날이면 끝나는 날
        val t = when {
            from <= start && to >= end -> if (later.isEmpty()) "" else "~$later"
            later.isNotEmpty() -> "${hm(from)}~$later"
            else -> span(from, to, start, end)
        }
        return Label(w, if (hide) "" else t, ask, from, to)
    }

    /** 한 사람의 여러 건 → 칩. 지금(분) 하고 있는 것, 다음 것, 끝난 것 차례 */
    fun chip(items: List<SrvItem>, today: String, now: Int, start: Int, end: Int): Chip? {
        val ls = items.mapNotNull { label(it, today, start, end) }.distinctBy { it.text }
        if (ls.isEmpty()) return null
        val sorted = ls.sortedWith(compareBy({ l -> if (now >= l.to) 2 else if (now >= l.from) 0 else 1 }, { it.from }))
        return Chip(sorted[0].text, sorted.size - 1, sorted.map { it.full })
    }

    /** 시간표에 올릴 한 사람의 그날 복무: 교시(1부터) → 글자들, 그리고 어느 교시에도 못 놓는 글자들([rest]) */
    data class Slots(val at: Map<Int, List<String>>, val rest: List<String>)

    /**
     * 그날([day] "YYYYMMDD") 한 사람의 건들을 교시 칸에 놓는다. [times] 는 보이는 교시들의 (시작, 끝) 분.
     * 조금이라도 겹치는 교시마다 적는다(반복 표기). 교시를 다 덮으면 낱말만(결재 중이면 `?`), 일부만 걸리면 시각까지.
     * 출근부터·퇴근까지인 것은 그 앞뒤 교시도 덮는 것으로 본다. 기간 비공개나 기간을 모르는 것, 어느 교시와도
     * 안 겹치는 것(수업 시간 밖)은 [Slots.rest] — 비공개 건의 시각을 교시로 드러내지 않는다.
     */
    fun slots(items: List<SrvItem>, day: String, times: List<Pair<Int, Int>>, start: Int, end: Int): Slots {
        val at = sortedMapOf<Int, MutableList<String>>()
        val rest = mutableListOf<String>()
        val seen = HashSet<String>()
        for (it in items) {
            val l = label(it, day, start, end) ?: continue
            if (!seen.add(l.text)) continue
            val word = l.word + if (l.pending) "?" else ""
            if (it.periodHidden || it.period?.let { p -> PERIOD.containsMatchIn(p) } != true) {
                rest += if (it.periodHidden) "$word(시각 비공개)" else word
                continue
            }
            val f = if (l.from <= start) 0 else l.from
            val t = if (l.to >= end) 24 * 60 else l.to
            var put = false
            times.forEachIndexed { i, (ps, pe) ->
                if (f < pe && t > ps) {
                    at.getOrPut(i + 1) { mutableListOf() } += if (f <= ps && t >= pe) word else l.text
                    put = true
                }
            }
            if (!put) rest += l.text
        }
        return Slots(at, rest)
    }

    /**
     * 복무를 조직도 사람에게 붙인다 → 사람 [Person.id] 별 건들.
     * 이름으로 잇는다. 조직도나 나이스에 같은 이름이 둘 이상이면 나이스 직급이 조직도 직위에 들어 있는(또는 그 반대) 사람에게만.
     */
    fun match(items: List<SrvItem>, people: List<Person>): Map<String, List<SrvItem>> {
        val byName = people.distinctBy { it.id }.groupBy { it.name }
        val ranks = items.groupBy { it.name }.mapValues { (_, v) -> v.map { it.rank }.distinct().size }
        val out = LinkedHashMap<String, MutableList<SrvItem>>()
        for (it in items) {
            val cands = byName[it.name] ?: continue
            val who = if (cands.size == 1 && (ranks[it.name] ?: 0) <= 1) cands[0]
            else cands.singleOrNull { p -> it.rank.isNotBlank() && (it.rank in p.role || (p.role.isNotBlank() && p.role.substringBefore('(') in it.rank)) }
            if (who != null) out.getOrPut(who.id) { mutableListOf() } += it
        }
        return out
    }

    private fun ymd(y: String, m: String, d: String) = y + m.padStart(2, '0') + d.padStart(2, '0')
}
