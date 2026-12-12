package com.yoshi0311.cooler.ui

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 스낵바로 보여 줄 말 — 어느 화면의 ViewModel 이든 여기에 말하고, 뼈대([AppViewModel.notices])가 보여 준다 */
@Singleton
class Notices @Inject constructor() {
    private val ch = Channel<String>(Channel.BUFFERED)
    val flow: Flow<String> = ch.receiveAsFlow()
    fun say(text: String) { ch.trySend(text) }
}
