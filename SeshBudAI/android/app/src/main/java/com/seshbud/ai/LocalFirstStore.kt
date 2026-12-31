package com.seshbud.ai

/**
 * 2.7.0 Stage A local-first store (Room).
 *
 * Three account-scoped tables replace SharedPreferences blobs:
 *  - offline_dose_queue: queued doses, each with its idempotency UUID
 *  - cure_logs: cure tracker entries (primary on this phone)
 *  - gallery_meta_cache: favorite/tags metadata cache
 *
 * Migration treats the legacy data as irreplaceable:
 *  1. the legacy payload is backed up verbatim first
 *     (seshbud_stagea_backup prefs) and the legacy store itself is
 *     never deleted or rewritten by the migration;
 *  2. rows are inserted insert-or-ignore on unique keys, so an
 *     interrupted migration re-runs with no duplicates and never
 *     clobbers a row already edited in Room;
 *  3. the copy is read back and verified (presence + payload hash
 *     of inserted rows) before the store is marked migrated and
 *     reads/writes switch to Room;
 *  4. if verification fails, the app keeps running on the legacy
 *     store and says so plainly (status line + diagnostics log).
 *
 * Downgrade caveat: an older app version reads only the legacy
 * SharedPreferences payloads, which freeze at migration time. Doses
 * queued/synced, cure edits, or gallery-meta changes made in 2.7.0+
 * will NOT appear after a downgrade, and a legacy queued dose that
 * already synced from Room could be sent once more by the old app.
 * The legacy backup is kept for recovery, not as a live mirror.
 */

import android.content.Context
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// --- entities ---------------------------------------------------------------

@Entity(
    tableName = "offline_dose_queue",
    indices = [
        Index(value = ["accountScope", "idempotencyKey"], unique = true),
        Index(value = ["accountScope", "queuedAtMs"])
    ]
)
internal data class OfflineDoseEntity(
    @PrimaryKey val localId: String,
    /** Token-hash queue scope (OfflineStore.accountScope), "" if none. */
    val accountScope: String,
    val idempotencyKey: String,
    val bodyJson: String,
    val queuedAtMs: Long,
    val attempts: Int = 0,
    val lastError: String = ""
)

@Entity(tableName = "cure_logs", primaryKeys = ["accountScope", "id"])
internal data class CureLogEntity(
    val accountScope: String,
    val id: String,
    val stashId: String,
    val strain: String,
    val startMs: Long,
    val burpIntervalHours: Int,
    val lastBurpMs: Long,
    /** JSON array of {atMs, percent}. */
    val humidityJson: String,
    val notes: String,
    val serverId: String,
    val updatedAtMs: Long
)

@Entity(
    tableName = "gallery_meta_cache",
    primaryKeys = ["accountScope", "name"]
)
internal data class GalleryMetaEntity(
    val accountScope: String,
    val name: String,
    val favorite: Boolean,
    /** JSON array of tag strings. */
    val tagsJson: String,
    val updatedAtMs: Long
)

@Entity(
    tableName = "migration_state",
    primaryKeys = ["accountScope", "store"]
)
internal data class MigrationStateEntity(
    val accountScope: String,
    val store: String,
    val sourceHash: String,
    val sourceCount: Int,
    val verifiedAtMs: Long,
    val status: String
)

// --- DAOs ---------------------------------------------------------------------

@Dao
internal interface OfflineDoseDao {
    @Query("SELECT * FROM offline_dose_queue ORDER BY queuedAtMs ASC")
    fun all(): List<OfflineDoseEntity>

    @Query("SELECT COUNT(*) FROM offline_dose_queue")
    fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(entity: OfflineDoseEntity): Long

    @Query("DELETE FROM offline_dose_queue WHERE localId = :localId")
    fun delete(localId: String)

    @Query("DELETE FROM offline_dose_queue")
    fun clearAll()

    @Query(
        "UPDATE offline_dose_queue SET attempts = attempts + 1, " +
            "lastError = :error WHERE localId = :localId")
    fun recordAttempt(localId: String, error: String)
}

