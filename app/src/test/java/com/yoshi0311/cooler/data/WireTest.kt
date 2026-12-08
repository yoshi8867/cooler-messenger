package com.yoshi0311.cooler.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 기준값은 PC쪽 파이썬 구현이 낸 것. 여기서 어긋나면 PC와 말이 안 통한다 */
class WireTest {
    private val key = ByteArray(32) { it.toByte() }
    private val nonce = ByteArray(12) { (100 + it).toByte() }
    private val plain = """{"t":"hello","id":"a1","ts":1796700000000,"since":12468,"말":"한글 ✓"}"""
    private val frame =
        """{"n":"ZGVmZ2hpamtsbW5v","c":"jhPdKNz9mtJaLemZmJaS4c0iiNymrWToSTHKrA8xpLP8Kwb/3DrUfORsKfbfhmpjiMHmH4Gf+0IVXVuZnIZ4ckbmUFGy9KZMWhA8agU0g8+NtKMolMQ52W9gJg=="}"""

    @Test fun keyText() {
        assertEquals("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", Wire.keyToText(key))
        assertArrayEquals(key, Wire.keyFromText("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"))
    }

    @Test fun room() = assertEquals("610f0507298065cc3d8d784b6d49a767", Wire.roomOf(key))

    @Test fun sealMatchesReference() = assertEquals(frame, Wire.seal(key, "phone", plain, nonce))

    @Test fun openRoundTrip() = assertEquals(plain, Wire.open(key, "phone", frame))

    @Test fun openWithOtherSenderFails() {
        assertThrows(Exception::class.java) { Wire.open(key, "pc", frame) }
    }

    @Test fun tamperedCipherFails() {
        val bad = frame.replace("\"c\":\"j", "\"c\":\"k")
        assertNotEquals(frame, bad)
        assertThrows(Exception::class.java) { Wire.open(key, "phone", bad) }
    }

    @Test fun randomNonceRoundTrip() {
        val a = Wire.seal(key, "pc", plain)
        val b = Wire.seal(key, "pc", plain)
        assertNotEquals(a, b)
        assertEquals(plain, Wire.open(key, "pc", a))
    }
}
