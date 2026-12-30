// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What Android makes of `network_security.xml`, read by its own classes. They are in no public list, and what is asked of
 * them here is what the system asks before each connection of the app.
 */
@RunWith(RobolectricTestRunner::class)
class NetworkSecurityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun Any.call(name: String): Any? =
        javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(this)

    private fun Any.field(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private val source: Any = Class.forName("android.security.net.config.XmlConfigSource")
        .getConstructor(Context::class.java, Int::class.java, android.content.pm.ApplicationInfo::class.java)
        .newInstance(context, R.xml.network_security, context.applicationInfo)

    private fun Any.inClear() = call("isCleartextTrafficPermitted")

    /** The names of the classes that give certificates which count. */
    private fun Any.trusted() = (field("mCertificatesEntryRefs") as List<*>)
        .map { checkNotNull(checkNotNull(it).field("mSource")).javaClass.simpleName }

    @Test
    fun `nothing goes out in clear, and no certificate counts for any host but one`() {
        val all = checkNotNull(source.call("getDefaultConfig"))
        assertEquals(false, all.inClear())
        assertEquals(emptyList<String>(), all.trusted())
    }

    @Test
    fun `for the one host those of the system count and no others`() {
        val (domain, config) = (source.call("getPerDomainConfigs") as Set<*>).single()!!
            .let { it.field("first")!! to it.field("second")!! }
        assertEquals(URI(HttpReleaseSource.ADDRESS).host, domain.field("hostname"))
        assertEquals(false, domain.field("subdomainsIncluded"))
        assertEquals(false, config.inClear())
        assertEquals(listOf("SystemCertificateSource"), config.trusted())
    }
}