@Dao
internal interface CureLogDao {
    @Query(
        "SELECT * FROM cure_logs WHERE accountScope = :scope " +
            "ORDER BY startMs DESC")
    fun forScope(scope: String): List<CureLogEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(entity: CureLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: CureLogEntity)

    @Query("DELETE FROM cure_logs WHERE accountScope = :scope")
    fun clearScope(scope: String)
}

@Dao
internal interface GalleryMetaDao {
    @Query(
        "SELECT * FROM gallery_meta_cache WHERE accountScope = :scope")
    fun forScope(scope: String): List<GalleryMetaEntity>

    @Query(
        "SELECT * FROM gallery_meta_cache " +
            "WHERE accountScope = :scope AND name = :name")
    fun one(scope: String, name: String): GalleryMetaEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(entity: GalleryMetaEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: GalleryMetaEntity)

    @Query("DELETE FROM gallery_meta_cache WHERE accountScope = :scope")
    fun clearScope(scope: String)
}

@Dao
internal interface MigrationStateDao {
    @Query(
        "SELECT * FROM migration_state " +
            "WHERE accountScope = :scope AND store = :store")
    fun one(scope: String, store: String): MigrationStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: MigrationStateEntity)

    @Query("DELETE FROM migration_state WHERE store = :store")
    fun clearStore(store: String)

    @Query(
        "DELETE FROM migration_state " +
            "WHERE accountScope = :scope AND store = :store")
    fun clearOne(scope: String, store: String)
}

@Database(
    entities = [
        OfflineDoseEntity::class,
        CureLogEntity::class,
        GalleryMetaEntity::class,
        MigrationStateEntity::class
    ],
    version = 1,
    exportSchema = false
)
internal abstract class SeshBudLocalDb : RoomDatabase() {
    abstract fun doseQueue(): OfflineDoseDao
    abstract fun cureLogs(): CureLogDao
    abstract fun galleryMeta(): GalleryMetaDao
    abstract fun migrationState(): MigrationStateDao
}

// --- repository -----------------------------------------------------------------

internal object LocalFirstStore {
    private const val BACKUP_PREFS = "seshbud_stagea_backup"
    private const val DB_NAME = "seshbud_local_first.db"

    const val STORE_QUEUE = "dose_queue"
    const val STORE_CURE = "cure_logs"
    const val STORE_GALLERY_META = "gallery_meta"

    @Volatile
    private var dbInstance: SeshBudLocalDb? = null

    /** Latest plain migration status line ("" until one runs). */
    private val _migrationStatus = MutableStateFlow("")
    val migrationStatus: StateFlow<String> = _migrationStatus.asStateFlow()

    private fun db(context: Context): SeshBudLocalDb =
        dbInstance ?: synchronized(this) {
            dbInstance ?: Room.databaseBuilder(
                context.applicationContext,
                SeshBudLocalDb::class.java, DB_NAME)
                // Tables are tiny (queue capped at 100, cure jars,
                // gallery meta) and every legacy call site is
                // synchronous; main-thread queries keep behavior
                // parity with the SharedPreferences stores they
                // replace. No destructive fallback: user data is
                // irreplaceable, future schema changes need real
                // Room migrations.
                .allowMainThreadQueries()
                .build()
                .also { dbInstance = it }
        }

