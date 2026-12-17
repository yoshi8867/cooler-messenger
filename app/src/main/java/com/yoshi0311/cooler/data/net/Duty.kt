package com.yoshi0311.cooler.data.net

/**
 * 나이스 복무 → 조직도 칩 글자.
 *
 * 표기(2026-12-17 사용자와 정함):
 * - 낱말은 조퇴·지각·외출·출장·연가·병가·공가·특휴·41조·연수·휴직. 육아시간·모성보호시간처럼 시간 단위로 쓴 것은
 *   자리를 비우는 때로 갈라 쓴다 — 출근 때부터면 지각, 퇴근 때까지면 조퇴, 그 사이면 외출. 출장·41조·연수는 시간 단위여도 그 낱말.
 * - 시각은 물결로: `조퇴 15:00~`(퇴근까지), `지각 ~10:00`(출근부터), `외출 13:00~14:30`. 하루 종일이면 낱말만, 여러 날이면 `연가 ~12.19`.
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

    /** 원래 종류 → 낱말. 시간 단위로 쓰면 자리 비우는 때로 가르는 것(육아시간 등)은 null */
    fun word(kind: String): String? = when {
        "출장" in kind -> "출장"
        "41조" in kind || "근무지외" in kind -> "41조"
        "연수" in kind -> "연수"
        "휴직" in kind -> "휴직"
        "연가" in kind -> "연가"
        "병가" in kind -> "병가"
        "공가" in kind -> "공가"
        "외출" in kind -> "외출"
        "조퇴" in kind -> "조퇴"
        "지각" in kind -> "지각"
        "휴가" in kind -> "특휴"
        else -> null
    }

    /** 시간 단위여도 제 낱말을 쓰는 것 */
    private val KEEP = setOf("출장", "41조", "연수")

    /**
     * 한 건 → 칩 글자. 그날([today] "YYYYMMDD")에 걸치지 않거나 반려·취소면 null.
     * [start]·[end] 는 근무 시작·끝(분).
     */
    fun label(it: SrvItem, today: String, start: Int, end: Int): Label? {
        val st = it.status.orEmpty()
        if ("반려" in st || "취소" in st) return null
        val ask = st.isNotEmpty() && "완료" !in st      // 결재 끝난 것은 "승인완료"
        val base = word(it.kind)
        val m = it.period?.let { p -> PERIOD.find(p) }
        if (m == null) {
            // 기간을 모르면 낱말만(모르는 종류는 괄호를 떼고 그대로)
            val w = base ?: it.kind.substringBefore('(').trim().ifEmpty { return null }
            return Label(w, "", ask, start, end)
        }
        val g = m.groupValues
        val d0 = ymd(g[1], g[2], g[3])
        val d1 = ymd(g[6], g[7], g[8])
        if (today < d0 || today > d1) return null
        val from = if (d0 < today) start else (g[4].toInt() * 60 + g[5].toInt()).coerceIn(start, end)
        val to = if (d1 > today) end else (g[9].toInt() * 60 + g[10].toInt()).coerceIn(start, end)
        val later = if (d1 > today) "${g[7].toInt()}.${g[8].toInt()}" else ""      // 여러 날이면 끝나는 날
        val hide = it.periodHidden
        val whole = from <= start && to >= end
        return when {
            whole -> {
                val w = base ?: it.kind.substringBefore('(').trim()
                Label(w, if (later.isEmpty() || hide) "" else "~$later", ask, from, to)
            }
            else -> {
                val w = if (base in KEEP) base!! else when {
                    from <= start -> "지각"
                    to >= end -> "조퇴"
                    else -> "외출"
                }
                val t = when {
                    later.isNotEmpty() -> "${hm(from)}~$later"
                    from <= start -> "~${hm(to)}"
                    to >= end -> "${hm(from)}~"
                    else -> "${hm(from)}~${hm(to)}"
                }
                Label(w, if (hide) "" else t, ask, from, to)
            }
        }
    }

    /** 한 사람의 여러 건 → 칩. 지금(분) 하고 있는 것, 다음 것, 끝난 것 차례 */
    fun chip(items: List<SrvItem>, today: String, now: Int, start: Int, end: Int): Chip? {
        val ls = items.mapNotNull { label(it, today, start, end) }.distinctBy { it.text }
        if (ls.isEmpty()) return null
        val sorted = ls.sortedWith(compareBy({ l -> if (now >= l.to) 2 else if (now >= l.from) 0 else 1 }, { it.from }))
        return Chip(sorted[0].text, sorted.size - 1, sorted.map { it.full })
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
