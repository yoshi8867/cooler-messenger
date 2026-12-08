package com.yoshi0311.cooler.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HangulMatchTest {
    @Test fun chosung() {
        for (q in listOf("ㅇ", "ㅇㅍ", "ㅇㅍㅎ", "ㅇㅍㅎㅇㅁ", "ㅎㅇㅁ", "오ㅍ", "오펜ㅎ")) assertTrue(q, hangulMatch("오펜하이머", q))
        for (q in listOf("ㅇㅍㅇ", "ㅇㅍㅎㅇㅁㅁ", "ㄱ")) assertFalse(q, hangulMatch("오펜하이머", q))
    }
    @Test fun typing() {
        for (q in listOf("오", "오페", "오펜", "오펜하", "하임", "하이머", "이머")) assertTrue(q, hangulMatch("오펜하이머", q))
        for (q in listOf("오팬", "하일", "펜오")) assertFalse(q, hangulMatch("오펜하이머", q))
    }
    @Test fun plain() {
        assertTrue(hangulMatch("Pizza 헛", "pizza"))
        assertTrue(hangulMatch("김치찌개", "치찌"))
        assertFalse(hangulMatch("김치찌개", "된장"))
    }
}
