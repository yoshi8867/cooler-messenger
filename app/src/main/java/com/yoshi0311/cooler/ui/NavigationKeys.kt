package com.yoshi0311.cooler.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object OrgChart : NavKey
@Serializable data object Inbox : NavKey
@Serializable data object Settings : NavKey
/** 메시지 한 통 읽기 */
@Serializable data class MessageView(val box: String, val key: Long) : NavKey
