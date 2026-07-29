package com.notinomi.audioroutetest

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.notinomi.audioroutetest.databinding.ActivityDiagnosticsBinding
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class DiagnosticsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDiagnosticsBinding
    private lateinit var audioManager: AudioManager
    private lateinit var coordinator: TestCoordinator
    private val testLog = AppRuntime.log
    private var communicationDevices: List<AudioDeviceInfo> = emptyList()
    private var deviceCallbackRegistered = false
    private var pendingTest: TestCoordinator.TestKind? = null
    private var latestCaptureState = CaptureUiState()

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            registerDeviceCallback()
            refreshDevices()
            runPendingTestIfReady()
        } else {
            testLog.add("SYSTEM", "BLUETOOTH_CONNECT_PERMISSION denied")
            pendingTest = null
            toast(R.string.permission_nearby_needed)
            refreshDevices()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            runPendingTestIfReady()
        } else {
            testLog.add("SYSTEM", "POST_NOTIFICATIONS_PERMISSION denied")
            pendingTest = null
            toast(R.string.permission_notification_needed)
        }
    }

    private val microphonePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            runPendingTestIfReady()
        } else {
            testLog.add("SYSTEM", "RECORD_AUDIO_PERMISSION denied")
            pendingTest = null
            toast(R.string.permission_microphone_needed)
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            testLog.add("SYSTEM", "AUDIO_DEVICES_ADDED count=${addedDevices.size}")
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            testLog.add("SYSTEM", "AUDIO_DEVICES_REMOVED count=${removedDevices.size}")
            refreshDevices()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityDiagnosticsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()
        audioManager = getSystemService(AudioManager::class.java)
        coordinator = TestCoordinator(applicationContext, testLog)

        binding.logText.movementMethod = ScrollingMovementMethod()
        binding.environmentText.text = coordinator.environmentText()
        binding.duckProfileSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            TestCoordinator.DuckProfile.entries.map { it.label },
        )
        binding.duckProfileSpinner.setSelection(
            TestCoordinator.DuckProfile.entries.indexOf(TestCoordinator.DuckProfile.NAVIGATION),
        )
        bindActions()
        observeState()

        testLog.add("SYSTEM", "SAFETY parked_only=true")
        if (hasBluetoothPermission()) {
            registerDeviceCallback()
            refreshDevices()
        } else {
            refreshDevices()
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    override fun onResume() {
        super.onResume()
        binding.environmentText.text = coordinator.environmentText()
        if (hasBluetoothPermission()) refreshDevices()
    }

    override fun onDestroy() {
        if (deviceCallbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            deviceCallbackRegistered = false
        }
        coordinator.close()
        super.onDestroy()
    }

    override fun onStop() {
        if (::coordinator.isInitialized && coordinator.state.value != TestCoordinator.State.IDLE) {
            coordinator.forceCleanup("activity_left_foreground")
        }
        super.onStop()
    }

    private fun bindActions() {
        binding.refreshButton.setOnClickListener {
            if (ensureBluetoothPermission()) refreshDevices()
        }
        binding.rtiSwitch.setOnCheckedChangeListener { _, checked ->
            testLog.add("SYSTEM", "RTI_CONDITION changed=$checked")
        }
        binding.testMediaButton.setOnClickListener {
            requestStart(TestCoordinator.TestKind.MEDIA)
        }
        binding.testCommunicationButton.setOnClickListener {
            requestStart(TestCoordinator.TestKind.COMMUNICATION)
        }
        binding.testDuckButton.setOnClickListener {
            requestStart(TestCoordinator.TestKind.DUCK)
        }
        binding.testDirectDuplexButton.setOnClickListener {
            requestStart(TestCoordinator.TestKind.DIRECT_DUPLEX)
        }
        binding.testTelecomButton.setOnClickListener {
            requestStart(TestCoordinator.TestKind.TELECOM_DUPLEX)
        }
        binding.stopButton.setOnClickListener {
            coordinator.forceCleanup("user_stop_button")
        }
        binding.copyLogButton.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("NotiNomi 测试日志", testLog.text()))
            toast(R.string.log_copied)
        }
        binding.clearLogButton.setOnClickListener {
            testLog.clear()
            testLog.add("SYSTEM", "LOG_CLEARED")
        }
        binding.playCaptureButton.setOnClickListener {
            if (!coordinator.playLastCapture()) toast(R.string.no_capture_available)
        }
        binding.deleteCaptureButton.setOnClickListener {
            val deleted = coordinator.deleteLastCapture()
            toast(if (deleted) R.string.capture_deleted else R.string.capture_delete_failed)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    coordinator.state.collect { state ->
                        binding.statusText.text = getString(R.string.status_format, state.label)
                        val idle = state == TestCoordinator.State.IDLE
                        binding.testMediaButton.isEnabled = idle
                        binding.testCommunicationButton.isEnabled = idle
                        binding.testDuckButton.isEnabled = idle
                        binding.testDirectDuplexButton.isEnabled = idle
                        binding.testTelecomButton.isEnabled = idle
                        binding.deviceSpinner.isEnabled = idle
                        binding.duckProfileSpinner.isEnabled = idle
                        binding.refreshButton.isEnabled = idle
                        binding.rtiSwitch.isEnabled = idle
                        binding.playCaptureButton.isEnabled =
                            idle && latestCaptureState.hasRecording
                        binding.deleteCaptureButton.isEnabled =
                            idle && latestCaptureState.hasRecording
                        binding.environmentText.text = coordinator.environmentText()
                    }
                }
                launch {
                    coordinator.captureState.collect { captureState ->
                        latestCaptureState = captureState
                        binding.microphoneLevel.progress = (
                            ((captureState.levelDb + 60f) / 60f) * 100f
                            ).toInt().coerceIn(0, 100)
                        binding.captureStatusText.text = getString(
                            R.string.capture_status_format,
                            captureState.status,
                            captureState.preferredInput,
                            captureState.actualInput,
                            getString(
                                if (captureState.bluetoothConfirmed) {
                                    R.string.value_yes
                                } else {
                                    R.string.value_no
                                },
                            ),
                            getString(
                                if (captureState.inputActivityDetected) {
                                    R.string.value_yes
                                } else {
                                    R.string.value_no
                                },
                            ),
                            captureState.levelDb,
                            captureState.bytesCaptured,
                        )
                        val idle = coordinator.state.value == TestCoordinator.State.IDLE
                        binding.playCaptureButton.isEnabled =
                            idle && captureState.hasRecording
                        binding.deleteCaptureButton.isEnabled =
                            idle && captureState.hasRecording
                    }
                }
                launch {
                    testLog.lines.collect { lines ->
                        binding.logText.text = lines.joinToString(separator = "\n")
                        binding.logText.post {
                            val layout = binding.logText.layout ?: return@post
                            val scroll = layout.getLineTop(binding.logText.lineCount) -
                                binding.logText.height
                            binding.logText.scrollTo(0, scroll.coerceAtLeast(0))
                        }
                    }
                }
            }
        }
    }

    private fun requestStart(kind: TestCoordinator.TestKind) {
        pendingTest = kind
        runPendingTestIfReady()
    }

    private fun runPendingTestIfReady() {
        val kind = pendingTest ?: return
        if (kind.requiresBluetooth() && !ensureBluetoothPermission()) return
        if (kind.requiresMicrophone() && !hasMicrophonePermission()) {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (
            kind == TestCoordinator.TestKind.TELECOM_DUPLEX &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission()
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        pendingTest = null
        val selected = selectedCommunicationDevice()
        if (kind.requiresSelectedDevice() && selected == null) {
            testLog.add(
                "TEST-${kind.number}",
                "START_REJECTED reason=no_bluetooth_communication_endpoint",
            )
            toast(R.string.no_communication_device)
            return
        }
        coordinator.start(
            kind = kind,
            selectedDevice = selected,
            rtiEnabled = binding.rtiSwitch.isChecked,
            duckProfile = selectedDuckProfile(),
        )
    }

    private fun refreshDevices() {
        val previousId = selectedCommunicationDevice()?.id
        communicationDevices = if (hasBluetoothPermission()) {
            runCatching {
                audioManager.availableCommunicationDevices
                    .filter {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    .sortedBy { if (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 0 else 1 }
            }.onFailure {
                testLog.exception("SYSTEM", "REFRESH_DEVICES_FAILED", it)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val labels = if (communicationDevices.isEmpty()) {
            listOf(getString(R.string.no_communication_device))
        } else {
            communicationDevices.map { device ->
                DeviceSnapshot.run { device.description() }
            }
        }
        binding.deviceSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )
        if (communicationDevices.size == 1) {
            binding.deviceSpinner.setSelection(0)
        } else {
            previousId?.let { id ->
                communicationDevices.indexOfFirst { it.id == id }
                    .takeIf { it >= 0 }
                    ?.let(binding.deviceSpinner::setSelection)
            }
        }
        binding.environmentText.text = coordinator.environmentText()
        testLog.add("SYSTEM", "COMMUNICATION_DEVICE_LIST count=${communicationDevices.size}")
    }

    private fun selectedCommunicationDevice(): AudioDeviceInfo? {
        val index = binding.deviceSpinner.selectedItemPosition
        return communicationDevices.getOrNull(index)
    }

    private fun ensureBluetoothPermission(): Boolean {
        if (hasBluetoothPermission()) return true
        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        return false
    }

    private fun hasBluetoothPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    private fun selectedDuckProfile(): TestCoordinator.DuckProfile =
        TestCoordinator.DuckProfile.entries.getOrElse(
            binding.duckProfileSpinner.selectedItemPosition,
        ) { TestCoordinator.DuckProfile.NAVIGATION }

    private fun TestCoordinator.TestKind.requiresBluetooth(): Boolean =
        this == TestCoordinator.TestKind.COMMUNICATION ||
            this == TestCoordinator.TestKind.DIRECT_DUPLEX ||
            this == TestCoordinator.TestKind.TELECOM_DUPLEX

    private fun TestCoordinator.TestKind.requiresSelectedDevice(): Boolean =
        this == TestCoordinator.TestKind.COMMUNICATION ||
            this == TestCoordinator.TestKind.DIRECT_DUPLEX

    private fun TestCoordinator.TestKind.requiresMicrophone(): Boolean =
        this == TestCoordinator.TestKind.DIRECT_DUPLEX ||
            this == TestCoordinator.TestKind.TELECOM_DUPLEX

    private fun registerDeviceCallback() {
        if (deviceCallbackRegistered) return
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        deviceCallbackRegistered = true
    }

    private fun toast(resourceId: Int) {
        Toast.makeText(this, resourceId, Toast.LENGTH_LONG).show()
    }
}
