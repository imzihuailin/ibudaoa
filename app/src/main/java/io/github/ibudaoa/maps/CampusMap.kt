package io.github.ibudaoa.maps

import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.MapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.Circle
import com.amap.api.maps.model.CircleOptions
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polygon
import com.amap.api.maps.model.PolygonOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import io.github.ibudaoa.roads.OriginRoadProposal
import io.github.ibudaoa.roads.ObservedRoadEdge
import io.github.ibudaoa.roads.RoadGap
import io.github.ibudaoa.roads.RoadEvidenceSnapshot
import io.github.ibudaoa.roads.FixedPointRoute
import io.github.ibudaoa.diagnostics.DiagnosticConfig
import io.github.ibudaoa.domain.ConfigurationReviewer
import io.github.ibudaoa.diagnostics.FeedbackLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

/** Candidate preview only: it neither selects points nor supplies an executable platform origin. */
@Composable
fun CampusMap(config: DiagnosticConfig?, consent: Boolean, active: Boolean, roadEvidence: RoadEvidenceSnapshot?, routeDraft: FixedPointRoute?, modifier: Modifier = Modifier, reviewGap: RoadGap? = null, reviewRoad: ObservedRoadEdge? = null, originProposal: OriginRoadProposal? = null,
    selectedIds: List<String> = emptyList(),
    automaticPosition:io.github.ibudaoa.domain.CampusCoordinate?=null) {
    if (!consent || config == null) return
    val apiKey = MapKeys.current() ?: return
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var loadSlow by remember(config) { mutableStateOf(false) }
    val host = remember(context, config) {
        try {
            MapsInitializer.setProtocol(MapsInitializer.HTTPS)
            MapsInitializer.setApiKey(apiKey)
            MapHost(context, config, darkTheme)
        } catch (_: Exception) { null } catch (_: LinkageError) { null }
    }
    val loaded = host?.ready == true
    val initializationFailed = host == null || host.failed
    LaunchedEffect(host, loaded) {
        if (host != null && !loaded) {
            delay(20_000)
            loadSlow = true
        }
    }
    LaunchedEffect(host, loaded, loadSlow, initializationFailed) {
        val status = when {
            initializationFailed -> FeedbackLog.MapStatus.INITIALIZATION_FAILED
            loaded -> FeedbackLog.MapStatus.LOADED
            loadSlow -> FeedbackLog.MapStatus.TIMED_OUT
            else -> FeedbackLog.MapStatus.LOADING
        }
        withContext(Dispatchers.IO) {
            try {
                FeedbackLog.recordMap(context, status)
            } catch (_: java.io.IOException) {
                // Map rendering can continue if private storage is unavailable.
            }
        }
    }
    DisposableEffect(host, lifecycle) {
        if (host == null) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> host.resume()
                Lifecycle.Event.ON_PAUSE -> host.pause()
                Lifecycle.Event.ON_DESTROY -> host.destroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.resume()
        onDispose { lifecycle.removeObserver(observer); host.destroy() }
    }
    Box(modifier.fillMaxSize()) {
        if (host != null) AndroidView(factory = { host.view }, update = {
            if (!host.ready) return@AndroidView
            host.setNightMode(darkTheme)
            host.showRoadEvidence(roadEvidence); host.showRouteDraft(routeDraft); host.showReviewGap(reviewGap); host.showReviewRoad(reviewRoad); host.showOriginProposal(originProposal); host.showSelected(selectedIds); host.showAutomatic(automaticPosition)
        }, modifier = Modifier.fillMaxSize())

    }
}

private data class MapPalette(
    val boundaryStroke: Int,
    val boundaryFill: Int,
    val road: Int,
    val route: Int,
    val accent: Int,
    val fixStroke: Int,
    val fixFill: Int,
)

private val LightMapPalette = MapPalette(
    boundaryStroke = Color.rgb(71, 113, 84),
    boundaryFill = Color.argb(12, 71, 113, 84),
    road = Color.rgb(47, 121, 76),
    route = Color.rgb(15, 84, 49),
    accent = Color.rgb(234, 102, 20),
    fixStroke = Color.BLUE,
    fixFill = Color.argb(25, 0, 90, 220),
)

private val DarkMapPalette = MapPalette(
    boundaryStroke = Color.rgb(143, 201, 166),
    boundaryFill = Color.argb(26, 143, 201, 166),
    road = Color.rgb(111, 191, 147),
    route = Color.rgb(158, 227, 182),
    accent = Color.rgb(255, 154, 77),
    fixStroke = Color.rgb(111, 180, 255),
    fixFill = Color.argb(40, 52, 140, 255),
)

