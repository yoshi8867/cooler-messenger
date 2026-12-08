package com.yoshi0311.cooler.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 짝짓기 정보. 중계 서버 주소는 일반 prefs("settings"), 열쇠는 SecretStore 에만 둔다 */
@Singleton
class PairSettings @Inject constructor(@ApplicationContext ctx: Context, private val secrets: SecretStore) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _url = MutableStateFlow(p.getString(URL, null)?.takeIf { key() != null })

    /** 중계 서버 주소. 짝짓기 전(또는 열쇠를 못 읽으면) null */
    val url: StateFlow<String?> = _url

    fun key(): ByteArray? = secrets.get(KEY)?.let { runCatching { Wire.keyFromText(it) }.getOrNull() }

    fun save(link: PairLink) {
        secrets.put(KEY, link.keyText)
        p.edit().putString(URL, link.url).apply()
        _url.value = link.url
    }

    fun clear() {
        secrets.remove(KEY)
        p.edit().remove(URL).apply()
        _url.value = null
    }

    private companion object {
        const val URL = "relay_url"
        const val KEY = "pair_key"
    }
}
