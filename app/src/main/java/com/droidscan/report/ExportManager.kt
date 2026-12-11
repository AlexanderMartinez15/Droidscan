package com.droidscan.report

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import com.droidscan.analysis.Analysis
import com.droidscan.data.AppSettings
import com.droidscan.data.Diagnosis
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.tests.PhysicalTests
import com.droidscan.transport.AgentInstaller
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ShareTarget(val pkgs: List<String>) { WHATSAPP(listOf("com.whatsapp", "com.whatsapp.w4b")), GMAIL(listOf("com.google.android.gm")), BLUETOOTH(listOf("com.android.bluetooth", "com.mediatek.bluetooth")), OTHER(emptyList()) }

class ExportManager(private val ctx: Context, private val installer: AgentInstaller, private val logoFile: File) {

    /** Cada equipo tiene su carpeta: Documents/DroidScan/Reportes/<Fabricante_Modelo_Serie>/ */
    private fun folder(e: DiagnosisEntity) = com.droidscan.data.EquipmentKey.folderName(e.manufacturer, e.model, e.serial, e.equipmentKey)
    private fun baseName(e: DiagnosisEntity): String =
        "${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())}_DroidScan_${e.id.takeLast(4)}"

    fun pdf(e: DiagnosisEntity, d: Diagnosis, a: Analysis, tests: List<TestResultEntity>, settings: AppSettings, lang: Lang, repairs: Map<String, Boolean> = emptyMap()): Uri? {
        val logo = if (logoFile.exists()) BitmapFactory.decodeFile(logoFile.absolutePath) else null
        val bytes = PdfReportGenerator(lang, settings, logo).build(e, d, a, tests, repairs)
        return installer.saveReport("${baseName(e)}.pdf", "application/pdf", bytes, folder(e))
    }

    fun json(e: DiagnosisEntity, a: Analysis, tests: List<TestResultEntity>, repairs: Map<String, Boolean> = emptyMap()): Uri? {
        val o = JSONObject()
            .put("id", e.id).put("createdAt", e.createdAt).put("client", e.clientName).put("technician", e.technicianName)
            .put("order", e.orderNumber).put("observations", e.observations).put("transport", e.transport)
            .put("healthScore", a.score ?: JSONObject.NULL).put("coverage", a.coverage).put("rating", a.rating.name)
            .put("categories", JSONArray(a.categories.map { JSONObject().put("category", it.cat.name).put("score", it.score ?: JSONObject.NULL).put("coverage", it.coverage).put("applicable", it.applicable).put("weight", it.effectiveWeight) }))
            .put("findings", JSONArray(a.findings.map { JSONObject().put("severity", it.severity.name).put("category", it.cat.name).put("title", it.title).put("causes", it.causes).put("action", it.action).put("replace", it.replace ?: JSONObject.NULL).put("repaired", repairs[it.key] ?: JSONObject.NULL) }))
            .put("physicalTests", JSONArray(tests.map { JSONObject().put("test", it.testId).put("status", it.status).put("note", it.note).put("metrics", runCatching { JSONObject(it.metrics) }.getOrDefault(JSONObject())) }))
            .put("agentPayload", JSONObject(e.rawJson))
        return installer.saveReport("${baseName(e)}.json", "application/json", o.toString(2).toByteArray(), folder(e))
    }

    fun csv(e: DiagnosisEntity, d: Diagnosis, a: Analysis, tests: List<TestResultEntity>, lang: Lang): Uri? {
        val sb = StringBuilder("\uFEFFsection;item;value\r\n")
        fun row(s: String, k: String, v: Any?) { sb.append(listOf(s, k, v?.toString() ?: "").joinToString(";") { "\"" + it.replace("\"", "\"\"").replace("\n", " ") + "\"" }).append("\r\n") }
        row("meta", "id", e.id); row("meta", "client", e.clientName); row("meta", "technician", e.technicianName); row("meta", "order", e.orderNumber)
        row("summary", "healthScore", a.score); row("summary", "coverage", a.coverage); row("summary", "rating", a.rating.name)
        a.categories.forEach { row("category", it.cat.name, it.score ?: "N/A") }
        val i = d.identity
        row("identity", "manufacturer", i.manufacturer); row("identity", "model", i.model); row("identity", "serial", i.serial); row("identity", "os", "${i.osCaption} ${i.osBuild}")
        row("identity", "bios", "${i.biosVendor} ${i.biosVersion}"); row("identity", "activation", i.activationStatus)
        d.cpu?.let { row("cpu", "name", it.name); row("cpu", "coresThreads", "${it.cores}/${it.threads}"); row("cpu", "loadAvg", it.loadAvg); row("cpu", "temperatureC", it.temperatureC) }
        d.memory?.let { row("memory", "totalBytes", it.installedBytes ?: it.totalBytes); row("memory", "usedPercent", it.usedPercent); row("memory", "slots", "${it.slotsUsed}/${it.slotsTotal}") }
        d.disks.forEach { k -> val p = "disk${k.number}"; row(p, "model", k.model); row(p, "type", k.mediaType); row(p, "sizeBytes", k.sizeBytes); row(p, "health", k.health)
            row(p, "temperatureC", k.temperatureC); row(p, "powerOnHours", k.powerOnHours); row(p, "lifeUsedPercent", k.lifeUsedPercent); row(p, "reallocated", k.reallocated); row(p, "pending", k.pending) }
        d.gpus.forEach { row("gpu", it.name ?: "", "${it.driverVersion} VRAM=${it.vramBytes}") }
        d.battery?.takeIf { it.present }?.let { row("battery", "degradationPercent", it.degradationPercent); row("battery", "cycles", it.cycles); row("battery", "designMWh", it.designMWh); row("battery", "fullMWh", it.fullMWh) }
        tests.forEach { row("physicalTest", PhysicalTests.byId(it.testId).name(lang), "${it.status} ${it.note}") }
        a.findings.forEach { row("finding", it.severity.name, it.title) }
        return installer.saveReport("${baseName(e)}.csv", "text/csv", sb.toString().toByteArray(), folder(e))
    }

    /** Comparte un archivo con la app elegida; si no está instalada, abre el selector del sistema. */
    fun share(uri: Uri, mime: String, target: ShareTarget, subject: String): Boolean {
        val base = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, subject); putExtra(Intent.EXTRA_TEXT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        for (p in target.pkgs) {
            try { ctx.startActivity(Intent(base).setPackage(p)); return true } catch (_: ActivityNotFoundException) {}
        }
        ctx.startActivity(Intent.createChooser(base, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return target.pkgs.isEmpty()
    }

    fun open(uri: Uri, mime: String) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
    }
}
