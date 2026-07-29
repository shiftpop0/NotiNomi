package com.notinomi.audioroutetest

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

object DeviceSnapshot {
    fun environmentText(audioManager: AudioManager): String {
        val current = runCatching { audioManager.communicationDevice }.getOrNull()
        return buildString {
            appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Fingerprint: ${Build.FINGERPRINT}")
            appendLine("Audio mode: ${modeName(audioManager.mode)} (${audioManager.mode})")
            appendLine("SCO off-call: ${audioManager.isBluetoothScoAvailableOffCall}")
            append("Communication: ${current?.description() ?: "无"}")
        }
    }

    fun log(audioManager: AudioManager, log: TestLog, tag: String) {
        log.add(tag, "SDK=${Build.VERSION.SDK_INT} release=${Build.VERSION.RELEASE}")
        log.add(tag, "FINGERPRINT=${Build.FINGERPRINT}")
        log.add(tag, "APP_VERSION=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        log.add(tag, "AUDIO_MODE=${modeName(audioManager.mode)} value=${audioManager.mode}")
        val available = runCatching { audioManager.availableCommunicationDevices }
            .getOrElse {
                log.exception(tag, "AVAILABLE_DEVICES_FAILED", it)
                emptyList()
            }
        if (available.isEmpty()) {
            log.add(tag, "AVAILABLE_DEVICE none")
        } else {
            available.forEach { log.add(tag, "AVAILABLE_DEVICE ${it.description()}") }
        }
        val current = runCatching { audioManager.communicationDevice }.getOrNull()
        log.add(tag, "CURRENT_COMMUNICATION_DEVICE ${current?.description() ?: "none"}")
    }

    fun AudioDeviceInfo.description(): String {
        val name = runCatching { productName?.toString().orEmpty() }
            .getOrDefault("")
            .ifBlank { "未命名设备" }
        return "name=$name type=${typeName(type)}($type) id=$id"
    }

    fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "BLE_SPEAKER"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "EARPIECE"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HEADPHONES"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        else -> "TYPE_$type"
    }

    fun modeName(mode: Int): String = when (mode) {
        AudioManager.MODE_NORMAL -> "MODE_NORMAL"
        AudioManager.MODE_RINGTONE -> "MODE_RINGTONE"
        AudioManager.MODE_IN_CALL -> "MODE_IN_CALL"
        AudioManager.MODE_IN_COMMUNICATION -> "MODE_IN_COMMUNICATION"
        AudioManager.MODE_CALL_SCREENING -> "MODE_CALL_SCREENING"
        AudioManager.MODE_CALL_REDIRECT -> "MODE_CALL_REDIRECT"
        else -> "MODE_$mode"
    }
}

