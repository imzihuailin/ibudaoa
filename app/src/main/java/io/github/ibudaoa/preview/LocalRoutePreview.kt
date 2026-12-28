package io.github.ibudaoa.preview

import io.github.ibudaoa.diagnostics.DiagnosticConfig
import io.github.ibudaoa.diagnostics.StageVerification
import io.github.ibudaoa.domain.*
import io.github.ibudaoa.maps.DisplayFix
import io.github.ibudaoa.maps.ForegroundFixGate
import io.github.ibudaoa.roads.*
import java.time.Instant
import java.time.ZoneId

enum class PreviewProblem(val label: String) {
    LOCATION_REQUIRED("请等待新鲜、准确的前台定位"), CONTEXT_CHANGED("配置或道路已变化，请重新预览"),
    RULES_UNAVAILABLE("当前规则尚未就绪或不在适用时段"), FACE_UNSUPPORTED("当前核验要求尚未适配"),
    POINT_SELECTION("当前无法按规则拟定点位"), ORIGIN_ACCESS_UNAVAILABLE("当前位置暂不能接入已有道路，请检查位置与道路距离"),
    SEARCH_LIMIT("路线规划未完成，请重试"),
    POSITION_CHANGED("位置已变化，请重新核对起点连接"), ROUTE_UNAVAILABLE("当前道路尚不能生成满足要求的完整草稿"),
}
enum class PreviewPhase { REVIEW_ORIGIN, DRAFT, BLOCKED }

/** Private process memory only. Neither a platform assignment nor a running session. */
data class LocalRoutePreview internal constructor(
    val proposal: OriginRoadProposal,
    val points: PointSelectionCache,
    val graphIdentity: String,
    val route: FixedPointRoute? = null,
    val routeProblem: RoutePlanProblem? = null,
)

data class LocalPreviewSummary(
    val scope: RoadScope, val phase: PreviewPhase, val selectedCount: Int = 0,
    val originReviewed: Boolean = false, val originGapMeters: Double? = null,
    val routeMeters: Double? = null, val problem: PreviewProblem? = null,
    val pointProblem: PointSelectionProblem? = null, val routeProblem: RoutePlanProblem? = null,
)
enum class RouteFailureStage { NO_CANDIDATES, POINT_SELECTION, UNREACHABLE, ROUTE_RULES, EXECUTION_CHECK }

sealed interface PreviewPreparation {
    data class Ready(val preview: LocalRoutePreview) : PreviewPreparation
    data class Blocked(val problem: PreviewProblem, val pointProblem: PointSelectionProblem? = null,
        val retainedPoints: PointSelectionCache? = null, val candidateCount: Int? = null,
        val failureStage: RouteFailureStage? = null) : PreviewPreparation
}

object LocalRoutePreviewEngine {
    fun fresh(fix: DisplayFix?, elapsed: Long): Boolean = fix != null && elapsed >= 0 && fix.receivedElapsedMillis >= 0 && elapsed >= fix.receivedElapsedMillis &&
        elapsed-fix.receivedElapsedMillis <= ForegroundFixGate.MAX_AGE_MS && fix.accuracyMeters.isFinite() &&
        fix.accuracyMeters > 0 && fix.accuracyMeters <= 50 && fix.coordinate.latitude.isFinite() &&
        fix.coordinate.longitude.isFinite() && fix.coordinate.latitude in -90.0..90.0 && fix.coordinate.longitude in -180.0..180.0

    fun prepare(config: DiagnosticConfig, captured: Boolean, graph: ObservedRoadGraph, fix: DisplayFix?,
        cached: PointSelectionCache?, now: Instant, elapsed: Long, zone: ZoneId, distance: PlatformDistance,
        access:OriginRoadProposal?=null): PreviewPreparation {
        if (!captured) return PreviewPreparation.Blocked(PreviewProblem.CONTEXT_CHANGED)
        if (!fresh(fix,elapsed)) return PreviewPreparation.Blocked(PreviewProblem.LOCATION_REQUIRED)
        if (config.stageVerification !in setOf(StageVerification.SKIPPED_EMPTY, StageVerification.DISABLED))
            return PreviewPreparation.Blocked(PreviewProblem.FACE_UNSUPPORTED)
        val calendar = CalendarReviewer.review(config,now,zone)
        if (calendar.termPosition != TermPosition.WITHIN || calendar.currentTimeRule != CurrentTimeRule.UNIQUE)
            return PreviewPreparation.Blocked(PreviewProblem.RULES_UNAVAILABLE)
        val policy = try { PointPolicyFactory.create(config,now.atZone(zone).toLocalTime().toSecondOfDay(),distance.implementationId) }
            catch (e: PointSelectionException) { return PreviewPreparation.Blocked(PreviewProblem.POINT_SELECTION,e.problem) }
        val scope = runCatching { CandidateRoadRequest.create(config,graph.scope.connectionEpoch,
            policy.candidates[0].id,policy.candidates[1].id).scope }.getOrNull()
        if (scope != graph.scope) return PreviewPreparation.Blocked(PreviewProblem.CONTEXT_CHANGED)
        val proposal = access ?: OriginRoadProposalBuilder.create(graph,fix!!.coordinate,distance)
            ?: return PreviewPreparation.Blocked(PreviewProblem.ORIGIN_ACCESS_UNAVAILABLE)
        if(proposal.scope!=graph.scope || proposal.graphIdentity!=GraphGeometryIdentity.of(graph)) return PreviewPreparation.Blocked(PreviewProblem.CONTEXT_CHANGED)
        val shift=runCatching { distance.meters(proposal.origin,fix!!.coordinate) }.getOrNull()
        if(shift==null || !shift.isFinite() || shift>5.0) return PreviewPreparation.Blocked(PreviewProblem.POSITION_CHANGED)
        val result = PointSelectionEngine(distance).resolve(policy,graph.scope.connectionEpoch,now.atZone(zone).toLocalDate(),
            PlatformOrigin(fix!!.coordinate),cached)
        val points = when (result) {
            is PointResolution.Selected -> result.cache
            is PointResolution.Reused -> result.cache
            is PointResolution.Blocked -> return PreviewPreparation.Blocked(PreviewProblem.POINT_SELECTION,result.problem)
        }
        return PreviewPreparation.Ready(LocalRoutePreview(proposal,points,GraphGeometryIdentity.of(graph)))
    }

