package com.yoshi0311.cooler.data.net

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class Person(val name: String, val role: String, val tail: String, val ext: String, val st: String, val dept: String) {
    /** 즐겨찾기에 쓰는 표. 같은 사람이 여러 묶음에 나와도 같다 */
    val id get() = "$name|$role"
}

data class OrgGroup(val dept: String, val path: String, val people: List<Person>)

/** 조직도. PC 에서 받아 파일 하나에 두고(PC 가 꺼져 있어도 보인다), 접은 묶음·즐겨찾기를 기억한다 */
@Singleton
class OrgStore @Inject constructor(@ApplicationContext ctx: Context, private val conn: Connection) {
    private val file = File(ctx.filesDir, "org.json")
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _groups = MutableStateFlow(runCatching { parse(JSONObject(file.readText())) }.getOrDefault(emptyList()))
    val groups: StateFlow<List<OrgGroup>> = _groups

    private val _collapsed = MutableStateFlow(p.getStringSet(COLLAPSED, emptySet())!!.toSet())
    /** 접어 둔 묶음의 path */
    val collapsed: StateFlow<Set<String>> = _collapsed

    private val _favorites = MutableStateFlow(p.getStringSet(FAVORITES, emptySet())!!.toSet())
    /** 즐겨찾는 사람의 [Person.id] */
    val favorites: StateFlow<Set<String>> = _favorites

    /** PC 에서 새로 받는다. 실패는 [RequestError] */
    suspend fun refresh() {
        val frame = conn.request("org").first()
        _groups.value = parse(frame)
        withContext(Dispatchers.IO) { runCatching { file.writeText(frame.toString()) } }
    }

    /** 조직도 화면을 마지막으로 보던 자리(첫 줄 번호, 그 줄이 밀린 만큼). 앱을 닫았다 열어도 남는다 */
    var scroll: Pair<Int, Int>
        get() = p.getInt(SCROLL_INDEX, 0) to p.getInt(SCROLL_OFFSET, 0)
        set(v) = p.edit().putInt(SCROLL_INDEX, v.first).putInt(SCROLL_OFFSET, v.second).apply()

    fun toggleCollapsed(path: String) = flip(_collapsed, COLLAPSED, path)
    fun toggleFavorite(id: String) = flip(_favorites, FAVORITES, id)

    private fun flip(flow: MutableStateFlow<Set<String>>, name: String, item: String) {
        val next = if (item in flow.value) flow.value - item else flow.value + item
        flow.value = next
        p.edit().putStringSet(name, next).apply()
    }

    private fun parse(frame: JSONObject): List<OrgGroup> {
        val arr = frame.optJSONArray("groups") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val g = arr.optJSONObject(i) ?: return@mapNotNull null
            val dept = g.optString("dept")
            val people = g.optJSONArray("people")
            OrgGroup(dept, g.optString("path").ifEmpty { dept }, (0 until (people?.length() ?: 0)).mapNotNull { j ->
                val o = people!!.optJSONObject(j) ?: return@mapNotNull null
                Person(o.optString("name"), o.optString("role"), o.optString("tail"), o.optString("ext"), o.optString("st"), dept)
            })
        }
    }

    private companion object {
        const val COLLAPSED = "org_collapsed"
        const val FAVORITES = "org_favorites"
        const val SCROLL_INDEX = "org_scroll_index"
        const val SCROLL_OFFSET = "org_scroll_offset"
    }
}
