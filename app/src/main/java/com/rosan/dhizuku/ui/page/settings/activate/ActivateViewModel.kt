package com.rosan.dhizuku.ui.page.settings.activate

import android.annotation.SuppressLint
import android.app.admin.DeviceAdminInfo
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.admin.IDevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.system.Os

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.data.common.util.has
import com.rosan.dhizuku.data.common.util.requireDhizukuPermissionGranted
import com.rosan.dhizuku.data.common.util.requireShizukuPermissionGranted
import com.rosan.dhizuku.data.common.util.shizukuExec
import com.rosan.dhizuku.server.DhizukuState
import com.rosan.dhizuku.ui.page.settings.SettingsRoute

import kotlin.time.Duration.Companion.milliseconds

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

import org.xmlpull.v1.XmlPullParserException

import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException

import rikka.shizuku.ShizukuBinderWrapper

class ActivateViewModel : ViewModel(), KoinComponent {
    private val context by inject<Context>()

    private val packageManager by lazy {
        context.packageManager
    }

    private val devicePolicyManager by lazy {
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    }

    var state by mutableStateOf(ActivateViewState())
        private set

    fun collect() {
        collectData()
    }

    private var collectDataJob: Job? = null

    enum class OwnerType {
        Device,
        Profile
    }

    var ownerType: OwnerType? = null
        private set

