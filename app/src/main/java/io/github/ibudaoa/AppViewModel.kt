package io.github.ibudaoa

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import kotlinx.serialization.json.*
import io.github.ibudaoa.preview.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.AndroidViewModel
import io.github.ibudaoa.maps.*
import io.github.ibudaoa.roads.*
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeout
import io.github.ibudaoa.diagnostics.PreparationExport
import androidx.lifecycle.viewModelScope
import io.github.ibudaoa.data.DiagnosticStore
import io.github.ibudaoa.diagnostics.DiagnosticCodec
import io.github.ibudaoa.diagnostics.DiagnosticConfig
import io.github.ibudaoa.diagnostics.DiagnosticError
import io.github.ibudaoa.diagnostics.DiagnosticException
import io.github.ibudaoa.domain.SessionState
import io.github.ibudaoa.domain.PointSelectionCache
import java.time.Instant
import java.time.ZoneId
import io.github.ibudaoa.capture.CaptureCertificates
import io.github.ibudaoa.capture.CertificateSetupPhase
import io.github.ibudaoa.capture.CertificateSetupGate
import io.github.ibudaoa.capture.CertificateDownloads
import io.github.ibudaoa.capture.CertificateDownloadRepository
import io.github.ibudaoa.capture.needsCertificateSetup
import io.github.ibudaoa.capture.CapturePurpose
import io.github.ibudaoa.capture.CaptureProblem
import io.github.ibudaoa.capture.CapturePhase
import io.github.ibudaoa.capture.CaptureRuntime
import io.github.ibudaoa.capture.CaptureState
import io.github.ibudaoa.capture.ConnectionReport
import io.github.ibudaoa.capture.AccountSessionRuntime
import io.github.ibudaoa.capture.AccountSessionSnapshot
import io.github.ibudaoa.capture.AccountReadTransport
import io.github.ibudaoa.capture.CaptureVpnService
import io.github.ibudaoa.capture.VerifiedSchoolConfig
import io.github.ibudaoa.running.*
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.github.ibudaoa.maps.MapKeys
import io.github.ibudaoa.maps.MapKeyStatus
import kotlinx.coroutines.withContext
import io.github.ibudaoa.updates.ReleaseRepository
import io.github.ibudaoa.updates.ReleaseUpdateClient
import io.github.ibudaoa.updates.ReleaseUpdateDecoder
import io.github.ibudaoa.updates.UpdatePhase
import io.github.ibudaoa.updates.UpdateSource
import io.github.ibudaoa.updates.UpdateSummary

data class AppState(
    val mapKeyStatus: MapKeyStatus = MapKeyStatus.LOADING,
    val mapKeyAvailable: Boolean = false,
    val roadProviderFailure: RoadLinkFailure? = null,
    val automaticRestoring: Boolean = false,
    val automaticJournalDamaged: Boolean = false,
    val automaticRecoveryIssue: String? = null,
    val runNotificationEntry: Int = 0,
    val batteryUnrestricted: Boolean = false,
    val diagnosticMode: Boolean = false,
    val loaded: Boolean = false,
    val config: DiagnosticConfig? = null,
    val preparationAcknowledged: Boolean = false,
    val preparationCompleted: Boolean = false,
    val preparationStorageFailed: Boolean = false,
    val accountStorageLoaded: Boolean = false,
    val busy: Boolean = false,
    val session: SessionState = SessionState(),
    val capturedConfig: Boolean = false,
    val certificateTrusted: Boolean = false,
    val certificateSetup: CertificateSetupPhase = CertificateSetupPhase.IDLE,
    val certificateFileName: String? = null,
    val capture: CaptureState = CaptureState(),
    val accountSession:AccountSessionSnapshot=AccountSessionSnapshot(),
    val runningPlanSummary:RunningPlanSummary=RunningPlanSummary(),
    val mapConsent: Boolean = false,
    val locationGranted: Boolean = false,
    val locationCheckCycle: Int = 0,
    val locationStartupPending: Boolean = true,
    val connectionEpoch: Long = 0,
    val captureRevision: Int = 0,
    val capturedAtEpochSecond: Long = 0,
    val preparationError: String? = null,
    val roadReport: RoadBatchReport? = null,
    val roadEvidence: RoadEvidenceSnapshot? = null,
    val roadGraph: ObservedRoadGraph? = null,
    val pointCache: PointSelectionCache? = null,
    val routeResult: RoutePlanResult? = null,
    val gapReport: RoadGapReport? = null,
    val gapChecking: Boolean = false,
    val gapEvidence: RoadGapEvidence? = null,
    val manualGaps: ManualRoadGaps? = null,
    val reviewedDirections: ReviewedRoadDirections? = null,
    val baseRoadGraph: ObservedRoadGraph? = null,
    val gapPlan: RoadGapPlan? = null,
    val displayFix: DisplayFix? = null,
    val locationDiagnostics: LocationDiagnostics? = null,
    val localPreview: LocalRoutePreview? = null,
    val previewPoints: PointSelectionCache? = null,
    val previewSummary: LocalPreviewSummary? = null,
    val automaticRun:AutomaticRunSummary=AutomaticRunSummary(),
    val automaticFailureReason:String?=null,
    val automaticNotice:String?=null,
    val automaticRoute:FixedPointRoute?=null,
    val automaticPosition:io.github.ibudaoa.domain.CampusCoordinate?=null,
    val executionRequirements:RunRuntimeRequirements?=null,
    val updateSource: UpdateSource = UpdateSource.GITEE,
    val updateCheck: UpdateSummary = UpdateSummary(),
    val availableUpdateVersion: String? = null,
    val pendingUpdateNotice: String? = null,
)

internal val AppState.preparationRoadReport: RoadBatchReport?
    get() = roadReport?.takeIf { report ->
        runCatching { RoadBatchPlan.create(config ?: return null, connectionEpoch).scope == report.scope }.getOrDefault(false)
    }

internal val AppState.preparationRoadsReady: Boolean
    get() = capturedConfig && captureRevision == DiagnosticStore.CURRENT_CAPTURE_REVISION &&
        io.github.ibudaoa.domain.PreparationRoads.ready(config, connectionEpoch, roadReport, roadEvidence)

private data class RoadComputation(val base: ObservedRoadGraph?, val graph: ObservedRoadGraph?,
    val route: RoutePlanResult?, val plan: RoadGapPlan?)

