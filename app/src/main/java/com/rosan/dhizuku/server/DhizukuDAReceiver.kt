package com.rosan.dhizuku.server

import android.annotation.SuppressLint
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.rosan.dhizuku.BuildConfig
import com.rosan.dhizuku.R
import com.rosan.dhizuku.server_api.BugreportListeners
import com.rosan.dhizuku.server_api.LockTaskModeListeners
import com.rosan.dhizuku.server_api.SecurityLogging

import org.koin.core.component.KoinComponent

class DhizukuDAReceiver : DeviceAdminReceiver(), KoinComponent {
    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        DaemonReceiver().onReceive(context, intent)
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        LockTaskModeListeners.notifyLockTaskModeChanged(true, pkg)
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        LockTaskModeListeners.notifyLockTaskModeChanged(false, null)
    }

    override fun onBugreportShared(context: Context, intent: Intent, hash: String) {
        val uri = intent.data ?: return
        BugreportListeners.notifyBugreportShared(context, hash, uri)
    }

    override fun onBugreportFailed(context: Context, intent: Intent, reason: Int) {
        BugreportListeners.notifyBugreportFailed(reason)
    }

    override fun onBugreportSharingDeclined(context: Context, intent: Intent) {
        BugreportListeners.notifyBugreportSharingDeclined()
    }

    override fun onSecurityLogsAvailable(context: Context, intent: Intent) {
        SecurityLogging.notifySecurityLogsAvailable(context, DhizukuState.admin)
    }

    override fun onEnabled(context: Context, intent: Intent) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        super.onEnabled(context, intent)
        if (dpm == null) return
        val ownerTypeRes = when {
            dpm.isDeviceOwnerApp(BuildConfig.APPLICATION_ID) -> R.string.confirm_device_owner
            dpm.isProfileOwnerApp(BuildConfig.APPLICATION_ID) -> R.string.confirm_profile_owner
            else -> null
        }
        if (ownerTypeRes != null) {
            Toast.makeText(
                context,
                context.getString(R.string.home_status_owner_granted, context.getString(ownerTypeRes)),
                Toast.LENGTH_LONG
            ).show()
        }
    }
}