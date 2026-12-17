package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import com.yoshi0311.cooler.data.ContactStore
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.PendingContact
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.Person
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 설정 화면의 상태: 알림·연락처·업데이트·자료 내보내기 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val notifier: Notifier,
    private val contacts: ContactStore,
    private val backup: com.yoshi0311.cooler.data.Backup,
    private val updater: com.yoshi0311.cooler.data.Updater,
    @dagger.hilt.android.qualifiers.ApplicationContext private val app: android.content.Context,
    private val notices: Notices,
    private val neis: com.yoshi0311.cooler.data.net.NeisSrv,
) : ViewModel() {
    fun notify(text: String) = notices.say(text)

    // 나이스 복무 · 인증서 암호(이 폰의 키스토어에만 둔다)
    val neisHasPw = neis.hasPw
    val neisAnswer = neis.answer
    val neisLog = neis.log
    val neisDay = neis.day
    val neisRunning = neis.running
    val neisError = neis.error
    fun saveNeisPw(pw: String) { neis.savePw(pw); notify("인증서 암호를 이 폰에 암호화해 저장했습니다") }
    fun clearNeisPw() { neis.clearPw(); notify("인증서 암호를 지웠습니다") }
    fun setNeisAnswer(on: Boolean) = neis.setAnswer(on)
    fun clearNeisLog() = neis.clearLog()
    val neisHours = neis.hours
    fun setNeisHours(text: String): Boolean = neis.setHours(text).also { ok ->
        notify(if (ok) "근무 시간을 ${neis.hours.value}(으)로 바꿨습니다" else "근무 시간은 08:00~16:00 꼴로 적어 주세요")
    }
    val neisSched = neis.sched
    fun setNeisSched(on: Boolean, hours: String, every: String): Boolean =
        neis.setSched(on, hours, every.trim().toIntOrNull() ?: -1).also { ok ->
            val s = neis.sched.value
            notify(
                if (!ok) "자동 받기는 07:00~16:00 꼴의 시간과 10~240분 주기로 적어 주세요"
                else if (s.on) "평일 ${s.text}, ${s.every}분마다 PC가 복무를 받습니다" else "복무 자동 받기를 껐습니다"
            )
        }
    fun refreshNeis() {
        viewModelScope.launch {
            runCatching { neis.refresh() }.onSuccess { notify("PC가 나이스 복무를 받는 중입니다") }
                .onFailure { notify("복무 받기를 시작하지 못했습니다: ${it.message}") }
        }
    }

    val total = dao.count().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val keepAlive = notifier.keepAlive
    val showTitle = notifier.showTitle
    fun setKeepAlive(on: Boolean) = notifier.setKeepAlive(on)
    fun setShowTitle(on: Boolean) = notifier.setShowTitle(on)

    /** 연결 유지 알림의 채널(설정에서 그 알림을 끄는 화면을 열 때 쓴다) */
    val linkChannel get() = notifier.linkChannel

    fun clearAll() {
        viewModelScope.launch {
            sync.clearAll()
            sync.sentLoaded = false
            notify("폰에 저장된 메시지를 모두 지웠습니다")
        }
    }

    val contactInfo = contacts.contacts
    val contactPending = contacts.pending
    val extPrefix = contacts.prefix
    fun setExtPrefix(text: String) = contacts.setPrefix(text)
    fun contactCandidates(name: String) = contacts.candidates(name)
    fun resolveContact(c: PendingContact, who: Person?) = contacts.resolve(c, who)
    fun importContacts(uri: Uri) { viewModelScope.launch { notify(contacts.importFrom(uri)) } }
    fun clearContacts() { contacts.clear(); notify("연락처를 모두 지웠습니다") }

    /** 앱 업데이트: 누를 때만 묻는다. 새 판이 있으면 newRelease 에 실어 확인 창을 띄운다 */
    val newRelease = MutableStateFlow<com.yoshi0311.cooler.data.Release?>(null)
    val updating = MutableStateFlow(false)
    fun checkUpdate() = runUpdate { updater.check()?.also { newRelease.value = it } ?: notify("최신 판입니다 (${com.yoshi0311.cooler.BuildConfig.VERSION_NAME})") }
    fun installUpdate(r: com.yoshi0311.cooler.data.Release) = runUpdate { newRelease.value = null; updater.install(r)?.let { notify(it) } }
    private fun runUpdate(block: () -> Unit) {
        if (updating.value) return
        updating.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching(block).onFailure { notify("업데이트 확인 실패: ${it.message}") }
            updating.value = false
        }
    }

    /** 자료 내보내기(쪽지 DB·설정·연락처 — 열쇠는 빼고) */
    fun exportData(uri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            notify(runCatching { app.contentResolver.openOutputStream(uri)!!.use { backup.export(it) } }
                .fold({ "자료를 내보냈습니다. 쪽지 본문이 들어 있으니 둘 곳에 유의해 주세요" }, { "내보내지 못했습니다: ${it.message}" }))
        }
    }

    /** 자료 들여오기. 갈아 끼운 뒤 앱을 다시 켠다(열려 있던 DB·설정을 버리려고) */
    fun importData(uri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val err = runCatching { app.contentResolver.openInputStream(uri)!!.use { backup.import(it) } }.getOrElse { "들여오지 못했습니다: ${it.message}" }
            if (err != null) { notify(err); return@launch }
            app.startActivity(android.content.Intent(app, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
