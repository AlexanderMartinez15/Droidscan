package com.droidscan.data

import android.net.Uri
import com.droidscan.analysis.Analysis
import com.droidscan.analysis.Analyzer
import com.droidscan.data.db.AppDatabase
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.report.ExportManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

data class Draft(val client: String = "", val technician: String = "", val order: String = "")
data class Ingested(val id: String, val transport: String, val pdf: Uri?, val error: String? = null)

class Repository(private val db: AppDatabase, private val settings: SettingsStore, val export: ExportManager) {
    private val dao = db.dao()
    val draft = MutableStateFlow(Draft())
    private val _ingested = MutableSharedFlow<Ingested>(extraBufferCapacity = 4)
    val ingested: SharedFlow<Ingested> = _ingested
    val lang get() = Lang.resolve(settings.state.value.language)

    fun observeAll(q: String): Flow<List<DiagnosisEntity>> = if (q.isBlank()) dao.observeAll() else dao.search(q.trim())
    fun observe(id: String) = dao.observe(id)
    fun observeTests(id: String) = dao.observeTests(id)
    suspend fun get(id: String) = dao.get(id)
    suspend fun tests(id: String) = dao.tests(id)
    suspend fun delete(id: String) { dao.deleteTests(id); dao.delete(id) }

    /** Procesa un JSON del agente (HTTP o MTP), lo guarda, calcula el Health Score y genera el PDF si está activado. */
    suspend fun ingest(json: String, transport: String) {
        val d = try { DiagnosisParser.parse(json) } catch (e: Exception) { _ingested.emit(Ingested("", transport, null, e.message)); return }
        val existing = dao.get(d.sessionId)
        val tests = dao.tests(d.sessionId)
        val a = Analyzer(lang).analyze(d, tests)
        val dr = draft.value
        val e = DiagnosisEntity(
            id = d.sessionId, createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            manufacturer = d.identity.manufacturer ?: "", model = d.identity.model ?: "", serial = d.identity.serial ?: "",
            computerName = d.identity.computerName ?: "",
            clientName = existing?.clientName ?: dr.client, technicianName = existing?.technicianName ?: dr.technician.ifBlank { settings.state.value.technicianName },
            orderNumber = existing?.orderNumber ?: dr.order, observations = existing?.observations ?: "",
            healthScore = a.score, coverage = a.coverage, rating = a.rating.name, criticalCount = a.critical.size,
            transport = transport, elevated = d.elevated, rawJson = json, lastPdfUri = existing?.lastPdfUri
        )
        dao.upsert(e)
        val pdf = if (settings.state.value.autoPdf) runCatching { export.pdf(e, d, a, tests, settings.state.value, lang) }.getOrNull() else null
        pdf?.let { dao.updatePdf(e.id, it.toString()) }
        _ingested.emit(Ingested(e.id, transport, pdf))
    }

    suspend fun load(id: String): Triple<DiagnosisEntity, Diagnosis, Analysis>? {
        val e = dao.get(id) ?: return null
        val d = DiagnosisParser.parse(e.rawJson)
        return Triple(e, d, Analyzer(lang).analyze(d, dao.tests(id)))
    }

    suspend fun saveTest(t: TestResultEntity) {
        dao.upsertTest(t)
        load(t.diagnosisId)?.let { (_, _, a) -> dao.updateScore(t.diagnosisId, a.score, a.coverage, a.rating.name, a.critical.size) }
    }

    suspend fun updateMeta(id: String, client: String, tech: String, order: String, obs: String) = dao.updateMeta(id, client, tech, order, obs)

    suspend fun exportPdf(id: String): Uri? { val (e, d, a) = load(id) ?: return null
        return export.pdf(e, d, a, dao.tests(id), settings.state.value, lang)?.also { dao.updatePdf(id, it.toString()) } }
    suspend fun exportJson(id: String): Uri? { val (e, _, a) = load(id) ?: return null; return export.json(e, a, dao.tests(id)) }
    suspend fun exportCsv(id: String): Uri? { val (e, d, a) = load(id) ?: return null; return export.csv(e, d, a, dao.tests(id), lang) }
}
