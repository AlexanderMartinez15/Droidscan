package com.droidscan.data.db

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "diagnoses", indices = [Index("serial"), Index("model")])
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
    val lastPdfUri: String? = null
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
}

@Database(entities = [DiagnosisEntity::class, TestResultEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): DiagnosisDao
    companion object {
        fun build(ctx: Context) = Room.databaseBuilder(ctx, AppDatabase::class.java, "droidscan.db").build()
    }
}
