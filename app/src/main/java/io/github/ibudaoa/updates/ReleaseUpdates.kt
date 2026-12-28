package io.github.ibudaoa.updates

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.Proxy
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class UpdateSource(val label: String, val host: String, val apiBase: String, val accept: String) {
    GITCODE("GitCode（国内）", "gitcode.com", "https://api.gitcode.com/api/v5", "application/json"),
    GITHUB("GitHub", "github.com", "https://api.github.com", "application/vnd.github+json");

    companion object {
        fun fromPreference(name: String?): UpdateSource = entries.firstOrNull { it.name == name } ?: GITCODE
    }
}

/** Public release metadata only. Never receives account, school, device or location material. */
@ConsistentCopyVisibility
data class ReleaseRepository private constructor(val url: String, val owner: String, val name: String) {
    private fun projectPath(source: UpdateSource): String = when (source) {
        UpdateSource.GITCODE -> "gcw_EtU4bdEe/ibudaoa"
        UpdateSource.GITHUB -> "$owner/$name"
    }

    fun releaseApi(source: UpdateSource, path: String) = "${source.apiBase}/repos/${projectPath(source)}/releases/$path"

    fun downloadUrl(source: UpdateSource, version: String): String =
        "https://${source.host}/${projectPath(source)}/releases/download/v$version/${apkName(version)}"

    companion object {
        fun parse(raw: String): ReleaseRepository? = runCatching {
            val uri = URI(raw.trim().removeSuffix("/"))
            require(uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 &&
                uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null)
            val parts = uri.rawPath.removePrefix("/").split('/')
            require(parts.size == 2 && parts.all { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}")) })
            val name = parts[1].removeSuffix(".git")
            require(name.isNotBlank())
            ReleaseRepository("https://github.com/${parts[0]}/$name", parts[0], name)
        }.getOrNull()
    }
}

enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, CURRENT, FAILED, INTERRUPTED, NOT_CONFIGURED, NO_APK }

data class UpdateSummary(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val version: String? = null,
    val source: UpdateSource? = null,
    val notes: String? = null,
) {
    val label: String get() = when (phase) {
        UpdatePhase.IDLE -> "点击检查新版本"
        UpdatePhase.CHECKING -> "正在检查更新…"
        UpdatePhase.AVAILABLE -> "发现新版本 v$version"
        UpdatePhase.CURRENT -> "当前已是最新版本"
        UpdatePhase.FAILED -> "检查失败，请稍后重试"
        UpdatePhase.INTERRUPTED -> "检查已暂停，点击重试"
        UpdatePhase.NOT_CONFIGURED -> "更新源尚未配置"
        UpdatePhase.NO_APK -> "暂无可下载的发行版"
    }
}

internal fun selectAutomaticUpdate(results: List<UpdateSummary>, preferred: UpdateSource): UpdateSummary {
    val available = results.filter { it.phase == UpdatePhase.AVAILABLE && it.version != null }
    val newest = available.sortedByDescending { it.source == preferred }.reduceOrNull { best, result ->
        if (ReleaseUpdateDecoder.isNewer(requireNotNull(result.version), requireNotNull(best.version))) result else best
    }
    if (newest != null) {
        val notes = available.firstOrNull {
            it.version == newest.version && it.source == UpdateSource.GITCODE && it.notes != null
        }?.notes ?: available.firstOrNull { it.version == newest.version && it.notes != null }?.notes
        return newest.copy(notes = notes)
    }
    return when {
        results.any { it.phase == UpdatePhase.FAILED || it.phase == UpdatePhase.INTERRUPTED } ->
            UpdateSummary(UpdatePhase.FAILED)
        results.any { it.phase == UpdatePhase.CURRENT } -> UpdateSummary(UpdatePhase.CURRENT)
        else -> UpdateSummary(UpdatePhase.NO_APK)
    }
}

internal data class UpdateDownload(val phase: UpdatePhase, val url: String? = null)

private fun apkName(version: String) = "ibudaoa-$version.apk"

internal object ReleaseUpdateDecoder {
    const val MAX_BYTES = 131_072
    private val versionPattern = Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")

    fun versionParts(version: String): List<Int>? =
        versionPattern.matchEntire(version)?.groupValues?.drop(1)?.map(String::toInt)

    fun isNewer(candidate: String, installed: String): Boolean {
        val parts = requireNotNull(versionParts(candidate))
        val current = requireNotNull(versionParts(installed))
        val difference = parts.indices.firstOrNull { parts[it] != current[it] } ?: return false
        return parts[difference] > current[difference]
    }

