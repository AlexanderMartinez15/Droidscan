package com.droidscan

import com.droidscan.data.DiagnosisParser
import com.droidscan.data.EquipmentKey
import com.droidscan.tests.PhysicalTests
import com.droidscan.tests.TestStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EquipmentTest {
    private fun fixture() = JSONObject(javaClass.classLoader!!.getResource("payload_laptop.json")!!.readText())

    @Test fun serialIsPreferredKey() {
        assertEquals("SN:FIXTURE-SN", EquipmentKey.of(DiagnosisParser.parse(fixture()).identity))
    }

    @Test fun genericSerialFallsBackToUuidThenHost() {
        val o = fixture(); o.getJSONObject("identity").put("serial", "To be filled by O.E.M.").put("uuid", "4C4C4544-0042-3510-8051-B4C04F4B4E32")
        assertEquals("UUID:4C4C4544-0042-3510-8051-B4C04F4B4E32", EquipmentKey.of(DiagnosisParser.parse(o).identity))
        o.getJSONObject("identity").put("uuid", "03000200-0400-0500-0006-000700080009")
        assertTrue(EquipmentKey.of(DiagnosisParser.parse(o).identity).startsWith("PC:"))
    }

    @Test fun folderNameIsSafe() {
        assertEquals("HP_Pavilion_15_5CD123", EquipmentKey.folderName("HP", "Pavilion 15/", "5CD123", "SN:5CD123"))
    }

    @Test fun slowSsdFails() {
        val d = JSONObject().put("disks", JSONArray().put(JSONObject().put("model", "X").put("mediaType", "SSD").put("busType", "SATA")
            .put("avgMBs", 90.0).put("minMBs", 80.0).put("latencyAvgMs", 0.3).put("error", JSONObject.NULL)))
        assertEquals(TestStatus.FAIL, PhysicalTests.suggest("disk_speed", d, true, null).first)
    }

    @Test fun healthyNvmePasses() {
        val d = JSONObject().put("disks", JSONArray().put(JSONObject().put("model", "X").put("mediaType", "SSD").put("busType", "NVMe")
            .put("avgMBs", 2500.0).put("minMBs", 2100.0).put("latencyAvgMs", 0.1).put("error", JSONObject.NULL)))
        assertEquals(TestStatus.PASS, PhysicalTests.suggest("disk_speed", d, true, null).first)
    }

    @Test fun batterySuddenDropFails() {
        val d = JSONObject().put("batteryPresent", true).put("unplugged", true).put("estFullRuntimeMin", 200.0).put("suddenDrops", 1).put("chargeReconnected", true)
        assertEquals(TestStatus.FAIL, PhysicalTests.suggest("battery_runtime", d, true, null).first)
    }
}
