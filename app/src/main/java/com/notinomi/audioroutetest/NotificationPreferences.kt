package com.notinomi.audioroutetest

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Privacy-sensitive notification announcement preferences.
 *
 * Announcement and the allowlist are empty by default. The app never processes a third-party
 * notification until the user explicitly selects its package and enables the master switch.
 */
class NotificationPreferences(context: Context) {
    enum class LockScreenPolicy {
        SKIP,
        ANNOUNCE_APP_ONLY,
        ANNOUNCE_FULL,
    }

    enum class OutputMode {
        CAR,
        PHONE_SPEAKER,
    }

    data class Snapshot(
        val enabled: Boolean,
        val lockScreenPolicy: LockScreenPolicy,
        val allowedPackages: Set<String>,
        val targetDeviceName: String?,
        val quietWaitMillis: Long,
        val maxWaitMillis: Long,
        val outputMode: OutputMode,
        val replayMissedOnReconnect: Boolean,
        val privacyModeEnabled: Boolean,
        val announceSenderInPrivacyMode: Boolean,
        val announceContentInPrivacyMode: Boolean,
    ) {
        fun allows(packageName: String): Boolean =
            enabled && packageName in allowedPackages
    }

    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun snapshot(): Snapshot {
        val allowedPackages = preferences
            .getStringSet(KEY_ALLOWED_PACKAGES, emptySet())
            .orEmpty()
            .toSet()
        val policyName = preferences.getString(
            KEY_LOCK_SCREEN_POLICY,
            LockScreenPolicy.SKIP.name,
        )
        val lockScreenPolicy = LockScreenPolicy.entries
            .firstOrNull { it.name == policyName }
            ?: LockScreenPolicy.SKIP
        val outputMode = preferences.getString(KEY_OUTPUT_MODE, OutputMode.CAR.name)
            ?.let { saved -> OutputMode.entries.firstOrNull { it.name == saved } }
            ?: OutputMode.CAR

        return Snapshot(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            lockScreenPolicy = lockScreenPolicy,
            allowedPackages = allowedPackages,
            targetDeviceName = preferences.getString(KEY_TARGET_DEVICE_NAME, null),
            quietWaitMillis = preferences.getLong(KEY_QUIET_WAIT_MILLIS, DEFAULT_QUIET_WAIT_MILLIS),
            maxWaitMillis = preferences.getLong(KEY_MAX_WAIT_MILLIS, DEFAULT_MAX_WAIT_MILLIS),
            outputMode = outputMode,
            replayMissedOnReconnect = preferences.getBoolean(
                KEY_REPLAY_MISSED_ON_RECONNECT,
                false,
            ),
            privacyModeEnabled = preferences.getBoolean(KEY_PRIVACY_MODE_ENABLED, false),
            announceSenderInPrivacyMode = preferences.getBoolean(
                KEY_PRIVACY_ANNOUNCE_SENDER,
                false,
            ),
            announceContentInPrivacyMode = preferences.getBoolean(
                KEY_PRIVACY_ANNOUNCE_CONTENT,
                false,
            ),
        )
    }

    fun setEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun setLockScreenPolicy(policy: LockScreenPolicy) {
        preferences.edit { putString(KEY_LOCK_SCREEN_POLICY, policy.name) }
    }

    fun setAllowedPackages(packageNames: Set<String>) {
        preferences.edit { putStringSet(KEY_ALLOWED_PACKAGES, packageNames.toSet()) }
    }

    fun setPackageAllowed(packageName: String, allowed: Boolean) {
        val packages = snapshot().allowedPackages.toMutableSet()
        if (allowed) packages += packageName else packages -= packageName
        setAllowedPackages(packages)
    }

    fun setTargetDeviceName(deviceName: String?) {
        preferences.edit {
            if (deviceName == null) {
                remove(KEY_TARGET_DEVICE_NAME)
            } else {
                putString(KEY_TARGET_DEVICE_NAME, deviceName)
            }
        }
    }

    fun setBatchTiming(quietWaitMillis: Long, maxWaitMillis: Long) {
        require(quietWaitMillis in 0L..10_000L)
        require(maxWaitMillis in 1_000L..30_000L)
        require(maxWaitMillis >= quietWaitMillis)
        preferences.edit {
            putLong(KEY_QUIET_WAIT_MILLIS, quietWaitMillis)
            putLong(KEY_MAX_WAIT_MILLIS, maxWaitMillis)
        }
    }

    fun setOutputMode(outputMode: OutputMode) {
        preferences.edit { putString(KEY_OUTPUT_MODE, outputMode.name) }
    }

    fun setReplayMissedOnReconnect(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_REPLAY_MISSED_ON_RECONNECT, enabled) }
    }

    fun setPrivacyModeEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_PRIVACY_MODE_ENABLED, enabled) }
    }

    fun setPrivacyAnnouncementFields(
        announceSender: Boolean,
        announceContent: Boolean,
    ) {
        preferences.edit {
            putBoolean(KEY_PRIVACY_ANNOUNCE_SENDER, announceSender)
            putBoolean(KEY_PRIVACY_ANNOUNCE_CONTENT, announceContent)
        }
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        const val DEFAULT_QUIET_WAIT_MILLIS = 2_000L
        const val DEFAULT_MAX_WAIT_MILLIS = 5_000L

        private const val PREFERENCES_NAME = "notinomi_notification_preferences"
        private const val KEY_ENABLED = "announcement_enabled"
        private const val KEY_LOCK_SCREEN_POLICY = "lock_screen_policy"
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        private const val KEY_TARGET_DEVICE_NAME = "target_device_name"
        private const val KEY_QUIET_WAIT_MILLIS = "quiet_wait_millis"
        private const val KEY_MAX_WAIT_MILLIS = "max_wait_millis"
        private const val KEY_OUTPUT_MODE = "output_mode"
        private const val KEY_REPLAY_MISSED_ON_RECONNECT = "replay_missed_on_reconnect"
        private const val KEY_PRIVACY_MODE_ENABLED = "privacy_mode_enabled"
        private const val KEY_PRIVACY_ANNOUNCE_SENDER = "privacy_announce_sender"
        private const val KEY_PRIVACY_ANNOUNCE_CONTENT = "privacy_announce_content"
    }
}
