package com.notinomi.audioroutetest

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.notinomi.audioroutetest.ui.AiConnectionState
import com.notinomi.audioroutetest.ui.AppInfo
import com.notinomi.audioroutetest.ui.NotiNomiApp
import com.notinomi.audioroutetest.ui.NotiNomiTheme
import com.notinomi.audioroutetest.ui.ProductActions
import com.notinomi.audioroutetest.ui.ProductUiState
import androidx.compose.ui.graphics.asImageBitmap
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var audioManager: AudioManager
    private lateinit var preferences: NotificationPreferences
    private lateinit var aiSettings: DeepSeekSettings

    private var apps: List<AppInfo> = emptyList()
    private var appsLoading = true
    private var deviceCallbackRegistered = false
    private var pendingEnableAfterNotificationPermission = false
    private var aiConnectionState = AiConnectionState.IDLE
    private var uiState by mutableStateOf<ProductUiState?>(null)

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshUiState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshUiState()
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        AppRuntime.log.add("UI", "BLUETOOTH_CONNECT_PERMISSION granted=$granted")
        if (granted) {
            registerDeviceCallback()
            if (preferences.snapshot().enabled) {
                AnnouncementForegroundService.start(this)
            }
            showBluetoothDeviceDialog()
        } else {
            toast("需要蓝牙权限才能选择车机输出")
        }
        refreshUiState()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        AppRuntime.log.add("UI", "POST_NOTIFICATIONS_PERMISSION granted=$granted")
        if (pendingEnableAfterNotificationPermission && granted) {
            pendingEnableAfterNotificationPermission = false
            setBroadcastEnabled(true)
        } else {
            pendingEnableAfterNotificationPermission = false
            if (!granted) toast("需要通知权限才能保持播报服务运行")
            refreshUiState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        audioManager = getSystemService(AudioManager::class.java)
        preferences = NotificationPreferences(applicationContext)
        aiSettings = DeepSeekSettings(applicationContext)
        refreshUiState()

        setContentView(
            androidx.compose.ui.platform.ComposeView(this).apply {
                setContent {
                    NotiNomiTheme {
                        uiState?.let { state ->
                            NotiNomiApp(
                                state = state,
                                actions = productActions(),
                            )
                        }
                    }
                }
            },
        )

        observeRuntime()
        loadInstalledApps()
        if (hasBluetoothPermission()) registerDeviceCallback()
        AppRuntime.log.add("SYSTEM", "PRODUCT_UI_V2_STARTED version=${BuildConfig.VERSION_NAME}")
    }

    override fun onResume() {
        super.onResume()
        if (::preferences.isInitialized) {
            if (hasBluetoothPermission()) registerDeviceCallback()
            if (
                preferences.snapshot().enabled &&
                MessageBroadcastManager.engineState.value ==
                MessageBroadcastManager.EngineState.NOT_INITIALIZED
            ) {
                AnnouncementForegroundService.start(this)
            }
            refreshUiState()
        }
    }

    override fun onStop() {
        if (
            ::preferences.isInitialized &&
            preferences.snapshot().lockScreenPolicy ==
            NotificationPreferences.LockScreenPolicy.SKIP &&
            getSystemService(KeyguardManager::class.java).isDeviceLocked
        ) {
            AppRuntime.clearRecentMessage()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (deviceCallbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            deviceCallbackRegistered = false
        }
        super.onDestroy()
    }

    private fun productActions() = ProductActions(
        onSetEnabled = ::requestBroadcastEnabled,
        onOpenNotificationAccess = ::openNotificationSettings,
        onSelectDevice = ::requestDeviceSelection,
        onPlaySample = ::playSample,
        onSetAppAllowed = { packageName, allowed ->
            preferences.setPackageAllowed(packageName, allowed)
            AppRuntime.log.add("UI", "ALLOWED_APP_CHANGED allowed=$allowed")
            refreshUiState()
        },
        onSetAllowedApps = { packages ->
            preferences.setAllowedPackages(packages)
            AppRuntime.log.add("UI", "ALLOWED_APPS_REPLACED count=${packages.size}")
            refreshUiState()
        },
        onReloadApps = ::loadInstalledApps,
        onSetOutputMode = { outputMode ->
            preferences.setOutputMode(outputMode)
            AppRuntime.log.add("UI", "OUTPUT_MODE_CHANGED value=${outputMode.name}")
            refreshUiState()
        },
        onSetReplayMissedOnReconnect = { enabled ->
            preferences.setReplayMissedOnReconnect(enabled)
            AppRuntime.log.add("UI", "REPLAY_MISSED_ON_RECONNECT value=$enabled")
            refreshUiState()
        },
        onSetBatchTiming = { quietMillis, maximumMillis ->
            preferences.setBatchTiming(quietMillis, maximumMillis)
            AppRuntime.log.add(
                "UI",
                "BATCH_TIMING_CHANGED quietMs=$quietMillis maxMs=$maximumMillis",
            )
            refreshUiState()
        },
        onSetAiEnabled = { enabled ->
            aiSettings.setEnabled(enabled)
            AppRuntime.log.add("AI", "AI_SUMMARY_ENABLED value=$enabled")
            refreshUiState()
        },
        onSaveApiKey = { apiKey ->
            if (apiKey.isBlank()) {
                toast("请输入 API Key")
            } else {
                aiSettings.saveApiKey(apiKey)
                aiConnectionState = AiConnectionState.IDLE
                AppRuntime.log.add("AI", "API_KEY_CONFIGURED value=true")
                toast("API Key 已加密保存")
                refreshUiState()
            }
        },
        onDeleteApiKey = {
            aiSettings.deleteApiKey()
            aiConnectionState = AiConnectionState.IDLE
            AppRuntime.log.add("AI", "API_KEY_CONFIGURED value=false")
            refreshUiState()
        },
        onTestAiConnection = ::testAiConnection,
        onSetAiThreshold = { threshold ->
            aiSettings.setLongMessageThreshold(threshold)
            AppRuntime.log.add("AI", "LONG_MESSAGE_THRESHOLD value=$threshold")
            refreshUiState()
        },
        onSetAiStyle = { style ->
            aiSettings.setSummaryStyle(style)
            AppRuntime.log.add("AI", "SUMMARY_STYLE value=${style.name}")
            refreshUiState()
        },
        onSetCustomInstruction = { instruction ->
            aiSettings.setCustomInstruction(instruction)
            AppRuntime.log.add(
                "AI",
                "CUSTOM_INSTRUCTION_UPDATED chars=${instruction.trim().length}",
            )
            toast("自定义播报要求已保存")
            refreshUiState()
        },
        onRestoreCustomInstruction = {
            aiSettings.restoreDefaultCustomInstruction()
            AppRuntime.log.add("AI", "CUSTOM_INSTRUCTION_RESTORED")
            refreshUiState()
        },
        onSetPrivacyMode = { enabled ->
            preferences.setPrivacyModeEnabled(enabled)
            AppRuntime.log.add("UI", "PRIVACY_MODE value=$enabled")
            refreshUiState()
        },
        onSetPrivacyFields = { announceSender, announceContent ->
            preferences.setPrivacyAnnouncementFields(
                announceSender = announceSender,
                announceContent = announceContent,
            )
            AppRuntime.log.add(
                "UI",
                "PRIVACY_FIELDS sender=$announceSender content=$announceContent",
            )
            refreshUiState()
        },
        onSetLockPolicy = { policy ->
            preferences.setLockScreenPolicy(policy)
            AppRuntime.log.add("UI", "LOCK_SCREEN_POLICY value=${policy.name}")
            refreshUiState()
        },
        onOpenVoiceSettings = {
            runCatching {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            }.onFailure {
                toast("无法打开系统语音设置")
            }
        },
        onOpenHelp = { startActivity(Intent(this, HelpActivity::class.java)) },
        onOpenLogs = { startActivity(Intent(this, LogActivity::class.java)) },
        onOpenDiagnostics = {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        },
    )

    private fun observeRuntime() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    MessageBroadcastManager.engineState.collect { refreshUiState() }
                }
                launch {
                    AppRuntime.notificationListenerConnected.collect { refreshUiState() }
                }
                launch {
                    AppRuntime.recentMessage.collect { refreshUiState() }
                }
            }
        }
    }

    private fun loadInstalledApps() {
        appsLoading = true
        refreshUiState()
        lifecycleScope.launch {
            apps = withContext(Dispatchers.Default) { queryLaunchableApps() }
            appsLoading = false
            AppRuntime.log.add("UI", "APP_LIST_LOADED count=${apps.size}")
            refreshUiState()
        }
    }

    private fun queryLaunchableApps(): List<AppInfo> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        return activities
            .mapNotNull { resolveInfo ->
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (packageName == this.packageName) return@mapNotNull null
                AppInfo(
                    packageName = packageName,
                    label = resolveInfo.loadLabel(packageManager).toString()
                        .ifBlank { packageName },
                    icon = runCatching {
                        resolveInfo.loadIcon(packageManager)
                            .toBitmap(width = 96, height = 96)
                            .asImageBitmap()
                    }.getOrNull(),
                )
            }
            .distinctBy(AppInfo::packageName)
            .sortedWith(
                compareByDescending<AppInfo> {
                    it.packageName == NotificationPreferences.WECHAT_PACKAGE
                }.thenComparator { first, second ->
                    collator.compare(first.label, second.label)
                },
            )
    }

    private fun requestBroadcastEnabled(enabled: Boolean) {
        if (!enabled) {
            setBroadcastEnabled(false)
            return
        }
        if (!hasNotificationAccess()) {
            toast("请先授予通知访问权限")
            openNotificationSettings()
            return
        }
        if (preferences.snapshot().allowedPackages.isEmpty()) {
            toast("请先在“应用”页选择至少一个应用")
            return
        }
        val carMode =
            preferences.snapshot().outputMode == NotificationPreferences.OutputMode.CAR
        if (carMode && !hasBluetoothPermission()) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val selectedDevice = if (carMode) selectedBluetoothDevice() else null
        if (carMode && selectedDevice == null) {
            showBluetoothDeviceDialog()
            return
        }
        if (carMode && preferences.snapshot().targetDeviceName == null) {
            preferences.setTargetDeviceName(selectedDevice?.productName?.toString())
        }
        if (!hasPostNotificationsPermission()) {
            pendingEnableAfterNotificationPermission = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        setBroadcastEnabled(true)
    }

    private fun setBroadcastEnabled(enabled: Boolean) {
        preferences.setEnabled(enabled)
        if (enabled) {
            AnnouncementForegroundService.start(this)
        } else {
            AnnouncementForegroundService.stop(this)
            AppRuntime.clearRecentMessage()
        }
        AppRuntime.log.add("UI", "BROADCAST_ENABLED value=$enabled")
        toast(if (enabled) "消息播报已开启" else "消息播报已暂停")
        refreshUiState()
    }

    private fun playSample() {
        if (
            preferences.snapshot().outputMode == NotificationPreferences.OutputMode.CAR &&
            !hasBluetoothPermission()
        ) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val now = System.currentTimeMillis()
        val sample = NotificationMessage(
            packageName = packageName,
            notificationKey = "sample-$now",
            notificationId = 0,
            notificationTag = "sample",
            postedAtMillis = now,
            messageAtMillis = now,
            sender = "NotiNomi",
            conversation = null,
            content = getString(R.string.sample_message),
            speechText = getString(R.string.sample_message),
            dedupeKey = "sample-$now",
            source = NotificationMessage.Source.EXTRAS,
        )
        if (MessageBroadcastManager.enqueue(sample)) {
            toast("示例消息已加入播报队列")
        }
    }

    private fun testAiConnection(enteredApiKey: String) {
        val key = enteredApiKey.trim().ifBlank { aiSettings.readApiKey().orEmpty() }
        if (key.isBlank()) {
            toast("请先输入或保存 API Key")
            return
        }
        aiConnectionState = AiConnectionState.TESTING
        refreshUiState()
        lifecycleScope.launch {
            val result = DeepSeekClient().verify(key)
            aiConnectionState = if (result.isSuccess) {
                AiConnectionState.SUCCESS
            } else {
                AiConnectionState.FAILED
            }
            AppRuntime.log.add("AI", "CONNECTION_TEST success=${result.isSuccess}")
            refreshUiState()
        }
    }

    private fun openNotificationSettings() {
        AppRuntime.log.add("UI", "OPEN_NOTIFICATION_LISTENER_SETTINGS")
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun requestDeviceSelection() {
        if (
            preferences.snapshot().outputMode ==
            NotificationPreferences.OutputMode.PHONE_SPEAKER
        ) {
            toast("当前使用手机调试输出，可在“播报与输出”中切换")
            return
        }
        if (!hasBluetoothPermission()) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            showBluetoothDeviceDialog()
        }
    }

    private fun showBluetoothDeviceDialog() {
        val devices = availableBluetoothDevices()
        if (devices.isEmpty()) {
            toast("未找到可用的蓝牙通话设备")
            refreshUiState()
            return
        }
        if (devices.size == 1) {
            preferences.setTargetDeviceName(devices.single().productName?.toString())
            AppRuntime.log.add("UI", "TARGET_DEVICE_SELECTED single=true")
            if (preferences.snapshot().enabled) {
                AnnouncementForegroundService.start(this)
            }
            if (preferences.snapshot().replayMissedOnReconnect) {
                NotificationBackfillCoordinator.request()
            }
            refreshUiState()
            return
        }
        val targetName = preferences.snapshot().targetDeviceName
        val checked = devices.indexOfFirst { it.productName?.toString() == targetName }
        AlertDialog.Builder(this)
            .setTitle("选择车机输出")
            .setSingleChoiceItems(
                devices.map { DeviceSnapshot.run { it.description() } }.toTypedArray(),
                checked,
            ) { dialog, which ->
                preferences.setTargetDeviceName(devices[which].productName?.toString())
                AppRuntime.log.add("UI", "TARGET_DEVICE_SELECTED single=false")
                dialog.dismiss()
                if (preferences.snapshot().enabled) {
                    AnnouncementForegroundService.start(this)
                }
                if (preferences.snapshot().replayMissedOnReconnect) {
                    NotificationBackfillCoordinator.request()
                }
                refreshUiState()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun availableBluetoothDevices(): List<AudioDeviceInfo> {
        if (!hasBluetoothPermission()) return emptyList()
        return runCatching {
            audioManager.availableCommunicationDevices.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }.getOrDefault(emptyList())
    }

    private fun selectedBluetoothDevice(): AudioDeviceInfo? {
        val devices = availableBluetoothDevices()
        val targetName = preferences.snapshot().targetDeviceName
        return if (targetName != null) {
            devices.firstOrNull { it.productName?.toString() == targetName }
        } else {
            devices.singleOrNull()
        }
    }

    private fun refreshUiState() {
        if (!::preferences.isInitialized || !::aiSettings.isInitialized) return
        val bluetoothPermission = hasBluetoothPermission()
        val availableDevices = if (bluetoothPermission) {
            availableBluetoothDevices()
        } else {
            emptyList()
        }
        val targetName = preferences.snapshot().targetDeviceName
        val selectedName = if (targetName != null) {
            availableDevices.firstOrNull {
                it.productName?.toString() == targetName
            }?.productName?.toString()
        } else {
            availableDevices.singleOrNull()?.productName?.toString()
        }
        uiState = ProductUiState(
            preferences = preferences.snapshot(),
            ai = aiSettings.snapshot(),
            notificationAccess = hasNotificationAccess(),
            listenerConnected = AppRuntime.notificationListenerConnected.value,
            bluetoothPermission = bluetoothPermission,
            selectedDeviceName = selectedName,
            availableDeviceNames = availableDevices.map {
                it.productName?.toString().orEmpty().ifBlank { "蓝牙通话设备" }
            },
            engineState = MessageBroadcastManager.engineState.value,
            recentMessage = AppRuntime.recentMessage.value,
            apps = apps,
            appsLoading = appsLoading,
            aiConnectionState = aiConnectionState,
        )
    }

    private fun registerDeviceCallback() {
        if (deviceCallbackRegistered || !hasBluetoothPermission()) return
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        deviceCallbackRegistered = true
    }

    private fun hasNotificationAccess(): Boolean =
        packageName in NotificationManagerCompat.getEnabledListenerPackages(this)

    private fun hasBluetoothPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasPostNotificationsPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
