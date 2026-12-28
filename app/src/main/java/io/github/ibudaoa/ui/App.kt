package io.github.ibudaoa.ui


import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalUriHandler
import io.github.ibudaoa.maps.CampusMap
import io.github.ibudaoa.maps.MapKeyStatus
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ibudaoa.preparationRoadReport
import io.github.ibudaoa.preparationRoadsReady
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.ibudaoa.AppState
import io.github.ibudaoa.capture.needsCertificateSetup
import io.github.ibudaoa.capture.CertificateSetupPhase
import io.github.ibudaoa.capture.CapturePhase
import io.github.ibudaoa.capture.CapturePurpose
import io.github.ibudaoa.capture.AccountReadOutcome
import io.github.ibudaoa.capture.AccountSessionPhase
import io.github.ibudaoa.BuildConfig
import io.github.ibudaoa.domain.ConfigurationReviewer
import io.github.ibudaoa.domain.PreparationStep
import io.github.ibudaoa.domain.PreparationStepResolver
import io.github.ibudaoa.data.DiagnosticStore
import io.github.ibudaoa.roads.RoadBatchPhase
import io.github.ibudaoa.roads.RoadLinkFailure
import io.github.ibudaoa.running.AutomaticVerificationState
import io.github.ibudaoa.updates.ReleaseRepository
import io.github.ibudaoa.updates.ReleaseUpdateClient
import io.github.ibudaoa.updates.UpdatePhase
import io.github.ibudaoa.updates.UpdateSource
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class RoadPreparationInputs(
    val config: io.github.ibudaoa.diagnostics.DiagnosticConfig?, val epoch: Long,
    val report: io.github.ibudaoa.roads.RoadBatchReport?,
    val evidence: io.github.ibudaoa.roads.RoadEvidenceSnapshot?, val captured: Boolean, val revision: Int,
) {
    companion object {
        fun from(state: AppState) = RoadPreparationInputs(state.config, state.connectionEpoch, state.roadReport,
            state.roadEvidence, state.capturedConfig, state.captureRevision)
    }
}
private data class RoadPreparationView(val inputs: RoadPreparationInputs,
    val report: io.github.ibudaoa.roads.RoadBatchReport?, val ready: Boolean)

@Composable
private fun rememberRoadPreparation(state: AppState): RoadPreparationView? {
    val inputs = RoadPreparationInputs.from(state)
    val result by produceState<RoadPreparationView?>(null, inputs) {
        value = withContext(Dispatchers.Default) {
            RoadPreparationView(inputs, state.preparationRoadReport, state.preparationRoadsReady)
        }
    }
    return result?.takeIf { it.inputs == inputs }
}

internal enum class Destination(val label: String, val icon: ImageVector) {
    RUN("跑步", Icons.AutoMirrored.Filled.DirectionsRun),
    SCHOOL("学校", Icons.Default.School),
    SETTINGS("设置", Icons.Default.Settings),
}

