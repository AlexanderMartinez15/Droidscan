package com.droidscan.analysis

import com.droidscan.data.Diagnosis
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.tests.TestStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

enum class Severity { CRITICAL, HIGH, MEDIUM, LOW, INFO }
enum class Cat(val weight: Int, val es: String, val en: String) {
    STORAGE(25, "Almacenamiento", "Storage"), CPU(20, "Procesador y refrigeración", "CPU & cooling"), RAM(15, "Memoria RAM", "Memory"),
    OS(15, "Sistema operativo", "Operating system"), SECURITY(10, "Seguridad", "Security"), BATTERY(10, "Batería", "Battery"),
    PERIPHERALS(5, "Periféricos", "Peripherals");
    fun label(l: Lang) = l.t(es, en)
}
enum class Rating { EXCELLENT, REGULAR, CRITICAL, INSUFFICIENT;
    fun label(l: Lang) = when (this) { EXCELLENT -> l.t("EXCELENTE", "EXCELLENT"); REGULAR -> l.t("REGULAR", "FAIR"); CRITICAL -> l.t("CRÍTICO", "CRITICAL"); INSUFFICIENT -> l.t("DATOS INSUFICIENTES", "INSUFFICIENT DATA") }
    companion object { fun of(score: Int?) = when { score == null -> INSUFFICIENT; score >= 80 -> EXCELLENT; score >= 60 -> REGULAR; else -> CRITICAL } }
}
data class Finding(val severity: Severity, val cat: Cat, val title: String, val causes: String, val action: String, val replace: String? = null) {
    /** Identificador estable del hallazgo dentro de un mismo diagnóstico, para la lista de "qué reparar". */
    val key: String get() = "${cat.name}:${title}".hashCode().toUInt().toString(16)
}
data class CategoryScore(val cat: Cat, val score: Int?, val coverage: Double, val applicable: Boolean, val effectiveWeight: Double)
data class Analysis(val categories: List<CategoryScore>, val score: Int?, val coverage: Int, val rating: Rating, val findings: List<Finding>) {
    val critical get() = findings.filter { it.severity == Severity.CRITICAL }
    fun cat(c: Cat) = categories.first { it.cat == c }
}

/**
 * Health Score: cada categoría parte de 100 y las reglas restan puntos según evidencia REAL.
 * Si no hay datos, la categoría no puntúa (score=null) y solo reduce la COBERTURA. Nunca se penaliza la falta de acceso.
 */
class Analyzer(private val l: Lang) {
    private class Acc { var score = 100.0; val cov = mutableListOf<Boolean>(); var hasData = false; var applicable = true
        fun hit(n: Number) { score -= n.toDouble() }; fun cap(n: Number) { score = minOf(score, n.toDouble()) }
        fun c(v: Any?) { cov += (v != null); if (v != null) hasData = true } }

    private val findings = mutableListOf<Finding>()
    private fun f(s: Severity, c: Cat, tEs: String, tEn: String, cEs: String, cEn: String, aEs: String, aEn: String, rEs: String? = null, rEn: String? = null) {
        findings += Finding(s, c, l.t(tEs, tEn), l.t(cEs, cEn), l.t(aEs, aEn), rEs?.let { l.t(it, rEn ?: it) })
    }

    fun analyze(d: Diagnosis, tests: List<TestResultEntity> = emptyList()): Analysis {
        findings.clear()
        val t = tests.associate { it.testId to TestStatus.of(it.status) }
        val acc = Cat.entries.associateWith { Acc() }
        storage(d, acc.getValue(Cat.STORAGE), t); cpu(d, acc.getValue(Cat.CPU), t); ram(d, acc.getValue(Cat.RAM))
        os(d, acc.getValue(Cat.OS), t); security(d, acc.getValue(Cat.SECURITY)); battery(d, acc.getValue(Cat.BATTERY), t)
        peripherals(d, acc.getValue(Cat.PERIPHERALS), t)

        val appl = acc.filter { it.value.applicable }
        val wSum = appl.keys.sumOf { it.weight }.toDouble()
        val cats = Cat.entries.map { c -> val a = acc.getValue(c)
            val cov = if (a.cov.isEmpty()) 0.0 else a.cov.count { it } / a.cov.size.toDouble()
            CategoryScore(c, if (a.applicable && a.hasData) a.score.coerceIn(0.0, 100.0).roundToInt() else null, cov, a.applicable,
                if (a.applicable) c.weight / wSum * 100 else 0.0) }
        val scored = cats.filter { it.applicable && it.score != null }
        val sw = scored.sumOf { it.cat.weight }.toDouble()
        val score = if (sw == 0.0) null else (scored.sumOf { it.cat.weight * it.score!!.toDouble() } / sw).roundToInt()
        val coverage = (cats.filter { it.applicable }.sumOf { it.cat.weight * it.coverage } / wSum * 100).roundToInt()
        if (!d.elevated) f(Severity.INFO, Cat.OS, "Diagnóstico sin permisos de administrador", "Diagnosis without administrator rights",
            "Se rechazó el aviso UAC; SMART, BitLocker, TPM y tiempos de arranque quedan RESTRICTED.", "UAC was declined; SMART, BitLocker, TPM and boot times are RESTRICTED.",
            "Repita el diagnóstico aceptando el aviso UAC para aumentar la cobertura.", "Re-run accepting the UAC prompt to increase coverage.")
        val rating = if (score == null || coverage < 25) Rating.INSUFFICIENT else Rating.of(score)
        return Analysis(cats, score, coverage, rating, findings.sortedBy { it.severity.ordinal }.toList())
    }