enum class CaptureAction { OPEN_CERTIFICATE_SETTINGS, REQUEST_VPN, OPEN_OFFICIAL, STOP_CAPTURE }

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private companion object {
        var startupUpdateStarted = false
    }

    private val store = DiagnosticStore(application)
    private val updatePreferences = application.getSharedPreferences("updates", Application.MODE_PRIVATE)
    private val savedUpdateSource = UpdateSource.entries.firstOrNull {
        it.name == updatePreferences.getString("check_source", null)
    } ?: UpdateSource.GITEE
    private val mutableState = MutableStateFlow(AppState(updateSource = savedUpdateSource))
    val state = mutableState.asStateFlow()
    private val messages = Channel<String>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()
    private val actions = Channel<CaptureAction>(Channel.BUFFERED)
    val captureActions = actions.receiveAsFlow()
    private val certificates = CaptureCertificates(application)
    private var roadJob: Job? = null
    private var routeRefreshJob: Job? = null
    private var previewJob: Job? = null
    private val certificateGate = CertificateSetupGate()
    private val certificateDownloads = CertificateDownloadRepository(CertificateDownloads(application))
    private var certificateCheckJob: Job? = null
    private var requestedOpenGeneration = 0L
    private var requestedStopGeneration = 0L
    private var completedCaptureReturnGeneration = 0L
    private var captureFlowActive = CaptureRuntime.state.value.active
    private var accountForeground=false
    private var executionRequirements:RunRuntimeRequirements?=null
    private var executionConfig:JsonObject?=null
    private var backgroundExecution=false
    private var startGeneration=0L
    private fun executionAllowed() = accountForeground || backgroundExecution
    fun pauseFromOutside() {
        startGeneration++
        if(state.value.automaticRun.phase==AutomaticRunPhase.FINISHING) {
            backgroundExecution=false;interruptAutomatic();return
        }
        automaticController?.pause()
        runCatching { saveAutomaticProgress() }.onFailure { interruptAutomatic();showMessage("进度保存失败，任务已停止推进") }
        publishAutomatic()
        backgroundExecution=false
    }
    private var accountResumeJob:Job?=null
    private var runPreparationJob:Job?=null
    private var automaticJob:Job?=null
    private var automaticVerificationJob:Job?=null
    private var automaticController:AutomaticRunController?=null
    private val automaticJournal=AndroidRunTaskJournal(application)
    private var automaticJournalPending=false
    private var automaticJournalChecked=false
    private var verificationWindow:RunVerificationWindow?=null
    private var restoredAutomaticLedger:RunTaskLedger?=null
    private var finishUnknownNotified=false
    private val recoveryGate=RunRecoveryGate<Triple<Long,DiagnosticConfig?,Long>>()
    private var restoreNoticeShown=false
    private var resettingDamagedJournal=false
    private var preparingRun=false
    private var runGrant:VerifiedSchoolConfig?=null
    private var preparedRunningPlan:RunningPlan?=null
    val captureRequested: Boolean get() = captureFlowActive
    var requestedCapturePurpose: CapturePurpose = CapturePurpose.ACCOUNT_SESSION
        private set

    fun setDiagnosticMode(enabled: Boolean) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { io.github.ibudaoa.running.DiagnosticMode.set(getApplication(), enabled) }
                mutableState.update { it.copy(diagnosticMode=enabled) }
            } catch (_: Exception) { showMessage("调试模式设置未能保存，请重试。") }
        }
    }
    init {
        viewModelScope.launch {
            val status = MapKeys.load(application)
            mutableState.update { it.copy(mapKeyStatus = status, mapKeyAvailable = MapKeys.current() != null) }
        }
        viewModelScope.launch {
            val enabled=withContext(Dispatchers.IO) {
                val value=io.github.ibudaoa.running.DiagnosticMode.enabled(getApplication())
                if (!value) io.github.ibudaoa.running.DiagnosticMode.clear(getApplication())
                value
            }
            mutableState.update { it.copy(diagnosticMode=enabled) }
        }
        viewModelScope.launch {
            AccountSessionRuntime.session.state.collect { session -> mutableState.update { it.copy(accountSession=session) } }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { AccountSessionRuntime.initialize(getApplication()) }
            mutableState.update { it.copy(accountStorageLoaded = true, accountSession = AccountSessionRuntime.session.state.value) }
        }
        viewModelScope.launch {
            automaticJournalPending=withContext(Dispatchers.IO) { runCatching { automaticJournal.load()?.let { bytes -> bytes.fill(0);true } ?: false }.getOrDefault(true) }
            automaticJournalChecked=true
            if(automaticJournalPending) {
                mutableState.update { it.copy(automaticRestoring=true,session=SessionState(io.github.ibudaoa.domain.SessionPhase.INTERRUPTED,needsReconciliation=true),
                    automaticRun=AutomaticRunSummary(AutomaticRunPhase.INTERRUPTED,problem="SAVED_TASK_REQUIRES_RECONCILIATION")) }
                reconcilePendingAutomatic()
            }
        }

        viewModelScope.launch {
            state.collect { reconcilePendingAutomatic() }
        }
        viewModelScope.launch {
            while(true) {
                delay(1000);AccountSessionRuntime.session.expire()
                if(automaticController!=null)publishAutomatic()
                val grant=runGrant
                if(automaticController==null && preparedRunningPlan!=null && grant!=null && !AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond)) {
                    preparedRunningPlan=null;runGrant=null
                    mutableState.update { it.copy(localPreview=null,runningPlanSummary=it.runningPlanSummary.copy(
                        phase=RunningPlanPhase.INTERRUPTED,problem=RunningPlanProblem.ONLINE_EXPIRED)) }
                }
            }
        }
        viewModelScope.launch {
            try {
                store.migratePreparationCompletion()
                combine(store.pointPlanningStorage, store.preparationAcknowledged) { snapshot, acknowledged ->
                    snapshot to acknowledged
                }.collectLatest { (snapshot, acknowledged) ->
                    if (state.value.connectionEpoch != snapshot.connectionEpoch || state.value.config != snapshot.config)
                        roadJob?.cancel()
                    mutableState.update {
                        val same = it.connectionEpoch == snapshot.connectionEpoch && it.config == snapshot.config
                        val sameRoads = same && it.roadEvidence == snapshot.roadEvidence && it.manualGaps == snapshot.manualGaps &&
                            it.gapEvidence == snapshot.gapEvidence && it.reviewedDirections == snapshot.reviewedDirections
                        it.copy(loaded = true, config = snapshot.config, preparationAcknowledged = acknowledged,
                            preparationCompleted = snapshot.preparationCompleted, preparationStorageFailed = false, mapConsent = snapshot.mapConsent,
                            runningPlanSummary=if(sameRoads || preparingRun || it.runningPlanSummary.phase==RunningPlanPhase.IDLE)it.runningPlanSummary
                                else it.runningPlanSummary.copy(phase=RunningPlanPhase.INTERRUPTED,problem=RunningPlanProblem.CONFIGURATION_CHANGED),
                            capturedConfig = snapshot.captured, connectionEpoch = snapshot.connectionEpoch,
                            captureRevision = snapshot.captureRevision, capturedAtEpochSecond = snapshot.capturedAtEpochSecond,
                            roadReport = if (same) it.roadReport ?: snapshot.roadReport else snapshot.roadReport,
                            roadEvidence = if (same && it.roadReport?.phase == RoadBatchPhase.RUNNING) it.roadEvidence
                                else snapshot.roadEvidence,
                            roadGraph = if (same && it.roadEvidence == snapshot.roadEvidence && it.manualGaps == snapshot.manualGaps && it.gapEvidence == snapshot.gapEvidence && it.reviewedDirections == snapshot.reviewedDirections) it.roadGraph else null,
                            pointCache = snapshot.cache,
                            localPreview = if (sameRoads) it.localPreview else null,
                            previewPoints = if (same) it.previewPoints else null,
                            previewSummary = if (sameRoads) it.previewSummary else null,
                            gapEvidence = snapshot.gapEvidence,
                            manualGaps = snapshot.manualGaps,
                            reviewedDirections = snapshot.reviewedDirections,
                            baseRoadGraph = if (same && it.roadEvidence == snapshot.roadEvidence && it.manualGaps == snapshot.manualGaps && it.gapEvidence == snapshot.gapEvidence) it.baseRoadGraph else null,
                            gapPlan = if (same && it.roadEvidence == snapshot.roadEvidence) it.gapPlan else null,
                            gapReport = if (same && it.roadEvidence == snapshot.roadEvidence) it.gapReport else null,
                            routeResult = if (same && it.roadEvidence == snapshot.roadEvidence && it.manualGaps == snapshot.manualGaps && it.gapEvidence == snapshot.gapEvidence && it.reviewedDirections == snapshot.reviewedDirections && it.pointCache == snapshot.cache)
                                it.routeResult else null)
                    }
                    val evidence = snapshot.roadEvidence
                    if (snapshot.config != null && evidence != null) {
                        val computed = withContext(Dispatchers.Default) {
                            val metric = AmapDistance()
                            val base = runCatching { ObservedRoadGraphBuilder.build(snapshot.config, evidence, metric, snapshot.gapEvidence, snapshot.manualGaps, automatic = true) }.getOrNull()
                            val graph = base
                            val route = if (graph != null && snapshot.cache != null) runCatching {
                                RouteDraftBuilder.build(snapshot.config, snapshot.captured, snapshot.cache, graph,
                                    metric.implementationId, Instant.now(), ZoneId.of("Asia/Shanghai"), metric)
                            }.getOrNull() else null
                            val plan = runCatching { RoadGapPlan.create(snapshot.config, evidence, metric) }.getOrNull()
                            RoadComputation(base, graph, route, plan)
                        }
                        mutableState.update { current ->
                            if (current.connectionEpoch == snapshot.connectionEpoch && current.config == snapshot.config &&
                                current.roadEvidence == evidence && current.pointCache == snapshot.cache &&
                                current.gapEvidence == snapshot.gapEvidence && current.manualGaps == snapshot.manualGaps && current.reviewedDirections == snapshot.reviewedDirections &&
                                current.roadReport?.phase != RoadBatchPhase.RUNNING)
                                current.copy(baseRoadGraph = current.baseRoadGraph ?: computed.base,
                                    roadGraph = current.roadGraph ?: computed.graph, routeResult = computed.route, gapPlan = computed.plan) else current
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                mutableState.update { it.copy(loaded = true, preparationStorageFailed = true) }
                messages.send("本地准备状态读取失败，请重新打开应用后重试。")
            }
        }
        viewModelScope.launch {
            CaptureRuntime.state.collect { capture ->
                mutableState.update { it.copy(capture = capture) }
                if (captureFlowActive && capture.phase == CapturePhase.LISTENING && !capture.officialOpened &&
                    requestedOpenGeneration != capture.generation) {
                    requestedOpenGeneration = capture.generation
                    sendCaptureAction(CaptureAction.OPEN_OFFICIAL)
                }
                if (captureFlowActive && capture.phase == CapturePhase.CAPTURED &&
                    requestedStopGeneration != capture.generation) {
                    requestedStopGeneration = capture.generation
                    sendCaptureAction(CaptureAction.STOP_CAPTURE)
                    if(capture.purpose==CapturePurpose.ACCOUNT_SESSION && accountForeground) resumeAccount()
                }
            }
        }
    }

    fun updateDisplayFix(fix: DisplayFix?) { mutableState.update { it.copy(displayFix = fix) } }
    fun updateLocationDiagnostics(snapshot: LocationDiagnostics) { mutableState.update { it.copy(locationDiagnostics=snapshot) } }

    private var runPreparationStage:String?=null
    private fun blockRunningPlan(problem:RunningPlanProblem) {
        preparingRun=false;runGrant=null;preparedRunningPlan=null
        mutableState.update { it.copy(localPreview=null,runningPlanSummary=RunningPlanSummary(RunningPlanPhase.BLOCKED,problem,failureStage=runPreparationStage)) }
    }
    private fun blockRunningPlan(note:String) {
        preparingRun=false;runGrant=null;preparedRunningPlan=null
        mutableState.update { it.copy(localPreview=null,runningPlanSummary=RunningPlanSummary(RunningPlanPhase.BLOCKED,failureStage=runPreparationStage,note=note)) }
    }
    fun prepareRunningPlan(lifecycle:Lifecycle) {
        if (!hasPreciseLocation()) return showMessage("未获得定位权限")
        if(!automaticJournalChecked)return showMessage("正在恢复本地任务状态，请稍后继续。")
        if(automaticTaskOpen())return blockRunningPlan(RunningPlanProblem.TASK_STATE)
        automaticController=null
        mutableState.update { it.copy(automaticRun=AutomaticRunSummary(),automaticRoute=null,automaticPosition=null) }
        val initial=state.value
        if(initial.busy || initial.capture.active || roadJob!=null || runPreparationJob?.isActive==true) return
        if(initial.pointCache?.locked==true || initial.session.needsReconciliation || initial.session.phase in setOf(
            io.github.ibudaoa.domain.SessionPhase.PREPARING,io.github.ibudaoa.domain.SessionPhase.RUNNING,
            io.github.ibudaoa.domain.SessionPhase.PAUSED,io.github.ibudaoa.domain.SessionPhase.INTERRUPTED,
            io.github.ibudaoa.domain.SessionPhase.AWAITING_VERDICT,io.github.ibudaoa.domain.SessionPhase.QUERY_FAILED))
            return blockRunningPlan(RunningPlanProblem.TASK_STATE)
        val baseline=initial.config ?: return showMessage("请先完成学校配置。")
        if(!initial.mapKeyAvailable || !initial.mapConsent || !initial.capturedConfig) return showMessage("请先完成跑前热身。")
        if (initial.roadEvidence == null && initial.roadReport == null && initial.manualGaps == null && initial.reviewedDirections == null) {
            continuePreparation(lifecycle)
            val pending = roadJob ?: return
            runPreparationJob = viewModelScope.launch {
                try {
                    pending.join()
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                    if (state.value.roadEvidence == null) { blockRunningPlan(RunningPlanProblem.PLAN_FAILED); return@launch }
                    kotlinx.coroutines.withTimeoutOrNull(10_000) { state.first { it.roadGraph != null } }
                    runPreparationJob = null
                    prepareRunningPlan(lifecycle)
                } finally { if (runPreparationJob === currentCoroutineContext()[Job]) runPreparationJob = null }
            }
            return
        }
        if(initial.roadGraph?.edges?.isEmpty()==true && initial.gapPlan?.gaps?.isNotEmpty()==true)
            return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        runPreparationStage="ACCOUNT_READ"
        preparingRun=true;preparedRunningPlan=null;runGrant=null
        mutableState.update { it.copy(busy=true,localPreview=null,runningPlanSummary=RunningPlanSummary(RunningPlanPhase.CHECKING)) }
        runPreparationJob=viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { AccountSessionRuntime.initialize(getApplication()) }
                CaptureVpnService.stopOwned(getApplication())
                var remaining=60
                while(CaptureVpnService.running && remaining-->0) delay(50)
                if(CaptureVpnService.running) return@launch blockRunningPlan(RunningPlanProblem.ACCOUNT)
                withContext(Dispatchers.IO) {
                    AccountSessionRuntime.session.read(AccountReadTransport(maintenance=true),Instant.now().epochSecond,
                        100_000+java.security.SecureRandom().nextInt(900_000),baseline)
                }
                val grant=AccountSessionRuntime.session.verifiedSchool(Instant.now().epochSecond)
                    ?: return@launch blockRunningPlan(RunningPlanProblem.ACCOUNT)
                mutableState.update { it.copy(executionRequirements=grant.executionRequirements) }
                runPreparationStage="CONFIG_COMPATIBILITY"
                if(grant.config!=baseline) {
                    if(!OnlineConfigurationCompatibility.compatible(baseline,grant.config)) return@launch blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED)
                    mutableState.update { it.copy(runningPlanSummary=RunningPlanSummary(RunningPlanPhase.SYNCING)) }
                runPreparationStage="CONFIG_STORAGE"
                    val committed=store.refreshVerified(grant.config,baseline,initial.connectionEpoch) {
                        AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond)
                    }
                runPreparationStage="ROAD_SNAPSHOT"
                    val ready=withContext(Dispatchers.Default) { RunningRoadSnapshot.build(committed,grant.config,AmapDistance()) }
                    if(!AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond) ||
                        store.pointPlanningStorage.first()!=committed)
                        return@launch blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED)
                    // Publish the committed revision and its graph together; UI collectors are not a readiness barrier.
                    mutableState.update { current -> current.copy(config=committed.config,capturedConfig=committed.captured,
                        connectionEpoch=committed.connectionEpoch,captureRevision=committed.captureRevision,
                        capturedAtEpochSecond=committed.capturedAtEpochSecond,roadReport=committed.roadReport,
                        roadEvidence=committed.roadEvidence,gapEvidence=committed.gapEvidence,manualGaps=committed.manualGaps,
                        reviewedDirections=committed.reviewedDirections,pointCache=committed.cache,
                        baseRoadGraph=ready.base,roadGraph=ready.graph,gapPlan=ready.gaps,
                        localPreview=null,previewSummary=null,routeResult=null) }

                }
                if(!AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond)) return@launch blockRunningPlan(RunningPlanProblem.ONLINE_EXPIRED)
                AccountSessionRuntime.session.acknowledgeSchool(grant,Instant.now().epochSecond)
                runPreparationStage="CONFIG_PUBLICATION"
                val config=state.value.config ?: return@launch blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED)
                if(config!=RunningRoadSnapshot.canonical(grant.config)) return@launch blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED)
                val graph=state.value.roadGraph ?: return@launch blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
                if(graph.edges.isEmpty() && state.value.gapPlan?.gaps?.isNotEmpty()==true)
                    return@launch blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
                val zone=ZoneId.of("Asia/Shanghai")
                RunningPlanRules.problem(config,Instant.now(),zone)?.let { return@launch blockRunningPlan(it) }
                mutableState.update { it.copy(runningPlanSummary=RunningPlanSummary(RunningPlanPhase.WAITING_LOCATION)) }
                runPreparationStage="LOCATION"
                val located=withTimeout(20_000) { state.first { current -> current.displayFix?.let { fix ->
                    fix.accuracyMeters<=50 && SystemClock.elapsedRealtime()-fix.receivedElapsedMillis in 0..15_000
                }==true } }
                if(!AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond)) return@launch blockRunningPlan(RunningPlanProblem.ONLINE_EXPIRED)
                val policy=runCatching { io.github.ibudaoa.domain.PointPolicyFactory.create(config,
                    Instant.now().atZone(zone).toLocalTime().toSecondOfDay(),AmapDistance().implementationId) }.getOrNull()
                    ?: return@launch blockRunningPlan(RunningPlanProblem.SCHOOL_RULES)
                val cached=initial.previewPoints?.takeIf { it.scope.policyFingerprint==policy.fingerprint && it.scope.schoolId==policy.schoolId &&
                    it.scope.termId==policy.termId && it.scope.zoneId==policy.zoneId }?.copy(scope=policy.scope(graph.scope.connectionEpoch))
                    ?: state.value.previewPoints
                mutableState.update { it.copy(runningPlanSummary=RunningPlanSummary(RunningPlanPhase.CONNECTING_ROUTE)) }
                runPreparationStage="ACCESS_ROUTE"
                val target=OriginRoadProposalBuilder.queryTarget(graph,located.displayFix!!.coordinate,AmapDistance())
                    ?: return@launch blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
                val access=if(target.gapMeters<=OriginRoadProposalBuilder.MAX_GAP_METERS)
                    OriginRoadProposalBuilder.create(graph,target.origin,AmapDistance())
                else {
                    val paths=AmapWalkingRoadSource(getApplication()).probeAccess(target.origin,target.roadPoint,true,lifecycle)
                    OriginRoadProposalBuilder.routed(graph,target,paths,AmapDistance())
                } ?: return@launch blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
                runPreparationStage="GRAPH_REVISION"
                if(state.value.config!=config || state.value.roadGraph!==graph) return@launch blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED)
                val result=withContext(Dispatchers.Default) { LocalRoutePreviewEngine.prepare(config,true,graph,state.value.displayFix,
                    cached,Instant.now(),SystemClock.elapsedRealtime(),zone,AmapDistance(),access) }
                when(result) {
                    is PreviewPreparation.Ready -> {
                        runGrant=grant
                        mutableState.update { it.copy(localPreview=result.preview,previewPoints=result.preview.points) }
                        buildValidatedPreview()
                    }
                    is PreviewPreparation.Blocked -> blockRunningPlan(when(result.problem) {
                        PreviewProblem.LOCATION_REQUIRED,PreviewProblem.POSITION_CHANGED -> RunningPlanProblem.LOCATION
                        PreviewProblem.POINT_SELECTION -> RunningPlanProblem.POINT_SELECTION
                        else -> RunningPlanProblem.PLAN_FAILED
                    })
                }
            } catch(_:kotlinx.coroutines.TimeoutCancellationException) { blockRunningPlan(when(state.value.runningPlanSummary.phase) {
                RunningPlanPhase.WAITING_LOCATION -> RunningPlanProblem.LOCATION
                RunningPlanPhase.SYNCING -> RunningPlanProblem.SYNC_INCOMPLETE
                else -> RunningPlanProblem.PLAN_FAILED
            }) }
            catch(e:CancellationException) { throw e }
            catch(_:RoadProbeException) { blockRunningPlan(RunningPlanProblem.PLAN_FAILED) }
            catch(_:Exception) { blockRunningPlan(RunningPlanProblem.CONFIGURATION_CHANGED) }
            finally { mutableState.update { it.copy(busy=false) };runPreparationJob=null }
        }
    }

    private fun automaticTaskOpen():Boolean = automaticJournalPending || automaticController?.summary?.let {
        it.phase !in setOf(AutomaticRunPhase.VALID,AutomaticRunPhase.INVALID,AutomaticRunPhase.IDLE)
    }==true
    private suspend fun advanceAutomatic(controller:AutomaticRunController) {
        if(backgroundExecution && (!BackgroundPolicy.unrestricted(getApplication()) || !RunService.available(getApplication(),false)))pauseFromOutside()
        if(executionAllowed()) {
            controller.tick();saveAutomaticProgress();publishAutomatic()
        }
    }
    private fun saveAutomaticProgress() {
        val controller=automaticController ?: return
        val config=executionConfig ?: return
        val requirements=executionRequirements ?: return
        controller.saveExecution(config,requirements)
    }
    private fun publishAutomatic() {
        val summary=automaticController?.summary ?: return
        val phase=when(summary.phase) {
            AutomaticRunPhase.STARTING -> io.github.ibudaoa.domain.SessionPhase.PREPARING
            AutomaticRunPhase.RUNNING -> io.github.ibudaoa.domain.SessionPhase.RUNNING
            AutomaticRunPhase.PAUSED -> io.github.ibudaoa.domain.SessionPhase.PAUSED
            AutomaticRunPhase.FINISHING,AutomaticRunPhase.AWAITING_VERDICT -> io.github.ibudaoa.domain.SessionPhase.AWAITING_VERDICT
            AutomaticRunPhase.VALID -> io.github.ibudaoa.domain.SessionPhase.VALID
            AutomaticRunPhase.INVALID -> io.github.ibudaoa.domain.SessionPhase.INVALID
            else -> io.github.ibudaoa.domain.SessionPhase.INTERRUPTED
        }
        val failureReason=automaticController?.ledger?.failureReasonForDisplay()
        mutableState.update { current ->
            val notice=if(summary.phase==AutomaticRunPhase.INVALID && current.automaticRun.phase!=AutomaticRunPhase.INVALID)
                failureReason?.takeIf { it.isNotBlank() }?.let { "本次记录未达判定标准：$it" } ?: "本次记录未达判定标准"
            else current.automaticNotice
            current.copy(automaticRun=summary.copy(verification=current.automaticRun.verification),automaticPosition=automaticController?.timeline?.current()?.coordinate,
                automaticFailureReason=failureReason,
                automaticNotice=notice,
                runningPlanSummary=RunningPlanSummary(distanceMeters=kotlin.math.ceil(summary.targetMeters).toInt(),
                    paceSecondsPerKm=automaticController?.timeline?.paceSecondsPerKm),
                session=SessionState(phase,needsReconciliation=summary.phase==AutomaticRunPhase.INTERRUPTED))
        }
    }
    fun automaticAction(lifecycle:Lifecycle) {
        if(state.value.busy || !automaticJournalChecked)return
        val existing=automaticController
        if(existing!=null) {
            when(existing.summary.phase) {
                AutomaticRunPhase.RUNNING -> { pauseFromOutside();return }
                AutomaticRunPhase.PAUSED -> {
                    if(!RunService.available(getApplication())) { showMessage("请开启通知后继续");return }
                    if(existing.ledger.summary.needsReconciliation || state.value.config?.config!=executionConfig) {
                        showMessage("任务状态或学校配置已变化，原任务已保留");return
                    }
                    backgroundExecution=BackgroundPolicy.unrestricted(getApplication())
                    runCatching { RunService.start(getApplication()) }.onFailure { backgroundExecution=false;showMessage("无法启动运动服务");return }
                    existing.resume();saveAutomaticProgress();publishAutomatic();return
                }
                AutomaticRunPhase.AWAITING_VERDICT -> { queryAutomatic();return }
                AutomaticRunPhase.INTERRUPTED -> { resolveInterruptedAutomatic(existing);return }
                AutomaticRunPhase.VALID,AutomaticRunPhase.INVALID -> {
                    if(automaticJournalPending) {
                        mutableState.update { it.copy(busy=true) }
                        viewModelScope.launch {
                            try { releaseAutomaticIfResolved();mutableState.update { it.copy(busy=false) };prepareRunningPlan(lifecycle) }
                            catch(_:Exception) { mutableState.update { it.copy(busy=false) };showMessage("记录已核对，本地状态尚未清理，请稍后重试。") }
                        }
                    } else prepareRunningPlan(lifecycle)
                    return
                }
                else -> return
            }
        }
        if(automaticJournalPending) { restoreNoticeShown=false;return reconcileAutomaticJournal() }
        val snapshot=state.value
        if(snapshot.busy || snapshot.capture.active || automaticJob?.isActive==true || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))return
        val plan=preparedRunningPlan ?: return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        val grant=runGrant ?: return blockRunningPlan(RunningPlanProblem.ONLINE_EXPIRED)
        val config=snapshot.config ?: return
        if(!AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond))return blockRunningPlan(RunningPlanProblem.ONLINE_EXPIRED)
        grant.executionRequirements.blockingProblem?.let { return blockRunningPlan(it.label) }
        val selected=snapshot.previewPoints ?: return
        if(selected.selectedIds.any { it.toLongOrNull()?.let { value -> value>0 }!=true })return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        if(selected.selectedIds!=plan.route.selectedIds || selected.locked)return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        val reviewed=snapshot.localPreview ?: return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        val graph=snapshot.roadGraph ?: return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
        fun startProblem():RunningPlanProblem? {
            val current=state.value
            val now=Instant.now()
            if(!accountForeground || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                !AccountSessionRuntime.session.isCurrent(grant,now.epochSecond))return RunningPlanProblem.ONLINE_EXPIRED
            if(!hasPreciseLocation())return RunningPlanProblem.LOCATION
            val currentGraph=current.roadGraph ?: return RunningPlanProblem.PLAN_FAILED
            if(current.config!=config || currentGraph.scope!=graph.scope || current.localPreview!==reviewed ||
                current.previewPoints?.selectedIds!=selected.selectedIds || config!=RunningRoadSnapshot.canonical(grant.config))
                return RunningPlanProblem.CONFIGURATION_CHANGED
            RunningPlanRules.recheck(config,plan,now,ZoneId.of("Asia/Shanghai"))?.let { return it }
            return when(LocalRoutePreviewEngine.reviewProblem(config,current.capturedConfig,currentGraph,reviewed,current.displayFix,
                now,SystemClock.elapsedRealtime(),ZoneId.of("Asia/Shanghai"),AmapDistance())) {
                null -> null
                PreviewProblem.LOCATION_REQUIRED -> RunningPlanProblem.LOCATION
                PreviewProblem.POSITION_CHANGED -> RunningPlanProblem.PLAN_FAILED
                else -> RunningPlanProblem.CONFIGURATION_CHANGED
            }
        }
        startProblem()?.let { return blockRunningPlan(it) }
        if(!RunService.available(getApplication()))return showMessage("请开启通知后开始")
        backgroundExecution=BackgroundPolicy.unrestricted(getApplication())
        val startingGeneration=startGeneration
        mutableState.update { it.copy(busy=true,automaticRun=AutomaticRunSummary(AutomaticRunPhase.STARTING)) }
        try { RunService.start(getApplication()) } catch(_:Exception) {
            backgroundExecution=false
            mutableState.update { it.copy(busy=false,automaticRun=AutomaticRunSummary()) }
            return showMessage("无法启动运动服务")
        }
        automaticJob=viewModelScope.launch {
            var created:RunTaskLedger?=null
            try {
                val candidates=io.github.ibudaoa.domain.ConfigurationReviewer.review(config).candidates ?: error("Unknown points")
                val points=candidates.filter { it.id in plan.route.selectedIds }.associate { it.id to it.coordinate }
                val radius=ClientCheckpointRadius.meters(config) ?: error("Unknown checkpoint rule")
                val timeline=AutomaticRouteRun(plan.route,points,radius,AmapDistance(),plan.targetPaceSecondsPerKm)
                val account=AccountSessionRuntime.session.runAccountId() ?: error("Account not ready")
                val ledger=RunTaskLedger.create(automaticJournal,account,plan.route.scope.schoolId,
                    plan.route.scope.termId,plan.route.scope.zoneId,plan.route.selectedIds,true,grant.executionRequirements.gyroscopeRequired==true)
                created=ledger
                automaticJournalPending=true
                store.savePointCache(selected)
                store.savePointCache(selected.lockForExecution())
                val gateway=io.github.ibudaoa.capture.AutomaticRunGateway(AccountSessionRuntime.session,config,grant.executionRequirements)
                val controller=AutomaticRunController(ledger,timeline,gateway,grant.executionRequirements.gyroscopeRequired==true,
                    { executionAllowed() && AccountSessionRuntime.session.runAccountId()==account },
                    { startProblem()==null },{ SystemClock.elapsedRealtime() })
                automaticController=controller
                executionConfig=config.config;executionRequirements=grant.executionRequirements
                controller.persist={ saveAutomaticProgress() }
                mutableState.update { it.copy(automaticRoute=plan.route) };publishAutomatic()
                if(startingGeneration!=startGeneration)controller.pause()
                if(!controller.start()) { publishAutomatic();return@launch }
                saveAutomaticProgress()
                mutableState.update { it.copy(busy=false) };publishAutomatic()
                while(controller.summary.phase in setOf(AutomaticRunPhase.RUNNING,AutomaticRunPhase.PAUSED,AutomaticRunPhase.FINISHING)) {
                    advanceAutomatic(controller);delay(500)
                }
                releaseAutomaticIfResolved();ensureAutomaticVerification()
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) {
                runCatching { automaticController?.interrupt() };publishAutomatic()
                if(automaticController==null)mutableState.update { it.copy(automaticRun=AutomaticRunSummary(AutomaticRunPhase.FAILED,problem="PREPARATION_FAILED")) }
                showMessage("自动执行未完成，请导出诊断；不会重复提交未知结果的请求。")
            } finally {
                val unsent=created
                if(unsent!=null && unsent.canAbandonUnsent())withContext(NonCancellable) {
                    runCatching {
                        store.pointPlanningStorage.first().cache?.takeIf { it.locked }?.let { store.releaseResolvedPointCache(it) }
                        unsent.abandonUnsent();clearAutomaticState()
                    }
                }
                mutableState.update { it.copy(busy=false) };if(automaticJob===currentCoroutineContext()[Job])automaticJob=null
                automaticController?.takeIf { it.summary.phase in setOf(AutomaticRunPhase.FAILED,AutomaticRunPhase.INTERRUPTED) }
                    ?.let { resolveInterruptedAutomatic(it) }
                ensureAutomaticVerification()
            }
        }
    }
    private suspend fun releaseAutomaticIfResolved() {
        val controller=automaticController ?: return
        publishAutomatic()
        if(!automaticJournalPending)return
        if(controller.summary.phase in setOf(AutomaticRunPhase.VALID,AutomaticRunPhase.INVALID)) {
            withContext(Dispatchers.IO) {
                controller.ledger.archiveResolved()
            }
            val cache=store.pointPlanningStorage.first().cache
            if(cache?.locked==true)store.releaseResolvedPointCache(cache)
            withContext(Dispatchers.IO) { controller.ledger.releaseResolved() }
            automaticJournalPending=false
        }
    }
    fun finishAutomatic() {
        val controller=automaticController ?: return
        if(controller.summary.phase !in setOf(AutomaticRunPhase.RUNNING,AutomaticRunPhase.PAUSED))return
        if(state.value.busy || automaticJob?.isActive==true && controller.ledger.summary.writePending)return
        controller.pause()
        val previous=automaticJob
        automaticJob=viewModelScope.launch {
            previous?.cancel();previous?.join()
            mutableState.update { it.copy(busy=true) }
            try {
                when(controller.reviewFinish()) {
                    is AutomaticFinishReview.Incomplete -> discardIncompleteAutomatic(controller)
                    else -> {
                        backgroundExecution=BackgroundPolicy.unrestricted(getApplication())
                        mutableState.update { it.copy(automaticRun=it.automaticRun.copy(phase=AutomaticRunPhase.FINISHING)) }
                        RunService.start(getApplication())
                        controller.finish();publishAutomatic();releaseAutomaticIfResolved()
                    }
                }
            }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { runCatching { controller.interrupt() };publishAutomatic();showMessage("结束结果尚未确认，请核对记录。") }
            finally {
                mutableState.update { it.copy(busy=false) }
                if(automaticJob===currentCoroutineContext()[Job])automaticJob=null
                ensureAutomaticVerification()
            }
        }
    }
    private suspend fun discardIncompleteAutomatic(controller:AutomaticRunController) {
        withContext(NonCancellable) {
            val released=runCatching {
                store.pointPlanningStorage.first().cache?.takeIf { it.locked }?.let { store.releaseResolvedPointCache(it) }
                true
            }.getOrDefault(false)
            val discarded=released && runCatching { controller.discardUnfinished() }.getOrDefault(false)
            if(discarded) {
                automaticJournalPending=false;automaticController=null
                preparedRunningPlan=null;runGrant=null
                mutableState.update { it.copy(automaticRun=AutomaticRunSummary(),automaticFailureReason=null,
                    automaticNotice="本次记录未达判定标准",
                    automaticRoute=null,automaticPosition=null,session=SessionState(),
                    runningPlanSummary=RunningPlanSummary(),localPreview=null,previewPoints=null,previewSummary=null,
                    routeResult=null) }
            } else {
                runCatching { controller.interrupt() };publishAutomatic()
                showMessage("本次未能退出，请导出诊断。")
            }
        }
    }
    /** One bounded coordinator for live runs, unknown finish results and restored journals. */
    private fun ensureAutomaticVerification() {
        val ledger=automaticController?.ledger ?: restoredAutomaticLedger ?: return
        if(!automaticJournalPending)return
        if(!ledger.summary.recordBound && !ledger.canResolveFinishUnknown())return
        if(automaticJob?.isActive==true || !executionAllowed() || state.value.busy || captureFlowActive || state.value.capture.active)return
        if(automaticVerificationJob?.isActive==true)return
        if(!restoredAccountMatches(ledger)) {
            verificationWindow?.pause(SystemClock.elapsedRealtime())
            return
        }
        mutableState.update { it.copy(automaticRecoveryIssue=null) }
        val window=verificationWindow ?: RunVerificationWindow().also { verificationWindow=it }
        window.resume(SystemClock.elapsedRealtime())
        if(!ledger.summary.recordVerified)publishVerificationState(window)
        if(window.remaining(SystemClock.elapsedRealtime())==0L && !ledger.summary.recordVerified)return
        automaticVerificationJob=viewModelScope.launch {
            try {
                if(ledger.summary.recordVerified) { settleVerifiedRecord(ledger);return@launch }
                var nextQuery=0L
                while(executionAllowed() && automaticJournalPending && !ledger.summary.recordVerified) {
                    val now=SystemClock.elapsedRealtime()
                    if(window.remaining(now)==0L)break
                    if(ledger.summary.recordBound && now>=nextQuery) {
                        // Bound each read by the remaining budget. Cancellation never authorizes another write.
                        try {
                            verifyRestoredRecord(ledger,window.remaining(now))
                        } catch(e:CancellationException) { throw e }
                        catch(_:Exception) { /* A failed read remains unknown until the deadline. */ }
                        nextQuery=SystemClock.elapsedRealtime()+10_000L
                    }
                    if(!automaticJournalPending || ledger.summary.recordVerified)break
                    publishVerificationState(window)
                    delay(minOf(1_000L,window.remaining(SystemClock.elapsedRealtime()).coerceAtLeast(1)))
                }
                if(executionAllowed() && automaticJournalPending && !ledger.summary.recordVerified)
                    publishVerificationState(window)
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { showMessage("本次记录尚未完成本地整理，请稍后重试。") }
            finally {
                if(automaticVerificationJob===currentCoroutineContext()[Job])automaticVerificationJob=null
            }
        }
    }
    private fun publishVerificationState(window:RunVerificationWindow) {
        val verification=window.state(SystemClock.elapsedRealtime())
        mutableState.update { it.copy(automaticRun=it.automaticRun.copy(verification=verification)) }
        if(verification==AutomaticVerificationState.MANUAL && !finishUnknownNotified) {
            finishUnknownNotified=true
            showMessage("无法确定记录是否有效，请去步道乐跑确认")
        }
    }
    /** Leaves the resolved run and returns to the page before any plan was generated. */
    fun completeAutomatic() {
        val summary=state.value.automaticRun
        if(summary.phase !in setOf(AutomaticRunPhase.VALID,AutomaticRunPhase.INVALID))return
        if(state.value.busy)return
        if(automaticJournalPending) { ensureAutomaticVerification();showMessage("本次记录尚未完成本地整理，请稍后重试。");return }
        automaticVerificationJob?.cancel();automaticVerificationJob=null
        automaticController=null;restoredAutomaticLedger=null;verificationWindow=null;finishUnknownNotified=false
        preparedRunningPlan=null;runGrant=null
        mutableState.update { it.copy(automaticRestoring=false,automaticRun=AutomaticRunSummary(),automaticFailureReason=null,automaticNotice=null,
            automaticRoute=null,automaticPosition=null,session=SessionState(),
            runningPlanSummary=RunningPlanSummary(),localPreview=null,previewPoints=null,previewSummary=null,
            routeResult=null) }
    }
    fun dismissAutomaticNotice() {
        if(state.value.automaticNotice==null)return
        mutableState.update { it.copy(automaticNotice=null) }
    }
    fun onAutomaticForegroundReturned() {
        val controller=automaticController
        if(controller!=null || automaticJournalPending)AccountSessionRuntime.session.onForeground()
        if(controller!=null) {
            controller.returned()
            ensureAutomaticVerification()
            if(controller.summary.phase in setOf(AutomaticRunPhase.AWAITING_VERDICT,AutomaticRunPhase.INTERRUPTED)) {
                controller.returned();publishAutomatic()
                if(controller.summary.phase==AutomaticRunPhase.INTERRUPTED) resolveInterruptedAutomatic(controller)
                else ensureAutomaticVerification()
            }
            return
        }
        reconcilePendingAutomatic()
    }
    fun interruptAutomatic() {
        verificationWindow?.pause(SystemClock.elapsedRealtime())
        automaticVerificationJob?.cancel();automaticVerificationJob=null
        restoredAutomaticLedger?.background()
        val controller=automaticController
        if(controller==null) { automaticJob?.cancel();return }
        if(controller.summary.phase in setOf(AutomaticRunPhase.VALID,AutomaticRunPhase.INVALID))return
        runCatching { controller.interrupt() };automaticJob?.cancel();publishAutomatic()
        AccountSessionRuntime.session.onBackground()
    }
    /** The finish write may already have produced a record, so the user decides after checking the official client. */
    fun discardUnconfirmedAutomatic() = resolveUnconfirmedFinish(discard=true)
    fun archiveConfirmedAutomatic() = resolveUnconfirmedFinish(discard=false)
    private fun resolveUnconfirmedFinish(discard:Boolean) {
        if(state.value.busy || automaticJob?.isActive==true || automaticVerificationJob?.isActive==true ||
            !accountForeground || !state.value.automaticRun.manualConfirmationAvailable ||
            verificationWindow?.remaining(SystemClock.elapsedRealtime())!=0L)return
        automaticJob=viewModelScope.launch {
            mutableState.update { it.copy(busy=true) }
            try {
                val ledger=automaticController?.ledger ?: openRestoredLedger()
                if(ledger==null) { clearAutomaticState();return@launch }
                ledger.foreground()
                if(!restoredAccountMatches(ledger))return@launch
                if(!ledger.canResolveUnconfirmed()) { showMessage("任务状态已变化，请重新打开应用后再试。");return@launch }
                withContext(NonCancellable) {
                    releasePointLock()
                    withContext(Dispatchers.IO) { if(discard) ledger.discardUnconfirmed() else ledger.archiveUserReportedValid() }
                    clearAutomaticState()
                }
                showMessage(if(discard) "本次本地任务已丢弃，平台记录未改动。"
                    else "已按你确认有效的结果归档本次本地任务。")
            } catch(_:Exception) { showMessage("本地任务未能处理，请重试或导出诊断。") }
            finally { mutableState.update { it.copy(busy=false) };if(automaticJob===currentCoroutineContext()[Job])automaticJob=null }
        }
    }
    /** No record was bound and no finish write was sent, so nothing can ever be verified: drop it instead of blocking. */
    private fun resolveInterruptedAutomatic(controller:AutomaticRunController) {
        val summary=controller.summary
        when {
            summary.recordBound -> ensureAutomaticVerification()
            summary.pendingWrite==RunWrite.FINISH.name -> ensureAutomaticVerification()
            else -> discardInterruptedAutomatic(controller)
        }
    }
    private fun discardInterruptedAutomatic(controller:AutomaticRunController) {
        if(state.value.busy || automaticJob?.isActive==true)return
        automaticJob=viewModelScope.launch {
            mutableState.update { it.copy(busy=true) }
            try {
                controller.ledger.foreground()
                if(!controller.ledger.canDiscardUnverifiable()) { showMessage("任务状态已变化，请重新打开应用后再试。");return@launch }
                withContext(NonCancellable) {
                    discardInterruptedLocal(controller.ledger,::releasePointLock)
                    clearAutomaticState()
                }
                showMessage("上次任务已中断，已清理本地状态。")
            } catch(_:Exception) { recoveryIssue("清理未完成，请重试。") }
            finally { mutableState.update { it.copy(busy=false) };if(automaticJob===currentCoroutineContext()[Job])automaticJob=null }
        }
    }
    private fun reconcilePendingAutomatic() {
        if(!automaticJournalChecked || !automaticJournalPending || !accountForeground || automaticController!=null)return
        val snapshot=state.value
        val account=AccountSessionRuntime.session.runAccountId()
        val ready=snapshot.loaded && !captureFlowActive && !snapshot.capture.active && !resettingDamagedJournal
        if(!recoveryGate.claim(Triple(account ?: 0,snapshot.config,snapshot.connectionEpoch),ready,
            snapshot.busy || automaticJob?.isActive==true))return
        reconcileAutomaticJournal()
    }
    private fun reconcileAutomaticJournal() {
        if(state.value.busy || automaticJob?.isActive==true)return
        automaticJob=viewModelScope.launch {
            mutableState.update { it.copy(busy=true) }
            try {
                val ledger=openRestoredLedger() ?: return@launch
                publishRestoredSummary(ledger)
                when(ledger.recoveryAction()) {
                    RunRecoveryAction.VERIFY -> {
                        if(!restoredAccountMatches(ledger))return@launch
                        mutableState.update { it.copy(automaticRecoveryIssue=null) }
                    }
                    RunRecoveryAction.DISCARD_LOCAL -> discardRestoredLocal(ledger)
                    RunRecoveryAction.RESTORE_PAUSED -> {
                        if(!restoredAccountMatches(ledger))return@launch
                        val saved=ledger.execution()!!
                        val config=state.value.config
                        if(config==null || config.config!=saved["config"]) {
                            recoveryIssue("学校配置与上次任务不一致，请重新连接原账号后重试。")
                            return@launch
                        }
                        // Incomplete execution snapshots can be abandoned only before FINISH.
                        val restored=runCatching {
                            val requirements=restoreRequirements(saved.getValue("requirements").jsonObject)
                            check(requirements.automaticSupported)
                            val timeline=AutomaticRouteRun.restore(saved.getValue("timeline").jsonObject,AmapDistance(),SystemClock.elapsedRealtime())
                            saved.getValue("lastUpload").jsonPrimitive.long
                            saved.getValue("ack").jsonArray.forEach { value -> value.jsonPrimitive.content }
                            requirements to timeline
                        }.getOrElse { discardRestoredLocal(ledger);return@launch }
                        val requirements=restored.first
                        val timeline=restored.second
                        ledger.restorePaused()
                        val account=ledger.requestContext().account
                        val controller=AutomaticRunController(ledger,timeline,
                            io.github.ibudaoa.capture.AutomaticRunGateway(AccountSessionRuntime.session,config,requirements),requirements.gyroscopeRequired==true,
                            { executionAllowed() && AccountSessionRuntime.session.runAccountId()==account },{ state.value.config==config },{ SystemClock.elapsedRealtime() })
                        controller.restoreExecution(saved)
                        automaticController=controller;executionConfig=config.config;executionRequirements=requirements
                        controller.persist={ saveAutomaticProgress() }
                        restoredAutomaticLedger=null
                        mutableState.update { it.copy(automaticRestoring=false,automaticRecoveryIssue=null,automaticRoute=timeline.route,automaticPosition=timeline.current()?.coordinate) };publishAutomatic()
                        automaticJob=viewModelScope.launch {
                            try {
                                while(automaticController===controller && controller.summary.phase in setOf(AutomaticRunPhase.RUNNING,AutomaticRunPhase.PAUSED,AutomaticRunPhase.FINISHING)) {
                                    advanceAutomatic(controller);delay(500)
                                }
                                releaseAutomaticIfResolved()
                            } catch(e:CancellationException) { throw e }
                            catch(_:Exception) { interruptAutomatic();showMessage("任务已停止推进，原记录已保留") }
                            finally {
                                if(automaticJob===currentCoroutineContext()[Job])automaticJob=null
                                if(controller.summary.phase==AutomaticRunPhase.INTERRUPTED)resolveInterruptedAutomatic(controller)
                                ensureAutomaticVerification()
                            }
                        }
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(_:RunJournalInvalid) {
                mutableState.update { it.copy(automaticJournalDamaged=true) }
                recoveryIssue("保存的本地任务已损坏，无法自动恢复。")
            } catch(_:Exception) {
                recoveryIssue("恢复或清理未完成，请重试；原任务仍保留。")
            }
            finally { if(automaticJob===currentCoroutineContext()[Job])automaticJob=null;mutableState.update { it.copy(busy=false,automaticRestoring=false) };ensureAutomaticVerification() }
        }
    }
    private suspend fun openRestoredLedger():RunTaskLedger? {
        if(!automaticJournalPending)return null
        restoredAutomaticLedger?.let { it.foreground();return it }
        val ledger=withContext(Dispatchers.IO) { RunTaskLedger.restoreLocal(automaticJournal) }
        if(ledger==null) { releasePointLock();clearAutomaticState();return null }
        ledger.foreground();restoredAutomaticLedger=ledger;return ledger
    }
    private fun recoveryIssue(message:String) {
        mutableState.update { it.copy(automaticRecoveryIssue=message) }
        if(!restoreNoticeShown) { restoreNoticeShown=true;showMessage(message) }
    }
    private fun restoredAccountMatches(ledger:RunTaskLedger):Boolean {
        val account=AccountSessionRuntime.session.runAccountId()
        if(account==ledger.requestContext().account)return true
        recoveryIssue(if(account==null) "请重新连接原账号，再恢复或核验本次任务。"
            else "当前账号与上次任务不一致，请重新连接原账号。")
        return false
    }
    private suspend fun discardRestoredLocal(ledger:RunTaskLedger) {
        check(ledger.canDiscardUnverifiable())
        withContext(NonCancellable) {
            discardInterruptedLocal(ledger,::releasePointLock)
            clearAutomaticState()
        }
        showMessage("上次任务已中断，已清理本地状态。")
    }
    /** Called only after the UI has confirmed loss of an unreadable local checkpoint. */
    fun clearDamagedAutomatic() {
        if(!state.value.automaticJournalDamaged || state.value.busy || automaticJob?.isActive==true || automaticController!=null)return
        resettingDamagedJournal=true
        automaticJob=viewModelScope.launch {
            mutableState.update { it.copy(busy=true) }
            try {
                withContext(NonCancellable) {
                    releasePointLock()
                    withContext(Dispatchers.IO) { automaticJournal.clear() }
                    clearAutomaticState()
                }
                showMessage("已清除损坏的本地任务，平台记录未改动。")
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { recoveryIssue("清理未完成，请重试。") }
            finally {
                if(automaticJob===currentCoroutineContext()[Job])automaticJob=null
                mutableState.update { it.copy(busy=false,automaticRestoring=false) }
                resettingDamagedJournal=false
            }
        }
    }
    private suspend fun releasePointLock() {
        store.pointPlanningStorage.first().cache?.takeIf { it.locked }?.let { store.releaseResolvedPointCache(it) }
    }
    private fun clearAutomaticState() {
        automaticVerificationJob?.cancel();automaticVerificationJob=null
        verificationWindow=null;restoredAutomaticLedger=null
        recoveryGate.reset()
        automaticController=null;automaticJournalPending=false;preparedRunningPlan=null;runGrant=null
        finishUnknownNotified=false;restoreNoticeShown=false
        mutableState.update { it.copy(automaticRestoring=false,automaticJournalDamaged=false,automaticRecoveryIssue=null,automaticRun=AutomaticRunSummary(),automaticFailureReason=null,automaticNotice=null,
            automaticRoute=null,automaticPosition=null,session=SessionState(),runningPlanSummary=RunningPlanSummary(),
            localPreview=null,previewPoints=null,previewSummary=null,routeResult=null) }
    }
    private fun publishRestoredSummary(ledger:RunTaskLedger) {
        mutableState.update { it.copy(automaticRun=it.automaticRun.copy(platformStarted=ledger.summary.platformStarted,recordBound=ledger.summary.recordBound,pendingWrite=ledger.pendingWrite()?.name,finishStage=ledger.finishStage(),identityChecks=ledger.identityChecks(),
            ruleProblems=ledger.completionChecks(),acknowledgedPoints=ledger.acknowledgedPoints(),
            problem=ledger.materialProblem()?.let { "MATERIAL_${it.name}" } ?: ledger.lastVerdict()?.let { "RECORD_$it" })) }
    }
    private fun queryAutomatic() {
        val controller=automaticController ?: return
        controller.returned()
        if(!controller.summary.recordBound)resolveInterruptedAutomatic(controller)
        else ensureAutomaticVerification()
    }
    private suspend fun verifyRestoredRecord(ledger:RunTaskLedger,budgetMillis:Long) {
        val context=ledger.requestContext()
        val gateway=io.github.ibudaoa.capture.RunRecordReader(AccountSessionRuntime.session)
        // Apply the deadline to the read only. A confirmed verdict must finish local cleanup.
        val body=kotlinx.coroutines.withTimeoutOrNull(budgetMillis) { gateway.record(context,ledger.expectedRecord()) } ?: return
        val result=try {
            if(!executionAllowed() || AccountSessionRuntime.session.runAccountId()!=context.account)return
            ledger.verifyRecord(body)
        } finally { body.fill(0) }
        mutableState.update { it.copy(
            automaticFailureReason=ledger.failureReasonForDisplay(),
            automaticRun=it.automaticRun.copy(identityChecks=ledger.identityChecks(),problem="RECORD_${result.verdict.name}",
                serverPointCount=ledger.serverPointCount(),serverStatus=ledger.serverRecordStatus())) }
        if(result.identityMatched && result.verdict in setOf(RunRecordVerdict.VALID,RunRecordVerdict.INVALID))
            settleVerifiedRecord(ledger)
    }
    private suspend fun settleVerifiedRecord(ledger:RunTaskLedger) = withContext(NonCancellable) {
        val valid=ledger.summary.phase==RunTaskPhase.VALID
        val reason=ledger.failureReasonForDisplay()
        // Publish the platform verdict even if disk cleanup needs a later retry; never offer manual override.
        mutableState.update { current -> current.copy(
            session=SessionState(if(valid)io.github.ibudaoa.domain.SessionPhase.VALID else io.github.ibudaoa.domain.SessionPhase.INVALID),
            automaticFailureReason=reason,
            automaticNotice=if(!valid && current.automaticRun.phase!=AutomaticRunPhase.INVALID)
                reason?.takeIf { it.isNotBlank() }?.let { "本次记录未达判定标准：$it" } ?: "本次记录未达判定标准"
                else current.automaticNotice,
            automaticRun=current.automaticRun.copy(phase=if(valid)AutomaticRunPhase.VALID else AutomaticRunPhase.INVALID,
                recordBound=true,recordVerified=true,verification=AutomaticVerificationState.WAITING)) }
        withContext(Dispatchers.IO) { ledger.archiveResolved() }
        releasePointLock()
        withContext(Dispatchers.IO) { ledger.releaseResolved() }
        automaticJournalPending=false
    }

    fun prepareLocalPreview() {
        val snapshot = state.value
        if (snapshot.busy || snapshot.capture.active || !snapshot.mapKeyAvailable || !snapshot.mapConsent || roadJob != null) return
        val config = snapshot.config ?: return
        val graph = snapshot.roadGraph ?: return
        preparingRun=false;runGrant=null;preparedRunningPlan=null
        mutableState.update { it.copy(runningPlanSummary=RunningPlanSummary()) }
        mutableState.update { it.copy(busy = true, localPreview = null) }
        previewJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    LocalRoutePreviewEngine.prepare(config,snapshot.capturedConfig,graph,snapshot.displayFix,
                        snapshot.previewPoints,Instant.now(),SystemClock.elapsedRealtime(),ZoneId.of("Asia/Shanghai"),AmapDistance())
                }
                if (state.value.config != config || state.value.roadGraph !== graph) return@launch
                when (result) {
                    is PreviewPreparation.Ready -> {
                        mutableState.update { it.copy(localPreview=result.preview,previewPoints=result.preview.points) }
                        buildValidatedPreview()
                    }
                    is PreviewPreparation.Blocked -> {
                        mutableState.update { it.copy(previewSummary=LocalPreviewSummary(graph.scope,PreviewPhase.BLOCKED,
                            problem=result.problem,pointProblem=result.pointProblem)) }
                        blockRunningPlan(when (result.problem) {
                            PreviewProblem.LOCATION_REQUIRED, PreviewProblem.POSITION_CHANGED -> RunningPlanProblem.LOCATION
                            PreviewProblem.POINT_SELECTION -> RunningPlanProblem.POINT_SELECTION
                            else -> RunningPlanProblem.PLAN_FAILED
                        })
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            finally { mutableState.update { it.copy(busy=false) }; previewJob=null }
        }
    }

    private suspend fun buildValidatedPreview() {
        val snapshot = state.value
        val config=snapshot.config ?: return
        val graph=snapshot.roadGraph ?: return
        val preview=snapshot.localPreview ?: return
        try {
            val (updated,summary)=withContext(Dispatchers.Default) {
                LocalRoutePreviewEngine.validateAndBuild(config,snapshot.capturedConfig,graph,preview,snapshot.displayFix,
                    Instant.now(),SystemClock.elapsedRealtime(),ZoneId.of("Asia/Shanghai"),AmapDistance())
            }
            if (state.value.config != config || state.value.roadGraph !== graph || state.value.localPreview !== preview) return
            val after=LocalRoutePreviewEngine.reviewProblem(config,state.value.capturedConfig,graph,preview,state.value.displayFix,
                Instant.now(),SystemClock.elapsedRealtime(),ZoneId.of("Asia/Shanghai"),AmapDistance())
            if (after != null) {
                if(preparingRun) return blockRunningPlan(if(after in setOf(PreviewProblem.LOCATION_REQUIRED,PreviewProblem.POSITION_CHANGED))
                    RunningPlanProblem.LOCATION else RunningPlanProblem.PLAN_FAILED)
                mutableState.update { it.copy(localPreview=null,previewSummary=LocalPreviewSummary(graph.scope,PreviewPhase.BLOCKED,
                    preview.points.selectedIds.size,problem=after)) }
                return
            }
            if(preparingRun) {
                val grant=runGrant
                if(grant==null || !AccountSessionRuntime.session.isCurrent(grant,Instant.now().epochSecond))
                    return blockRunningPlan(RunningPlanProblem.ONLINE_EXPIRED)
                val route=updated?.route ?: run {
                    mutableState.update { it.copy(localPreview=updated, previewSummary=summary) }
                    return blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
                }
                val (plan,planSummary)=RunningPlanRules.create(config,route,Instant.now(),ZoneId.of("Asia/Shanghai"))
                preparedRunningPlan=plan;preparingRun=false
                mutableState.update { it.copy(localPreview=updated,previewSummary=summary,runningPlanSummary=planSummary) }
                return
            }
            mutableState.update { it.copy(localPreview=updated,previewSummary=summary) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if(preparingRun) blockRunningPlan(RunningPlanProblem.PLAN_FAILED)
            else mutableState.update { it.copy(localPreview=null) }
        }
        finally { mutableState.update { it.copy(busy=false) }; previewJob=null }
    }

    fun acknowledgePreparation() {
        if (!state.value.mapKeyAvailable) return showMessage("请先配置高德 Key。")
        operation { store.acknowledgePreparation() }
    }

    fun saveMapKey(input: String, onResult: (Boolean) -> Unit) {
        val snapshot = state.value
        if (snapshot.busy || snapshot.capture.active || snapshot.automaticRun.blocksExternalUi ||
            snapshot.mapKeyStatus == MapKeyStatus.LOADING || MapKeys.normalize(input) == null) {
            onResult(false)
            return
        }
        operation {
            val status = try {
                MapKeys.save(getApplication(), input)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onResult(false)
                return@operation
            }
            mutableState.update {
                it.copy(mapKeyStatus = status, mapKeyAvailable = true,
                    roadProviderFailure = if (status == MapKeyStatus.RESTART_REQUIRED) it.roadProviderFailure else null)
            }
            onResult(true)
            showMessage(if (status == MapKeyStatus.RESTART_REQUIRED) status.label else "高德 Key 已保存。")
        }
    }

    private fun hasPreciseLocation(): Boolean = getApplication<Application>().checkSelfPermission(
        android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun onLocationStartup() {
        mutableState.update { it.copy(locationCheckCycle = it.locationCheckCycle + 1, locationStartupPending = true) }
        refreshLocationPermission()
    }

    fun acknowledgeLocationStartup() {
        mutableState.update { it.copy(locationStartupPending = false) }
    }

    fun refreshLocationPermission() {
        val granted = hasPreciseLocation()
        mutableState.update { it.copy(locationGranted = granted) }
    }

    fun setMapConsent(agreed: Boolean) = operation("地图授权状态未能保存，请重试。") {
        store.setMapConsent(agreed)
    }

    fun continueAccountReadCheck() = requestCapture(CapturePurpose.ACCOUNT_READ_CHECK)
    fun continueAccountSession() {
        if(automaticController?.summary?.phase in setOf(AutomaticRunPhase.STARTING,AutomaticRunPhase.RUNNING,AutomaticRunPhase.PAUSED,AutomaticRunPhase.FINISHING))
            return
        requestCapture(CapturePurpose.ACCOUNT_SESSION)
    }
    fun disconnectAccountSession() = operation("当前自动任务尚未核对，不能退出账号。") {
        check(!automaticTaskOpen())
        withContext(Dispatchers.IO) { AccountSessionRuntime.initialize(getApplication());AccountSessionRuntime.session.clear() }
    }
    fun verifyAccountSession() {
        if(automaticController?.summary?.blocksExternalUi==true)return
        verifyIdleAccountSession()
    }
    private fun verifyIdleAccountSession() = operation("账号核对未完成，请稍后重试。") {
        if(automaticController?.summary?.blocksExternalUi==true)return@operation
        withContext(Dispatchers.IO) { AccountSessionRuntime.initialize(getApplication()) }
        CaptureVpnService.stopOwned(getApplication())
        var remaining=60
        while(CaptureVpnService.running && remaining-->0) delay(50)
        if(CaptureVpnService.running) {
            return@operation
        }
        withContext(Dispatchers.IO) {
            if(automaticController?.summary?.blocksExternalUi==true)return@withContext
            AccountSessionRuntime.session.read(AccountReadTransport(maintenance=true),System.currentTimeMillis()/1000,
                100_000+java.security.SecureRandom().nextInt(900_000),state.value.config)
        }
    }
    private fun resumeAccount() {
        if(!accountForeground || accountResumeJob?.isActive==true) return
        accountResumeJob=viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AccountSessionRuntime.initialize(getApplication())
                if (accountForeground) AccountSessionRuntime.session.onForeground()
            }
            val completedCapture = state.value.capture
            if (completedCapture.phase == CapturePhase.CAPTURED && completedCapture.purpose == CapturePurpose.ACCOUNT_SESSION &&
                completedCapture.generation != completedCaptureReturnGeneration &&
                AccountSessionRuntime.session.state.value.acquisition?.readAccepted == true) {
                completedCaptureReturnGeneration = completedCapture.generation
                captureFlowActive = false
                reconcilePendingAutomatic();ensureAutomaticVerification()
                return@launch // This acquisition just verified and saved the same login and school.
            }
            var remaining=100
            while(accountForeground && state.value.busy && remaining-->0) delay(50)
            // An explicit connection can be awaiting system VPN consent before the service
            // publishes STARTING. Automatic account verification must not stop that start.
            if (captureFlowActive && state.value.capture.phase != CapturePhase.CAPTURED) return@launch
            val account=AccountSessionRuntime.session.state.value
            if(accountForeground && !state.value.capture.active && (account.phase==io.github.ibudaoa.capture.AccountSessionPhase.RESTORED ||
                account.phase==io.github.ibudaoa.capture.AccountSessionPhase.READY && account.lastRead==null)) verifyAccountSession()
        }
    }
    fun continueCapture() {
        if(automaticController?.summary?.blocksExternalUi==true || automaticJob?.isActive==true)return showMessage("当前任务正在执行或恢复，请稍后连接账号。")
        requestCapture(CapturePurpose.ACCOUNT_SESSION)
    }

    fun reconnectAccount() {
        if(automaticController?.summary?.blocksExternalUi==true || automaticJob?.isActive==true)return showMessage("当前任务正在执行或恢复，请稍后连接账号。")
        requestCapture(CapturePurpose.ACCOUNT_SESSION,forceCapture=true)
    }

    fun openCertificateSetup() {
        if (state.value.busy || state.value.capture.active) return
        captureFlowActive = true
        certificateCheckJob?.cancel()
        val generation = certificateGate.begin()
        operation("证书未能保存，请重试。") {
            mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.SAVING) }
            val file = try {
                withContext(Dispatchers.IO) { certificateDownloads.ensure(certificates.root().encoded) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                if (certificateGate.accepts(generation))
                    mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.SAVE_FAILED) }
                return@operation
            }
            if (!certificateGate.accepts(generation) || !captureFlowActive) return@operation
            mutableState.update { it.copy(certificateFileName = file.fileName,
                certificateSetup = CertificateSetupPhase.WAITING_INSTALL) }
            if (certificateGate.waiting(generation)) sendCaptureAction(CaptureAction.OPEN_CERTIFICATE_SETTINGS)
        }
    }

    private fun requestCapture(purpose: CapturePurpose, forceCapture:Boolean=false) {
        if (state.value.busy || purpose!=CapturePurpose.ACCOUNT_SESSION && roadJob != null) return
        if (!state.value.capture.active) requestedCapturePurpose=purpose
        if(purpose==CapturePurpose.ACCOUNT_SESSION && automaticJournalPending) {
            automaticVerificationJob?.cancel();automaticVerificationJob=null
            verificationWindow?.pause(SystemClock.elapsedRealtime())
            recoveryGate.reset()
        }
        captureFlowActive = true
        certificateCheckJob?.cancel()
        val setupGeneration = certificateGate.begin()
        operation("准备连接未完成，请返回后重试。") {
            if (state.value.capture.active) {
                if (state.value.capture.phase == CapturePhase.LISTENING) sendCaptureAction(CaptureAction.OPEN_OFFICIAL)
                return@operation
            }
            if (purpose!=CapturePurpose.ACCOUNT_READ_CHECK) store.acknowledgePreparation()
            // A confirmed retained session can fill school data without reopening a VPN.
            if (purpose == CapturePurpose.ACCOUNT_SESSION && accountForeground && !forceCapture) {
                val recovery = withContext(Dispatchers.IO) {
                    AccountSessionRuntime.initialize(getApplication())
                    val session = AccountSessionRuntime.session
                    if (accountForeground && certificateGate.accepts(setupGeneration)) session.onForeground()
                    val account = session.state.value
                    if (account.available && account.protocolReady) {
                        session.read(AccountReadTransport(maintenance=true, trace={event ->
                            android.util.Log.i("CaptureStage","setup=$setupGeneration stage=${event.stage.name} code=${event.failure.name} ms=${event.millis}")
                        }), Instant.now().epochSecond,
                            100_000+java.security.SecureRandom().nextInt(900_000),state.value.config)
                    }
                    val verified=session.verifiedSchool(Instant.now().epochSecond)
                    verified to io.github.ibudaoa.capture.AccountRecoveryPolicy.decide(session.state.value,verified!=null)
                }
                if (!certificateGate.accepts(setupGeneration) || !captureFlowActive || !accountForeground) return@operation
                val restored=recovery.first
                if (recovery.second == io.github.ibudaoa.capture.AccountRecovery.RETRY_READ) {
                    captureFlowActive=false;certificateGate.cancel()
                    val failed=CaptureRuntime.begin(purpose)
                    CaptureRuntime.update(failed) { it.copy(phase=CapturePhase.ERROR,problem=CaptureProblem.NETWORK,
                        message="账号读取暂未完成，请重试；已有登录和学校资料已保留。") }
                    return@operation
                }
                if (restored != null) {
                    withContext(Dispatchers.IO) { store.saveCapturedAccountSchool(restored.config) }
                    if (!certificateGate.accepts(setupGeneration) || !captureFlowActive) return@operation
                    captureFlowActive=false
                    certificateGate.cancel()
                    val reusedGeneration = CaptureRuntime.begin(purpose)
                    completedCaptureReturnGeneration = reusedGeneration
                    CaptureRuntime.update(reusedGeneration) { it.copy(phase=CapturePhase.CAPTURED,
                        config=restored.config,accountRead=AccountSessionRuntime.session.state.value.lastRead,
                        message="已恢复账号并读取学校资料。") }
                    mutableState.update { it.copy(certificateSetup=CertificateSetupPhase.INSTALLED) }
                    return@operation
                }
            }
            if (!certificateGate.accepts(setupGeneration) || !captureFlowActive) return@operation
            mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.CHECKING) }
            val trusted = try { withContext(Dispatchers.IO) { certificates.isInstalled() } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                if (certificateGate.accepts(setupGeneration)) mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.CHECK_FAILED) }
                return@operation
            }
            if (!certificateGate.accepts(setupGeneration) || !captureFlowActive) return@operation
            mutableState.update { it.copy(certificateTrusted = trusted) }
            if (trusted) {
                mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.INSTALLED) }
                if (certificateGate.installed(setupGeneration)) sendCaptureAction(CaptureAction.REQUEST_VPN)
            } else {
                mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.SAVING) }
                val file = try { withContext(Dispatchers.IO) { certificateDownloads.ensure(certificates.root().encoded) } }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) {
                    if (certificateGate.accepts(setupGeneration)) mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.SAVE_FAILED) }
                    return@operation
                }
                if (!certificateGate.accepts(setupGeneration) || !captureFlowActive) return@operation
                mutableState.update { it.copy(certificateFileName = file.fileName, certificateSetup = CertificateSetupPhase.WAITING_INSTALL) }
                if (certificateGate.waiting(setupGeneration)) sendCaptureAction(CaptureAction.OPEN_CERTIFICATE_SETTINGS)
            }
        }
    }

    fun continuePreparation(lifecycle: Lifecycle) {
        val snapshot = state.value
        if (snapshot.busy || roadJob != null) return
        if (snapshot.capture.active) { requestCapture(snapshot.capture.purpose);return }
        if (snapshot.capture.phase == CapturePhase.ERROR) { requestCapture(requestedCapturePurpose);return }
        if (needsCertificateSetup(snapshot.certificateSetup, snapshot.capturedConfig, snapshot.certificateTrusted, snapshot.capture.active)) {
            requestCapture(requestedCapturePurpose)
            return
        }
        if (snapshot.accountSession.phase == io.github.ibudaoa.capture.AccountSessionPhase.RECONNECT_REQUIRED ||
            snapshot.preparationCompleted && snapshot.accountStorageLoaded && snapshot.accountSession.phase in setOf(
                io.github.ibudaoa.capture.AccountSessionPhase.EMPTY, io.github.ibudaoa.capture.AccountSessionPhase.CLEARED,
                io.github.ibudaoa.capture.AccountSessionPhase.FAILED)) {
            continueCapture();return
        }
        if (snapshot.preparationRoadsReady) return
        if (!snapshot.manualGaps?.indices.isNullOrEmpty() || !snapshot.reviewedDirections?.reversible.isNullOrEmpty())
            return mutableState.update { it.copy(preparationError = "当前道路含手动确认，无法自动重新核对。") }
        if (!snapshot.capturedConfig || snapshot.captureRevision != DiagnosticStore.CURRENT_CAPTURE_REVISION) {
            continueCapture()
            return
        }
        val config = snapshot.config ?: return
        if (!hasPreciseLocation() || !snapshot.mapConsent || !snapshot.mapKeyAvailable || snapshot.capture.active) return
        val plan = runCatching { RoadBatchPlan.create(config, snapshot.connectionEpoch) }.getOrNull()
            ?: return mutableState.update { it.copy(preparationError = "当前学校配置暂时无法核对道路，请重试。") }
        CaptureVpnService.stopOwned(getApplication())
        mutableState.update { it.copy(busy = true, preparationError = null, roadProviderFailure = null,
            roadReport = RoadBatchReport(plan.scope, RoadBatchPhase.RUNNING, plan.candidateCount, plan.requests.size),
            roadEvidence = null, roadGraph = null, routeResult = null) }
        roadJob = viewModelScope.launch {
            val observations = mutableListOf<CandidateRoadEvidence>()
            var storedPoints = 0
            try {
                // A process death must never resurrect the previous attempt as the current completed result.
                store.saveRoadReport(state.value.roadReport!!.copy(phase = RoadBatchPhase.INTERRUPTED))
                withTimeout(120_000) {
                    RoadBatchRunner.run(plan, AmapDistance(), probe = { request ->
                        try {
                            RoadLinkOutcome.Received(AmapWalkingRoadSource(getApplication()).probe(request, true, lifecycle))
                        } catch (e: RoadProbeException) {
                            val failure = when (e.reason) {
                                RoadProbeFailure.EMPTY_RESULT -> RoadLinkFailure.NO_ROUTE
                                RoadProbeFailure.AUTHORIZATION -> RoadLinkFailure.AUTHORIZATION
                                RoadProbeFailure.QUOTA -> RoadLinkFailure.QUOTA
                                RoadProbeFailure.NETWORK -> RoadLinkFailure.NETWORK
                                RoadProbeFailure.MISMATCHED_QUERY, RoadProbeFailure.TOO_COMPLEX -> RoadLinkFailure.INVALID_REPLY
                                else -> RoadLinkFailure.SDK_ERROR
                            }
                            if (failure in setOf(RoadLinkFailure.AUTHORIZATION, RoadLinkFailure.QUOTA, RoadLinkFailure.NETWORK) &&
                                state.value.connectionEpoch == snapshot.connectionEpoch && state.value.config == config)
                                mutableState.update { it.copy(roadProviderFailure = failure) }
                            RoadLinkOutcome.Failed(failure)
                        }
                    }, publish = { report ->
                        if (state.value.connectionEpoch == snapshot.connectionEpoch && state.value.config == config)
                            mutableState.update { it.copy(roadReport = report) }
                    }, observe = { request, leg ->
                        val count = leg.steps.sumOf { it.size }
                        if (storedPoints + count <= RoadEvidenceCodec.MAX_POINTS &&
                            state.value.connectionEpoch == snapshot.connectionEpoch && state.value.config == config) {
                            observations.add(CandidateRoadEvidence(request.fromId, request.toId,
                                WalkingLeg(leg.distanceMeters, leg.steps.map { it.toList() })))
                            storedPoints += count
                            val evidence = RoadEvidenceSnapshot(plan.scope, observations.toList())
                            mutableState.update { it.copy(roadEvidence = evidence) }
                        }
                    })
                }
            } catch (_: TimeoutCancellationException) {
                mutableState.update { current ->
                    if (current.roadReport?.scope == plan.scope) current.copy(
                        roadReport = current.roadReport.copy(phase = RoadBatchPhase.FAILED)) else current
                }
            } catch (_: CancellationException) {
                mutableState.update { current ->
                    if (current.roadReport?.scope == plan.scope) current.copy(
                        roadReport = current.roadReport.copy(phase = RoadBatchPhase.INTERRUPTED)) else current
                }
            } catch (_: Exception) {
                mutableState.update { current ->
                    if (current.roadReport?.scope == plan.scope) current.copy(
                        roadReport = current.roadReport.copy(phase = RoadBatchPhase.FAILED)) else current
                }
            } finally {
                var report = state.value.roadReport?.takeIf { it.scope == plan.scope }
                val evidence = state.value.roadEvidence?.takeIf { it.scope == plan.scope }
                if (report?.phase == RoadBatchPhase.COMPLETE &&
                    !io.github.ibudaoa.domain.PreparationRoads.ready(config, snapshot.connectionEpoch, report, evidence)) {
                    report = report?.copy(phase = RoadBatchPhase.FAILED)
                    mutableState.update { it.copy(roadReport = report) }
                }
                val finalReport = report
                withContext(NonCancellable) {
                    if (finalReport != null) runCatching { store.saveRoadCheck(finalReport, evidence) }.onFailure {
                        val failedReport = finalReport.copy(phase = RoadBatchPhase.FAILED)
                        mutableState.update { it.copy(roadReport = failedReport, preparationError = "道路资料未能保存，请重试。") }
                        // Keep the safe summary if private geometry is too large or invalid.
                        mutableState.update { current ->
                            if (current.roadEvidence?.scope == plan.scope) current.copy(roadEvidence = null, roadGraph = null, routeResult = null) else current
                        }
                        runCatching { store.saveRoadReport(failedReport) }.onFailure {
                            showMessage("道路检查结果未能保存；请确认当前配置未变更。")
                        }
                    }
                }
                roadJob = null
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    fun cancelRoadCheck() { roadJob?.cancel() }

    /** Explicit, foreground-only checks of gaps from already cached campus candidate roads. */
    fun confirmAllRoadConnectionsAndDirections() {
        val plan = state.value.gapPlan ?: return
        operation("道路确认未能保存，原有数据已保留。") {
            store.confirmAllRoadConnectionsAndDirections(plan)
            showMessage("道路连接及往返确认已保存，请重新生成运行计划。")
        }
    }

    fun confirmAllReviewedDirections() {
        val graph = state.value.baseRoadGraph ?: return
        operation("往返道路未能保存，请重新检查当前道路。") {
            store.setAllReviewedDirections(graph.scope, graph.fingerprint)
        }
    }

    fun setReviewedDirection(pair: Pair<String, String>, confirmed: Boolean) {
        val graph = state.value.baseRoadGraph ?: return
        operation("往返道路未能保存，请重新检查当前道路。") {
            store.setReviewedDirection(graph.scope, graph.fingerprint, pair, confirmed)
        }
    }

    fun setManualGap(index: Int, confirmed: Boolean) {
        val plan = state.value.gapPlan ?: return
        operation("确认未能保存，请重新检查当前道路。") { store.setManualGap(plan, index, confirmed) }
    }

    fun checkRoadGaps(lifecycle: Lifecycle) {
        val snapshot = state.value
        val config = snapshot.config ?: return
        val evidence = snapshot.roadEvidence ?: return showMessage("没有可用的已保存道路资料。")
        if (snapshot.busy || roadJob != null || !snapshot.capturedConfig || !snapshot.mapConsent ||
            !snapshot.mapKeyAvailable || snapshot.capture.active ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        mutableState.update { it.copy(busy = true, gapChecking = true, gapReport = null) }
        roadJob = viewModelScope.launch {
            var report: RoadGapReport? = null
            try {
                val plan = withContext(Dispatchers.Default) { RoadGapPlan.create(config, evidence, AmapDistance()) }
                if (state.value.config != config || state.value.roadEvidence != evidence) return@launch
                val saved = state.value.gapEvidence
                val records = saved?.records?.toMutableList() ?: mutableListOf()
                check(saved == null || (saved.scope == plan.scope && saved.evidenceFingerprint == plan.evidenceFingerprint &&
                    records.map { it.gap } == plan.gaps.take(records.size)))
                report = RoadGapReport(plan.scope, plan.evidenceFingerprint, plan.eligibleGapCount, plan.gaps.size, records.map { it.outcome }, false)
                mutableState.update { it.copy(gapReport = report) }
                if (records.size == plan.gaps.size) {
                    showMessage(if (plan.gaps.isEmpty()) "没有符合本次检查条件的道路间隔。" else "已完成可检查的道路间隔，请导出结果。")
                    return@launch
                }
                val source = AmapWalkingRoadSource(getApplication())
                withTimeout(120_000) {
                    for ((index, gap) in plan.gaps.withIndex().drop(records.size)) {
                        if (index > 0) delay(1_000)
                        var bridge: WalkingLeg? = null
                        val outcome = try {
                            val paths = source.probeGap(gap, true, lifecycle)
                            val result = withContext(Dispatchers.Default) { RoadGapReviewer.review(gap, paths) }
                            if (result == GapCheckOutcome.EXACT_CONNECTED) {
                                val candidate = paths.first()
                                val used = records.sumOf { it.bridge?.steps?.sumOf { step -> step.size } ?: 0 }
                                if (candidate.steps.size <= 2048 && used + candidate.steps.sumOf { it.size } <= 10_000) {
                                    bridge = candidate
                                    result
                                } else GapCheckOutcome.INVALID_GEOMETRY
                            } else result
                        } catch (_: TimeoutCancellationException) { currentCoroutineContext().ensureActive(); GapCheckOutcome.TIMEOUT }
                        catch (e: CancellationException) { throw e }
                        catch (e: RoadProbeException) {
                            if (e.reason == RoadProbeFailure.EMPTY_RESULT) GapCheckOutcome.NO_ROUTE else GapCheckOutcome.SERVICE_ERROR
                        }
                        if (outcome in setOf(GapCheckOutcome.SERVICE_ERROR, GapCheckOutcome.TIMEOUT)) {
                            report = report!!.copy(outcomes = report!!.outcomes + outcome, interrupted = true)
                            break
                        }
                        val record = RoadGapRecord(gap, outcome, bridge)
                        val updated = RoadGapEvidence(plan.scope, plan.evidenceFingerprint, records + record)
                        withContext(NonCancellable) { store.saveGapEvidence(updated) }
                        records.add(record)
                        report = report!!.copy(outcomes = records.map { it.outcome })
                        if (state.value.config == config && state.value.roadEvidence == evidence)
                            mutableState.update { it.copy(gapReport = report, gapEvidence = updated) }
                    }
                }
                showMessage("道路间隔检查结束，请导出脱敏配置。")
            } catch (_: TimeoutCancellationException) {
                report = report?.copy(interrupted = true)
            } catch (_: CancellationException) {
                report = report?.copy(interrupted = true)
            } catch (_: Exception) {
                report = report?.copy(interrupted = true)
                showMessage("道路间隔检查未完成，请导出已有结果。")
            } finally {
                if (state.value.config == config && state.value.roadEvidence == evidence)
                    mutableState.update { it.copy(gapReport = report, gapChecking = false, busy = false) }
                else mutableState.update { it.copy(gapChecking = false, busy = false) }
                roadJob = null
            }
        }
    }

    fun refreshCertificateStatus() {
        if (state.value.busy || certificateCheckJob?.isActive == true) return
        val generation = certificateGate.current()
        val previousPhase = state.value.certificateSetup
        if (previousPhase in setOf(CertificateSetupPhase.WAITING_INSTALL, CertificateSetupPhase.NOT_INSTALLED))
            mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.CHECKING) }
        certificateCheckJob = viewModelScope.launch {
            val trusted = try { withContext(Dispatchers.IO) { certificates.isInstalled() } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                if (generation == certificateGate.current()) mutableState.update { it.copy(certificateSetup = CertificateSetupPhase.CHECK_FAILED) }
                return@launch
            }
            val file = if (!trusted) try {
                withContext(Dispatchers.IO) { certificateDownloads.existing(certificates.root().encoded) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { null } else null
            if (generation != certificateGate.current()) return@launch
            val phase = when {
                trusted -> CertificateSetupPhase.INSTALLED
                file != null && certificateGate.accepts(generation) -> CertificateSetupPhase.NOT_INSTALLED
                file != null -> CertificateSetupPhase.WAITING_INSTALL
                else -> CertificateSetupPhase.IDLE
            }
            mutableState.update { it.copy(certificateTrusted = trusted, certificateFileName = file?.fileName, certificateSetup = phase) }
            if (captureFlowActive && !state.value.capture.active && certificateGate.returned(generation, trusted)) {
                sendCaptureAction(CaptureAction.REQUEST_VPN)
            }
        }
    }

    fun cancelCapture() {
        if(requestedCapturePurpose==CapturePurpose.ACCOUNT_SESSION && state.value.capture.active)
            AccountSessionRuntime.session.cancelConnection()
        roadJob?.cancel()
        captureFlowActive = false
        CaptureVpnService.stopOwned(getApplication())
        certificateGate.cancel()
        certificateCheckJob?.cancel()
        mutableState.update { it.copy(certificateSetup = if (it.certificateTrusted) CertificateSetupPhase.INSTALLED else CertificateSetupPhase.IDLE) }
        while (actions.tryReceive().isSuccess) Unit
    }

    private suspend fun sendCaptureAction(action: CaptureAction) {
        if (captureFlowActive) actions.send(action)
    }

    fun markOfficialOpened() {
        val generation = state.value.capture.generation
        CaptureRuntime.update(generation) { it.copy(officialOpened = true) }
    }

    fun importConfig(uri: Uri) = operation {
        check(!state.value.capture.active)
        val config = withContext(Dispatchers.IO) {
            val input = getApplication<Application>().contentResolver.openInputStream(uri)
                ?: error("No input stream")
            val bytes = input.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > DiagnosticCodec.MAX_BYTES) {
                        throw DiagnosticException(DiagnosticError.TOO_LARGE)
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            DiagnosticCodec.decode(bytes.toString(Charsets.UTF_8))
        }
        store.save(config)
        messages.send("已导入脱敏配置，仅供诊断；账号尚未连接，不能开始任务。")
    }

    fun exportConfig(uri: Uri) {
        if (!state.value.diagnosticMode) return showMessage("请先在设置中开启调试模式。")
        val snapshot = state.value.config ?: return
        val automatic=state.value.automaticRun
        val requirements=state.value.executionRequirements
        val report = state.value.roadReport
        val epoch = state.value.connectionEpoch
        val captureRevision = state.value.captureRevision
        val capturedAt = state.value.capturedAtEpochSecond
        val evidence = state.value.roadEvidence
        val gapReport = state.value.gapReport
        val gapEvidence = state.value.gapEvidence
        val manualGaps = state.value.manualGaps
        val reviewedDirections = state.value.reviewedDirections
        val previewSummary = state.value.previewSummary
        val locationDiagnostics = state.value.locationDiagnostics
        val accountCheck = state.value.capture
        val accountSession=state.value.accountSession
        val runSummary=state.value.runningPlanSummary
        operation {
            val (graph, effectiveGapReport) = if (evidence != null && report?.phase != RoadBatchPhase.RUNNING) withContext(Dispatchers.Default) {
                val metric = AmapDistance()
                val base = runCatching { ObservedRoadGraphBuilder.build(snapshot, evidence, metric, gapEvidence, manualGaps, automatic = true) }.getOrNull()
                val graph = base
                val savedReport = gapEvidence?.let { saved -> runCatching {
                    val plan = RoadGapPlan.create(snapshot, evidence, metric)
                    check(saved.scope == plan.scope && saved.evidenceFingerprint == plan.evidenceFingerprint &&
                        saved.records.map { it.gap } == plan.gaps.take(saved.records.size))
                    RoadGapReport(plan.scope, plan.evidenceFingerprint, plan.eligibleGapCount, plan.gaps.size,
                        saved.records.map { it.outcome }, saved.records.size < plan.gaps.size)
                }.getOrNull() }
                graph to (gapReport ?: savedReport)
            } else null to null
            withContext(Dispatchers.IO) {
                val output = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                    ?: error("No output stream")
                output.bufferedWriter(Charsets.UTF_8).use {
                    it.write(PreparationExport.encode(snapshot, epoch, captureRevision, report, capturedAt, graph, effectiveGapReport, evidence, AmapDistance(), previewSummary, locationDiagnostics, accountCheck,accountSession,runSummary,null,requirements,automatic))
                }
            }
            messages.send("脱敏配置已导出，未知字段与账号凭证未包含在文件中。")
        }
    }

    fun exportConnectionReport(uri: Uri) {
        val snapshot = state.value
        operation {
            withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                    ?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(ConnectionReport.encode(snapshot.capture, snapshot.certificateTrusted, snapshot.capturedConfig,snapshot.accountSession))
                    } ?: error("No output stream")
            }
            messages.send("连接诊断已导出，不含凭证、原始请求或响应。")
        }
    }

    fun clearDiagnostic() = operation("当前自动任务尚未核对，不能清除配置。") {
        check(!automaticTaskOpen())
        withContext(Dispatchers.IO) { AccountSessionRuntime.initialize(getApplication());AccountSessionRuntime.session.clear() }
        check(!state.value.capture.active)
        store.clear()
        messages.send("已清除本地诊断配置。")
    }

    fun onForegroundLost() {
        accountForeground=false
        if(backgroundExecution && BackgroundPolicy.unrestricted(getApplication())) {
            mutableState.update { it.copy(displayFix=null) }
            return
        }
        pauseFromOutside()
        verificationWindow?.pause(SystemClock.elapsedRealtime())
        automaticVerificationJob?.cancel();automaticVerificationJob=null
        runPreparationJob?.cancel();preparingRun=false;runGrant=null;preparedRunningPlan=null
        accountResumeJob?.cancel()
        AccountSessionRuntime.session.onBackground()
        routeRefreshJob?.cancel()
        previewJob?.cancel()
        mutableState.update { it.copy(session = it.session.onForegroundLost(), displayFix=null, localPreview=null,
            runningPlanSummary=if(it.runningPlanSummary.phase in setOf(RunningPlanPhase.IDLE,RunningPlanPhase.BLOCKED,RunningPlanPhase.INTERRUPTED))it.runningPlanSummary
                else it.runningPlanSummary.copy(phase=RunningPlanPhase.INTERRUPTED,problem=RunningPlanProblem.CANCELLED)) }
    }

    fun refreshRouteDraft() {
        if (routeRefreshJob?.isActive == true) return
        val snapshot = state.value
        val config = snapshot.config ?: return
        val graph = snapshot.roadGraph ?: return
        val cache = snapshot.pointCache ?: return
        routeRefreshJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                val metric = AmapDistance()
                runCatching { RouteDraftBuilder.build(config, snapshot.capturedConfig, cache, graph,
                    metric.implementationId, Instant.now(), ZoneId.of("Asia/Shanghai"), metric) }.getOrNull()
            }
            mutableState.update { current ->
                if (current.config == config && current.connectionEpoch == snapshot.connectionEpoch &&
                    current.capturedConfig == snapshot.capturedConfig && current.pointCache == cache &&
                    current.roadGraph === graph && current.roadReport?.phase != RoadBatchPhase.RUNNING)
                    current.copy(routeResult = result) else current
            }
        }
    }

    fun openRunningNotification() { mutableState.update { it.copy(runNotificationEntry=it.runNotificationEntry+1) } }
    fun refreshBackgroundPolicy() {
        mutableState.update { it.copy(batteryUnrestricted=BackgroundPolicy.unrestricted(getApplication())) }
    }

    fun onForegroundReturned() {
        refreshBackgroundPolicy()
        if(io.github.ibudaoa.capture.CaptureReturnPolicy.shouldRelease(CaptureRuntime.state.value))CaptureVpnService.finishOnReturn(getApplication())
        accountForeground=true
        if(automaticController==null)recoveryGate.reset()
        resumeAccount()
        mutableState.update { it.copy(session = it.session.onForegroundReturned()) }
        if (!startupUpdateStarted) {
            startupUpdateStarted = true
            requestUpdateCheck(state.value.updateSource, automatic = true)
        }
    }

    private var updateJob: Job? = null

    fun checkUpdates(source: UpdateSource) {
        if (!accountForeground || state.value.automaticRun.blocksExternalUi || updateJob?.isActive == true) return
        updatePreferences.edit().putString("check_source", source.name).apply()
        mutableState.update { it.copy(updateSource = source) }
        requestUpdateCheck(source, automatic = false)
    }

    fun markUpdateNoticeShown(version: String) {
        mutableState.update {
            if (it.pendingUpdateNotice == version) it.copy(pendingUpdateNotice = null) else it
        }
    }

    private fun requestUpdateCheck(source: UpdateSource, automatic: Boolean) {
        val repository = ReleaseRepository.parse(BuildConfig.REPOSITORY_URL)
        if (repository == null) {
            if (!automatic) {
                mutableState.update { it.copy(updateCheck = UpdateSummary(UpdatePhase.NOT_CONFIGURED, source = source)) }
                showMessage("项目更新源尚未配置。")
            }
            return
        }
        mutableState.update { it.copy(updateCheck = UpdateSummary(UpdatePhase.CHECKING, source = source)) }
        updateJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ReleaseUpdateClient().use { it.check(repository, source, BuildConfig.VERSION_NAME) }
            }
            mutableState.update { current ->
                val found = result.version
                val previous = current.availableUpdateVersion
                val newest = if (found != null && (previous == null || ReleaseUpdateDecoder.isNewer(found, previous))) {
                    found
                } else previous
                current.copy(
                    updateCheck = if (automatic && found == null) UpdateSummary(source = source) else result,
                    availableUpdateVersion = newest,
                    pendingUpdateNotice = found ?: current.pendingUpdateNotice,
                )
            }
            if (!automatic && accountForeground && result.phase != UpdatePhase.AVAILABLE) showMessage(result.label)
        }
    }

    fun showMessage(message: String) { viewModelScope.launch { messages.send(message) } }

    private fun operation(failureMessage: String = "操作未完成，请检查文件访问权限后重试。", block: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: DiagnosticException) { messages.send(e.reason.userMessage) }
            catch (_: Exception) {
                // Never echo exception messages: providers may include private URIs or input.
                messages.send(failureMessage)
            } finally { mutableState.update { it.copy(busy = false) } }
        }
    }
}