    fun prepareOnRoad(
        config: DiagnosticConfig, captured: Boolean, graph: ObservedRoadGraph,
        cached: PointSelectionCache?, now: Instant, zone: ZoneId, distance: PlatformDistance,
        validate: (FixedPointRoute) -> RouteFailureStage? = { null },
    ): PreviewPreparation {
        if (!captured) return PreviewPreparation.Blocked(PreviewProblem.CONTEXT_CHANGED)
        if (config.stageVerification !in setOf(StageVerification.SKIPPED_EMPTY, StageVerification.DISABLED))
            return PreviewPreparation.Blocked(PreviewProblem.FACE_UNSUPPORTED)
        val calendar = CalendarReviewer.review(config, now, zone)
        if (calendar.termPosition != TermPosition.WITHIN || calendar.currentTimeRule != CurrentTimeRule.UNIQUE)
            return PreviewPreparation.Blocked(PreviewProblem.RULES_UNAVAILABLE)
        val local = now.atZone(zone)
        val policy = runCatching { PointPolicyFactory.create(config, local.toLocalTime().toSecondOfDay(), distance.implementationId) }
            .getOrElse { return PreviewPreparation.Blocked(PreviewProblem.POINT_SELECTION) }
        val outgoing = graph.edges.groupBy { it.fromId }
        val starts = graph.edges.mapNotNull { edge ->
            edge.points.firstOrNull()?.takeIf { edge.points.size >= 2 && edge.fromId in graph.nodes }
                ?.let { edge.fromId to it }
        }.distinct()
        fun reachableFrom(start: String): Set<String> {
            val reached = mutableSetOf(start)
            val pending = ArrayDeque(listOf(start))
            while (pending.isNotEmpty()) {
                for (edge in outgoing[pending.removeFirst()].orEmpty()) {
                    if (reached.add(edge.toId)) pending.addLast(edge.toId)
                }
            }
            return reached
        }
        val reachable = starts.map { it.first }.distinct().associateWith(::reachableFrom)
        val candidates = starts.sortedWith(compareByDescending<Pair<String, CampusCoordinate>> {
            start -> policy.candidates.count { it.id in reachable.getValue(start.first) }
        }.thenBy { it.first }.thenBy { it.second.latitude }.thenBy { it.second.longitude })
        var selected: PointSelectionCache? = null
        var searchLimited = false
        var stage = if (candidates.isEmpty()) RouteFailureStage.NO_CANDIDATES else RouteFailureStage.POINT_SELECTION
        fun recordFailure(failure: RouteFailureStage) { stage = maxOf(stage, failure) }
        for ((id, coordinate) in candidates) {
            val eligible = policy.candidates.mapNotNull { candidate ->
                val meters = distance.meters(coordinate, candidate.coordinate)
                (candidate.id to meters).takeIf { meters.isFinite() && meters >= policy.minimumOriginDistanceMeters }
            }
            if (eligible.count { it.second <= policy.maximumRankDistanceMeters } < policy.count) continue
            val origin = PlatformOrigin(coordinate)
            if (selected == null) {
                // Cached point refresh depends on the planning origin, never on device movement.
                selected = when (val result = PointSelectionEngine(distance).resolve(
                    policy, graph.scope.connectionEpoch, local.toLocalDate(), origin, cached,
                )) {
                    is PointResolution.Reused -> result.cache
                    is PointResolution.Selected -> result.cache
                    is PointResolution.Blocked -> continue
                }
            }
            recordFailure(RouteFailureStage.UNREACHABLE)
            val points = selected.copy(origin = origin)
            if (points.selectedIds.any { point -> point !in reachable.getValue(id) || eligible.none { it.first == point } }) continue
            val proposal = OriginRoadProposalBuilder.create(graph, coordinate, distance) ?: continue
            val result = RouteDraftBuilder.build(config, true, points, graph, distance.implementationId, now, zone, distance, roadStartId = id)
            if (result is RoutePlanResult.Blocked) {
                searchLimited = searchLimited || result.problem == RoutePlanProblem.SEARCH_LIMIT
                if (result.problem !in setOf(RoutePlanProblem.START_NOT_ON_ROAD, RoutePlanProblem.NO_OBSERVED_ROUTE))
                    recordFailure(RouteFailureStage.ROUTE_RULES)
                continue
            }
            val route = (result as RoutePlanResult.Draft).route.copy(automaticRoadOrigin = true)
            val rejected = validate(route)
            if (rejected == null) return PreviewPreparation.Ready(LocalRoutePreview(proposal, points, proposal.graphIdentity, route))
            recordFailure(rejected)
        }
        return PreviewPreparation.Blocked(
            if (searchLimited) PreviewProblem.SEARCH_LIMIT else PreviewProblem.ROUTE_UNAVAILABLE, retainedPoints = selected,
            candidateCount = candidates.size, failureStage = stage,
        )
    }

