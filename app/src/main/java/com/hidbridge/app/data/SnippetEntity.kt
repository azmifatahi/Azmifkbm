package com.hidbridge.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A text-expander shortcut: typing [trigger] (1–3 characters) on the phone
 * keyboard instantly expands to [expansion] (any length, multi-line).
 */
@Serializable
@Entity(
    tableName = "snippets",
    indices = [Index(value = ["trigger"], unique = true)]
)
data class SnippetEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    /** The short trigger, e.g. `س1`, `hi`, `عنوان` (1–3 chars). */
    val trigger: String,
    /** The full text that replaces the trigger. */
    val expansion: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val useCount: Int = 0
)
