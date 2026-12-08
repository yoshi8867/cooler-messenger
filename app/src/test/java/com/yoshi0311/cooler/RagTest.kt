package com.yoshi0311.cooler

import com.yoshi0311.cooler.data.Rag
import com.yoshi0311.cooler.data.Tokenizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RagTest {
    /** 앱의 토크나이저가 원본(HF tokenizers)과 같은 번호를 낸다. 모델을 받아 둔 PC 에서만 돈다(tools/rag_model.py get) */
    @Test
    fun tokenizer_matches_the_original() {
        val dir = File("../tools/rag_model")
        val check = File(dir, "tok_check.tsv")
        assumeTrue(check.exists())
        val tok = File(dir, "vocab.txt").useLines { Tokenizer(it) }
        check.readLines().forEach { ln ->
            val (ids, text) = ln.split("\t", limit = 2)
            assertEquals(text, ids, tok.encode(text, 512).joinToString(" "))
        }
        assertEquals(16, tok.encode("가 나 다 라 마 바 사 아 자 차 카 타 파 하 ".repeat(9), 16).size)
    }

    @Test
    fun vector_survives_the_blob() {
        val v = floatArrayOf(0.25f, -1.5f, 3f)
        assertArrayEquals(v, Rag.floats(Rag.bytes(v)), 0f)
    }
}
