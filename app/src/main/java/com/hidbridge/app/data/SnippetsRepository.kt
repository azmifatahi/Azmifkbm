package com.hidbridge.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.hidbridge.app.R
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Repository for snippets + JSON backup export/import.
 *
 * The backup format is plain JSON (version-tagged) so users can move their
 * shortcuts between phones or keep a copy in Google Drive.
 */
class SnippetsRepository(private val dao: SnippetDao) {

    companion object {
        private const val TAG = "SnippetsRepo"
        const val BACKUP_VERSION = 1

        fun fromContext(context: Context): SnippetsRepository =
            SnippetsRepository(AppDatabase.get(context).snippetDao())
    }

    @Serializable
    data class Backup(
        val version: Int = BACKUP_VERSION,
        val exportedAt: Long = System.currentTimeMillis(),
        val snippets: List<SnippetEntity>
    )

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeAll(): Flow<List<SnippetEntity>> = dao.observeAll()

    fun observeSearch(query: String): Flow<List<SnippetEntity>> = dao.observeSearch(query)

    fun observeMatchSuffix(typed: String): Flow<List<SnippetEntity>> =
        dao.observeMatchSuffix(typed)

    suspend fun getAll(): List<SnippetEntity> = dao.getAll()

    suspend fun save(snippet: SnippetEntity): Long {
        val trigger = snippet.trigger.trim()
        require(trigger.isNotEmpty()) { "trigger cannot be empty" }
        require(trigger.length <= 3) { "trigger must be 1–3 characters" }
        require(snippet.expansion.isNotEmpty()) { "expansion cannot be empty" }
        // Normalise: replace an existing trigger instead of failing on unique index.
        dao.findByTrigger(trigger)?.let { existing ->
            dao.update(
                existing.copy(
                    expansion = snippet.expansion,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return existing.id
        }
        return dao.insert(snippet.copy(trigger = trigger))
    }

    suspend fun delete(snippet: SnippetEntity) = dao.delete(snippet)

    suspend fun incrementUsage(id: Long) = dao.incrementUsage(id)

    /** Returns the best (longest) trigger matching the tail of [typed]. */
    suspend fun matchSuffix(typed: String): SnippetEntity? =
        dao.matchSuffix(typed).firstOrNull()

    // ------------------------------------------------------------------
    // Backup / restore
    // ------------------------------------------------------------------

    /** Serialises every snippet to pretty JSON. */
    suspend fun exportJson(): String =
        json.encodeToString(Backup.serializer(), Backup(snippets = dao.getAll()))

    /**
     * Parses [raw] JSON produced by [exportJson] and merges it into the DB
     * (existing triggers are updated, new ones inserted).
     *
     * @return number of snippets imported.
     */
    suspend fun importJson(raw: String, context: Context): Int {
        val backup = try {
            json.decodeFromString(Backup.serializer(), raw)
        } catch (e: Exception) {
            // Tolerate a bare array of snippets for hand-edited files.
            val list = try {
                json.decodeFromString(ListSerializer(SnippetEntity.serializer()), raw)
            } catch (e2: Exception) {
                Log.w(TAG, "import failed", e2)
                throw IllegalArgumentException(context.getString(R.string.sr_01))
            }
            return merge(list)
        }
        return merge(backup.snippets)
    }

    private suspend fun merge(snippets: List<SnippetEntity>): Int {
        var count = 0
        for (s in snippets) {
            if (s.trigger.isBlank() || s.expansion.isBlank()) continue
            val trigger = s.trigger.trim().take(3)
            val existing = dao.findByTrigger(trigger)
            if (existing != null) {
                dao.update(
                    existing.copy(expansion = s.expansion, updatedAt = System.currentTimeMillis())
                )
            } else {
                dao.insert(
                    s.copy(
                        id = 0,
                        trigger = trigger,
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            count++
        }
        return count
    }

    /** Writes the JSON backup to [uri] (SAF). */
    suspend fun exportTo(uri: Uri, context: Context): Int {
        val jsonText = exportJson()
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(jsonText.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException(context.getString(R.string.sr_02))
        return dao.count()
    }

    /** Reads a JSON backup from [uri] (SAF). */
    suspend fun importFrom(uri: Uri, context: Context): Int {
        val text = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IllegalStateException(context.getString(R.string.sr_03))
        return importJson(text, context)
    }
}