    fun collectData() {
        state = state.copy(loading = true)
        collectDataJob?.cancel()
        collectDataJob = viewModelScope.launch(Dispatchers.IO) {
            // https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/android14-release/src/com/android/settings/applications/specialaccess/deviceadmin/DeviceAdminListPreferenceController.java#271

            val flags = PackageManager.GET_META_DATA

            val data = packageManager.queryBroadcastReceivers(
                Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED),
                flags
            ).mapNotNull {
                if (it == null) return@mapNotNull null
                try {
                    return@mapNotNull DeviceAdminInfo(context, it)
                } catch (_: XmlPullParserException) {
                } catch (_: IOException) {
                }
                return@mapNotNull null
            }.filter {
                if (!it.isVisible) return@filter false
                !it.activityInfo.applicationInfo.flags.has(ApplicationInfo.FLAG_SYSTEM)
            }.map {
                val component = it.component
                ActivateViewData(
                    admin = it,
                    enabled = devicePolicyManager.isAdminActive(component)
                            && devicePolicyManager.isDeviceOwnerApp(component.packageName)
                )
            }.sortedBy {
                it.admin.packageName
            }
            state = state.copy(data = data, loading = false)
        }
    }

    private var activateJob: Job? = null

    fun cancel() {
        activateJob?.cancel()
        state = state.copy(status = ActivateViewState.Status.Waiting)
    }

    fun activateAsDeviceOwner(
        mode: SettingsRoute.Activate.Mode,
        comp: ComponentName
    ) {
        ownerType = OwnerType.Device
        state = state.copy(status = ActivateViewState.Status.Running)
        activateJob?.cancel()
        activateJob = viewModelScope.launch(Dispatchers.IO) {
            val exceptionOrNull = kotlin.runCatching {
                when (mode) {
                    SettingsRoute.Activate.Mode.Dhizuku -> activateByDhizuku(comp)
                    SettingsRoute.Activate.Mode.Shizuku -> activateAsDeviceOwnerByShizuku(comp)
                }
            }.exceptionOrNull().let {
                if (it is InvocationTargetException) it.targetException
                else it
            }
            if (exceptionOrNull is CancellationException) return@launch
            state = state.copy(status = ActivateViewState.Status.End(error = exceptionOrNull))
        }
    }

    fun activateAsProfileOwner(
        mode: SettingsRoute.Activate.Mode,
        comp: ComponentName
    ) {
        ownerType = OwnerType.Profile
        state = state.copy(status = ActivateViewState.Status.Running)
        activateJob?.cancel()
        activateJob = viewModelScope.launch(Dispatchers.IO) {
            val exceptionOrNull = kotlin.runCatching {
                when (mode) {
                    SettingsRoute.Activate.Mode.Dhizuku -> activateByDhizuku(comp)
                    SettingsRoute.Activate.Mode.Shizuku -> activateAsProfileOwnerByShizuku(comp)
                }
            }.exceptionOrNull().let {
                if (it is InvocationTargetException) it.targetException
                else it
            }
            if (exceptionOrNull is CancellationException) return@launch
            state = state.copy(status = ActivateViewState.Status.End(error = exceptionOrNull))
        }
    }

    @SuppressLint("NewApi")
    private suspend fun activateByDhizuku(comp: ComponentName) =
        requireDhizukuPermissionGranted {
            requireBinderWrapperDevicePolicyManager(wrapper = {
                Dhizuku.binderWrapper(it)
            }) {
                it.transferOwnership(Dhizuku.getOwnerComponent(), comp, null)
            }
            DhizukuState.sync(context)
        }

    @SuppressLint("PrivateApi")
    private suspend fun activateAsDeviceOwnerByShizuku(who: ComponentName) =
        requireShizukuPermissionGranted {
            // wait for the account cache be refreshed
            delay(1500.milliseconds)
            val userId = Os.getuid() / 100000
            val bypassed = bypassUserSetupComplete(userId)
            try {
                var success = false
                requireBinderWrapperDevicePolicyManager(wrapper = {
                    ShizukuBinderWrapper(it)
                }) {
                    it.setActiveAdmin(who, true, userId)
                    success = it.setDeviceOwner(who, null, userId)
                }
                if (!success) {
                    throw IllegalStateException("Failed to set Device Owner. Please make sure there are no accounts on the device.")
                }
            } finally {
                if (bypassed) restoreUserSetupComplete(userId)
            }
            DhizukuState.sync(context)
        }

    @SuppressLint("PrivateApi")
    private suspend fun activateAsProfileOwnerByShizuku(who: ComponentName) =
        requireShizukuPermissionGranted {
            // wait for the account cache be refreshed
            delay(1500.milliseconds)
            val userId = Os.getuid() / 100000
            val bypassed = bypassUserSetupComplete(userId)
            try {
                var success = false
                requireBinderWrapperDevicePolicyManager(wrapper = {
                    ShizukuBinderWrapper(it)
                }) {
                    it.setActiveAdmin(who, true, userId)
                    success = it.setProfileOwner(who, null, userId)
                }
                if (!success) {
                    throw IllegalStateException("Failed to set Profile Owner. Please check your system configuration.")
                }
            } finally {
                if (bypassed) restoreUserSetupComplete(userId)
            }
            DhizukuState.sync(context)
        }

    private fun bypassUserSetupComplete(userId: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val current = shizukuExec(
            "settings", "--user", "$userId", "get", "secure", "user_setup_complete"
        )
        if (current?.output?.trim() != "1") return false
        val put = shizukuExec(
            "settings", "--user", "$userId", "put", "secure", "user_setup_complete", "0"
        )
        if (put == null || put.code != 0) return false
        refreshUserSetupComplete(userId)
        return true
    }

    private fun restoreUserSetupComplete(userId: Int) {
        shizukuExec(
            "settings", "--user", "$userId", "put", "secure", "user_setup_complete", "1"
        )
        refreshUserSetupComplete(userId)
    }

    private fun refreshUserSetupComplete(userId: Int) {
        try {
            requireBinderWrapperDevicePolicyManager(wrapper = {
                ShizukuBinderWrapper(it)
            }) {
                it.forceUpdateUserSetupComplete(userId)
            }
        } catch (_: ReflectiveOperationException) {
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("PrivateApi")
    private fun DevicePolicyManager.forceUpdateUserSetupComplete(userId: Int) {
        // https://android.googlesource.com/platform/frameworks/base/+/android-12.0.0_r1/services/devicepolicy/java/com/android/server/devicepolicy/DevicePolicyManagerService.java#14727
        val clazz = this::class.java
        runCatching {
            clazz.getDeclaredMethod("forceUpdateUserSetupComplete", Int::class.javaPrimitiveType!!)
                .also { it.isAccessible = true }.invoke(this, userId)
        }.onFailure {
            clazz.getDeclaredMethod("forceUpdateUserSetupComplete")
                .also { it.isAccessible = true }.invoke(this)
        }
    }

    private fun DevicePolicyManager.setActiveAdmin(
        policyReceiver: ComponentName,
        refreshing: Boolean,
        userHandle: Int
    ) = this::class.java
        .getDeclaredMethod(
            "setActiveAdmin",
            ComponentName::class.java,
            Boolean::class.java,
            Int::class.java
        )
        .also { it.isAccessible = true }
        .invoke(this, policyReceiver, refreshing, userHandle)

    private fun DevicePolicyManager.setDeviceOwner(
        who: ComponentName,
        ownerName: String?,
        userId: Int
    ): Boolean {
        val clazz = this::class.java
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            clazz.getDeclaredMethod("setDeviceOwner", ComponentName::class.java, Int::class.java)
                .also { it.isAccessible = true }.invoke(this, who, userId) as? Boolean ?: false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            clazz.getDeclaredMethod(
                "setDeviceOwner",
                ComponentName::class.java,
                String::class.java,
                Int::class.java
            ).also { it.isAccessible = true }.invoke(this, who, ownerName, userId) as? Boolean ?: false
        } else {
            clazz.getDeclaredMethod("setDeviceOwner", String::class.java, String::class.java)
                .also { it.isAccessible = true }.invoke(this, who.packageName, ownerName) as? Boolean ?: false
        }
    }

    private fun DevicePolicyManager.setProfileOwner(
        who: ComponentName,
        ownerName: String?,
        userId: Int
    ): Boolean {
        val clazz = this::class.java
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            clazz.getDeclaredMethod("setProfileOwner", ComponentName::class.java, Int::class.java)
                .also { it.isAccessible = true }.invoke(this, who, userId) as? Boolean ?: false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            clazz.getDeclaredMethod(
                "setProfileOwner",
                ComponentName::class.java,
                String::class.java,
                Int::class.java
            ).also { it.isAccessible = true }.invoke(this, who, ownerName, userId) as? Boolean ?: false
        } else {
            clazz.getDeclaredMethod("setProfileOwner", ComponentName::class.java, String::class.java, Int::class.java)
                .also { it.isAccessible = true }.invoke(this, who, ownerName, userId) as? Boolean ?: false
        }
    }

    @SuppressLint("PrivateApi")
    private fun requireBinderWrapperDevicePolicyManager(
        wrapper: (IBinder) -> IBinder,
        action: (DevicePolicyManager) -> Unit
    ) {
        val manager =
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        var field: Field? = null
        var iInterface: IInterface? = null
        try {
            field = manager.javaClass.getDeclaredField("mService")
            field.isAccessible = true
            iInterface = field.get(manager) as IInterface
            val binder = wrapper.invoke(iInterface.asBinder()!!)
            field.set(manager, IDevicePolicyManager.Stub.asInterface(binder))
            action.invoke(manager)
        } finally {
            try {
                if (field != null && iInterface != null)
                    field.set(manager, iInterface)
            } catch (_: Throwable) {
            }
        }
    }
}
