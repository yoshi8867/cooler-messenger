package com.yoshi0311.cooler.data.net

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 읽기 화면의 본문 보기: 일반 글 / 서식(HTML) 보기와 글씨 크기 — 마지막에 고른 대로 남는다.
 * 서식 원문은 PC 에서 청할 때만 받고(`body`), 받은 것은 캐시 폴더에 둔다(PC 가 꺼져 있어도 다시 보인다).
 */
@Singleton
class BodyStore @Inject constructor(@ApplicationContext ctx: Context, private val conn: Connection) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val dir = File(ctx.cacheDir, "body")

    private val _html = MutableStateFlow(p.getBoolean(HTML, false))
    val html: StateFlow<Boolean> = _html
    private val _scale = MutableStateFlow(p.getFloat(SCALE, 1f))
    /** 글씨 배율 */
    val scale: StateFlow<Float> = _scale

    fun setHtml(on: Boolean) { _html.value = on; p.edit().putBoolean(HTML, on).apply() }

    /** 한 단계(10%) 키우거나 줄인다 */
    fun step(up: Boolean) {
        val next = (Math.round((_scale.value + if (up) 0.1f else -0.1f) * 10) / 10f).coerceIn(MIN, MAX)
        _scale.value = next
        p.edit().putFloat(SCALE, next).apply()
    }

    /** 그 쪽지의 서식 원문(HTML 조각). 실패는 [RequestError] */
    /** 이미 받아 둔 서식 원문(없으면 null). 작은 파일 하나라 화면을 열 때 바로 읽는다 — 일반 글이 먼저 번쩍 보이지 않게 */
    fun cached(box: String, key: Long): String? = runCatching { File(dir, "${box}_$key.html").readText() }.getOrNull()

    suspend fun load(box: String, key: Long): String = withContext(Dispatchers.IO) {
        val file = File(dir, "${box}_$key.html")
        runCatching { file.readText() }.getOrNull()?.let { return@withContext it }
        val out = StringBuilder()
        while (true) {      // 긴 글은 PC 가 나눠 준다
            val f = conn.request("body", mapOf("box" to box, "key" to key, "off" to out.length)).first()
            out.append(f.optString("html"))
            if (f.optBoolean("end", true) || f.optString("html").isEmpty() || out.length > LIMIT) break
        }
        runCatching { dir.mkdirs(); file.writeText(out.toString()) }
        out.toString()
    }

    fun clear() { runCatching { dir.deleteRecursively() } }

    private companion object {
        const val HTML = "body_html"
        const val SCALE = "body_scale"
        const val MIN = 0.7f
        const val MAX = 2.5f
        const val LIMIT = 4_000_000
    }
}