    fun stableVersion(release: JsonObject, source: UpdateSource): String? {
        val draft = release["draft"]?.jsonPrimitive?.booleanOrNull
        if (source == UpdateSource.GITHUB) requireNotNull(draft)
        val prerelease = requireNotNull(release["prerelease"]?.jsonPrimitive?.booleanOrNull)
        if (draft == true || prerelease) return null
        val tag = requireNotNull(release["tag_name"]?.jsonPrimitive?.contentOrNull)
        val version = tag.removePrefix("v")
        return version.takeIf { it != tag && versionParts(it) != null }
    }

    fun hasApk(assets: JsonArray, source: UpdateSource, version: String): Boolean =
        assets.filterIsInstance<JsonObject>().any { asset ->
            asset["name"]?.jsonPrimitive?.contentOrNull == apkName(version) &&
                when (source) {
                    UpdateSource.GITCODE -> asset["type"]?.jsonPrimitive?.contentOrNull == "attach"
                    UpdateSource.GITHUB -> asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
                }
        }
}

/** Public metadata only. Downloads stay in the browser. */
internal class ReleaseUpdateClient(
    private val factory: (URL) -> HttpsURLConnection = { it.openConnection(Proxy.NO_PROXY) as HttpsURLConnection },
) : Closeable {
    private var active: HttpsURLConnection? = null
    private var closed = false

    fun check(repository: ReleaseRepository, source: UpdateSource, currentVersion: String): UpdateSummary {
        val result = runCatching {
            val release = findRelease(repository, source, null) ?: return@runCatching UpdateSummary(UpdatePhase.NO_APK)
            if (ReleaseUpdateDecoder.isNewer(release.version, currentVersion))
                UpdateSummary(UpdatePhase.AVAILABLE, release.version, notes = release.notes)
            else UpdateSummary(UpdatePhase.CURRENT)
        }
        return when {
            synchronized(this) { closed } -> UpdateSummary(UpdatePhase.INTERRUPTED)
            else -> result.getOrDefault(UpdateSummary(UpdatePhase.FAILED))
        }.copy(source = source)
    }

    fun resolveDownload(repository: ReleaseRepository, source: UpdateSource, version: String): UpdateDownload {
        if (ReleaseUpdateDecoder.versionParts(version) == null) return UpdateDownload(UpdatePhase.NO_APK)
        val result = runCatching { findRelease(repository, source, version) }
        return when {
            synchronized(this) { closed } -> UpdateDownload(UpdatePhase.INTERRUPTED)
            result.isFailure -> UpdateDownload(UpdatePhase.FAILED)
            result.getOrNull()?.version == version -> UpdateDownload(UpdatePhase.AVAILABLE, repository.downloadUrl(source, version))
            else -> UpdateDownload(UpdatePhase.NO_APK)
        }
    }

    private data class Release(val version: String, val notes: String?)

    private fun findRelease(repository: ReleaseRepository, source: UpdateSource, exactVersion: String?): Release? {
        val path = exactVersion?.let { "tags/v$it" } ?: "latest"
        val release = (read(repository.releaseApi(source, path), source) ?: return null) as JsonObject
        val version = ReleaseUpdateDecoder.stableVersion(release, source) ?: return null
        if (exactVersion != null && version != exactVersion) return null
        val assets = release["assets"] as JsonArray
        if (!ReleaseUpdateDecoder.hasApk(assets, source, version)) return null
        val notes = (release["body"] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.lineSequence()?.filterNot { line ->
                line.trimStart().startsWith("下载 ") && ".apk" in line && "校验文件" in line && ".sha256" in line
            }?.joinToString("\n")?.trim()?.takeIf { it.isNotEmpty() }
        return Release(version, notes)
    }

    private fun read(url: String, source: UpdateSource): JsonElement? {
        val connection = synchronized(this) {
            check(!closed && active == null)
            factory(URL(url)).also { active = it }
        }
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            connection.setRequestProperty("Accept", source.accept)
            connection.setRequestProperty("User-Agent", "ibudaoa-update-check")
            connection.setRequestProperty("Cache-Control", "no-cache")
            val deadline = System.nanoTime() + 8_000_000_000L
            val code = connection.responseCode
            if (code == 404) return null
            check(code == 200)
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    check(!synchronized(this) { closed } && System.nanoTime() < deadline)
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= ReleaseUpdateDecoder.MAX_BYTES)
                    output.write(buffer, 0, count)
                }
                Json.parseToJsonElement(output.toString(Charsets.UTF_8.name()))
            }
        } finally {
            connection.disconnect()
            synchronized(this) { if (active === connection) active = null }
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        active?.disconnect()
        active = null
    }
}
