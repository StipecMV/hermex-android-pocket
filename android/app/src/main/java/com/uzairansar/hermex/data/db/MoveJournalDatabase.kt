package com.uzairansar.hermex.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.uzairansar.hermex.move.MoveJournalAppender
import com.uzairansar.hermex.move.MoveJournalCodec
import com.uzairansar.hermex.move.MoveJournalDamage
import com.uzairansar.hermex.move.MoveJournalEvent
import com.uzairansar.hermex.move.MoveJournalFailure
import com.uzairansar.hermex.move.MoveJournalKey
import com.uzairansar.hermex.move.MoveJournalOpened
import com.uzairansar.hermex.move.MoveToHermesJournal
import com.uzairansar.hermex.move.MoveToHermesJournalStorage
import com.uzairansar.hermex.move.MoveToHermesReview
import kotlinx.coroutines.CancellationException

/**
 * One Move's frozen Review: the row a journal is filed under, named by both server ids.
 *
 * Android keeps the journal in its own database rather than in `hermex.db`: the journal is
 * transient work state that a cache prune or a cache migration must never discard, and a Move is
 * rare enough that a second schema costs nothing (see `docs/porting/decisions.md` § F8).
 */
@Entity(tableName = "move_journal")
data class MoveJournalEntity(
    @PrimaryKey val journalKey: String,
    val sourceServer: String,
    val destinationServer: String,
    val reviewJson: String,
    val createdAt: Long,
)

/**
 * One line of a Move's journal, numbered from 1 within its journal: an intent is acted on only
 * after its row is committed, which is what makes a resume possible after a process death.
 */
@Entity(
    tableName = "move_journal_line",
    primaryKeys = ["journalKey", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = MoveJournalEntity::class,
            parentColumns = ["journalKey"],
            childColumns = ["journalKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MoveJournalLineEntity(
    val journalKey: String,
    val seq: Int,
    val lineJson: String,
)

@Dao
interface MoveJournalDao {
    @Query("SELECT * FROM move_journal WHERE journalKey = :key")
    suspend fun plan(key: String): MoveJournalEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPlan(plan: MoveJournalEntity)

    @Query("SELECT * FROM move_journal_line WHERE journalKey = :key ORDER BY seq")
    suspend fun lines(key: String): List<MoveJournalLineEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLine(line: MoveJournalLineEntity)

    @Query("DELETE FROM move_journal_line WHERE journalKey = :key")
    suspend fun deleteLines(key: String)

    @Query("DELETE FROM move_journal WHERE journalKey = :key")
    suspend fun deletePlan(key: String)
}

@Database(
    entities = [MoveJournalEntity::class, MoveJournalLineEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class MoveJournalDatabase : RoomDatabase() {
    abstract fun dao(): MoveJournalDao

    companion object {
        fun create(context: Context): MoveJournalDatabase = Room.databaseBuilder(
            context,
            MoveJournalDatabase::class.java,
            "hermex-move.db",
        ).build()
    }
}

/**
 * The journal's Android storage (#1216): a Room database, one plan row and one row per line.
 *
 * Room replaces iOS's `plan.json` + `log.jsonl` pair: an append is a committed row instead of a
 * flushed line, so there is no torn last line to cut off, and a sequence gap is damage because
 * rows are never rewritten.
 */
class RoomMoveJournalStorage(
    private val database: MoveJournalDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) : MoveToHermesJournalStorage {
    private val dao get() = database.dao()

    override suspend fun create(
        key: MoveJournalKey,
        review: MoveToHermesReview,
    ): MoveToHermesJournal {
        val plan = try {
            MoveJournalEntity(
                journalKey = key.id,
                sourceServer = key.source,
                destinationServer = key.destination,
                reviewJson = MoveJournalCodec.encodeReview(review),
                createdAt = now(),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            throw MoveJournalFailure("The move's plan could not be written.", failure)
        }
        try {
            database.withTransaction { dao.insertPlan(plan) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            throw MoveJournalFailure("The move's plan could not be written.", failure)
        }
        return RoomMoveJournal(key, review, emptyList(), database)
    }

    override suspend fun open(key: MoveJournalKey): MoveJournalOpened = try {
        when (val plan = dao.plan(key.id)) {
            null -> MoveJournalOpened.Missing
            else -> open(key, plan)
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        // A database that can't be read right now (locked, I/O) is not damage: keep it and retry.
        MoveJournalOpened.Unreadable
    }

    private suspend fun open(key: MoveJournalKey, plan: MoveJournalEntity): MoveJournalOpened {
        val version = MoveJournalCodec.reviewVersion(plan.reviewJson) ?: return MoveJournalOpened.Damaged
        if (version > MoveJournalCodec.VERSION) return MoveJournalOpened.Unreadable
        val review = try {
            MoveJournalCodec.decodeReview(plan.reviewJson)
        } catch (_: MoveJournalDamage) {
            return MoveJournalOpened.Damaged
        }
        val lines = dao.lines(key.id)
        if (lines.withIndex().any { (index, line) -> line.seq != index + 1 }) return MoveJournalOpened.Damaged
        val events = try {
            MoveJournalCodec.decodeEvents(lines.map { it.lineJson }, review)
        } catch (_: MoveJournalDamage) {
            return MoveJournalOpened.Damaged
        }
        return MoveJournalOpened.Ready(RoomMoveJournal(key, review, events, database))
    }

    override suspend fun discard(key: MoveJournalKey) {
        try {
            database.withTransaction {
                dao.deleteLines(key.id)
                dao.deletePlan(key.id)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Nothing to do: the next open finds a plan it can't read, or no journal at all.
        }
    }
}

/**
 * One open journal; every append is a committed row before it returns.
 *
 * Appends arrive from concurrent coroutines (one per session, at most four at once), so the number
 * and the row are allocated inside [MoveJournalAppender]'s lock: whatever else iOS's `@MainActor`
 * journal got from being isolated to one actor.
 */
private class RoomMoveJournal(
    private val key: MoveJournalKey,
    override val review: MoveToHermesReview,
    events: List<MoveJournalEvent>,
    private val database: MoveJournalDatabase,
) : MoveToHermesJournal {
    private val dao get() = database.dao()
    private val lines = MoveJournalAppender(events) { seq, event ->
        val line = MoveJournalCodec.encodeEvent(seq, event)
        try {
            dao.insertLine(MoveJournalLineEntity(key.id, seq, line))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            throw MoveJournalFailure("The move's journal could not be written.", failure)
        }
    }

    override val events: List<MoveJournalEvent>
        get() = lines.events

    override suspend fun append(event: MoveJournalEvent) = lines.append(event)

    override suspend fun discard() {
        try {
            database.withTransaction {
                dao.deleteLines(key.id)
                dao.deletePlan(key.id)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Same as the storage's discard: a journal that can't be deleted is not damage.
        }
        lines.clear()
    }
}
