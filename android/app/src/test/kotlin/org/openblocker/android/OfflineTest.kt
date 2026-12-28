package org.openblocker.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app promises to never contact a server. Handing other programs' DNS lookups on to the phone's
 * own DNS server needs the INTERNET permission, so Android doesn't enforce that promise; this does.
 */
class OfflineTest {
    private val main = File("src/main")
    private val code = main.walk().filter { it.extension == "kt" || it.extension == "java" }.toList()

    @Test
    fun `only the DNS relay opens connections`() {
        val opensConnections = Regex(
            """\b((?!bindSocket)\w*Socket|\w*SocketChannel|DatagramChannel|URL|URI|HttpClient|WebView|DnsResolver)(\(|\.open\(|\.getInstance\()""" +
                """|openConnection|openStream|getByName|getAllByName|DownloadManager|DevicePolicyManager|AndroidHttpClient|Os\.socket""",
        )
        assertTrue(code.size > 10)
        val found = code.filter { opensConnections.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(listOf("DnsRelay.kt"), found)
    }

    @Test
    fun `no web address is written down anywhere`() {
        val address = Regex("""https?://[^\s"<]+""")
        val allowed = Regex("""http://schemas\.android\.com/.*""") // names of XML namespaces, never opened
        val found = main.walk().filter { it.isFile }
            .flatMap { f -> address.findAll(f.readText()).map { f.name to it.value } }
            .filterNot { allowed.matches(it.second) }
            .toList()
        assertEquals(emptyList<Any>(), found)
    }

    @Test
    fun `asks for no other permissions`() {
        val permissions = Regex("""uses-permission[^>]*android:name="android\.permission\.(\w+)"""")
            .findAll(File(main, "AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(
            setOf(
                "INTERNET",
                "ACCESS_NETWORK_STATE",
                "FOREGROUND_SERVICE",
                "FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
                "RECEIVE_BOOT_COMPLETED",
                "POST_NOTIFICATIONS",
                // To block apps; the user grants both in Android's settings.
                "PACKAGE_USAGE_STATS",
                "SYSTEM_ALERT_WINDOW",
            ),
            permissions,
        )
    }

    @Test
    fun `uses no libraries that could`() {
        val catalog = File("../gradle/libs.versions.toml").readText()
        val names = Regex("""(?m)^([\w-]+) = \{ module = "([^":]+):""").findAll(catalog).associate { it.groupValues[1].replace('-', '.') to it.groupValues[2] }
        val used = Regex("""(?m)^\s+(?:implementation|api|runtimeOnly|debugImplementation|releaseImplementation)\((.+)\)""")
            .findAll(File("build.gradle.kts").readText())
            .map { it.groupValues[1].removePrefix("platform(").removeSuffix(")") }
            .toList()
        assertTrue(used.isNotEmpty())
        for (library in used) {
            val group = names[library.removePrefix("libs.")]
            assertTrue("$library ($group) isn't from AndroidX", group?.startsWith("androidx.") == true)
        }
    }

    @Test
    fun `keeps its data out of backups`() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue("android:allowBackup=\"false\"" in manifest)
        val rules = File(main, "res/xml/data_extraction_rules.xml").readText()
        for (way in listOf("cloud-backup", "device-transfer")) {
            assertTrue(way, Regex("""<$way>\s*<exclude domain="root" />\s*</$way>""").containsMatchIn(rules))
        }
    }
}
