package com.yoshi0311.cooler.ui

import com.yoshi0311.cooler.data.net.FxFile
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class PcFilesSortTest {
    private fun f(name: String, size: Long = 0, m: Long = 0) = FxFile("", name, size, m)

    @Test fun naturalNames() {
        val names = listOf("10반.hwp", "2반.hwp", "1반.hwp", "가정통신문.pdf", "A.txt", "b.txt")
        assertEquals(listOf("1반.hwp", "2반.hwp", "10반.hwp", "A.txt", "b.txt", "가정통신문.pdf"), names.sortedWith(naturalOrder))
    }

    @Test fun sortKeysAndDirection() {
        val list = listOf(f("b.xlsx", 30, 1), f("a.hwp", 10, 3), f("c.pdf", 20, 2))
        assertEquals(listOf("a.hwp", "b.xlsx", "c.pdf"), sortFiles(list, FxOrder(FxSort.NAME, true)).map { it.name })
        assertEquals(listOf("a.hwp", "c.pdf", "b.xlsx"), sortFiles(list, FxOrder(FxSort.DATE, false)).map { it.name })
        assertEquals(listOf("a.hwp", "c.pdf", "b.xlsx"), sortFiles(list, FxOrder(FxSort.TYPE, true)).map { it.name })
        assertEquals(listOf("b.xlsx", "c.pdf", "a.hwp"), sortFiles(list, FxOrder(FxSort.SIZE, false)).map { it.name })
    }

    @Test fun tapToggles() {
        val o = FxOrder(FxSort.NAME, true)
        assertEquals(FxOrder(FxSort.NAME, false), o.tap(FxSort.NAME))
        assertEquals(FxOrder(FxSort.DATE, false), o.tap(FxSort.DATE))
        assertEquals(o, FxOrder.load(o.save(), FxOrder(FxSort.SIZE, false)))
        assertEquals(FxOrder(FxSort.SIZE, false), FxOrder.load("엉터리", FxOrder(FxSort.SIZE, false)))
    }

    @Test fun sizes() {
        assertEquals("900B", sizeText(900))
        assertEquals("2KB", sizeText(1500))
        assertEquals("3MB", sizeText(3L * 1048576))
        assertEquals("1.5MB", sizeText(1572864))
    }

    @Test fun dates() {
        val z = ZoneId.of("Asia/Seoul")
        val today = LocalDate.of(2026, 12, 14)
        fun ms(t: LocalDateTime) = t.atZone(z).toInstant().toEpochMilli()
        assertEquals("14:05", dateText(ms(LocalDateTime.of(2026, 12, 14, 14, 5)), z, today))
        assertEquals("12-03", dateText(ms(LocalDateTime.of(2026, 12, 3, 9, 0)), z, today))
        assertEquals("2025-03-02", dateText(ms(LocalDateTime.of(2025, 3, 2, 9, 0)), z, today))
    }
}