    private fun storage(d: Diagnosis, a: Acc, t: Map<String, TestStatus>) {
        if (d.disks.isEmpty()) { a.c(null); return }
        var worst = 100.0
        for (k in d.disks) {
            var s = 100.0
            a.c(k.health); a.c(if (k.hasReliabilityData) true else null); a.c(k.temperatureC); a.c(k.powerOnHours)
            val n = k.label
            if (k.health == "Unhealthy" || k.predictFailure == true || k.smartPassed == false) {
                s = minOf(s, 10.0)
                f(Severity.CRITICAL, Cat.STORAGE, "Disco con falla inminente: $n", "Imminent disk failure: $n",
                    "El firmware del disco (SMART) o Windows reporta estado no saludable.", "Disk firmware (SMART) or Windows reports an unhealthy state.",
                    "Respalde los datos de inmediato y reemplace la unidad antes de cualquier otra reparación.", "Back up data immediately and replace the drive before any other repair.",
                    "Unidad de almacenamiento ($n)", "Storage drive ($n)")
            } else if (k.health == "Warning") { s -= 40
                f(Severity.HIGH, Cat.STORAGE, "Disco en estado de advertencia: $n", "Disk in warning state: $n", "Windows Storage reporta degradación.", "Windows Storage reports degradation.",
                    "Respalde los datos y planifique el reemplazo.", "Back up data and plan replacement.") }
            val realloc = k.reallocated ?: 0L; val pend = k.pending ?: 0L; val unc = (k.uncorrectable ?: 0L) + (k.readErrorsUncorrected ?: 0L) + (k.writeErrorsUncorrected ?: 0L)
            if (realloc > 0 || pend > 0) { s -= if (realloc > 50 || pend > 0) 50 else 25
                f(if (pend > 0 || realloc > 50) Severity.CRITICAL else Severity.HIGH, Cat.STORAGE, "Sectores defectuosos en $n", "Bad sectors on $n",
                    "Reasignados: $realloc · pendientes: $pend. Desgaste de superficie o celdas.", "Reallocated: $realloc · pending: $pend. Surface or cell wear.",
                    "Respalde los datos; los sectores pendientes indican riesgo de pérdida de datos. Reemplace la unidad.", "Back up data; pending sectors indicate data-loss risk. Replace the drive.",
                    "Unidad de almacenamiento ($n)", "Storage drive ($n)") }
            if (unc > 0) { s -= 25
                f(Severity.HIGH, Cat.STORAGE, "Errores de lectura/escritura no corregidos en $n", "Uncorrected read/write errors on $n", "$unc errores no corregibles registrados por la unidad.", "$unc uncorrectable errors logged by the drive.",
                    "Verifique cable/conector SATA o M.2; si persisten, reemplace la unidad.", "Check SATA/M.2 cable or connector; if they persist, replace the drive.") }
            (k.nvmeMediaErrors ?: 0L).takeIf { it > 0 }?.let { s -= 20 }
            k.lifeUsedPercent?.let { w -> when {
                w >= 100 -> { s = minOf(s, 20.0); f(Severity.CRITICAL, Cat.STORAGE, "SSD al final de su vida útil: $n ($w %)", "SSD at end of life: $n ($w %)", "Se agotaron los ciclos de escritura nominales.", "Rated write endurance is exhausted.", "Reemplace el SSD.", "Replace the SSD.", "SSD ($n)") }
                w >= 90 -> { s -= 40; f(Severity.HIGH, Cat.STORAGE, "SSD con desgaste alto: $n ($w %)", "SSD heavily worn: $n ($w %)", "Uso intensivo de escritura.", "Heavy write usage.", "Planifique el reemplazo.", "Plan replacement.", "SSD ($n)") }
                w >= 75 -> { s -= 15; f(Severity.MEDIUM, Cat.STORAGE, "SSD con desgaste moderado: $n ($w %)", "SSD moderately worn: $n ($w %)", "Uso acumulado.", "Accumulated usage.", "Monitoree en próximos servicios.", "Monitor at next service.") }
                else -> {} } }
            k.temperatureC?.let { tc -> if (tc >= 70) { s -= 20; f(Severity.HIGH, Cat.STORAGE, "Temperatura alta en $n ($tc °C)", "High temperature on $n ($tc °C)", "Falta de flujo de aire o disipador M.2 ausente.", "Poor airflow or missing M.2 heatsink.", "Mejore la ventilación o instale disipador.", "Improve airflow or fit a heatsink.") } else if (tc >= 60) s -= 8 }
            k.powerOnHours?.let { if (k.mediaType == "HDD" && it > 35000) { s -= 10; f(Severity.LOW, Cat.STORAGE, "HDD con muchas horas de uso: $n (${it} h)", "HDD with high power-on hours: $n (${it} h)", "Desgaste mecánico por antigüedad.", "Mechanical wear due to age.", "Considere migrar a SSD.", "Consider migrating to SSD.") } }
            if (k.mediaType == "HDD" && k.volumes.any { it.letter == "C:" }) f(Severity.LOW, Cat.STORAGE, "El sistema está en un disco mecánico (HDD)", "System runs on a mechanical drive (HDD)",
                "Los HDD son la causa más común de lentitud en equipos actuales.", "HDDs are the most common cause of slowness in modern PCs.", "Recomiende migración a SSD.", "Recommend SSD migration.", "SSD (mejora)", "SSD (upgrade)")
            for (v in k.volumes) { val sz = v.sizeBytes ?: continue; val fr = v.freeBytes ?: continue
                if (sz > 0 && fr * 100 / sz < 10) { s -= 10; f(Severity.MEDIUM, Cat.STORAGE, "Poco espacio libre en ${v.letter} (${fr * 100 / sz} %)", "Low free space on ${v.letter} (${fr * 100 / sz} %)",
                    "Archivos temporales, descargas o volumen pequeño.", "Temp files, downloads or a small volume.", "Libere espacio (Liberador de espacio, mover datos).", "Free up space (Disk Cleanup, move data).") } }
            worst = minOf(worst, s)
        }
        d.diskEvents?.let { e ->
            if (e.badBlock7 > 0) { worst -= 30; f(Severity.CRITICAL, Cat.STORAGE, "Windows registró bloques defectuosos (${e.badBlock7} eventos/30 días)", "Windows logged bad blocks (${e.badBlock7} events/30 days)",
                "Evento 7 del controlador de disco: superficie dañada.", "Disk driver event 7: damaged surface.", "Respalde y reemplace el disco afectado.", "Back up and replace the affected disk.", "Unidad de almacenamiento", "Storage drive") }
            if (e.controller11 + e.retried153 + e.reset129 > 5) { worst -= 10; f(Severity.MEDIUM, Cat.STORAGE, "Reintentos/errores de E/S de disco", "Disk I/O retries/errors",
                "Eventos 11/129/153: cable, puerto, controlador o firmware.", "Events 11/129/153: cable, port, controller or firmware.", "Revise cables/conector y actualice firmware y driver de almacenamiento.", "Check cables/connector and update storage firmware/driver.") }
            if (e.ntfs55 > 0) { worst -= 10; f(Severity.MEDIUM, Cat.STORAGE, "Corrupción del sistema de archivos NTFS", "NTFS file system corruption", "Apagados bruscos o sectores dañados.", "Unclean shutdowns or bad sectors.",
                "Con autorización del cliente, ejecute chkdsk /scan (no incluido por ser una operación de escritura).", "With customer approval, run chkdsk /scan (not included because it writes).") }
        }
        when (t["disk_speed"]) {
            TestStatus.FAIL -> { worst -= 25; f(Severity.HIGH, Cat.STORAGE, "Disco con rendimiento de lectura muy bajo", "Very low disk read performance",
                "Velocidad muy por debajo de lo esperado para su tipo, o zonas con bloqueos: degradación o sectores débiles.", "Speed far below expected for its type, or stalling zones: degradation or weak sectors.",
                "Respalde los datos y considere reemplazar la unidad.", "Back up data and consider replacing the drive.", "Unidad de almacenamiento", "Storage drive") }
            TestStatus.WARNING -> worst -= 10
            else -> {}
        }
        a.score = worst
    }

