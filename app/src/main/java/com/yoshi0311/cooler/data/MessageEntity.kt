package com.yoshi0311.cooler.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 자리표시용. 쿨메신저 쪽지 한 통 */
@Entity(tableName = "messages")
data class MessageEntity(
    /** 쿨메신저가 매긴 쪽지 번호 */
    @PrimaryKey val key: Long,
    /** "recv" 또는 "sent" */
    val box: String,
    val sender: String,
    val title: String,
    val text: String,
    val receivedAt: String,
    val toLine: String = "",
    val ccLine: String = "",
    val filesJson: String = "",
    val unread: Boolean = false,
)
