package com.yoshi0311.cooler.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object OrgChart : NavKey
@Serializable data object Inbox : NavKey
@Serializable data object Settings : NavKey
/** PC 의 Claude Code 를 부리는 탭 */
@Serializable data object AgentTab : NavKey
/** 메시지 한 통 읽기 */
@Serializable data class MessageView(val box: String, val key: Long) : NavKey
/** 받은 설문에 답하기 — key 는 설문 알림 쪽지의 번호 */
@Serializable data class SurveyView(val key: Long) : NavKey
/** 메시지 쓰기·회신·전달(쓰는 글은 ComposeViewModel.draft) */
@Serializable data object Compose : NavKey
/** 쓰기 화면에서 받는 사람 고르기 */
@Serializable data object PickPerson : NavKey
/** 주간 시간표(사람들은 TimetableViewModel.ttPeople) */
@Serializable data object TimetableView : NavKey
/** 시간표 화면에서 사람 고르기 */
@Serializable data object PickTimetable : NavKey
/** PC 파일 둘러보기(에이전트 머리띠의 폴더 단추) */
@Serializable data object PcFilesView : NavKey
/** 쓰기 화면에서 붙일 PC 파일 고르기 */
@Serializable data object PickPcFiles : NavKey