    private fun cpu(d: Diagnosis, a: Acc, t: Map<String, TestStatus>) {
        val c = d.cpu; a.c(c?.name); a.c(c?.loadAvg); a.c(c?.temperatureC); a.c(c?.wheaErrors30d)
        c ?: return
        c.loadAvg?.let { if (it > 85) { a.hit(15); f(Severity.MEDIUM, Cat.CPU, "CPU con carga sostenida alta (${it.roundToInt()} %)", "Sustained high CPU load (${it.roundToInt()} %)",
            "Procesos en segundo plano, malware o actualizaciones en curso.", "Background processes, malware or updates in progress.", "Revise la lista de procesos con mayor consumo.", "Review the top resource-consuming processes.") } }
        c.temperatureC?.let { tc -> when {
            tc >= 95 -> { a.hit(40); f(Severity.CRITICAL, Cat.CPU, "Temperatura crítica del procesador (${tc} °C)", "Critical CPU temperature (${tc} °C)", "Pasta térmica seca, disipador obstruido o ventilador averiado.", "Dried thermal paste, clogged heatsink or failed fan.",
                "Limpieza interna, cambio de pasta térmica y revisión del ventilador.", "Internal cleaning, thermal paste replacement and fan check.", "Ventilador/disipador", "Fan/heatsink") }
            tc >= 85 -> { a.hit(20); f(Severity.HIGH, Cat.CPU, "Temperatura alta del procesador (${tc} °C)", "High CPU temperature (${tc} °C)", "Refrigeración insuficiente.", "Insufficient cooling.", "Limpieza y cambio de pasta térmica.", "Cleaning and thermal paste replacement.") }
            else -> {} } }
        (c.thermalThrottle30d ?: 0).let { if (it > 0) { a.hit(if (it > 10) 25 else 15); f(if (it > 10) Severity.HIGH else Severity.MEDIUM, Cat.CPU, "Estrangulamiento térmico/firmware ($it eventos/30 días)", "Thermal/firmware throttling ($it events/30 days)",
            "El firmware limitó la velocidad del procesador (evento 37), normalmente por temperatura.", "Firmware limited CPU speed (event 37), usually due to temperature.", "Limpieza interna y revisión de ventiladores; verifique el cargador en laptops.", "Internal cleaning and fan check; verify the charger on laptops.") } }
        (c.wheaErrors30d ?: 0).let { if (it > 0) { a.hit(25); f(Severity.HIGH, Cat.CPU, "Errores de hardware WHEA ($it en 30 días)", "WHEA hardware errors ($it in 30 days)",
            "Inestabilidad de CPU, RAM, PCIe o overclock.", "CPU, RAM, PCIe instability or overclocking.", "Restablezca BIOS a valores por defecto, actualice BIOS y pruebe RAM.", "Reset BIOS to defaults, update BIOS and test RAM.") } }
        (c.kernelPower41 ?: 0).let { if (it > 3) { a.hit(10); f(Severity.MEDIUM, Cat.CPU, "Reinicios inesperados ($it en 30 días)", "Unexpected restarts ($it in 30 days)",
            "Fuente de poder, sobrecalentamiento o cortes eléctricos.", "Power supply, overheating or power cuts.", "Revise fuente/cargador y temperaturas.", "Check PSU/charger and temperatures.", "Fuente de poder (posible)", "Power supply (possible)") } }
        val cool = d.cooling
        cool?.fans?.filter { (it.rpm ?: -1) == 0 }?.takeIf { it.isNotEmpty() }?.let { a.hit(20); f(Severity.HIGH, Cat.CPU, "Ventilador detenido (0 RPM)", "Fan stopped (0 RPM)", "Ventilador averiado u obstruido.", "Failed or blocked fan.", "Verifique y reemplace el ventilador.", "Check and replace the fan.", "Ventilador", "Fan") }
        when (t["cpu_stress"]) { TestStatus.FAIL -> { a.hit(25); f(Severity.HIGH, Cat.CPU, "Falló la prueba de estrés de CPU", "CPU stress test failed", "Sobrecalentamiento o errores de hardware bajo carga.", "Overheating or hardware errors under load.", "Revise refrigeración y estabilidad (BIOS, RAM).", "Check cooling and stability (BIOS, RAM).") }
            TestStatus.WARNING -> a.hit(10); else -> {} }
        if (t["fans"] == TestStatus.FAIL) { a.hit(20); f(Severity.HIGH, Cat.CPU, "Ventilador con falla (prueba física)", "Faulty fan (physical test)", "Ruido, vibración o sin giro.", "Noise, vibration or not spinning.", "Reemplace el ventilador.", "Replace the fan.", "Ventilador", "Fan") }
    }

