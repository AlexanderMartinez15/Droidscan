package com.droidscan.data.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "diagnoses", indices = [Index("serial"), Index("model"), Index("equipmentKey")])
data class DiagnosisEntity(
    @PrimaryKey val id: String,
    val createdAt: Long,
    val manufacturer: String,
    val model: String,
    val serial: String,
    val computerName: String,
    val clientName: String = "",
    val technicianName: String = "",
    val orderNumber: String = "",
    val observations: String = "",
    val healthScore: Int?,
    val coverage: Int,
    val rating: String,
    val criticalCount: Int,
    val transport: String,
    val elevated: Boolean,
    val rawJson: String,
    val lastPdfUri: String? = null,
    val equipmentKey: String = ""
)

/** Ficha de una computadora: agrupa todas sus visitas. */
@Entity(tableName = "equipment")
data class EquipmentEntity(
    @PrimaryKey val id: String,
    val manufacturer: String,
    val model: String,
    val serial: String,
    val summary: String,
    val notes: String,
    val firstSeen: Long,
    val lastSeen: Long
)

data class EquipmentWithStats(
    @Embedded val e: EquipmentEntity,
    val visits: Int,
    val lastVisit: Long?,
    val lastScore: Int?,
    val lastClient: String?
)

@Entity(tableName = "test_results", primaryKeys = ["diagnosisId", "testId"])
data class TestResultEntity(
    val diagnosisId: String,
    val testId: String,
    val status: String,
    val note: String,
    val metrics: String,
    val updatedAt: Long
)

/** Estado de reparación de un hallazgo concreto de un diagnóstico (sección "Qué reparar"). */
@Entity(tableName = "repair_status", primaryKeys = ["diagnosisId", "findingKey"])
data class RepairStatusEntity(
    val diagnosisId: String,
    val findingKey: String,
    val done: Boolean,
    val note: String = "",
    val updatedAt: Long
)

