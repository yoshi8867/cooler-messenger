package com.yoshi0311.cooler.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WrapTablesTest {
    private val two = "<table><tr><td>가</td><td>나</td></tr><tr><td>1</td><td>2</td></tr></table>"
    private val one = "<TABLE><tr><td>상자</td></tr></TABLE>"

    @Test fun 열이_둘이면_틀과_단추() {
        val t = wrapTables("앞${two}뒤")
        assertEquals("앞<div class=\"tw\"><div class=\"ts\">${two}</div><a class=\"tmax\" href=\"cooler-table:0\">⛶</a></div>뒤", t.html)
        assertEquals(listOf(two), t.big)
    }

    @Test fun 칸_하나면_틀만() {
        val t = wrapTables(one)
        assertEquals("<div class=\"tw\"><div class=\"ts\">$one</div></div>", t.html)
        assertTrue(t.big.isEmpty())
    }

    @Test fun 안의_표는_그대로() {
        val nest = "<table><tr><td>$one</td><td>x</td></tr></table>"
        val t = wrapTables(nest)
        assertEquals(1, Regex("class=\"ts\"").findAll(t.html).count())
        assertEquals(listOf(nest), t.big)
    }

    @Test fun 단추_번호는_차례대로() {
        val t = wrapTables(two + one + two)
        assertTrue("cooler-table:1" in t.html)
        assertEquals(2, t.big.size)
    }

    @Test fun 합친_칸은_그만큼() {
        assertEquals(3, tableCols("<table><thead><tr><th colspan=\"2\">a</th><th>b</th></tr></thead></table>"))
    }

    @Test fun 닫히지_않은_표는_그대로() = assertEquals("<table><tr><td>a", wrapTables("<table><tr><td>a").html)
}
