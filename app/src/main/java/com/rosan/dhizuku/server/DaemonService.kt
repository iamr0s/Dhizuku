package com.rosan.dhizuku.server

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.rosan.dhizuku.R
import com.rosan.dhizuku.data.common.util.getPackageInfoForUid
import com.rosan.dhizuku.data.common.util.signature
import com.rosan.dhizuku.data.settings.model.room.entity.AppEntity
import com.rosan.dhizuku.data.settings.repo.AppRepo
import com.rosan.dhizuku.data.settings.repo.SettingsRepo
import com.rosan.dhizuku.ui.activity.SettingsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class DaemonService : Service(), KoinComponent {
    private val scope = CoroutineScope(Dispatchers.IO)

    private val repo by inject<AppRepo>()

    private val settingsRepo by inject<SettingsRepo>()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val uid = intent.getIntExtra(Intent.EXTRA_UID, -1)
            if (uid < 0) return
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            scope.launch {
                val entity = repo.findByUID(uid) ?: return@launch
                if (!isStale(entity)) return@launch
                repo.delete(entity)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 1001

        private const val NOTIFICATION_CHANNEL_ID = "daemon_service"

        fun refresh(context: Context) {
            if (!DhizukuState.state.isOwner) return
            context.startService(Intent(context, DaemonService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerPackageReceiver()
        foreground(shouldShowNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground(shouldShowNotification())
        return START_STICKY
    }

    private fun shouldShowNotification(): Boolean {
        return !settingsRepo.isDaemonNotificationHidden
    }

    override fun onDestroy() {
        stopForegroundNotification()
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: IllegalArgumentException) {
        }
        super.onDestroy()
    }

    private fun registerPackageReceiver() {
        scope.launch {
            repo.all().filter { isStale(it) }.forEach { repo.delete(it) }
        }

        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED)
        filter.addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED)
        filter.addDataScheme("package")
        registerReceiver(packageReceiver, filter)
    }

    private fun isStale(entity: AppEntity): Boolean {
        val packageInfo = packageManager.getPackageInfoForUid(entity.uid) ?: return true
        return entity.signature != packageInfo.signature
    }

    private fun foreground(showNotification: Boolean) {
        if (!DhizukuState.state.isOwner) {
            stopForegroundNotification()
            return
        }
        val manager = NotificationManagerCompat.from(this)


        val channel = NotificationChannelCompat.Builder(
            NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW
        ).setName(getString(R.string.daemon_service_notification_title))
            .setDescription(getString(R.string.daemon_service_notification_text)).build()
        manager.createNotificationChannel(channel)

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, SettingsActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.daemon_service_notification_title))
            .setContentText(getString(R.string.daemon_service_notification_text))
            .setContentIntent(contentIntent)
            .setSmallIcon(R.drawable.round_hourglass_empty_black_24).setSilent(true).setSound(null)
            .setPriority(NotificationCompat.PRIORITY_LOW).build()
        startForeground(NOTIFICATION_ID, notification)
        if (!showNotification) stopForegroundNotification()
    }

    private fun stopForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }
}
