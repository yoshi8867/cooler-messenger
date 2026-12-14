package com.yoshi0311.cooler.ui

import com.yoshi0311.cooler.data.net.FxDir
import com.yoshi0311.cooler.data.net.FxFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val RUN = Regex("\\d+|\\D+")

/** 윈도 탐색기처럼 숫자는 숫자로 비교하는 이름 순서: 「2반」이 「10반」보다 앞 */
internal val naturalOrder = Comparator<String> { a, b ->
    val x = RUN.findAll(a.lowercase()).map { it.value }.toList()
    val y = RUN.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]; val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) {
            val pt = p.trimStart('0'); val qt = q.trimStart('0')
            if (pt.length != qt.length) pt.length - qt.length else pt.compareTo(qt).let { if (it != 0) it else p.length - q.length }
        } else p.compareTo(q)
        if (c != 0) return@Comparator c
    }
    x.size - y.size
}

internal fun sortDirs(list: List<FxDir>, o: FxOrder): List<FxDir> {
    val byName = compareBy(naturalOrder) { d: FxDir -> d.name }
    val c = when (o.by) {
        FxSort.DATE -> compareBy<FxDir> { it.m }.then(byName)
        else -> byName
    }
    return list.sortedWith(if (o.asc) c else c.reversed())
}

internal fun sortFiles(list: List<FxFile>, o: FxOrder): List<FxFile> {
    val byName = compareBy(naturalOrder) { f: FxFile -> f.name }
    val c = when (o.by) {
        FxSort.NAME -> byName
        FxSort.DATE -> compareBy<FxFile> { it.m }.then(byName)
        FxSort.TYPE -> compareBy<FxFile> { it.ext }.then(byName)
        FxSort.SIZE -> compareBy<FxFile> { it.size }.then(byName)
    }
    return list.sortedWith(if (o.asc) c else c.reversed())
}

/** 파일 크기: 1023B · 12KB · 3.4MB · 1.2GB */
internal fun sizeText(n: Long): String = when {
    n < 1024 -> "${n}B"
    n < 1024 * 1024 -> "${(n + 1023) / 1024}KB"
    n < 1024L * 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1fMB", n / 1048576.0).replace(".0MB", "MB")
    else -> String.format(java.util.Locale.ROOT, "%.1fGB", n / 1073741824.0)
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val MD = DateTimeFormatter.ofPattern("MM-dd")
private val YMD = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** 고친 때: 오늘이면 14:05, 올해면 12-03, 그 전이면 2025-03-02 */
internal fun dateText(ms: Long, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
    if (ms <= 0) return ""
    val t = Instant.ofEpochMilli(ms).atZone(zone)
    return when {
        t.toLocalDate() == today -> HM.format(t)
        t.year == today.year -> MD.format(t)
        else -> YMD.format(t)
    }
}