@Dao
interface DiagnosisDao {
    @Query("SELECT * FROM diagnoses ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DiagnosisEntity>>

    @Query("""SELECT * FROM diagnoses WHERE model LIKE '%' || :q || '%' OR serial LIKE '%' || :q || '%'
        OR manufacturer LIKE '%' || :q || '%' OR clientName LIKE '%' || :q || '%' OR orderNumber LIKE '%' || :q || '%'
        OR computerName LIKE '%' || :q || '%' ORDER BY createdAt DESC""")
    fun search(q: String): Flow<List<DiagnosisEntity>>

    @Query("SELECT * FROM diagnoses WHERE id = :id")
    suspend fun get(id: String): DiagnosisEntity?

    @Query("SELECT * FROM diagnoses WHERE id = :id")
    fun observe(id: String): Flow<DiagnosisEntity?>

    @Upsert
    suspend fun upsert(e: DiagnosisEntity)

    @Query("UPDATE diagnoses SET clientName=:client, technicianName=:tech, orderNumber=:order, observations=:obs WHERE id=:id")
    suspend fun updateMeta(id: String, client: String, tech: String, order: String, obs: String)

    @Query("UPDATE diagnoses SET healthScore=:score, coverage=:coverage, rating=:rating, criticalCount=:critical WHERE id=:id")
    suspend fun updateScore(id: String, score: Int?, coverage: Int, rating: String, critical: Int)

    @Query("UPDATE diagnoses SET lastPdfUri=:uri WHERE id=:id")
    suspend fun updatePdf(id: String, uri: String)

    @Query("DELETE FROM diagnoses WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM test_results WHERE diagnosisId = :id")
    fun observeTests(id: String): Flow<List<TestResultEntity>>

    @Query("SELECT * FROM test_results WHERE diagnosisId = :id")
    suspend fun tests(id: String): List<TestResultEntity>

    @Upsert
    suspend fun upsertTest(t: TestResultEntity)

    @Query("DELETE FROM test_results WHERE diagnosisId = :id")
    suspend fun deleteTests(id: String)

    // ------------------------------------------------------------ fichas de equipo
    @Query("""SELECT e.*, COUNT(d.id) AS visits, MAX(d.createdAt) AS lastVisit,
        (SELECT x.healthScore FROM diagnoses x WHERE x.equipmentKey = e.id ORDER BY x.createdAt DESC LIMIT 1) AS lastScore,
        (SELECT y.clientName FROM diagnoses y WHERE y.equipmentKey = e.id AND y.clientName != '' ORDER BY y.createdAt DESC LIMIT 1) AS lastClient
        FROM equipment e LEFT JOIN diagnoses d ON d.equipmentKey = e.id
        WHERE :q = '' OR e.model LIKE '%' || :q || '%' OR e.serial LIKE '%' || :q || '%' OR e.manufacturer LIKE '%' || :q || '%'
           OR e.id IN (SELECT z.equipmentKey FROM diagnoses z WHERE z.clientName LIKE '%' || :q || '%' OR z.orderNumber LIKE '%' || :q || '%' OR z.computerName LIKE '%' || :q || '%')
        GROUP BY e.id ORDER BY lastVisit DESC""")
    fun observeEquipment(q: String): Flow<List<EquipmentWithStats>>

    @Query("SELECT * FROM equipment WHERE id = :id")
    fun observeEquipmentOne(id: String): Flow<EquipmentEntity?>

    @Query("SELECT * FROM equipment WHERE id = :id")
    suspend fun getEquipment(id: String): EquipmentEntity?

    @Upsert
    suspend fun upsertEquipment(e: EquipmentEntity)

    @Query("UPDATE equipment SET notes = :notes WHERE id = :id")
    suspend fun updateEquipmentNotes(id: String, notes: String)

    @Query("SELECT * FROM diagnoses WHERE equipmentKey = :key ORDER BY createdAt ASC")
    fun observeVisits(key: String): Flow<List<DiagnosisEntity>>

    @Query("SELECT * FROM diagnoses WHERE equipmentKey = :key AND id != :excludeId ORDER BY createdAt DESC LIMIT 1")
    suspend fun previousVisit(key: String, excludeId: String): DiagnosisEntity?

    @Query("SELECT COUNT(*) FROM diagnoses WHERE equipmentKey = :key AND id != :excludeId")
    suspend fun countOtherVisits(key: String, excludeId: String): Int

    @Query("SELECT * FROM diagnoses WHERE equipmentKey = ''")
    suspend fun withoutEquipment(): List<DiagnosisEntity>

    @Query("UPDATE diagnoses SET equipmentKey = :key WHERE id = :id")
    suspend fun setEquipmentKey(id: String, key: String)

    // ------------------------------------------------------------ qué reparar
    @Query("SELECT * FROM repair_status WHERE diagnosisId = :id")
    fun observeRepairs(id: String): Flow<List<RepairStatusEntity>>

    @Query("SELECT * FROM repair_status WHERE diagnosisId = :id")
    suspend fun repairs(id: String): List<RepairStatusEntity>

    @Upsert
    suspend fun upsertRepair(r: RepairStatusEntity)
}

@Database(entities = [DiagnosisEntity::class, TestResultEntity::class, EquipmentEntity::class, RepairStatusEntity::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): DiagnosisDao
    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `diagnoses` ADD COLUMN `equipmentKey` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnoses_equipmentKey` ON `diagnoses` (`equipmentKey`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `equipment` (`id` TEXT NOT NULL, `manufacturer` TEXT NOT NULL, `model` TEXT NOT NULL, `serial` TEXT NOT NULL, `summary` TEXT NOT NULL, `notes` TEXT NOT NULL, `firstSeen` INTEGER NOT NULL, `lastSeen` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `repair_status` (`diagnosisId` TEXT NOT NULL, `findingKey` TEXT NOT NULL, `done` INTEGER NOT NULL, `note` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`diagnosisId`, `findingKey`))")
            }
        }
        fun build(ctx: Context) = Room.databaseBuilder(ctx, AppDatabase::class.java, "droidscan.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
    }
}
