package com.yoshi0311.cooler.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.yoshi0311.cooler.data.net.AgSession
import com.yoshi0311.cooler.data.net.AgentLink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** 에이전트 탭(PC 의 Claude Code)의 상태. PC 와 주고받는 일은 [AgentLink] 가 한다 — 화면은 이것만 본다 */
@HiltViewModel
class AgentViewModel @Inject constructor(
    private val link: AgentLink,
    private val bus: Notices,
) : ViewModel() {
    fun notify(text: String) = bus.say(text)

    val paired = link.paired
    val locked = link.locked
    val root = link.root
    val dirs = link.dirs
    val sessions = link.sessions
    val events = link.events
    val older = link.older
    val fetching = link.fetching
    val cmds = link.cmds
    val models = link.models
    val perm = link.perm
    val current: StateFlow<String?> = link.current
    /** PC 가 알려 온 말(거절 까닭 따위) — 화면이 떠 있는 동안 스낵바로 옮긴다 */
    val notices = link.notices
    val upload = link.upload
    val uploaded = link.uploaded

    /** 새 세션을 열 폴더(서랍에서 고른 것). 화면을 돌려도 남는다 */
    var newDir by mutableStateOf<String?>(null)
    /** 새 세션에 쓸 모델([com.yoshi0311.cooler.data.net.AgModel.value]). "" = claude 의 기본 */
    var newModel by mutableStateOf("")

    fun unpair() = link.unpair()
    fun unlocked() = link.unlocked()
    fun checkIdle() = link.checkIdle()
    fun open(sid: String?) = link.open(sid)
    fun seen(sid: String) = link.seen(sid)
    fun loadOlder(sid: String) = link.loadOlder(sid)
    /** 세션마다 입력 줄에 써 둔 글(sid 가 null 이면 새 세션) — 화면을 떠났다 와도 남는다 */
    fun draft(sid: String?) = link.draft(sid)
    fun setDraft(sid: String?, text: String) = link.setDraft(sid, text)

    /**
     * 입력 줄의 글을 보낸다: 세션이 없으면 dir 에서 새로 열고, 멈춘 세션(정지를 눌렀거나 PC 를 다시 켰다)은 그 대화를 이어서 열고, 아니면 그 세션에 말한다
     */
    fun send(sess: AgSession?, dir: String?, text: String) = when {
        sess == null -> link.newSession(dir!!, text, newModel)
        sess.state == "off" -> link.resume(sess, text)
        else -> link.say(sess.sid, text)
    }

    fun compact(s: AgSession) = link.compact(s)
    suspend fun rewind(sid: String, seq: Int, what: String = "chat"): String = link.rewind(sid, seq, what)
    fun answer(sid: String, ask: String, allow: Boolean, always: Boolean = false) = link.answer(sid, ask, allow, always)
    fun setModel(sid: String, value: String) = link.setModel(sid, value)
    fun setPerm(mode: String) = link.setPerm(mode)
    fun stopAll() = link.stopAll()
    fun rename(sid: String, name: String) = link.rename(sid, name)
    fun delete(sid: String) = link.delete(sid)

    fun listDir(dir: String, force: Boolean = false) = link.listDir(dir, force)
    suspend fun makeDir(dir: String, name: String): String = link.makeDir(dir, name)
    suspend fun renameDir(dir: String, from: String, to: String): String = link.renameDir(dir, from, to)

    fun upload(uri: Uri) = link.upload(uri)
    fun cancelUpload() = link.cancelUpload()
}
