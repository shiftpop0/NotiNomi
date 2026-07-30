package com.notinomi.audioroutetest

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.notinomi.audioroutetest.databinding.ActivityMainBinding
import java.text.Collator
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Archived before the Compose UI migration.
class MainActivity : AppCompatActivity() {
    private data class AppEntry(
        val packageName: String,
        val label: String,
    )

    private lateinit var binding: ActivityMainBinding
    private lateinit var audioManager: AudioManager
    private lateinit var preferences: NotificationPreferences
    private var installedApps: List<AppEntry> = emptyList()
    private var renderingMasterSwitch = false
    private var deviceCallbackRegistered = false
    private var pendingEnableAfterNotificationPermission = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            renderState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            renderState()
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        AppRuntime.log.add("UI", "BLUETOOTH_CONNECT_PERMISSION granted=$granted")
        if (granted) registerDeviceCallback()
        renderState()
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
            setMasterSwitchChecked(false)
            if (!granted) toast(R.string.permission_notification_needed)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()
        audioManager = getSystemService(AudioManager::class.java)
        preferences = NotificationPreferences(applicationContext)

        bindActions()
        observeRuntime()
        loadInstalledApps()
        if (hasBluetoothPermission()) registerDeviceCallback()
        AppRuntime.log.add("SYSTEM", "PRODUCT_UI_STARTED version=${BuildConfig.VERSION_NAME}")
    }

    override fun onResume() {
        super.onResume()
        if (hasBluetoothPermission()) registerDeviceCallback()
        if (
            preferences.snapshot().enabled &&
            MessageBroadcastManager.engineState.value ==
            MessageBroadcastManager.EngineState.NOT_INITIALIZED
        ) {
            AnnouncementForegroundService.start(this)
        }
        renderState()
    }

    override fun onStop() {
        if (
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

    private fun bindActions() {
        binding.masterSwitch.setOnCheckedChangeListener { _, checked ->
            if (renderingMasterSwitch) return@setOnCheckedChangeListener
            if (checked && !hasNotificationAccess()) {
                setMasterSwitchChecked(false)
                toast(R.string.notification_access_required)
                openNotificationSettings()
                return@setOnCheckedChangeListener
            }
            if (checked && preferences.snapshot().allowedPackages.isEmpty()) {
                setMasterSwitchChecked(false)
                toast(R.string.select_at_least_one_app)
                openAppSelection()
                return@setOnCheckedChangeListener
            }
            val carMode =
                preferences.snapshot().outputMode == NotificationPreferences.OutputMode.CAR
            if (checked && carMode && !hasBluetoothPermission()) {
                setMasterSwitchChecked(false)
                bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                return@setOnCheckedChangeListener
            }
            val selectedDevice = if (checked && carMode) selectedBluetoothDevice() else null
            if (checked && carMode && selectedDevice == null) {
                setMasterSwitchChecked(false)
                showBluetoothDeviceDialog()
                return@setOnCheckedChangeListener
            }
            if (checked && preferences.snapshot().targetDeviceName == null) {
                preferences.setTargetDeviceName(selectedDevice?.productName?.toString())
            }
            if (checked && !hasPostNotificationsPermission()) {
                pendingEnableAfterNotificationPermission = true
                setMasterSwitchChecked(false)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return@setOnCheckedChangeListener
            }
            setBroadcastEnabled(checked)
        }

        binding.openNotificationSettingsButton.setOnClickListener {
            openNotificationSettings()
        }
        binding.bluetoothStatus.setOnClickListener {
            if (!hasBluetoothPermission()) {
                bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                showBluetoothDeviceDialog()
            }
        }
        binding.rescanAppsButton.setOnClickListener {
            openAppSelection()
        }
        binding.pauseOnLockSwitch.setOnCheckedChangeListener { _, checked ->
            preferences.setLockScreenPolicy(
                if (checked) {
                    NotificationPreferences.LockScreenPolicy.SKIP
                } else {
                    NotificationPreferences.LockScreenPolicy.ANNOUNCE_FULL
                },
            )
            AppRuntime.log.add("UI", "LOCK_SCREEN_POLICY skip=$checked")
        }
        binding.outputModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val outputMode = if (checkedId == R.id.phoneOutputRadio) {
                NotificationPreferences.OutputMode.PHONE_SPEAKER
            } else {
                NotificationPreferences.OutputMode.CAR
            }
            preferences.setOutputMode(outputMode)
            AppRuntime.log.add("UI", "OUTPUT_MODE_CHANGED value=${outputMode.name}")
            renderState()
        }
        val timingListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (binding.maxWaitSeek.progress < binding.quietWaitSeek.progress) {
                    if (seekBar === binding.quietWaitSeek) {
                        binding.maxWaitSeek.progress = binding.quietWaitSeek.progress.coerceAtLeast(1)
                    } else {
                        binding.quietWaitSeek.progress = binding.maxWaitSeek.progress
                    }
                }
                renderBatchTiming()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val quietMillis = binding.quietWaitSeek.progress * 1_000L
                val maximumMillis = binding.maxWaitSeek.progress.coerceAtLeast(1) * 1_000L
                preferences.setBatchTiming(quietMillis, maximumMillis)
                AppRuntime.log.add(
                    "UI",
                    "BATCH_TIMING_CHANGED quietMs=$quietMillis maxMs=$maximumMillis",
                )
                toast(R.string.batch_timing_saved)
            }
        }
        binding.quietWaitSeek.setOnSeekBarChangeListener(timingListener)
        binding.maxWaitSeek.setOnSeekBarChangeListener(timingListener)
        binding.speakSampleButton.setOnClickListener {
            playSample()
        }
        binding.openLogsButton.setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
        binding.openHelpButton.setOnClickListener {
            startActivity(Intent(this, HelpActivity::class.java))
        }
        binding.openAiSettingsButton.setOnClickListener {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }
        binding.openDiagnosticsButton.setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
    }

    private fun observeRuntime() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    MessageBroadcastManager.engineState.collect {
                        renderState()
                    }
                }
                launch {
                    AppRuntime.notificationListenerConnected.collect {
                        renderState()
                    }
                }
                launch {
                    AppRuntime.recentMessage.collect { recent ->
                        binding.recentMessageText.text = if (recent == null) {
                            getString(R.string.recent_message_empty)
                        } else {
                            val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                                .format(Date(recent.completedAtMillis))
                            getString(
                                R.string.recent_message_format,
                                recent.appName,
                                time,
                                listOfNotNull(recent.sender, recent.content)
                                    .joinToString("："),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun loadInstalledApps() {
        binding.appsLoadingProgress.visibility = View.VISIBLE
        binding.rescanAppsButton.isEnabled = false
        lifecycleScope.launch {
            installedApps = withContext(Dispatchers.Default) {
                queryLaunchableApps()
            }
            binding.appsLoadingProgress.visibility = View.GONE
            binding.rescanAppsButton.isEnabled = true
            AppRuntime.log.add("UI", "APP_LIST_LOADED count=${installedApps.size}")
            renderAllowedApps()
        }
    }

    private fun queryLaunchableApps(): List<AppEntry> {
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
                AppEntry(
                    packageName = packageName,
                    label = resolveInfo.loadLabel(packageManager).toString().ifBlank { packageName },
                )
            }
            .distinctBy(AppEntry::packageName)
            .sortedWith(
                compareByDescending<AppEntry> {
                    it.packageName == NotificationPreferences.WECHAT_PACKAGE
                }.thenComparator { first, second ->
                    collator.compare(first.label, second.label)
                },
            )
    }

    private fun openAppSelection() {
        startActivity(Intent(this, AppSelectionActivity::class.java))
    }

    private fun renderState() {
        if (!::preferences.isInitialized || !::binding.isInitialized) return
        val snapshot = preferences.snapshot()
        val access = hasNotificationAccess()
        val listenerConnected = AppRuntime.notificationListenerConnected.value
        val bluetoothPermission = hasBluetoothPermission()
        val bluetoothDevice = if (bluetoothPermission) selectedBluetoothDevice() else null
        val engineState = MessageBroadcastManager.engineState.value
        val setupComplete = access &&
            listenerConnected &&
            snapshot.allowedPackages.isNotEmpty() &&
            (snapshot.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER ||
                bluetoothDevice != null) &&
            engineState == MessageBroadcastManager.EngineState.READY

        setMasterSwitchChecked(snapshot.enabled)
        binding.pauseOnLockSwitch.setOnCheckedChangeListener(null)
        binding.pauseOnLockSwitch.isChecked =
            snapshot.lockScreenPolicy == NotificationPreferences.LockScreenPolicy.SKIP
        binding.pauseOnLockSwitch.setOnCheckedChangeListener { _, checked ->
            preferences.setLockScreenPolicy(
                if (checked) {
                    NotificationPreferences.LockScreenPolicy.SKIP
                } else {
                    NotificationPreferences.LockScreenPolicy.ANNOUNCE_FULL
                },
            )
            AppRuntime.log.add("UI", "LOCK_SCREEN_POLICY skip=$checked")
        }
        binding.outputModeGroup.setOnCheckedChangeListener(null)
        binding.carOutputRadio.isChecked =
            snapshot.outputMode == NotificationPreferences.OutputMode.CAR
        binding.phoneOutputRadio.isChecked =
            snapshot.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER
        binding.outputModeHint.setText(
            if (snapshot.outputMode == NotificationPreferences.OutputMode.CAR) {
                R.string.output_mode_hint_car
            } else {
                R.string.output_mode_hint_phone
            },
        )
        binding.outputModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val outputMode = if (checkedId == R.id.phoneOutputRadio) {
                NotificationPreferences.OutputMode.PHONE_SPEAKER
            } else {
                NotificationPreferences.OutputMode.CAR
            }
            preferences.setOutputMode(outputMode)
            AppRuntime.log.add("UI", "OUTPUT_MODE_CHANGED value=${outputMode.name}")
            renderState()
        }

        binding.notificationAccessStatus.text = getString(
            when {
                !access -> R.string.notification_access_missing
                listenerConnected -> R.string.notification_access_granted
                else -> R.string.notification_listener_connecting
            },
        )
        binding.openNotificationSettingsButton.visibility = if (access) View.GONE else View.VISIBLE
        binding.bluetoothStatus.text = when {
            snapshot.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER ->
                getString(R.string.bluetooth_not_required)
            !bluetoothPermission -> getString(R.string.bluetooth_permission_missing)
            bluetoothDevice != null -> getString(
                R.string.bluetooth_connected,
                bluetoothDevice.productName?.toString().orEmpty().ifBlank { "车机" },
            )
            availableBluetoothDevices().size > 1 ->
                getString(R.string.bluetooth_target_required)
            else -> getString(R.string.bluetooth_disconnected)
        }
        binding.ttsStatus.text = when (engineState) {
            MessageBroadcastManager.EngineState.READY -> getString(R.string.tts_ready)
            MessageBroadcastManager.EngineState.UNAVAILABLE -> getString(R.string.tts_unavailable)
            else -> getString(R.string.tts_checking)
        }

        val status = when {
            snapshot.enabled && setupComplete -> Triple(
                R.string.status_ready,
                R.string.status_summary_ready,
                true,
            )
            snapshot.enabled -> Triple(
                R.string.status_setup_needed,
                R.string.status_summary_setup,
                false,
            )
            else -> Triple(
                R.string.status_paused,
                R.string.status_summary_paused,
                false,
            )
        }
        binding.broadcastStatusPill.setText(status.first)
        binding.statusSummaryText.setText(status.second)
        binding.broadcastStatusPill.setBackgroundResource(
            if (status.third) R.drawable.bg_status_ready else R.drawable.bg_status_attention,
        )
        binding.broadcastStatusPill.setTextColor(
            ContextCompat.getColor(
                this,
                if (status.third) R.color.success else R.color.warning,
            ),
        )
        binding.speakSampleButton.isEnabled =
            snapshot.enabled &&
                (snapshot.outputMode == NotificationPreferences.OutputMode.PHONE_SPEAKER ||
                    (bluetoothPermission && bluetoothDevice != null)) &&
                engineState == MessageBroadcastManager.EngineState.READY
        binding.quietWaitSeek.progress = (snapshot.quietWaitMillis / 1_000L).toInt()
        binding.maxWaitSeek.progress = (snapshot.maxWaitMillis / 1_000L).toInt()
        renderBatchTiming()
        renderAllowedApps()
    }

    private fun renderBatchTiming() {
        binding.quietWaitValue.text = getString(
            R.string.seconds_value,
            binding.quietWaitSeek.progress,
        )
        binding.maxWaitValue.text = getString(
            R.string.seconds_value,
            binding.maxWaitSeek.progress.coerceAtLeast(1),
        )
    }

    private fun renderAllowedApps() {
        if (!::binding.isInitialized || !::preferences.isInitialized) return
        val selectedPackages = preferences.snapshot().allowedPackages
        val entriesByPackage = installedApps.associateBy(AppEntry::packageName)
        val names = selectedPackages.map { packageName ->
            entriesByPackage[packageName]?.label ?: packageName
        }.sorted()
        binding.selectedAppsSummaryText.text = if (names.isEmpty()) {
            getString(R.string.allowed_apps_empty)
        } else {
            getString(
                R.string.allowed_apps_summary,
                names.size,
                names.take(4).joinToString("、") +
                    if (names.size > 4) "…" else "",
            )
        }

        binding.allowedAppsContainer.removeAllViews()
        names.forEach { name ->
            binding.allowedAppsContainer.addView(
                TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    text = getString(R.string.allowed_app_row, name)
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                },
            )
        }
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
            toast(R.string.sample_queued)
        }
    }

    private fun openNotificationSettings() {
        AppRuntime.log.add("UI", "OPEN_NOTIFICATION_LISTENER_SETTINGS")
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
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

    private fun showBluetoothDeviceDialog() {
        val devices = availableBluetoothDevices()
        if (devices.isEmpty()) {
            toast(R.string.no_communication_device)
            renderState()
            return
        }
        if (devices.size == 1) {
            preferences.setTargetDeviceName(devices.single().productName?.toString())
            AppRuntime.log.add("UI", "TARGET_DEVICE_SELECTED single=true")
            renderState()
            return
        }
        val targetName = preferences.snapshot().targetDeviceName
        val checked = devices.indexOfFirst { it.productName?.toString() == targetName }
        AlertDialog.Builder(this)
            .setTitle(R.string.select_bluetooth_target)
            .setSingleChoiceItems(
                devices.map {
                    DeviceSnapshot.run { it.description() }
                }.toTypedArray(),
                checked,
            ) { dialog, which ->
                preferences.setTargetDeviceName(devices[which].productName?.toString())
                AppRuntime.log.add("UI", "TARGET_DEVICE_SELECTED single=false")
                dialog.dismiss()
                renderState()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun registerDeviceCallback() {
        if (deviceCallbackRegistered || !hasBluetoothPermission()) return
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        deviceCallbackRegistered = true
    }

    private fun setMasterSwitchChecked(checked: Boolean) {
        renderingMasterSwitch = true
        binding.masterSwitch.isChecked = checked
        renderingMasterSwitch = false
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
        toast(
            if (enabled) {
                R.string.broadcast_enabled_toast
            } else {
                R.string.broadcast_disabled_toast
            },
        )
        renderState()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun toast(resourceId: Int) {
        Toast.makeText(this, resourceId, Toast.LENGTH_LONG).show()
    }
}
