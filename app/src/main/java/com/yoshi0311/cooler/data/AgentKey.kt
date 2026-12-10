package com.yoshi0311.cooler.data

import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import android.security.keystore.UserNotAuthenticatedException
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/** 잠금을 풀어야(생체인증) 쓸 수 있다 */
class AgentLocked : Exception("잠금을 풀어 주세요")

/** 열쇠가 못 쓰게 됐다(지문을 새로 등록하는 등) — 다시 연동해야 한다 */
class AgentKeyGone : Exception("에이전트 열쇠를 못 쓰게 됐습니다 — 다시 연동해 주세요")

/**
 * 에이전트 열쇠. 연동 링크의 A 에서 뽑은 암호 열쇠(Wire.agKey)를 Android Keystore 에 넣고 A 는 버린다.
 * 열쇠는 생체인증에 묶인다: 인증 한 번에 길어야 [UNLOCK_SEC] 동안만 싸고 풀 수 있고(그 안에서 안 쓰면 잠그는 것은 AgentLink), 밖으로 꺼낼 수 없다(백업에도 안 실린다).
 * 지문을 새로 등록하면 열쇠가 사라진다(안드로이드 기본) → 다시 연동.
 */
@Singleton
class AgentKey @Inject constructor() {
    private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun has(): Boolean = runCatching { ks().containsAlias(ALIAS) }.getOrDefault(false)

    /** `cooler://agent?k=<A>` → 열쇠를 넣는다. 꼴이 틀리면 false. 화면 잠금이 없으면 IllegalStateException(Keystore 가 거절) */
    fun importLink(link: String): Boolean {
        val t = link.trim()
        if (!t.startsWith("cooler://agent?", ignoreCase = true)) return false
        val k = t.substringAfter('?').split('&').firstOrNull { it.startsWith("k=") }?.substring(2)?.trimEnd('=') ?: return false
        val a = runCatching { Wire.keyFromText(k) }.getOrNull() ?: return false
        val enc = Wire.agKey(a)
        a.fill(0)
        val prot = KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(UNLOCK_SEC, KeyProperties.AUTH_BIOMETRIC_STRONG)
                else @Suppress("DEPRECATION") setUserAuthenticationValidityDurationSeconds(UNLOCK_SEC)
            }
            .build()
        try {
            ks().setEntry(ALIAS, KeyStore.SecretKeyEntry(SecretKeySpec(enc, "AES")), prot)
        } catch (e: java.security.KeyStoreException) {
            throw IllegalStateException("화면 잠금과 지문(또는 얼굴)을 먼저 등록해 주세요.", e)
        } finally {
            enc.fill(0)
        }
        return true
    }

    fun clear() { runCatching { ks().deleteEntry(ALIAS) } }

    fun seal(json: String): String = use { Wire.sealWith(it, "phone-ag", json) }

    fun open(frame: String): String = use { Wire.openWith(it, "pc-ag", frame) }

    private fun <T> use(f: (SecretKey) -> T): T {
        val k = ks().getKey(ALIAS, null) as? SecretKey ?: throw AgentKeyGone()
        try {
            return f(k)
        } catch (e: UserNotAuthenticatedException) {
            throw AgentLocked()
        } catch (e: KeyPermanentlyInvalidatedException) {
            clear()
            throw AgentKeyGone()
        }
    }

    companion object {
        private const val ALIAS = "cooler_agent"
        /** 열쇠를 넣을 때 굳는다 — 바꾸면 다시 연동해야 새 값이 먹는다 */
        const val UNLOCK_SEC = 8 * 3600
    }
}