    private fun ram(d: Diagnosis, a: Acc) {
        val m = d.memory; a.c(m?.totalBytes); a.c(m?.modules?.takeIf { it.isNotEmpty() }); a.c(m?.slotsTotal); a.c(m?.wheaMemory30d)
        m ?: return
        m.usedPercent?.let { if (it > 90) { a.hit(15); f(Severity.MEDIUM, Cat.RAM, "Memoria casi agotada (${it.roundToInt()} % en uso)", "Memory nearly exhausted (${it.roundToInt()} % used)",
            "Demasiadas aplicaciones o RAM insuficiente.", "Too many apps or insufficient RAM.", "Cierre programas de inicio innecesarios o amplíe la RAM.", "Disable unneeded startup apps or upgrade RAM.") } else if (it > 80) a.hit(5) }
        val gb = (m.installedBytes ?: m.totalBytes ?: 0L) / 1_073_741_824.0
        val freeSlots = if (m.slotsTotal != null && m.slotsUsed != null) m.slotsTotal - m.slotsUsed else 0
        if (gb in 0.5..7.5) { a.hit(if (gb < 4) 20 else 8); f(if (gb < 4) Severity.MEDIUM else Severity.LOW, Cat.RAM, "RAM instalada limitada (${"%.0f".format(gb)} GB)", "Limited installed RAM (${"%.0f".format(gb)} GB)",
            "Windows 10/11 funciona con fluidez a partir de 8 GB.", "Windows 10/11 runs smoothly from 8 GB.",
            if (freeSlots > 0) "Hay $freeSlots ranura(s) libre(s): amplíe la memoria." else "Sustituya módulos por otros de mayor capacidad.",
            if (freeSlots > 0) "There are $freeSlots free slot(s): add memory." else "Replace modules with higher capacity ones.", "Memoria RAM (mejora)", "RAM (upgrade)") }
        if (m.diag.any { it.passed == false }) { a.cap(20); f(Severity.CRITICAL, Cat.RAM, "El diagnóstico de memoria de Windows detectó errores", "Windows Memory Diagnostic found errors",
            "Módulo de RAM defectuoso o contacto deficiente.", "Faulty RAM module or poor contact.", "Pruebe los módulos uno por uno y reemplace el defectuoso.", "Test modules one by one and replace the faulty one.", "Módulo de RAM", "RAM module") }
        (m.wheaMemory30d ?: 0).let { if (it > 0) { a.hit(30); f(Severity.HIGH, Cat.RAM, "Errores de memoria corregidos por hardware ($it)", "Hardware-corrected memory errors ($it)", "Módulo degradado o perfil XMP inestable.", "Degraded module or unstable XMP profile.", "Desactive XMP y pruebe los módulos.", "Disable XMP and test modules.", "Módulo de RAM", "RAM module") } }
        val speeds = m.modules.mapNotNull { it.configuredMHz }.distinct()
        if (speeds.size > 1 || m.modules.mapNotNull { it.capacityBytes }.distinct().size > 1) f(Severity.INFO, Cat.RAM, "Módulos de RAM distintos instalados", "Mismatched RAM modules installed",
            "Capacidades o frecuencias diferentes pueden desactivar el doble canal.", "Different sizes or speeds may disable dual channel.", "Use pares idénticos para máximo rendimiento.", "Use matched pairs for best performance.")
    }

