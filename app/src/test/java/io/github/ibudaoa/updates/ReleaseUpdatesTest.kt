package io.github.ibudaoa.updates
import java.io.ByteArrayInputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test

class ReleaseUpdatesTest {
    private val repository=ReleaseRepository.parse("https://github.com/example/ibudaoa")!!
    private fun release(version: String = "1.0.10", asset: String = "ibudaoa-$version.apk",
        state: String = "uploaded", draft: Boolean = false, prerelease: Boolean = false, tag: String = "v$version"
    ) = """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,
        "assets":[{"name":"$asset","state":"$state"}]}""".toByteArray()
    @Test fun `repository only accepts a plain public GitHub project URL`() {
        assertEquals(repository,ReleaseRepository.parse("https://github.com/example/ibudaoa.git/"))
        for(url in listOf("","http://github.com/example/ibudaoa","https://github.com.evil.test/example/ibudaoa",
            "https://user:secret@github.com/example/ibudaoa","https://github.com:443/example/ibudaoa",
            "https://github.com/example/ibudaoa?token=private","https://github.com/example/ibudaoa#fragment",
            "https://github.com/example/ibudaoa/releases","https://github.com/example/%2e%2e"))assertNull(url,ReleaseRepository.parse(url))
    }
    private class Fake(url:URL,private val code:Int,private val bytes:ByteArray):HttpsURLConnection(url) {
        var disconnected=false
        override fun connect() {}
        override fun disconnect() { disconnected=true }
        override fun usingProxy()=false
        override fun getResponseCode()=code
        override fun getInputStream()=ByteArrayInputStream(bytes)
        override fun getCipherSuite()="FAKE"
        override fun getLocalCertificates():Array<java.security.cert.Certificate>?=null
        override fun getServerCertificates():Array<java.security.cert.Certificate> = emptyArray()
    }

    @Test fun `compares stable versions numerically`() {
        assertEquals(UpdateSummary(UpdatePhase.AVAILABLE, "1.0.10"), ReleaseUpdateDecoder.decode(release(), "1.0.9"))
        assertEquals(UpdatePhase.CURRENT, ReleaseUpdateDecoder.decode(release(), "1.0.10").phase)
        assertEquals(UpdatePhase.CURRENT, ReleaseUpdateDecoder.decode(release(), "2.0.0").phase)
        assertEquals("https://github.com/example/ibudaoa/releases/tag/v1.0.10", repository.releasePage("1.0.10"))
        assertNull(repository.releasePage("../other"))
    }

    @Test fun `only a stable release with an uploaded matching APK is available`() {
        for (payload in listOf(release(asset = "installer.exe"), release(asset = "ibudaoa-1.0.9.apk"),
            release(state = "new"), release(draft = true), release(prerelease = true),
            release(tag = "installer-v1"), release(tag = "v1.0.10-rc.1"))) {
            assertEquals(UpdatePhase.NO_APK, ReleaseUpdateDecoder.decode(payload, "1.0.9").phase)
        }
    }

    @Test fun `client requests only public GitHub metadata`() {
        lateinit var connection: Fake
        val client = ReleaseUpdateClient { url ->
            assertEquals("https://api.github.com/repos/example/ibudaoa/releases/latest", url.toString())
            Fake(url, 200, release()).also { connection = it }
        }
        assertEquals(UpdatePhase.AVAILABLE, client.check(repository, "1.0.9").phase)
        assertTrue(connection.disconnected)
        assertEquals("GET", connection.requestMethod)
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        assertNull(connection.getRequestProperty("Authorization"))
        assertNull(connection.getRequestProperty("Cookie"))
    }

    @Test fun `missing release request failures and cancellation have separate outcomes`() {
        assertEquals(UpdatePhase.NO_APK, ReleaseUpdateClient { Fake(it, 404, ByteArray(0)) }.check(repository, "1.0.9").phase)
        for (code in listOf(403, 429, 302, 500)) {
            assertEquals(UpdatePhase.FAILED, ReleaseUpdateClient { Fake(it, code, release()) }.check(repository, "1.0.9").phase)
        }
        for (invalid in listOf("garbage".toByteArray(), ByteArray(ReleaseUpdateDecoder.MAX_BYTES + 1))) {
            assertEquals(UpdatePhase.FAILED, ReleaseUpdateClient { Fake(it, 200, invalid) }.check(repository, "1.0.9").phase)
        }
        val closed = ReleaseUpdateClient { error("unexpected request") }
        closed.close()
        assertEquals(UpdatePhase.INTERRUPTED, closed.check(repository, "1.0.9").phase)
    }
}
