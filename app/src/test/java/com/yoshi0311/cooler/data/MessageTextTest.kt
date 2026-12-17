package com.yoshi0311.cooler.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class MessageTextTest {
    @Test fun nameBeforeColon() = assertEquals("홍길동", nameOf("홍길동:기획2(홍보)(hong1)"))
    @Test fun nameBeforeParenWhenNoColon() = assertEquals("테스트장기호", nameOf("테스트장기호(테스트장기호)"))
    @Test fun nameAlone() = assertEquals("홍길동", nameOf(" 홍길동 "))
    @Test fun nameWithParenInRoleOnly() = assertEquals("김세원", nameOf("김세원:부장(겸)(kim7)"))

    @Test fun roleDropsTrailingId() = assertEquals("기획2(홍보)", roleOf("홍길동:기획2(홍보)(hong1)"))
    @Test fun roleWithSlashAndComma() = assertEquals("NEIS, 생기부/학적", roleOf("박하나:NEIS, 생기부/학적(park2)"))
    @Test fun roleEmptyWhenNoColon() = assertEquals("", roleOf("테스트장기호(테스트장기호)"))
    @Test fun roleEmptyWhenOnlyId() = assertEquals("", roleOf("홍길동:(hong1)"))

    @Test fun sentNames() {
        assertEquals(listOf("홍길동", "김철수"), namesOf("홍길동:기획2(홍보)(hong1);김철수(kim1);"))
        assertEquals("홍길동, 김철수", namesLine("홍길동:기획2(홍보)(hong1);김철수(kim1);"))
        assertEquals("홍길동", namesLine("홍길동(hong1)"))
        assertEquals("가, 나, 다", namesLine("가(a);나(b);다(c);"))
    }

    @Test fun sentNamesOverThree() =
        assertEquals("홍길동 외 4명", namesLine("홍길동:기획(h);김철수(k);이영희(l);박하나(p);최두리(c);"))

    @Test fun sentNamesEmpty() = assertEquals("", namesLine(""))

    @Test fun toSummaryTakesHead() {
        assertEquals("나 외 3명", toSummary("나 외 3명 — 김○○, 이○○, 박○○"))
        assertEquals("나 포함 62명", toSummary("나 포함 62명"))
        assertEquals("", toSummary(""))
    }

    private val today = LocalDate.of(2026, 12, 8)

    @Test fun dateToday() = assertEquals("13:08", dateLabel("2026/12/08 13:08:53 (화)", today))
    @Test fun dateYesterday() = assertEquals("어제", dateLabel("2026/12/07 09:00:00 (월)", today))
    @Test fun dateThisYear() = assertEquals("12/05", dateLabel("2026/12/05 09:00:00 (토)", today))
    @Test fun dateOtherYear() = assertEquals("2025/12/05", dateLabel("2025/12/05 09:00:00 (금)", today))
    @Test fun dateYesterdayAcrossYear() = assertEquals("어제", dateLabel("2025/12/31 23:59:00 (수)", LocalDate.of(2026, 1, 1)))
    @Test fun dateUnreadableStaysAsIs() {
        assertEquals("", dateLabel("", today))
        assertEquals("어제쯤", dateLabel("어제쯤", today))
        assertEquals("2026-12-08 13:08:53", dateLabel("2026-12-08 13:08:53", today))
    }

    @Test fun stampToday() = assertEquals("13:08", stampLabel("2026/12/08 13:08:53 (화)", today))
    @Test fun stampThisYear() = assertEquals("12/07 17:09", stampLabel("2026/12/07 17:09:00 (월)", today))
    @Test fun stampOtherYear() = assertEquals("2025/12/05 09:00", stampLabel("2025/12/05 09:00:00 (금)", today))
    @Test fun stampUnreadableStaysAsIs() {
        assertEquals("", stampLabel("", today))
        assertEquals("2026/12/08", stampLabel("2026/12/08", today))
    }

    @Test fun sortKey() {
        assertEquals("2026/12/08 13:08:53", sortKeyOf("2026/12/08 13:08:53 (화)"))
        assertEquals("짧음", sortKeyOf("짧음"))
    }

    @Test fun sizes() {
        assertEquals("", sizeLabel(null))
        assertEquals("512B", sizeLabel(512L))
        assertEquals("47KB", sizeLabel(48211L))
        assertEquals("1.5MB", sizeLabel(1572864L))
        assertEquals("12.0MB", sizeLabel(12L * 1024 * 1024))
    }

    @Test fun likeEscapes() {
        assertEquals("100\\%", likeEscape(" 100% "))
        assertEquals("a\\_b\\\\c", likeEscape("a_b\\c"))
        assertEquals("", likeEscape("   "))
    }

    private val keyText = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

    @Test fun pairLink() {
        assertEquals(
            PairLink("https://relay.example.com", keyText),
            parsePairLink("cooler://pair?u=https%3A%2F%2Frelay.example.com%2F&k=$keyText"),
        )
        assertEquals(
            PairLink("ws://127.0.0.1:8080", keyText),
            parsePairLink("  cooler://pair?k=$keyText&u=ws%3A%2F%2F127.0.0.1%3A8080\n"),
        )
    }

    @Test fun pairLinkPastedMessy() {
        val want = PairLink("https://relay.example.com", keyText)
        // 줄이 넘어가며 낀 빈칸·줄바꿈, 안 보이는 글자, &amp;, 앞뒤에 붙은 글자, 풀어 쓴 주소
        assertEquals(want, parsePairLink("링크: `cooler://pair?u=https%3A%2F%2Frelay.example.com&amp;k=${keyText.take(20)}\n ${keyText.drop(20)}`"))
        assertEquals(want, parsePairLink("\uFEFFcooler://pair?u=https://relay.example.com&k=\u200B$keyText="))
        assertNull(pairLinkProblem("cooler://pair?u=https://relay.example.com&k=$keyText"))
        assertEquals("열쇠 길이가 맞지 않습니다 (4자 — 43자여야 합니다)", pairLinkProblem("cooler://pair?u=https%3A%2F%2Frelay.example.com&k=AAEC"))
        assertEquals("cooler://pair? 로 시작하지 않습니다 (받은 글자 5자, 앞머리 「hello」)", pairLinkProblem("hello"))
    }

    @Test fun pairLinkRejects() {
        assertNull(parsePairLink("https://example.com/?u=a&k=$keyText"))
        assertNull(parsePairLink("cooler://pair?u=https%3A%2F%2Frelay.example.com"))
        assertNull(parsePairLink("cooler://pair?u=https%3A%2F%2Frelay.example.com&k=AAEC"))
        assertNull(parsePairLink("cooler://pair?u=ftp%3A%2F%2Frelay.example.com&k=$keyText"))
        assertNull(parsePairLink("cooler://pair?u=%ZZ&k=$keyText"))
        assertNull(parsePairLink(""))
    }

    @Test fun wsUrls() {
        assertEquals("wss://relay.example.com/ws?room=abc&role=phone", wsUrl("https://relay.example.com/", "abc"))
        assertEquals("ws://127.0.0.1:8080/ws?room=abc&role=phone", wsUrl("http://127.0.0.1:8080", "abc"))
        assertEquals("ws://localhost:8080/ws?room=abc&role=phone", wsUrl("ws://localhost:8080", "abc"))
    }
}
