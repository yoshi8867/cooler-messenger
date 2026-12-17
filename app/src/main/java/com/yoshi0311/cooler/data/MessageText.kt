package com.yoshi0311.cooler.data

import java.net.URLDecoder
import java.time.LocalDate

/*
 * 글자 다듬기 모음. 안드로이드도 org.json 도 쓰지 않는 순수 함수만 둔다(JVM 단위 테스트 대상).
 */

/** `홍길동:기획2(홍보)(hong1)` → `홍길동`, `테스트장기호(테스트장기호)` → `테스트장기호` */
fun nameOf(from: String): String {
    val colon = from.indexOf(':')
    if (colon >= 0) return from.substring(0, colon).trim()
    val paren = from.indexOf('(')
    return (if (paren >= 0) from.substring(0, paren) else from).trim()
}

/** `홍길동:기획2(홍보)(hong1)` → `기획2(홍보)`. 맨 끝 괄호는 아이디라 뗀다. 담당이 없으면 빈 글자 */
fun roleOf(from: String): String {
    val colon = from.indexOf(':')
    if (colon < 0) return ""
    var rest = from.substring(colon + 1).trim()
    if (rest.endsWith(")")) {
        val open = rest.lastIndexOf('(')
        if (open >= 0) rest = rest.substring(0, open)
    }
    return rest.trim()
}

/** 보낸 쪽지의 from(`이름:담당(아이디);이름(아이디);`)에서 이름들 */
fun namesOf(from: String): List<String> =
    from.split(';').map { nameOf(it) }.filter { it.isNotEmpty() }

/** 목록에 쓸 한 줄: `홍길동, 김철수`, 3명이 넘으면 `홍길동 외 4명` */
fun namesLine(from: String): String {
    val names = namesOf(from)
    return when {
        names.isEmpty() -> ""
        names.size > 3 -> "${names[0]} 외 ${names.size - 1}명"
        else -> names.joinToString(", ")
    }
}

/** 받는사람 글자(`나 외 3명 — 김○○, 이○○`)의 요약 부분(`나 외 3명`). 혼자 받았으면 빈 글자, 전체 발송이면 머릿수 없이 `전체발송` */
fun toSummary(to: String): String = if ("전체 발송" in to) "전체발송" else to.substringBefore(" — ").trim()

/**
 * 목록의 날짜. at 은 `yyyy/MM/dd HH:mm:ss (요일)`.
 * 오늘이면 `13:08`, 어제면 `어제`, 올해면 `12/05`, 그 밖은 `2025/12/05`. 읽지 못하는 글자는 그대로 돌려준다
 */
fun dateLabel(at: String, today: LocalDate): String {
    val day = runCatching {
        LocalDate.of(at.substring(0, 4).toInt(), at.substring(5, 7).toInt(), at.substring(8, 10).toInt())
    }.getOrNull()
    if (day == null || at[4] != '/' || at[7] != '/') return at
    return when {
        day == today && at.length >= 16 -> at.substring(11, 16)
        day == today.minusDays(1) -> "어제"
        day.year == today.year -> at.substring(5, 10)
        else -> at.substring(0, 10)
    }
}

/**
 * 받은 시각. 오늘이면 `13:08`, 올해면 `12/16 17:09`, 그 밖은 `2025/12/16 17:09`. 읽지 못하는 글자는 그대로 돌려준다
 */
fun stampLabel(at: String, today: LocalDate): String {
    val day = runCatching {
        LocalDate.of(at.substring(0, 4).toInt(), at.substring(5, 7).toInt(), at.substring(8, 10).toInt())
    }.getOrNull()
    if (day == null || at.length < 16 || at[4] != '/' || at[7] != '/') return at
    val hm = at.substring(11, 16)
    return when {
        day == today -> hm
        day.year == today.year -> "${at.substring(5, 10)} $hm"
        else -> "${at.substring(0, 10)} $hm"
    }
}

/** 정렬용 글자: at 앞 19자 */
fun sortKeyOf(at: String): String = at.take(19)

/** 첨부 크기: 48211 → `47KB`, 1572864 → `1.5MB`. 모르면(null) 빈 글자 */
fun sizeLabel(bytes: Long?): String = when {
    bytes == null || bytes < 0 -> ""
    bytes < 1024 -> "${bytes}B"
    bytes < 1024 * 1024 -> "${bytes / 1024}KB"
    else -> {
        val tenths = bytes * 10 / (1024 * 1024)
        "${tenths / 10}.${tenths % 10}MB"
    }
}

