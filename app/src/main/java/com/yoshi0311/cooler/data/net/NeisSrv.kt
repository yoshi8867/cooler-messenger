package com.yoshi0311.cooler.data.net

import android.content.Context
import com.yoshi0311.cooler.data.SecretStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** 나이스 복무 한 줄(사유는 PC 가 버리고 보내지 않는다). 숨김이면 기간·목적지를 보이지 않는다 */
data class SrvItem(
    val name: String, val rank: String, val kind: String, val period: String?, val dest: String?,
    val status: String?, val periodHidden: Boolean, val destHidden: Boolean,
)

/** 그날 학교 전체 복무. [date] YYYYMMDD, [at] PC 가 받은 때(ISO) */
data class SrvDay(val date: String, val at: String, val items: List<SrvItem>)

/** PC 가 복무를 저절로 받는 시간표. 평일 [from]~[to]("07:00") 사이 [every]분마다. 그날 마지막 회차에 이어지는 토·일 것도 미리 받는다 */
data class SrvSched(val on: Boolean = true, val from: String = "07:00", val to: String = "16:00", val every: Int = 30) {
    val text get() = "$from~$to"
}

/**
 * 나이스 복무와 인증서 암호.
 *
 * 인증서 암호는 이 폰에만 둔다 — [SecretStore](Android Keystore 로 암호화). PC 는 업무포털 인증서 로그인이
 * 필요할 때만 `certpw_ask` 로 묻고, 폰은 연동 봉투(AES-256-GCM)에 싸서 `certpw` 로 답한다. 중계 서버는 암호문만 본다.
 * 묻고 답한 기록은 남겨(때·까닭·줬는지) 설정 화면에 보인다 — 예상 밖의 물음을 알아채려고. 암호 자체는 어디에도 적지 않는다.
 * 기록·복무는 prefs("neis")·neis_srv.json 에 두며 자료 내보내기에는 싣지 않는다.
 */
