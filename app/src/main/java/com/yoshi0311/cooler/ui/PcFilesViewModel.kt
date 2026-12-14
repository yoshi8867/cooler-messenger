package com.yoshi0311.cooler.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.net.AgentLink
import com.yoshi0311.cooler.data.net.FxFile
import com.yoshi0311.cooler.data.net.FxListing
import com.yoshi0311.cooler.data.net.PcFiles
import com.yoshi0311.cooler.data.net.RequestError
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 정렬 기준(윈도 탐색기의 「정렬 기준」) */
enum class FxSort(val label: String) { NAME("이름"), DATE("날짜"), TYPE("유형"), SIZE("크기") }

/** 한 영역(폴더·파일)의 정렬: 기준과 오름차순인가 */
data class FxOrder(val by: FxSort, val asc: Boolean) {
    /** 같은 기준을 다시 누르면 차례를 뒤집고, 새 기준은 이름·유형은 오름차순, 날짜·크기는 큰 것(최근 것)부터 */
    fun tap(s: FxSort) = if (s == by) copy(asc = !asc) else FxOrder(s, s == FxSort.NAME || s == FxSort.TYPE)
    fun save() = "${by.name}:${if (asc) 1 else 0}"

    companion object {
        fun load(s: String?, def: FxOrder) = runCatching {
            val (b, a) = s!!.split(':'); FxOrder(FxSort.valueOf(b), a == "1")
        }.getOrDefault(def)
    }
}

/** 「PC 파일」 화면의 상태. PC 와 주고받는 일은 [PcFiles] 가 한다 */
@HiltViewModel
class PcFilesViewModel @Inject constructor(
    private val files: PcFiles, private val link: AgentLink, private val bus: Notices,
    @ApplicationContext ctx: Context,
) : ViewModel() {
    private val prefs = ctx.getSharedPreferences("pcfiles_ui", Context.MODE_PRIVATE)
    fun notify(text: String) = bus.say(text)

    val paired = link.paired
    val locked = link.locked
    val root = link.root
    val states = files.states
    val notices = files.notices

    private val _path = MutableStateFlow(prefs.getString("path", "").orEmpty())
    /** 보고 있는 폴더(기본 폴더에서 본 상대 경로, "" = 기본 폴더). 다시 열면 마지막에 보던 곳 */
    val path: StateFlow<String> = _path
    private val _listing = MutableStateFlow<FxListing?>(null)
    val listing: StateFlow<FxListing?> = _listing
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _found = MutableStateFlow<FxListing?>(null)
    /** 하위 폴더까지 찾은 결과(찾는 말이 있고 「하위 폴더까지」가 켜졌을 때) */
    val found: StateFlow<FxListing?> = _found
    private val _finding = MutableStateFlow(false)
    val finding: StateFlow<Boolean> = _finding

    val dirOrder = MutableStateFlow(FxOrder.load(prefs.getString("dirs", null), FxOrder(FxSort.NAME, true)))
    val fileOrder = MutableStateFlow(FxOrder.load(prefs.getString("files", null), FxOrder(FxSort.NAME, true)))
    /** 위(폴더) 영역이 차지하는 몫 0.15~0.85 */
    val split = MutableStateFlow(prefs.getFloat("split", 0.4f))
    val query = MutableStateFlow("")
    val deep = MutableStateFlow(prefs.getBoolean("deep", false))
    /** 고른 파일들(길게 눌러 고르기). 비면 고르기 모드가 아니다 */
    val picked = MutableStateFlow<Map<String, FxFile>>(emptyMap())

    private val cache = HashMap<String, FxListing>()
    private var listJob: Job? = null
    private var findJob: Job? = null

    fun sortDirs(s: FxSort) { dirOrder.value = dirOrder.value.tap(s); prefs.edit().putString("dirs", dirOrder.value.save()).apply() }
    fun sortFiles(s: FxSort) { fileOrder.value = fileOrder.value.tap(s); prefs.edit().putString("files", fileOrder.value.save()).apply() }
    fun setSplit(v: Float) { split.value = v.coerceIn(0.15f, 0.85f) }
    fun saveSplit() = prefs.edit().putFloat("split", split.value).apply()
    fun setDeep(v: Boolean) { deep.value = v; _found.value = null; prefs.edit().putBoolean("deep", v).apply() }

    /** 폴더를 연다. 받아 둔 목록이 있으면 먼저 보이고 새로 받는다 */
    fun go(p: String, force: Boolean = false) {
        if (p != _path.value) { query.value = ""; _found.value = null; picked.value = emptyMap() }
        _path.value = p
        prefs.edit().putString("path", p).apply()
        _error.value = null
        _listing.value = cache[p]
        if (!force && cache[p] != null) return
        listJob?.cancel()
        listJob = viewModelScope.launch {
            _loading.value = true
            try {
                val l = files.list(p)
                cache[p] = l
                if (_path.value == p) _listing.value = l
            } catch (e: RequestError) {
                if (_path.value != p) return@launch
                // 없는 폴더(지워졌거나 PC 에서 이름이 바뀜): 기본 폴더로 돌아간다
                if (e.fromPc && p.isNotEmpty() && cache[p] == null) { go(""); return@launch }
                _error.value = e.message
            } finally {
                if (_path.value == p) _loading.value = false
            }
        }
    }

    fun refresh() = go(_path.value, force = true)

    /** 위 폴더로. 기본 폴더면 false(화면을 닫는다) */
    fun up(): Boolean {
        val p = _path.value
        if (p.isEmpty()) return false
        go(p.substringBeforeLast('/', ""))
        return true
    }

    fun find(q: String) {
        findJob?.cancel()
        val p = _path.value
        if (q.isBlank()) { _found.value = null; return }
        findJob = viewModelScope.launch {
            _finding.value = true
            try {
                _found.value = files.find(p, q.trim())
            } catch (e: RequestError) {
                notify(e.message ?: "찾지 못했습니다")
            } finally {
                _finding.value = false
            }
        }
    }

    fun toggle(f: FxFile) { picked.value = picked.value.let { if (f.id in it) it - f.id else it + (f.id to f) } }
    fun pickAll(list: List<FxFile>) { picked.value = list.associateBy { it.id } }
    fun clearPicked() { picked.value = emptyMap() }

    fun get(list: List<FxFile>) = files.get(list)
    fun cancel(id: String) = files.cancel(id)
    fun open(id: String) = files.open(id)?.let(::notify)
    fun share(id: String) = files.share(id)?.let(::notify)
    fun unlocked() = link.unlocked()
    fun checkIdle() = link.checkIdle()
}
