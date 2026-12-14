package com.yoshi0311.cooler.data.net

import org.json.JSONObject

/** 설문의 보기 하나. id 는 쿨메신저가 붙인 보기 번호, on 은 PC 쿨메신저에 지금 골라져 있는가(낸 답) */
data class SurveyOpt(val id: Long, val text: String, val on: Boolean)

/** 설문 문항 — 쿨메신저 설문은 고르기뿐이다. multi 면 여럿 고르기, min·max 는 골라야 하는 개수(0 은 정하지 않음) */
data class SurveyQ(val text: String, val multi: Boolean, val min: Int, val max: Int, val opts: List<SurveyOpt>)

/**
 * 받은 설문 하나(PC 의 `survey` 답). 폰에는 남기지 않는다 — 열 때마다 PC 가 쿨메신저에서 읽어 준다.
 * state: [OPEN] 아직 안 냄 · [DONE] 냄(취소하고 다시 낼 수 있다) · [CLOSED] 마감
 */
data class Survey(val id: Long, val title: String, val due: String, val desc: String, val flags: String, val state: String, val qs: List<SurveyQ>) {
    val open get() = state == OPEN
    val done get() = state == DONE

    /** PC 쿨메신저에 골라져 있는 보기들(낸 답) */
    val picked: Set<Long> get() = qs.flatMap { q -> q.opts.filter { it.on }.map { it.id } }.toSet()

    /** 이대로 내면 안 되는 까닭(없으면 null). 개수를 정한 문항만 미리 본다 — 그 밖의 것은 쿨메신저가 따져 알려 준다 */
    fun problem(picks: Set<Long>): String? {
        qs.forEachIndexed { i, q ->
            val n = q.opts.count { it.id in picks }
            if (q.max > 0 && n > q.max) return "${i + 1}번 문항은 ${q.max}개까지 고를 수 있습니다"
            if (q.min > 0 && n < q.min) return "${i + 1}번 문항은 ${q.min}개 이상 골라야 합니다"
        }
        return null
    }

    companion object {
        const val OPEN = "open"
        const val DONE = "done"
        const val CLOSED = "closed"
    }
}

/** 보기 하나를 눌렀을 때의 새 고름. 하나 고르기 문항은 그 문항의 다른 보기를 푼다. 고른 것을 다시 누르면 푼다 */
fun toggled(picks: Set<Long>, q: SurveyQ, id: Long): Set<Long> = when {
    id in picks -> picks - id
    q.multi -> picks + id
    else -> picks - q.opts.map { it.id }.toSet() + id
}

/**
 * 설문 알림 쪽지인가 — 쿨메신저가 설문을 보낼 때 본문에 넣는 글(「아래 '설문' 버튼을 누르면 해당 설문으로 이동합니다.」,
 * 예전 것은 「상단 '설문' 버튼을 클릭해 …」)로 가린다. 맞는지는 PC 가 서식 원문의 설문 번호로 확인한다
 */
fun surveyNotice(text: String): Boolean = "'설문' 버튼" in text

/** 마감일 「2026-12-21 00:00:00 (Mon)」 → 「2026-12-21 00:00 (월)」. 꼴이 다르면 그대로 */
fun dueLabel(due: String): String {
    val m = DUE.matchEntire(due.trim()) ?: return due.trim()
    val day = DAYS[m.groupValues[2].lowercase()] ?: return due.trim()
    return "${m.groupValues[1]} ($day)"
}

private val DUE = Regex("""(\d{4}-\d{2}-\d{2} \d{2}:\d{2}):\d{2} \((\w{3})\)""")
private val DAYS = mapOf("mon" to "월", "tue" to "화", "wed" to "수", "thu" to "목", "fri" to "금", "sat" to "토", "sun" to "일")

fun surveyOf(f: JSONObject): Survey {
    val qs = f.optJSONArray("qs")
    return Survey(
        id = f.optLong("id"), title = f.optString("title"), due = f.optString("due"), desc = f.optString("desc"),
        flags = f.optString("flags"), state = f.optString("state"),
        qs = (0 until (qs?.length() ?: 0)).map { i ->
            val q = qs!!.getJSONObject(i)
            val opts = q.optJSONArray("opts")
            SurveyQ(
                q.optString("text"), q.optBoolean("multi"), q.optInt("min"), q.optInt("max"),
                (0 until (opts?.length() ?: 0)).map { j -> opts!!.getJSONObject(j).let { SurveyOpt(it.optLong("id"), it.optString("text"), it.optBoolean("on")) } },
            )
        },
    )
}