@Composable
fun IbudaoaApp(
    state: AppState,
    events: Flow<String>,
    onAcknowledgePreparation: () -> Unit,
    onCertificateSettings: () -> Unit,
    onClear: () -> Unit,
    onMessage: (String) -> Unit,
    onCancelCapture: () -> Unit,
    onMapConsent: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onVerifyAccount: () -> Unit,
    onPrepareRunningPlan: () -> Unit,
    onAutomaticAction: () -> Unit,
    onFinishAutomatic: () -> Unit,
    onAutomaticComplete: () -> Unit,
    onClearDamagedAutomatic: () -> Unit,
    onDismissAutomaticNotice: () -> Unit,
    onDiscardUnconfirmedAutomatic: () -> Unit,
    onArchiveConfirmedAutomatic: () -> Unit,
    onCheckUpdates: (UpdateSource) -> Unit,
    onUpdateNoticeShown: (String) -> Unit,
    onSaveMapKey: (String, (Boolean) -> Unit) -> Unit,
    onDiagnosticMode: (Boolean) -> Unit,
    onExportFeedback: () -> Unit,
) {
    val roads = rememberRoadPreparation(state)
    var destination by rememberSaveable { mutableStateOf(Destination.RUN) }
    var showSettingsMapKey by remember(destination) { mutableStateOf(false) }
    var showWarmup by rememberSaveable { mutableStateOf(false) }
    var skippedBattery by remember(showWarmup) { mutableStateOf(false) }
    val batteryPassed = state.batteryUnrestricted || skippedBattery
    var handledWarmupReason by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDamagedTask by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(events) { events.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(state.automaticNotice) {
        state.automaticNotice?.let { message ->
            snackbar.showSnackbar(message)
            onDismissAutomaticNotice()
        }
    }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(state.runNotificationEntry) {
        if(state.runNotificationEntry>0)destination=Destination.RUN
    }
    val accountReadReady = WarmupPolicy.accountReadReady(state)
    val warmupReason = WarmupPolicy.reason(state)
    LaunchedEffect(warmupReason, foreground, state.accountSession.phase, showWarmup, roads, showSettingsMapKey) {
        if (roads != null && foreground && !showSettingsMapKey && warmupReason != null && handledWarmupReason != warmupReason.name) {
            handledWarmupReason = warmupReason.name
            showWarmup = true
        } else if (WarmupPolicy.recovered(state) && !showWarmup) {
            handledWarmupReason = null
        }
    }
    var attemptedRoadScope by rememberSaveable { mutableStateOf<String?>(null) }
    val roadScopeKey = "${state.connectionEpoch}:${state.config.hashCode()}"
    val automaticStep = PreparationStepResolver.next(state.capturedConfig && !WarmupPolicy.needsLogin(state), state.captureRevision,
        DiagnosticStore.CURRENT_CAPTURE_REVISION, state.capture.active, state.mapKeyAvailable,
        state.mapConsent, roads?.report?.phase, state.busy,
        roads?.report?.reviewRevision ?: io.github.ibudaoa.roads.RoadBatchReport.CURRENT_REVIEW_REVISION,
        roads?.ready == true)
    LaunchedEffect(showWarmup, foreground, state.loaded, state.capture.active, state.capturedConfig, state.captureRevision,
        state.busy, state.mapKeyAvailable, state.mapConsent, state.roadReport, state.certificateSetup, state.preparationError,
        state.preparationCompleted, state.accountStorageLoaded, accountReadReady, state.accountSession.phase, roads, batteryPassed) {
        if (accountReadReady && roads != null && (showWarmup || state.preparationCompleted) && WarmupPolicy.ready(state) && foreground && state.mapConsent &&
            !state.busy && !state.capture.active && state.capture.phase != CapturePhase.ERROR &&
            !needsCertificateSetup(state.certificateSetup, state.capturedConfig, state.certificateTrusted, false)) {
            if (automaticStep == PreparationStep.CHECK_ROADS && (!showWarmup || batteryPassed) && !WarmupPolicy.needsLogin(state) && attemptedRoadScope != roadScopeKey && state.preparationError == null &&
                roads.report?.phase !in setOf(RoadBatchPhase.FAILED, RoadBatchPhase.INTERRUPTED)) {
                attemptedRoadScope = roadScopeKey
                onAcknowledgePreparation()
            }
        }
    }

    val updateNotice = state.pendingUpdateNotice
    val warmupPending = warmupReason != null && handledWarmupReason != warmupReason.name
    val canShowUpdateNotice = foreground && state.loaded &&
        !state.automaticRestoring && !state.automaticRun.blocksExternalUi && !state.capture.active &&
        !state.automaticRun.manualConfirmationAvailable &&
        state.automaticRun.verification != AutomaticVerificationState.VERIFYING &&
        !showWarmup && !confirmDamagedTask &&
        !showSettingsMapKey && !warmupPending
    if (canShowUpdateNotice && updateNotice != null) {
        ReleaseNoticeDialog(updateNotice, state.availableUpdateNotes) { onUpdateNoticeShown(updateNotice) }
    }

    if(confirmDamagedTask) {
        AlertDialog(onDismissRequest={ confirmDamagedTask=false },
            title={ Text("清除损坏的本地任务？") },
            text={ Text("清除后无法恢复本次本地进度。不会修改平台记录；如曾提交，请去步道乐跑确认结果。") },
            confirmButton={ TextButton(onClick={ confirmDamagedTask=false;onClearDamagedAutomatic() },enabled=!state.busy) { Text("清除") } },
            dismissButton={ TextButton(onClick={ confirmDamagedTask=false }) { Text("取消") } })
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) { data ->
            val container=if(isSystemInDarkTheme()) MaterialTheme.colorScheme.primaryContainer else Color(0xFFE5F2E1)
            val content=if(isSystemInDarkTheme()) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
            Snackbar(snackbarData = data, containerColor = container, contentColor = content,
                actionColor = content, actionContentColor = content, dismissActionContentColor = content)
        } },
        bottomBar = {
            AppNavigation(destination) { destination = it }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (!state.loaded) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else when (destination) {
                Destination.RUN, Destination.SCHOOL -> MapPage(
                    state = state,
                    runningPage = destination == Destination.RUN,
                    onWarmup = { showWarmup = true },
                    onPrepareRunningPlan = onPrepareRunningPlan,
                    onAutomaticAction = { if(state.automaticJournalDamaged) confirmDamagedTask=true else onAutomaticAction() },
                    onFinishAutomatic = onFinishAutomatic,
                    onAutomaticComplete = onAutomaticComplete,
                    onArchiveAutomatic = onArchiveConfirmedAutomatic,
                    onDiscardAutomatic = onDiscardUnconfirmedAutomatic,
                    mapActive = !showWarmup && !confirmDamagedTask && !state.capture.active,
                )
                Destination.SETTINGS -> SettingsPage(
                    state = state,
                    onExit = { onCancelCapture(); onClear() },
                    onConnect = { showWarmup = true; onReconnect() },
                    onMessage = onMessage,
                    onCheckUpdates=onCheckUpdates, onDiagnosticMode=onDiagnosticMode, onExportFeedback=onExportFeedback,
                    onConfigureMapKey = { showSettingsMapKey = true },
                )
            }
        }
    }

    if (WarmupPolicy.ready(state) && showWarmup) {
        WarmupDialog(
            state = state,
            batterySkipped = skippedBattery,
            onSkipBattery = { skippedBattery = true },
            onSaveMapKey = onSaveMapKey,
            foreground = foreground,
            onContinue = {
                if (needsCertificateSetup(state.certificateSetup, state.capturedConfig, state.certificateTrusted, state.capture.active)) {
                    onCertificateSettings()
                    return@WarmupDialog
                }
                if (WarmupPolicy.needsLogin(state)) {
                    onReconnect()
                    return@WarmupDialog
                }
                if (state.capturedConfig && state.captureRevision == DiagnosticStore.CURRENT_CAPTURE_REVISION &&
                    !state.capture.active && state.capture.phase != CapturePhase.ERROR && !accountReadReady) {
                    if (state.accountSession.available) onVerifyAccount() else onReconnect()
                    return@WarmupDialog
                }
                if (!WarmupPolicy.needsLogin(state) && state.mapKeyAvailable && state.mapConsent && roads?.ready == true && !state.busy && !state.capture.active && state.capture.phase != CapturePhase.ERROR &&
                    state.capturedConfig && state.captureRevision == DiagnosticStore.CURRENT_CAPTURE_REVISION) {
                    showWarmup = false
                } else if (!WarmupPolicy.needsLogin(state) && state.capturedConfig && !state.capture.active && (!state.mapConsent) &&
                    !needsCertificateSetup(state.certificateSetup, state.capturedConfig, state.certificateTrusted, false)) {
                    onMapConsent(true)
                } else {
                    attemptedRoadScope = roadScopeKey
                    onAcknowledgePreparation()
                }
            },
            onDismiss = { onCancelCapture(); showWarmup = false },
        )
    }
    if (showSettingsMapKey) {
        MapKeyDialog(onClose = { showSettingsMapKey = false }, onSave = onSaveMapKey)
    }

}

