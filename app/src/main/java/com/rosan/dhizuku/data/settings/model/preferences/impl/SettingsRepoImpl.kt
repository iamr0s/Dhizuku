package com.rosan.dhizuku.data.settings.model.preferences.impl

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import androidx.core.content.edit
import com.rosan.dhizuku.data.common.util.asFlow
import com.rosan.dhizuku.data.settings.repo.SettingsRepo
import kotlinx.coroutines.flow.Flow
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SettingsRepoImpl : SettingsRepo, KoinComponent {
    private val context by inject<Context>()

    private val prefs: SharedPreferences by lazy {
        val deContext = context.createDeviceProtectedStorageContext()
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked == true) {
            deContext.moveSharedPreferencesFrom(context, "dhizuku_settings")
        }
        deContext.getSharedPreferences("dhizuku_settings", Context.MODE_PRIVATE)
    }

    override fun flowWhitelistMode(): Flow<Boolean> =
        prefs.asFlow("whitelist_mode", false)

    override fun flowDhizukuEnabled(): Flow<Boolean> =
        prefs.asFlow("dhizuku_enabled", true)

    override fun flowDonateButtonHidden(): Flow<Boolean> =
        prefs.asFlow("donate_button_hidden", false)

    override fun flowAllowOwnershipChanges(): Flow<Boolean> =
        prefs.asFlow("allow_ownership_changes", false)

    override fun flowDaemonNotificationHidden(): Flow<Boolean> =
        prefs.asFlow("daemon_notification_hidden", false)

    override fun flowBiometricEnabled(): Flow<Boolean> =
        prefs.asFlow("biometric_enabled", false)

    override var isWhitelistMode: Boolean
        get() = prefs.getBoolean("whitelist_mode", false)
        set(value) = prefs.edit(true) {
            putBoolean("whitelist_mode", value)
        }

    override var isDhizukuEnabled: Boolean
        get() = prefs.getBoolean("dhizuku_enabled", true)
        set(value) = prefs.edit(true) {
            putBoolean("dhizuku_enabled", value)
        }

    override var isDonateButtonHidden: Boolean
        get() = prefs.getBoolean("donate_button_hidden", false)
        set(value) = prefs.edit(true) {
            putBoolean("donate_button_hidden", value)
        }

    override var isAllowOwnershipChanges: Boolean
        get() = prefs.getBoolean("allow_ownership_changes", false)
        set(value) = prefs.edit(true) {
            putBoolean("allow_ownership_changes", value)
        }

    override var isDaemonNotificationHidden: Boolean
        get() = prefs.getBoolean("daemon_notification_hidden", false)
        set(value) = prefs.edit(true) {
            putBoolean("daemon_notification_hidden", value)
        }

    override var isBiometricEnabled: Boolean
        get() = prefs.getBoolean("biometric_enabled", false)
        set(value) = prefs.edit(true) {
            putBoolean("biometric_enabled", value)
        }
}