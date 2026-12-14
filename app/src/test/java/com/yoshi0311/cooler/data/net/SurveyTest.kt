package com.yoshi0311.cooler.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyTest {
    private val one = SurveyQ("점심", false, 0, 0, listOf(SurveyOpt(1, "짜장", false), SurveyOpt(2, "짬뽕", false)))
    private val many = SurveyQ("간식 (최소 1개 선택 ~ 최대 2개 선택)", true, 1, 2, listOf(SurveyOpt(3, "떡볶이", true), SurveyOpt(4, "김밥", false), SurveyOpt(5, "순대", true)))
    private val survey = Survey(7, "시험", "", "", "", Survey.OPEN, listOf(one, many))

    @Test fun notice() {
        assertTrue(surveyNotice("[설문] 점심\r\n\r\n아래 '설문' 버튼을 누르면 해당 설문으로 이동합니다.\r\n"))
        assertTrue(surveyNotice("상단 '설문' 버튼을 클릭해 설문 응답하시기 바랍니다."))
        assertFalse(surveyNotice("설문 결과를 알려 드립니다. 버튼은 없습니다."))
    }

    @Test fun toggles() {
        assertEquals(setOf(1L), toggled(emptySet(), one, 1))
        assertEquals(setOf(2L, 9L), toggled(setOf(1L, 9L), one, 2))       // 하나 고르기: 같은 문항의 다른 보기는 풀린다(다른 문항 것은 그대로)
        assertEquals(setOf(9L), toggled(setOf(1L, 9L), one, 1))           // 고른 것을 다시 누르면 풀린다
        assertEquals(setOf(3L, 4L), toggled(setOf(3L), many, 4))
        assertEquals(setOf(4L), toggled(setOf(3L, 4L), many, 3))
    }

    @Test fun problems() {
        assertEquals(setOf(3L, 5L), survey.picked)
        assertNull(survey.problem(setOf(1L, 3L)))
        assertNull(survey.problem(setOf(3L, 4L)))                          // 개수를 정하지 않은 문항은 비워도 미리 막지 않는다(쿨메신저가 따진다)
        assertEquals("2번 문항은 1개 이상 골라야 합니다", survey.problem(setOf(1L)))
        assertEquals("2번 문항은 2개까지 고를 수 있습니다", survey.problem(setOf(3L, 4L, 5L)))
    }

    @Test fun due() {
        assertEquals("2026-12-21 00:00 (월)", dueLabel("2026-12-21 00:00:00 (Mon)"))
        assertEquals("내일까지", dueLabel(" 내일까지 "))
    }
}
