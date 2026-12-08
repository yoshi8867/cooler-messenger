package com.yoshi0311.cooler.data

private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
private const val JONG = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"

private fun Char.isSyllable() = this in '가'..'힣'
private fun Char.cho() = (this - '가') / 588
private fun Char.jung() = (this - '가') % 588 / 28
private fun Char.jong() = (this - '가') % 28

/**
 * 이름 검색. 일반 부분 일치에 더해
 * - 초성: "ㅇㅍㅎ" → "오펜하이머" (글자와 섞어 "오ㅍ"도 됨)
 * - 치는 중인 마지막 글자: "오페" → "오펜", "하임" → "하이머"(받침이 다음 글자 초성으로 넘어가기 전)
 */
fun hangulMatch(name: String, query: String): Boolean {
    if (query.isEmpty()) return true
    for (start in 0..name.length - query.length) {
        if (query.indices.all { i -> charMatch(name, start + i, query[i], i == query.lastIndex) }) return true
    }
    return false
}

private fun charMatch(name: String, pos: Int, q: Char, last: Boolean): Boolean {
    val n = name[pos]
    if (q in CHO) return n == q || (n.isSyllable() && CHO[n.cho()] == q)
    if (last && q.isSyllable() && n.isSyllable()) {
        if (q.cho() != n.cho() || q.jung() != n.jung()) return false
        if (q.jong() == 0 || q.jong() == n.jong()) return true
        val next = name.getOrNull(pos + 1)
        return n.jong() == 0 && next != null && next.isSyllable() && CHO[next.cho()] == JONG[q.jong()]
    }
    return n.equals(q, ignoreCase = true)
}
