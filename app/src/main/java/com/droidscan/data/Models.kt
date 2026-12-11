package com.droidscan.data

import org.json.JSONObject

/**
 * Modelo tipado del JSON producido por DroidScan.cmd (schema 1).
 * Un valor null significa "no disponible / sin acceso", NUNCA "defectuoso".
 */
data class Note(val section: String, val code: String, val message: String)

data class Identity(
    val manufacturer: String?, val model: String?, val serial: String?, val computerName: String?, val chassis: String?,
    val isLaptop: Boolean, val boardMaker: String?, val boardProduct: String?, val biosVendor: String?, val biosVersion: String?,
    val biosDate: String?, val biosMode: String?, val osCaption: String?, val osVersion: String?, val osBuild: String?,
    val osDisplayVersion: String?, val architecture: String?, val installDate: String?, val lastBoot: String?, val uptimeHours: Double?,
    val activationStatus: String?, val activationChannel: String?, val uuid: String? = null
)

data class Cpu(
    val name: String?, val cores: Int?, val threads: Int?, val maxClockMHz: Int?, val currentClockMHz: Int?, val loadAvg: Double?,
    val loadSamples: List<Int>, val perfPercentOfMax: Int?, val temperatureC: Double?, val tempSource: String?,
    val wheaErrors30d: Int?, val kernelPower41: Int?, val thermalThrottle30d: Int?
)

data class MemModule(val slot: String?, val capacityBytes: Long?, val type: String?, val speedMHz: Int?, val configuredMHz: Int?, val manufacturer: String?, val partNumber: String?)
data class MemDiag(val date: String?, val passed: Boolean?)
data class Memory(
    val totalBytes: Long?, val installedBytes: Long?, val availableBytes: Long?, val usedPercent: Double?, val slotsTotal: Int?,
    val slotsUsed: Int?, val modules: List<MemModule>, val diag: List<MemDiag>, val wheaMemory30d: Int?
)

data class Volume(val letter: String?, val label: String?, val fs: String?, val sizeBytes: Long?, val freeBytes: Long?)
data class Disk(
    val number: Int?, val model: String?, val serial: String?, val mediaType: String?, val busType: String?, val sizeBytes: Long?,
    val health: String?, val operationalStatus: String?, val predictFailure: Boolean?, val firmware: String?,
    val temperatureC: Int?, val temperatureMaxC: Int?, val powerOnHours: Long?, val readErrorsTotal: Long?, val writeErrorsTotal: Long?,
    val readErrorsUncorrected: Long?, val writeErrorsUncorrected: Long?, val wearPercent: Int?,
    val smartctlAvailable: Boolean, val smartPassed: Boolean?, val reallocated: Long?, val pending: Long?, val uncorrectable: Long?,
    val nvmePercentUsed: Int?, val nvmeMediaErrors: Long?, val availableSpare: Int?,
    val volumes: List<Volume>
) {
    val hasReliabilityData get() = temperatureC != null || powerOnHours != null || wearPercent != null || smartctlAvailable
    val lifeUsedPercent: Int? get() = nvmePercentUsed ?: wearPercent
    val label get() = listOfNotNull(model, mediaType?.takeIf { it != "Unspecified" }).joinToString(" · ").ifEmpty { "Disk ${number ?: "?"}" }
}
data class DiskEvents(val badBlock7: Int, val controller11: Int, val paging51: Int, val retried153: Int, val reset129: Int, val ntfs55: Int)

data class Gpu(val name: String?, val vramBytes: Long?, val driverVersion: String?, val driverDate: String?, val status: String?, val errorCode: Int?, val resolution: String?, val utilization: Int?, val temperatureC: Double?)

data class Battery(
    val present: Boolean, val chargePercent: Int?, val onAc: Boolean?, val charging: Boolean?, val designMWh: Long?, val fullMWh: Long?,
    val cycles: Int?, val degradationPercent: Double?, val chemistry: String?, val source: String?
)

data class Fan(val name: String?, val status: String?, val rpm: Int?)
data class Sensor(val type: String?, val name: String?, val value: Double?)
data class Cooling(val zones: List<Pair<String, Double>>, val fans: List<Fan>, val sensors: List<Sensor>, val lhmSource: String?)

