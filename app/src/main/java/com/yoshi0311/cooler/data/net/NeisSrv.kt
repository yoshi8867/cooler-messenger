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

    private val _day = MutableStateFlow(runCatching { parseDay(JSONObject(file.readText())) }.getOrNull())
    /** 마지막으로 받은 복무 */
    val day: StateFlow<SrvDay?> = _day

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
            conn.state.collect { if (it == ConnState.Ready) runCatching { fetchLast() } }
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
        if (f.optString("date").isNotEmpty()) keep(f)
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
        _running.value = false
        if (f.optBoolean("ok")) {
            keep(f)
        } else {
            errorAt = f.optString("at")
            _error.value = f.optString("why").ifEmpty { "PC가 복무를 받지 못했습니다." }
        }
    }

    /** 받은 복무를 둔다. 성공 알림을 놓치고 srv_get 으로 받은 경우에도, 실패보다 나중 것이면 실패 문구를 지운다 */
    private fun keep(f: JSONObject) {
        val d = parseDay(f) ?: return
        if (_error.value != null && d.at >= errorAt) _error.value = null
        _day.value = d
        runCatching { file.writeText(f.toString()) }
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
