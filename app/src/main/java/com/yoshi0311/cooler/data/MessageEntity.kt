package com.yoshi0311.cooler.data

import androidx.room.Entity

/** 쿨메신저 쪽지 한 통. 받은 쪽지와 보낸 쪽지의 번호가 겹칠 수 있어 (box, key)가 열쇠다 */
@Entity(tableName = "messages", primaryKeys = ["box", "key"])
data class MessageEntity(
    /** "recv" 또는 "sent" */
    val box: String,
    /** 쿨메신저가 매긴 쪽지 번호 */
    val key: Long,
    /** 규약의 from. 받은 쪽지는 보낸 사람, 보낸 쪽지는 받는 사람들(`;` 로 이어짐) */
    val sender: String,
    val title: String,
    val text: String,
    /** 본문이 너무 길어 PC가 잘랐다 */
    val cut: Boolean = false,
    /** 원문 글자 "yyyy/MM/dd HH:mm:ss (요일)" */
    val at: String,
    /** 정렬용: at 앞 19자(사전순 = 시간순) */
    val sortAt: String,
    val toLine: String = "",
    val ccLine: String = "",
    val link: String = "",
    /** 첨부 목록 JSON 배열 글자. 첨부가 없으면 빈 글자 */
    val filesJson: String = "",
    val unread: Boolean = false,
    val starred: Boolean = false,
    /** 폰에서 지웠다. 줄은 남겨 둔다 — 지우면 다음에 PC 에서 다시 받아 되살아난다 */
    val deleted: Boolean = false,
)

/** 목록에 쓰는 줄(본문은 싣지 않는다 — 내용 검색에 맞은 곳 둘레만 [snippet] 으로) */
data class MessageRow(
    val box: String,
    val key: Long,
    val sender: String,
    val title: String,
    val at: String,
    val toLine: String,
    val filesJson: String,
    val unread: Boolean,
    val starred: Boolean,
    val snippet: String = "",
)