    private fun backupPrefs(context: Context) =
        context.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE)

    private fun recordMigrationStatus(context: Context, line: String) {
        _migrationStatus.value = line
        try {
            backupPrefs(context).edit()
                .putString("migration_status", line).apply()
        } catch (_: Exception) { /* status is best-effort */ }
    }

    fun lastMigrationStatus(context: Context): String =
        _migrationStatus.value.ifBlank {
            try {
                backupPrefs(context)
                    .getString("migration_status", "") ?: ""
            } catch (_: Exception) { "" }
        }

    /**
     * Generic verified migration. [sourceRows] are (uniqueKey,
     * canonicalPayload); [insert] returns true when a row was newly
     * inserted; [readBack] returns current (key, payload) rows.
     * Returns true when the new store is verified and may be used.
     */
    private fun runMigration(
        context: Context,
        store: String,
        storeLabel: String,
        scope: String,
        sourceRows: List<Pair<String, String>>,
        backupPayload: String,
        insert: (String, String) -> Boolean,
        readBack: () -> List<Pair<String, String>>
    ): Boolean {
        val sourceHash = StageALogic.canonicalRowsHash(sourceRows)
        val recorded = try {
            db(context).migrationState().one(scope, store)?.sourceHash
                ?: backupPrefs(context)
                    .getString("${store}_migrated_hash_$scope", "")
                ?: ""
        } catch (_: Exception) { "" }
        when (StageALogic.migrationDecision(
            sourceRows.distinctBy { it.first }.size,
            sourceHash, recorded)) {
            StageALogic.MigrationDecision.SKIP_ALREADY_VERIFIED ->
                return true
            StageALogic.MigrationDecision.MARK_EMPTY_DONE -> {
                markMigrated(context, store, scope, sourceHash, 0)
                recordMigrationStatus(
                    context,
                    StageALogic.migrationStatusLine(storeLabel, 0, true))
                return true
            }
            StageALogic.MigrationDecision.RUN -> Unit
        }
        return try {
            // 1. Back up the legacy payload verbatim before moving.
            backupPrefs(context).edit()
                .putString("${store}_backup_$scope", backupPayload)
                .apply()
            // 2. Insert-or-ignore only the missing unique keys.
            val existingKeys = readBack().map { it.first }.toSet()
            val plan = StageALogic.migrationPlan(
                sourceRows.map { it.first }, existingKeys)
            val sourceByKey = LinkedHashMap<String, String>()
            sourceRows.forEach { (k, v) -> sourceByKey[k] = v }
            val inserted = mutableListOf<String>()
            plan.toInsert.forEach { key ->
                if (insert(key, sourceByKey.getValue(key))) {
                    inserted += key
                }
            }
            // 3. Read back and verify count/presence + payload hash.
            val verified = StageALogic.verifyMigration(
                sourceRows, readBack(), inserted)
            val count = sourceByKey.size
            if (verified) {
                markMigrated(context, store, scope, sourceHash, count)
            } else {
                DiagnosticsLog.record(
                    context, scope, "migration",
                    "$storeLabel migration did not verify " +
                        "($count source items); staying on legacy store")
            }
            recordMigrationStatus(
                context,
                StageALogic.migrationStatusLine(
                    storeLabel, count, verified))
            verified
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "migration",
                "$storeLabel migration failed: ${e.message}")
            recordMigrationStatus(
                context,
                StageALogic.migrationStatusLine(storeLabel, 0, false))
            false
        }
    }

    private fun markMigrated(
        context: Context, store: String, scope: String,
        sourceHash: String, count: Int
    ) {
        try {
            db(context).migrationState().upsert(
                MigrationStateEntity(
                    accountScope = scope, store = store,
                    sourceHash = sourceHash, sourceCount = count,
                    verifiedAtMs = System.currentTimeMillis(),
                    status = "verified"))
            backupPrefs(context).edit()
                .putString("${store}_migrated_hash_$scope", sourceHash)
                .apply()
        } catch (_: Exception) { /* re-run is idempotent anyway */ }
    }

    // --- offline dose queue ---------------------------------------------------

    private fun queueEntity(
        scope: String, item: V2Logic.QueuedDose
    ): OfflineDoseEntity {
        val bodyKey = try {
            JSONObject(item.bodyJson).optString("idempotencyKey")
        } catch (_: Exception) { "" }
        return OfflineDoseEntity(
            localId = item.localId,
            accountScope = scope,
            idempotencyKey = bodyKey.takeIf {
                StageALogic.isUuidLike(it)
            } ?: StageALogic.legacyIdempotencyKey(item.localId),
            bodyJson = item.bodyJson,
            queuedAtMs = item.queuedAtMs)
    }

    /** Migrate the legacy queue once; true when Room may be used. */
    fun ensureQueueMigrated(context: Context): Boolean {
        val legacy = OfflineStore.legacyQueuedDoses(context)
        val scope = OfflineStore.queueScope(context)
        val rows = legacy.map { it.localId to it.bodyJson }
        return runMigration(
            context, STORE_QUEUE, "Offline dose queue", scope,
            sourceRows = rows,
            backupPayload = OfflineStore.legacyQueueRaw(context),
            insert = { key, _ ->
                val item = legacy.first { it.localId == key }
                db(context).doseQueue()
                    .insertIgnore(queueEntity(scope, item)) != -1L
            },
            readBack = {
                db(context).doseQueue().all()
                    .map { it.localId to it.bodyJson }
            })
    }

    /**
     * Queued doses, oldest first, capped like the legacy merge.
     * Falls back to the legacy store (plainly, via status) when the
     * migration has not verified.
     */
    fun queuedDoses(context: Context): List<V2Logic.QueuedDose> {
        if (!ensureQueueMigrated(context)) {
            return OfflineStore.legacyQueuedDoses(context)
        }
        return try {
            db(context).doseQueue().all()
                .map {
                    V2Logic.QueuedDose(
                        it.localId, it.bodyJson, it.queuedAtMs,
                        it.idempotencyKey)
                }
                .sortedBy { it.queuedAtMs }
                .takeLast(100)
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, "", "queue",
                "Room queue read failed: ${e.message}")
            OfflineStore.legacyQueuedDoses(context)
        }
    }

    fun queuedCount(context: Context): Int = queuedDoses(context).size

    /**
     * Enqueue one dose with its idempotency UUID. Returns the new
     * queue size. On any Room failure the dose lands in the legacy
     * store instead — a dose is never silently lost.
     */
    fun enqueueDose(
        context: Context,
        bodyJson: String,
        scope: String,
        idempotencyKey: String
    ): Int {
        val key = idempotencyKey.takeIf { StageALogic.isUuidLike(it) }
            ?: UUID.randomUUID().toString()
        if (!ensureQueueMigrated(context)) {
            return OfflineStore.legacyEnqueueDose(
                context, bodyJson, scope, key)
        }
        return try {
            val dao = db(context).doseQueue()
            val now = System.currentTimeMillis()
            dao.insertIgnore(
                OfflineDoseEntity(
                    localId = "q" + now + "_" + (0..9999).random(),
                    accountScope = scope,
                    idempotencyKey = key,
                    bodyJson = bodyJson,
                    queuedAtMs = now))
            // Legacy cap parity: keep the newest 100.
            val all = dao.all().sortedBy { it.queuedAtMs }
            if (all.size > 100) {
                all.take(all.size - 100).forEach { dao.delete(it.localId) }
            }
            dao.count()
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "queue",
                "Room enqueue failed, used legacy store: ${e.message}")
            OfflineStore.legacyEnqueueDose(context, bodyJson, scope, key)
        }
    }

    fun removeQueued(context: Context, localId: String) {
        try {
            if (ensureQueueMigrated(context)) {
                db(context).doseQueue().delete(localId)
                return
            }
        } catch (_: Exception) { /* fall through to legacy */ }
        OfflineStore.legacyRemoveQueued(context, localId)
    }

    /** Name the last sync failure on the row (Settings sync status). */
    fun recordQueueAttempt(context: Context, localId: String, error: String) {
        try {
            db(context).doseQueue()
                .recordAttempt(localId, error.take(200))
        } catch (_: Exception) { /* best-effort */ }
    }

    /** Sign-out wipe parity with the legacy clearAll. */
    fun clearQueue(context: Context) {
        try {
            db(context).doseQueue().clearAll()
            db(context).migrationState().clearStore(STORE_QUEUE)
            val edit = backupPrefs(context).edit()
            backupPrefs(context).all.keys
                .filter {
                    it.startsWith("${STORE_QUEUE}_backup_") ||
                        it.startsWith("${STORE_QUEUE}_migrated_hash_")
                }
                .forEach { edit.remove(it) }
            edit.apply()
        } catch (_: Exception) { /* best-effort wipe */ }
    }

    // --- cure logs --------------------------------------------------------------

    private fun cureEntity(
        scope: String, entry: Wave3Logic.CureEntry
    ): CureLogEntity = CureLogEntity(
        accountScope = scope,
        id = entry.id,
        stashId = entry.stashId,
        strain = entry.strain,
        startMs = entry.startMs,
        burpIntervalHours =
            Wave3Logic.normalizeBurpIntervalHours(entry.burpIntervalHours),
        lastBurpMs = entry.lastBurpMs,
        humidityJson = JSONArray().also { arr ->
            entry.humidity.forEach { log ->
                arr.put(
                    JSONObject().put("atMs", log.atMs)
                        .put("percent", log.percent))
            }
        }.toString(),
        notes = entry.notes,
        serverId = entry.serverId,
        updatedAtMs = System.currentTimeMillis())

    private fun cureEntry(entity: CureLogEntity): Wave3Logic.CureEntry {
        val humidity = try {
            val arr = JSONArray(entity.humidityJson)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val at = o.optLong("atMs", 0L)
                val pct = o.optInt("percent", -1)
                if (at > 0L && pct in 0..100) {
                    Wave3Logic.HumidityLog(at, pct)
                } else null
            }.sortedBy { it.atMs }
        } catch (_: Exception) { emptyList() }
        return Wave3Logic.CureEntry(
            id = entity.id,
            stashId = entity.stashId,
            strain = entity.strain,
            startMs = entity.startMs,
            burpIntervalHours =
                Wave3Logic.normalizeBurpIntervalHours(
                    entity.burpIntervalHours),
            lastBurpMs = entity.lastBurpMs,
            humidity = humidity,
            notes = entity.notes,
            serverId = entity.serverId)
    }

    private fun cureCanonical(entry: Wave3Logic.CureEntry): String =
        plainJsonString(
            Wave3Logic.curePayloadMap(entry) + mapOf(
                "id" to entry.id, "serverId" to entry.serverId))

    fun ensureCureMigrated(context: Context, scope: String): Boolean {
        if (scope.isBlank()) return false
        val legacy = CureStore.legacyLoad(context, scope)
        return runMigration(
            context, STORE_CURE, "Cure tracker", scope,
            sourceRows = legacy.map { it.id to cureCanonical(it) },
            backupPayload = CureStore.legacyRaw(context, scope),
            insert = { key, _ ->
                val entry = legacy.first { it.id == key }
                db(context).cureLogs()
                    .insertIgnore(cureEntity(scope, entry)) != -1L
            },
            readBack = {
                db(context).cureLogs().forScope(scope)
                    .map { it.id to cureCanonical(cureEntry(it)) }
            })
    }

    /** Cure entries from Room, or null to fall back to legacy. */
    fun loadCure(
        context: Context, scope: String
    ): List<Wave3Logic.CureEntry>? {
        if (scope.isBlank()) return emptyList()
        if (!ensureCureMigrated(context, scope)) return null
        return try {
            db(context).cureLogs().forScope(scope)
                .map { cureEntry(it) }
                .sortedByDescending { it.startMs }
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "cure",
                "Room cure read failed: ${e.message}")
            null
        }
    }

    /**
     * Replace this account's cure set in Room. Returns false when
     * nothing was saved (caller falls back to the legacy store and
     * says so plainly).
     */
    fun saveCure(
        context: Context, scope: String,
        entries: List<Wave3Logic.CureEntry>
    ): Boolean {
        if (scope.isBlank()) return false
        if (!ensureCureMigrated(context, scope)) return false
        return try {
            val dao = db(context).cureLogs()
            val keepIds = entries.map { it.id }.toSet()
            // Scoped rewrite: clear only this scope, then upsert.
            dao.clearScope(scope)
            entries.forEach { dao.upsert(cureEntity(scope, it)) }
            // Read-back verify before claiming success.
            val readBack = dao.forScope(scope).map { it.id }.toSet()
            readBack == keepIds
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "cure",
                "Room cure save failed: ${e.message}")
            false
        }
    }

    fun clearCureScoped(context: Context, scope: String) {
        if (scope.isBlank()) return
        try {
            db(context).cureLogs().clearScope(scope)
            db(context).migrationState().clearOne(scope, STORE_CURE)
            backupPrefs(context).edit()
                .remove("${STORE_CURE}_backup_$scope")
                .remove("${STORE_CURE}_migrated_hash_$scope")
                .apply()
        } catch (_: Exception) { /* best-effort */ }
    }

    // --- gallery metadata cache -------------------------------------------------

    private fun galleryCanonical(meta: V2Logic.GalleryMeta): String =
        plainJsonString(
            linkedMapOf<String, Any?>(
                "favorite" to meta.favorite, "tags" to meta.tags))

    private fun galleryEntity(
        scope: String, name: String, meta: V2Logic.GalleryMeta
    ): GalleryMetaEntity = GalleryMetaEntity(
        accountScope = scope,
        name = name,
        favorite = meta.favorite,
        tagsJson = JSONArray(meta.tags).toString(),
        updatedAtMs = System.currentTimeMillis())

    private fun galleryMetaOf(entity: GalleryMetaEntity): V2Logic.GalleryMeta {
        val tags = try {
            val arr = JSONArray(entity.tagsJson)
            (0 until arr.length()).map { arr.optString(it) }
                .filter { it.isNotBlank() }
        } catch (_: Exception) { emptyList() }
        return V2Logic.GalleryMeta(entity.favorite, tags)
    }

    fun ensureGalleryMetaMigrated(context: Context, scope: String): Boolean {
        if (scope.isBlank()) return false
        val legacy = legacyGalleryMetaEntries(context, scope)
        return runMigration(
            context, STORE_GALLERY_META, "Gallery favorites/tags", scope,
            sourceRows = legacy.map { (name, meta) ->
                name to galleryCanonical(meta)
            },
            backupPayload = legacy.joinToString("\n") { (name, meta) ->
                "$name\t${galleryCanonical(meta)}"
            },
            insert = { key, _ ->
                val meta = legacy.first { it.first == key }.second
                db(context).galleryMeta()
                    .insertIgnore(galleryEntity(scope, key, meta)) != -1L
            },
            readBack = {
                db(context).galleryMeta().forScope(scope)
                    .map { it.name to galleryCanonical(galleryMetaOf(it)) }
            })
    }

    /** Gallery meta from Room, or null to fall back to legacy. */
    fun galleryMeta(
        context: Context, name: String, scope: String
    ): V2Logic.GalleryMeta? {
        if (scope.isBlank()) return V2Logic.GalleryMeta(false, emptyList())
        if (!ensureGalleryMetaMigrated(context, scope)) return null
        return try {
            db(context).galleryMeta().one(scope, name)
                ?.let { galleryMetaOf(it) }
                ?: V2Logic.GalleryMeta(false, emptyList())
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "gallery-meta",
                "Room gallery-meta read failed: ${e.message}")
            null
        }
    }

    fun saveGalleryMeta(
        context: Context, name: String,
        meta: V2Logic.GalleryMeta, scope: String
    ): Boolean {
        if (scope.isBlank()) return false
        if (!ensureGalleryMetaMigrated(context, scope)) return false
        return try {
            db(context).galleryMeta()
                .upsert(galleryEntity(scope, name, meta))
            true
        } catch (e: Exception) {
            DiagnosticsLog.record(
                context, scope, "gallery-meta",
                "Room gallery-meta save failed: ${e.message}")
            false
        }
    }

    fun clearGalleryMetaScoped(context: Context, scope: String) {
        if (scope.isBlank()) return
        try {
            db(context).galleryMeta().clearScope(scope)
            db(context).migrationState()
                .clearOne(scope, STORE_GALLERY_META)
            backupPrefs(context).edit()
                .remove("${STORE_GALLERY_META}_backup_$scope")
                .remove("${STORE_GALLERY_META}_migrated_hash_$scope")
                .apply()
        } catch (_: Exception) { /* best-effort */ }
    }
}

