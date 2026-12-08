package com.yoshi0311.cooler.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Upsert
    suspend fun upsert(messages: List<MessageEntity>)

    /** 한 함(recv/sent)의 쪽지, 최신(번호 큰 것)부터 */
    @Query("SELECT * FROM messages WHERE box = :box ORDER BY `key` DESC")
    fun byBox(box: String): Flow<List<MessageEntity>>

    /** 가진 것 중 가장 큰 쪽지 번호. 하나도 없으면 null */
    @Query("SELECT MAX(`key`) FROM messages")
    suspend fun maxKey(): Long?
}
