package io.github.ibudaoa.diagnostics

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import io.github.ibudaoa.AppState
import io.github.ibudaoa.BuildConfig
import io.github.ibudaoa.running.DiagnosticMode
import java.io.File
import java.io.FileNotFoundException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal object FeedbackLog {
    private const val LIMIT = 500
    private val planStages = setOf(
        "ACCOUNT_READ", "CONFIG_COMPATIBILITY", "CONFIG_STORAGE",
        "ROAD_SNAPSHOT", "CONFIG_PUBLICATION", "ROUTE",
    ) + io.github.ibudaoa.preview.RouteFailureStage.entries.map { it.name }
    private val format = Json { prettyPrint = true }

    enum class MapStatus { LOADING, LOADED, TIMED_OUT, INITIALIZATION_FAILED }

    private fun file(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "feedback-events.json"))

    private fun read(file: AtomicFile): JsonArray = try {
        Json.parseToJsonElement(file.readFully().decodeToString()) as? JsonArray ?: JsonArray(emptyList())
    } catch (_: FileNotFoundException) {
        JsonArray(emptyList())
    } catch (_: SerializationException) {
        JsonArray(emptyList())
    }

    @Synchronized
    private fun append(context: Context, kind: String, details: JsonObject) {
        if (!DiagnosticMode.enabled(context)) return
        val file = file(context)
        val events = read(file)
        if (events.lastOrNull { (it as? JsonObject)?.get("kind") == JsonPrimitive(kind) }
                ?.jsonObject?.get("details") == details) return
        val event = buildJsonObject {
            put("kind", kind)
            put("time_ms", System.currentTimeMillis())
            put("details", details)
        }
        val output = file.startWrite()
        try {
            output.write(JsonArray(events.takeLast(LIMIT - 1) + event).toString().encodeToByteArray())
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    fun recordMap(context: Context, status: MapStatus) =
        append(context, "map", buildJsonObject { put("status", status.name) })

    fun recordState(context: Context, snapshot: JsonObject) = append(context, "state", snapshot)

    @Synchronized
    fun clear(context: Context) = file(context).delete()

    @Synchronized
    fun encode(context: Context, snapshot: JsonObject): String {
        check(DiagnosticMode.enabled(context))
        return format.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("format", "ibudaoa-feedback-v1")
            put("app_version", BuildConfig.VERSION_NAME)
            put("app_version_code", BuildConfig.VERSION_CODE)
            put("android_api", Build.VERSION.SDK_INT)
            put("exported_at_ms", System.currentTimeMillis())
            put("current_state", snapshot)
            put("events", read(file(context)))
        })
    }

    fun snapshot(state: AppState) = buildJsonObject {
        put("capture_phase", state.capture.phase.name)
        put("capture_problem", state.capture.problem.name)
        put("account_phase", state.accountSession.phase.name)
        state.accountSession.end?.let { put("account_end", it.name) }
        put("account_refresh", state.accountSession.refreshOutcome.name)
        put("school_config_available", state.config != null)
        put("map_key_status", state.mapKeyStatus.name)
        put("map_consent", state.mapConsent)
        state.locationDiagnostics?.let {
            put("location_status", it.status.name)
            it.lastSdkCode?.let { code -> put("location_sdk_code", code) }
        }
        state.roadReport?.let {
            put("road_phase", it.phase.name)
            put("road_candidate_count", it.candidateCount)
            put("road_links_reviewed", it.links.size)
            put("road_links_planned", it.plannedLinks)
            put("road_link_failures", buildJsonObject {
                it.links.mapNotNull { link -> link.failure }.groupingBy { failure -> failure }.eachCount()
                    .forEach { (failure, count) -> put(failure.name, count) }
            })
        }
        put("preparation_failed", state.preparationError != null)
        put("plan_phase", state.runningPlanSummary.phase.name)
        state.runningPlanSummary.problem?.let { put("plan_problem", it.name) }
        state.runningPlanSummary.failureStage?.takeIf { it in planStages }?.let { put("plan_failure_stage", it) }
        state.runningPlanSummary.routeCandidateCount?.let { put("plan_route_candidates", it) }
        put("run_phase", state.automaticRun.phase.name)
        put("run_verification", state.automaticRun.verification.name)
        put("run_restoring", state.automaticRestoring)
        put("run_recovery_issue", state.automaticRecoveryIssue != null)
    }
}
