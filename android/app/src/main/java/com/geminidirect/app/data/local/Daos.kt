package com.geminidirect.app.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getById(id: Long): ConversationEntity?

    @Insert
    suspend fun insert(conv: ConversationEntity): Long

    @Update
    suspend fun update(conv: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET modelId = :modelId, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateModel(id: Long, modelId: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface MessageDao {
    @Transaction
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeByConversation(conversationId: Long): Flow<List<MessageWithAttachments>>

    @Transaction
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun getByConversation(conversationId: Long): List<MessageWithAttachments>

    @Insert
    suspend fun insertMessage(msg: MessageEntity): Long

    @Update
    suspend fun updateMessage(msg: MessageEntity)

    @Insert
    suspend fun insertAttachment(att: AttachmentEntity): Long

    @Insert
    suspend fun insertAttachments(atts: List<AttachmentEntity>)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AssistantPresetDao {
    @Query("SELECT * FROM assistant_presets ORDER BY isBuiltin DESC, id ASC")
    fun observeAll(): Flow<List<AssistantPresetEntity>>

    @Query("SELECT * FROM assistant_presets WHERE id = :id")
    suspend fun getById(id: Long): AssistantPresetEntity?

    @Query("SELECT COUNT(*) FROM assistant_presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(preset: AssistantPresetEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(presets: List<AssistantPresetEntity>)

    @Update
    suspend fun update(preset: AssistantPresetEntity)

    @Delete
    suspend fun delete(preset: AssistantPresetEntity)
}
