package com.yoshi0311.cooler.data.net

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class Person(val name: String, val role: String, val tail: String, val ext: String, val st: String, val dept: String) {
    /** 즐겨찾기에 쓰는 표. 같은 사람이 여러 묶음에 나와도 같다 */
    val id get() = "$name|$role"
}

data class OrgGroup(val dept: String, val path: String, val people: List<Person>)

/** 조직도 고침의 한 걸음(새 묶음 하나마다): 옛 [from] 번째 묶음을 그대로, 또는 [ops](자리, 지울 수, 넣을 사람 — 적힌 차례대로)로 고쳐서, 또는 새 묶음 [group] */
class OrgStep(val from: Int, val ops: List<Triple<Int, Int, List<Person>>> = emptyList(), val group: OrgGroup? = null)

/** 조직도. PC 에서 받아 파일 하나에 두고(PC 가 꺼져 있어도 보인다), 접은 묶음·즐겨찾기를 기억한다 */
@Singleton
class OrgStore @Inject constructor(@ApplicationContext ctx: Context, private val conn: Connection) {
    private val file = File(ctx.filesDir, "org.json")
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
    private var ver = saved?.optString("ver").orEmpty()      // 가진 뼈대의 표 — PC 가 준 것을 그대로 돌려준다
    private val _groups = MutableStateFlow(saved?.let { parse(it) } ?: emptyList())
    val groups: StateFlow<List<OrgGroup>> = _groups

    private val _collapsed = MutableStateFlow(p.getStringSet(COLLAPSED, emptySet())!!.toSet())
    /** 접어 둔 묶음의 path */
    val collapsed: StateFlow<Set<String>> = _collapsed

    private val _favorites = MutableStateFlow(p.getStringSet(FAVORITES, emptySet())!!.toSet())
    /** 즐겨찾는 사람의 [Person.id] */
    val favorites: StateFlow<Set<String>> = _favorites

    /** PC 에서 새로 받는다. 실패는 [RequestError].
     * 가진 뼈대의 표(ver)를 함께 보내면 PC 는 뼈대가 그대로일 때 상태 글자(st)만, 달라졌으면 바뀐 데만(patch) 준다.
     * 옛 PC 는 ver 를 모르고 늘 전부 준다 */
    suspend fun refresh() {
        val have = _groups.value
        var frame = conn.request("org", if (ver.isEmpty() || have.isEmpty()) emptyMap() else mapOf("ver" to ver, "patch" to 1)).first()
        var next = when {
            frame.has("groups") -> parse(frame)
            frame.has("patch") -> runCatching { patched(have, steps(frame.getJSONArray("patch"))) }.getOrNull()?.let { withStates(it, frame.optString("st")) }
            else -> withStates(have, frame.optString("st"))
        }
        if (next == null) {                 // 고침이 안 맞는다(있을 수 없는 일) → 전부 다시
            frame = conn.request("org").first()
            next = parse(frame)
        }
        ver = frame.optString("ver")
        _groups.value = next
        withContext(Dispatchers.IO) { runCatching { file.writeText(dump(ver, next).toString()) } }
    }

    private fun steps(arr: JSONArray): List<OrgStep> = (0 until arr.length()).map { i ->
        val o = arr.optJSONObject(i) ?: return@map OrgStep(arr.getInt(i))
        if (!o.has("ops")) return@map OrgStep(-1, group = parseGroup(o))
        val dept = _groups.value.getOrNull(o.getInt("i"))?.dept.orEmpty()
        val ops = o.getJSONArray("ops")
        OrgStep(o.getInt("i"), (0 until ops.length()).map { j ->
            val op = ops.getJSONArray(j)
            Triple(op.getInt(0), op.getInt(1), parsePeople(op.getJSONArray(2), dept))
        })
    }

    private fun dump(ver: String, groups: List<OrgGroup>) = JSONObject().put("ver", ver).put("groups", JSONArray(groups.map { g ->
        JSONObject().put("dept", g.dept).put("path", g.path).put("people", JSONArray(g.people.map {
            JSONObject().put("name", it.name).put("role", it.role).put("tail", it.tail).put("ext", it.ext).put("st", it.st)
        }))
    }))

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
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseGroup) }
    }

    private fun parseGroup(g: JSONObject): OrgGroup {
        val dept = g.optString("dept")
        return OrgGroup(dept, g.optString("path").ifEmpty { dept }, parsePeople(g.optJSONArray("people"), dept))
    }

    private fun parsePeople(people: JSONArray?, dept: String) = (0 until (people?.length() ?: 0)).mapNotNull { j ->
        val o = people!!.optJSONObject(j) ?: return@mapNotNull null
        Person(o.optString("name"), o.optString("role"), o.optString("tail"), o.optString("ext"), o.optString("st"), dept)
    }

    companion object {
        /** 상태 글자(사람마다 하나, 묶음을 앞에서부터 훑은 차례)를 입힌다. 사람 수와 안 맞으면 null */
        fun withStates(groups: List<OrgGroup>, st: String): List<OrgGroup>? {
            if (st.length != groups.sumOf { it.people.size }) return null
            var i = 0
            return groups.map { g -> g.copy(people = g.people.map { it.copy(st = when (st[i++]) { '0' -> "로그오프"; '1' -> "온라인"; '2' -> "부재중"; else -> "?" }) }) }
        }

        /** 바뀐 데만 고친다. 묶음마다 [OrgStep] 하나 — 번호가 안 맞으면 예외(부르는 쪽이 전부 다시 받는다) */
        fun patched(old: List<OrgGroup>, steps: List<OrgStep>): List<OrgGroup> = steps.map { s ->
            s.group ?: old[s.from].let { g ->
                if (s.ops.isEmpty()) g else g.copy(people = g.people.toMutableList().also { list ->
                    for ((at, n, put) in s.ops) { repeat(n) { list.removeAt(at) }; list.addAll(at, put) }
                })
            }
        }

        private const val COLLAPSED = "org_collapsed"
        private const val FAVORITES = "org_favorites"
        private const val SCROLL_INDEX = "org_scroll_index"
        private const val SCROLL_OFFSET = "org_scroll_offset"
    }
}