    private fun daysSince(iso: String?): Long? = try { iso?.let { ChronoUnit.DAYS.between(LocalDateTime.parse(it.take(19)).toLocalDate(), LocalDate.now()) } } catch (e: Exception) { null }

    private fun os(d: Diagnosis, a: Acc, t: Map<String, TestStatus>) {
        val o = d.os; a.c(o?.problemDevices); a.c(o?.pendingUpdates); a.c(o?.componentStore); a.c(o?.bootAvgMs); a.c(o?.criticalEvents30d); a.c(d.identity.activationStatus)
        o ?: return
        val probs = o.problemDevices.filter { it.errorCode != 22 }
        if (probs.isNotEmpty()) { a.hit(minOf(40, probs.size * 8)); f(if (probs.size > 3) Severity.HIGH else Severity.MEDIUM, Cat.OS, "${probs.size} dispositivo(s) con error o sin driver", "${probs.size} device(s) with errors or missing drivers",
            probs.take(5).joinToString("; ") { "${it.name} (${it.errorCode}${it.errorText?.let { e -> " $e" } ?: ""})" }, probs.take(5).joinToString("; ") { "${it.name} (code ${it.errorCode})" },
            "Instale los controladores del fabricante del equipo para el modelo ${d.identity.model ?: ""}.", "Install the OEM drivers for model ${d.identity.model ?: ""}.") }
        when (o.componentStore) {
            "NonRepairable" -> { a.hit(40); f(Severity.HIGH, Cat.OS, "Imagen de Windows dañada (no reparable)", "Windows image corrupted (non-repairable)", "Archivos del sistema dañados.", "Corrupted system files.", "Reparación in situ o reinstalación de Windows.", "In-place repair or Windows reinstall.") }
            "Repairable" -> { a.hit(25); f(Severity.MEDIUM, Cat.OS, "Archivos del sistema potencialmente corruptos", "Potentially corrupted system files", "DISM marcó el almacén de componentes como reparable.", "DISM flagged the component store as repairable.",
                "Con autorización: DISM /Online /Cleanup-Image /RestoreHealth y sfc /scannow.", "With approval: DISM /Online /Cleanup-Image /RestoreHealth and sfc /scannow.") }
        }
        if (t["sfc"] == TestStatus.FAIL) { a.hit(25); f(Severity.MEDIUM, Cat.OS, "SFC encontró infracciones de integridad", "SFC found integrity violations", "Archivos del sistema modificados o dañados.", "Modified or damaged system files.", "Con autorización ejecute sfc /scannow.", "With approval run sfc /scannow.") }
        (o.bsod30d ?: 0).let { n -> if (n > 0) { a.hit(if (n > 3) 35 else 20); f(if (n > 3) Severity.HIGH else Severity.MEDIUM, Cat.OS, "$n pantallazo(s) azul(es) en 30 días", "$n blue screen(s) in 30 days",
            "Códigos: ${o.bsodLast.mapNotNull { it.second }.distinct().joinToString().ifEmpty { "n/d" }}. Drivers, RAM o disco.", "Codes: ${o.bsodLast.mapNotNull { it.second }.distinct().joinToString().ifEmpty { "n/a" }}. Drivers, RAM or disk.",
            "Analice los minidumps (${o.minidumps ?: 0}) y actualice drivers/BIOS; pruebe la RAM.", "Analyze minidumps (${o.minidumps ?: 0}) and update drivers/BIOS; test RAM.") } }
        (o.unexpectedShutdowns30d ?: 0).let { if (it > 3) a.hit(10) }
        (o.criticalEvents30d ?: 0).let { if (it > 10) { a.hit(10); f(Severity.MEDIUM, Cat.OS, "$it eventos críticos en 30 días", "$it critical events in 30 days",
            "Fuentes principales: ${o.topErrorSources.take(3).joinToString { "${it.first} (${it.second})" }}", "Top sources: ${o.topErrorSources.take(3).joinToString { "${it.first} (${it.second})" }}",
            "Revise el Visor de eventos para las fuentes indicadas.", "Review Event Viewer for those sources.") } }
        o.pendingUpdates?.let { if (it > 0) { a.hit(if (it > 10) 10 else 5); f(Severity.LOW, Cat.OS, "$it actualización(es) pendiente(s) (según caché local)", "$it pending update(s) (local cache)",
            "Windows Update no se ha completado.", "Windows Update has not completed.", "Instale las actualizaciones con conexión a Internet.", "Install updates with an Internet connection.") } }
        daysSince(o.lastHotfixDate)?.let { if (it > 90) { a.hit(10); f(Severity.MEDIUM, Cat.OS, "Sin actualizaciones instaladas en $it días", "No updates installed in $it days",
            "Windows Update deshabilitado o con errores.", "Windows Update disabled or failing.", "Restablezca Windows Update e instale parches de seguridad.", "Reset Windows Update and install security patches.") } }
        d.identity.activationStatus?.let { if (it != "Licensed") { a.hit(15); f(Severity.MEDIUM, Cat.OS, "Windows no está activado ($it)", "Windows is not activated ($it)",
            "Licencia ausente, cambio de hardware o activación pendiente.", "Missing license, hardware change or pending activation.", "Active Windows con una licencia válida.", "Activate Windows with a valid license.") } }
        (o.bootAvgMs)?.let { ms -> if (ms > 120_000) { a.hit(20); f(Severity.MEDIUM, Cat.OS, "Arranque muy lento (${ms / 1000} s)", "Very slow boot (${ms / 1000} s)", "HDD, demasiados programas de inicio o drivers.", "HDD, too many startup apps or drivers.",
            "Reduzca programas de inicio; considere SSD.", "Reduce startup apps; consider SSD.") } else if (ms > 60_000) { a.hit(10); f(Severity.LOW, Cat.OS, "Arranque lento (${ms / 1000} s)", "Slow boot (${ms / 1000} s)", "Programas de inicio o disco lento.", "Startup apps or slow disk.", "Optimice el inicio.", "Optimize startup.") } }
        if (o.startup.size > 15) f(Severity.LOW, Cat.OS, "${o.startup.size} programas de inicio", "${o.startup.size} startup programs", "Aplicaciones que se cargan al iniciar sesión.", "Apps loading at sign-in.", "Deshabilite las innecesarias desde el Administrador de tareas.", "Disable unneeded ones in Task Manager.")
        o.topProcesses.filter { (it.cpuPercent ?: 0.0) > 30 }.forEach { p -> f(Severity.LOW, Cat.OS, "Proceso con alto consumo: ${p.name} (${p.cpuPercent} % CPU)", "High-usage process: ${p.name} (${p.cpuPercent} % CPU)",
            p.path ?: "", p.path ?: "", "Verifique si el proceso es legítimo y necesario.", "Check whether the process is legitimate and needed.") }
    }

