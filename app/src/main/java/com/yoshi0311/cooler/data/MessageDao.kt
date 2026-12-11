package com.yoshi0311.cooler.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class MessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertNew(messages: List<MessageEntity>): List<Long>

    @Query(
        "UPDATE messages SET sender = :sender, title = :title, text = :text, cut = :cut, at = :at, sortAt = :sortAt, " +
            "toLine = :toLine, ccLine = :ccLine, link = :link, filesJson = :filesJson WHERE box = :box AND `key` = :key"
    )
    abstract suspend fun updateContent(
        box: String, key: Long, sender: String, title: String, text: String, cut: Boolean, at: String, sortAt: String,
        toLine: String, ccLine: String, link: String, filesJson: String,
    )

    /** 넣되, 이미 있는 쪽지는 내용만 고치고 읽음·별표는 그대로 둔다. 새로 들어간 통 수를 돌려준다 */
    @Transaction
    open suspend fun upsert(messages: List<MessageEntity>): Int {
        if (messages.isEmpty()) return 0
        val ids = insertNew(messages)
        var added = 0
        messages.forEachIndexed { i, m ->
            if (ids[i] == -1L) {
                updateContent(m.box, m.key, m.sender, m.title, m.text, m.cut, m.at, m.sortAt, m.toLine, m.ccLine, m.link, m.filesJson)
            } else added++
        }
        return added
    }

    /**
     * 한 함의 목록, 최신부터.
     * filter 0 전체 · 1 안 읽음 · 2 첨부 있음 · 3 별표 / scope 0 내용 · 1 제목 · 2 보낸사람 / q 는 likeEscape 를 거친 글자(빈 글자면 전부), raw 는 거치지 않은 글자, from·to 는 기간(`yyyy/MM/dd`, 빈 글자면 끝없음)
     * 내용에서 찾았으면 snippet 에 맞은 곳 둘레 글이 실린다
     */
    @Query(
        "SELECT box, `key`, sender, title, at, toLine, filesJson, unread, starred, " +
            "CASE WHEN :scope = 0 AND :raw != '' AND instr(lower(text), lower(:raw)) > 0 " +
            "THEN substr(text, max(1, instr(lower(text), lower(:raw)) - 12), 100) ELSE '' END AS snippet " +
            "FROM messages WHERE box = :box AND deleted = 0 " +
            "AND (:filter = 0 OR (:filter = 1 AND unread = 1) OR (:filter = 2 AND filesJson != '') OR (:filter = 3 AND starred = 1)) " +
            "AND (:from = '' OR substr(sortAt, 1, 10) >= :from) AND (:to = '' OR substr(sortAt, 1, 10) <= :to) " +
            "AND (:q = '' OR (:scope = 0 AND text LIKE '%' || :q || '%' ESCAPE '\\') " +
            "OR (:scope = 1 AND title LIKE '%' || :q || '%' ESCAPE '\\') " +
            "OR (:scope = 2 AND sender LIKE '%' || :q || '%' ESCAPE '\\')) " +
            "ORDER BY sortAt DESC, `key` DESC"
    )
    abstract fun rows(box: String, filter: Int, scope: Int, q: String, raw: String, from: String, to: String): Flow<List<MessageRow>>

    @Query("SELECT * FROM messages WHERE box = :box AND `key` = :key")
    abstract fun one(box: String, key: Long): Flow<MessageEntity?>

    /** 가진 것 중 가장 큰 쪽지 번호. 하나도 없으면 null */
    @Query("SELECT MAX(`key`) FROM messages WHERE box = :box")
    abstract suspend fun maxKey(box: String): Long?

    /** 가진 것 중 가장 작은 쪽지 번호. 하나도 없으면 null */
    @Query("SELECT MIN(`key`) FROM messages WHERE box = :box")
    abstract suspend fun minKey(box: String): Long?

    @Query("SELECT COUNT(*) FROM messages WHERE box = 'recv' AND unread = 1 AND deleted = 0")
    abstract fun unreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages WHERE deleted = 0")
    abstract fun count(): Flow<Int>

    @Query("UPDATE messages SET unread = 0 WHERE box = :box AND `key` = :key AND unread = 1")
    abstract suspend fun markRead(box: String, key: Long)

    /** 폰에서 안 읽은 받은 쪽지 번호들(from 이상) */
    @Query("SELECT `key` FROM messages WHERE box = 'recv' AND unread = 1 AND `key` >= :from")
    abstract suspend fun unreadKeys(from: Long): List<Long>

    @Query("UPDATE messages SET unread = 0 WHERE box = 'recv' AND unread = 1 AND `key` IN (:keys)")
    abstract suspend fun markReadAll(keys: List<Long>)

    @Query("UPDATE messages SET starred = NOT starred WHERE box = :box AND `key` = :key")
    abstract suspend fun toggleStar(box: String, key: Long)

    @Query("SELECT * FROM messages WHERE box = :box AND `key` = :key")
    abstract suspend fun get(box: String, key: Long): MessageEntity?

    /** 폰에서만 지운다(목록에서 감춤) */
    @Query("UPDATE messages SET deleted = 1, unread = 0 WHERE box = :box AND `key` = :key")
    abstract suspend fun hide(box: String, key: Long)

    /** 고른 번호들의 목록 줄(뜻으로 찾은 결과) */
    @Query("SELECT box, `key`, sender, title, at, toLine, filesJson, unread, starred, '' AS snippet FROM messages WHERE box = :box AND deleted = 0 AND `key` IN (:keys)")
    abstract fun rowsOf(box: String, keys: List<Long>): Flow<List<MessageRow>>

    /** 이 모델(tag)의 벡터가 아직 없는 쪽지, 최신부터 */
    @Query(
        "SELECT m.* FROM messages m LEFT JOIN vecs v ON v.box = m.box AND v.`key` = m.`key` AND v.tag = :tag " +
            "WHERE v.`key` IS NULL AND m.deleted = 0 ORDER BY m.sortAt DESC LIMIT :n"
    )
    abstract suspend fun unindexed(tag: Long, n: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages m LEFT JOIN vecs v ON v.box = m.box AND v.`key` = m.`key` AND v.tag = :tag WHERE v.`key` IS NULL AND m.deleted = 0")
    abstract suspend fun unindexedCount(tag: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putVec(v: VecEntity)

    // ponytail: 벡터는 쪽지와 따로 지우지 않는다(남아도 목록에 안 나온다). PC 가 본문을 고쳐 보내도 다시 만들지 않는다
    @Query("SELECT * FROM vecs WHERE box = :box AND tag = :tag")
    abstract suspend fun vecs(box: String, tag: Long): List<VecEntity>

    @Query("DELETE FROM messages")
    abstract suspend fun clear()

    @Query("DELETE FROM vecs")
    abstract suspend fun clearVecs()
}