    fun reviewProblem(config: DiagnosticConfig, captured: Boolean, graph: ObservedRoadGraph,
        preview: LocalRoutePreview, fix: DisplayFix?, now: Instant, elapsed: Long, zone: ZoneId,
        distance: PlatformDistance): PreviewProblem? {
        if (!captured || distance.implementationId != WalkingRoadReviewer.DISTANCE) return PreviewProblem.CONTEXT_CHANGED
        if (preview.route?.automaticRoadOrigin != true && !fresh(fix,elapsed)) return PreviewProblem.LOCATION_REQUIRED
        if (preview.proposal.scope != graph.scope || preview.graphIdentity != GraphGeometryIdentity.of(graph))
            return PreviewProblem.CONTEXT_CHANGED
        if (preview.route?.automaticRoadOrigin != true) {
            val movement=runCatching { distance.meters(preview.proposal.origin,fix!!.coordinate) }.getOrNull()
            if (movement == null || !movement.isFinite() || movement < 0 || movement > 5.0) return PreviewProblem.POSITION_CHANGED
        }
        val calendar=CalendarReviewer.review(config,now,zone)
        if (calendar.termPosition != TermPosition.WITHIN || calendar.currentTimeRule != CurrentTimeRule.UNIQUE)
            return PreviewProblem.RULES_UNAVAILABLE
        val policy=runCatching { PointPolicyFactory.create(config,now.atZone(zone).toLocalTime().toSecondOfDay(),distance.implementationId) }.getOrNull()
        if (policy == null || policy.scope(graph.scope.connectionEpoch) != preview.points.scope ||
            preview.points.selectedOn != now.atZone(zone).toLocalDate()) return PreviewProblem.RULES_UNAVAILABLE
        return null
    }

    fun validateAndBuild(config: DiagnosticConfig, captured: Boolean, graph: ObservedRoadGraph, preview: LocalRoutePreview,
        fix: DisplayFix?, now: Instant, elapsed: Long, zone: ZoneId, distance: PlatformDistance): Pair<LocalRoutePreview?, LocalPreviewSummary> {
        fun blocked(p: PreviewProblem) = null to LocalPreviewSummary(graph.scope,PreviewPhase.BLOCKED,
            preview.points.selectedIds.size,problem=p)
        reviewProblem(config,captured,graph,preview,fix,now,elapsed,zone,distance)?.let { return blocked(it) }
        preview.route?.takeIf { it.automaticRoadOrigin }?.let { route ->
            return preview to LocalPreviewSummary(graph.scope, PreviewPhase.DRAFT, preview.points.selectedIds.size,
                routeMeters = route.upperDistanceMeters)
        }
        // Preserve the selection's original refresh anchor; use the reviewed position only for this route calculation.
        val result = RouteDraftBuilder.build(config,captured,preview.points.copy(origin=PlatformOrigin(preview.proposal.origin)),
            graph,distance.implementationId,now,zone,distance,ReviewedOriginAccess.approve(preview.proposal))
        val route = (result as? RoutePlanResult.Draft)?.route
        val issue = (result as? RoutePlanResult.Blocked)?.problem
        val updated = preview.copy(route=route,routeProblem=issue)
        return updated to LocalPreviewSummary(graph.scope,if (route != null) PreviewPhase.DRAFT else PreviewPhase.BLOCKED,
            preview.points.selectedIds.size,true,preview.proposal.gapMeters,route?.upperDistanceMeters,
            if (route == null) PreviewProblem.ROUTE_UNAVAILABLE else null,routeProblem=issue)
    }

    // Compatibility alias for existing offline tests and historical callers.
    fun confirm(config: DiagnosticConfig, captured: Boolean, graph: ObservedRoadGraph, preview: LocalRoutePreview,
        fix: DisplayFix?, now: Instant, elapsed: Long, zone: ZoneId, distance: PlatformDistance) =
        validateAndBuild(config, captured, graph, preview, fix, now, elapsed, zone, distance)
}