    private fun security(d: Diagnosis, a: Acc) {
        val s = d.security; a.c(s?.antivirus?.takeIf { it.isNotEmpty() } ?: s?.defenderEnabled); a.c(s?.firewall?.takeIf { it.isNotEmpty() }); a.c(s?.bitlocker?.takeIf { it.isNotEmpty() }); a.c(s?.tpmPresent); a.c(s?.secureBoot)
        s ?: return
        val avKnown = s.antivirus.isNotEmpty() || s.defenderAvailable
        val avOn = s.antivirus.any { it.enabled == true } || s.defenderRealTime == true
        if (avKnown && !avOn) { a.cap(20); f(Severity.CRITICAL, Cat.SECURITY, "Sin protección antivirus activa", "No active antivirus protection", "Antivirus deshabilitado, caducado o desinstalado.", "Antivirus disabled, expired or uninstalled.",
            "Active Microsoft Defender o un antivirus con licencia vigente.", "Enable Microsoft Defender or a licensed antivirus.") }
        else if (s.antivirus.any { it.enabled == true && it.upToDate == false } || (s.signatureAgeDays ?: 0) > 7) { a.hit(20); f(Severity.MEDIUM, Cat.SECURITY, "Firmas antivirus desactualizadas", "Outdated antivirus signatures", "Sin conexión o actualizaciones bloqueadas.", "No connectivity or blocked updates.", "Actualice las definiciones.", "Update definitions.") }
        val unresolved = s.threats.filter { it.actionSuccess != true }
        if (unresolved.isNotEmpty()) { a.cap(25); f(Severity.CRITICAL, Cat.SECURITY, "Amenazas detectadas sin remediar (${unresolved.size})", "Unremediated threats detected (${unresolved.size})", unresolved.joinToString { it.name ?: "?" }, unresolved.joinToString { it.name ?: "?" },
            "Ejecute un análisis completo sin conexión de Defender y revise la persistencia.", "Run a full Defender offline scan and review persistence.") }
        else if (s.threats.isNotEmpty()) f(Severity.INFO, Cat.SECURITY, "Amenazas detectadas y remediadas en 90 días (${s.threats.size})", "Threats detected and remediated in 90 days (${s.threats.size})", s.threats.joinToString { it.name ?: "?" }, s.threats.joinToString { it.name ?: "?" }, "Informe al cliente sobre hábitos seguros.", "Advise the customer on safe habits.")
        if (s.firewall.isNotEmpty()) { val off = s.firewall.filter { !it.second }
            if (off.size == s.firewall.size) { a.hit(40); f(Severity.CRITICAL, Cat.SECURITY, "Firewall de Windows desactivado en todos los perfiles", "Windows Firewall disabled on all profiles", "Desactivación manual o por software de terceros.", "Manual or third-party disablement.", "Active el firewall.", "Enable the firewall.") }
            else if (off.isNotEmpty()) { a.hit(15); f(Severity.MEDIUM, Cat.SECURITY, "Firewall desactivado: ${off.joinToString { it.first }}", "Firewall disabled: ${off.joinToString { it.first }}", "Configuración parcial.", "Partial configuration.", "Active todos los perfiles.", "Enable all profiles.") } }
        s.heuristics.forEach { h -> val sev = if (h.severity == "HIGH") Severity.HIGH else Severity.MEDIUM; a.hit(if (sev == Severity.HIGH) 15 else 5)
            f(sev, Cat.SECURITY, "Indicador heurístico: ${h.message}", "Heuristic indicator: ${h.message}", "Indicador, no detección confirmada.", "Indicator, not a confirmed detection.", "Verifique manualmente el origen y la firma.", "Manually verify origin and signature.") }
        if (s.uacEnabled == false) { a.hit(15); f(Severity.MEDIUM, Cat.SECURITY, "Control de cuentas de usuario (UAC) desactivado", "User Account Control (UAC) disabled", "Configuración insegura.", "Insecure setting.", "Active UAC.", "Enable UAC.") }
        if (s.smb1Enabled == true) { a.hit(10); f(Severity.MEDIUM, Cat.SECURITY, "SMBv1 habilitado", "SMBv1 enabled", "Protocolo obsoleto explotado por ransomware.", "Obsolete protocol exploited by ransomware.", "Deshabilite SMBv1.", "Disable SMBv1.") }
        if (s.guestEnabled == true) { a.hit(10); f(Severity.MEDIUM, Cat.SECURITY, "Cuenta de invitado habilitada", "Guest account enabled", "Acceso sin contraseña.", "Passwordless access.", "Deshabilite la cuenta de invitado.", "Disable the guest account.") }
        if (s.rdpEnabled == true) { a.hit(5); f(Severity.LOW, Cat.SECURITY, "Escritorio remoto habilitado", "Remote Desktop enabled", "Superficie de ataque si está expuesto.", "Attack surface if exposed.", "Desactívelo si no se usa.", "Disable it if unused.") }
        if (s.secureBoot == "Off") { a.hit(10); f(Severity.LOW, Cat.SECURITY, "Secure Boot desactivado", "Secure Boot disabled", "Desactivado en la UEFI.", "Disabled in UEFI.", "Actívelo en la configuración UEFI.", "Enable it in UEFI setup.") }
        if (s.tpmPresent == false) { a.hit(5); f(Severity.LOW, Cat.SECURITY, "TPM no detectado", "TPM not detected", "Desactivado en BIOS o inexistente (requerido por Windows 11).", "Disabled in BIOS or absent (required by Windows 11).", "Active fTPM/PTT en la BIOS.", "Enable fTPM/PTT in BIOS.") }
        val sys = s.bitlocker.firstOrNull { it.mount?.startsWith("C") == true }
        if (sys != null && sys.protection == "Off" && d.identity.isLaptop) { a.hit(10); f(Severity.LOW, Cat.SECURITY, "Disco del sistema sin cifrar (BitLocker desactivado)", "System drive not encrypted (BitLocker off)",
            "Riesgo de exposición de datos si se pierde el equipo.", "Data exposure risk if the device is lost.", "Recomiende activar BitLocker/Cifrado de dispositivo.", "Recommend enabling BitLocker/Device Encryption.") }
        if (sys?.protection == "Suspended") f(Severity.LOW, Cat.SECURITY, "BitLocker suspendido", "BitLocker suspended", "Suspendido por una actualización o manualmente.", "Suspended by an update or manually.", "Reanude la protección.", "Resume protection.")
    }