private class MapHost(context: Context, config: DiagnosticConfig, initiallyDark: Boolean = false) {
    val view = MapView(context)
    private lateinit var map: AMap
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var night = initiallyDark
    private val palette: MapPalette get() = if (night) DarkMapPalette else LightMapPalette
    private var boundaryPolygon: Polygon? = null
    private var resumed = false
    private var destroyed = false
    private var position: Marker? = null
    private var automaticMarker:Marker?=null
    private var shownAutomatic:io.github.ibudaoa.domain.CampusCoordinate?=null
    private var accuracy: Circle? = null
    private var shownRoadEvidence: RoadEvidenceSnapshot? = null
    private val roads = mutableListOf<Polyline>()
    private var startMarker: Marker? = null
    private val routeLines = mutableListOf<Polyline>()
    private var shownRoute: FixedPointRoute? = null
    private var shownGap: RoadGap? = null
    private var shownReviewRoad: ObservedRoadEdge? = null
    private var reviewRoadLine: Polyline? = null
    private val gapMarkers = mutableListOf<Marker>()
    private var gapLine: Polyline? = null
    private val candidates = mutableMapOf<String, io.github.ibudaoa.domain.CampusCoordinate>()
    private var shownSelected = emptyList<String>()
    private val selectedMarkers = mutableListOf<Marker>()
    private var shownOriginProposal: OriginRoadProposal? = null
    private var originLine: Polyline? = null
    private val originMarkers = mutableListOf<Marker>()

    init {
        try {
            view.onCreate(null)
            view.getMapAsyn { readyMap ->
                if (!destroyed) initializeMap(readyMap, config)
            }
        } catch (e: Exception) { destroy(); throw e } catch (e: LinkageError) { destroy(); throw e }
    }

