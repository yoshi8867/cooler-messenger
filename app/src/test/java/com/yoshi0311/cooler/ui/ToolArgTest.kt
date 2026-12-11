package com.yoshi0311.cooler.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolArgTest {
    @Test fun 셸_명령은_그대로() = assertEquals("echo 꿀", toolArg("echo 꿀"))

    @Test fun 파일_경로만_꺼낸다() =
        assertEquals("""C:\놀이터\hello.txt""", toolArg("""{"file_path": "C:\\놀이터\\hello.txt", "content": "안녕"}"""))

    @Test fun 잘린_JSON_도_꺼낸다() =
        assertEquals("""C:\놀이터\아주 긴 이름…""", toolArg("""{"file_path": "C:\\놀이터\\아주 긴 이름…"""))

    @Test fun 찾을_말() = assertEquals("TODO", toolArg("""{"pattern": "TODO", "path": "src"}"""))

    @Test fun 으뜸_인자가_없으면_그대로() = assertEquals("""{"todos": []}""", toolArg("""{"todos": []}"""))
}
