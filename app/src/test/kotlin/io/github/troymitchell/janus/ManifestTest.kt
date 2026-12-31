// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** The manifests as they go into the packages, with everything that a library has added. */
class ManifestTest {
    private val ids = mapOf(
        "debug" to "io.github.troymitchell.janus.debug",
        "release" to "io.github.troymitchell.janus",
    )
    private val variants = ids.keys

    private fun file(property: String) = File(requireNotNull(System.getProperty(property)))

    private fun manifest(variant: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file("manifest.$variant")).documentElement
    }

    private fun Element.all(tag: String): List<Element> =
        getElementsByTagName(tag).let { list -> List(list.length) { list.item(it) as Element } }

    private fun Element.android(name: String) = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    @Test
    fun `these are all permissions, and the only one for the network is to ask it`() {
        val listed = file("permissions").readLines().filterNot { it.isBlank() || it.startsWith("#") }
        // It looks into one list, and neither at the phone's networks nor for something to install
        val never = Regex(".*(_NETWORK_|_WIFI_|INSTALL|UPDATE_PACKAGES|DOWNLOAD).*")
        assertEquals(emptyList<String>(), listed.filter(never::matches))
        for (variant in variants) {
            val manifest = manifest(variant)
            val asked = listOf("uses-permission", "uses-permission-sdk-23").flatMap { manifest.all(it) }
            val expected = listed.map { it.replace("\${applicationId}", ids.getValue(variant)) }.toSet()
            assertEquals(variant, expected, asked.map { it.android("name") }.toSet())
        }
    }

    /** What is in the file is tested where it is, in platform:updates. */
    @Test
    fun `the rules for the network are those of the module that asks it`() {
        for (variant in variants) {
            val application = manifest(variant).all("application").single()
            assertEquals("@xml/network_security", application.android("networkSecurityConfig"))
            assertEquals("", application.android("usesCleartextTraffic"))
        }
    }

    @Test
    fun `both can be on one phone`() {
        val (debug, release) = variants.map { variant ->
            val manifest = manifest(variant)
            assertEquals(ids[variant], manifest.getAttribute("package"))
            val doors = manifest.all("provider").flatMap { it.android("authorities").split(';') }
            // Two apps cannot both have one of these
            doors + manifest.all("permission").map { it.android("name") }
        }
        assertEquals(emptySet<String>(), debug.intersect(release.toSet()))
    }

    @Test
    fun `a release updates every build before it`() {
        val said = Regex("""(\d+)\.(\d+)\.(\d+)(-.+)?""")
        for (variant in variants) {
            val name = manifest(variant).android("versionName")
            val (major, minor, patch, commit) = requireNotNull(said.matchEntire(name)) { name }.destructured
            val last = if (commit.isEmpty()) 9 else 0
            val code = "$major${minor.padStart(3, '0')}${patch.padStart(3, '0')}$last".toInt()
            assertEquals(name, "$code", manifest(variant).android("versionCode"))
        }
    }

    @Test
    fun `to look for a watch says nothing about a place`() {
        for (variant in variants) {
            val scan = manifest(variant).all("uses-permission").single { it.android("name").endsWith("BLUETOOTH_SCAN") }
            assertEquals("neverForLocation", scan.android("usesPermissionFlags"))
        }
    }

    @Test
    fun `other apps can start the activity and nothing else`() {
        val kinds = listOf("activity", "service", "receiver", "provider")
        val exported = manifest("release").let { manifest -> kinds.flatMap { manifest.all(it) } }
            .filter { it.android("exported") == "true" && it.android("permission").isEmpty() }
        assertEquals(listOf("io.github.troymitchell.janus.MainActivity"), exported.map { it.android("name") })
    }

    /** Else Android puts a second one on top of one that the notification has opened. */
    @Test
    fun `the icon leads back to the page that is open, whatever has opened it`() {
        for (variant in variants) {
            val main = manifest(variant).all("activity")
                .single { it.android("name") == "io.github.troymitchell.janus.MainActivity" }
            assertEquals(variant, "singleTop", main.android("launchMode"))
        }
    }

    @Test
    fun `the access to music is a door for the system alone, and wants no notification`() {
        for (variant in variants) {
            val listener = manifest(variant).all("service").single { service ->
                service.all("action").any { it.android("name") == LISTENER }
            }
            assertEquals("false", listener.android("exported"))
            assertEquals("not before a watch takes music", "false", listener.android("enabled"))
            assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", listener.android("permission"))
            val said = listener.all("meta-data").associate { it.android("name") to it.android("value") }
            assertEquals("", said["$FILTERS.default_filter_types"])
            // All that Android has, so that nobody can turn one of them on
            assertEquals(
                setOf("conversations", "alerting", "silent", "ongoing"),
                said.getValue("$FILTERS.disabled_filter_types").split('|').toSet(),
            )
        }
    }

    @Test
    fun `nothing leaves with a backup`() {
        for (variant in variants) {
            val application = manifest(variant).all("application").single()
            assertEquals("false", application.android("allowBackup"))
            assertEquals("@xml/data_extraction", application.android("dataExtractionRules"))
        }
    }

    @Test
    fun `the way for scripts is only in a debug build, and only for adb`() {
        fun door(variant: String) = manifest(variant).all("provider")
            .filter { it.android("name") == "io.github.troymitchell.janus.DebugProvider" }
            .map { it.android("permission") }
        assertEquals(listOf("android.permission.DUMP"), door("debug"))
        assertEquals(emptyList<String>(), door("release"))
    }

    private companion object {
        const val LISTENER = "android.service.notification.NotificationListenerService"
        const val FILTERS = "android.service.notification"
    }
}