    private fun initializeMap(readyMap: AMap, config: DiagnosticConfig) {
        try {
            map = readyMap
            map.uiSettings.isTiltGesturesEnabled = false
            map.setMapType(if (night) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL)
            val review = ConfigurationReviewer.review(config)
            val coordinates = review.candidates.orEmpty().map { it.coordinate } + review.allowedBoundary.orEmpty()
            review.allowedBoundary?.let { boundary ->
                boundaryPolygon = map.addPolygon(PolygonOptions().addAll(boundary.map { it.latLng() })
                    .strokeWidth(3f).strokeColor(palette.boundaryStroke).fillColor(palette.boundaryFill))
            }
            review.candidates.orEmpty().forEach { point ->
                candidates[point.id] = point.coordinate
                map.addMarker(MarkerOptions().position(point.coordinate.latLng())
                    .title("官方候选点 ${point.id}").snippet("本次尚未分配，坐标及道路待核对")
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE)))
            }
            if (coordinates.isNotEmpty()) {
                val bounds = LatLngBounds.builder().apply { coordinates.forEach { include(it.latLng()) } }.build()
                // The width/height overload avoids a zero-size viewport on first composition.
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 700, 700, 90))
            }
            ready = true
        } catch (_: Exception) {
            initializationFailed()
        } catch (_: LinkageError) {
            initializationFailed()
        }
    }

    private fun initializationFailed() {
        failed = true
        destroy()
    }

    fun setNightMode(value: Boolean) {
        if (destroyed || night == value) return
        night = value
        runCatching { map.setMapType(if (night) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL) }
        boundaryPolygon?.strokeColor = palette.boundaryStroke
        boundaryPolygon?.fillColor = palette.boundaryFill
        roads.forEach { it.color = palette.road }
        routeLines.forEach { it.color = palette.route }
        gapLine?.color = palette.accent
        reviewRoadLine?.color = palette.accent
        originLine?.color = palette.accent
        accuracy?.strokeColor = palette.fixStroke
        accuracy?.fillColor = palette.fixFill
    }
    fun resume() { if (!destroyed && !resumed) { view.onResume(); resumed = true } }
    fun pause() { if (!destroyed && resumed) { view.onPause(); resumed = false } }
    fun destroy() {
        if (destroyed) return
        pause()
        destroyed = true
        runCatching { view.onDestroy() }
    }
    fun showRoadEvidence(evidence: RoadEvidenceSnapshot?) {
        if (destroyed || shownRoadEvidence == evidence) return
        roads.forEach { it.remove() }; roads.clear()
        shownRoadEvidence = evidence
        var pointCount = 0
        evidence?.legs?.forEach { record -> record.leg.steps.forEach { step ->
            if (step.size >= 2 && roads.size < 1000 && pointCount + step.size <= 10_000) {
                roads.add(map.addPolyline(PolylineOptions().addAll(step.map { it.latLng() })
                    .color(palette.road).width(5f)))
                pointCount += step.size
            }
        } }
    }
    fun showRouteDraft(route: FixedPointRoute?) {
        if (destroyed || shownRoute == route) return
        routeLines.forEach { it.remove() }; routeLines.clear()
        shownRoute = route
        startMarker?.remove()
        startMarker = route?.takeIf { it.automaticRoadOrigin }?.legs?.firstOrNull()?.points?.firstOrNull()?.let {
            map.addMarker(MarkerOptions().position(it.latLng()).title("计划起点"))
        }
        route?.legs?.forEach { leg ->
            if (leg.points.size >= 2) routeLines.add(map.addPolyline(PolylineOptions().addAll(leg.points.map { it.latLng() })
                .color(palette.route).width(10f)))
        }
        view.post { fitRoute() }
    }
    fun fitRoute() {
        if(destroyed)return
        val points=shownRoute?.legs?.flatMap { it.points }.orEmpty()
        if(points.isEmpty() || view.width<=0 || view.height<=0)return
        val bounds=LatLngBounds.builder().apply { points.forEach { include(it.latLng()) } }.build()
        runCatching { map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds,view.width,view.height,80)) }
    }
    fun showAutomatic(point:io.github.ibudaoa.domain.CampusCoordinate?) {
        if(destroyed || shownAutomatic==point)return
        shownAutomatic=point
        if(point==null) { automaticMarker?.remove();automaticMarker=null;return }
        if(automaticMarker==null)automaticMarker=map.addMarker(MarkerOptions().position(point.latLng())
            .title("自动执行位置").snippet("程序生成的路线位置").zIndex(20f)
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)))
        else automaticMarker?.position=point.latLng()
        runCatching {
            map.projection.toScreenLocation(point.latLng()) { screen ->
                if (!destroyed && shownAutomatic == point && screen != null &&
                    (screen.x !in 0 until view.width || screen.y !in 0 until view.height)
                ) map.animateCamera(CameraUpdateFactory.newLatLng(point.latLng()))
            }
        }
    }
    fun showReviewGap(gap: RoadGap?) {
        if (destroyed || shownGap == gap) return
        shownGap = gap
        gapMarkers.forEach { it.remove() }; gapMarkers.clear()
        gapLine?.remove(); gapLine = null
        if (gap == null) return
        gapMarkers.add(map.addMarker(MarkerOptions().position(gap.from.latLng()).title("缺口起点")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))))
        gapMarkers.add(map.addMarker(MarkerOptions().position(gap.to.latLng()).title("缺口终点")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))))
        gapLine = map.addPolyline(PolylineOptions().add(gap.from.latLng(), gap.to.latLng())
            .color(palette.accent).width(12f))
        val middle = com.amap.api.maps.model.LatLng((gap.from.latitude + gap.to.latitude) / 2,
            (gap.from.longitude + gap.to.longitude) / 2)
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(middle, 20f))
    }

    fun showReviewRoad(road: ObservedRoadEdge?) {
        if (destroyed || shownReviewRoad == road) return
        shownReviewRoad = road
        reviewRoadLine?.remove(); reviewRoadLine = null
        if (road == null || road.points.size < 2) return
        reviewRoadLine = map.addPolyline(PolylineOptions().addAll(road.points.map { it.latLng() })
            .color(palette.accent).width(10f))
        val bounds = LatLngBounds.builder().apply { road.points.forEach { include(it.latLng()) } }.build()
        runCatching { map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 700, 700, 120)) }
    }

    fun showSelected(ids: List<String>) {
        if (destroyed || shownSelected == ids) return
        shownSelected = ids.toList()
        selectedMarkers.forEach { it.remove() }; selectedMarkers.clear()
        ids.take(8).forEach { id -> candidates[id]?.let { coordinate ->
            selectedMarkers.add(map.addMarker(MarkerOptions().position(coordinate.latLng())
                .title("预览拟定点位").snippet("按本地已适配规则拟定，尚未开始任务")
                .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_VIOLET))))
        } }
    }

    fun showOriginProposal(proposal: OriginRoadProposal?) {
        if (destroyed || shownOriginProposal == proposal) return
        shownOriginProposal = proposal
        originLine?.remove(); originLine = null
        originMarkers.forEach { it.remove() }; originMarkers.clear()
        if (proposal == null) return
        originLine = map.addPolyline(PolylineOptions().addAll(proposal.approach.map { it.latLng() })
            .color(palette.accent).width(10f))
        originMarkers.add(map.addMarker(MarkerOptions().position(proposal.origin.latLng()).title("待核对的定位起点")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))))
        originMarkers.add(map.addMarker(MarkerOptions().position(proposal.roadPoint.latLng()).title("拟接入道路")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE))))
        val bounds=LatLngBounds.builder().apply { proposal.approach.forEach { include(it.latLng()) } }.build()
        runCatching { map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds,700,700,100)) }
    }

    fun showFix(fix: DisplayFix?) {
        if (destroyed) return
        position?.remove(); accuracy?.remove()
        position = null; accuracy = null
        if (fix == null || SystemClock.elapsedRealtime() - fix.receivedElapsedMillis > ForegroundFixGate.MAX_AGE_MS) return
        position = map.addMarker(MarkerOptions().position(fix.coordinate.latLng()).title("当前位置")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)))
        accuracy = map.addCircle(CircleOptions().center(fix.coordinate.latLng()).radius(fix.accuracyMeters.toDouble())
            .strokeWidth(1f).strokeColor(palette.fixStroke).fillColor(palette.fixFill))
    }
}
