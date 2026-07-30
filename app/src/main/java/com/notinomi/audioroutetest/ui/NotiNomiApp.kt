package com.notinomi.audioroutetest.ui

import android.view.SoundEffectConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.notinomi.audioroutetest.AiPromptPolicy
import com.notinomi.audioroutetest.AppRuntime
import com.notinomi.audioroutetest.DeepSeekSettings
import com.notinomi.audioroutetest.MessageBroadcastManager
import com.notinomi.audioroutetest.NotificationPreferences
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

data class AppInfo(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

enum class AiConnectionState {
    IDLE,
    TESTING,
    SUCCESS,
    FAILED,
}

data class ProductUiState(
    val preferences: NotificationPreferences.Snapshot,
    val ai: DeepSeekSettings.Snapshot,
    val notificationAccess: Boolean,
    val listenerConnected: Boolean,
    val bluetoothPermission: Boolean,
    val selectedDeviceName: String?,
    val availableDeviceNames: List<String>,
    val engineState: MessageBroadcastManager.EngineState,
    val recentMessage: AppRuntime.RecentMessage?,
    val apps: List<AppInfo>,
    val appsLoading: Boolean,
    val aiConnectionState: AiConnectionState,
) {
    val outputReady: Boolean
        get() = preferences.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER ||
            selectedDeviceName != null

    val setupComplete: Boolean
        get() = notificationAccess &&
            listenerConnected &&
            preferences.allowedPackages.isNotEmpty() &&
            outputReady &&
            engineState == MessageBroadcastManager.EngineState.READY

    val sampleEnabled: Boolean
        get() = preferences.enabled && outputReady &&
            engineState == MessageBroadcastManager.EngineState.READY
}

data class ProductActions(
    val onSetEnabled: (Boolean) -> Unit,
    val onOpenNotificationAccess: () -> Unit,
    val onSelectDevice: () -> Unit,
    val onPlaySample: () -> Unit,
    val onSetAppAllowed: (String, Boolean) -> Unit,
    val onSetAllowedApps: (Set<String>) -> Unit,
    val onReloadApps: () -> Unit,
    val onSetOutputMode: (NotificationPreferences.OutputMode) -> Unit,
    val onSetReplayMissedOnReconnect: (Boolean) -> Unit,
    val onSetBatchTiming: (Long, Long) -> Unit,
    val onSetAiEnabled: (Boolean) -> Unit,
    val onSaveApiKey: (String) -> Unit,
    val onDeleteApiKey: () -> Unit,
    val onTestAiConnection: (String) -> Unit,
    val onSetAiThreshold: (Int) -> Unit,
    val onSetAiStyle: (AiPromptPolicy.SummaryStyle) -> Unit,
    val onSetCustomInstruction: (String) -> Unit,
    val onRestoreCustomInstruction: () -> Unit,
    val onSetPrivacyMode: (Boolean) -> Unit,
    val onSetPrivacyFields: (Boolean, Boolean) -> Unit,
    val onSetLockPolicy: (NotificationPreferences.LockScreenPolicy) -> Unit,
    val onOpenVoiceSettings: () -> Unit,
    val onOpenHelp: () -> Unit,
    val onOpenLogs: () -> Unit,
    val onOpenDiagnostics: () -> Unit,
)

private enum class MainDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME("home", "首页", Icons.Default.Home),
    APPS("apps", "应用", Icons.Default.Apps),
    SETTINGS("settings", "设置", Icons.Default.Settings),
}

private object DetailRoute {
    const val OUTPUT = "settings/output"
    const val AI = "settings/ai"
    const val VOICE = "settings/voice"
    const val PRIVACY = "settings/privacy"
    const val HELP = "settings/help"
}