    private fun battery(d: Diagnosis, a: Acc, t: Map<String, TestStatus>) {
        val b = d.battery
        if (b == null || !b.present) { a.applicable = false; return }
        a.c(b.degradationPercent); a.c(b.cycles); a.c(b.chargePercent)
        b.degradationPercent?.let { dg -> a.score = when { dg >= 50 -> 20.0; dg >= 40 -> 40.0; dg >= 30 -> 60.0; dg >= 20 -> 80.0; else -> 100.0 }
            if (dg >= 30) f(if (dg >= 50) Severity.HIGH else Severity.MEDIUM, Cat.BATTERY, "Batería degradada (${dg.roundToInt()} % de pérdida)", "Degraded battery (${dg.roundToInt()} % capacity loss)",
                "Capacidad actual ${b.fullMWh} mWh de ${b.designMWh} mWh de diseño${b.cycles?.let { ", $it ciclos" } ?: ""}.", "Current ${b.fullMWh} mWh of ${b.designMWh} mWh design${b.cycles?.let { ", $it cycles" } ?: ""}.",
                "Recomiende reemplazo de la batería.", "Recommend battery replacement.", "Batería", "Battery") }
        b.cycles?.let { if (it > 1000) a.hit(10) }
        if (t["battery_runtime"] == TestStatus.FAIL) { a.hit(30); f(Severity.HIGH, Cat.BATTERY, "Autonomía real insuficiente o caídas bruscas de carga", "Insufficient real runtime or sudden charge drops",
            "Celdas degradadas o desequilibradas: el equipo puede apagarse con carga aparente.", "Degraded or unbalanced cells: the laptop may shut down with charge remaining.",
            "Recomiende reemplazo de la batería.", "Recommend battery replacement.", "Batería", "Battery") }
        else if (t["battery_runtime"] == TestStatus.WARNING) a.hit(10)
        if (t["charger"] == TestStatus.FAIL) { a.hit(30); f(Severity.HIGH, Cat.BATTERY, "El equipo no detecta el cargador", "The device does not detect the charger", "Cargador, cable, conector DC/USB-C o circuito de carga.", "Charger, cable, DC/USB-C jack or charging circuit.",
            "Pruebe con un cargador conocido; si persiste, revise el conector de carga.", "Test with a known-good charger; if it persists, inspect the charging port.", "Cargador o conector de carga", "Charger or charging port") }
    }