/**
 * Legacy gallery-meta entries for one account: scoped keys, plus
 * unscoped keys when this account owns the legacy claim (same rule
 * as the per-name legacy read). Scoped wins on a name clash.
 */
internal fun legacyGalleryMetaEntries(
    context: Context, scope: String
): List<Pair<String, V2Logic.GalleryMeta>> {
    if (scope.isBlank()) return emptyList()
    return try {
        val prefs = context.getSharedPreferences(
            "seshbud_gallery_meta", Context.MODE_PRIVATE)
        val byName = LinkedHashMap<String, V2Logic.GalleryMeta>()
        val mayClaim = AccountScopeStore.claimLegacy(context, scope)
        prefs.all.forEach { (key, value) ->
            val raw = value as? String ?: return@forEach
            when {
                key.startsWith("$scope:") -> {
                    val name = key.removePrefix("$scope:")
                    byName[name] = galleryMetaFromJson(JSONObject(raw))
                }
                mayClaim && !key.contains(":") && key !in byName -> {
                    byName[key] = galleryMetaFromJson(JSONObject(raw))
                }
            }
        }
        byName.entries.map { it.key to it.value }
    } catch (_: Exception) { emptyList() }
}

/**
 * 2.7.0 diagnostics ring buffer: plain, capped, account-scoped,
 * redacted at write time (StageALogic.redactDiagnostic). Shared
 * only through the user-initiated share sheet in Settings.
 */