@Composable
fun NotiNomiApp(
    state: ProductUiState,
    actions: ProductActions,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val topLevel = MainDestination.entries.any { it.route == destination?.route }

    Scaffold(
        bottomBar = {
            if (topLevel) {
                NavigationBar {
                    MainDestination.entries.forEach { item ->
                        NavigationBarItem(
                            selected = destination?.hierarchy?.any { it.route == item.route } == true,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(MainDestination.HOME.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { contentPadding ->
        NavHost(
            navController = navController,
            startDestination = MainDestination.HOME.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            composable(MainDestination.HOME.route) {
                HomeScreen(
                    state = state,
                    onSetEnabled = actions.onSetEnabled,
                    onSetPrivacyMode = actions.onSetPrivacyMode,
                    onOpenApps = { navController.navigate(MainDestination.APPS.route) },
                    onOpenNotificationAccess = actions.onOpenNotificationAccess,
                    onSelectDevice = actions.onSelectDevice,
                    onPlaySample = actions.onPlaySample,
                )
            }
            composable(MainDestination.APPS.route) {
                AppsScreen(state = state, actions = actions)
            }
            composable(MainDestination.SETTINGS.route) {
                SettingsScreen(
                    state = state,
                    onNavigate = navController::navigate,
                )
            }
            composable(DetailRoute.OUTPUT) {
                OutputSettingsScreen(
                    state = state,
                    actions = actions,
                    onBack = navController::navigateUp,
                )
            }
            composable(DetailRoute.AI) {
                AiSettingsScreen(
                    state = state,
                    actions = actions,
                    onBack = navController::navigateUp,
                )
            }
            composable(DetailRoute.VOICE) {
                VoiceSettingsScreen(
                    onOpenVoiceSettings = actions.onOpenVoiceSettings,
                    onBack = navController::navigateUp,
                )
            }
            composable(DetailRoute.PRIVACY) {
                PrivacySettingsScreen(
                    state = state,
                    actions = actions,
                    onBack = navController::navigateUp,
                )
            }
            composable(DetailRoute.HELP) {
                HelpSettingsScreen(
                    actions = actions,
                    onBack = navController::navigateUp,
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    state: ProductUiState,
    onSetEnabled: (Boolean) -> Unit,
    onSetPrivacyMode: (Boolean) -> Unit,
    onOpenApps: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onSelectDevice: () -> Unit,
    onPlaySample: () -> Unit,
) {
    val status = when {
        state.preferences.enabled && state.setupComplete ->
            StatusCopy("已准备好", "新消息会自动整理并播报", true)
        state.preferences.enabled ->
            StatusCopy("还差一步", firstSetupIssue(state), false)
        else ->
            StatusCopy("播报已暂停", "需要时打开开关即可继续", false)
    }
    val issueAction = when {
        !state.notificationAccess -> "授权通知访问" to onOpenNotificationAccess
        state.preferences.allowedPackages.isEmpty() -> "选择允许的应用" to onOpenApps
        state.preferences.outputMode == NotificationPreferences.OutputMode.CAR &&
            (!state.bluetoothPermission || state.selectedDeviceName == null) ->
            "连接车机输出" to onSelectDevice
        else -> null
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 24.dp,
            end = 20.dp,
            bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                text = "NotiNomi",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StatusOrb(active = state.preferences.enabled && state.setupComplete)
                Spacer(Modifier.height(16.dp))
                Text(status.title, style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    status.body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AnimatedVisibility(visible = issueAction != null && state.preferences.enabled) {
                    issueAction?.let { (label, action) ->
                        TextButton(
                            onClick = action,
                            modifier = Modifier.padding(top = 4.dp),
                        ) { Text(label) }
                    }
                }
            }
        }
        item {
                PrimaryControlCard(
                    enabled = state.preferences.enabled,
                    privacyModeEnabled = state.preferences.privacyModeEnabled,
                    outputLabel = outputLabel(state),
                    outputReady = state.outputReady,
                    onSetEnabled = { enabled ->
                        when {
                            !enabled -> onSetEnabled(false)
                            !state.notificationAccess -> onOpenNotificationAccess()
                            state.preferences.allowedPackages.isEmpty() -> onOpenApps()
                            state.preferences.outputMode ==
                                NotificationPreferences.OutputMode.CAR &&
                                !state.outputReady -> onSelectDevice()
                            else -> onSetEnabled(true)
                        }
                    },
                    onSetPrivacyMode = onSetPrivacyMode,
                    onSelectDevice = onSelectDevice,
                )
        }
        item {
            RecentBroadcastCard(
                recent = state.recentMessage,
                sampleEnabled = state.sampleEnabled,
                onPlaySample = onPlaySample,
            )
        }
    }
}

private data class StatusCopy(
    val title: String,
    val body: String,
    val ready: Boolean,
)

private fun firstSetupIssue(state: ProductUiState): String = when {
    !state.notificationAccess -> "请先授权通知访问"
    !state.listenerConnected -> "通知服务正在连接"
    state.preferences.allowedPackages.isEmpty() -> "请选择允许播报的应用"
    !state.outputReady -> "请选择并连接播报输出"
    state.engineState == MessageBroadcastManager.EngineState.UNAVAILABLE -> "系统语音暂不可用"
    state.engineState != MessageBroadcastManager.EngineState.READY -> "语音引擎正在准备"
    else -> "正在完成准备"
}

private fun outputLabel(state: ProductUiState): String = when {
    state.preferences.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER ->
        "手机调试 · 已选择"
    state.selectedDeviceName != null -> "车机输出 · 已连接"
    !state.bluetoothPermission -> "车机输出 · 需要权限"
    else -> "车机输出 · 未连接"
}

@Composable
private fun StatusOrb(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "status-orb")
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1_800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outline
    Canvas(modifier = Modifier.size(126.dp)) {
        val color = if (active) primary else muted
        drawCircle(color.copy(alpha = 0.08f), radius = size.minDimension / 2)
        drawCircle(color.copy(alpha = 0.14f), radius = size.minDimension * 0.38f * pulse)
        drawCircle(color.copy(alpha = 0.22f), radius = size.minDimension * 0.25f)
        drawArc(
            color = color,
            startAngle = 205f,
            sweepAngle = if (active) 280f else 160f,
            useCenter = false,
            topLeft = Offset(size.width * 0.28f, size.height * 0.28f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.44f, size.height * 0.44f),
            style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun PrimaryControlCard(
    enabled: Boolean,
    privacyModeEnabled: Boolean,
    outputLabel: String,
    outputReady: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    onSetPrivacyMode: (Boolean) -> Unit,
    onSelectDevice: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("消息播报", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (enabled) "已开启" else "已关闭",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = onSetEnabled)
            }
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSelectDevice),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (outputReady) Icons.Default.BluetoothConnected else Icons.Default.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.size(12.dp))
                Text(outputLabel, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ChevronRight, contentDescription = "选择输出")
            }
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("隐私模式")
                    Text(
                        if (privacyModeEnabled) "按你的设置隐藏发送者或内容" else "播报完整消息",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = privacyModeEnabled,
                    onCheckedChange = onSetPrivacyMode,
                )
            }
        }
    }
}

@Composable
private fun RecentBroadcastCard(
    recent: AppRuntime.RecentMessage?,
    sampleEnabled: Boolean,
    onPlaySample: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "最近播报",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onPlaySample,
                    enabled = sampleEnabled,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("播放示例")
                }
            }
            Spacer(Modifier.height(12.dp))
            if (recent == null) {
                Text(
                    "暂无播报记录。消息内容只保存在内存中。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(Date(recent.completedAtMillis))
                Text(
                    "${recent.appName} · $time",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    listOfNotNull(recent.sender, recent.content).joinToString("："),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsScreen(
    state: ProductUiState,
    actions: ProductActions,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(state.apps, query) {
        state.apps.filter {
            query.isBlank() ||
                it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("允许的应用") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                bottom = 24.dp,
            ),
        ) {
            item {
                Text(
                    "只读取你明确选择的应用通知",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("搜索应用") },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "已选择 ${state.preferences.allowedPackages.size} 个",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row {
                        TextButton(
                            onClick = {
                                actions.onSetAllowedApps(state.apps.map { it.packageName }.toSet())
                            },
                            enabled = state.apps.isNotEmpty(),
                        ) { Text("全选") }
                        TextButton(
                            onClick = { actions.onSetAllowedApps(emptySet()) },
                            enabled = state.preferences.allowedPackages.isNotEmpty(),
                        ) { Text("清空") }
                        IconButton(onClick = actions.onReloadApps) {
                            Icon(Icons.Default.Restore, contentDescription = "重新扫描")
                        }
                    }
                }
                if (state.appsLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            items(filtered, key = { it.packageName }) { app ->
                val selected = app.packageName in state.preferences.allowedPackages
                AppRow(
                    app = app,
                    selected = selected,
                    onClick = { actions.onSetAppAllowed(app.packageName, !selected) },
                )
            }
            if (!state.appsLoading && filtered.isEmpty()) {
                item {
                    Text(
                        if (query.isBlank()) "没有找到可启动的应用" else "没有匹配的应用",
                        modifier = Modifier.padding(vertical = 36.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppRow(
    app: AppInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(app.label) },
        supportingContent = {
            Text(if (selected) "允许播报" else "不播报")
        },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (app.icon != null) {
                    Image(
                        bitmap = app.icon,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(4.dp),
                    )
                } else {
                    Text(
                        app.label.take(1).uppercase(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        trailingContent = {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "已选择",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: ProductUiState,
    onNavigate: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            item { SettingsSectionTitle("播报") }
            item {
                SettingsRow(
                    icon = Icons.Default.NotificationsActive,
                    title = "播报与输出",
                    summary = outputLabel(state),
                    onClick = { onNavigate(DetailRoute.OUTPUT) },
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.AutoAwesome,
                    title = "AI 摘要",
                    summary = when {
                        state.ai.enabled && state.ai.hasApiKey -> "DeepSeek 已开启"
                        state.ai.hasApiKey -> "已配置，当前关闭"
                        else -> "未配置 API Key"
                    },
                    onClick = { onNavigate(DetailRoute.AI) },
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.RecordVoiceOver,
                    title = "音色",
                    summary = "跟随系统语音服务",
                    onClick = { onNavigate(DetailRoute.VOICE) },
                )
            }
            item { SettingsSectionTitle("隐私与支持") }
            item {
                SettingsRow(
                    icon = Icons.Default.Lock,
                    title = "隐私与锁屏",
                    summary = if (
                        state.preferences.privacyModeEnabled
                    ) {
                        "隐私模式已开启"
                    } else {
                        "播报完整消息"
                    },
                    onClick = { onNavigate(DetailRoute.PRIVACY) },
                )
            }
            item {
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.Help,
                    title = "帮助与诊断",
                    summary = "使用说明、日志与设备诊断",
                    onClick = { onNavigate(DetailRoute.HELP) },
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 20.dp, end = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        leadingContent = {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        content = content,
    )
}

@Composable
private fun OutputSettingsScreen(
    state: ProductUiState,
    actions: ProductActions,
    onBack: () -> Unit,
) {
    var quietSeconds by remember(state.preferences.quietWaitMillis) {
        mutableFloatStateOf(state.preferences.quietWaitMillis / 1_000f)
    }
    var maximumSeconds by remember(state.preferences.maxWaitMillis) {
        mutableFloatStateOf(state.preferences.maxWaitMillis / 1_000f)
    }
    DetailScaffold("播报与输出", onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item {
                SettingCard(title = "输出位置") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.preferences.outputMode ==
                                NotificationPreferences.OutputMode.CAR,
                            onClick = {
                                actions.onSetOutputMode(NotificationPreferences.OutputMode.CAR)
                            },
                            label = { Text("车机") },
                            leadingIcon = {
                                Icon(Icons.Default.BluetoothConnected, contentDescription = null)
                            },
                        )
                        FilterChip(
                            selected = state.preferences.outputMode ==
                                NotificationPreferences.OutputMode.PHONE_SPEAKER,
                            onClick = {
                                actions.onSetOutputMode(
                                    NotificationPreferences.OutputMode.PHONE_SPEAKER,
                                )
                            },
                            label = { Text("手机调试") },
                            leadingIcon = {
                                Icon(Icons.Default.PhoneAndroid, contentDescription = null)
                            },
                        )
                    }
                    if (state.preferences.outputMode == NotificationPreferences.OutputMode.CAR) {
                        FilledTonalButton(
                            onClick = actions.onSelectDevice,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.BluetoothConnected, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(state.selectedDeviceName ?: "选择已连接的车机设备")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("连接后补播未读条数")
                                Text(
                                    "只汇总通知栏中的 App 和条数，不读历史正文",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.preferences.replayMissedOnReconnect,
                                onCheckedChange = actions.onSetReplayMissedOnReconnect,
                            )
                        }
                    }
                }
            }
            item {
                SettingCard(title = "连续消息合并") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "安静等待",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            WheelNumberPicker(
                                value = quietSeconds.toInt(),
                                values = (0..10).toList(),
                                suffix = "秒",
                                onValueChange = { selected ->
                                    quietSeconds = selected.toFloat()
                                    if (maximumSeconds < quietSeconds) {
                                        maximumSeconds = quietSeconds.coerceAtLeast(1f)
                                    }
                                    actions.onSetBatchTiming(
                                        quietSeconds.toLong() * 1_000,
                                        maximumSeconds.toLong() * 1_000,
                                    )
                                },
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "最长等待",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            WheelNumberPicker(
                                value = maximumSeconds.toInt(),
                                values = (1..30).toList(),
                                suffix = "秒",
                                onValueChange = { selected ->
                                    maximumSeconds = selected.toFloat()
                                    if (quietSeconds > maximumSeconds) {
                                        quietSeconds = maximumSeconds
                                    }
                                    actions.onSetBatchTiming(
                                        quietSeconds.toLong() * 1_000,
                                        maximumSeconds.toLong() * 1_000,
                                    )
                                },
                            )
                        }
                    }
                    Text(
                        "停止来消息 ${quietSeconds.toInt()} 秒后播报，最多等待 " +
                            "${maximumSeconds.toInt()} 秒。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "同一会话的连续通知会先合并，再交给本地规则或 AI 摘要。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AiSettingsScreen(
    state: ProductUiState,
    actions: ProductActions,
    onBack: () -> Unit,
) {
    var showConsent by remember { mutableStateOf(false) }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var instruction by rememberSaveable { mutableStateOf(state.ai.customInstruction) }
    var threshold by remember(state.ai.longMessageThreshold) {
        mutableFloatStateOf(state.ai.longMessageThreshold.toFloat())
    }
    LaunchedEffect(state.ai.customInstruction) {
        instruction = state.ai.customInstruction
    }

    if (showConsent) {
        AlertDialog(
            onDismissRequest = { showConsent = false },
            title = { Text("开启 AI 摘要？") },
            text = {
                Text(
                    "需要摘要的通知文本会发送给 DeepSeek。API Key 加密保存在本机，" +
                        "关闭 AI 后仍可使用本地合并播报。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConsent = false
                    actions.onSetAiEnabled(true)
                }) { Text("同意并开启") }
            },
            dismissButton = {
                TextButton(onClick = { showConsent = false }) { Text("取消") }
            },
        )
    }

    DetailScaffold("AI 摘要", onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SettingCard(title = "DeepSeek") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(if (state.ai.enabled) "AI 摘要已开启" else "AI 摘要已关闭")
                            Text(
                                if (state.ai.hasApiKey) "API Key 已安全保存" else "尚未配置 API Key",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.ai.enabled,
                            onCheckedChange = {
                                if (it) showConsent = true else actions.onSetAiEnabled(false)
                            },
                        )
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (state.ai.hasApiKey) "输入新 Key 以替换" else "API Key") },
                        leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                actions.onSaveApiKey(apiKey)
                                apiKey = ""
                            },
                            enabled = apiKey.isNotBlank(),
                        ) { Text("保存") }
                        OutlinedButton(
                            onClick = { actions.onTestAiConnection(apiKey) },
                            enabled = state.aiConnectionState != AiConnectionState.TESTING &&
                                (apiKey.isNotBlank() || state.ai.hasApiKey),
                        ) {
                            Icon(Icons.Default.CloudDone, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text(
                                when (state.aiConnectionState) {
                                    AiConnectionState.TESTING -> "测试中"
                                    AiConnectionState.SUCCESS -> "连接正常"
                                    AiConnectionState.FAILED -> "测试失败"
                                    AiConnectionState.IDLE -> "测试连接"
                                },
                            )
                        }
                        IconButton(
                            onClick = actions.onDeleteApiKey,
                            enabled = state.ai.hasApiKey,
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "删除 API Key")
                        }
                    }
                }
            }
            item {
                SettingCard(title = "摘要触发") {
                    WheelNumberPicker(
                        value = threshold.toInt(),
                        values = (80..1_000 step 20).toList(),
                        suffix = "字",
                        onValueChange = {
                            threshold = it.toFloat()
                            actions.onSetAiThreshold(it)
                        },
                    )
                    Text("单条消息超过 ${threshold.toInt()} 字时使用 AI")
                    Text(
                        "同一会话有两条及以上连续消息时，也会尝试生成摘要。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingCard(title = "播报风格") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AiPromptPolicy.SummaryStyle.entries.forEach { style ->
                            FilterChip(
                                selected = state.ai.summaryStyle == style,
                                onClick = { actions.onSetAiStyle(style) },
                                label = {
                                    Text(
                                        when (style) {
                                            AiPromptPolicy.SummaryStyle.CONCISE -> "简洁"
                                            AiPromptPolicy.SummaryStyle.NATURAL -> "自然"
                                            AiPromptPolicy.SummaryStyle.KEY_POINTS -> "重点"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = instruction,
                        onValueChange = {
                            if (it.length <= AiPromptPolicy.MAX_CUSTOM_INSTRUCTION_LENGTH) {
                                instruction = it
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("自定义播报要求") },
                        supportingText = {
                            Text("${instruction.length}/${AiPromptPolicy.MAX_CUSTOM_INSTRUCTION_LENGTH}")
                        },
                        minLines = 4,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = actions.onRestoreCustomInstruction) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                            Spacer(Modifier.size(4.dp))
                            Text("恢复默认")
                        }
                        Button(
                            onClick = { actions.onSetCustomInstruction(instruction) },
                            enabled = instruction.isNotBlank() &&
                                instruction != state.ai.customInstruction,
                        ) { Text("保存要求") }
                    }
                    Text(
                        "自定义内容只影响表达方式。安全边界，以及长文本、连续消息、群聊的" +
                            "处理规则由应用固定维护，不能被覆盖。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceSettingsScreen(
    onOpenVoiceSettings: () -> Unit,
    onBack: () -> Unit,
) {
    DetailScaffold("音色", onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
        ) {
            SettingCard(title = "NotiNomi 离线音色") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.RecordVoiceOver,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Kokoro 中文音色包", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "将支持多种非系统女声和男声，下载后完全离线合成",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "运行时和下载校验正在接入。音色包未安装时继续使用系统语音，" +
                        "不会展示无法生效的选择项。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
            SettingCard(title = "当前回退音色") {
                Text("Android 系统中文语音", style = MaterialTheme.typography.titleMedium)
                Button(onClick = onOpenVoiceSettings) {
                    Text("打开系统语音设置")
                }
            }
        }
    }
}

@Composable
private fun PrivacySettingsScreen(
    state: ProductUiState,
    actions: ProductActions,
    onBack: () -> Unit,
) {
    DetailScaffold("隐私与锁屏", onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SettingCard(title = "隐私模式") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("启用隐私模式")
                            Text(
                                "也可以在首页快速开关",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.preferences.privacyModeEnabled,
                            onCheckedChange = actions.onSetPrivacyMode,
                        )
                    }
                    HorizontalDivider()
                    PrivacyFieldSwitch(
                        title = "播报发送者",
                        summary = "关闭后不读取联系人或群聊名称",
                        checked = state.preferences.announceSenderInPrivacyMode,
                        enabled = state.preferences.privacyModeEnabled,
                        onCheckedChange = {
                            actions.onSetPrivacyFields(
                                it,
                                state.preferences.announceContentInPrivacyMode,
                            )
                        },
                    )
                    PrivacyFieldSwitch(
                        title = "播报消息内容",
                        summary = "关闭后只播报 App 和消息条数",
                        checked = state.preferences.announceContentInPrivacyMode,
                        enabled = state.preferences.privacyModeEnabled,
                        onCheckedChange = {
                            actions.onSetPrivacyFields(
                                state.preferences.announceSenderInPrivacyMode,
                                it,
                            )
                        },
                    )
                    Text(
                        "示例：两项都关闭时，只会播报“微信收到3条消息”，不会出现“隐私消息”字样。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingCard(title = "锁屏") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("锁屏时暂停播报")
                            Text(
                                "避免在他人可听见时泄露消息",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.preferences.lockScreenPolicy ==
                                NotificationPreferences.LockScreenPolicy.SKIP,
                            onCheckedChange = {
                                actions.onSetLockPolicy(
                                    if (it) {
                                        NotificationPreferences.LockScreenPolicy.SKIP
                                    } else {
                                        NotificationPreferences.LockScreenPolicy.ANNOUNCE_FULL
                                    },
                                )
                            },
                        )
                    }
                }
            }
            item {
                SettingCard(title = "数据处理") {
                    PrivacyPoint("通知只来自“应用”页中明确选择的来源")
                    PrivacyPoint("最近播报内容仅保存在内存中，不建立消息历史库")
                    PrivacyPoint("API Key 使用 Android Keystore 加密后保存在本机")
                    PrivacyPoint("仅在需要 AI 摘要时向 DeepSeek 发送对应通知文本")
                }
            }
        }
    }
}

@Composable
private fun PrivacyFieldSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun PrivacyPoint(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            Icons.Default.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp),
        )
        Spacer(Modifier.size(10.dp))
        Text(text, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun HelpSettingsScreen(
    actions: ProductActions,
    onBack: () -> Unit,
) {
    DetailScaffold("帮助与诊断", onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item {
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.Help,
                    title = "使用说明",
                    summary = "权限、连接和常见问题",
                    onClick = actions.onOpenHelp,
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Description,
                    title = "运行日志",
                    summary = "查看或导出本次运行记录",
                    onClick = actions.onOpenLogs,
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.BugReport,
                    title = "设备诊断",
                    summary = "检查音频、蓝牙与电话能力",
                    onClick = actions.onOpenDiagnostics,
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Info,
                    title = "关于",
                    summary = "NotiNomi 1.0.0-dev",
                    onClick = {},
                )
            }
        }
    }
}

@Composable
private fun WheelNumberPicker(
    value: Int,
    values: List<Int>,
    suffix: String,
    onValueChange: (Int) -> Unit,
) {
    val initialIndex = values.indexOf(value).coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    var lastIndex by remember(values) { mutableStateOf(initialIndex) }

    LaunchedEffect(listState, values) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo.minByOrNull { item ->
                abs((item.offset + item.size / 2) - center)
            }?.index
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { index ->
                if (index != lastIndex && index in values.indices) {
                    lastIndex = index
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    view.playSoundEffect(SoundEffectConstants.CLICK)
                    onValueChange(values[index])
                }
            }
    }

    LaunchedEffect(value, values) {
        val target = values.indexOf(value)
        if (
            target >= 0 &&
            !listState.isScrollInProgress &&
            target != lastIndex
        ) {
            lastIndex = target
            listState.scrollToItem(target)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(144.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(48.dp)
                .background(
                    MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(14.dp),
                ),
        )
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 48.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(
                count = values.size,
                key = { values[it] },
            ) { index ->
                val selected = values[index] == value
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${values[index]} $suffix",
                        style = if (selected) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.bodyLarge
                        },
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.alpha(if (selected) 1f else 0.62f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingCard(
    title: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}
