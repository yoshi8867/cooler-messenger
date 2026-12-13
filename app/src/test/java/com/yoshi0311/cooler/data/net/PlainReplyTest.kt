package com.yoshi0311.cooler.data.net

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainReplyTest {
    @Test fun 마크다운을_걷는다() = assertEquals(
        "고쳤습니다\n· 표를 민다\n· 단추를 단다",
        plainReply("## 고쳤습니다\n- **표**를 민다\n* `단추`를 단다"),
    )

    @Test fun 표_줄긋기는_뺀다() = assertEquals("| 가 | 나 |\n| 1 | 2 |", plainReply("| 가 | 나 |\n|---|:---:|\n| 1 | 2 |"))

    @Test fun 빈_줄은_둘까지() = assertEquals("앞\n\n뒤", plainReply("  앞\n\n\n\n뒤  "))
}
