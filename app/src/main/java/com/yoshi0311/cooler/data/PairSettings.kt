package com.yoshi0311.cooler.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 연동 정보. 중계 서버 주소는 일반 prefs("settings"), 열쇠는 SecretStore 에만 둔다 */
@Singleton
class PairSettings @Inject constructor(@ApplicationContext ctx: Context, private val secrets: SecretStore) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _url = MutableStateFlow(p.getString(URL, null)?.takeIf { key() != null })

    /** 중계 서버 주소. 연동 전(또는 열쇠를 못 읽으면) null */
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

    /** 폰에 저장된 메시지가 어느 PC(방 번호) 것인가. 연동이 바뀌면 옛 PC 의 메시지를 버리는 데 쓴다 */
    var dbRoom: String?
        get() = p.getString(DB_ROOM, null)
        set(v) = p.edit().putString(DB_ROOM, v).apply()

    /** 폰에 저장된 메시지 글이 몇 번째 꼴인가. PC 가 글에 싣는 것이 늘면(이모티콘 표시) 최근 것을 한 번 다시 받는 데 쓴다 */
    var textVer: Int
        get() = p.getInt(TEXT_VER, 0)
        set(v) = p.edit().putInt(TEXT_VER, v).apply()

    /** 이 폰(설치)의 표. 중계 서버가 같은 폰의 옛 연결을 알아보고 내보내는 데만 쓴다(아무 뜻 없는 무작위 글자) */
    val deviceId: String by lazy {
        p.getString(DEVICE, null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString(DEVICE, it).apply() }
    }

    private companion object {
        const val DEVICE = "device_id"
        const val DB_ROOM = "db_room"
        const val TEXT_VER = "text_ver"
        const val URL = "relay_url"
        const val KEY = "pair_key"
    }
}
