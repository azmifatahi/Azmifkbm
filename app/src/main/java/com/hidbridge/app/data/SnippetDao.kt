package com.hidbridge.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SnippetDao {

    @Query("SELECT * FROM snippets ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SnippetEntity>>

    @Query("SELECT * FROM snippets ORDER BY useCount DESC, updatedAt DESC")
    fun observeAllByUsage(): Flow<List<SnippetEntity>>

    @Query(
        "SELECT * FROM snippets WHERE trigger LIKE '%' || :query || '%' " +
            "OR expansion LIKE '%' || :query || '%' ORDER BY updatedAt DESC"
    )
    fun observeSearch(query: String): Flow<List<SnippetEntity>>

    @Query("SELECT * FROM snippets")
    suspend fun getAll(): List<SnippetEntity>

    @Query("SELECT * FROM snippets WHERE trigger = :trigger LIMIT 1")
    suspend fun findByTrigger(trigger: String): SnippetEntity?

    /**
     * Triggers typed so far (last [len] characters of [typed]) that match a
     * snippet trigger — used by the instant suggestion strip.
     */
    @Query(
        "SELECT * FROM snippets WHERE :typed LIKE '%' || trigger " +
            "ORDER BY length(trigger) DESC LIMIT 8"
    )
    suspend fun matchSuffix(typed: String): List<SnippetEntity>

    @Query(
        "SELECT * FROM snippets WHERE :typed LIKE '%' || trigger " +
            "ORDER BY length(trigger) DESC LIMIT 8"
    )
    fun observeMatchSuffix(typed: String): Flow<List<SnippetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snippet: SnippetEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(snippets: List<SnippetEntity>)

    @Update
    suspend fun update(snippet: SnippetEntity)

    @Delete
    suspend fun delete(snippet: SnippetEntity)

    @Query("DELETE FROM snippets WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE snippets SET useCount = useCount + 1 WHERE id = :id")
    suspend fun incrementUsage(id: Long)

    @Query("DELETE FROM snippets")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM snippets")
    suspend fun count(): Int
}