internal object DiagnosticsLog {
    private const val PREFS = "seshbud_diagnostics_v1"

    private fun key(scope: String): String =
        if (scope.isBlank()) "entries_unscoped"
        else "entries_$scope"

    fun record(context: Context, scope: String, area: String, message: String) {
        try {
            val prefs = context.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE)
            val stamp = java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm", java.util.Locale.US)
                .format(java.util.Date())
            val next = StageALogic.ringAppend(
                entries(context, scope),
                "$stamp [$area] $message")
            prefs.edit()
                .putString(key(scope), JSONArray(next).toString())
                .apply()
        } catch (_: Exception) { /* diagnostics never crash the app */ }
    }

    fun entries(context: Context, scope: String): List<String> = try {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key(scope), null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.optString(it) }
            .filter { it.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun clearScoped(context: Context, scope: String) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(key(scope)).apply()
        } catch (_: Exception) { /* best-effort */ }
    }
}

/**
 * Last-sync / last-failure bookkeeping for the Settings sync-status
 * section. Account-scoped; failures are named, never swallowed.
 */
internal object SyncStatusStore {
    private const val PREFS = "seshbud_sync_status_v1"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordSuccess(context: Context, scope: String) {
        try {
            prefs(context).edit()
                .putLong("last_sync_ms_$scope", System.currentTimeMillis())
                .apply()
        } catch (_: Exception) { /* best-effort */ }
    }

    fun recordFailure(context: Context, scope: String, failure: String) {
        try {
            prefs(context).edit()
                .putString(
                    "last_failure_$scope",
                    StageALogic.redactDiagnostic(failure))
                .apply()
        } catch (_: Exception) { /* best-effort */ }
        DiagnosticsLog.record(context, scope, "sync", failure)
    }

    fun snapshot(
        context: Context,
        scope: String,
        pendingDoses: Int,
        settingsPending: Boolean
    ): StageALogic.SyncSnapshot = StageALogic.SyncSnapshot(
        pendingDoses = pendingDoses,
        settingsPending = settingsPending,
        lastSyncMs = try {
            prefs(context).getLong("last_sync_ms_$scope", 0L)
        } catch (_: Exception) { 0L },
        lastFailure = try {
            prefs(context).getString("last_failure_$scope", "") ?: ""
        } catch (_: Exception) { "" },
        migrationStatus = LocalFirstStore.lastMigrationStatus(context))
}
