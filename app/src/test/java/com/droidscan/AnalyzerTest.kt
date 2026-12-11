package com.droidscan

import com.droidscan.analysis.Analyzer
import com.droidscan.analysis.Cat
import com.droidscan.analysis.Severity
import com.droidscan.data.DiagnosisParser
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.tests.PhysicalTests
import com.droidscan.tests.TestStatus
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Pruebas de lógica con un payload de PRUEBA (fixture), no con datos de un equipo real. */
class AnalyzerTest {
    private fun fixture() = javaClass.classLoader!!.getResource("payload_laptop.json")!!.readText()

    @Test fun parsesSingleObjectAsList() {
        val d = DiagnosisParser.parse(fixture())
        assertEquals(1, d.memory!!.modules.size)          // PowerShell serializó un solo módulo como objeto
        assertEquals("DS-TEST-0001", d.sessionId)
        assertTrue(d.hasBattery)
    }

    @Test fun criticalStorageIsFlaggedRegardlessOfScore() {
        val a = Analyzer(Lang.ES).analyze(DiagnosisParser.parse(fixture()))
        assertTrue(a.critical.any { it.cat == Cat.STORAGE })
        assertTrue(a.cat(Cat.STORAGE).score!! <= 10)
    }

    @Test fun missingTemperatureDoesNotPenalize() {
        val a = Analyzer(Lang.EN).analyze(DiagnosisParser.parse(fixture()))
        assertEquals(100, a.cat(Cat.CPU).score)            // temperatura null -> sin penalización
        assertTrue(a.cat(Cat.CPU).coverage < 1.0)           // ...pero menos cobertura
    }

    @Test fun desktopRedistributesBatteryWeight() {
        val o = JSONObject(fixture()); o.put("battery", JSONObject().put("present", false))
        val a = Analyzer(Lang.ES).analyze(DiagnosisParser.parse(o))
        assertFalse(a.cat(Cat.BATTERY).applicable)
        assertEquals(100.0, a.categories.sumOf { it.effectiveWeight }, 0.01)
        assertEquals(25.0 / 90.0 * 100, a.cat(Cat.STORAGE).effectiveWeight, 0.01)
    }

    @Test fun degradedBatteryScored() {
        val a = Analyzer(Lang.ES).analyze(DiagnosisParser.parse(fixture()))
        assertEquals(20, a.cat(Cat.BATTERY).score)
        assertTrue(a.findings.any { it.cat == Cat.BATTERY && it.severity == Severity.HIGH })
    }

    @Test fun physicalTestsAffectPeripherals() {
        val d = DiagnosisParser.parse(fixture())
        val t = listOf(TestResultEntity(d.sessionId, "keyboard", TestStatus.FAIL.name, "", "{}", 0), TestResultEntity(d.sessionId, "mouse", TestStatus.PASS.name, "", "{}", 0))
        assertEquals(50, Analyzer(Lang.ES).analyze(d, t).cat(Cat.PERIPHERALS).score)
    }

    @Test fun chargerSuggestion() {
        val (s, _) = PhysicalTests.suggest("charger", JSONObject().put("batteryPresent", true).put("sawAc", false).put("sawBattery", true), true, null)
        assertEquals(TestStatus.FAIL, s)
        assertTrue(PhysicalTests.notApplicable("touch", DiagnosisParser.parse(fixture())))
    }

    @Test fun restrictedCommandMapsToRestricted() {
        val (s, _) = PhysicalTests.suggest("sfc", null, false, "RESTRICTED: requiere administrador")
        assertEquals(TestStatus.RESTRICTED, s)
    }
}
