package com.yoshi0311.cooler.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesLineTest {
    @Test fun joins() {
        val n = listOf("가", "나", "다")
        assertEquals("가, 나, 다", namesLine(n, 3))
        assertEquals("가, 나 … 외 1명", namesLine(n, 2))
        assertEquals("가 … 외 2명", namesLine(n, 1))
    }
}
