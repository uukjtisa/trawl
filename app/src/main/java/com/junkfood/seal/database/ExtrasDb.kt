package com.junkfood.seal.database

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.applicationScope
import com.junkfood.seal.download.DownloadStep
import com.junkfood.seal.util.TrawlLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The steps of a finished download, kept by the file it made. */
@Entity
data class KeptSteps(@PrimaryKey val path: String, val steps: String, val at: Long)

/** A page opened in Trawl's browser. One row for each address, moved up when it is opened again. */
@Entity(indices = [Index("at")])
data class PageVisit(@PrimaryKey val url: String, val title: String, val at: Long)

@Entity
data class PageBookmark(@PrimaryKey val url: String, val title: String, val at: Long)

@Dao
interface ExtrasDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun keep(steps: KeptSteps)

    @Query("SELECT * FROM KeptSteps") fun steps(): Flow<List<KeptSteps>>

    @Query("DELETE FROM KeptSteps WHERE path IN (:paths)") suspend fun dropSteps(paths: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun visit(page: PageVisit)

    @Query("UPDATE PageVisit SET title = :title WHERE url = :url") suspend fun name(url: String, title: String)

    @Query("SELECT * FROM PageVisit ORDER BY at DESC") fun visits(): Flow<List<PageVisit>>

    @Query("DELETE FROM PageVisit WHERE url = :url") suspend fun dropVisit(url: String)

    @Query("DELETE FROM PageVisit") suspend fun clearVisits()

    @Query("DELETE FROM PageVisit WHERE url NOT IN (SELECT url FROM PageVisit ORDER BY at DESC LIMIT :most)")
    suspend fun trimVisits(most: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun bookmark(page: PageBookmark)

    @Query("SELECT * FROM PageBookmark ORDER BY at") fun bookmarks(): Flow<List<PageBookmark>>

    @Query("DELETE FROM PageBookmark WHERE url = :url") suspend fun dropBookmark(url: String)
}

@Database(entities = [KeptSteps::class, PageVisit::class, PageBookmark::class], version = 1, exportSchema = false)
abstract class ExtrasDatabase : RoomDatabase() {
    abstract fun dao(): ExtrasDao
}

/**
 * What the download history does without: steps, and the browser's own memory. A database of its own
 * because the history's empties itself when a change to it goes wrong, and nothing here is worth that.
 */
object ExtrasDb {
    private val json = Json { ignoreUnknownKeys = true }
    val dao by lazy {
        Room.databaseBuilder(App.context, ExtrasDatabase::class.java, "trawl_extras").build().dao()
    }

    fun keepSteps(path: String, steps: List<DownloadStep>) {
        if (path.isBlank() || steps.isEmpty()) return
        applicationScope.launch(Dispatchers.IO) {
            runCatching { dao.keep(KeptSteps(path, json.encodeToString(steps), System.currentTimeMillis())) }
                .onFailure { TrawlLog.w("Steps not kept: ${it.message}") }
        }
    }

    fun read(kept: KeptSteps): List<DownloadStep> =
        runCatching { json.decodeFromString<List<DownloadStep>>(kept.steps) }.getOrDefault(emptyList())
}
