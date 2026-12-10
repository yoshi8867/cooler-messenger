package com.yoshi0311.cooler.data.net

import android.content.Context
import com.yoshi0311.cooler.data.TtBook
import com.yoshi0311.cooler.data.TtWeek
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 교사 시간표 — 전원 · 전 주를 폰에 넣어 두고 화면은 그것으로 바로 그린다(PC 를 기다리지 않는다).
 * 새로 받을 때는 가진 것의 지문(기본 하나 + 주마다 하나)을 보내 달라진 조각만 받는다 — 대개는 「그대로」 한 줄이다.
 */
@Singleton
class TimetableStore @Inject constructor(@ApplicationContext ctx: Context, private val conn: Connection) {
    private val file = File(ctx.filesDir, "timetable.json")
    private val mutex = Mutex()
    private var kept: JSONObject? = null          // 파일에 적힌 꼴: {hb, hw, base, weeks: [주…], mondays, saved}
    private var opened = false

    private val _book = MutableStateFlow<TtBook?>(null)
    /** 넣어 둔 시간표. 아직 한 번도 못 받았으면 null */
    val book: StateFlow<TtBook?> = _book

    /** 파일에 넣어 둔 것을 연다(한 번만) */
    suspend fun open() = mutex.withLock { openLocked() }

    private suspend fun openLocked() = withContext(Dispatchers.IO) {
        if (opened) return@withContext
        opened = true
        runCatching { JSONObject(file.readText()) }.getOrNull()?.let { kept = it; _book.value = bookOf(it) }
    }

    /** PC 에 달라진 것을 물어 고친다. 실패는 [RequestError] — 넣어 둔 것은 그대로 남는다 */
    suspend fun refresh() = mutex.withLock {
        openLocked()
        val old = kept
        val r = conn.request("tt_all", mapOf("hb" to (old?.optString("hb") ?: ""), "hw" to (old?.optJSONArray("hw") ?: JSONArray()))).first()
        withContext(Dispatchers.IO) {
            val hw = r.optJSONArray("hw") ?: JSONArray()
            val fresh = r.optJSONObject("weeks") ?: JSONObject()
            val base = r.optJSONObject("base") ?: old?.optJSONObject("base") ?: throw RequestError("시간표를 받지 못했습니다.")
            val weeks = JSONArray()
            for (i in 0 until hw.length()) weeks.put(fresh.optJSONObject(i.toString()) ?: old?.optJSONArray("weeks")?.optJSONObject(i) ?: JSONObject.NULL)
            val next = JSONObject().put("hb", r.optString("hb")).put("hw", hw).put("base", base).put("weeks", weeks)
                .put("mondays", r.optJSONArray("mondays") ?: JSONArray()).put("saved", r.optString("saved"))
            val changed = r.has("base") || fresh.length() > 0 || old == null || old.optString("saved") != next.optString("saved") || old.optJSONArray("mondays").toString() != next.optJSONArray("mondays").toString()
            kept = next
            if (changed) {
                _book.value = bookOf(next)
                runCatching { File(file.path + ".tmp").also { it.writeText(next.toString()) }.renameTo(file) }
            }
        }
    }

    suspend fun clear() = mutex.withLock { kept = null; _book.value = null; file.delete() }

    private fun bookOf(o: JSONObject): TtBook {
        fun ints(a: JSONArray?) = List(a?.length() ?: 0) { a!!.optInt(it) }
        fun texts(a: JSONArray?) = List(a?.length() ?: 0) { a!!.optString(it) }
        val base = o.optJSONObject("base") ?: JSONObject()
        val cells = base.optJSONArray("cells")
        val weeks = o.optJSONArray("weeks")
        return TtBook(
            texts(base.optJSONArray("names")), texts(base.optJSONArray("subjects")), List(cells?.length() ?: 0) { ints(cells!!.optJSONArray(it)) },
            texts(o.optJSONArray("mondays")),
            List(weeks?.length() ?: 0) { i -> weeks!!.optJSONObject(i)?.let { w -> TtWeek(w.optInt("full") == 1, ints(w.optJSONArray("c"))) } },
            o.optString("saved"),
        )
    }
}
