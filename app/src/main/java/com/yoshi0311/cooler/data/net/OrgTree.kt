package com.yoshi0311.cooler.data.net

const val PATH_SEP = " › "

/** 조직도 화면의 한 줄. person 이 null 이면 폴더(name·count 사용), 아니면 사람. path 는 그 줄이 속한 폴더의 길 */
data class OrgRow(val depth: Int, val path: String, val name: String = "", val count: Int = 0, val person: Person? = null)

/**
 * 묶음 목록(쿨메신저 순서, path = "학년별 › 1학년부 › 담임")을 폴더 탐색기처럼 겹겹이 펼친 줄 목록으로.
 * 앞 묶음과 겹치는 윗폴더는 다시 그리지 않고, collapsed 에 든 폴더의 아래는 내지 않는다. 폴더의 수는 그 아래 모든 사람(여러 묶음에 든 사람은 한 번만 센다)
 */
fun orgRows(groups: List<OrgGroup>, collapsed: Set<String>): List<OrgRow> {
    val out = ArrayList<OrgRow>()
    var prev = emptyList<String>()
    for (g in groups) {
        val segs = g.path.split(PATH_SEP)
        var same = 0
        while (same < segs.size && same < prev.size && segs[same] == prev[same]) same++
        var hidden = (1..same).any { segs.take(it).joinToString(PATH_SEP) in collapsed }
        for (i in same until segs.size) {
            val path = segs.take(i + 1).joinToString(PATH_SEP)
            if (!hidden) out += OrgRow(i, path, segs[i], groups.filter { it.path == path || it.path.startsWith(path + PATH_SEP) }.flatMap { it.people }.distinctBy { it.id }.size)
            if (path in collapsed) hidden = true
        }
        if (!hidden) g.people.forEach { out += OrgRow(segs.size, g.path, person = it) }
        prev = segs
    }
    return out
}
