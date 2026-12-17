package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.ContactStore
import kotlinx.coroutines.flow.map
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.roleOf
import com.yoshi0311.cooler.data.net.Duty
import com.yoshi0311.cooler.data.net.OrgStore
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.RequestError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 조직도·교사 태그·사람 찾기(연락처)의 상태 */
@HiltViewModel
class OrgViewModel @Inject constructor(
    private val org: OrgStore,
    private val tagStore: com.yoshi0311.cooler.data.net.TagStore,
    private val contacts: ContactStore,
    private val notices: Notices,
    neis: com.yoshi0311.cooler.data.net.NeisSrv,
) : ViewModel() {
    fun notify(text: String) = notices.say(text)

    /** 1분마다 (오늘 "YYYYMMDD", 지금 분) — 칩의 차례(지금·다음·끝남)가 시간 따라 바뀐다 */
    private val clock = kotlinx.coroutines.flow.flow {
        while (true) {
            val c = java.util.Calendar.getInstance()
            emit(String.format(java.util.Locale.ROOT, "%04d%02d%02d", c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH)) to
                c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE))
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    /** 사람 id → 오늘 나이스 복무 칩. 오늘 것을 받아 두지 않았으면 비어 있다(주말치는 금요일에 미리 온다) */
    val duties: kotlinx.coroutines.flow.StateFlow<Map<String, Duty.Chip>> =
        kotlinx.coroutines.flow.combine(org.groups, neis.days, neis.hours, clock) { g, days, hours, (today, now) ->
            val (s, e) = Duty.hours(hours) ?: Duty.hours(Duty.DEFAULT_HOURS)!!
            val day = days[today]
            if (day == null) emptyMap()
            else Duty.match(day.items, g.flatMap { it.people }).mapNotNull { (id, items) -> Duty.chip(items, today, now, s, e)?.let { id to it } }.toMap()
        }.flowOn(kotlinx.coroutines.Dispatchers.Default)
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyMap())

    val orgGroups = org.groups
    val orgCollapsed = org.collapsed
    val orgRefreshing = MutableStateFlow(false)
    fun toggleOrgGroup(path: String) = org.toggleCollapsed(path)

    // ── 교사 태그(docs/tags.md) ──
    val tags = tagStore.tags
    val tagMode = tagStore.mode
    /** 조직도 탭에서 켜 둔 태그(누른 차례). 고르기 화면은 저마다 따로 둔다 */
    val orgTagSel = MutableStateFlow<List<String>>(emptyList())
    private var dupFor: List<com.yoshi0311.cooler.data.net.OrgGroup>? = null
    private var dups = emptySet<String>()

    /** 태그에 적는 교사 열쇠: 이름. 조직도에 같은 이름이 둘 이상이면 이름|직위 (직위는 해마다 바뀌어 늘 쓰지는 않는다) */
    fun tagKey(p: Person): String {
        val g = org.groups.value
        if (g !== dupFor) {
            dupFor = g
            dups = g.flatMap { it.people }.distinctBy { it.id }.groupBy { it.name }.filterValues { it.size > 1 }.keys
        }
        return if (p.name in dups) p.id else p.name
    }

    /** 태그를 가진 사람들(조직도에 지금 있는 사람만) */
    fun tagPeople(name: String): List<Person> {
        val m = tags.value.firstOrNull { it.name == name }?.members ?: return emptyList()
        return org.groups.value.flatMap { it.people }.distinctBy { it.id }.filter { tagKey(it) in m }
    }

    fun addTag(name: String) = tagStore.add(name)
    fun setTag(name: String, people: List<Person>, on: Boolean) = tagStore.set(name, people.map(::tagKey), on)
    fun renameTag(old: String, new: String): Boolean =
        tagStore.rename(old, new).also { ok -> if (ok) orgTagSel.value = orgTagSel.value.map { if (it == old) new.trim() else it } }
    fun deleteTag(name: String) { tagStore.delete(name); orgTagSel.value = orgTagSel.value - name }
    fun cycleTagMode() = tagStore.cycleMode()
    var orgScroll: Pair<Int, Int>
        get() = org.scroll
        set(v) { org.scroll = v }

    private val contactInfo = contacts.contacts
    private val extPrefix = contacts.prefix

    /** 그 사람에게 걸 수 있는 번호들: 개인 번호, 직통(내선 앞 번호 + 내선). 내선은 가져온 것이 조직도 것보다 먼저다 */
    fun phoneOf(p: Person): String = contactInfo.value[p.id]?.phone.orEmpty()
    fun extOf(p: Person): String = contactInfo.value[p.id]?.ext.orEmpty().ifBlank { p.ext }
    fun dutyOf(p: Person): String = contactInfo.value[p.id]?.duty.orEmpty()
    fun directOf(p: Person): String = if (extOf(p).isBlank() || extPrefix.value.isBlank()) "" else extPrefix.value.trim() + extOf(p)

    /** 조직도 새로 받기. quiet 는 화면이 알아서 부르는 것(10분마다) — 돌림 표시도 실패 안내도 없다 */
    fun refreshOrg(quiet: Boolean) {
        if (orgRefreshing.value) return
        if (!quiet) orgRefreshing.value = true
        viewModelScope.launch {
            try { org.refresh() } catch (e: RequestError) { if (!quiet) notify(e.message ?: "불러오지 못했습니다") } finally { orgRefreshing.value = false }
        }
    }

    /** 쪽지의 보낸사람(`이름:담당(아이디)`)을 조직도에서 찾는다. 없으면 이름·담당만 아는 사람 */
    fun personOf(sender: String): Person {
        val name = nameOf(sender)
        val role = roleOf(sender)
        val all = org.groups.value.flatMap { it.people }.filter { it.name == name }
        return all.firstOrNull { it.role == role } ?: all.firstOrNull() ?: Person(name, role, "", "", "?", "")
    }
}
