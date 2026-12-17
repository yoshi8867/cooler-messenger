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

    /** PC 가 줄여 보낸 봉투(pc/tests/test_srv_sched.py 의 ZFRAME) — 풀면 원래 JSON */
    @Test fun zipped() {
        val z = """{"n":"ZGVmZ2hpamtsbW5v","c":"ja1EwsfVcociwWcACNiLjs3GzI0sZxDbfA5qQ163lFPW2yU2wusqbau8tdQ03Dvy+/EmAwGwddqiB1rHbYXFfJ7JlG5cQ9pfF5nnCB2uIF4M6iGqKpjjNvc4J5D4qVDYe61doLybwmH3c8ofv9CgVgFDNw==","z":1}"""
        assertEquals("""{"t":"srv","date":"20261218","pad":"${"가나다라마바".repeat(300)}"}""", Wire.open(key, "pc", z))
        // z 표시를 떼면(옛 폰처럼) 알맹이가 JSON 이 아니다 — 그래서 PC 는 zip 을 밝힌 폰에게만 줄인다
        assertNotEquals('{', Wire.open(key, "pc", z.replace(""","z":1""", "")).first())
    }

    @Test fun openWithOtherSenderFails() {
        assertThrows(Exception::class.java) { Wire.open(key, "pc", frame) }
    }

    @Test fun tamperedCipherFails() {
        val bad = frame.replace("\"c\":\"j", "\"c\":\"k")
        assertNotEquals(frame, bad)
        assertThrows(Exception::class.java) { Wire.open(key, "phone", bad) }
    }

    // 에이전트 속봉투 — 기준값은 pc/tests/test_wire.py 와 같다
    private val agPlain = """{"t":"ag_list","id":"g1","ts":1796700000000}"""
    private val agFrame = """{"n":"ZGVmZ2hpamtsbW5v","c":"Vldu/31Muqxv9qdjF7ByiDrlceFsBwjEx/vxhtNiEgUKFG4GO/P4dnAfdMdgzkAeJOZfHz1YyAocZAvY"}"""
    private val agKey get() = javax.crypto.spec.SecretKeySpec(Wire.agKey(key), "AES")

    @Test fun agKeyMatchesReference() =
        assertEquals("fda9151b8ce90279f9a7dcee0b877330cd501cf10d2fa7c7abe67e44184866cf", Wire.agKey(key).joinToString("") { "%02x".format(it) })

    @Test fun agSealMatchesReference() = assertEquals(agFrame, Wire.sealWith(agKey, "phone-ag", agPlain, nonce))

    @Test fun agOpen() {
        assertEquals(agPlain, Wire.openWith(agKey, "phone-ag", agFrame))
        assertThrows(Exception::class.java) { Wire.openWith(agKey, "pc-ag", agFrame) }        // 보낸 쪽이 다르면 안 풀린다
        assertThrows(Exception::class.java) { Wire.open(key, "phone", agFrame) }               // 쪽지 열쇠로는 안 풀린다
        val r = Wire.sealWith(agKey, "pc-ag", agPlain)                                         // IV 를 스스로 뽑는 길
        assertEquals(agPlain, Wire.openWith(agKey, "pc-ag", r))
    }

    @Test fun randomNonceRoundTrip() {
        val a = Wire.seal(key, "pc", plain)
        val b = Wire.seal(key, "pc", plain)
        assertNotEquals(a, b)
        assertEquals(plain, Wire.open(key, "pc", a))
    }
}