@Composable
internal fun AppNavigation(destination: Destination, onSelect: (Destination) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Destination.entries.forEach { item ->
            NavigationBarItem(
                selected = destination == item,
                onClick = { onSelect(item) },
                icon = { Icon(item.icon, contentDescription = null) },
                label = { Text(item.label) },
            )
        }
    }
}

@Composable
internal fun MapPage(
    state: AppState,
    runningPage: Boolean,
    onWarmup: () -> Unit,
    onPrepareRunningPlan: () -> Unit,
    onAutomaticAction: () -> Unit,
    onFinishAutomatic: () -> Unit,
    onAutomaticComplete: () -> Unit,
    onArchiveAutomatic: () -> Unit,
    onDiscardAutomatic: () -> Unit,
    mapActive: Boolean,
    mapBackground: (@Composable () -> Unit)? = null,
) {
    val roads = rememberRoadPreparation(state)
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(colors.background)) {
        // The SDK is constructed only after a developer key and actual user consent exist.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            colors.primaryContainer.copy(alpha = 0.40f), colors.background, colors.secondaryContainer,
        ))))
        if (mapBackground != null) mapBackground() else CampusMap(state.config, state.mapConsent, mapActive, state.roadEvidence,
            state.automaticRoute ?: state.localPreview?.route ?: (state.routeResult as? io.github.ibudaoa.roads.RoutePlanResult.Draft)?.route,
            selectedIds=state.automaticRoute?.selectedIds ?: state.localPreview?.points?.selectedIds.orEmpty(),
            automaticPosition=state.automaticPosition.takeIf { runningPage })
        if (state.mapKeyAvailable && state.mapConsent && state.config != null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                colors.background.copy(alpha = 0.80f), colors.background.copy(alpha = 0.15f),
                colors.background.copy(alpha = 0.0f), colors.background.copy(alpha = 0.0f),
                colors.background.copy(alpha = 0.75f),
            ))))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 24.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.config?.schoolName ?: "等待同步学校",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(state.config?.campusName ?: "连接官方账号后自动读取", style = MaterialTheme.typography.titleMedium)
                    }
                    Box {
                        IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, "更多操作") }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            DropdownMenuItem(text = { Text("跑前热身") }, onClick = { expanded = false; onWarmup() })
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                if (runningPage) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Metric(if(state.runningPlanSummary.distanceMeters!=null)"计划距离" else "最低距离", state.runningPlanSummary.distanceMeters?.let { String.format(Locale.ROOT,"%.2f km",it/1000.0) } ?: state.config?.let { cfg -> ConfigurationReviewer.review(cfg).uniqueTimeRule(
                            java.time.LocalTime.now(ZoneId.of("Asia/Shanghai")).toSecondOfDay())?.let {
                                String.format(Locale.ROOT,"%.2f km",it.minimumKm)
                            } } ?: "待同步", Modifier.weight(1f))
                        Metric("目标配速",state.runningPlanSummary.paceSecondsPerKm?.let { "%d′%02d″ /km".format(it/60,it%60) } ?: "待生成", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(14.dp))
                }
                if(runningPage && state.runningPlanSummary.phase!=io.github.ibudaoa.running.RunningPlanPhase.IDLE) {
                    (state.runningPlanSummary.problem?.label ?: state.runningPlanSummary.note ?: when(state.runningPlanSummary.phase) {
                        io.github.ibudaoa.running.RunningPlanPhase.CHECKING -> "正在读取跑前条件"
                        io.github.ibudaoa.running.RunningPlanPhase.SYNCING -> "正在同步规则"
                        io.github.ibudaoa.running.RunningPlanPhase.WAITING_LOCATION -> "等待定位"
                        io.github.ibudaoa.running.RunningPlanPhase.CONNECTING_ROUTE -> "正在规划路线"
                        io.github.ibudaoa.running.RunningPlanPhase.PLANNED -> "本次计划 · 约${((state.runningPlanSummary.durationSeconds ?: 0)+59)/60}分钟"
                        else -> null
                    })?.let { Text(it) }
                }
                if (!runningPage) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(9.dp).background(colors.onSurfaceVariant, CircleShape))
                    Text(if (state.capturedConfig) "官方配置已采集 · 待核对" else if (state.config == null) "尚未连接官方账号" else "诊断配置 · 未经平台验证",
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (!state.mapKeyAvailable || !state.mapConsent || state.config == null) {
                    Spacer(Modifier.height(64.dp))
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Map, null, Modifier.size(56.dp), tint = colors.primary.copy(alpha = 0.5f))
                        Spacer(Modifier.height(16.dp))
                        Text(if (!state.mapKeyAvailable) "地图服务待配置" else "地图尚未启用", style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Text(if (!state.mapKeyAvailable) "完成地图配置后显示校园地图" else "通过运行准备启用学校地图", textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.busy) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(12.dp).size(24.dp))
            }
            if (runningPage) {
                val ready=state.capturedConfig && state.mapKeyAvailable && state.mapConsent && state.roadGraph!=null && !state.capture.active
                val planned=state.runningPlanSummary.phase==io.github.ibudaoa.running.RunningPlanPhase.PLANNED
                val auto=state.automaticRun
                val active=auto.phase!=io.github.ibudaoa.running.AutomaticRunPhase.IDLE
                val blocked=state.runningPlanSummary.phase==io.github.ibudaoa.running.RunningPlanPhase.BLOCKED
                val blockedProblem=state.runningPlanSummary.problem.takeIf { blocked }
                val needsLogin=blockedProblem in setOf(io.github.ibudaoa.running.RunningPlanProblem.ACCOUNT,io.github.ibudaoa.running.RunningPlanProblem.ONLINE_EXPIRED)
                val needsConfig=blockedProblem==io.github.ibudaoa.running.RunningPlanProblem.CONFIGURATION_CHANGED
                val waitingLocation=blockedProblem==io.github.ibudaoa.running.RunningPlanProblem.LOCATION
                val locating=state.runningPlanSummary.phase==io.github.ibudaoa.running.RunningPlanPhase.WAITING_LOCATION
                if(active) {
                    LinearProgressIndicator(progress={auto.progressFraction},modifier=Modifier.fillMaxWidth().padding(vertical=8.dp))
                    val remaining=auto.remainingSeconds
                    if(remaining!=null && auto.phase in setOf(io.github.ibudaoa.running.AutomaticRunPhase.RUNNING,io.github.ibudaoa.running.AutomaticRunPhase.PAUSED))
                        Text((if(auto.phase==io.github.ibudaoa.running.AutomaticRunPhase.PAUSED) "继续后预计还需 " else "预计剩余 ")+"%d分%02d秒".format(Locale.ROOT,remaining/60,remaining%60),style=MaterialTheme.typography.bodyMedium)
                }
                state.automaticRecoveryIssue?.let { Text(it,style=MaterialTheme.typography.bodyMedium) }
                val verifying=state.automaticRecoveryIssue==null && (auto.verification==io.github.ibudaoa.running.AutomaticVerificationState.VERIFYING || auto.phase in setOf(io.github.ibudaoa.running.AutomaticRunPhase.STARTING,
                    io.github.ibudaoa.running.AutomaticRunPhase.FINISHING,io.github.ibudaoa.running.AutomaticRunPhase.AWAITING_VERDICT))
                val finished=auto.phase in setOf(io.github.ibudaoa.running.AutomaticRunPhase.VALID,io.github.ibudaoa.running.AutomaticRunPhase.INVALID)
                val finishUnknown=auto.manualConfirmationAvailable
                if(finishUnknown) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onDiscardAutomatic, modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                            shape = RoundedCornerShape(30.dp), enabled = !state.busy,
                            colors = ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.secondaryContainer,
                                contentColor=MaterialTheme.colorScheme.onSecondaryContainer)) {
                            Text("无效", style=MaterialTheme.typography.titleLarge)
                        }
                        Button(onClick = onArchiveAutomatic, modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                            shape = RoundedCornerShape(30.dp), enabled = !state.busy) {
                            Text("有效", style=MaterialTheme.typography.titleLarge)
                        }
                    }
                } else if(auto.phase in setOf(io.github.ibudaoa.running.AutomaticRunPhase.RUNNING,io.github.ibudaoa.running.AutomaticRunPhase.PAUSED)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onAutomaticAction, modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                            shape = RoundedCornerShape(30.dp), enabled = !state.busy) {
                            Text(if(auto.phase==io.github.ibudaoa.running.AutomaticRunPhase.RUNNING) "暂停" else "继续",
                                style=MaterialTheme.typography.titleLarge)
                        }
                        val endContainer=if(isSystemInDarkTheme()) MaterialTheme.colorScheme.primaryContainer else Color(0xFFE5F2E1)
                        val endContent=if(isSystemInDarkTheme()) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
                        Button(onClick = onFinishAutomatic, modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                            shape = RoundedCornerShape(30.dp), enabled = !state.busy,
                            colors = ButtonDefaults.buttonColors(containerColor=endContainer, contentColor=endContent)) {
                            Text("结束", style=MaterialTheme.typography.titleLarge)
                        }
                    }
                } else Button(onClick = when {
                        state.automaticJournalDamaged || state.automaticRecoveryIssue!=null -> onAutomaticAction
                        finished -> onAutomaticComplete
                        verifying -> ({})
                        auto.phase==io.github.ibudaoa.running.AutomaticRunPhase.FAILED && !auto.platformStarted -> onPrepareRunningPlan
                        active || planned -> onAutomaticAction
                        needsLogin || needsConfig || !state.mapKeyAvailable -> onWarmup
                        blocked || ready -> onPrepareRunningPlan
                        else -> onWarmup
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),shape = RoundedCornerShape(30.dp),
                    enabled = !state.busy && !verifying && !state.automaticRestoring) {
                    Text(when {
                        state.automaticRestoring -> "正在恢复"
                        state.automaticJournalDamaged -> "清除损坏的本地任务"
                        state.automaticRecoveryIssue!=null -> "重试恢复或清理"
                        finished -> "完成"
                        verifying -> "核验中"
                        active -> if(auto.recordBound) "核对本次记录" else "结束本次任务"
                        planned -> "开始自动运行"
                        needsLogin -> "重新登录"
                        needsConfig -> "更新学校配置"
                        !state.mapKeyAvailable -> "配置高德 Key"
                        waitingLocation -> "重新获取定位"
                        blocked -> "重新生成计划"
                        locating -> "等待定位"
                        ready -> "生成运行计划"
                        else -> "完成准备"
                    },style=MaterialTheme.typography.titleLarge)
                }
            }
            if(runningPage && !state.batteryUnrestricted)Text("运行时请保持屏幕常亮", Modifier.fillMaxWidth().padding(vertical = 14.dp),
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun SettingsPage(state: AppState, onExit: () -> Unit, onConnect: () -> Unit, onMessage: (String) -> Unit, onCheckUpdates: (UpdateSource) -> Unit, onDiagnosticMode: (Boolean) -> Unit, onExportFeedback: () -> Unit, onConfigureMapKey: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("设置", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = colors.primaryContainer), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Default.AccountCircle, null, Modifier.size(64.dp), tint = colors.primary)
                    Column {
                        Text(state.accountSession.displayName ?: if (state.capturedConfig || state.accountSession.credentialsPersisted) "已登录" else "未登录", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(if (state.accountSession.credentialsPersisted) "登录已在本机加密保存"
                            else if (state.capturedConfig) "已读取配置，登录尚未保存" else "连接后读取学校配置", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(if (state.capturedConfig) "${state.config?.schoolName ?: "学校名称待核对"}\n${state.config?.campusName ?: "跑区名称待核对"}" else "请先在官方应用登录，再连接读取学校配置。完整账号资料将在后续版本接入。",
                    style = MaterialTheme.typography.bodyMedium)
                Text(if (state.accountSession.phase == io.github.ibudaoa.capture.AccountSessionPhase.READY &&
                    state.accountSession.lastRead?.readAccepted == true) "已连接" else state.accountSession.label,style=MaterialTheme.typography.bodySmall)
                if (state.capture.purpose==CapturePurpose.ACCOUNT_READ_CHECK && state.capture.accountRead!=null) {
                    Text(when(state.capture.accountRead.outcome) {
                        AccountReadOutcome.PASSED -> "本次只读校验通过 · 未保留会话"
                        AccountReadOutcome.READ_ACCEPTED_UNBOUND -> "账号归属未核实 · 未保留会话"
                        else -> "本次只读校验未通过"
                    },style=MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider(color = colors.primary.copy(alpha = 0.12f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onConnect) {
                        Icon(Icons.Default.Link, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.capturedConfig || state.accountSession.credentialsPersisted) "重新登录" else "登录账号")
                    }
                    TextButton(onClick = onExit, enabled = state.capturedConfig && !state.capture.active && !state.busy) {
                        Icon(Icons.AutoMirrored.Filled.Logout, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("退出登录")
                    }
                }
            }
        }
        val repository = remember { ReleaseRepository.parse(BuildConfig.REPOSITORY_URL) }
        val uriHandler = LocalUriHandler.current
        val inspecting = LocalInspectionMode.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val foreground = lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
        val updatesAllowed = !state.automaticRun.blocksExternalUi
        fun openPage(url: String): Boolean {
            if (inspecting || !updatesAllowed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
            return runCatching { uriHandler.openUri(url) }
                .onFailure { onMessage("无法打开页面，请检查浏览器。") }.isSuccess
        }
        val update = state.updateCheck
        var choosingCheckSource by rememberSaveable { mutableStateOf(false) }
        var downloadVersion by rememberSaveable { mutableStateOf<String?>(null) }
        if (choosingCheckSource && updatesAllowed) {
            UpdateSourceDialog("选择检查更新源", selected = state.updateSource, onDismiss = { choosingCheckSource = false }) {
                choosingCheckSource = false
                onCheckUpdates(it)
            }
        }
        downloadVersion?.takeIf { updatesAllowed && foreground }?.let { version ->
            ReleaseNoticeDialog(version, state.availableUpdateNotes.takeIf { state.availableUpdateVersion == version }) {
                downloadVersion = null
            }
        }
        ToolCard("检查更新", "当前版本 ${BuildConfig.VERSION_NAME} · ${update.source?.label ?: if (update.phase == UpdatePhase.CHECKING) "GitHub / GitCode" else state.updateSource.label} · ${update.label}",
            Icons.Default.Refresh, Icons.Default.Refresh,
            enabled = updatesAllowed && update.phase != UpdatePhase.CHECKING) {
            choosingCheckSource = true
        }
        state.availableUpdateVersion?.let { availableVersion ->
            ToolCard("更新", "v$availableVersion", Icons.Default.Refresh, Icons.AutoMirrored.Filled.OpenInNew,
                enabled = updatesAllowed) {
                downloadVersion = availableVersion
            }
        }
        ToolCard("高德地图", state.mapKeyStatus.label, Icons.Default.Map, Icons.Default.Edit,
            enabled = !state.busy && !state.capture.active && !state.automaticRun.blocksExternalUi &&
                state.mapKeyStatus != MapKeyStatus.LOADING, onClick = onConfigureMapKey)
        ToolCard("GitHub 仓库", repository?.let { "${it.owner}/${it.name}" } ?: "仓库地址待配置", Icons.Default.Code, Icons.AutoMirrored.Filled.OpenInNew,
            enabled = !state.automaticRun.blocksExternalUi) {
            if(repository!=null)openPage(repository.url) else onMessage("项目仓库尚未配置，当前没有可打开的仓库链接。")
        }
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer)) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Default.Settings, null, Modifier.size(28.dp))
                Text("调试模式", modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                androidx.compose.material3.Switch(
                    checked = state.diagnosticMode,
                    onCheckedChange = onDiagnosticMode,
                    enabled = !state.busy && !state.automaticRun.blocksExternalUi,
                    modifier = Modifier.semantics { contentDescription = "调试模式" },
                )
            }
        }

        if (state.diagnosticMode) {
            val canExport = !state.busy && !state.capture.active && !state.automaticRun.blocksExternalUi
            ToolCard("导出日志", if (canExport) "复现问题后保存日志文件" else "请等待当前操作完成",
                Icons.Default.Settings, Icons.AutoMirrored.Filled.OpenInNew, enabled = canExport,
                onClick = onExportFeedback)
        }

    }
}

