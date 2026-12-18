package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import com.yoshi0311.cooler.data.ContactStore
import com.yoshi0311.cooler.data.net.NeisSrv
import com.yoshi0311.cooler.data.net.OrgStore
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.RequestError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

/** 시간표 화면의 상태 */
@HiltViewModel
class TimetableViewModel @Inject constructor(
    private val tt: com.yoshi0311.cooler.data.net.TimetableStore,
    private val contacts: ContactStore,
    neis: NeisSrv,
    org: OrgStore,
) : ViewModel() {
    /** 폰에 넣어 둔 시간표(전원 · 전 주). 화면은 이것으로 바로 그린다 */
    val ttBook = tt.book
    /** 시간표를 PC 에 물어 달라진 것만 받는다. 실패는 [RequestError] — 넣어 둔 것은 남는다 */
    suspend fun refreshTimetable() = tt.refresh()

    /** 시간표 화면에 올린 사람들 */
    val ttPeople = MutableStateFlow<List<Person>>(emptyList())
    val ttNames = contacts.ttNames
    fun setTtName(id: String, name: String?) = contacts.setTtName(id, name)

    /** 받아 둔 나이스 복무(날짜별, 어제부터 그 주 금요일까지)와 근무 시간 — 시간표 칸에 복무를 적는다 */
    val srvDays = neis.days
    val srvHours = neis.hours
    /** 조직도 전체 — 복무의 동명이인을 직급으로 가릴 때 쓴다 */
    val orgGroups = org.groups
}
