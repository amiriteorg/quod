package app.quod.games.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The session token must never be in a backup or a device transfer: both rule files exclude its folder. */
class BackupRulesTest {
    private fun excludes(file: String, section: String?): List<Pair<String, String>> {
        val path = File("src/main/res/xml/$file")
        assertTrue("missing ${path.absolutePath}", path.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path)
        val root = if (section == null) doc.documentElement else doc.getElementsByTagName(section).item(0) as Element
        val nodes = root.getElementsByTagName("exclude")
        return (0 until nodes.length).map { (nodes.item(it) as Element).let { e -> e.getAttribute("domain") to e.getAttribute("path") } }
    }

    private val tokenFolder: String = SessionTokenStore.file(File("/files")).parentFile!!.name + "/"

    @Test fun androidElevenAndEarlierExcludeTheSession() {
        assertEquals(listOf("file" to tokenFolder), excludes("backup_rules.xml", null))
    }

    @Test fun cloudBackupAndDeviceTransferExcludeTheSession() {
        assertEquals(listOf("file" to tokenFolder), excludes("data_extraction_rules.xml", "cloud-backup"))
        assertEquals(listOf("file" to tokenFolder), excludes("data_extraction_rules.xml", "device-transfer"))
    }

    @Test fun releaseRefusesCleartextAndDebugAllowsOnlyLocalHosts() {
        val release = File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(release.contains("cleartextTrafficPermitted=\"false\""))
        assertTrue(!release.contains("cleartextTrafficPermitted=\"true\""))
        val debug = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/debug/res/xml/network_security_config.xml"))
        val domains = debug.getElementsByTagName("domain")
        assertEquals(setOf("10.0.2.2", "localhost", "127.0.0.1"), (0 until domains.length).map { domains.item(it).textContent.trim() }.toSet())
    }
}