@Composable
private fun ReleaseNoticeDialog(version: String, notes: String?, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    var checking by remember(version) { mutableStateOf(false) }
    var error by remember(version) { mutableStateOf(false) }
    LaunchedEffect(version, checking) {
        if (!checking) return@LaunchedEffect
        val repository = ReleaseRepository.parse(BuildConfig.REPOSITORY_URL)
        val url = repository?.let {
            withContext(Dispatchers.IO) {
                ReleaseUpdateClient().use { client ->
                    sequenceOf(UpdateSource.GITCODE, UpdateSource.GITHUB)
                        .firstNotNullOfOrNull { source -> client.resolveDownload(it, source, version).url }
                }
            }
        }
        checking = false
        if (url != null && runCatching { uriHandler.openUri(url) }.isSuccess) onDismiss()
        else error = true
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("发现新版本", style = MaterialTheme.typography.titleLarge)
                Text("当前版本 v${BuildConfig.VERSION_NAME} · 新版本 v$version",
                    style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    (notes ?: "暂无更新说明").lineSequence().forEach { line ->
                        val heading = line.startsWith("#")
                        val text = when {
                            heading -> line.trimStart('#').trimStart()
                            line.startsWith("- ") || line.startsWith("* ") -> "• " + line.drop(2)
                            else -> line
                        }
                        Text(text, style = if (heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                    }
                }
                if (error) Text("无法打开下载，请稍后重试。", color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onDismiss) { Text("稍后更新") }
                    Button(onClick = { error = false; checking = true }, enabled = !checking) {
                        Text(if (checking) "正在核对…" else "更新")
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateSourceDialog(
    title: String,
    selected: UpdateSource? = null,
    status: String? = null,
    enabled: Boolean = true,
    onDismiss: () -> Unit,
    onSelect: (UpdateSource) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                status?.let { Text(it) }
                for (source in UpdateSource.entries) {
                    TextButton(onClick = { onSelect(source) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(if (source == selected) "${source.label}（当前）" else source.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ToolCard(title: String, subtitle: String, icon: ImageVector, trailing: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), enabled = enabled,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, null, Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(trailing, null, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun WarmupDialog(state: AppState, onContinue: () -> Unit, onDismiss: () -> Unit,
    batterySkipped: Boolean = false, onSkipBattery: () -> Unit = {},
    onSaveMapKey: (String, (Boolean) -> Unit) -> Unit, foreground: Boolean) {
    val preparation = rememberRoadPreparation(state)
    val setup = state.certificateSetup
    val certificateStep = needsCertificateSetup(setup, state.capturedConfig, state.certificateTrusted, state.capture.active)
    val certificateInstructions = certificateStep && setup in setOf(
        CertificateSetupPhase.IDLE, CertificateSetupPhase.WAITING_INSTALL, CertificateSetupPhase.NOT_INSTALLED)
    // Keep one deadline for this dialog instance, even while certificate checks change phase.
    var certificateReadDeadline by remember { mutableStateOf<Long?>(null) }
    var certificateReadSeconds by remember { mutableStateOf(3) }
    LaunchedEffect(certificateInstructions) {
        if (certificateInstructions && certificateReadDeadline == null)
            certificateReadDeadline = android.os.SystemClock.elapsedRealtime() + 3_000L
    }
    LaunchedEffect(certificateReadDeadline) {
        val deadline = certificateReadDeadline ?: return@LaunchedEffect
        do {
            val remaining = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            certificateReadSeconds = ((remaining + 999L) / 1_000L).toInt()
            if (remaining > 0L) kotlinx.coroutines.delay(minOf(remaining, 100L))
        } while (remaining > 0L)
    }
    val certificateReadLocked = certificateInstructions && certificateReadSeconds > 0
    val capture = state.capture
    val roads = preparation?.report
    val needsCapture = WarmupPolicy.needsLogin(state) || !state.capturedConfig || state.captureRevision != DiagnosticStore.CURRENT_CAPTURE_REVISION
    val awaitingAccount = !certificateStep && !capture.active && !needsCapture &&
        capture.phase != CapturePhase.ERROR && !WarmupPolicy.accountReadReady(state)
    val accountBusy = state.accountSession.phase in setOf(AccountSessionPhase.CONNECTING, AccountSessionPhase.CHECKING)
    val accountReady = !certificateStep && !capture.active && !needsCapture &&
        capture.phase != CapturePhase.ERROR && !awaitingAccount
    val locationStep = accountReady && (!state.mapConsent)
    val batteryStep = accountReady && !locationStep && !state.batteryUnrestricted && !batterySkipped
    val roadStep = accountReady && !locationStep && !batteryStep
    val mapKeyAction = roadStep && (!state.mapKeyAvailable ||
        state.roadProviderFailure == RoadLinkFailure.AUTHORIZATION)
    val canShowMapKey = roadStep && foreground && !state.automaticRun.blocksExternalUi &&
        state.mapKeyStatus != MapKeyStatus.LOADING
    val canConfigureMap = canShowMapKey && !state.busy
    val ready = roadStep && !mapKeyAction && preparation?.ready == true && !state.busy
    val failed = roadStep && !state.busy && (state.preparationError != null ||
        roads?.phase in setOf(RoadBatchPhase.FAILED, RoadBatchPhase.INTERRUPTED, RoadBatchPhase.COMPLETE) && !ready)
    val current = when { certificateStep -> 0; !accountReady -> 1; locationStep -> 2; batteryStep -> 3; ready -> 5; else -> 4 }
    val heading = when {
        certificateStep -> when (setup) {
            CertificateSetupPhase.CHECK_FAILED -> "暂时无法检查证书，请重试。"
            CertificateSetupPhase.SAVE_FAILED -> "证书未能保存，请重试。"
            CertificateSetupPhase.SAVING -> "正在保存证书……"
            else -> "正在检查证书……"
        }
        capture.phase == CapturePhase.FINALIZING -> capture.message
        capture.phase == CapturePhase.ERROR && !roadStep -> capture.message
        awaitingAccount -> state.accountSession.label
        mapKeyAction && !state.mapKeyAvailable -> state.mapKeyStatus.label
        mapKeyAction -> if (state.mapKeyStatus == MapKeyStatus.RESTART_REQUIRED) state.mapKeyStatus.label
            else "高德鉴权失败，请检查 Key、包名和签名 SHA-1。"
        roadStep && state.roadProviderFailure == RoadLinkFailure.QUOTA -> "高德配额不足，请稍后重试。"
        roadStep && state.roadProviderFailure == RoadLinkFailure.NETWORK -> "无法连接高德，请检查网络后重试。"
        batteryStep -> "省电策略设置为无限制后才可以后台运行"
        locationStep -> "启用校园地图"
        WarmupPolicy.needsLogin(state) -> "登录已失效，请重新登录"
        failed -> state.preparationError ?: if (roads?.phase == RoadBatchPhase.INTERRUPTED) "道路核对已中断，请重试。" else "道路核对未完成，请重试。"
        ready -> "道路核对完成"
        else -> "核对道路中……"
    }
    val button = when {
        certificateStep -> when (setup) {
            CertificateSetupPhase.CHECK_FAILED, CertificateSetupPhase.SAVE_FAILED -> "重试"
            CertificateSetupPhase.WAITING_INSTALL, CertificateSetupPhase.NOT_INSTALLED -> "去设置"
            CertificateSetupPhase.CHECKING, CertificateSetupPhase.SAVING -> "正在准备…"
            CertificateSetupPhase.IDLE -> "去设置"
            else -> "开始配置"
        }
        locationStep -> "启用校园地图"
        WarmupPolicy.needsLogin(state) -> "重新登录"
        awaitingAccount -> when {
            accountBusy -> "正在读取账号…"
            state.accountSession.available -> "读取账号信息"
            else -> "连接账号"
        }
        mapKeyAction -> "配置高德 Key"
        failed -> "重试"
        roadStep -> "完成"
        capture.phase == CapturePhase.FINALIZING -> "正在保存…"
        capture.phase == CapturePhase.STARTING -> "正在准备…"
        capture.phase == CapturePhase.LISTENING -> "返回官方应用"
        capture.phase == CapturePhase.ERROR -> "重试"
        else -> "继续"
    }
    val enabled = !certificateReadLocked && !state.busy && !(awaitingAccount && accountBusy) && capture.phase !in setOf(CapturePhase.STARTING, CapturePhase.FINALIZING) &&
        setup !in setOf(CertificateSetupPhase.CHECKING, CertificateSetupPhase.SAVING) &&
        (!roadStep || if (mapKeyAction) canConfigureMap else preparation != null && (ready || failed))
    var showMapKey by remember(canShowMapKey) { mutableStateOf(false) }
    val content: @Composable () -> Unit = {
        Surface(Modifier.padding(horizontal = 16.dp, vertical = 24.dp).widthIn(max = 560.dp)
            .fillMaxWidth().fillMaxHeight(0.78f), shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(24.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, if (capture.active) "结束采集并关闭" else "关闭跑前热身")
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text("跑前热身", Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Text("已完成 ${current - if (batterySkipped && !state.batteryUnrestricted && current > 3) 1 else 0} / 5 项", Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(32.dp))
                    Stepper(current, state.batteryUnrestricted)
                    Spacer(Modifier.height(28.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(28.dp))
                    if (certificateInstructions) {
                        val name = state.certificateFileName ?: "ibudaoa-连接证书.cer.crt"
                        Text("1.在设置里搜索“CA证书”\n\n2.授权安装\n\n3.在Downloads文件夹里选择ibudaoa安装证书并安装",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (name != "ibudaoa-连接证书.cer.crt") Text("实际文件名：$name")
                    } else if (!certificateStep && capture.phase != CapturePhase.ERROR &&
                        (capture.active || needsCapture) && capture.phase != CapturePhase.FINALIZING) {
                        Text("1.允许临时VPN\n\n2.在乐跑界面（就是那个大鸟的界面）停几秒\n\n3.等通知显示已完成，点击通知信息返回",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    } else if (locationStep) {
                        Text("启用校园地图", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val uriHandler = LocalUriHandler.current
                        TextButton(onClick = { runCatching { uriHandler.openUri("https://lbs.amap.com/pages/privacy/") } }) {
                            Text("查看高德隐私政策")
                        }
                    } else {
                        Text(heading, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (roadStep && !mapKeyAction) {
                            Spacer(Modifier.height(16.dp))
                            val total = roads?.plannedLinks ?: 0
                            if (ready || total > 0) {
                                val progress = if (ready) 1f else
                                    (roads!!.links.size.toFloat() / total).coerceIn(0f, 1f)
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            } else if (failed) {
                                LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                if (batteryStep) {
                    val context = LocalContext.current
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.OutlinedButton(onClick = onSkipBattery, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("跳过") }
                        Button(onClick = { io.github.ibudaoa.running.BackgroundPolicy.openSettings(context) },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text("去设置") }
                    }
                } else {
                    Button(
                        onClick = { if (mapKeyAction) showMapKey = true else onContinue() },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RoundedCornerShape(28.dp),
                    ) {
                        Text(if (certificateReadLocked) "去设置($certificateReadSeconds)" else button,
                            style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
    // Layoutlib renders the same card inline; the device retains its modal window.
    if (LocalInspectionMode.current) content()
    else Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
    if (canShowMapKey && showMapKey) {
        MapKeyDialog(onClose = { showMapKey = false }, onSave = onSaveMapKey)
    }
}

private fun formatRuleTime(seconds: Int): String = if (seconds % 60 == 0)
    String.format(Locale.ROOT, "%02d:%02d", seconds / 3600, seconds / 60 % 60)
    else String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)

private fun formatPace(seconds: Int): String = String.format(Locale.ROOT, "%d′%02d″", seconds / 60, seconds % 60)

@Composable
private fun Stepper(current: Int, batteryComplete: Boolean = true) {
    val labels = listOf("授权准备", "连接账号", "启用校园地图", "熄屏显示", "运行准备")
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val unit = size.width / labels.size
            repeat(labels.size - 1) { index ->
                drawLine(if (index < current && (index != 3 || batteryComplete)) colors.primary else colors.outlineVariant,
                    Offset(unit * (index + 0.5f), size.height / 2),
                    Offset(unit * (index + 1.5f), size.height / 2), strokeWidth = 2.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, label ->
                val completed = index < current && (index != 3 || batteryComplete)
                Column(Modifier.weight(1f).semantics {
                    contentDescription = "$label，${if (completed) "已完成" else if (index == current) "当前步骤" else "未完成"}"
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(36.dp).background(if (completed) colors.primary else colors.surface, CircleShape)
                        .border(2.dp, if (index <= current) colors.primary else colors.outlineVariant, CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (completed) Icon(Icons.Default.Check, null, Modifier.size(22.dp), tint = colors.onPrimary)
                        else if (index == current) Box(Modifier.size(10.dp).background(colors.primary, CircleShape))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(label, textAlign = TextAlign.Center, fontSize = 11.sp)
                }
            }
        }
    }
}
