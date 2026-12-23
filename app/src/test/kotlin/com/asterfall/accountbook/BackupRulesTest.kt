package com.asterfall.accountbook

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class BackupRulesTest {
    @Test
    fun accessibilityBindingIsSystemProtectedAndLimitedToPaymentApps() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val manifest = parser.parse(File("src/main/AndroidManifest.xml"))
        val services = manifest.getElementsByTagName("service")
        val service = (0 until services.length).map { services.item(it) as Element }.single {
            it.getAttribute("android:name") == ".feature.capture.BillAccessibilityService"
        }
        assertEquals(
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            service.getAttribute("android:permission")
        )
        val metadata = service.getElementsByTagName("meta-data").item(0) as Element
        assertEquals("@xml/bill_accessibility_service", metadata.getAttribute("android:resource"))
        val config = parser.parse(
            File("src/main/res/xml/bill_accessibility_service.xml")
        ).documentElement
        assertEquals(
            "com.tencent.mm,com.eg.android.AlipayGphone",
            config.getAttribute("android:packageNames")
        )
        assertEquals(
            "typeWindowStateChanged|typeWindowContentChanged",
            config.getAttribute("android:accessibilityEventTypes")
        )
        assertEquals("true", config.getAttribute("android:canRetrieveWindowContent"))
        assertEquals("200", config.getAttribute("android:notificationTimeout"))
        assertEquals("", config.getAttribute("android:canTakeScreenshot"))
        val permissions = manifest.getElementsByTagName("uses-permission")
        val blocked = setOf("INTERNET", "ACCESS_NETWORK_STATE", "READ_SMS", "FOREGROUND_SERVICE")
        for (index in 0 until permissions.length) {
            val permission = permissions.item(index) as Element
            val name = permission.getAttribute("android:name").substringAfterLast('.')
            assertTrue(name !in blocked || permission.getAttribute("tools:node") == "remove")
        }
        assertTrue(File("proguard-rules.pro").readText().contains("BillAccessibilityService"))
    }

    @Test
    fun bothTransportsIncludeOnlyTheLedgerAndItsLocator() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val manifest = parser.parse(File("src/main/AndroidManifest.xml"))
        val app = manifest.getElementsByTagName("application").item(0) as Element
        assertEquals("true", app.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        val rules = parser.parse(File("src/main/res/xml/data_extraction_rules.xml"))
        val expected = setOf(
            "database/ledger.db",
            "database/ledger.db-wal",
            "database/ledger.db-shm",
            "database/ledger.db-journal",
            "file/ledger/active"
        )
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val groups = rules.getElementsByTagName(mode)
            assertEquals(1, groups.length)
            val group = groups.item(0) as Element
            val entries = group.getElementsByTagName("include")
            val paths = (0 until entries.length).map {
                val entry = entries.item(it) as Element
                entry.getAttribute("domain") + "/" + entry.getAttribute("path")
            }
            assertEquals(expected, paths.toSet())
            val privatePaths =
                listOf(
                    "staging",
                    "quarantine",
                    "logs",
                    "recovery",
                    "copies.preferences_pb",
                    "appearance.preferences_pb",
                    "androidx.work.workdb",
                    "WorkManager"
                )
            assertTrue(paths.none { path -> privatePaths.any { it in path } })
            assertEquals(0, group.getElementsByTagName("exclude").length)
        }
    }
}
