package com.yoshi0311.cooler.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BellTest {
    private fun show(b: Bell) = b.times().map { (s, e) -> "${hm(s)}-${hm(e)}" }

    @Test fun 기본_50분() = assertEquals(
        listOf("8:10-9:00", "9:10-10:00", "10:10-11:00", "11:10-12:00", "13:00-13:50", "14:00-14:50", "15:00-15:50", "16:00-16:50"),
        show(Bells.DEFAULT),
    )

    @Test fun 단축_40분_5교시_뒤_점심() = assertEquals(
        listOf("8:10-8:50", "9:00-9:40", "9:50-10:30", "10:40-11:20", "11:30-12:10", "13:10-13:50", "14:00-14:40", "14:50-15:30"),
        show(Bells.FIRST[1]),
    )
}