data class ProblemDevice(val name: String?, val cls: String?, val errorCode: Int, val errorText: String?)
data class StartupItem(val name: String?, val command: String?, val location: String?, val signature: String?)
data class ProcInfo(val name: String?, val pid: Int?, val cpuPercent: Double?, val memoryMB: Int?, val path: String?)
data class AppInfo(val name: String, val version: String?, val publisher: String?)
data class OsHealth(
    val problemDevices: List<ProblemDevice>, val missingDrivers: Int?, val pendingUpdates: Int?, val pendingUpdateTitles: List<String>,
    val pendingUpdatesError: String?, val lastHotfixId: String?, val lastHotfixDate: String?, val hotfixCount: Int?, val componentStore: String?,
    val criticalEvents30d: Int?, val errorEvents30d: Int?, val topErrorSources: List<Pair<String, Int>>, val bsod30d: Int?, val bsod90d: Int?,
    val bsodLast: List<Pair<String?, String?>>, val minidumps: Int?, val unexpectedShutdowns30d: Int?, val bootLastMs: Int?, val bootAvgMs: Int?,
    val appsCount: Int?, val apps: List<AppInfo>, val startup: List<StartupItem>, val topProcesses: List<ProcInfo>
)

data class AvProduct(val name: String?, val enabled: Boolean?, val upToDate: Boolean?)
data class Threat(val name: String?, val date: String?, val actionSuccess: Boolean?)
data class Heuristic(val severity: String, val message: String)
data class BitLockerVol(val mount: String?, val protection: String?, val status: String?, val percent: Int?)
data class Security(
    val antivirus: List<AvProduct>, val defenderAvailable: Boolean, val defenderEnabled: Boolean?, val defenderRealTime: Boolean?,
    val signatureAgeDays: Int?, val tamperProtected: Boolean?, val threats: List<Threat>, val exclusions: Int?,
    val firewall: List<Pair<String, Boolean>>, val bitlocker: List<BitLockerVol>, val tpmPresent: Boolean?, val tpmReady: Boolean?,
    val tpmVersion: String?, val secureBoot: String?, val uacEnabled: Boolean?, val rdpEnabled: Boolean?, val smb1Enabled: Boolean?,
    val guestEnabled: Boolean?, val localAdmins: Int?, val proxyEnabled: Boolean?, val heuristics: List<Heuristic>
)

data class NetAdapter(
    val name: String?, val description: String?, val status: String?, val linkSpeedBps: Long?, val mac: String?, val type: String,
    val ipv4: List<String>, val gateway: List<String>, val dns: List<String>, val dhcp: Boolean?, val dhcpServer: String?,
    val isDroidScanLink: Boolean, val ssid: String?, val signal: Int?, val radio: String?, val gatewayReachable: Boolean?, val latencyMs: Int?
)

data class Dev(val name: String?, val status: String?, val errorCode: Int)
data class Devices(val cameras: List<Dev>, val audioIn: List<Dev>, val audioOut: List<Dev>, val bluetooth: List<Dev>, val touch: Boolean?, val keyboards: List<Dev>, val pointing: List<Dev>)

data class Diagnosis(
    val sessionId: String, val agentVersion: String?, val collectedAt: String?, val elevated: Boolean, val durationSec: Int?,
    val identity: Identity, val cpu: Cpu?, val memory: Memory?, val disks: List<Disk>, val diskEvents: DiskEvents?, val gpus: List<Gpu>,
    val battery: Battery?, val cooling: Cooling?, val os: OsHealth?, val security: Security?, val adapters: List<NetAdapter>,
    val devices: Devices?, val notes: List<Note>
) {
    val hasBattery get() = battery?.present == true
    val restrictedSections get() = notes.filter { it.code == "RESTRICTED" }.map { it.section }.toSet()
}

object DiagnosisParser {
    fun parse(json: String): Diagnosis = parse(JSONObject(json))

