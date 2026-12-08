package com.yoshi0311.cooler.data.net

import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.sortKeyOf
import org.json.JSONArray
import org.json.JSONObject

/* JSON ↔ 엔티티. org.json 은 JVM 단위 테스트에서 돌지 않으므로 얇게 두고, 글자 다듬기는 MessageText.kt 에 있다 */

/** null 이나 없는 칸은 빈 글자로(optString 은 JSON null 을 "null" 로 돌려준다) */
private fun JSONObject.str(name: String): String = if (isNull(name)) "" else optString(name, "")

/** 규약의 쪽지 한 통 → 엔티티. key 가 없으면 null */
fun messageOf(o: JSONObject, box: String, unread: Boolean): MessageEntity? {
    val key = o.optLong("key", -1L)
    if (key < 0) return null
    val at = o.str("at")
    val files = o.optJSONArray("files")
    return MessageEntity(
        box = box, key = key, sender = o.str("from"), title = o.str("title"), text = o.str("text"),
        cut = o.optBoolean("cut", false), at = at, sortAt = sortKeyOf(at), toLine = o.str("to"), ccLine = o.str("cc"),
        link = o.str("link"), filesJson = if (files == null || files.length() == 0) "" else files.toString(),
        unread = unread,
    )
}

/** `msgs` 프레임들 → 엔티티들. 프레임에 box 가 없으면 fallbackBox */
fun messagesOf(frames: List<JSONObject>, fallbackBox: String, unread: Boolean): List<MessageEntity> =
    frames.flatMap { f ->
        val box = f.str("box").ifEmpty { fallbackBox }
        val arr = f.optJSONArray("msgs") ?: return@flatMap emptyList()
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { messageOf(it, box, unread && box == "recv") } }
    }

data class FileInfo(val name: String, val size: Long?)

/** 엔티티의 filesJson → 첨부 목록 */
fun filesOf(filesJson: String): List<FileInfo> {
    if (filesJson.isEmpty()) return emptyList()
    val arr = runCatching { JSONArray(filesJson) }.getOrNull() ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val f = arr.optJSONObject(i) ?: return@mapNotNull null
        FileInfo(f.str("name"), if (f.isNull("size")) null else f.optLong("size", -1L).takeIf { it >= 0 })
    }
}
