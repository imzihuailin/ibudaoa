package io.github.ibudaoa.updates
import java.io.ByteArrayInputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test

class ReleaseUpdatesTest {
    private val repository=ReleaseRepository.parse("https://github.com/example/ibudaoa")!!
    private val github = UpdateSource.GITHUB
    private val gitcode = UpdateSource.GITCODE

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
        assertEquals(UpdateSummary(UpdatePhase.AVAILABLE, "1.0.10", github), githubCheck(release()))
        assertEquals(UpdatePhase.CURRENT, githubCheck(release(), "1.0.10").phase)
        assertEquals(UpdatePhase.CURRENT, githubCheck(release(), "2.0.0").phase)
    }

    @Test fun `only a stable release with an uploaded matching APK is available`() {
        for (payload in listOf(release(asset = "installer.exe"), release(asset = "ibudaoa-1.0.9.apk"),
            release(state = "new"), release(draft = true), release(prerelease = true),
            release(tag = "installer-v1"), release(tag = "v1.0.10-rc.1"))) {
            assertEquals(UpdatePhase.NO_APK, githubCheck(payload).phase)
        }
    }

    private fun githubCheck(payload: ByteArray, installed: String = "1.0.9") =
        ReleaseUpdateClient { Fake(it, 200, payload) }.use { it.check(repository, github, installed) }

    @Test fun `client requests only public GitHub metadata`() {
        lateinit var connection: Fake
        val client = ReleaseUpdateClient { url ->
            assertEquals("https://api.github.com/repos/example/ibudaoa/releases/latest", url.toString())
            Fake(url, 200, release()).also { connection = it }
        }
        assertEquals(UpdatePhase.AVAILABLE, client.check(repository, github, "1.0.9").phase)
        assertTrue(connection.disconnected)
        assertEquals("GET", connection.requestMethod)
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        assertNull(connection.getRequestProperty("Authorization"))
        assertNull(connection.getRequestProperty("Cookie"))
    }

    @Test fun `missing release request failures and cancellation have separate outcomes`() {
        assertEquals(UpdatePhase.NO_APK, ReleaseUpdateClient { Fake(it, 404, ByteArray(0)) }.check(repository, github, "1.0.9").phase)
        for (code in listOf(403, 429, 302, 500)) {
            assertEquals(UpdatePhase.FAILED, ReleaseUpdateClient { Fake(it, code, release()) }.check(repository, github, "1.0.9").phase)
        }
        for (invalid in listOf("garbage".toByteArray(), ByteArray(ReleaseUpdateDecoder.MAX_BYTES + 1))) {
            assertEquals(UpdatePhase.FAILED, ReleaseUpdateClient { Fake(it, 200, invalid) }.check(repository, github, "1.0.9").phase)
        }
        val closed = ReleaseUpdateClient { error("unexpected request") }
        closed.close()
        assertEquals(UpdatePhase.INTERRUPTED, closed.check(repository, github, "1.0.9").phase)
    }

    private fun gitcodeRelease(type: String = "attach", prerelease: Boolean = false, version: String = "1.0.10") =
        """{"tag_name":"v$version","prerelease":$prerelease,
            "assets":[{"name":"ibudaoa-$version.apk","type":"$type"}]}""".toByteArray()

    @Test fun `GitCode replaces the old default and preserves GitHub preference`() {
        assertEquals(gitcode, UpdateSource.fromPreference(null))
        assertEquals(gitcode, UpdateSource.fromPreference("GITEE"))
        assertEquals(gitcode, UpdateSource.fromPreference("GITCODE"))
        assertEquals(github, UpdateSource.fromPreference("GITHUB"))
    }

    @Test fun `GitCode checks the mirror and requires a stable release with an APK attachment`() {
        fun check(payload: ByteArray) = ReleaseUpdateClient { url ->
            assertEquals("https://api.gitcode.com/api/v5/repos/gcw_EtU4bdEe/ibudaoa/releases/latest", url.toString())
            Fake(url, 200, payload)
        }.use { it.check(repository, gitcode, "1.0.9") }

        assertEquals(UpdateSummary(UpdatePhase.AVAILABLE, "1.0.10", gitcode), check(gitcodeRelease()))
        assertEquals(UpdatePhase.NO_APK, check(gitcodeRelease(type = "source")).phase)
        assertEquals(UpdatePhase.NO_APK, check(gitcodeRelease(prerelease = true)).phase)
    }

    @Test fun `download checks the exact tag and matching APK at the selected source`() {
        val githubClient = ReleaseUpdateClient { url ->
            assertEquals("https://api.github.com/repos/example/ibudaoa/releases/tags/v1.0.10", url.toString())
            Fake(url, 200, release())
        }
        assertEquals(
            UpdateDownload(UpdatePhase.AVAILABLE, "https://github.com/example/ibudaoa/releases/download/v1.0.10/ibudaoa-1.0.10.apk"),
            githubClient.resolveDownload(repository, github, "1.0.10"),
        )

        val gitcodeClient = ReleaseUpdateClient { url ->
            assertEquals("https://api.gitcode.com/api/v5/repos/gcw_EtU4bdEe/ibudaoa/releases/tags/v1.0.10", url.toString())
            Fake(url, 200, gitcodeRelease())
        }
        assertEquals(
            UpdateDownload(UpdatePhase.AVAILABLE, "https://gitcode.com/gcw_EtU4bdEe/ibudaoa/releases/download/v1.0.10/ibudaoa-1.0.10.apk"),
            gitcodeClient.resolveDownload(repository, gitcode, "1.0.10"),
        )
    }

    @Test fun `download stays unavailable while the mirror has the wrong tag or lacks the APK`() {
        val wrongTag = ReleaseUpdateClient { Fake(it, 200, release(version = "1.0.11")) }
        assertEquals(UpdateDownload(UpdatePhase.NO_APK), wrongTag.resolveDownload(repository, github, "1.0.10"))
        val wrongMirrorTag = ReleaseUpdateClient { Fake(it, 200, gitcodeRelease(version = "1.0.11")) }
        assertEquals(UpdateDownload(UpdatePhase.NO_APK), wrongMirrorTag.resolveDownload(repository, gitcode, "1.0.10"))
        val incompleteMirror = ReleaseUpdateClient { Fake(it, 200, gitcodeRelease(type = "source")) }
        assertEquals(UpdateDownload(UpdatePhase.NO_APK), incompleteMirror.resolveDownload(repository, gitcode, "1.0.10"))
        val offline = ReleaseUpdateClient { Fake(it, 500, ByteArray(0)) }
        assertEquals(UpdateDownload(UpdatePhase.FAILED), offline.resolveDownload(repository, gitcode, "1.0.10"))
    }
}