    private fun peripherals(d: Diagnosis, a: Acc, t: Map<String, TestStatus>) {
        val ids = listOf("screen", "keyboard", "mouse", "touch", "speakers", "microphone", "webcam", "usb", "ethernet", "wifi", "bluetooth")
        val scored = ids.mapNotNull { t[it] }.mapNotNull { when (it) { TestStatus.PASS -> 100.0; TestStatus.WARNING -> 60.0; TestStatus.FAIL -> 0.0; else -> null } }
        ids.forEach { id -> val s = t[id]; a.cov += (s != null && s != TestStatus.PENDING && s != TestStatus.RESTRICTED) }
        val dv = d.devices
        val errs = dv?.let { (it.cameras + it.audioIn + it.audioOut + it.bluetooth + it.keyboards + it.pointing).filter { x -> x.errorCode != 0 } } ?: emptyList()
        if (scored.isNotEmpty()) { a.hasData = true; a.score = scored.average() }
        else if (dv != null) { a.hasData = true; a.score = 100.0 - errs.size * 15 }
        if (scored.isNotEmpty() && errs.isNotEmpty()) a.hit(errs.size * 5)
        ids.filter { t[it] == TestStatus.FAIL }.forEach { id -> val name = com.droidscan.tests.PhysicalTests.byId(id).name(l)
            f(Severity.MEDIUM, Cat.PERIPHERALS, "Falla en prueba física: $name", "Physical test failed: $name", "Verificado por el técnico.", "Verified by the technician.", "Revise o reemplace: $name", "Inspect or replace: $name") }
        errs.forEach { e -> f(Severity.LOW, Cat.PERIPHERALS, "Periférico con error: ${e.name} (código ${e.errorCode})", "Peripheral with error: ${e.name} (code ${e.errorCode})", "Driver o dispositivo.", "Driver or device.", "Reinstale el controlador.", "Reinstall the driver.") }
        d.gpus.filter { (it.errorCode ?: 0) != 0 }.forEach { g -> a.hit(10); f(Severity.MEDIUM, Cat.PERIPHERALS, "GPU con error: ${g.name} (código ${g.errorCode})", "GPU error: ${g.name} (code ${g.errorCode})", "Driver dañado o falla de la tarjeta.", "Damaged driver or failing card.", "Reinstale el driver gráfico del fabricante.", "Reinstall the vendor graphics driver.") }
        d.gpus.forEach { g -> if ((g.temperatureC ?: 0.0) >= 90) f(Severity.HIGH, Cat.CPU, "GPU muy caliente: ${g.name} (${g.temperatureC} °C)", "GPU very hot: ${g.name} (${g.temperatureC} °C)", "Refrigeración insuficiente.", "Insufficient cooling.", "Limpieza y cambio de pasta térmica.", "Cleaning and thermal paste.") }
    }
}
