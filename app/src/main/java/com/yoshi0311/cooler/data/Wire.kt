package com.yoshi0311.cooler.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * PC ↔ 폰 암호 규약. PC쪽 파이썬 구현과 바이트 단위로 같아야 한다(WireTest 의 기준값이 그 증거).
 * - 열쇠 K: 32바이트. 글자 표현은 base64url(패딩 없음)
 * - 암호 열쇠 = SHA-256("cooler-enc-v1" + K), 방 번호 = SHA-256("cooler-room-v1" + K) 16진수 앞 32자
 * - 봉투 = {"n":"<nonce 12바이트 base64>","c":"<암호문+태그 16바이트 base64>"} (이 순서, 공백 없음)
 * - AES-256-GCM, AAD = 보낸 쪽 이름 "pc" 또는 "phone"
 * - 압축 봉투 = {"n":…,"c":…,"z":1}: 알맹이를 zlib 으로 줄인 뒤 암호화. PC→폰만 쓴다(폰이 명령에 "zip":1 을 실어 알린다)
 */
object Wire {
    const val KEY_BYTES = 32
    const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    private val N_RE = Regex("\"n\"\\s*:\\s*\"([A-Za-z0-9+/=]*)\"")
    private val C_RE = Regex("\"c\"\\s*:\\s*\"([A-Za-z0-9+/=]*)\"")

    fun roomOf(key: ByteArray): String =
        derive("cooler-room-v1", key).joinToString("") { "%02x".format(it) }.take(32)

    fun keyFromText(s: String): ByteArray =
        Base64.getUrlDecoder().decode(s.trim()).also { checkKey(it) }

    fun keyToText(k: ByteArray): String {
        checkKey(k)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(k)
    }

    /** plainJson 을 봉투 글자로. nonce 는 시험용으로만 넘기고 평소엔 비워 둔다(매번 새로 뽑음) */
    fun seal(key: ByteArray, sender: String, plainJson: String, nonce: ByteArray? = null): String {
        val n = nonce ?: ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        require(n.size == NONCE_BYTES) { "nonce 는 ${NONCE_BYTES}바이트" }
        val c = cipher(Cipher.ENCRYPT_MODE, key, sender, n).doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return "{\"n\":\"${enc.encodeToString(n)}\",\"c\":\"${enc.encodeToString(c)}\"}"
    }

    /**
     * 봉투를 풀어 알맹이 JSON 글자로. 형식이 틀리거나 열쇠·보낸 쪽·내용이 안 맞으면 예외.
     * 봉투에 "z":1 이 있으면 알맹이가 zlib 으로 줄여져 있다(PC 는 우리가 명령에 "zip":1 을 실은 뒤에만 그렇게 보낸다).
     */
    fun open(key: ByteArray, sender: String, frame: String): String {
        val nText = N_RE.find(frame)?.groupValues?.get(1) ?: throw IllegalArgumentException("봉투에 n 이 없음")
        val cText = C_RE.find(frame)?.groupValues?.get(1) ?: throw IllegalArgumentException("봉투에 c 가 없음")
        val dec = Base64.getDecoder()
        val n = dec.decode(nText)
        require(n.size == NONCE_BYTES) { "nonce 는 ${NONCE_BYTES}바이트" }
        val plain = cipher(Cipher.DECRYPT_MODE, key, sender, n).doFinal(dec.decode(cText))
        return String(if (Z_RE.containsMatchIn(frame)) inflate(plain) else plain, Charsets.UTF_8)
    }

    // 닫는 중괄호는 꼭 `\}` 로 — 안드로이드(ICU)는 맨 `}` 를 문법 오류로 보고, 그러면 Wire 가 통째로 못 쓰게 된다(JVM 시험은 통과해 버린다)
    private val Z_RE = Regex(""""z"\s*:\s*1\s*\}\s*$""")
    private const val UNZIP_MAX = 8_000_000      // 풀었을 때 이보다 크면 버린다(압축 폭탄 막이)

    private fun inflate(b: ByteArray): ByteArray {
        val inf = java.util.zip.Inflater()
        try {
            inf.setInput(b)
            val out = java.io.ByteArrayOutputStream(b.size * 4)
            val buf = ByteArray(16 * 1024)
            while (!inf.finished()) {
                val k = inf.inflate(buf)
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) throw IllegalArgumentException("압축이 깨짐")
                out.write(buf, 0, k)
                require(out.size() <= UNZIP_MAX) { "풀어 보니 너무 큼" }
            }
            return out.toByteArray()
        } finally {
            inf.end()
        }
    }

    // ── 에이전트 속봉투 ──────────────────────────────────────────────
    // 에이전트 열쇠 A 에서 뽑은 열쇠(agKey)로 한 번 더 싼다. AAD 는 "pc-ag"/"phone-ag".
    // 폰에서는 agKey 를 Keystore 에 넣어 생체인증에 묶으므로 java.security.Key 를 받는다([AgentKey]).

    /** 에이전트 암호 열쇠 = SHA-256("cooler-agent-v1" + A) */
    fun agKey(a: ByteArray): ByteArray = derive("cooler-agent-v1", a)

    /** Keystore 열쇠는 IV 를 스스로 뽑아야 하므로 nonce 는 시험(날 열쇠)에서만 준다 */
    fun sealWith(k: java.security.Key, aad: String, plainJson: String, nonce: ByteArray? = null): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        if (nonce == null) c.init(Cipher.ENCRYPT_MODE, k) else c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(aad.toByteArray(Charsets.US_ASCII))
        val ct = c.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return "{\"n\":\"${enc.encodeToString(c.iv)}\",\"c\":\"${enc.encodeToString(ct)}\"}"
    }

    fun openWith(k: java.security.Key, aad: String, frame: String): String {
        val nText = N_RE.find(frame)?.groupValues?.get(1) ?: throw IllegalArgumentException("봉투에 n 이 없음")
        val cText = C_RE.find(frame)?.groupValues?.get(1) ?: throw IllegalArgumentException("봉투에 c 가 없음")
        val dec = Base64.getDecoder()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, dec.decode(nText)))
        c.updateAAD(aad.toByteArray(Charsets.US_ASCII))
        return String(c.doFinal(dec.decode(cText)), Charsets.UTF_8)
    }

    private fun cipher(mode: Int, key: ByteArray, sender: String, nonce: ByteArray): Cipher {
        require(sender == "pc" || sender == "phone") { "보낸 쪽은 pc 또는 phone" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(derive("cooler-enc-v1", key), "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(sender.toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derive(label: String, key: ByteArray): ByteArray {
        checkKey(key)
        return MessageDigest.getInstance("SHA-256").digest(label.toByteArray(Charsets.US_ASCII) + key)
    }

    private fun checkKey(k: ByteArray) = require(k.size == KEY_BYTES) { "열쇠는 ${KEY_BYTES}바이트" }
}
