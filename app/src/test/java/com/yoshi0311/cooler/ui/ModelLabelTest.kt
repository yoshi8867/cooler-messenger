package com.yoshi0311.cooler.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelLabelTest {
    @Test fun 이름과_판만() = assertEquals("Fable 5.2", modelLabel("claude-fable-5-2"))

    @Test fun 날짜는_뺀다() = assertEquals("Haiku 4.5", modelLabel("claude-haiku-4-5-20251001"))

    @Test fun 판이_한_자리() = assertEquals("Opus 5", modelLabel("claude-opus-5"))

    @Test fun 꼬리표는_뺀다() = assertEquals("Fable 5.2", modelLabel("claude-fable-5-2[1m]"))

    @Test fun 줄임말() = assertEquals("Sonnet", modelLabel("sonnet"))

    @Test fun 꼴이_다르면_그대로() {
        assertEquals("claude-3-5-sonnet-20241022", modelLabel("claude-3-5-sonnet-20241022"))
        assertEquals("", modelLabel(""))
    }
}
