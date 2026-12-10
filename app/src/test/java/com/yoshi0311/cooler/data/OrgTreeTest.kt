package com.yoshi0311.cooler.data

import com.yoshi0311.cooler.data.net.OrgGroup
import com.yoshi0311.cooler.data.net.OrgStep
import com.yoshi0311.cooler.data.net.OrgStore
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.orgRows
import org.junit.Assert.assertEquals
import org.junit.Test

class OrgTreeTest {
    private fun p(n: String) = Person(n, "", "", "", "온라인", "")
    private val groups = listOf(
        OrgGroup("교장실", "교장실", listOf(p("가"))),
        OrgGroup("1학년부", "학년별 › 1학년부", listOf(p("나"))),
        OrgGroup("1반", "학년별 › 1학년부 › 담임 › 인문반 › 1반", listOf(p("다"))),
        OrgGroup("2반", "학년별 › 1학년부 › 담임 › 인문반 › 2반", listOf(p("라"), p("마"))),
    )
    private fun show(collapsed: Set<String>) =
        orgRows(groups, collapsed).map { "${it.depth}" + (it.person?.name ?: "${it.name}(${it.count})") }

    @Test fun 상태_글자를_차례대로_입힌다() {
        assertEquals(listOf("로그오프", "부재중", "?", "온라인", "온라인"), OrgStore.withStates(groups, "02?11")!!.flatMap { it.people }.map { it.st })
        assertEquals(null, OrgStore.withStates(groups, "0211"))
    }

    @Test fun 바뀐_데만_고친다() {
        val got = OrgStore.patched(groups, listOf(
            OrgStep(3, listOf(Triple(1, 1, emptyList()), Triple(0, 0, listOf(p("새"))))),      // 「마」 빠지고 맨 앞에 「새」
            OrgStep(-1, group = OrgGroup("3반", "새 묶음", listOf(p("바")))),
            OrgStep(0),
        ))
        assertEquals(listOf("2반:새,라", "3반:바", "교장실:가"), got.map { g -> g.dept + ":" + g.people.joinToString(",") { it.name } })
        assertEquals(true, runCatching { OrgStore.patched(groups, listOf(OrgStep(9))) }.isFailure)
    }

    @Test fun 다_펴면_겹치는_윗폴더는_한_번만() = assertEquals(
        listOf("0교장실(1)", "1가", "0학년별(4)", "11학년부(4)", "2나", "2담임(3)", "3인문반(3)", "41반(1)", "5다", "42반(2)", "5라", "5마"),
        show(emptySet()),
    )

    @Test fun 접은_폴더_아래는_안_나온다() = assertEquals(
        listOf("0교장실(1)", "1가", "0학년별(4)", "11학년부(4)", "2나", "2담임(3)"),
        show(setOf("학년별 › 1학년부 › 담임")),
    )

    @Test fun 여러_묶음에_든_사람은_한_번만_센다() = assertEquals(
        listOf("0교과(2)", "1국어(2)", "1담임(1)"),
        orgRows(listOf(
            OrgGroup("국어", "교과 › 국어", listOf(p("가"), p("나"))),
            OrgGroup("담임", "교과 › 담임", listOf(p("가"))),
        ), setOf("교과 › 국어", "교과 › 담임")).map { "${it.depth}" + (it.person?.name ?: "${it.name}(${it.count})") },
    )

    @Test fun 맨_위를_접으면_그_줄만() = assertEquals(listOf("0교장실(1)", "0학년별(4)"), show(setOf("교장실", "학년별")))
}
