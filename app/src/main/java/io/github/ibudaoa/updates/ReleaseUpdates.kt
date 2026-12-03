package io.github.ibudaoa.updates

import java.io.Closeable
import java.net.Proxy
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Public release metadata only. Never receives account, school, device or location material. */
data class ReleaseRepository private constructor(val url:String,val owner:String,val name:String) {
    val latestReleaseApi: String get() = "https://api.github.com/repos/$owner/$name/releases/latest"
    fun releasePage(version: String): String? =
        if (ReleaseUpdateDecoder.versionParts(version) != null) "$url/releases/tag/v$version" else null
    companion object {
        fun parse(raw:String):ReleaseRepository?=runCatching {
            val uri=URI(raw.trim().removeSuffix("/"))
            require(uri.scheme=="https" && uri.host=="github.com" && uri.port==-1 && uri.userInfo==null && uri.rawQuery==null && uri.rawFragment==null)
            val parts=uri.rawPath.removePrefix("/").split('/')
            require(parts.size==2 && parts.all { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}")) && it !in setOf(".","..") })
            val name=parts[1].removeSuffix(".git");require(name.isNotBlank())
            ReleaseRepository("https://github.com/${parts[0]}/$name",parts[0],name)
        }.getOrNull()
    }
}
enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, CURRENT, FAILED, INTERRUPTED, NOT_CONFIGURED, NO_APK }
data class UpdateSummary(val phase:UpdatePhase=UpdatePhase.IDLE,val version:String?=null) {
    val label:String get()=when(phase) {
        UpdatePhase.IDLE -> "点击检查新版本"
        UpdatePhase.CHECKING -> "正在检查更新…"
        UpdatePhase.AVAILABLE -> "发现新版本 $version"
        UpdatePhase.CURRENT -> "当前已是最新版本"
        UpdatePhase.FAILED -> "检查失败，请稍后重试"
        UpdatePhase.INTERRUPTED -> "检查已暂停，点击重试"
        UpdatePhase.NOT_CONFIGURED -> "更新源尚未配置"
        UpdatePhase.NO_APK -> "暂无可下载的发行版"
    }
}
/** Only an uploaded APK with the expected name and a stable release tag qualifies. */
internal object ReleaseUpdateDecoder {
    const val MAX_BYTES = 131_072
    private val versionPattern = Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")

    fun versionParts(version: String): List<Int>? =
        versionPattern.matchEntire(version)?.groupValues?.drop(1)?.map(String::toInt)

    fun decode(bytes: ByteArray, currentVersion: String): UpdateSummary {
        require(bytes.size in 1..MAX_BYTES)
        val release = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject
        val draft = requireNotNull(release["draft"]?.jsonPrimitive?.booleanOrNull)
        val prerelease = requireNotNull(release["prerelease"]?.jsonPrimitive?.booleanOrNull)
        if (draft || prerelease) return UpdateSummary(UpdatePhase.NO_APK)
        val tag = requireNotNull(release["tag_name"]?.jsonPrimitive?.contentOrNull)
        val version = tag.removePrefix("v")
        val parts = versionParts(version)
        if (version == tag || parts == null) return UpdateSummary(UpdatePhase.NO_APK)
        val assets = release["assets"] as JsonArray
        val hasApk = assets.filterIsInstance<JsonObject>().any { asset ->
            asset["name"]?.jsonPrimitive?.contentOrNull == "ibudaoa-$version.apk" &&
                asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
        }
        if (!hasApk) return UpdateSummary(UpdatePhase.NO_APK)
        val current = requireNotNull(versionParts(currentVersion))
        val difference = parts.indices.firstOrNull { parts[it] != current[it] }
        return if (difference != null && parts[difference] > current[difference]) {
            UpdateSummary(UpdatePhase.AVAILABLE, version)
        } else UpdateSummary(UpdatePhase.CURRENT)
    }
}

/** Public metadata only. Downloads stay in the browser. */
internal class ReleaseUpdateClient(private val factory:(URL)->HttpsURLConnection={it.openConnection(Proxy.NO_PROXY) as HttpsURLConnection}):Closeable {
    private var active:HttpsURLConnection?=null
    private var closed=false

    fun check(repository: ReleaseRepository, currentVersion: String): UpdateSummary {
        if (synchronized(this) { closed }) return UpdateSummary(UpdatePhase.INTERRUPTED)
        val result = runCatching { read(URL(repository.latestReleaseApi), currentVersion) }
        return if (synchronized(this) { closed }) UpdateSummary(UpdatePhase.INTERRUPTED)
        else result.getOrDefault(UpdateSummary(UpdatePhase.FAILED))
    }
    private fun read(url:URL,currentVersion:String):UpdateSummary {
        val connection=synchronized(this) {
            check(!closed && active==null)
            factory(url).also { active=it }
        }
        try {
            connection.instanceFollowRedirects=false;connection.useCaches=false;connection.requestMethod="GET"
            connection.connectTimeout=4_000;connection.readTimeout=4_000
            connection.setRequestProperty("Accept","application/vnd.github+json")
            connection.setRequestProperty("User-Agent","ibudaoa-update-check")
            connection.setRequestProperty("Cache-Control","no-cache")
            val deadline=System.nanoTime()+8_000_000_000L
            val code = connection.responseCode
            if (code == 404) return UpdateSummary(UpdatePhase.NO_APK)
            check(code == 200)
            return connection.inputStream.use { input ->
                val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096)
                while(true) {
                    check(!synchronized(this) { closed } && System.nanoTime()<deadline)
                    val n=input.read(buffer);if(n<0)break
                    require(output.size()+n<=ReleaseUpdateDecoder.MAX_BYTES)
                    output.write(buffer,0,n)
                }
                ReleaseUpdateDecoder.decode(output.toByteArray(),currentVersion)
            }
        } finally { connection.disconnect();synchronized(this) { if(active===connection)active=null } }
    }
    @Synchronized override fun close() { closed=true;active?.disconnect();active=null }
}