@Singleton
class NeisSrv @Inject constructor(
    @ApplicationContext ctx: Context,
    private val conn: Connection,
    private val secrets: SecretStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val p = ctx.getSharedPreferences("neis", Context.MODE_PRIVATE)
    private val file = File(ctx.filesDir, "neis_srv.json")

    private val _hasPw = MutableStateFlow(secrets.get(PW) != null)
    /** 인증서 암호가 저장되어 있는가 */
    val hasPw: StateFlow<Boolean> = _hasPw

    private val _answer = MutableStateFlow(p.getBoolean(ANSWER, true))
    /** PC 가 물으면 암호를 줄 것인가(끄면 저장해 둔 채로 거절한다) */
    val answer: StateFlow<Boolean> = _answer

    private val _log = MutableStateFlow(readLog())
    /** 암호 물음 기록(최신이 앞) */
    val log: StateFlow<List<String>> = _log

    private val _days = MutableStateFlow(runCatching { parseDays(JSONObject(file.readText())) }.getOrDefault(emptyMap()))
    /** 받아 둔 복무, 날짜(YYYYMMDD)별. 주말치는 금요일 마지막 회차에 미리 온다 */
    val days: StateFlow<Map<String, SrvDay>> = _days

    private val _day = MutableStateFlow(_days.value.values.maxByOrNull { it.at })
    /** 가장 나중에 받은 복무(설정 화면에 「언제 받았나」를 보인다) */
    val day: StateFlow<SrvDay?> = _day

    private val _sched = MutableStateFlow(
        SrvSched(
            p.getBoolean(S_ON, true), p.getString(S_FROM, null) ?: "07:00",
            p.getString(S_TO, null) ?: "16:00", p.getInt(S_EVERY, 30),
        )
    )
    /** 자동 받기 시간표 — 폰이 정하고 PC 에 보낸다(바꿀 때와 붙을 때마다) */
    val sched: StateFlow<SrvSched> = _sched

    /** 시간표를 바꾼다. [hours] "07:00~16:00", [every] 분(10~240). 틀리면 false. PC 가 붙어 있으면 곧장 보낸다 */
    fun setSched(on: Boolean, hours: String, every: Int): Boolean {
        val (a, b) = Duty.hours(hours) ?: return false
        if (every !in 10..240 || b >= 24 * 60) return false
        val s = SrvSched(on, Duty.hm(a).padStart(5, '0'), Duty.hm(b).padStart(5, '0'), every)
        p.edit().putBoolean(S_ON, s.on).putString(S_FROM, s.from).putString(S_TO, s.to).putInt(S_EVERY, s.every).apply()
        _sched.value = s
        scope.launch { runCatching { sendSched() } }
        return true
    }

    private suspend fun sendSched() {
        val s = _sched.value
        conn.request("srv_sched", mapOf("on" to s.on, "from" to s.from, "to" to s.to, "every" to s.every)).first()
    }

    private val _running = MutableStateFlow(false)
    /** PC 가 지금 받는 중 */
    val running: StateFlow<Boolean> = _running

    private val _hours = MutableStateFlow(p.getString(HOURS, null)?.takeIf { Duty.hours(it) != null } ?: Duty.DEFAULT_HOURS)
    /** 근무 시간 "08:00~16:00" — 조퇴·지각·외출을 가르는 기준 */
    val hours: StateFlow<String> = _hours

    /** 근무 시간을 바꾼다. 틀린 꼴이면 false */
    fun setHours(text: String): Boolean {
        val (a, b) = Duty.hours(text) ?: return false
        val v = Duty.hm(a).padStart(5, '0') + "~" + Duty.hm(b).padStart(5, '0')
        p.edit().putString(HOURS, v).apply()
        _hours.value = v
        return true
    }

    private val _error = MutableStateFlow<String?>(null)
    /** 마지막 받기가 실패했으면 그 까닭(성공하면 지운다) */
    val error: StateFlow<String?> = _error

    init {
        scope.launch {
            conn.neisPushes.collect { f ->
                when (f.optString("t")) {
                    "certpw_ask" -> runCatching { answerAsk(f.optString("rq"), f.optString("why")) }
                    "srv" -> took(f)
                }
            }
        }
        scope.launch {
            conn.state.collect {
                if (it == ConnState.Ready) {
                    runCatching { sendSched() }      // 옛 PC 는 모르는 요청이라 err — 넘긴다
                    runCatching { fetchLast() }
                }
            }
        }
    }

    fun savePw(pw: String) {
        if (pw.isEmpty()) return
        secrets.put(PW, pw)
        _hasPw.value = true
        note("암호를 저장함")
    }

    fun clearPw() {
        secrets.remove(PW)
        _hasPw.value = false
        note("암호를 지움")
    }

    fun setAnswer(on: Boolean) {
        p.edit().putBoolean(ANSWER, on).apply()
        _answer.value = on
    }

    fun clearLog() {
        p.edit().remove(LOG).apply()
        _log.value = emptyList()
    }

    /** PC 에 새로 받으라고 한다. 결과는 나중에 `srv` 로 온다. 실패는 [RequestError] */
    suspend fun refresh() {
        _error.value = null
        conn.request("srv").first()
        _running.value = true
    }

    /** PC 가 받아 둔 마지막 복무를 가져온다(붙을 때마다). 옛 PC 는 모르는 요청이라 err — 조용히 넘긴다 */
    private suspend fun fetchLast() {
        val f = conn.request("srv_get").first()
        _running.value = f.optBoolean("running")
        val arr = f.optJSONArray("days")
        if (arr != null) (0 until arr.length()).forEach { i -> arr.optJSONObject(i)?.let { keep(it) } }
        else if (f.optString("date").isNotEmpty()) keep(f)      // 옛 PC: 하루치 하나
    }

    private suspend fun answerAsk(rq: String, why: String) {
        if (rq.isEmpty()) return
        val what = why.ifBlank { "까닭 없음" }
        val pw = secrets.get(PW)
        val no = when {
            !_answer.value -> "폰에서 암호 주기를 꺼 두었습니다."
            pw == null -> "폰에 인증서 암호가 저장되어 있지 않습니다."
            else -> null
        }
        val fields = if (no == null) mapOf("rq" to rq, "pw" to pw) else mapOf("rq" to rq, "pw" to null, "no" to no)
        val sent = runCatching { conn.request("certpw", fields) }.isSuccess
        note(
            "PC가 물음($what) → " + when {
                no != null -> "거절: $no"
                sent -> "암호를 보냄"
                else -> "보내지 못함(연결 끊김)"
            }
        )
    }

    /** 실패를 알게 된 때(PC 가 준 ISO 시각, 옛 PC 는 빈 글자) — 그보다 나중에 받은 복무가 오면 실패 문구를 지운다 */
    private var errorAt = ""

    private suspend fun took(f: JSONObject) {
        _running.value = f.optBoolean("more")        // 그 주 금요일까지 날짜마다 오고, 마지막 것만 more 가 없다
        if (f.optBoolean("ok")) {
            keep(f)
        } else {
            errorAt = f.optString("at")
            _error.value = f.optString("why").ifEmpty { "PC가 복무를 받지 못했습니다." }
        }
    }

    /** 받은 복무를 둔다. 성공 알림을 놓치고 srv_get 으로 받은 경우에도, 실패보다 나중 것이면 실패 문구를 지운다 */
    @Synchronized
    private fun keep(f: JSONObject) {
        val d = parseDay(f) ?: return
        if (_error.value != null && d.at >= errorAt) _error.value = null
        val old = _days.value[d.date]
        if (old != null && old.at > d.at) return        // 더 나중에 받은 것이 이미 있다
        val yesterday = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date(System.currentTimeMillis() - 86_400_000L))
        val next = (_days.value + (d.date to d)).filterKeys { it >= yesterday }.toSortedMap()
        _days.value = next
        if (_day.value == null || d.at >= _day.value!!.at) _day.value = d
        runCatching { file.writeText(daysJson(next.values).toString()) }
    }

    private fun note(text: String) {
        val line = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(Date()) + "  " + text
        val next = (listOf(line) + _log.value).take(LOG_MAX)
        _log.value = next
        p.edit().putString(LOG, JSONArray(next).toString()).apply()
    }

    private fun readLog(): List<String> = runCatching {
        val a = JSONArray(p.getString(LOG, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    companion object {
        private const val PW = "neis_cert_pw"
        private const val ANSWER = "answer"
        private const val LOG = "log"
        private const val HOURS = "hours"
        private const val LOG_MAX = 30
        private const val S_ON = "sched_on"
        private const val S_FROM = "sched_from"
        private const val S_TO = "sched_to"
        private const val S_EVERY = "sched_every"

        /** 파일 {"days":[하루치…]} → 날짜별. 옛 꼴(하루치 하나)도 읽는다 */
        fun parseDays(o: JSONObject): Map<String, SrvDay> {
            val arr = o.optJSONArray("days") ?: return listOfNotNull(parseDay(o)).associateBy { it.date }
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseDay) }.associateBy { it.date }.toSortedMap()
        }

        fun daysJson(days: Collection<SrvDay>): JSONObject = JSONObject().put("days", JSONArray(days.map { d ->
            JSONObject().put("date", d.date).put("at", d.at).put("items", JSONArray(d.items.map { i ->
                JSONObject().put("name", i.name).put("rank", i.rank).put("kind", i.kind)
                    .put("period", i.period ?: JSONObject.NULL).put("dest", i.dest ?: JSONObject.NULL)
                    .put("status", i.status ?: JSONObject.NULL)
                    .put("periodHidden", i.periodHidden).put("destHidden", i.destHidden)
            }))
        }))

        fun parseDay(o: JSONObject): SrvDay? {
            val date = o.optString("date")
            val arr = o.optJSONArray("items") ?: return null
            if (date.isEmpty()) return null
            return SrvDay(date, o.optString("at"), (0 until arr.length()).mapNotNull { i ->
                val r = arr.optJSONObject(i) ?: return@mapNotNull null
                fun s(k: String) = if (r.isNull(k)) null else r.optString(k).ifBlank { null }
                SrvItem(
                    name = s("name") ?: return@mapNotNull null, rank = s("rank").orEmpty(), kind = s("kind").orEmpty(),
                    period = s("period"), dest = s("dest"), status = s("status"),
                    periodHidden = r.optBoolean("periodHidden"), destHidden = r.optBoolean("destHidden"),
                )
            })
        }
    }
}
