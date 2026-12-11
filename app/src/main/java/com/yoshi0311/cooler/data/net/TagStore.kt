package com.yoshi0311.cooler.data.net

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** 교사 태그 하나. [members] 는 교사 열쇠(보통 이름 — [com.yoshi0311.cooler.ui.AppViewModel.tagKey]) */
data class Tag(val name: String, val members: Set<String>)

/**
 * 교사 태그(docs/tags.md). 폰 안에만 둔다 — settings prefs 에 두어 백업 zip 에 저절로 실린다.
 * 조직도에서 사라진 사람의 열쇠도 지우지 않는다(다시 나타나면 다시 붙는다).
 */
@Singleton
class TagStore @Inject constructor(@ApplicationContext ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _tags = MutableStateFlow(load())
    /** 적힌 차례대로 */
    val tags: StateFlow<List<Tag>> = _tags

    private val _mode = MutableStateFlow(p.getInt(MODE, ONE))
    /** 여러 태그를 어떻게 합칠지: [ONE] 하나만 · [ANY] 하나라도 · [ALL] 모두 */
    val mode: StateFlow<Int> = _mode

    /** 새 태그. 비었거나 이미 있으면 false */
    fun add(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || _tags.value.any { it.name == n }) return false
        save(_tags.value + Tag(n, emptySet()))
        return true
    }

    fun rename(old: String, new: String): Boolean {
        val n = new.trim()
        if (n.isEmpty() || (n != old && _tags.value.any { it.name == n })) return false
        save(_tags.value.map { if (it.name == old) it.copy(name = n) else it })
        return true
    }

    fun delete(name: String) = save(_tags.value.filterNot { it.name == name })

    /** [keys] 모두에게 [name] 을 붙이거나([on]) 뗀다 */
    fun set(name: String, keys: Collection<String>, on: Boolean) =
        save(_tags.value.map { if (it.name != name) it else it.copy(members = if (on) it.members + keys else it.members - keys.toSet()) })

    fun cycleMode(): Int {
        val m = (_mode.value + 1) % 3
        _mode.value = m
        p.edit().putInt(MODE, m).apply()
        return m
    }

    private fun load(): List<Tag> = runCatching {
        val a = JSONArray(p.getString(TAGS, "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val m = o.getJSONArray("m")
            Tag(o.getString("n"), (0 until m.length()).map(m::getString).toSet())
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<Tag>) {
        _tags.value = list
        p.edit().putString(TAGS, JSONArray(list.map { JSONObject().put("n", it.name).put("m", JSONArray(it.members.toList())) }).toString()).apply()
    }

    companion object {
        const val ONE = 0
        const val ANY = 1
        const val ALL = 2
        private const val TAGS = "org_tags"
        private const val MODE = "org_tag_mode"
    }
}