/** LIKE 에 넣을 검색어: `%` `_` `\` 를 글자 그대로 찾게 한다(ESCAPE '\') */
fun likeEscape(q: String): String =
    q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/** 연동 링크에서 꺼낸 것 */
data class PairLink(val url: String, val keyText: String)

/**
 * `cooler://pair?u=<주소(URL 인코딩)>&k=<열쇠 base64url>` 을 푼다.
 * 꼴이 다르거나, 주소가 http(s)/ws(s) 가 아니거나, 열쇠가 32바이트가 아니면 null
 */
fun parsePairLink(text: String): PairLink? {
    val t = cleanPairText(text)
    if (!t.startsWith("cooler://pair?", ignoreCase = true)) return null
    val params = pairParams(t)
    val url = pairUrl(params["u"] ?: return null) ?: return null
    val k = pairKey(params["k"] ?: return null)
    if (runCatching { Wire.keyFromText(k) }.isFailure) return null
    return PairLink(url, k)
}

/**
 * 연동 링크가 왜 안 받아들여졌는지 사용자에게 보여 줄 말. 받아들여지는 링크면 null.
 * 열쇠 글자는 싣지 않는다(길이만).
 */
fun pairLinkProblem(text: String): String? {
    if (parsePairLink(text) != null) return null
    val t = cleanPairText(text)
    val seen = "받은 글자 ${text.length}자, 앞머리 「${t.take(10)}」"
    if (!t.startsWith("cooler://pair?", ignoreCase = true)) return "cooler://pair? 로 시작하지 않습니다 ($seen)"
    val params = pairParams(t)
    val u = params["u"] ?: return "주소(u=)가 없습니다 ($seen)"
    val k = params["k"] ?: return "열쇠(k=)가 없습니다 ($seen)"
    if (pairUrl(u) == null) return "주소가 http(s)·ws(s) 꼴이 아닙니다 (「${u.take(24)}」)"
    return "열쇠 길이가 맞지 않습니다 (${pairKey(k).length}자 — 43자여야 합니다)"
}

/** 붙여 넣다 섞여 든 것을 걷는다: 빈칸·줄바꿈·안 보이는 글자, `&amp;`, 링크 앞뒤에 붙은 따옴표 같은 글자 */
private fun cleanPairText(text: String): String {
    val t = text.filterNot { it.isWhitespace() || it.isISOControl() || it in "\u200B\u200C\u200D\u2060\uFEFF\u00AD" }
        .replace("&amp;", "&", ignoreCase = true)
        .trimEnd('`', '"', '\'', ')', '>', ']', ',')
    val at = t.indexOf("cooler://pair?", ignoreCase = true)
    return if (at > 0) t.substring(at) else t
}

private fun pairParams(t: String): Map<String, String> =
    t.substringAfter('?').substringBefore('#').split('&').mapNotNull {
        val eq = it.indexOf('=')
        if (eq <= 0) null else it.substring(0, eq) to it.substring(eq + 1)
    }.toMap()

/** u 값 → 중계 서버 주소. http(s)/ws(s) 가 아니면 null */
private fun pairUrl(u: String): String? {
    val url = runCatching { URLDecoder.decode(u, "UTF-8") }.getOrNull()?.trim()?.trimEnd('/') ?: return null
    return url.takeIf { Regex("^(https?|wss?)://[^\\s/]+.*", RegexOption.IGNORE_CASE).matches(it) }
}

/** k 값 → 열쇠 글자(base64url, 채움 없음). 보통 base64 의 `+` `/` 로 바뀌어 온 것도 받는다 */
private fun pairKey(k: String): String =
    k.replace('+', '-').replace('/', '_').trimEnd('=')

/** 중계 서버 웹소켓 주소: `{base}/ws?room={방 번호}&role=phone[&dev=기기 표]` (`http`→`ws`, `https`→`wss`) */
fun wsUrl(base: String, room: String, dev: String = ""): String {
    val b = base.trim().trimEnd('/')
    val ws = if (b.startsWith("http", ignoreCase = true)) "ws" + b.substring(4) else b
    return "$ws/ws?room=$room&role=phone" + if (dev.isEmpty()) "" else "&dev=$dev"
}
