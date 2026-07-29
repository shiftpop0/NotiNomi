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

    data class Snapshot(
        val enabled: Boolean,
        val lockScreenPolicy: LockScreenPolicy,
        val allowedPackages: Set<String>,
        val targetDeviceName: String?,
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

        return Snapshot(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            lockScreenPolicy = lockScreenPolicy,
            allowedPackages = allowedPackages,
            targetDeviceName = preferences.getString(KEY_TARGET_DEVICE_NAME, null),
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

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"

        private const val PREFERENCES_NAME = "notinomi_notification_preferences"
        private const val KEY_ENABLED = "announcement_enabled"
        private const val KEY_LOCK_SCREEN_POLICY = "lock_screen_policy"
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        private const val KEY_TARGET_DEVICE_NAME = "target_device_name"
    }
}