    fun parse(r: JSONObject): Diagnosis {
        require(r.has("identity")) { "Not a DroidScan payload" }
        val id = r.obj("identity")
        val mb = id.obj("motherboard"); val bios = id.obj("bios"); val os = id.obj("os"); val act = id.obj("activation")
        val identity = Identity(
            id.str("manufacturer"), id.str("model"), id.str("serial"), id.str("computerName"), id.str("chassis"), id.bool("isLaptop") == true,
            mb.str("manufacturer"), mb.str("product"), bios.str("vendor"), bios.str("version"), bios.str("releaseDate"), bios.str("mode"),
            os.str("caption"), os.str("version"), os.str("build"), os.str("displayVersion"), os.str("architecture"), os.str("installDate"),
            os.str("lastBoot"), os.dbl("uptimeHours"), act.str("status"), act.str("channel"), id.str("uuid")
        )
        val c = r.obj("cpu")
        val cpu = c?.let { Cpu(it.str("name"), it.int("cores"), it.int("threads"), it.int("maxClockMHz"), it.int("currentClockMHz"), it.dbl("loadAvg"),
            it.ints("loadSamples"), it.int("perfPercentOfMax"), it.dbl("temperatureC"), it.str("tempSource"), it.int("wheaErrors30d"),
            it.int("kernelPower41_30d"), it.int("thermalThrottleEvents30d")) }
        val m = r.obj("memory")
        val memory = m?.let { mm -> Memory(mm.lng("totalBytes"), mm.lng("installedBytes"), mm.lng("availableBytes"), mm.dbl("usedPercent"), mm.int("slotsTotal"),
            mm.int("slotsUsed"),
            mm.objs("modules").map { MemModule(it.str("slot"), it.lng("capacityBytes"), it.str("type"), it.int("speedMHz"), it.int("configuredMHz"), it.str("manufacturer"), it.str("partNumber")) },
            mm.objs("memDiagResults").map { MemDiag(it.str("date"), it.bool("passed")) }, mm.int("wheaMemoryEvents30d")) }
        val st = r.obj("storage")
        val disks = st.objs("disks").map { d ->
            val rel = d.obj("reliability"); val sm = d.obj("smartctl")
            Disk(d.int("number"), d.str("model"), d.str("serial"), d.str("mediaType"), d.str("busType"), d.lng("sizeBytes"), d.str("health"),
                d.str("operationalStatus"), d.bool("predictFailure"), d.str("firmware"),
                rel.int("temperatureC") ?: sm.int("temperatureC"), rel.int("temperatureMaxC"), rel.lng("powerOnHours") ?: sm.lng("powerOnHours"),
                rel.lng("readErrorsTotal"), rel.lng("writeErrorsTotal"), rel.lng("readErrorsUncorrected"), rel.lng("writeErrorsUncorrected"),
                rel.int("wearPercent"), sm.bool("available") == true, sm.bool("passed"), sm.lng("reallocated"), sm.lng("pending"),
                sm.lng("uncorrectable"), sm.int("percentUsed"), sm.lng("mediaErrors"), sm.int("availableSpare"),
                d.objs("volumes").map { v -> Volume(v.str("letter"), v.str("label"), v.str("fs"), v.lng("sizeBytes"), v.lng("freeBytes")) })
        }
        val ev = st.obj("diskEvents30d")
        val diskEvents = ev?.let { DiskEvents(it.int("badBlock7") ?: 0, it.int("controllerError11") ?: 0, it.int("pagingError51") ?: 0,
            it.int("retried153") ?: 0, it.int("resetStorahci129") ?: 0, it.int("ntfsCorruption55") ?: 0) }
        val gpus = r.objs("gpu").map { Gpu(it.str("name"), it.lng("vramBytes"), it.str("driverVersion"), it.str("driverDate"), it.str("status"),
            it.int("errorCode"), it.str("resolution"), it.int("utilizationPercent"), it.dbl("temperatureC")) }
        val b = r.obj("battery")
        val battery = b?.let { Battery(it.bool("present") == true, it.int("chargePercent"), it.bool("onAc"), it.bool("charging"), it.lng("designCapacityMWh"),
            it.lng("fullChargeCapacityMWh"), it.int("cycleCount"), it.dbl("degradationPercent"), it.str("chemistry"), it.str("source")) }
        val co = r.obj("cooling")
        val cooling = co?.let { cc -> Cooling(cc.objs("thermalZones").mapNotNull { z -> z.dbl("tempC")?.let { (z.str("name") ?: "ACPI") to it } },
            cc.objs("fans").map { Fan(it.str("name"), it.str("status"), it.int("rpm")) },
            cc.objs("sensors").map { Sensor(it.str("type"), it.str("name"), it.dbl("value")) }, cc.str("lhmSource")) }
        val o = r.obj("os")
        val osH = o?.let { x ->
            val up = x.obj("pendingUpdates"); val hf = x.obj("lastHotfix"); val bs = x.obj("bsod"); val bt = x.obj("bootTime"); val ap = x.obj("installedApps")
            OsHealth(
                x.objs("problemDevices").map { ProblemDevice(it.str("name"), it.str("class"), it.int("errorCode") ?: 0, it.str("errorText")) },
                x.int("missingDrivers"), up.int("count"), up.strs("items"), up.str("error"), hf.str("id"), hf.str("date"), x.int("hotfixCount"),
                x.obj("componentStore").str("state"), x.int("criticalEvents30d"), x.int("errorEvents30d"),
                x.objs("topErrorSources").map { (it.str("source") ?: "?") to (it.int("count") ?: 0) }, bs.int("count30d"), bs.int("count90d"),
                bs.objs("last").map { it.str("date") to it.str("code") }, bs.int("minidumps"), x.int("unexpectedShutdowns30d"),
                bt.int("lastMs"), bt.int("avgMs"), ap.int("count"),
                ap.objs("items").mapNotNull { a -> a.str("name")?.let { AppInfo(it, a.str("version"), a.str("publisher")) } },
                x.objs("startup").map { StartupItem(it.str("name"), it.str("command"), it.str("location"), it.str("signature")) },
                x.objs("topProcesses").map { ProcInfo(it.str("name"), it.int("pid"), it.dbl("cpuPercent"), it.int("memoryMB"), it.str("path")) })
        }
        val s = r.obj("security")
        val sec = s?.let { x ->
            val d = x.obj("defender"); val tpm = x.obj("tpm")
            Security(
                x.objs("antivirus").map { AvProduct(it.str("name"), it.bool("enabled"), it.bool("upToDate")) },
                d.bool("available") == true, d.bool("antivirusEnabled"), d.bool("realTime"), d.int("signatureAgeDays"), d.bool("tamperProtected"),
                d.objs("threatsRecent").map { Threat(it.str("name"), it.str("date"), it.bool("actionSuccess")) }, d.int("exclusionsCount"),
                x.objs("firewall").map { (it.str("profile") ?: "?") to (it.bool("enabled") == true) },
                x.objs("bitlocker").map { BitLockerVol(it.str("mount"), it.str("protection"), it.str("status"), it.int("percent")) },
                tpm.bool("present"), tpm.bool("ready"), tpm.str("version"), x.str("secureBoot"), x.bool("uacEnabled"), x.bool("rdpEnabled"),
                x.bool("smb1Enabled"), x.bool("guestEnabled"), x.int("localAdmins"), x.bool("proxyEnabled"),
                x.objs("heuristics").map { Heuristic(it.str("severity") ?: "LOW", it.str("message") ?: "") })
        }
        val adapters = r.obj("network").objs("adapters").map { a ->
            val w = a.obj("wifi")
            NetAdapter(a.str("name"), a.str("description"), a.str("status"), a.lng("linkSpeedBps"), a.str("mac"), a.str("type") ?: "Other",
                a.strs("ipv4"), a.strs("gateway"), a.strs("dns"), a.bool("dhcp"), a.str("dhcpServer"), a.bool("isDroidScanLink") == true,
                w.str("ssid"), w.int("signalPercent"), w.str("radio"), a.bool("gatewayReachable"), a.int("gatewayLatencyMs"))
        }
        val dv = r.obj("devices")
        fun devs(k: String) = dv.objs(k).map { Dev(it.str("name"), it.str("status"), it.int("errorCode") ?: 0) }
        val devices = dv?.let { Devices(devs("cameras"), devs("audioIn"), devs("audioOut"), devs("bluetooth"), it.bool("touch"), devs("keyboards"), devs("pointing")) }
        return Diagnosis(
            r.str("sessionId") ?: "DS-${System.currentTimeMillis()}", r.str("agentVersion"), r.str("collectedAt"), r.bool("elevated") == true,
            r.int("durationSec"), identity, cpu, memory, disks, diskEvents, gpus, battery, cooling, osH, sec, adapters, devices,
            r.objs("notes").map { Note(it.str("section") ?: "", it.str("code") ?: "", it.str("message") ?: "") }
        )
    }
}
